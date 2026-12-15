use std::sync::Arc;

use tokio::sync::Notify;
use tracing::info;

use super::{Begin, CommandHandler, Outcome};
use crate::models::{DeliveryRef, OsUpdateScanMessage, OS_UPDATE_SCAN_KIND};

/// The delivery is DONE once the OS updates report is woken; the report is the answer. An agent
/// that does not patch answers too: the backend sends the command to every device that reports.
#[derive(Clone)]
pub struct OsUpdateScanHandler {
    report: Arc<Notify>,
    /// The agent patches the device.
    patching: bool,
}

impl OsUpdateScanHandler {
    pub fn new(report: Arc<Notify>, patching: bool) -> Self {
        Self { report, patching }
    }
}

impl CommandHandler for OsUpdateScanHandler {
    type Command = OsUpdateScanMessage;
    type Guard = ();

    const KIND: &'static str = OS_UPDATE_SCAN_KIND;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.{}", machine_id, OS_UPDATE_SCAN_KIND)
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
            return Outcome::NotSupported("OS updates are reported on Windows only".to_string());
        }
        if !self.patching {
            return Outcome::NotSupported("this agent does not patch the OS".to_string());
        }
        info!(request_id = %command.request_id, "OS update scan asked for");
        self.report.notify_one();
        Outcome::Done
    }
}

#[cfg(test)]
#[path = "os_update_scan_tests.rs"]
mod tests;
