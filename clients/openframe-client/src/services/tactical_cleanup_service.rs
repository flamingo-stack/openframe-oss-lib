use crate::platform::system_service;
use crate::services::tool_ops::{ToolOpGuard, ToolOps};
use crate::services::{
    InstalledAgentMessagePublisher, InstalledToolsService, ToolRunManager, ToolUninstallService,
};
use anyhow::Result;
use std::path::{Path, PathBuf};
use tracing::{error, info, warn};

pub(crate) const TACTICAL_TOOL_AGENT_ID: &str = "tacticalrmm-agent";
const TACTICAL_SERVICE: &str = "tacticalrmm";

/// Removes the decommissioned TacticalRMM agent OpenFrame installed. Temporary: delete once the known devices are clean (CU-17tkuw6hpgj).
#[derive(Clone)]
pub struct TacticalCleanupService {
    installed_tools_service: InstalledToolsService,
    tool_uninstall_service: ToolUninstallService,
    tool_ops: ToolOps,
    tool_run_manager: ToolRunManager,
    installed_agent_publisher: InstalledAgentMessagePublisher,
}

impl TacticalCleanupService {
    pub fn new(
        installed_tools_service: InstalledToolsService,
        tool_uninstall_service: ToolUninstallService,
        tool_ops: ToolOps,
        tool_run_manager: ToolRunManager,
        installed_agent_publisher: InstalledAgentMessagePublisher,
    ) -> Self {
        Self {
            installed_tools_service,
            tool_uninstall_service,
            tool_ops,
            tool_run_manager,
            installed_agent_publisher,
        }
    }

    pub fn start(&self) {
        let cleanup = self.clone();
        tokio::spawn(async move {
            if let Err(e) = cleanup.remove(&customer_agent_path()).await {
                error!(
                    "Failed to remove the leftover TacticalRMM agent, the next start tries again: {:#}",
                    e
                );
            }
        });
    }

    async fn remove(&self, customer_agent: &Path) -> Result<()> {
        if self
            .installed_tools_service
            .get_by_tool_agent_id(TACTICAL_TOOL_AGENT_ID)
            .await?
            .is_none()
        {
            return Ok(());
        }
        let op = self.reserve()?;
        info!("Removing the leftover TacticalRMM agent");

        match customer_agent.try_exists() {
            Ok(false) => {
                if let Err(e) = system_service::remove_service(TACTICAL_SERVICE).await {
                    warn!(
                        "Failed to remove the {} service, whose program is gone: {:#}",
                        TACTICAL_SERVICE, e
                    );
                }
            }
            found => {
                info!(
                    "The customer may have their own TacticalRMM at {} (exists: {:?}), skipping the uninstall command: it deletes data both use",
                    customer_agent.display(),
                    found
                );
                self.installed_tools_service
                    .clear_uninstallation_command(TACTICAL_TOOL_AGENT_ID)
                    .await?;
            }
        }

        if let Err(e) = self.uninstall(op).await {
            warn!(
                "Failed to uninstall TacticalRMM, trying again without its uninstall command: {:#}",
                e
            );
            self.installed_tools_service
                .clear_uninstallation_command(TACTICAL_TOOL_AGENT_ID)
                .await?;
            self.uninstall(self.reserve()?).await?;
        }
        info!("Leftover TacticalRMM agent removed");
        Ok(())
    }

    fn reserve(&self) -> Result<ToolOpGuard> {
        self.tool_run_manager
            .client_update_pending()
            .reserve_tool(&self.tool_ops, TACTICAL_TOOL_AGENT_ID)
            .map_err(anyhow::Error::msg)
    }

    async fn uninstall(&self, op: ToolOpGuard) -> Result<()> {
        self.tool_uninstall_service
            .uninstall_reserved(
                TACTICAL_TOOL_AGENT_ID,
                op,
                &self.tool_run_manager,
                &self.installed_agent_publisher,
            )
            .await
    }
}

/// Where TacticalRMM's own Windows installer puts the agent; never there on macOS, where the uninstall command deletes nothing shared.
fn customer_agent_path() -> PathBuf {
    let program_files =
        std::env::var("ProgramFiles").unwrap_or_else(|_| r"C:\Program Files".to_string());
    PathBuf::from(program_files).join(r"TacticalAgent\tacticalrmm.exe")
}

// Not on Windows, where the code under test would delete a real `tacticalrmm` service.
#[cfg(all(test, unix))]
#[path = "tactical_cleanup_service_tests.rs"]
mod tests;
