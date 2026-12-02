use crate::config::update_config::ALLOW_DOWNGRADE;
use crate::models::tool_agent_update_message::{AssetUpdate, ToolAgentUpdateMessage};
use crate::models::{Installation, InstalledAsset, InstalledTool, ToolRecordState};
use crate::platform::{
    binary_writer, clear_aside_binary, detect_actual_installation, needs_migration, os_version,
    run_migration, run_update, system_service, DirectoryManager, ToolUpdaterDeps,
};
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::tool_ops::ToolOpGuard;
use crate::services::tool_os_gate::{os_version_shortfall, ToolChange};
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::GithubDownloadService;
use crate::services::InstalledAgentMessagePublisher;
use crate::services::InstalledToolsService;
use crate::services::ToolCommandParamsResolver;
use crate::services::ToolKillService;
use crate::utils::version_comparator::compare_versions;
use anyhow::{Context, Result};
use bytes::Bytes;
use std::cmp::Ordering;
use std::path::PathBuf;
use tracing::{error, info, warn};

struct FetchedAsset<'a> {
    asset_id: &'a str,
    new_version: &'a str,
    is_executable: bool,
    asset_path: PathBuf,
    bytes: Bytes,
}

#[derive(Clone)]
pub struct ToolAgentUpdateService {
    github_download_service: GithubDownloadService,
    installed_tools_service: InstalledToolsService,
    tool_kill_service: ToolKillService,
    #[cfg_attr(not(target_os = "macos"), allow(dead_code))]
    tool_run_manager: ToolRunManager,
    directory_manager: DirectoryManager,
    config_service: AgentConfigurationService,
    installed_agent_publisher: InstalledAgentMessagePublisher,
    command_params_resolver: ToolCommandParamsResolver,
}

