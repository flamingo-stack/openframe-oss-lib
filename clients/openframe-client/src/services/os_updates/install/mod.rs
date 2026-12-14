mod queue;
mod results;

use std::sync::{Arc, Mutex, PoisonError};
use std::time::Instant;

use chrono::{DateTime, SecondsFormat, TimeDelta, Utc};
use tokio::sync::Notify;
use tokio::time::{sleep, Duration};
use tracing::{error, info};

use crate::models::{
    os_update_install_result_subject, os_update_restart_status_subject, OsUpdateInstallOutcome,
    OsUpdateInstallResultMessage, OsUpdateRestartState, OsUpdateRestartStatusMessage,
};
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::os_updates::update::{InstallReport, OsUpdater, RestartAnswer, RestartError};
use crate::services::result_store::ResultStore;
use crate::services::status_outbox::StatusOutbox;
use crate::utils::server_clock::{ClockReading, ServerClock};
use results::{
    clock_wrong, conclude, every_update, parsed, settled, start_bound, start_refused, Answer, Next,
    ANSWER_WINDOW,
};

use OsUpdateInstallOutcome::NotStarted;

pub use queue::{Accepted, InstallCommand, InstallQueue, Prompt, Restarts};

/// How long a command the device was too busy for waits before it is tried again.
const RETRY: Duration = Duration::from_secs(5 * 60);
/// How often the worker looks whether the backend's time is known yet.
const CLOCK_WAIT: Duration = Duration::from_secs(10);
/// Nobody is signed in when the agent restarts; the grace only lets the results leave first.
const RESTART_GRACE: Duration = Duration::from_secs(60);
/// A Windows that still asks for a restart this soon after one is not restarted again for it.
const STUCK_RESTART: TimeDelta = TimeDelta::hours(24);
const OUTBOX_KIND: &str = "os-update-install-result";
const PROMPT_OUTBOX_KIND: &str = "os-update-restart-status";
/// A prompt nobody answered is asked again after this; the backend asks again after a day.
const ASK_AGAIN: TimeDelta = TimeDelta::hours(25);
/// How long a chat the agent started takes to connect and listen; the prompt is sent again then.
const CHAT_START: Duration = Duration::from_secs(15);

/// Installs the accepted commands one at a time, in the order they came, and sends one result per
/// update through the durable outbox. A signed-in user is asked to restart while an update waits for it. Where the policy lets it, it restarts Windows
/// inside the command's window when an update waits for it and nobody is signed in.
#[derive(Clone)]
pub struct InstallWorker {
    queue: Arc<InstallQueue>,
    updater: Arc<OsUpdater>,
    clock: ServerClock,
    results: Sink,
    /// The results of the next command that could not be kept for sending yet.
    unsent: Arc<Mutex<Vec<OsUpdateInstallResultMessage>>>,
    restart_grace: Duration,
    /// Starts the chat, so that the user sees the prompt.
    wake_chat: Arc<dyn Fn() + Send + Sync>,
    /// How long a chat it started takes to listen.
    chat_start: Duration,
}

#[derive(Clone)]
enum Sink {
    Outbox(Arc<StatusOutbox>),
    #[cfg(test)]
    Memory(Arc<std::sync::Mutex<tests::Published>>),
}

/// What the worker does after a step.
#[derive(Debug, PartialEq, Eq)]
enum Then {
    Next,
    /// Until this passes or a command comes.
    Wait(Duration),
    WaitForCommand,
    /// Windows hangs: the agent restarts to be free of it.
    WaitForRestart,
}

enum Restart {
    Started,
    NotNow,
    /// Windows waits for none any more.
    NotNeeded,
    /// This device is restarted only by hand.
    Never,
}

impl InstallWorker {
    pub fn new(
        queue: Arc<InstallQueue>,
        updater: Arc<OsUpdater>,
        clock: ServerClock,
        publisher: NatsMessagePublisher,
        store: Arc<ResultStore>,
        flush: Arc<Notify>,
        wake_chat: Arc<dyn Fn() + Send + Sync>,
    ) -> Self {
        Self {
            queue,
            updater,
            clock,
            results: Sink::Outbox(Arc::new(StatusOutbox::new(publisher, store, flush))),
            unsent: Arc::default(),
            restart_grace: RESTART_GRACE,
            wake_chat,
            chat_start: CHAT_START,
        }
    }

