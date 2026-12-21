use crate::clients::tool_api_client::ToolApiClient;
use crate::models::download_configuration::{DownloadConfiguration, InstallationType};
use crate::models::tool_installation_message::{Asset, AssetSource};
use crate::models::ToolInstallationMessage;
use crate::models::{Installation, InstalledTool, ToolRecordState};
#[cfg(target_os = "windows")]
use crate::platform::file_lock::log_file_lock_info;
use crate::platform::process_command::tokio_command;
use crate::platform::{os_version, DirectoryManager};
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::tool_connection_processing_manager::ToolConnectionProcessingManager;
use crate::services::tool_connection_service::ToolConnectionService;
use crate::services::tool_kill_service::ToolKillService;
use crate::services::tool_ops::ToolOpGuard;
use crate::services::tool_os_gate::{os_version_shortfall, ToolChange};
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::tool_uninstall_service::remove_fleet_orbit_state;
use crate::services::GithubDownloadService;
use crate::services::InstalledAgentMessagePublisher;
use crate::services::InstalledToolsService;
use crate::services::ToolCommandParamsResolver;
use crate::services::ToolUrlParamsResolver;
use anyhow::{Context, Result};
use bytes::Bytes;
#[cfg(target_family = "unix")]
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use tokio::fs;
use tokio::fs::File;
use tokio::io::AsyncWriteExt;
use tracing::{info, warn};

/// Hard cap on how long an external install/uninstall command may run before we abort
/// it. Prevents a hung installer from pinning the tool-op marker (and therefore the
/// client self-update defer) indefinitely: on timeout the op fails, clears its marker,
/// and the message redelivers. `kill_on_drop` ensures the spawned process is actually
/// terminated when the timeout fires.
const TOOL_COMMAND_TIMEOUT_SECS: u64 = 300;

#[derive(Clone)]
pub struct ToolInstallationService {
    github_download_service: GithubDownloadService,
    tool_api_client: ToolApiClient,
    command_params_resolver: ToolCommandParamsResolver,
    url_params_resolver: ToolUrlParamsResolver,
    installed_tools_service: InstalledToolsService,
    directory_manager: DirectoryManager,
    tool_run_manager: ToolRunManager,
    tool_connection_processing_manager: ToolConnectionProcessingManager,
    config_service: AgentConfigurationService,
    installed_agent_publisher: InstalledAgentMessagePublisher,
    tool_kill_service: ToolKillService,
    tool_connection_service: ToolConnectionService,
    skip_settle: bool,
}

