use std::panic::AssertUnwindSafe;
use std::sync::Arc;
use std::time::Duration;

use futures::FutureExt;
use tokio::time::sleep;
use tracing::{error, info, warn};

use crate::models::{ToolInstallationMessage, ToolRecordState};
use crate::services::deactivation_service::DeactivationService;
use crate::services::tool_installation_service::ToolInstallationService;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ClientUpdatePending;
use crate::services::InstalledToolsService;

/// Wait before the first replay of a failed install, and between checks while nothing fails.
const FIRST_RETRY_DELAY: Duration = Duration::from_secs(10 * 60);
/// Cap on the doubling wait, so an install that keeps failing settles to a slow retry.
const MAX_RETRY_DELAY: Duration = Duration::from_secs(6 * 60 * 60);

/// Replays the saved install message of a tool whose (re)install failed midway and left its record Installing.
#[derive(Clone)]
pub struct ToolInstallRetryService {
    installation: ToolInstallationService,
    installed_tools: InstalledToolsService,
    tool_ops: ToolOps,
    client_update: ClientUpdatePending,
    deactivation: Arc<DeactivationService>,
}

impl ToolInstallRetryService {
    pub fn new(
        installation: ToolInstallationService,
        installed_tools: InstalledToolsService,
        tool_ops: ToolOps,
        client_update: ClientUpdatePending,
        deactivation: Arc<DeactivationService>,
    ) -> Self {
        Self {
            installation,
            installed_tools,
            tool_ops,
            client_update,
            deactivation,
        }
    }

    pub fn start(&self) {
        tokio::spawn(self.clone().retry_loop(FIRST_RETRY_DELAY));
    }

    async fn retry_loop(self, first_delay: Duration) {
        let mut delay = first_delay;
        loop {
            sleep(delay).await;
            if self.deactivation.is_suspended() {
                continue;
            }
            let settled = AssertUnwindSafe(self.retry_pending())
                .catch_unwind()
                .await
                .unwrap_or_else(|_| {
                    error!("Retrying pending installs panicked");
                    false
                });
            delay = if settled {
                first_delay
            } else {
                (delay * 2).min(MAX_RETRY_DELAY)
            };
        }
    }

    /// Replays the saved message of each tool still Installing; false when one failed.
    async fn retry_pending(&self) -> bool {
        let records = match self.installed_tools.get_all().await {
            Ok(records) => records,
            Err(e) => {
                warn!("Failed to read the tool records: {:#}", e);
                return false;
            }
        };
        let mut settled = true;
        for record in records {
            if record.state != ToolRecordState::Installing || record.pending_install.is_none() {
                continue;
            }
            let tool_agent_id = record.tool_agent_id;
            let op = match self
                .client_update
                .reserve_tool(&self.tool_ops, &tool_agent_id)
            {
                Ok(op) => op,
                Err(reason) => {
                    info!("Pending install of {} waits: {}", tool_agent_id, reason);
                    continue;
                }
            };
            // Re-read under the lock: an install or uninstall may have finished since the list was read
            let pending = match self
                .installed_tools
                .get_by_tool_agent_id(&tool_agent_id)
                .await
            {
                Ok(Some(r)) if r.state == ToolRecordState::Installing => r.pending_install,
                Ok(_) => None,
                Err(e) => {
                    warn!("Failed to read the record of {}: {:#}", tool_agent_id, e);
                    settled = false;
                    continue;
                }
            };
            let Some(pending) = pending else {
                continue;
            };
            let message = match serde_json::from_value::<ToolInstallationMessage>(pending) {
                Ok(message) => message,
                Err(e) => {
                    warn!(
                        "Dropping unreadable pending install of {}: {:#}",
                        tool_agent_id, e
                    );
                    self.clear_pending(&tool_agent_id).await;
                    continue;
                }
            };
            warn!("Retrying the unfinished install of {}", tool_agent_id);
            match self.installation.install_reserved(message, op).await {
                // A success saves the record Installed; a refusal (e.g. NotSupported) will not change on replay
                Ok(_) => self.clear_pending(&tool_agent_id).await,
                Err(e) => {
                    warn!("Retried install of {} failed: {:#}", tool_agent_id, e);
                    settled = false;
                }
            }
        }
        settled
    }

    async fn clear_pending(&self, tool_agent_id: &str) {
        if let Err(e) = self
            .installed_tools
            .clear_pending_install(tool_agent_id)
            .await
        {
            warn!(
                "Failed to clear the pending install of {}: {:#}",
                tool_agent_id, e
            );
        }
    }
}

#[cfg(test)]
#[path = "tool_install_retry_service_tests.rs"]
mod tests;