    pub fn start(&self) {
        info!("Starting the OS update install worker");
        let worker = self.clone();
        tokio::spawn(async move {
            loop {
                match worker.step().await {
                    Then::Next => {}
                    Then::Wait(delay) => tokio::select! {
                        _ = sleep(delay) => {}
                        _ = worker.queue.changed() => {}
                    },
                    Then::WaitForCommand => worker.queue.changed().await,
                    Then::WaitForRestart => {
                        error!("OS updates wait for the agent to restart");
                        return;
                    }
                }
            }
        });
    }

    async fn step(&self) -> Then {
        if self.updater.hung() {
            return Then::WaitForRestart;
        }
        let command = self.queue.next();
        let owed = self.queue.restarts().owed_until.is_some();
        let prompt = self.queue.prompt();
        if command.is_none() && !owed && prompt.is_none() {
            return if self.queue.is_unread() {
                Then::Wait(RETRY)
            } else {
                Then::WaitForCommand
            };
        }
        let Some(clock) = self.clock.read() else {
            return Then::Wait(CLOCK_WAIT);
        };
        let Some(command) = command else {
            if owed {
                let then = self.owed_restart(clock).await;
                if then != Then::Wait(RETRY) || prompt.is_none() {
                    return then;
                }
            }
            return match prompt {
                Some(prompt) => {
                    let restart_owed = self.queue.restarts().owed_until.is_some();
                    self.ask(prompt, clock, restart_owed).await
                }
                None => Then::Next,
            };
        };
        let unsent = std::mem::take(&mut *self.unsent());
        if !unsent.is_empty() {
            return self.finish(&command, unsent).await;
        }
        if let Some(reason) = start_refused(&command, clock) {
            return self.settle(&command, NotStarted, reason, clock).await;
        }
        if let Err(e) = self.queue.mark_started(&command.request_id) {
            error!(request_id = %command.request_id, "Cannot write down that the OS update install starts: {e:#}");
            return Then::Wait(RETRY);
        }
        info!(request_id = %command.request_id, updates = command.identifiers.len(), "Installing OS updates");
        let answer = self.install(&command, clock.now).await;
        let clock = self.clock.read().unwrap_or(clock);
        match conclude(&command, answer, clock) {
            Next::Publish(results) => self.finish(&command, results).await,
            Next::Settle(outcome, reason) => self.settle(&command, outcome, reason, clock).await,
            Next::RetryLater => {
                info!(request_id = %command.request_id, "OS updates cannot be installed now, trying again later");
                Then::Wait(RETRY)
            }
            Next::RestartFirst => self.restart_first(&command, clock).await,
        }
    }

    async fn install(&self, command: &InstallCommand, now: DateTime<Utc>) -> Answer {
        let ids = parsed(command);
        if ids.is_empty() {
            return Answer {
                installed: Ok(InstallReport {
                    results: Vec::new(),
                    restart_required: false,
                }),
                states: Some(Vec::new()),
            };
        }
        let left = (start_bound(command) - now).to_std().unwrap_or_default();
        let start_before = Instant::now() + left;
        let installed = self
            .updater
            .install(ids.clone(), false, Some(start_before))
            .await;
        let states = match &installed {
            Ok(_) => self.updater.states(ids).await.ok(),
            Err(_) => None,
        };
        Answer { installed, states }
    }

    /// Answers a command that may not go on. What Windows already did of it is asked from Windows.
    async fn settle(
        &self,
        command: &InstallCommand,
        outcome: OsUpdateInstallOutcome,
        reason: &str,
        clock: ClockReading,
    ) -> Then {
        info!(
            request_id = %command.request_id,
            reason,
            drift_s = clock.drift.num_seconds(),
            "OS updates are not installed"
        );
        let ids = parsed(command);
        if command.started && !ids.is_empty() {
            match self.updater.states(ids).await {
                Ok(states) => {
                    let results = settled(command, &states, outcome, reason);
                    return self.finish(command, results).await;
                }
                Err(e) if clock.now < start_bound(command) + ANSWER_WINDOW => {
                    info!(request_id = %command.request_id, error = ?e, "Windows cannot say what it installed, asking again later");
                    return Then::Wait(RETRY);
                }
                Err(_) => {}
            }
        }
        let results = every_update(command, outcome, reason);
        self.finish(command, results).await
    }