impl ToolInstallationService {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        github_download_service: GithubDownloadService,
        tool_api_client: ToolApiClient,
        command_params_resolver: ToolCommandParamsResolver,
        url_params_resolver: ToolUrlParamsResolver,
        installed_tools_service: InstalledToolsService,
        directory_manager: DirectoryManager,
        tool_run_manager: ToolRunManager,
        tool_connection_processing_manager: ToolConnectionProcessingManager,
        config_service: AgentConfigurationService,
        installed_agent_publisher: InstalledAgentMessagePublisher,
        tool_connection_service: ToolConnectionService,
    ) -> Self {
        // Ensure directories exist
        directory_manager
            .ensure_directories()
            .with_context(|| "Failed to ensure secured directory exists")
            .unwrap();

        Self {
            github_download_service,
            tool_api_client,
            command_params_resolver,
            url_params_resolver,
            installed_tools_service,
            directory_manager,
            tool_run_manager,
            tool_connection_processing_manager,
            config_service,
            installed_agent_publisher,
            tool_kill_service: ToolKillService::new(),
            tool_connection_service,
            skip_settle: false,
        }
    }

    #[cfg(test)]
    pub(crate) fn without_settle_for_tests(mut self) -> Self {
        self.skip_settle = true;
        self
    }

    async fn settle(&self, wait: tokio::time::Duration) {
        if !self.skip_settle {
            tokio::time::sleep(wait).await;
        }
    }

    #[tracing::instrument(skip_all, fields(tool_id = %tool_installation_message.tool_agent_id))]
    pub async fn install_reserved(
        &self,
        tool_installation_message: ToolInstallationMessage,
        _op: ToolOpGuard,
    ) -> Result<ToolChange> {
        if let Some(shortfall) = os_version_shortfall(
            &tool_installation_message.download_configurations,
            os_version::current().version.as_ref(),
        ) {
            info!(
                "Not installing {}: {}",
                tool_installation_message.tool_agent_id, shortfall
            );
            return Ok(ToolChange::NotSupported(shortfall));
        }
        self.install_inner(tool_installation_message).await?;
        Ok(ToolChange::Done)
    }

    async fn install_inner(
        &self,
        tool_installation_message: ToolInstallationMessage,
    ) -> Result<()> {
        let tool_agent_id = &tool_installation_message.tool_agent_id;
        info!(
            "Installing tool {} with version {}",
            tool_agent_id, tool_installation_message.version
        );

        let version_clone = tool_installation_message.version.clone();
        let effective_version = tool_installation_message.effective_version().to_string();
        let run_args_clone = tool_installation_message.run_command_args.clone();
        let reinstall = tool_installation_message.reinstall;
        let mut reinstall_dir_cleared = false;
        // Create tool-specific directory
        let base_folder_path = self.directory_manager.app_support_dir();
        let tool_folder_path = base_folder_path.join(tool_agent_id);

        let installed_tool = self
            .installed_tools_service
            .get_by_tool_agent_id(tool_agent_id)
            .await?;
        // Without a record nothing in the tool folder is ours; on Windows users could write there before the lock.
        let unrecorded = cfg!(windows) && installed_tool.is_none();
        let wipe = reinstall || unrecorded;
        // A repeated install of a present, fully installed tool is a no-op and needs no download config
        if let Some(installed_tool) = installed_tool.as_ref().filter(|_| !reinstall) {
            if installed_tool.state == ToolRecordState::Installing {
                warn!(
                    "Tool {} record is in Installing state (interrupted (re)install) — repairing via install",
                    tool_agent_id
                );
            } else {
                let agent_path = self.directory_manager.get_tool_executable_path(
                    tool_agent_id,
                    installed_tool.installation.executable_path(),
                );
                let binary_present = self
                    .directory_manager
                    .tool_artifact_present(&agent_path, installed_tool.installation.is_gui_app())
                    .await;
                if !binary_present {
                    warn!("Tool {} has a registry record (version {}) but its binary is missing at {} — repairing via install", tool_agent_id, installed_tool.version, agent_path.display());
                } else if let Some(asset_path) = self
                    .command_params_resolver
                    .missing_command_asset(installed_tool)
                    .await
                {
                    warn!("Tool {} has a registry record (version {}) but its asset is missing at {} — repairing via install", tool_agent_id, installed_tool.version, asset_path.display());
                } else {
                    info!(
                        "Tool {} is already installed with version {}, skipping installation",
                        tool_agent_id, installed_tool.version
                    );
                    // Records saved before the message was kept get it here, so a later self-heal can reinstall
                    if installed_tool.pending_install.is_none() {
                        let mut kept = installed_tool.clone();
                        kept.pending_install =
                            serde_json::to_value(&tool_installation_message).ok();
                        if let Err(e) = self.installed_tools_service.save(kept).await {
                            warn!(
                                "Failed to keep the install message of {}: {:#}",
                                tool_agent_id, e
                            );
                        }
                    }
                    return Ok(());
                }
            }
        }

        let resolved_config = self
            .github_download_service
            .find_config_for_current_os(&tool_installation_message.download_configurations)
            .with_context(|| format!("No download config for current OS: {}", tool_agent_id))?
            .with_version_override(&version_clone, &effective_version);

        // Replayed if the install fails midway; kept after it (see InstalledTool::pending_install)
        let pending_install = Some(
            serde_json::to_value(&tool_installation_message)
                .context("Failed to save the install message")?,
        );
        if let Some(installed_tool) = installed_tool.as_ref() {
            let agent_path = self.directory_manager.get_tool_executable_path(
                tool_agent_id,
                installed_tool.installation.executable_path(),
            );
            let broken = installed_tool.state == ToolRecordState::Installing
                || !self
                    .directory_manager
                    .tool_artifact_present(&agent_path, installed_tool.installation.is_gui_app())
                    .await;
            // A broken tool has no working agent to keep: save the install now so a failed download is retried too
            if broken {
                self.installed_tools_service
                    .mark_installing(tool_agent_id, pending_install.clone())
                    .await
                    .context("Failed to save the install for a retry")?;
            }
        }

        // Download the tool and its assets, and check the archive holds the tool, before any destructive step,
        // so a network failure or a bad archive leaves the old agent in place
        let archive = self
            .github_download_service
            .download_archive(&resolved_config)
            .await
            .with_context(|| format!("Failed to download tool agent: {}", tool_agent_id))?;
        self.github_download_service
            .check_archive(&archive, &resolved_config)
            .with_context(|| format!("Downloaded archive of {} is not usable", tool_agent_id))?;
        let prefetched_assets = self
            .prefetch_assets(&tool_installation_message, wipe)
            .await?;

        if let Some(installed_tool) = installed_tool {
            if reinstall {
                info!(
                    "Reinstalling tool {} with version {}",
                    tool_agent_id, version_clone
                );

                // Nothing is removed yet: without a saved install a failure midway would never be retried
                self.installed_tools_service
                    .mark_installing(tool_agent_id, pending_install.clone())
                    .await
                    .context("Failed to mark the tool installing before reinstall")?;

                // Stop the tool process if it's running
                info!("Stopping existing tool process for {}", tool_agent_id);
                if let Err(e) = self
                    .tool_kill_service
                    .stop_installed_tool(&installed_tool, true)
                    .await
                {
                    warn!("Failed to stop tool process: {:#}", e);
                }

                // Wait for process to fully terminate
                self.settle(tokio::time::Duration::from_secs(2)).await;

                if let Some(uninstall_args) = installed_tool
                    .uninstallation_command_args
                    .as_ref()
                    .filter(|args| !args.is_empty())
                {
                    let agent_path = self.directory_manager.get_tool_executable_path(
                        tool_agent_id,
                        installed_tool.installation.executable_path(),
                    );
                    if agent_path.exists() {
                        match self
                            .command_params_resolver
                            .process(tool_agent_id, uninstall_args.clone())
                        {
                            Ok(processed_args) => {
                                info!(
                                    "Running uninstall command for {} before reinstall",
                                    tool_agent_id
                                );
                                let mut cmd = tokio_command(&agent_path);
                                cmd.args(&processed_args);
                                cmd.kill_on_drop(true);
                                let uninstall_result = tokio::time::timeout(
                                    tokio::time::Duration::from_secs(TOOL_COMMAND_TIMEOUT_SECS),
                                    cmd.output(),
                                )
                                .await;
                                match uninstall_result {
                                    Ok(Ok(output)) if output.status.success() => {
                                        info!(
                                            "Uninstall command completed for {} before reinstall",
                                            tool_agent_id
                                        );
                                    }
                                    Ok(Ok(output)) => {
                                        warn!(
                                            "Uninstall command for {} exited with status {}: {}",
                                            tool_agent_id,
                                            output.status,
                                            String::from_utf8_lossy(&output.stderr)
                                        );
                                    }
                                    Ok(Err(e)) => {
                                        #[cfg(target_os = "windows")]
                                        log_file_lock_info(
                                            &e,
                                            &agent_path.to_string_lossy(),
                                            "execute uninstall command before reinstall",
                                        );
                                        warn!(
                                            "Failed to execute uninstall command for {}: {:#}",
                                            tool_agent_id, e
                                        );
                                    }
                                    Err(_) => {
                                        warn!("Uninstall command for {} timed out after {}s; continuing with reinstall", tool_agent_id, TOOL_COMMAND_TIMEOUT_SECS);
                                    }
                                }

                                if let Err(e) = self
                                    .tool_kill_service
                                    .stop_tool_by_path(&agent_path.to_string_lossy())
                                    .await
                                {
                                    warn!(
                                        "Failed to cleanup processes for {} after uninstall: {:#}",
                                        tool_agent_id, e
                                    );
                                }
                            }
                            Err(e) => warn!(
                                "Failed to process uninstall command params for {}: {:#}",
                                tool_agent_id, e
                            ),
                        }
                    } else {
                        warn!("Tool executable not found at {}, skipping uninstall command before reinstall", agent_path.display());
                    }

                    self.settle(tokio::time::Duration::from_secs(2)).await;
                }

                // Match the tool folder path (not just agent.exe) so child processes like the
                // orbit-spawned osqueryd are killed too; on Windows their locked binaries would
                // otherwise block the directory removal below with "Access is denied".
                // The tool is already uninstalled: aborting here would leave no agent, so install over what stays locked
                if let Err(e) = self
                    .tool_kill_service
                    .stop_tool_by_path(&tool_folder_path.to_string_lossy())
                    .await
                {
                    warn!(
                        "Failed to stop processes under {}, installing over the folder: {:#}",
                        tool_folder_path.display(),
                        e
                    );
                }

                info!(
                    "Removing existing tool directory: {}",
                    tool_folder_path.display()
                );
                match crate::platform::remove_directory_with_retry(&tool_folder_path, 5).await {
                    Ok(()) => reinstall_dir_cleared = true,
                    // The service and binary are already gone: aborting here would leave no agent, so retry once the holders are stopped below
                    Err(e) => warn!(
                        "Failed to remove existing tool directory {}, retrying before install: {:#}",
                        tool_folder_path.display(),
                        e
                    ),
                }

                self.settle(tokio::time::Duration::from_secs(1)).await;

                if let Err(e) = self
                    .tool_connection_service
                    .delete_by_tool_agent_id(tool_agent_id)
                    .await
                {
                    warn!("Failed to remove tool connection: {:#}", e);
                }

                // Do NOT clear tool_run_manager's tracking entry: the existing supervisor loop
                // resumes with the new binary on its own. Clearing it makes the post-install
                // run_new_tool spawn a second supervisor, causing two osqueryd to fight over the
                // osquery.db lock (permanent crash loop).

                info!(
                    "Previous installation of tool {} was uninstalled",
                    tool_agent_id
                );
            } else {
                // Nothing is removed yet: without a saved install a failure midway would never be retried
                self.installed_tools_service
                    .mark_installing(tool_agent_id, pending_install.clone())
                    .await
                    .context("Failed to mark the tool installing before repair")?;
            }
        }

        if reinstall {
            remove_fleet_orbit_state(&self.tool_kill_service, tool_agent_id).await;
        }

        // The stops and the wipe below would act on wherever a link a user planted there points.
        if unrecorded
            && fs::symlink_metadata(&tool_folder_path)
                .await
                .is_ok_and(|metadata| metadata.is_symlink())
        {
            return Err(anyhow::anyhow!(
                "Not installing {} into a link at {}",
                tool_agent_id,
                tool_folder_path.display()
            ));
        }

        // Ensure tool-specific directory exists
        fs::create_dir_all(&tool_folder_path)
            .await
            .with_context(|| {
                format!(
                    "Failed to create tool directory: {}",
                    tool_folder_path.display()
                )
            })?;

        let default_agent_path = self.directory_manager.get_agent_path(tool_agent_id);

        let stop_executable_path = default_agent_path.to_string_lossy().to_string();
        let stop_installation = match resolved_config.installation_type {
            InstallationType::Service => resolved_config
                .service_name
                .clone()
                .or_else(|| tool_installation_message.service_name.clone())
                .map(|service_name| Installation::Service {
                    service_name,
                    executable_path: Some(stop_executable_path),
                }),
            InstallationType::GuiApp => Some(Installation::GuiApp {
                executable_path: stop_executable_path,
                bundle_id: resolved_config.bundle_id.clone(),
            }),
            InstallationType::Standard => Some(Installation::Standard {
                executable_path: Some(stop_executable_path),
            }),
        };
        info!(
            "Stopping any leftover holder for {} before install",
            tool_agent_id
        );
        if let Some(stop_installation) = &stop_installation {
            if let Err(e) = self
                .tool_kill_service
                .stop_for_installation(tool_agent_id, stop_installation, true)
                .await
            {
                warn!("Failed to stop leftover holder before install: {:#}", e);
            }
        }
        if !matches!(stop_installation, Some(Installation::Standard { .. })) {
            if let Err(e) = self.tool_kill_service.stop_tool(tool_agent_id).await {
                warn!(
                    "Failed to stop leftover processes by pattern before install: {:#}",
                    e
                );
            }
        }
        self.settle(tokio::time::Duration::from_secs(2)).await;

        // Don't install on top of a service we couldn't clear: if the existing service is still
        // active (e.g. a wedged StopPending that even delete couldn't remove, or a live process
        // we couldn't kill), abort so the record stays `Installing` and the install is retried,
        // rather than overwriting/registering over a live agent.
        if let Some(Installation::Service {
            service_name: svc, ..
        }) = &stop_installation
        {
            if !crate::platform::system_service::service_clear_for_install(svc).await {
                return Err(anyhow::anyhow!(
                    "Aborting reinstall of {}: existing service '{}' is still active and could not be cleared; will retry",
                    tool_agent_id, svc
                ));
            }
        }

        // Reinstall or first install whose dir is not cleared yet (no registry record, or still locked above): wipe it
        // now that the holder is stopped and the service confirmed clear, to drop stale on-disk state.
        // A reinstall's dir that stays locked is installed over: what could be deleted is gone, and
        // write_executable moves a locked file aside.
        if wipe && !reinstall_dir_cleared && tool_folder_path.exists() {
            info!(
                "Removing stale tool directory before install: {}",
                tool_folder_path.display()
            );
            if unrecorded {
                // A running image cannot be deleted
                if let Err(e) = self
                    .tool_kill_service
                    .stop_tool_by_path(&tool_folder_path.to_string_lossy())
                    .await
                {
                    warn!(
                        "Failed to stop processes under {}: {:#}",
                        tool_folder_path.display(),
                        e
                    );
                }
                // Unlike remove_directory_with_retry's fallbacks, never follows a link; the retries cover a process still exiting.
                for attempt in 1..=5 {
                    match fs::remove_dir_all(&tool_folder_path).await {
                        Ok(()) => break,
                        // What is left there is not ours and the tool would run as SYSTEM next to it; the backend re-runs the install.
                        Err(e) if attempt == 5 => {
                            return Err(e).with_context(|| {
                                format!(
                                    "Not installing {} over files left in {}",
                                    tool_agent_id,
                                    tool_folder_path.display()
                                )
                            });
                        }
                        Err(_) => tokio::time::sleep(tokio::time::Duration::from_secs(2)).await,
                    }
                }
            } else if let Err(e) =
                crate::platform::remove_directory_with_retry(&tool_folder_path, 5).await
            {
                warn!(
                    "Failed to remove tool directory {}, installing over it: {:#}",
                    tool_folder_path.display(),
                    e
                );
            }
            fs::create_dir_all(&tool_folder_path)
                .await
                .with_context(|| {
                    format!(
                        "Failed to recreate tool directory: {}",
                        tool_folder_path.display()
                    )
                })?;
        }

        // Install the tool from the archive downloaded above
        let executable_path = self
            .install_from_download_config(
                archive,
                &resolved_config,
                tool_agent_id,
                &tool_folder_path,
                &default_agent_path,
            )
            .await?;
        let installation_type = resolved_config.installation_type;
        let bundle_id = resolved_config.bundle_id.clone();
        let config_service_name = resolved_config.service_name.clone();

        let file_path = self.resolve_executable_path(
            tool_agent_id,
            executable_path.as_deref(),
            installation_type,
        );

        let service_name = config_service_name.or(tool_installation_message.service_name.clone());

        // Use resolved file_path for installation (not original executable_path)
        let resolved_path = Some(file_path.to_string_lossy().to_string());

        let installation =
            self.build_installation(installation_type, resolved_path, bundle_id, service_name)?;

        // Write the assets fetched before the destructive steps
        if prefetched_assets.is_empty() {
            info!("No assets to download for tool: {}", tool_agent_id);
        }
        for (asset, asset_path, asset_bytes) in prefetched_assets {
            let is_executable = asset.executable;
            if let Some(asset_bytes) = asset_bytes {
                if is_executable {
                    if let Err(e) = self
                        .tool_kill_service
                        .stop_asset(&asset.id, tool_agent_id)
                        .await
                    {
                        warn!(
                            "Failed to stop asset process {} before write: {:#}",
                            asset.id, e
                        );
                    }
                }
                if is_executable {
                    // A locked asset (e.g. osqueryd.exe) is moved aside instead of failing after the old tool is gone
                    crate::platform::binary_writer::replace_executable(&asset_bytes, &asset_path)
                        .await?;
                } else {
                    File::create(&asset_path)
                        .await?
                        .write_all(&asset_bytes)
                        .await?;
                }

                // Set file permissions to executable only for executable assets
                if is_executable {
                    self.set_executable_permissions(&asset_path)
                        .await
                        .with_context(|| {
                            format!(
                                "Failed to set executable permissions for asset {}",
                                asset_path.display()
                            )
                        })?;
                }

                info!("Asset {} saved to: {}", asset.id, asset_path.display());
            } else {
                info!(
                    "Asset {} for tool {} already exists at {}, skipping download",
                    asset.id,
                    tool_agent_id,
                    asset_path.display()
                );
            }

            if is_executable {
                let _ = crate::platform::file_acl::harden_executable(&asset_path).await;
            }

            // Publish installed asset message only for executable assets with version (always, even if already downloaded)
            if is_executable {
                if let Some(ref version) = asset.version {
                    info!(
                        "Publishing installed asset message for: {} v{}",
                        asset.id, version
                    );
                    let machine_id = self.config_service.get_machine_id().with_context(|| {
                        format!("Failed to get machine_id for asset publish: {}", asset.id)
                    })?;
                    if let Err(e) = self
                        .installed_agent_publisher
                        .publish(machine_id, asset.id.clone(), version.clone())
                        .await
                    {
                        warn!(
                            "Failed to publish installed asset message for {}: {:#}",
                            asset.id, e
                        );
                    }
                }
            }
        }

        // TODO: there's risk that tool have been installed but data haven't been sent
        //  there should be mechanism of pre check if tool have been installed(some command)
        //  Also, logic should prevent race conditions if installation stuck
        // Run installation command if provided
        if let Some(command_args) = tool_installation_message.installation_command_args {
            info!(
                "Start run tool installation command for tool {}",
                tool_agent_id
            );
            let installation_command_args = self
                .command_params_resolver
                .process(tool_agent_id, command_args)
                .context("Failed to process installation command params")?;

            info!(
                "Stopping any existing processes for {} before installation",
                tool_agent_id
            );
            if let Err(e) = self.tool_kill_service.stop_tool(tool_agent_id).await {
                warn!(
                    "Failed to stop existing tool processes before installation: {:#}",
                    e
                );
            }
            self.settle(tokio::time::Duration::from_secs(2)).await;

            if let Installation::Service {
                service_name: svc, ..
            } = &installation
            {
                crate::platform::system_service::remove_service(svc)
                    .await
                    .with_context(|| {
                        format!(
                            "Aborting install of {}: existing service '{}' could not be removed",
                            tool_agent_id, svc
                        )
                    })?;
            }

            let mut cmd = tokio_command(&file_path);
            cmd.args(&installation_command_args);
            cmd.kill_on_drop(true);

            let output = match tokio::time::timeout(
                tokio::time::Duration::from_secs(TOOL_COMMAND_TIMEOUT_SECS),
                cmd.output(),
            )
            .await
            {
                Ok(Ok(output)) => output,
                Ok(Err(e)) => {
                    #[cfg(target_os = "windows")]
                    log_file_lock_info(
                        &e,
                        &file_path.to_string_lossy(),
                        "execute installation command",
                    );
                    return Err(anyhow::Error::new(e)
                        .context("Failed to execute installation command for tool"));
                }
                Err(_) => {
                    return Err(anyhow::anyhow!(
                        "Installation command for {} timed out after {}s",
                        tool_agent_id,
                        TOOL_COMMAND_TIMEOUT_SECS
                    ));
                }
            };

            if !output.status.success() {
                let stderr = String::from_utf8_lossy(&output.stderr);
                let stdout = String::from_utf8_lossy(&output.stdout);
                return Err(anyhow::anyhow!(
                    "Installation command failed with status: {}\nstdout: {}\nstderr: {}",
                    output.status,
                    stdout,
                    stderr
                ));
            }

            let stdout = String::from_utf8_lossy(&output.stdout);
            info!(
                "Installation command executed successfully for tool {}\nstdout: {}",
                tool_agent_id, stdout
            );
        } else {
            info!(
                "No installation command args provided for tool: {} - skip installation",
                tool_agent_id
            );
        }

        // For Service tools, confirm the service actually came up before recording it as
        // Installed. A `-install` that exits 0 but leaves the service stopped/wedged would
        // otherwise be marked healthy; failing here keeps the record `Installing` for retry.
        if let Installation::Service {
            service_name: svc, ..
        } = &installation
        {
            crate::platform::system_service::verify_service_running(svc)
                .await
                .with_context(|| {
                    format!(
                        "Post-install service verification failed for {}",
                        tool_agent_id
                    )
                })?;
            info!(
                "Verified service {} is running after install of {}",
                svc, tool_agent_id
            );
        }

        // Persist installed tool information
        let installed_tool = InstalledTool {
            tool_agent_id: tool_agent_id.clone(),
            tool_id: tool_installation_message.tool_id.clone(),
            tool_type: tool_installation_message.tool_type.clone(),
            version: version_clone.clone(),
            run_command_args: run_args_clone,
            tool_agent_id_command_args: tool_installation_message
                .tool_agent_id_command_args
                .unwrap_or_default(),
            uninstallation_command_args: tool_installation_message.uninstallation_command_args,
            installation,
            assets: Vec::new(),
            state: ToolRecordState::Installed,
            pending_install,
        };

        self.installed_tools_service
            .save(installed_tool.clone())
            .await
            .context("Failed to save installed tool")?;

        // Register the HKLM autorun so Windows launches the GuiApp at every user's logon.
        #[cfg(target_os = "windows")]
        if let Installation::GuiApp { .. } = &installed_tool.installation {
            let mut launch_args = self
                .command_params_resolver
                .process(tool_agent_id, installed_tool.run_command_args.clone())
                .unwrap_or_else(|_| installed_tool.run_command_args.clone());
            // For openframe-chat, add --background flag to start in tray
            if tool_agent_id == crate::models::CHAT_TOOL_AGENT_ID {
                launch_args.push("--background".to_string());
            }
            let command_path = self
                .directory_manager
                .get_tool_executable_path(
                    tool_agent_id,
                    installed_tool.installation.executable_path(),
                )
                .to_string_lossy()
                .to_string();
            if let Err(e) = crate::utils::windows_helpers::register_autorun(
                tool_agent_id,
                &command_path,
                &launch_args,
            ) {
                warn!(tool_id = %tool_agent_id, error = %e, "Failed to register GuiApp autorun");
            }
            if let Err(e) =
                crate::utils::windows_helpers::write_app_config(tool_agent_id, &launch_args)
            {
                warn!(tool_id = %tool_agent_id, error = %e, "Failed to persist GuiApp config to registry");
            }
        }

        // Run the tool after successful installation
        info!(
            "Running tool {} after successful installation",
            tool_agent_id
        );
        self.tool_run_manager
            .run_new_tool(installed_tool.clone())
            .await
            .context("Failed to run tool after installation")?;

        // Start tool connection processing for newly installed tool
        info!(
            "Processing connection for tool {} after installation",
            tool_agent_id
        );
        self.tool_connection_processing_manager
            .run_new_tool(installed_tool.clone())
            .await
            .context("Failed to process tool connection after installation")?;

        // Publish installed agent message
        info!(
            "Publishing installed agent message for tool: {}",
            tool_agent_id
        );
        match self.config_service.get_machine_id() {
            Ok(machine_id) => {
                if let Err(e) = self
                    .installed_agent_publisher
                    .publish(machine_id, tool_agent_id.clone(), version_clone.clone())
                    .await
                {
                    warn!(
                        "Failed to publish installed agent message for {}: {:#}",
                        tool_agent_id, e
                    );
                    // Don't fail installation if publishing fails
                }
            }
            Err(e) => {
                warn!(
                    "Failed to get machine_id for installed agent message: {:#}",
                    e
                );
                // Don't fail installation if publishing fails
            }
        }

        Ok(())
    }

    /// Each asset with its path and, when it must be written, its bytes, fetched before any destructive step.
    /// A wiped tool folder needs every asset fetched (and refreshes server-generated ones like the mesh .msh).
    async fn prefetch_assets<'a>(
        &self,
        tool_installation_message: &'a ToolInstallationMessage,
        wipe: bool,
    ) -> Result<Vec<(&'a Asset, PathBuf, Option<Bytes>)>> {
        let tool_agent_id = &tool_installation_message.tool_agent_id;
        let mut prefetched = Vec::new();
        for asset in tool_installation_message.assets.iter().flatten() {
            let local_filename_config = asset
                .local_filename_configuration
                .iter()
                .find(|c| c.matches_current_os())
                .with_context(|| {
                    format!(
                        "No local filename configuration for current OS for asset: {}",
                        asset.id
                    )
                })?;
            let asset_path = self.directory_manager.get_asset_path(
                tool_agent_id,
                &local_filename_config.filename,
                asset.executable,
            );
            if !wipe
                && self
                    .directory_manager
                    .tool_artifact_present(&asset_path, false)
                    .await
            {
                prefetched.push((asset, asset_path, None));
                continue;
            }
            let asset_original_version = asset.original_version();
            let asset_effective_version = asset.effective_version();
            let asset_bytes = match asset.source {
                AssetSource::ToolApi => {
                    let path = asset.path.as_deref().with_context(|| {
                        format!("No uri path for tool {} asset {}", tool_agent_id, asset.id)
                    })?;
                    info!(
                        "Downloading tool API asset: {} with original path: {}",
                        asset.id, path
                    );

                    // Resolve URL parameters in the path
                    let resolved_path =
                        self.url_params_resolver.process(path).with_context(|| {
                            format!("Failed to resolve URL parameters for asset: {}", asset.id)
                        })?;
                    info!("Resolved path: {}", resolved_path);

                    let tool_id = tool_installation_message.tool_id.clone();
                    self.tool_api_client
                        .get_tool_asset(tool_id, resolved_path)
                        .await
                        .with_context(|| {
                            format!("Failed to download tool API asset: {}", asset.id)
                        })?
                }
                AssetSource::Github => {
                    let download_configs =
                        asset.download_configurations.as_ref().with_context(|| {
                            format!("No download configurations for Github asset: {}", asset.id)
                        })?;
                    let config = self
                        .github_download_service
                        .find_config_for_current_os(download_configs)
                        .with_context(|| {
                            format!(
                                "Failed to find download configuration for current OS: {}",
                                asset.id
                            )
                        })?;

                    let resolved_config = config
                        .with_version_override(asset_original_version, asset_effective_version);
                    info!(
                        "Downloading Github asset: {} from {}",
                        asset.id, resolved_config.link
                    );

                    self.github_download_service
                        .download_and_extract(&resolved_config)
                        .await
                        .with_context(|| {
                            format!("Failed to download and extract Github asset: {}", asset.id)
                        })?
                }
            };
            prefetched.push((asset, asset_path, Some(asset_bytes)));
        }
        Ok(prefetched)
    }

    /// Installs a tool from a download configuration.
    /// Returns the executable path (relative for Standard, absolute for GuiApp).
    async fn install_from_download_config(
        &self,
        archive: Bytes,
        config: &DownloadConfiguration,
        tool_agent_id: &str,
        tool_folder_path: &Path,
        default_agent_path: &Path,
    ) -> Result<Option<String>> {
        match config.installation_type {
            InstallationType::GuiApp => self.install_gui_app(archive, config, tool_agent_id).await,
            InstallationType::Standard | InstallationType::Service => self
                .github_download_service
                .save_archive(archive, config, tool_folder_path, default_agent_path)
                .await
                .with_context(|| format!("Failed to save tool agent: {}", tool_agent_id)),
        }
    }

    #[cfg(target_os = "macos")]
    async fn install_gui_app(
        &self,
        archive: Bytes,
        config: &DownloadConfiguration,
        tool_agent_id: &str,
    ) -> Result<Option<String>> {
        let applications_dir = PathBuf::from("/Applications");

        self.github_download_service
            .save_archive(
                archive,
                config,
                &applications_dir,
                &applications_dir.join("dummy"),
            )
            .await
            .with_context(|| {
                format!(
                    "Failed to install GUI app to /Applications: {}",
                    tool_agent_id
                )
            })?;

        // Return absolute path to the executable inside the .app bundle
        let abs_path = applications_dir.join(&config.target_file_name);
        info!(
            "Installed GUI app to /Applications, executable: {}",
            abs_path.display()
        );
        Ok(Some(abs_path.to_string_lossy().to_string()))
    }

    #[cfg(not(target_os = "macos"))]
    async fn install_gui_app(
        &self,
        archive: Bytes,
        config: &DownloadConfiguration,
        tool_agent_id: &str,
    ) -> Result<Option<String>> {
        let tool_folder_path = self.directory_manager.app_support_dir().join(tool_agent_id);
        let default_agent_path = self.directory_manager.get_agent_path(tool_agent_id);

        let relative_path = self
            .github_download_service
            .save_archive(archive, config, &tool_folder_path, &default_agent_path)
            .await
            .with_context(|| format!("Failed to save GUI app: {}", tool_agent_id))?;

        let abs_path = match relative_path {
            Some(rel) => tool_folder_path.join(rel),
            None => default_agent_path,
        };

        Ok(Some(abs_path.to_string_lossy().to_string()))
    }

    /// Resolves the final executable path based on installation type.
    fn resolve_executable_path(
        &self,
        tool_agent_id: &str,
        executable_path: Option<&str>,
        installation_type: InstallationType,
    ) -> PathBuf {
        match installation_type {
            InstallationType::GuiApp => {
                // GuiApp: executable_path is already absolute
                PathBuf::from(executable_path.unwrap_or_default())
            }
            InstallationType::Standard | InstallationType::Service => self
                .directory_manager
                .get_tool_executable_path(tool_agent_id, executable_path),
        }
    }

    #[allow(unused_variables)] // path used only by unix permission set
    async fn set_executable_permissions(&self, path: &Path) -> Result<()> {
        #[cfg(target_family = "unix")]
        {
            let mut perms = fs::metadata(path).await?.permissions();
            perms.set_mode(0o755);
            fs::set_permissions(path, perms).await?;
        }
        Ok(())
    }

    fn build_installation(
        &self,
        installation_type: InstallationType,
        executable_path: Option<String>,
        bundle_id: Option<String>,
        service_name: Option<String>,
    ) -> Result<Installation> {
        match installation_type {
            InstallationType::Standard => Ok(Installation::Standard { executable_path }),
            InstallationType::GuiApp => {
                let exec_path =
                    executable_path.context("GuiApp installation requires executable_path")?;
                Ok(Installation::GuiApp {
                    executable_path: exec_path,
                    bundle_id,
                })
            }
            InstallationType::Service => {
                let svc_name = service_name
                    .context("Service installation requires service_name in configuration")?;
                Ok(Installation::Service {
                    service_name: svc_name,
                    executable_path,
                })
            }
        }
    }
}

#[cfg(test)]
#[path = "tool_installation_service_tests.rs"]
mod tests;
