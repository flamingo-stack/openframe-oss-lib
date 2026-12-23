use std::sync::Arc;

use chrono::Utc;
use sysinfo::System;
use tokio::time::Duration;
use tracing::{error, info};

use super::{Begin, CommandHandler, Outcome};
use crate::models::{
    DeliveryRef, OsUpdateRestartMessage, OsUpdateRestartMode, OS_UPDATE_RESTART_KIND,
};
use crate::services::os_updates::install::{ForcedRestart, InstallQueue, Prompt};
use crate::services::os_updates::update::{OsUpdater, RestartAnswer, RestartError};
use crate::utils::server_clock::ServerClock;

/// The least warning before a restart: a user may have unsaved work, and the delivery's result
/// has to leave first.
const MIN_COUNTDOWN: Duration = Duration::from_secs(60);

/// FORCE restarts Windows for its installed updates, whoever is signed in: a technician, the
/// policy's deadline or the user's own Restart now asked for it. One that would cut off the agent's
/// work, or comes while Windows cannot be read, is written down for the install worker; its delivery
/// is DONE then. ASK has the user asked again.
#[derive(Clone)]
pub struct OsUpdateRestartHandler {
    updater: Arc<OsUpdater>,
    queue: Arc<InstallQueue>,
    clock: ServerClock,
}

impl OsUpdateRestartHandler {
    pub fn new(updater: Arc<OsUpdater>, queue: Arc<InstallQueue>, clock: ServerClock) -> Self {
        Self {
            updater,
            queue,
            clock,
        }
    }

    /// The backend asks no more after a restart order: the agent does, if Windows is not restarted.
    fn ask_again(&self) {
        if let Err(e) = self.queue.ask_again() {
            error!("Cannot write down that the user is asked again: {e:#}");
        }
    }

    async fn restart(&self, machine_id: &str, command: &OsUpdateRestartMessage) -> Outcome {
        let backend_now = self.clock.read().map_or_else(Utc::now, |clock| clock.now);
        if let Some(until) = command.valid_until.filter(|until| backend_now >= *until) {
            info!(request_id = %command.request_id, %until, "OS update restart came too late, not made");
            return Outcome::Failed(format!("expired at {until}"));
        }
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
                    valid_until: command.valid_until,
                    machine_id: Some(machine_id.to_string()),
                };
                self.queue.force(waits).into()
            }
            Ok(RestartAnswer::Started | RestartAnswer::AlreadyUnderway) => {
                self.ask_again();
                Outcome::Done
            }
            Err(RestartError::NotNeeded) => Outcome::Done,
            refused => {
                self.ask_again();
                Outcome::Failed(match refused {
                    Ok(_) => "another shutdown is already scheduled".to_string(),
                    Err(error) => format!("not restarted: {error:?}"),
                })
            }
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
        machine_id: &str,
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
            OsUpdateRestartMode::Force => self.restart(machine_id, &command).await,
            OsUpdateRestartMode::Ask => {
                let prompt = Prompt {
                    machine_id: machine_id.to_string(),
                    request_id: command.request_id,
                    event_id: None,
                    sent: false,
                    seen_at: None,
                };
                self.queue.set_prompt(Some(prompt)).into()
            }
            mode => Outcome::NotSupported(format!("restart mode {mode:?}")),
        }
    }
}

#[cfg(test)]
#[path = "os_update_restart_tests.rs"]
mod tests;
