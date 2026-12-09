mod queue;
mod results;

use std::sync::Arc;
use std::time::Instant;

use chrono::{DateTime, Utc};
use tokio::sync::Notify;
use tokio::time::{sleep, Duration};
use tracing::{error, info};

use crate::models::{
    os_update_install_result_subject, OsUpdateInstallOutcome, OsUpdateInstallResultMessage,
};
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::os_updates::update::{InstallReport, OsUpdater, RestartAnswer};
use crate::services::package_manager::status_outbox::StatusOutbox;
use crate::services::result_store::ResultStore;
use crate::utils::server_clock::ServerClock;
use results::{conclude, every_update, parsed, start_bound, start_refused, Answer, Next};

pub use queue::{Accepted, InstallCommand, InstallQueue};

/// How long a command the device was too busy for waits before it is tried again.
const RETRY: Duration = Duration::from_secs(5 * 60);
/// How often the worker looks whether the backend's time is known yet.
const CLOCK_WAIT: Duration = Duration::from_secs(10);
/// Nobody is signed in when the agent restarts; the grace only lets the results leave first.
const RESTART_GRACE: Duration = Duration::from_secs(60);
const OUTBOX_KIND: &str = "os-update-install-result";

/// Installs the accepted commands one at a time, in the order they came, and sends one result per
/// update through the durable outbox. Inside a command's window it restarts Windows when an
/// update waits for it and nobody is signed in.
pub struct InstallWorker {
    queue: Arc<InstallQueue>,
    updater: Arc<OsUpdater>,
    clock: ServerClock,
    outbox: StatusOutbox,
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
            outbox: StatusOutbox::new(publisher, store, flush),
        }
    }

    pub fn start(&self) {
        info!("Starting the OS update install worker");
        tokio::spawn(run(
            self.queue.clone(),
            self.updater.clone(),
            self.clock.clone(),
            self.outbox.clone(),
        ));
    }
}

async fn run(
    queue: Arc<InstallQueue>,
    updater: Arc<OsUpdater>,
    clock: ServerClock,
    outbox: StatusOutbox,
) {
    loop {
        let Some(command) = queue.next() else {
            queue.changed().await;
            continue;
        };
        let Some(reading) = clock.read() else {
            sleep(CLOCK_WAIT).await;
            continue;
        };
        let reread = || clock.read().unwrap_or(reading);
        if let Some(reason) = start_refused(&command, reading) {
            info!(
                request_id = %command.request_id,
                reason,
                drift_s = reading.drift.num_seconds(),
                "OS update install command not started"
            );
            let results = every_update(&command, OsUpdateInstallOutcome::NotStarted, reason);
            finish(&queue, &outbox, &command, results).await;
            continue;
        }
        info!(request_id = %command.request_id, updates = command.identifiers.len(), "Installing OS updates");
        let answer = install(&updater, &command, reading.now).await;
        match conclude(&command, answer, reread()) {
            Next::Publish(results) => {
                let awaits_restart = results
                    .iter()
                    .any(|result| result.outcome == OsUpdateInstallOutcome::RestartPending);
                finish(&queue, &outbox, &command, results).await;
                if awaits_restart && start_refused(&command, reread()).is_none() {
                    restart(&updater).await;
                }
            }
            Next::RetryLater => {
                info!(request_id = %command.request_id, "OS updates cannot be installed now, trying again later");
                sleep(RETRY).await;
            }
            Next::RestartFirst => {
                let may_restart = !command.restart_asked
                    && start_refused(&command, reread()).is_none()
                    && queue.mark_restart_asked(&command.request_id).is_ok();
                if may_restart && restart(&updater).await {
                    sleep(RETRY).await;
                } else {
                    let results = every_update(
                        &command,
                        OsUpdateInstallOutcome::NotStarted,
                        "RESTART_FIRST",
                    );
                    finish(&queue, &outbox, &command, results).await;
                }
            }
        }
    }
}

async fn install(updater: &OsUpdater, command: &InstallCommand, now: DateTime<Utc>) -> Answer {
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
    let installed = updater
        .install(ids.clone(), false, Some(start_before))
        .await;
    let states = match &installed {
        Ok(_) => updater.states(ids).await.ok(),
        Err(_) => None,
    };
    Answer { installed, states }
}

/// Restarts Windows only while nobody is signed in; `true` when Windows took the restart.
async fn restart(updater: &OsUpdater) -> bool {
    match updater.restart_unattended(RESTART_GRACE).await {
        Ok(answer) => {
            info!(?answer, "Windows restarts for the OS updates");
            matches!(
                answer,
                RestartAnswer::Started | RestartAnswer::AlreadyUnderway
            )
        }
        Err(refused) => {
            info!(?refused, "Windows is not restarted for the OS updates");
            false
        }
    }
}

/// Sends the results and marks the command done.
async fn finish(
    queue: &InstallQueue,
    outbox: &StatusOutbox,
    command: &InstallCommand,
    results: Vec<OsUpdateInstallResultMessage>,
) {
    for result in results {
        info!(
            request_id = %result.request_id,
            identifier = %result.identifier,
            outcome = ?result.outcome,
            error_code = ?result.error_code,
            "OS update install result"
        );
        match serde_json::to_vec(&result) {
            Ok(bytes) => {
                let event_id = format!("{}:{}", result.request_id, result.identifier);
                outbox
                    .publish(
                        OUTBOX_KIND,
                        os_update_install_result_subject(&command.machine_id),
                        &event_id,
                        bytes,
                    )
                    .await
            }
            Err(e) => error!("Cannot serialize an OS update install result: {:#}", e),
        }
    }
    if let Err(e) = queue.finish(&command.request_id) {
        error!(request_id = %command.request_id, "Cannot mark the OS update install command done; it runs again: {:#}", e);
        sleep(RETRY).await;
    }
}
