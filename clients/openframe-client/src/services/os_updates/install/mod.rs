mod queue;
mod results;

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Instant;

use chrono::{DateTime, TimeDelta, Utc};
use sysinfo::System;
use tokio::sync::Notify;
use tokio::time::{sleep, Duration};
use tracing::{error, info, warn};

use crate::models::{
    os_update_install_result_subject, OsUpdateInstallOutcome, OsUpdateInstallResultMessage,
};
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::os_updates::update::{
    Hang, InstallReport, OnHung, OsUpdater, RestartAnswer, RestartError, UpdateError,
};
use crate::services::result_store::ResultStore;
use crate::services::status_outbox::StatusOutbox;
use crate::utils::server_clock::{ClockReading, ServerClock};
use results::{
    clock_wrong, conclude, every_update, parsed, settled, start_bound, start_refused, Answer, Next,
    ANSWER_WINDOW,
};

use OsUpdateInstallOutcome::NotStarted;

pub use queue::{Accepted, ForcedRestart, InstallCommand, InstallQueue, Restarts};

/// How long a command the device was too busy for waits before it is tried again.
const RETRY: Duration = Duration::from_secs(5 * 60);
/// How long after the first time Windows did not answer it is asked again: it is busy for a moment
/// after an install. Every `RETRY` from then on, not to load it more.
const UNREAD_RETRY: Duration = Duration::from_secs(60);
/// How often the worker looks whether the backend's time is known yet.
const CLOCK_WAIT: Duration = Duration::from_secs(10);
/// How often a worker without a command looks whether Windows hangs: the agent may restart for it
/// again a day after the last time, and nothing else asks.
const HANG_CHECK: Duration = Duration::from_secs(60 * 60);
/// How often a forced restart looks whether the work it waits for has ended.
const FORCED_RETRY: Duration = Duration::from_secs(60);
/// Nobody is signed in when the agent restarts; the grace only lets the results leave first.
const RESTART_GRACE: Duration = Duration::from_secs(60);
/// A Windows that still asks for a restart this soon after one is not restarted again for it.
const STUCK_RESTART: TimeDelta = TimeDelta::hours(24);
const OUTBOX_KIND: &str = "os-update-install-result";

/// Installs the accepted commands one at a time, in the order they came, and sends one result per
/// update through the durable outbox. Where the policy lets it, it restarts Windows
/// inside the command's window when an update waits for it and nobody is signed in.
#[derive(Clone)]
pub struct InstallWorker {
    queue: Arc<InstallQueue>,
    updater: Arc<OsUpdater>,
    clock: ServerClock,
    results: Sink,
    /// The results of the next command that could not be kept for sending yet.
    unsent: Arc<Mutex<Option<Unsent>>>,
    /// Windows did not answer the last time either.
    unread: Arc<AtomicBool>,
    restart_grace: Duration,
}

#[derive(Clone)]
enum Sink {
    Outbox(Arc<StatusOutbox>),
    #[cfg(test)]
    Memory(Arc<std::sync::Mutex<tests::Published>>),
}

/// The results of a command, of which the first `kept` are in the outbox.
struct Unsent {
    results: Vec<OsUpdateInstallResultMessage>,
    kept: usize,
}

/// What the worker does after a step.
#[derive(Debug, PartialEq, Eq)]
enum Then {
    Next,
    /// Until this passes or a command comes.
    Wait(Duration),
    /// Windows hangs: the agent restarts to be free of it.
    WaitForRestart,
}

