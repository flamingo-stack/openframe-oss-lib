use std::collections::HashMap;
use std::panic::AssertUnwindSafe;
use std::sync::Arc;
use std::time::Duration;

use anyhow::Result;
use futures::FutureExt;
use tokio::time::{sleep, Instant};
use tracing::{error, info, warn};

use crate::models::{ToolInstallationMessage, ToolRecordState};
use crate::services::deactivation_service::DeactivationService;
use crate::services::tool_installation_service::ToolInstallationService;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_os_gate::ToolChange;
use crate::services::tool_run_manager::ClientUpdatePending;
use crate::services::{InstalledToolsService, ToolKillService};

/// Wait before the first replay of a failed install.
const FIRST_RETRY_DELAY: Duration = Duration::from_secs(10 * 60);
/// Cap on the doubling wait, so an install that keeps failing settles to a slow retry.
const MAX_RETRY_DELAY: Duration = Duration::from_secs(6 * 60 * 60);

/// When a tool's next replay is due and how many replays have failed; each tool keeps its own.
struct Schedule {
    due: Instant,
    delay: Duration,
    failures: u32,
}

/// Replays the saved install message of a tool whose (re)install failed midway and left its record Installing.
#[derive(Clone)]
pub struct ToolInstallRetryService {
    installation: ToolInstallationService,
    installed_tools: InstalledToolsService,
    tool_kill: ToolKillService,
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
            tool_kill: ToolKillService::new(),
            tool_ops,
            client_update,
            deactivation,
        }
    }

    pub fn start(&self) {
        tokio::spawn(self.clone().retry_loop(FIRST_RETRY_DELAY));
    }

    async fn retry_loop(self, first_delay: Duration) {
        // Often enough that each tool's own delay holds to within a minute
        let tick = first_delay.min(Duration::from_secs(60));
        let mut schedules = HashMap::new();
        loop {
            sleep(tick).await;
            if self.deactivation.is_suspended() {
                continue;
            }
            if AssertUnwindSafe(self.retry_due(&mut schedules, first_delay))
                .catch_unwind()
                .await
                .is_err()
            {
                error!("Retrying pending installs panicked");
            }
        }
    }

    /// Replays each tool left Installing with a saved install whose own delay has passed.
    async fn retry_due(&self, schedules: &mut HashMap<String, Schedule>, first_delay: Duration) {
        let records = match self.installed_tools.get_all().await {
            Ok(records) => records,
            Err(e) => {
                warn!("Failed to read the tool records: {:#}", e);
                return;
            }
        };
        let pending: Vec<String> = records
            .into_iter()
            .filter(|r| r.state == ToolRecordState::Installing && r.pending_install.is_some())
            .map(|r| r.tool_agent_id)
            .collect();
        schedules.retain(|id, _| pending.contains(id));
        for tool_agent_id in pending {
            let now = Instant::now();
            let schedule = schedules
                .entry(tool_agent_id.clone())
                .or_insert_with(|| Schedule {
                    due: now + first_delay,
                    delay: first_delay,
                    failures: 0,
                });
            if now < schedule.due {
                continue;
            }
            match self.retry(&tool_agent_id).await {
                Ok(true) => {
                    schedules.remove(&tool_agent_id);
                }
                Ok(false) => {}
                Err(e) => {
                    schedule.failures += 1;
                    schedule.delay = (schedule.delay * 2).min(MAX_RETRY_DELAY);
                    schedule.due = Instant::now() + schedule.delay;
                    warn!(
                        "Retry {} of the unfinished install of {} failed, next retry in {} min: {:#}",
                        schedule.failures,
                        tool_agent_id,
                        schedule.delay.as_secs() / 60,
                        e
                    );
                }
            }
        }
    }

    /// Replays one saved install under the tool's lock: true once nothing is left to retry, false when the tool is busy.
    async fn retry(&self, tool_agent_id: &str) -> Result<bool> {
        let op = match self
            .client_update
            .reserve_tool(&self.tool_ops, tool_agent_id)
        {
            Ok(op) => op,
            Err(reason) => {
                info!("Pending install of {} waits: {}", tool_agent_id, reason);
                return Ok(false);
            }
        };
        // Re-read under the lock: an install or uninstall may have finished since the list was read
        let record = match self
            .installed_tools
            .get_by_tool_agent_id(tool_agent_id)
            .await?
        {
            Some(record) if record.state == ToolRecordState::Installing => record,
            _ => return Ok(true),
        };
        let Some(pending) = record.pending_install.clone() else {
            return Ok(true);
        };
        // A late failure (e.g. the install command timing out) can leave a working agent that a replay would uninstall
        if self.tool_kill.is_installed_tool_running(&record).await {
            info!(
                "Tool {} is running, marking its unfinished install Installed",
                tool_agent_id
            );
            self.installed_tools
                .set_state(tool_agent_id, ToolRecordState::Installed)
                .await?;
            return Ok(true);
        }
        let message = match serde_json::from_value::<ToolInstallationMessage>(pending) {
            Ok(message) => message,
            Err(e) => {
                warn!(
                    "Dropping unreadable pending install of {}: {:#}",
                    tool_agent_id, e
                );
                self.clear_pending(tool_agent_id).await;
                return Ok(true);
            }
        };
        warn!("Retrying the unfinished install of {}", tool_agent_id);
        // A success saves the record Installed with the message kept; a refusal (e.g. NotSupported) will not change on replay
        if let ToolChange::NotSupported(_) = self.installation.install_reserved(message, op).await?
        {
            self.clear_pending(tool_agent_id).await;
        }
        Ok(true)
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
