use std::sync::Arc;

use chrono::Utc;
use sysinfo::System;
use tokio::time::Duration;
use tracing::info;

use super::{Begin, CommandHandler, Outcome};
use crate::models::{
    DeliveryRef, OsUpdateRestartMessage, OsUpdateRestartMode, OS_UPDATE_RESTART_KIND,
};
use crate::services::os_updates::install::{ForcedRestart, InstallQueue};
use crate::services::os_updates::update::{OsUpdater, RestartAnswer, RestartError};

/// The least warning before a restart: a user may have unsaved work, and the delivery's result
/// has to leave first.
const MIN_COUNTDOWN: Duration = Duration::from_secs(60);

/// Restarts Windows for its installed updates, whoever is signed in: a technician or the
/// policy's deadline asked for it. One that would cut off the agent's work, or comes while Windows
/// cannot be read, is written down for the install worker; its delivery is DONE then.
#[derive(Clone)]
pub struct OsUpdateRestartHandler {
    updater: Arc<OsUpdater>,
    queue: Arc<InstallQueue>,
}

impl OsUpdateRestartHandler {
    pub fn new(updater: Arc<OsUpdater>, queue: Arc<InstallQueue>) -> Self {
        Self { updater, queue }
    }

    async fn restart(&self, command: &OsUpdateRestartMessage) -> Outcome {
        let countdown = command
            .countdown_seconds
            .map_or(MIN_COUNTDOWN, |seconds| Duration::from_secs(seconds.into()))
            .max(MIN_COUNTDOWN);
        let mut answer = self.updater.restart_if_needed(countdown).await;
        if let Err(RestartError::Busy) = answer {
            // Kept only for a restart Windows waits for now, not for one it needs later.
            let needed = self.updater.restart_needed().await;
            if let Err(over @ (RestartError::NotNeeded | RestartError::NotManageable)) = needed {
                answer = Err(over);
            }
        }
        info!(request_id = %command.request_id, ?answer, "OS update restart asked for");
        match answer {
            Err(RestartError::Busy | RestartError::Unreadable) => {
                let waits = ForcedRestart {
                    request_id: command.request_id.clone(),
                    countdown_seconds: countdown.as_secs(),
                    ordered_at: Utc::now(),
                    ordered_at_uptime: System::uptime(),
                };
                self.queue.force(waits).into()
            }
            Ok(RestartAnswer::Started | RestartAnswer::AlreadyUnderway)
            | Err(RestartError::NotNeeded) => Outcome::Done,
            Ok(RestartAnswer::ShutdownScheduled) => {
                Outcome::Failed("another shutdown is already scheduled".to_string())
            }
            Err(error) => Outcome::Failed(format!("not restarted: {error:?}")),
        }
    }
}

impl CommandHandler for OsUpdateRestartHandler {
    type Command = OsUpdateRestartMessage;
    type Guard = ();

    const KIND: &'static str = OS_UPDATE_RESTART_KIND;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.{}", machine_id, OS_UPDATE_RESTART_KIND)
    }

    fn begin(&self, _command: &Self::Command) -> Begin<()> {
        Begin::Accepted(())
    }

    async fn run(
        &self,
        _machine_id: &str,
        _delivery: &DeliveryRef,
        command: Self::Command,
        _guard: (),
    ) -> Outcome {
        if !cfg!(target_os = "windows") {
            return Outcome::NotSupported(
                "the device is restarted for OS updates on Windows only".to_string(),
            );
        }
        match command.mode {
            OsUpdateRestartMode::Force => self.restart(&command).await,
            mode => Outcome::NotSupported(format!("restart mode {mode:?}")),
        }
    }
}

#[cfg(test)]
#[path = "os_update_restart_tests.rs"]
mod tests;