/// Whether the agent may restart Windows before a moment.
enum Allowed {
    Now,
    /// It restarted Windows lately; before that moment it may again.
    Later,
    Never,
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
    ) -> Self {
        Self {
            queue,
            updater,
            clock,
            results: Sink::Outbox(Arc::new(StatusOutbox::new(publisher, store, flush))),
            unsent: Arc::default(),
            unread: Arc::default(),
            restart_grace: RESTART_GRACE,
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
                    Then::WaitForRestart => {
                        error!("OS updates wait for the agent to restart");
                        return;
                    }
                }
            }
        });
    }

    async fn step(&self) -> Then {
        if self.updater.suspended() {
            return Then::Wait(RETRY);
        }
        match self.updater.hang() {
            Some(Hang::AgentRestarts) => return Then::WaitForRestart,
            Some(Hang::Stays) => {
                if let Some(then) = self.give_up().await {
                    return then;
                }
            }
            None => {}
        }
        let forced = self.forced_restart().await;
        match (self.work().await, forced) {
            (Then::Wait(delay), Some(look_again)) => Then::Wait(delay.min(look_again)),
            (then, _) => then,
        }
    }

    async fn work(&self) -> Then {
        let command = self.queue.next();
        if command.is_none() && self.queue.restarts().owed_until.is_none() {
            return if self.queue.is_unread() {
                Then::Wait(RETRY)
            } else {
                Then::Wait(HANG_CHECK)
            };
        }
        let Some(clock) = self.clock.read() else {
            return Then::Wait(CLOCK_WAIT);
        };
        let Some(command) = command else {
            return self.owed_restart(clock).await;
        };
        let unsent = self.unsent().take();
        if let Some(unsent) = unsent {
            return self.send(&command, unsent).await;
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
        let retry = self.retry_after(matches!(answer.installed, Err(UpdateError::Unreadable)));
        match conclude(&command, answer, clock) {
            Next::Publish(results) => self.finish(&command, results).await,
            Next::Settle(outcome, reason) => self.settle(&command, outcome, reason, clock).await,
            Next::RetryLater => {
                info!(request_id = %command.request_id, "OS updates cannot be installed now, trying again later");
                Then::Wait(retry)
            }
            Next::RestartFirst => self.restart_first(&command, clock).await,
        }
    }

    /// The restart a command ordered while the agent was busy. `Some`: it still waits, look again
    /// after that.
    async fn forced_restart(&self) -> Option<Duration> {
        let forced = self.queue.forced()?;
        let request_id = &forced.request_id;
        if forced.holds(Utc::now(), System::uptime()) {
            let countdown = Duration::from_secs(forced.countdown_seconds);
            let mut answer = self.updater.restart_if_needed(countdown).await;
            if matches!(answer, Err(RestartError::Busy)) && self.queue.next().is_some() {
                // An install that comes first may need a restart this order is not for.
                if let Err(RestartError::NotNeeded) = self.updater.restart_needed().await {
                    answer = Err(RestartError::NotNeeded);
                }
            }
            match answer {
                Err(RestartError::Busy) => return Some(FORCED_RETRY),
                Ok(RestartAnswer::ShutdownScheduled)
                | Err(RestartError::Unreadable | RestartError::Windows(_)) => {
                    warn!(%request_id, ?answer, "The forced restart cannot be made yet");
                    let unread = matches!(answer, Err(RestartError::Unreadable));
                    return Some(self.retry_after(unread));
                }
                Ok(RestartAnswer::Started | RestartAnswer::AlreadyUnderway)
                | Err(RestartError::NotNeeded) => {
                    info!(%request_id, ?answer, "The forced restart that waited is over")
                }
                Err(
                    RestartError::NotManageable | RestartError::Server | RestartError::UserSignedIn,
                ) => warn!(%request_id, ?answer, "The forced restart that waited is dropped"),
            }
        } else {
            warn!(%request_id, "The forced restart waited too long or Windows started since: it is dropped");
        }
        if let Err(e) = self.queue.drop_forced(&forced) {
            error!("Cannot write down that the forced restart is over: {e:#}");
            return Some(RETRY);
        }
        None
    }

    fn retry_after(&self, unread: bool) -> Duration {
        let again = self.unread.swap(unread, Ordering::Relaxed);
        if unread && !again {
            UNREAD_RETRY
        } else {
            RETRY
        }
    }

    /// Windows waited for no restart when the install began, so an order that came before or during it
    /// is over; the restart the install needs has a prompt and a deadline of its own.
    fn drop_order_before_install(&self) {
        let Some(forced) = self.queue.forced() else {
            return;
        };
        info!(request_id = %forced.request_id, "The forced restart was for no update of this install: it is dropped");
        if let Err(e) = self.queue.drop_forced(&forced) {
            error!("Cannot write down that the forced restart is over: {e:#}");
        }
    }

    /// Windows hangs and a restart of the agent did not help: no restart is owed any more and the
    /// next command is answered. `None`: there is no command.
    async fn give_up(&self) -> Option<Then> {
        let restarts = self.queue.restarts();
        if restarts.owed_until.is_some() {
            let none_owed = Restarts {
                owed_until: None,
                ..restarts
            };
            if let Err(e) = self.queue.set_restarts(none_owed) {
                error!("Cannot write down that no restart is owed: {e:#}");
                return Some(Then::Wait(RETRY));
            }
        }
        let command = self.queue.next()?;
        warn!(request_id = %command.request_id, "Windows Update hangs: the OS updates are given up");
        let unsent = self.unsent().take();
        let unsent = unsent.unwrap_or_else(|| Unsent {
            results: every_update(
                &command,
                OsUpdateInstallOutcome::Failed,
                "WINDOWS_UPDATE_HUNG",
            ),
            kept: 0,
        });
        Some(self.send(&command, unsent).await)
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
        if installed.is_ok() {
            self.drop_order_before_install();
        }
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
                // The next step waits for the agent's restart or gives the command up.
                Err(_) if self.updater.hang().is_some() => return Then::Next,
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
        let owed = match self.restart_allowed(owed_until, clock) {
            Allowed::Now => match self.restart(clock).await {
                Restart::Started | Restart::NotNeeded => return Then::Wait(RETRY),
                Restart::NotNow => true,
                Restart::Never => false,
            },
            Allowed::Later => true,
            Allowed::Never => false,
        };
        if owed {
            let owed = Restarts {
                owed_until,
                ..self.queue.restarts()
            };
            if let Err(e) = self.queue.set_restarts(owed) {
                error!("Cannot write down that a restart is owed: {e:#}");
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
        match self.restart_allowed(restarts.owed_until, clock) {
            Allowed::Now => match self.restart(clock).await {
                Restart::Started | Restart::NotNow => return Then::Wait(RETRY),
                Restart::NotNeeded | Restart::Never => {}
            },
            Allowed::Later => return Then::Wait(RETRY),
            Allowed::Never => {}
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
    fn restart_allowed(&self, until: Option<DateTime<Utc>>, clock: ClockReading) -> Allowed {
        let Some(until) = until.filter(|_| !clock_wrong(clock)) else {
            return Allowed::Never;
        };
        let last = self.queue.restarts().last;
        let from = last.map_or(clock.now, |last| clock.now.max(last + STUCK_RESTART));
        if from + self.restart_grace >= until {
            Allowed::Never
        } else if from > clock.now {
            Allowed::Later
        } else {
            Allowed::Now
        }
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
            Ok(RestartAnswer::Started) => {
                info!("Windows restarts for the OS updates");
                return Restart::Started;
            }
            // Someone may still cancel it: what was owed stays owed until it came.
            Ok(RestartAnswer::AlreadyUnderway) => {
                info!("Windows is about to restart already");
                Restart::Started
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

    fn unsent(&self) -> std::sync::MutexGuard<'_, Option<Unsent>> {
        self.unsent.lock().unwrap_or_else(PoisonError::into_inner)
    }

    async fn finish(
        &self,
        command: &InstallCommand,
        results: Vec<OsUpdateInstallResultMessage>,
    ) -> Then {
        self.send(command, Unsent { results, kept: 0 }).await
    }

    /// Sends the results and marks the command done; one that cannot be kept for sending leaves
    /// itself and the ones after it to be sent again.
    async fn send(&self, command: &InstallCommand, unsent: Unsent) -> Then {
        let Unsent { results, kept } = unsent;
        for (index, result) in results.iter().enumerate().skip(kept) {
            info!(
                request_id = %result.request_id,
                identifier = %result.identifier,
                outcome = ?result.outcome,
                error_code = ?result.error_code,
                "OS update install result"
            );
            if !self.results.publish(&command.machine_id, result).await {
                *self.unsent() = Some(Unsent {
                    results,
                    kept: index,
                });
                return Then::Wait(RETRY);
            }
        }
        let awaits_restart = results
            .iter()
            .any(|result| result.outcome == OsUpdateInstallOutcome::RestartPending);
        let owed = restart_until(command).filter(|_| awaits_restart);
        match self.queue.finish(&command.request_id, owed) {
            Ok(()) => Then::Next,
            Err(e) => {
                error!(request_id = %command.request_id, "Cannot mark the OS update install command done, trying again later: {e:#}");
                // Every result is in the outbox: only the mark is left.
                let kept = results.len();
                *self.unsent() = Some(Unsent { results, kept });
                Then::Wait(RETRY)
            }
        }
    }
}

/// What the updater does when Windows hangs: `restart_agent`, at most once a day.
pub fn on_hung(
    queue: Arc<InstallQueue>,
    restart_agent: impl Fn() + Send + Sync + 'static,
) -> OnHung {
    Arc::new(move || {
        let restarts = queue.take_hang_restart(Utc::now());
        if restarts {
            restart_agent();
        }
        restarts
    })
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
}

#[cfg(test)]
#[path = "worker_tests.rs"]
mod tests;
