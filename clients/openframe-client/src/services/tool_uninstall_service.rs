#[cfg(target_os = "macos")]
use crate::models::CHAT_TOOL_AGENT_ID;
use crate::models::{Installation, InstalledTool};
#[cfg(target_os = "windows")]
use crate::platform::file_lock::log_file_lock_info;
use crate::platform::process_command::tokio_command;
use crate::platform::system_service;
#[cfg(target_os = "macos")]
use crate::platform::user_session::user_homes;
use crate::platform::{orbit_dir, remove_directory_with_retry, DirectoryManager};
#[cfg(target_os = "macos")]
use crate::platform::{remove_app_bundle, remove_chat_notifiers};
use crate::services::installed_agent_message_publisher::InstalledAgentMessagePublisher;
use crate::services::tool_connection_service::ToolConnectionService;
use crate::services::tool_ops::ToolOpGuard;
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::InstalledToolsService;
use crate::services::ToolCommandParamsResolver;
use crate::services::ToolKillService;
use anyhow::{Context, Result};
use std::process::Stdio;
use std::time::Instant;
use tokio::io::AsyncReadExt;
use tracing::{info, warn};

const UNINSTALL_COMMAND_TIMEOUT_SECS: u64 = 90;
const OUTPUT_DRAIN_TIMEOUT_SECS: u64 = 5;

type OutputReader = Option<tokio::task::JoinHandle<()>>;

async fn drain_command_output(stdout: OutputReader, stderr: OutputReader, tool_agent_id: &str) {
    for (handle, stream) in [(stdout, "stdout"), (stderr, "stderr")] {
        let Some(mut handle) = handle else { continue };
        if tokio::time::timeout(
            tokio::time::Duration::from_secs(OUTPUT_DRAIN_TIMEOUT_SECS),
            &mut handle,
        )
        .await
        .is_err()
        {
            warn!(
                "{} of uninstall command for {} still open after {}s (child likely left a process holding the pipe); abandoning it",
                stream, tool_agent_id, OUTPUT_DRAIN_TIMEOUT_SECS
            );
            handle.abort();
        }
    }
}

