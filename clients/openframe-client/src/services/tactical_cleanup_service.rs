use crate::models::installed_tool::{InstalledTool, ToolRecordState};
use crate::platform::{system_service, tactical_settings::TacticalSettings};
use crate::services::tool_ops::{ToolOpGuard, ToolOps};
use crate::services::{
    InstalledAgentMessagePublisher, InstalledToolsService, ToolRunManager, ToolUninstallService,
};
use anyhow::{bail, Result};
use std::path::PathBuf;
use tracing::{error, info, warn};

pub(crate) const TACTICAL_TOOL_AGENT_ID: &str = "tacticalrmm-agent";

/// Temporary (CU-17tkuw6hpgj): removes our TacticalRMM agent; delete with `clear_uninstallation_command` once devices are clean.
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
        // OpenFrame never installed it on Linux, where nothing here would recognise a customer's own
        if cfg!(target_os = "linux") {
            return;
        }
        let cleanup = self.clone();
        tokio::spawn(async move {
            if let Err(e) = cleanup.remove(&TacticalInstall::on_this_os()).await {
                error!(
                    "Failed to remove the leftover TacticalRMM agent, the next start tries again: {:#}",
                    e
                );
            }
        });
    }

    async fn remove(&self, install: &TacticalInstall) -> Result<()> {
        let Some(tool) = self
            .installed_tools_service
            .get_by_tool_agent_id(TACTICAL_TOOL_AGENT_ID)
            .await?
        else {
            return Ok(());
        };
        let op = self.reserve()?;
        info!("Removing the leftover TacticalRMM agent");

        let found = install.customer_file.try_exists();
        let only_ours = matches!(found, Ok(false));
        if !only_ours {
            info!(
                "The customer may have their own TacticalRMM, {} exists: {:?}, so our uninstall command is skipped: it deletes data both use",
                install.customer_file.display(),
                found
            );
            self.installed_tools_service
                .clear_uninstallation_command(TACTICAL_TOOL_AGENT_ID)
                .await?;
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
        // The uninstall deleted the record; without it no later start or release could finish what stays here
        self.installed_tools_service
            .save(InstalledTool {
                pending_install: None,
                state: ToolRecordState::Installed,
                ..tool
            })
            .await?;
        if !only_ours {
            info!("Our TacticalRMM agent removed, the one that may be the customer's is kept");
            return Ok(());
        }
        install.remove_leftovers().await?;
        self.installed_tools_service
            .delete_by_tool_agent_id(TACTICAL_TOOL_AGENT_ID)
            .await?;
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

/// What TacticalRMM's installer leaves outside our folder; `customer_file` is there only when the customer installed it.
struct TacticalInstall {
    customer_file: PathBuf,
    service: String,
    leftovers: Vec<PathBuf>,
    settings: TacticalSettings,
}

impl TacticalInstall {
    fn on_this_os() -> Self {
        if cfg!(windows) {
            let known_folder = |name, default: &str| {
                PathBuf::from(std::env::var(name).unwrap_or_else(|_| default.to_string()))
            };
            let folder = known_folder("ProgramFiles", r"C:\Program Files").join("TacticalAgent");
            Self {
                customer_file: folder.join("tacticalrmm.exe"),
                service: "tacticalrmm".into(),
                leftovers: vec![
                    folder,
                    known_folder("ProgramData", r"C:\ProgramData").join("TacticalRMM"),
                ],
                settings: TacticalSettings::of_this_device(),
            }
        } else {
            Self {
                customer_file: "/Library/LaunchDaemons/tacticalagent.plist".into(),
                service: "tacticalagent".into(),
                leftovers: vec![
                    "/opt/tacticalagent".into(),
                    "/etc/tacticalagent".into(),
                    "/var/log/tacticalagent.log".into(),
                ],
                settings: TacticalSettings::of_this_device(),
            }
        }
    }

    /// Tries every leftover; the error names those that stay.
    async fn remove_leftovers(&self) -> Result<()> {
        let mut kept = Vec::new();
        if let Err(e) = system_service::remove_service(&self.service).await {
            kept.push(format!("service {}: {e:#}", self.service));
        }
        if let Err(e) = self.settings.remove().await {
            kept.push(format!("{e:#}"));
        }
        for path in &self.leftovers {
            let removed = if path.is_dir() {
                tokio::fs::remove_dir_all(path).await
            } else {
                tokio::fs::remove_file(path).await
            };
            match removed {
                Err(e) if e.kind() != std::io::ErrorKind::NotFound => {
                    kept.push(format!("{}: {e}", path.display()));
                }
                _ => {}
            }
        }
        if !kept.is_empty() {
            bail!(
                "the agent is gone, but not all it left: {}",
                kept.join("; ")
            );
        }
        Ok(())
    }
}

#[cfg(test)]
#[path = "tactical_cleanup_service_tests.rs"]
mod tests;