    /// Windows waits for a restart before it installs anything.
    async fn restart_first(&self, command: &InstallCommand, clock: ClockReading) -> Then {
        let owed_until = restart_until(command);
        if self.may_restart(owed_until, clock) {
            match self.restart(clock).await {
                Restart::Started | Restart::NotNeeded => return Then::Wait(RETRY),
                Restart::NotNow => {
                    let owed = Restarts {
                        owed_until,
                        ..self.queue.restarts()
                    };
                    if let Err(e) = self.queue.set_restarts(owed) {
                        error!("Cannot write down that a restart is owed: {e:#}");
                    }
                }
                Restart::Never => {}
            }
        }
        self.settle(command, NotStarted, "RESTART_FIRST", clock)
            .await
    }

    /// An installed update waits for a restart: made as soon as nobody is signed in.
    async fn owed_restart(&self, clock: ClockReading) -> Then {
        let restarts = self.queue.restarts();
        if clock_wrong(clock) {
            return Then::Wait(RETRY);
        }
        if self.may_restart(restarts.owed_until, clock) {
            match self.restart(clock).await {
                Restart::Started | Restart::NotNow => return Then::Wait(RETRY),
                Restart::NotNeeded | Restart::Never => {}
            }
        }
        let none_owed = Restarts {
            owed_until: None,
            ..restarts
        };
        match self.queue.set_restarts(none_owed) {
            Ok(()) => Then::Next,
            Err(e) => {
                error!("Cannot write down that no restart is owed: {e:#}");
                Then::Wait(RETRY)
            }
        }
    }

    /// Only while the policy and the window let it, grace included, and not soon after another.
    fn may_restart(&self, until: Option<DateTime<Utc>>, clock: ClockReading) -> bool {
        let stuck = self
            .queue
            .restarts()
            .last
            .is_some_and(|last| clock.now - last < STUCK_RESTART);
        !stuck
            && !clock_wrong(clock)
            && until.is_some_and(|until| clock.now + self.restart_grace < until)
    }

    /// Restarts Windows only while nobody is signed in. Written down right before Windows is
    /// asked: the restart may come before anything else can be written.
    async fn restart(&self, clock: ClockReading) -> Restart {
        let before = self.queue.restarts();
        let asked = Restarts {
            owed_until: None,
            last: Some(clock.now),
        };
        let asking = || match self.queue.set_restarts(asked) {
            Ok(()) => true,
            Err(e) => {
                error!("Cannot write down the restart for the OS updates: {e:#}");
                false
            }
        };
        let restart = match self
            .updater
            .restart_unattended(self.restart_grace, asking)
            .await
        {
            Ok(RestartAnswer::Started | RestartAnswer::AlreadyUnderway) => {
                info!("Windows restarts for the OS updates");
                return Restart::Started;
            }
            Err(RestartError::Server | RestartError::NotManageable) => Restart::Never,
            Err(RestartError::NotNeeded) => Restart::NotNeeded,
            refused => {
                info!(?refused, "Windows is not restarted for the OS updates now");
                Restart::NotNow
            }
        };
        if self.queue.restarts() != before {
            if let Err(e) = self.queue.set_restarts(before) {
                error!("Cannot write down that Windows was not restarted: {e:#}");
            }
        }
        restart
    }

    /// Asks the user to restart while Windows waits for it, and again after `ASK_AGAIN`. While the
    /// agent may still restart an empty device itself, only someone signed in is asked; after that
    /// the device is asked anyway, so that the policy's deadline starts.
    async fn ask(&self, prompt: Prompt, clock: ClockReading, restart_owed: bool) -> Then {
        if self.updater.restart_coming() || (restart_owed && !self.updater.someone_signed_in()) {
            return Then::Wait(RETRY);
        }
        if let Some(asked_at) = prompt.asked_at {
            let left = asked_at + ASK_AGAIN - clock.now;
            if left > TimeDelta::zero() {
                return Then::Wait(left.to_std().unwrap_or(RETRY));
            }
        }
        match self.updater.restart_needed().await {
            Ok(()) => {}
            Err(RestartError::NotNeeded | RestartError::NotManageable) => {
                info!(request_id = %prompt.request_id, "The restart prompt is no longer owed");
                return match self.queue.set_prompt(None) {
                    Ok(()) => Then::Next,
                    Err(e) => {
                        error!("Cannot write down that no restart prompt is owed: {e:#}");
                        Then::Wait(RETRY)
                    }
                };
            }
            Err(_) => return Then::Wait(RETRY),
        }
        let asked = OsUpdateRestartStatusMessage {
            event_id: uuid::Uuid::new_v4().to_string(),
            request_id: prompt.request_id.clone(),
            machine_id: prompt.machine_id.clone(),
            at: clock.now.to_rfc3339_opts(SecondsFormat::Millis, true),
            state: OsUpdateRestartState::Asked,
            restart_now: Some(self.updater.is_workstation()),
        };
        info!(request_id = %asked.request_id, restart_now = ?asked.restart_now, "Asking the user to restart for the OS updates");
        if !self.results.publish_asked(&asked).await {
            return Then::Wait(RETRY);
        }
        (self.wake_chat)();
        sleep(self.chat_start).await;
        // The same event: a chat that showed it already skips it.
        self.results.publish_asked(&asked).await;
        let asked = Prompt {
            asked_at: Some(clock.now),
            ..prompt
        };
        match self.queue.set_prompt(Some(asked)) {
            Ok(()) => Then::Next,
            Err(e) => {
                error!("Cannot write down that the user was asked to restart: {e:#}");
                Then::Wait(RETRY)
            }
        }
    }

