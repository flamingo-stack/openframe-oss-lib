use std::sync::Arc;

use tokio::time::{sleep, Duration, Instant};
use tracing::info;

use super::{Begin, CommandHandler, Outcome};
use crate::models::{
    DeliveryRef, OsUpdateRestartMessage, OsUpdateRestartMode, OS_UPDATE_RESTART_KIND,
};
use crate::services::os_updates::install::{InstallQueue, Prompt};
use crate::services::os_updates::update::{OsUpdater, RestartAnswer, RestartError};

/// The least warning before a restart: a user may have unsaved work, and the delivery's result
/// has to leave first.
const MIN_COUNTDOWN: Duration = Duration::from_secs(60);
const BUSY: BusyWait = BusyWait {
    limit: Duration::from_secs(10 * 60),
    poll: Duration::from_secs(30),
};

/// How long a restart waits for work it would cut off.
#[derive(Clone, Copy)]
struct BusyWait {
    limit: Duration,
    poll: Duration,
}

/// FORCE restarts Windows for its installed updates, whoever is signed in: a technician, the
/// policy's deadline or the user's own Restart now asked for it. ASK has the user asked again.
#[derive(Clone)]
pub struct OsUpdateRestartHandler {
    updater: Arc<OsUpdater>,
    queue: Arc<InstallQueue>,
    busy: BusyWait,
}

impl OsUpdateRestartHandler {
    pub fn new(updater: Arc<OsUpdater>, queue: Arc<InstallQueue>) -> Self {
        Self {
            updater,
            queue,
            busy: BUSY,
        }
    }

    async fn restart(&self, command: &OsUpdateRestartMessage) -> Outcome {
        let countdown = command
            .countdown_seconds
            .map_or(MIN_COUNTDOWN, |seconds| Duration::from_secs(seconds.into()))
            .max(MIN_COUNTDOWN);
        let until = Instant::now() + self.busy.limit;
        loop {
            let answer = self.updater.restart_if_needed(countdown).await;
            info!(request_id = %command.request_id, ?answer, "OS update restart asked for");
            match answer {
                Err(error @ (RestartError::Busy | RestartError::Unreadable)) => {
                    sleep(self.busy.poll).await;
                    if Instant::now() >= until {
                        return Outcome::Failed(format!("not restarted: {error:?}"));
                    }
                }
                Ok(RestartAnswer::Started | RestartAnswer::AlreadyUnderway)
                | Err(RestartError::NotNeeded) => return Outcome::Done,
                Ok(RestartAnswer::ShutdownScheduled) => {
                    return Outcome::Failed("another shutdown is already scheduled".to_string())
                }
                Err(error) => return Outcome::Failed(format!("not restarted: {error:?}")),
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
            OsUpdateRestartMode::Force => self.restart(&command).await,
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