impl ToolAgentUpdateService {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        github_download_service: GithubDownloadService,
        installed_tools_service: InstalledToolsService,
        tool_kill_service: ToolKillService,
        tool_run_manager: ToolRunManager,
        directory_manager: DirectoryManager,
        config_service: AgentConfigurationService,
        installed_agent_publisher: InstalledAgentMessagePublisher,
        command_params_resolver: ToolCommandParamsResolver,
    ) -> Self {
        // Ensure directories exist
        directory_manager
            .ensure_directories()
            .with_context(|| "Failed to ensure secured directory exists")
            .unwrap();

        Self {
            github_download_service,
            installed_tools_service,
            tool_kill_service,
            tool_run_manager,
            directory_manager,
            config_service,
            installed_agent_publisher,
            command_params_resolver,
        }
    }

    pub async fn process_update_locked(
        &self,
        message: ToolAgentUpdateMessage,
        _op: ToolOpGuard,
    ) -> Result<ToolChange> {
        if let Some(shortfall) = os_version_shortfall(
            &message.download_configurations,
            os_version::current().version.as_ref(),
        ) {
            info!("Not updating {}: {}", message.tool_agent_id, shortfall);
            return Ok(ToolChange::NotSupported(shortfall));
        }
        self.process_update(message).await?;
        Ok(ToolChange::Done)
    }

    async fn process_update(&self, message: ToolAgentUpdateMessage) -> Result<()> {
        let tool_agent_id = &message.tool_agent_id;
        let new_version = &message.version;

        // Check if tool is installed
        let mut installed_tool = match self
            .installed_tools_service
            .get_by_tool_agent_id(tool_agent_id)
            .await?
        {
            Some(tool) => tool,
            None => {
                warn!("Tool {} has no registry record (orphaned) — cannot self-heal from a lean update message; awaiting reinstall (TOOL_INSTALLATION). Skipping update", tool_agent_id);
                return Ok(());
            }
        };

        let was_installing = installed_tool.state == ToolRecordState::Installing;
        let agent_path = self
            .directory_manager
            .get_tool_executable_path(tool_agent_id, installed_tool.installation.executable_path());
        let binary_missing = !self
            .directory_manager
            .tool_artifact_present(&agent_path, installed_tool.installation.is_gui_app())
            .await;
        let needs_repair = was_installing || binary_missing;
        if was_installing {
            warn!(
                "Tool {} record is in Installing state (interrupted (re)install) — forcing repair",
                tool_agent_id
            );
        } else if binary_missing {
            warn!(
                "Tool {} has a registry record but its binary is missing at {} — forcing repair",
                tool_agent_id,
                agent_path.display()
            );
        }
        if needs_repair {
            installed_tool.state = ToolRecordState::Installing;
            if binary_missing && !was_installing {
                if let Err(e) = self
                    .installed_tools_service
                    .set_state(tool_agent_id, ToolRecordState::Installing)
                    .await
                {
                    warn!(
                        "Failed to mark tool {} as installing before repair: {:#}",
                        tool_agent_id, e
                    );
                }
            }
        }

        let version_order = compare_versions(&installed_tool.version, new_version);
        let tool_downgrade =
            !ALLOW_DOWNGRADE && !needs_repair && version_order == Some(Ordering::Less);
        if tool_downgrade {
            warn!(
                "Tool {} refusing downgrade to {} — installed {} is newer, skipping stale update message",
                tool_agent_id, new_version, installed_tool.version
            );
        }
        let version_changed = match version_order {
            Some(order) => order != Ordering::Equal,
            None => {
                if installed_tool.version != *new_version {
                    warn!(
                        "Tool {} versions {:?} -> {:?} are not semver, applying without downgrade check",
                        tool_agent_id, installed_tool.version, new_version
                    );
                }
                installed_tool.version != *new_version
            }
        };
        let needs_tool_update = needs_repair || (!tool_downgrade && version_changed);
        let assets_to_update: Vec<_> = message
            .assets
            .as_ref()
            .map(|assets| {
                assets
                    .iter()
                    .filter(|a| {
                        let new_version = match a.version.as_deref() {
                            Some(v) => v,
                            None => return false,
                        };
                        if a.download_configurations
                            .as_ref()
                            .is_none_or(|c| c.is_empty())
                        {
                            return false;
                        }
                        let Some(existing) =
                            installed_tool.assets.iter().find(|ia| ia.id == a.asset_id)
                        else {
                            return true;
                        };
                        match compare_versions(&existing.version, new_version) {
                            Some(Ordering::Less) if !ALLOW_DOWNGRADE => {
                                warn!(
                                    "Asset {} refusing downgrade to {} — installed {} is newer",
                                    a.asset_id, new_version, existing.version
                                );
                                false
                            }
                            Some(order) => order != Ordering::Equal,
                            None => existing.version != new_version,
                        }
                    })
                    .collect()
            })
            .unwrap_or_default();

        if !needs_tool_update && assets_to_update.is_empty() {
            info!(
                "Tool {} and all assets already at target versions, nothing to update",
                tool_agent_id
            );
            self.publish_tool_versions(&installed_tool).await;
            return Ok(());
        }

        // A Standard->GuiApp migration self-relaunches, so relaunch here only if it was already a GUI app or asset writes stop it.
        let relaunch_gui_app = !assets_to_update.is_empty()
            || matches!(installed_tool.installation, Installation::GuiApp { .. });

        let result = self
            .do_updates(
                &message,
                &mut installed_tool,
                needs_repair,
                needs_tool_update,
                &assets_to_update,
            )
            .await;

        if result.is_ok() && needs_repair {
            self.mark_repaired(tool_agent_id).await;
        }

        // Windows GUI apps aren't run-manager-supervised; relaunch once after the update, after a failed one only if it isn't running (no-op otherwise).
        if relaunch_gui_app
            && (result.is_ok()
                || !self
                    .tool_kill_service
                    .is_installed_tool_running(&installed_tool)
                    .await)
        {
            self.relaunch_windows_gui_app(&installed_tool);
        }

        result
    }

    async fn do_updates(
        &self,
        message: &ToolAgentUpdateMessage,
        installed_tool: &mut crate::models::installed_tool::InstalledTool,
        needs_repair: bool,
        needs_tool_update: bool,
        assets_to_update: &[&AssetUpdate],
    ) -> Result<()> {
        let tool_agent_id = &message.tool_agent_id;
        let new_version = &message.version;

        // 1. Asset downloads, before the tool is touched; a failed one blocks the tool update unless it is a repair.
        let mut fetched_assets = Vec::with_capacity(assets_to_update.len());
        let mut repair_asset_error = None;
        for asset in assets_to_update {
            match self.fetch_asset(tool_agent_id, asset, installed_tool).await {
                Ok(fetched) => fetched_assets.push(fetched),
                Err(e) if needs_repair => {
                    repair_asset_error = Some(e.context(format!(
                        "Asset download for {} failed, the tool was repaired without its asset updates",
                        tool_agent_id
                    )));
                    break;
                }
                Err(e) => {
                    return Err(e.context(format!(
                        "Asset download for {} failed, the running tool was not touched",
                        tool_agent_id
                    )));
                }
            }
        }

        // 2. Tool update (if version changed)
        if needs_tool_update {
            info!(
                "Updating tool {} from version {} to {}",
                tool_agent_id, installed_tool.version, new_version
            );
            self.do_tool_update(new_version, message, installed_tool)
                .await?;
        }

        if repair_asset_error.is_none() && fetched_assets.is_empty() {
            return Ok(());
        }

        let asset_result = if let Some(e) = repair_asset_error {
            Err(e)
        } else {
            // 3. Asset writes, with the tool stopped; the restart runs even when the stop or a write fails.
            info!(tool_id = %tool_agent_id, "Stopping tool for asset updates");
            let mut asset_result = self
                .tool_kill_service
                .stop_installed_tool(installed_tool, false)
                .await
                .with_context(|| {
                    format!("Failed to stop tool {} for asset updates", tool_agent_id)
                });
            if asset_result.is_ok() {
                for asset in fetched_assets {
                    asset_result = self.apply_asset(tool_agent_id, asset, installed_tool).await;
                    if asset_result.is_err() {
                        break;
                    }
                }
            }

            match &installed_tool.installation {
                Installation::Service { service_name, .. } => {
                    if let Err(e) = self
                        .restart_service_after_assets(installed_tool, service_name)
                        .await
                    {
                        return asset_result.and(Err(e));
                    }
                }
                #[cfg(target_os = "macos")]
                Installation::GuiApp { .. } => {
                    if let Err(e) = self
                        .tool_run_manager
                        .run_new_tool(installed_tool.clone())
                        .await
                    {
                        warn!(tool_id = %tool_agent_id, "Failed to relaunch GuiApp after asset updates: {:#}", e);
                    }
                }
                _ => {}
            }

            asset_result
        };

        // The assets on disk still run the repaired tool; a missing one keeps the record Installing for another repair.
        if asset_result.is_err()
            && needs_repair
            && self
                .command_params_resolver
                .missing_command_asset(installed_tool)
                .await
                .is_none()
        {
            self.mark_repaired(tool_agent_id).await;
        }

        asset_result
    }

    async fn mark_repaired(&self, tool_agent_id: &str) {
        if let Err(e) = self
            .installed_tools_service
            .set_state(tool_agent_id, ToolRecordState::Installed)
            .await
        {
            warn!(
                "Failed to finalize tool {} record to Installed after repair: {:#}",
                tool_agent_id, e
            );
        }
    }

    async fn restart_service_after_assets(
        &self,
        installed_tool: &InstalledTool,
        service_name: &str,
    ) -> Result<()> {
        let tool_agent_id = &installed_tool.tool_agent_id;
        info!(tool_id = %tool_agent_id, service = %service_name, "Restarting service tool after asset updates");

        let Err(e) = system_service::start_service(service_name).await else {
            return Ok(());
        };
        if self
            .tool_kill_service
            .is_installed_tool_running(installed_tool)
            .await
        {
            info!(tool_id = %tool_agent_id, service = %service_name, "start_service failed but the service tool is running: {:#}", e);
            return Ok(());
        }

        error!(
            tool_id = %tool_agent_id, service = %service_name,
            "Service tool could not be restarted after asset updates - leaving it Installing for a repair by the next update: {:#}",
            e
        );
        if let Err(state_err) = self
            .installed_tools_service
            .set_state(tool_agent_id, ToolRecordState::Installing)
            .await
        {
            warn!(
                "Failed to mark tool {} as installing after the failed restart: {:#}",
                tool_agent_id, state_err
            );
        }
        Err(e.context(format!(
            "Service {} could not be restarted after asset updates",
            service_name
        )))
    }

    async fn do_tool_update(
        &self,
        new_version: &str,
        message: &ToolAgentUpdateMessage,
        installed_tool: &mut crate::models::installed_tool::InstalledTool,
    ) -> Result<()> {
        let tool_agent_id = &installed_tool.tool_agent_id;

        let download_config = self
            .github_download_service
            .find_config_for_current_os(&message.download_configurations)
            .with_context(|| format!("No download config for current OS: {}", tool_agent_id))?;

        let deps = ToolUpdaterDeps {
            github_download_service: self.github_download_service.clone(),
            tool_kill_service: self.tool_kill_service.clone(),
            directory_manager: self.directory_manager.clone(),
            command_params_resolver: self.command_params_resolver.clone(),
        };

        // Check if migration is needed (installation type change)
        let target_type = download_config.installation_type;
        if needs_migration(&installed_tool.installation, target_type) {
            // Check if tool is already installed as target type (metadata might be stale)
            if let Some(actual) =
                detect_actual_installation(tool_agent_id, download_config, &self.directory_manager)
            {
                info!(tool_id = %tool_agent_id, "Detected actual installation: {:?}", actual);
                installed_tool.installation = actual;
                self.installed_tools_service
                    .save(installed_tool.clone())
                    .await
                    .with_context(|| format!("Failed to save installation: {}", tool_agent_id))?;
            } else {
                // Migration required
                info!(tool_id = %tool_agent_id, "Migration required: {:?} -> {:?}",
                      installed_tool.installation, target_type);

                let new_installation =
                    run_migration(installed_tool, download_config, target_type, deps).await?;

                installed_tool.version = new_version.to_string();
                installed_tool.installation = new_installation;
                self.installed_tools_service
                    .save(installed_tool.clone())
                    .await
                    .with_context(|| format!("Failed to save migrated tool: {}", tool_agent_id))?;

                self.register_windows_gui_app_autorun(installed_tool);

                info!(tool_id = %tool_agent_id, version = %new_version, "Migration completed successfully");
                self.publish_installed_agent_message(tool_agent_id, new_version)
                    .await;
                return Ok(());
            }
        }

        // Same-type update
        let new_installation = run_update(installed_tool, download_config, deps).await?;

        if let Some(installation) = new_installation {
            installed_tool.installation = installation;
        }

        let exec_path = self
            .directory_manager
            .get_tool_executable_path(tool_agent_id, installed_tool.installation.executable_path());
        if !clear_aside_binary(&exec_path, tool_agent_id).await {
            anyhow::bail!(
                "Pre-update process still holds {}: keeping recorded version {} instead of {} — the new binary is on disk but not running, will retry",
                exec_path.display(),
                installed_tool.version,
                new_version
            );
        }

        installed_tool.version = new_version.to_string();
        self.installed_tools_service
            .save(installed_tool.clone())
            .await
            .with_context(|| format!("Failed to save updated tool: {}", tool_agent_id))?;

        self.register_windows_gui_app_autorun(installed_tool);

        info!(tool_id = %tool_agent_id, version = %new_version, "Update completed successfully");
        self.publish_installed_agent_message(tool_agent_id, new_version)
            .await;

        Ok(())
    }

    async fn fetch_asset<'a>(
        &self,
        tool_agent_id: &str,
        asset: &'a AssetUpdate,
        installed_tool: &InstalledTool,
    ) -> Result<FetchedAsset<'a>> {
        let asset_id = &asset.asset_id;
        let new_version = asset
            .version
            .as_deref()
            .with_context(|| format!("Asset {} has no version", asset_id))?;

        // Use executable flag from installed asset (set when an update first recorded it), fallback to message
        let is_executable = installed_tool
            .assets
            .iter()
            .find(|a| a.id == *asset_id)
            .map(|a| a.executable)
            .unwrap_or(asset.executable);

        info!(
            asset_id = %asset_id,
            tool_id = %tool_agent_id,
            version = %new_version,
            "Processing asset update"
        );

        let download_configs = asset
            .download_configurations
            .as_ref()
            .with_context(|| format!("Asset {} has no download configurations", asset_id))?;

        let config = self
            .github_download_service
            .find_config_for_current_os(download_configs)
            .with_context(|| format!("No download config for current OS: {}", asset_id))?;

        let bytes = self
            .github_download_service
            .download_and_extract(config)
            .await
            .with_context(|| format!("Failed to download asset: {}", asset_id))?;

        Ok(FetchedAsset {
            asset_id,
            new_version,
            is_executable,
            asset_path: self.directory_manager.get_asset_path(
                tool_agent_id,
                &config.target_file_name,
                is_executable,
            ),
            bytes,
        })
    }

    async fn apply_asset(
        &self,
        tool_agent_id: &str,
        fetched: FetchedAsset<'_>,
        installed_tool: &mut InstalledTool,
    ) -> Result<()> {
        let FetchedAsset {
            asset_id,
            new_version,
            is_executable,
            asset_path,
            bytes,
        } = fetched;

        if is_executable {
            #[cfg(target_os = "macos")]
            self.tool_kill_service
                .stop_asset(asset_id, tool_agent_id)
                .await
                .with_context(|| format!("Failed to stop asset {} before replace", asset_id))?;
            binary_writer::replace_executable(&bytes, &asset_path)
                .await
                .with_context(|| format!("Failed to write executable asset: {}", asset_id))?;
        } else {
            tokio::fs::write(&asset_path, &bytes)
                .await
                .with_context(|| format!("Failed to write asset: {}", asset_id))?;
        }

        info!(asset_id = %asset_id, path = %asset_path.display(), "Asset written");

        if let Some(existing_asset) = installed_tool.assets.iter_mut().find(|a| a.id == asset_id) {
            existing_asset.version = new_version.to_string();
        } else {
            installed_tool.assets.push(InstalledAsset {
                id: asset_id.to_string(),
                version: new_version.to_string(),
                executable: is_executable,
            });
        }

        self.installed_tools_service
            .save(installed_tool.clone())
            .await
            .with_context(|| {
                format!(
                    "Failed to save installed tool after asset update: {}",
                    tool_agent_id
                )
            })?;

        self.publish_installed_agent_message(asset_id, new_version)
            .await;

        info!(
            asset_id = %asset_id,
            tool_id = %tool_agent_id,
            version = %new_version,
            "Asset update completed"
        );

        Ok(())
    }

    async fn publish_installed_agent_message(&self, id: &str, version: &str) {
        info!(id = %id, "Publishing installed agent message");
        match self.config_service.get_machine_id() {
            Ok(machine_id) => {
                if let Err(e) = self
                    .installed_agent_publisher
                    .publish(machine_id, id.to_string(), version.to_string())
                    .await
                {
                    warn!(id = %id, error = %e, "Failed to publish installed agent message");
                }
            }
            Err(e) => {
                warn!(id = %id, error = %e, "Failed to get machine_id");
            }
        }
    }

    pub async fn publish_installed_versions(&self) {
        let tools = match self.installed_tools_service.get_all().await {
            Ok(tools) => tools,
            Err(e) => {
                warn!(
                    "Failed to read installed tools, their versions are not published: {:#}",
                    e
                );
                return;
            }
        };
        for tool in tools
            .iter()
            .filter(|tool| tool.state == ToolRecordState::Installed)
        {
            self.publish_tool_versions(tool).await;
        }
    }

    async fn publish_tool_versions(&self, tool: &InstalledTool) {
        self.publish_installed_agent_message(&tool.tool_agent_id, &tool.version)
            .await;
        for asset in &tool.assets {
            self.publish_installed_agent_message(&asset.id, &asset.version)
                .await;
        }
    }

    #[allow(unused_variables)]
    fn register_windows_gui_app_autorun(
        &self,
        installed_tool: &crate::models::installed_tool::InstalledTool,
    ) {
        #[cfg(target_os = "windows")]
        if let Installation::GuiApp { .. } = &installed_tool.installation {
            let tool_agent_id = &installed_tool.tool_agent_id;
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
    }

    /// Relaunch a just-updated Windows GUI app once in the user session (the update killed it; autorun owns later logons).
    #[allow(unused_variables)]
    fn relaunch_windows_gui_app(
        &self,
        installed_tool: &crate::models::installed_tool::InstalledTool,
    ) {
        #[cfg(target_os = "windows")]
        if let Installation::GuiApp { .. } = &installed_tool.installation {
            let tool_agent_id = &installed_tool.tool_agent_id;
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
            match crate::platform::user_session::launch_in_user_session(&command_path, &launch_args)
            {
                Ok(pid) => {
                    info!(tool_id = %tool_agent_id, pid, "Relaunched updated GuiApp in user session (fire-and-forget)");
                }
                Err(e) => {
                    warn!(tool_id = %tool_agent_id, error = %e,
                          "Failed to relaunch updated GuiApp - it will start at the next logon via autorun");
                }
            }
        }
    }
}
