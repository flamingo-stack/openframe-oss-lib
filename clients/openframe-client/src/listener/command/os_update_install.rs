use std::sync::Arc;

use tracing::info;

use super::{Begin, CommandHandler, Outcome};
use crate::models::{DeliveryRef, OsUpdateInstallMessage, OS_UPDATE_INSTALL_KIND};
use crate::services::os_updates::install::{Accepted, InstallQueue};
use crate::services::result_store::now_secs;
use crate::utils::server_clock::ServerClock;

/// Takes install commands in: the delivery is DONE once the command is written down; the
/// install and its per-update results follow on their own stream.
#[derive(Clone)]
pub struct OsUpdateInstallHandler {
    queue: Arc<InstallQueue>,
    clock: ServerClock,
}

impl OsUpdateInstallHandler {
    pub fn new(queue: Arc<InstallQueue>, clock: ServerClock) -> Self {
        Self { queue, clock }
    }
}

impl CommandHandler for OsUpdateInstallHandler {
    type Command = OsUpdateInstallMessage;
    type Guard = ();

    const KIND: &'static str = OS_UPDATE_INSTALL_KIND;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.{}", machine_id, OS_UPDATE_INSTALL_KIND)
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
            return Outcome::NotSupported("OS updates are installed on Windows only".to_string());
        }
        let request_id = command.request_id.clone();
        let now = self
            .clock
            .read()
            .and_then(|clock| u64::try_from(clock.now.timestamp()).ok())
            .unwrap_or_else(now_secs);
        match self.queue.accept(machine_id, command, now) {
            Ok(Accepted::New) => {
                info!(%request_id, "OS update install command accepted");
                Outcome::Done
            }
            Ok(Accepted::AlreadyPending) => {
                info!(%request_id, "OS update install command sent again while it waits");
                Outcome::Done
            }
            Ok(Accepted::AlreadyFinished) => {
                info!(%request_id, "OS update install command sent again after it finished");
                Outcome::Done
            }
            Err(e) => Outcome::Failed(format!("{e:#}")),
        }
    }
}

#[cfg(test)]
#[path = "os_update_install_tests.rs"]
mod tests;