    fn unsent(&self) -> std::sync::MutexGuard<'_, Vec<OsUpdateInstallResultMessage>> {
        self.unsent.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Sends the results and marks the command done; one that cannot be kept for sending leaves
    /// them all to be sent again.
    async fn finish(
        &self,
        command: &InstallCommand,
        results: Vec<OsUpdateInstallResultMessage>,
    ) -> Then {
        for result in &results {
            info!(
                request_id = %result.request_id,
                identifier = %result.identifier,
                outcome = ?result.outcome,
                error_code = ?result.error_code,
                "OS update install result"
            );
            if !self.results.publish(&command.machine_id, result).await {
                *self.unsent() = results;
                return Then::Wait(RETRY);
            }
        }
        let awaits_restart = results
            .iter()
            .any(|result| result.outcome == OsUpdateInstallOutcome::RestartPending);
        let owed = restart_until(command).filter(|_| awaits_restart);
        let restart_first = results
            .iter()
            .any(|result| result.error_code.as_deref() == Some("RESTART_FIRST"));
        let prompt = (awaits_restart || restart_first).then(|| Prompt {
            machine_id: command.machine_id.clone(),
            request_id: command.request_id.clone(),
            asked_at: None,
        });
        match self.queue.finish(&command.request_id, owed, prompt) {
            Ok(()) => Then::Next,
            Err(e) => {
                error!(request_id = %command.request_id, "Cannot mark the OS update install command done; it runs again: {e:#}");
                Then::Wait(RETRY)
            }
        }
    }
}

/// Until when the agent may restart the device for the command; `None`: its user does.
fn restart_until(command: &InstallCommand) -> Option<DateTime<Utc>> {
    command.may_restart.then(|| start_bound(command))
}

impl Sink {
    /// `false`: the result is not kept anywhere and has to be sent again.
    async fn publish(&self, machine_id: &str, result: &OsUpdateInstallResultMessage) -> bool {
        match self {
            Sink::Outbox(outbox) => match serde_json::to_vec(result) {
                Ok(bytes) => {
                    let event_id = format!("{}:{}", result.request_id, result.identifier);
                    let subject = os_update_install_result_subject(machine_id);
                    outbox.publish(OUTBOX_KIND, subject, &event_id, bytes).await
                }
                Err(e) => {
                    error!("Cannot serialize an OS update install result: {e:#}");
                    true
                }
            },
            #[cfg(test)]
            Sink::Memory(published) => published.lock().unwrap().take(result),
        }
    }

    /// `false`: the prompt is not kept anywhere and has to be asked again.
    async fn publish_asked(&self, asked: &OsUpdateRestartStatusMessage) -> bool {
        match self {
            Sink::Outbox(outbox) => match serde_json::to_vec(asked) {
                Ok(bytes) => {
                    let subject = os_update_restart_status_subject(&asked.machine_id);
                    outbox
                        .publish(PROMPT_OUTBOX_KIND, subject, &asked.event_id, bytes)
                        .await
                }
                Err(e) => {
                    error!("Cannot serialize an OS update restart prompt: {e:#}");
                    true
                }
            },
            #[cfg(test)]
            Sink::Memory(published) => {
                published.lock().unwrap().prompts.push(asked.clone());
                true
            }
        }
    }
}

#[cfg(test)]
#[path = "worker_tests.rs"]
mod tests;
