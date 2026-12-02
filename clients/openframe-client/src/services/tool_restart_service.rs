use crate::config::service_stop::TOOL_RESTART_TIMEOUT_SECS;
use crate::models::{Installation, InstalledTool};
use crate::platform::system_service;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::InstalledToolsService;
use crate::services::ToolKillService;
use anyhow::{Context, Result};
use futures::FutureExt;
use std::panic::AssertUnwindSafe;
use std::time::Duration;
use tracing::{info, warn};

pub enum RestartOutcome {
    Restarted,
    NotInstalled,
    Busy,
}

#[derive(Clone)]
pub struct ToolRestartService {
    installed_tools_service: InstalledToolsService,
    tool_kill_service: ToolKillService,
    tool_run_manager: ToolRunManager,
    tool_ops: ToolOps,
}

impl ToolRestartService {
    pub fn new(
        installed_tools_service: InstalledToolsService,
        tool_kill_service: ToolKillService,
        tool_run_manager: ToolRunManager,
        tool_ops: ToolOps,
    ) -> Self {
        Self {
            installed_tools_service,
            tool_kill_service,
            tool_run_manager,
            tool_ops,
        }
    }

    /// Restart under the tool lock with the updating flag held; the flag is cleared exactly once on return, panic, or cancellation, and the lock is held until then.
    pub async fn restart_guarded(&self, tool_agent_id: &str) -> Result<RestartOutcome> {
        let _op = match self.tool_ops.try_lock(tool_agent_id) {
            Ok(lock) => lock.mark_busy(),
            Err(_) => return Ok(RestartOutcome::Busy),
        };
        // Hard cap so a wedged OS call can't hold the flag/lock forever and freeze callers (e.g. mesh self-heal).
        let outcome = tokio::time::timeout(
            Duration::from_secs(TOOL_RESTART_TIMEOUT_SECS),
            AssertUnwindSafe(self.restart_by_tool_agent_id(tool_agent_id)).catch_unwind(),
        )
        .await;
        match outcome {
            // May leave the tool stopped; self-heal or server-sent restarts recover it on their next cycle.
            Err(_elapsed) => Err(anyhow::anyhow!(
                "Restart of tool {} timed out after {}s",
                tool_agent_id,
                TOOL_RESTART_TIMEOUT_SECS
            )),
            Ok(Err(_panic)) => Err(anyhow::anyhow!(
                "Restart panicked for tool {}",
                tool_agent_id
            )),
            Ok(Ok(result)) => result,
        }
    }

    async fn restart_by_tool_agent_id(&self, tool_agent_id: &str) -> Result<RestartOutcome> {
        match self
            .installed_tools_service
            .get_by_tool_agent_id(tool_agent_id)
            .await?
        {
            None => {
                info!(
                    "Tool {} not present in registry, nothing to restart",
                    tool_agent_id
                );
                Ok(RestartOutcome::NotInstalled)
            }
            Some(tool) => {
                self.restart_tool(&tool)
                    .await
                    .with_context(|| format!("Failed to restart tool: {}", tool_agent_id))?;
                Ok(RestartOutcome::Restarted)
            }
        }
    }

    async fn restart_tool(&self, tool: &InstalledTool) -> Result<()> {
        let tool_agent_id = &tool.tool_agent_id;

        // Stop the tool: for Service installs this stops the OS service and kills detached children.
        info!("Stopping tool for restart: {}", tool_agent_id);
        let stopped = self
            .tool_kill_service
            .stop_installed_tool(tool, false)
            .await
            .with_context(|| format!("Failed to stop tool for restart: {}", tool_agent_id));
        if stopped.is_err() {
            if let Installation::Service { service_name, .. } = &tool.installation {
                // The failed stop may have ended the service with its restart actions off
                if let Err(e) = system_service::start_service(service_name).await {
                    warn!(service_name = %service_name, "Failed to start service after a failed stop: {e:#}");
                }
            }
        }
        stopped?;

        match &tool.installation {
            Installation::Service { service_name, .. } => {
                // Services aren't supervised by the run manager, so start them back explicitly.
                info!(service_name = %service_name, "Starting service tool back up");
                if let Err(e) = system_service::start_service(service_name).await {
                    // A start error can mean "already running" (e.g. relaunched by the OS supervisor) — verify before failing.
                    if self.tool_kill_service.is_installed_tool_running(tool).await {
                        info!(service_name = %service_name, "start_service failed but the tool is running — treating as restarted: {e:#}");
                    } else {
                        warn!(service_name = %service_name, "start_service failed, retrying once: {e:#}");
                        system_service::start_service(service_name)
                            .await
                            .with_context(|| format!("Failed to start service {}", service_name))?;
                    }
                }
            }
            _ => {
                // Supervised process: the run-manager loop relaunches it once the update flag clears.
                self.tool_run_manager
                    .run_new_tool(tool.clone())
                    .await
                    .with_context(|| {
                        format!("Failed to ensure supervision for tool: {}", tool_agent_id)
                    })?;
            }
        }

        info!("Tool {} restart triggered", tool_agent_id);
        Ok(())
    }
}

#[cfg(test)]
#[path = "tool_restart_service_tests.rs"]
mod tests;