async fn stream_command_output<R>(pipe: R, tool_agent_id: String, stream: &'static str)
where
    R: AsyncReadExt + Unpin,
{
    let mut pipe = pipe;
    let mut chunk = [0u8; 1024];
    let mut line: Vec<u8> = Vec::new();

    loop {
        match pipe.read(&mut chunk).await {
            Ok(0) => break,
            Ok(read) => {
                for &byte in &chunk[..read] {
                    if byte == b'\n' || byte == b'\r' {
                        emit_command_line(&mut line, &tool_agent_id, stream);
                    } else {
                        line.push(byte);
                    }
                }
            }
            Err(e) => {
                warn!(
                    "Failed reading {} of uninstall command for {}: {}",
                    stream, tool_agent_id, e
                );
                break;
            }
        }
    }

    emit_command_line(&mut line, &tool_agent_id, stream);
}

fn emit_command_line(line: &mut Vec<u8>, tool_agent_id: &str, stream: &'static str) {
    if line.is_empty() {
        return;
    }
    let text = String::from_utf8_lossy(line);
    let text = text.trim();
    if !text.is_empty() {
        info!("[uninstall {} {}] {}", tool_agent_id, stream, text);
    }
    line.clear();
}

#[derive(Debug, Default)]
pub struct ToolsUninstalled {
    pub failed: Vec<String>,
}

impl ToolsUninstalled {
    pub fn fleet_left_installed(&self) -> bool {
        self.failed
            .iter()
            .any(|tool_agent_id| is_fleet(tool_agent_id))
    }
}

fn is_fleet(tool_agent_id: &str) -> bool {
    tool_agent_id.to_lowercase().contains("fleet")
}

#[derive(Clone)]
pub struct ToolUninstallService {
    installed_tools_service: InstalledToolsService,
    command_params_resolver: ToolCommandParamsResolver,
    tool_kill_service: ToolKillService,
    directory_manager: DirectoryManager,
    tool_connection_service: ToolConnectionService,
    #[cfg(target_os = "macos")]
    test_user_homes: Option<Vec<std::path::PathBuf>>,
}

impl ToolUninstallService {
    pub fn new(
        installed_tools_service: InstalledToolsService,
        command_params_resolver: ToolCommandParamsResolver,
        tool_kill_service: ToolKillService,
        directory_manager: DirectoryManager,
        tool_connection_service: ToolConnectionService,
    ) -> Self {
        Self {
            installed_tools_service,
            command_params_resolver,
            tool_kill_service,
            directory_manager,
            tool_connection_service,
            #[cfg(target_os = "macos")]
            test_user_homes: None,
        }
    }

    #[cfg(all(test, target_os = "macos"))]
    pub(crate) fn with_user_homes_for_tests(mut self, homes: Vec<std::path::PathBuf>) -> Self {
        self.test_user_homes = Some(homes);
        self
    }

    #[tracing::instrument(skip_all, fields(tool_id = %tool_agent_id))]
    pub async fn uninstall_reserved(
        &self,
        tool_agent_id: &str,
        _op: ToolOpGuard,
        tool_run_manager: &ToolRunManager,
        installed_agent_publisher: &InstalledAgentMessagePublisher,
    ) -> Result<()> {
        let Some(tool) = self
            .installed_tools_service
            .get_by_tool_agent_id(tool_agent_id)
            .await?
        else {
            info!(
                "Tool {} is not installed, nothing to uninstall",
                tool_agent_id
            );
            return Ok(());
        };

        // An uninstall that fails midway must not let the retry service reinstall the tool
        if let Err(e) = self
            .installed_tools_service
            .clear_pending_install(tool_agent_id)
            .await
        {
            warn!(
                "Failed to clear the pending install of {}: {:#}",
                tool_agent_id, e
            );
        }

        self.uninstall_tool_and_service(&tool).await?;

        let tool_folder = self.directory_manager.get_tool_folder(tool_agent_id);
        self.tool_kill_service
            .stop_tool_by_path(&tool_folder.to_string_lossy())
            .await
            .with_context(|| {
                format!(
                    "Processes under {} could not be stopped",
                    tool_folder.display()
                )
            })?;
        remove_directory_with_retry(&tool_folder, 5)
            .await
            .with_context(|| format!("Failed to remove {}", tool_folder.display()))?;
        remove_fleet_orbit_state(&self.tool_kill_service, tool_agent_id).await;
        let enroll_secret = self
            .command_params_resolver
            .enroll_secret_path(tool_agent_id);
        if let Err(e) = std::fs::remove_file(&enroll_secret) {
            if e.kind() != std::io::ErrorKind::NotFound {
                warn!("Failed to remove {}: {}", enroll_secret.display(), e);
            }
        }

        if let Err(e) = self
            .tool_connection_service
            .delete_by_tool_agent_id(tool_agent_id)
            .await
        {
            warn!("Failed to remove tool connection: {:#}", e);
        }
        self.installed_tools_service
            .delete_by_tool_agent_id(tool_agent_id)
            .await
            .context("Failed to remove the installed tool record")?;
        for agent_type in
            std::iter::once(&tool.tool_agent_id).chain(tool.assets.iter().map(|a| &a.id))
        {
            installed_agent_publisher.withdraw(agent_type).await;
        }
        tool_run_manager.clear_running_tool(tool_agent_id).await;
        info!("Tool {} uninstalled", tool_agent_id);
        Ok(())
    }

    /// Uninstall all installed tools by running their uninstallation commands
    pub async fn uninstall_all(&self) -> Result<ToolsUninstalled> {
        info!("Starting uninstallation of all installed tools");

        let installed_tools = self
            .installed_tools_service
            .get_all()
            .await
            .context("Failed to retrieve installed tools")?;

        if installed_tools.is_empty() {
            info!("No installed tools found to uninstall");
            return Ok(ToolsUninstalled::default());
        }

        info!(
            "Found {} installed tools to uninstall",
            installed_tools.len()
        );

        let mut uninstalled = ToolsUninstalled::default();
        for tool in installed_tools {
            info!("Processing uninstallation for tool: {}", tool.tool_agent_id);

            if let Err(e) = self.uninstall_tool_and_service(&tool).await {
                warn!(
                    "Failed to uninstall tool {} (continuing with remaining tools): {:#}",
                    tool.tool_agent_id, e
                );
                uninstalled.failed.push(tool.tool_agent_id.clone());
                continue;
            }

            info!("Successfully uninstalled tool: {}", tool.tool_agent_id);
        }

        if uninstalled.failed.is_empty() {
            info!("All tools uninstalled successfully");
        } else {
            warn!("Tools left installed: {:?}", uninstalled.failed);
        }
        Ok(uninstalled)
    }

    async fn uninstall_tool_and_service(&self, tool: &InstalledTool) -> Result<()> {
        let result = self.uninstall_tool(tool).await;
        if let Installation::Service { service_name, .. } = &tool.installation {
            if let Err(e) = system_service::remove_service(service_name).await {
                warn!(
                    "Failed to remove leftover service {} of tool {}: {:#}",
                    service_name, tool.tool_agent_id, e
                );
            }
        }
        result
    }

    /// Uninstall a single tool by running its uninstallation command
    ///
    /// Fails immediately if any step fails (stop process, run uninstall command, remove files)
    #[tracing::instrument(skip_all, fields(tool_id = %tool.tool_agent_id))]
    async fn uninstall_tool(&self, tool: &crate::models::InstalledTool) -> Result<()> {
        let tool_agent_id = &tool.tool_agent_id;

        // Stop the tool process before uninstalling - fail if we can't stop it
        info!(
            "Stopping tool process before uninstallation: {}",
            tool_agent_id
        );
        self.stop_tool_process(tool)
            .await
            .with_context(|| format!("Failed to stop tool process for: {}", tool_agent_id))?;

        // TODO: make this stop from fleet orbit side or using asset path
        // Now it's dirty solution to stop osquery manually
        if is_fleet(&tool.tool_agent_id) {
            info!("Stopping osqueryd for tool: {}", tool_agent_id);
            self.tool_kill_service
                .stop_asset("osqueryd", tool_agent_id)
                .await
                .with_context(|| format!("Failed to stop tool process for: {}", tool_agent_id))?;
            info!("Successfully stopped osqueryd for tool: {}", tool_agent_id);
        } else {
            info!("Not stopping osqueryd for tool: {}", tool_agent_id);
        }

        // Check if uninstallation command is provided
        let uninstall_args = match &tool.uninstallation_command_args {
            Some(args) if !args.is_empty() => args,
            _ => {
                info!(
                    "No uninstallation command provided for tool: {}",
                    tool_agent_id
                );
                self.cleanup_gui_app_bundle(tool).await;
                self.cleanup_gui_app_autorun(tool);
                return Ok(());
            }
        };

        // Process command parameters (replace placeholders)
        let processed_args = self
            .command_params_resolver
            .process(tool_agent_id, uninstall_args.clone())
            .context("Failed to process uninstallation command parameters")?;

        let agent_path = self
            .directory_manager
            .get_tool_executable_path(tool_agent_id, tool.installation.executable_path());

        if !agent_path.exists() {
            warn!(
                "Tool agent executable not found at {}, skipping uninstallation command",
                agent_path.display()
            );
            self.cleanup_gui_app_bundle(tool).await;
            self.cleanup_gui_app_autorun(tool);
            return Ok(());
        }

        info!(
            "Running uninstallation command for tool: {}: {}",
            tool_agent_id,
            agent_path.display()
        );

        // Execute uninstallation command
        let mut cmd = tokio_command(&agent_path);
        cmd.args(&processed_args);
        cmd.kill_on_drop(true);
        cmd.stdout(Stdio::piped());
        cmd.stderr(Stdio::piped());

        let started = Instant::now();
        let mut child = cmd
            .spawn()
            .inspect_err(|_e| {
                #[cfg(target_os = "windows")]
                log_file_lock_info(
                    _e,
                    &agent_path.to_string_lossy(),
                    "execute uninstallation command",
                );
            })
            .context("Failed to execute uninstallation command")?;

        let stdout_reader = child.stdout.take().map(|pipe| {
            tokio::spawn(stream_command_output(
                pipe,
                tool_agent_id.to_string(),
                "stdout",
            ))
        });
        let stderr_reader = child.stderr.take().map(|pipe| {
            tokio::spawn(stream_command_output(
                pipe,
                tool_agent_id.to_string(),
                "stderr",
            ))
        });

        let wait_result = tokio::time::timeout(
            tokio::time::Duration::from_secs(UNINSTALL_COMMAND_TIMEOUT_SECS),
            child.wait(),
        )
        .await;

        let status = match wait_result {
            Ok(Ok(status)) => {
                drain_command_output(stdout_reader, stderr_reader, tool_agent_id).await;
                status
            }
            Ok(Err(e)) => {
                drain_command_output(stdout_reader, stderr_reader, tool_agent_id).await;
                return Err(e).context("Failed to wait for uninstallation command");
            }
            Err(_) => {
                let _ = child.kill().await;
                drain_command_output(stdout_reader, stderr_reader, tool_agent_id).await;
                return Err(anyhow::anyhow!(
                    "Uninstallation command for {} timed out after {}s (last output above)",
                    tool_agent_id,
                    UNINSTALL_COMMAND_TIMEOUT_SECS
                ));
            }
        };

        if !status.success() {
            // Fail immediately if uninstall command returns non-zero exit code
            return Err(anyhow::anyhow!(
                "Uninstallation command for {} exited with status: {} after {:?} (output above)",
                tool_agent_id,
                status,
                started.elapsed()
            ));
        }

        info!(
            "Uninstallation command executed successfully for tool: {} in {:?}",
            tool_agent_id,
            started.elapsed()
        );

        // Cleanup any remaining processes after uninstall command (some tools spawn detached processes)
        self.cleanup_tool_processes(tool).await;

        // Cleanup GUI app bundle if applicable
        self.cleanup_gui_app_bundle(tool).await;

        // Remove the GuiApp from autorun if applicable
        self.cleanup_gui_app_autorun(tool);

        Ok(())
    }

    async fn stop_tool_process(&self, tool: &InstalledTool) -> Result<()> {
        self.tool_kill_service.stop_installed_tool(tool, true).await
    }

    async fn cleanup_tool_processes(&self, tool: &InstalledTool) {
        let agent_path = self
            .directory_manager
            .get_tool_executable_path(&tool.tool_agent_id, tool.installation.executable_path())
            .to_string_lossy()
            .to_string();

        info!(
            "Cleaning up processes for tool {} by path: {}",
            tool.tool_agent_id, agent_path
        );

        if let Err(e) = self.tool_kill_service.stop_tool_by_path(&agent_path).await {
            warn!(
                "Failed to cleanup processes for {}: {:#}",
                tool.tool_agent_id, e
            );
        }
    }

    async fn cleanup_gui_app_bundle(&self, tool: &InstalledTool) {
        let Installation::GuiApp {
            executable_path, ..
        } = &tool.installation
        else {
            return;
        };

        #[cfg(target_os = "macos")]
        {
            if let Err(e) = remove_app_bundle(executable_path).await {
                warn!("Failed to remove .app bundle: {:#}", e);
            }
            if tool.tool_agent_id == CHAT_TOOL_AGENT_ID {
                let homes = self.test_user_homes.clone().unwrap_or_else(user_homes);
                remove_chat_notifiers(&homes).await;
            }
        }

        #[cfg(not(target_os = "macos"))]
        {
            let _ = executable_path;
        }
    }

    fn cleanup_gui_app_autorun(&self, tool: &InstalledTool) {
        let Installation::GuiApp { .. } = &tool.installation else {
            return;
        };

        #[cfg(target_os = "windows")]
        {
            crate::utils::windows_helpers::unregister_autorun(&tool.tool_agent_id);
        }
    }
}

pub(crate) async fn remove_fleet_orbit_state(
    tool_kill_service: &ToolKillService,
    tool_agent_id: &str,
) {
    if !tool_agent_id.to_lowercase().contains("fleet") {
        return;
    }
    info!("Cleaning up leftover Orbit state for {}", tool_agent_id);
    if let Err(e) = tool_kill_service
        .stop_asset("osqueryd", tool_agent_id)
        .await
    {
        warn!("Failed to stop osqueryd before Orbit cleanup: {:#}", e);
    }
    let orbit_dir = orbit_dir();
    if !orbit_dir.exists() {
        return;
    }
    if let Err(e) = tool_kill_service
        .stop_tool_by_path(&orbit_dir.to_string_lossy())
        .await
    {
        warn!(
            "Failed to stop processes under Orbit directory {}: {:#}",
            orbit_dir.display(),
            e
        );
    }
    info!("Removing leftover Orbit directory: {}", orbit_dir.display());
    if let Err(e) = remove_directory_with_retry(&orbit_dir, 5).await {
        warn!(
            "Failed to remove Orbit directory {}: {:#}",
            orbit_dir.display(),
            e
        );
    }
}

#[cfg(all(test, target_os = "macos"))]
#[path = "tool_uninstall_service_tests.rs"]
mod tests;
