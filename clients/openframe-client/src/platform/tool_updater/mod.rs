#[cfg(target_os = "macos")]
mod gui_app;
mod migration;
mod service;
mod standard;

#[cfg(target_os = "macos")]
pub use gui_app::GuiAppToolUpdater;
pub use migration::{create_migrator, needs_migration, MigrationContext, ToolMigrator};
pub use service::ServiceToolUpdater;
pub use standard::StandardToolUpdater;

use anyhow::{Context, Result};
use async_trait::async_trait;
use bytes::Bytes;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use tokio::fs;
use tracing::{error, info, warn};

use crate::models::{DownloadConfiguration, Installation, InstallationType, InstalledTool};
use crate::platform::{binary_writer, DirectoryManager};
use crate::services::{GithubDownloadService, ToolCommandParamsResolver, ToolKillService};

#[derive(Debug, Clone)]
pub struct UpdateContext {
    pub backup_path: Option<PathBuf>,
    pub needs_restart: bool,
}

impl Default for UpdateContext {
    fn default() -> Self {
        Self {
            backup_path: None,
            needs_restart: true,
        }
    }
}

#[async_trait]
pub trait ToolUpdater: Send + Sync {
    /// Downloads the new version (the binary, or the archive of a macOS bundle) without touching the running tool.
    async fn fetch(&self, tool: &InstalledTool, config: &DownloadConfiguration) -> Result<Bytes>;

    async fn prepare(&self, tool: &InstalledTool) -> Result<UpdateContext>;

    async fn apply(
        &self,
        tool: &InstalledTool,
        config: &DownloadConfiguration,
        fetched: Bytes,
    ) -> Result<Option<Installation>>;

    async fn finalize(&self, tool: &InstalledTool, ctx: &UpdateContext) -> Result<()>;

    async fn rollback(&self, tool: &InstalledTool, ctx: &UpdateContext) -> Result<()>;
}

#[derive(Clone)]
pub struct ToolUpdaterDeps {
    pub github_download_service: GithubDownloadService,
    pub tool_kill_service: ToolKillService,
    pub directory_manager: DirectoryManager,
    pub command_params_resolver: ToolCommandParamsResolver,
}

pub fn create_updater(installation: &Installation, deps: ToolUpdaterDeps) -> Arc<dyn ToolUpdater> {
    match installation {
        Installation::Standard { .. } => Arc::new(StandardToolUpdater::new(deps)),
        Installation::GuiApp { .. } => {
            #[cfg(target_os = "macos")]
            {
                Arc::new(GuiAppToolUpdater::new(deps))
            }
            #[cfg(not(target_os = "macos"))]
            {
                // TODO: Implement proper Windows GuiApp updater
                // For now, use StandardToolUpdater which handles binary download/replace
                Arc::new(StandardToolUpdater::new(deps))
            }
        }
        Installation::Service { .. } => Arc::new(ServiceToolUpdater::new(deps)),
    }
}

pub async fn run_update(
    tool: &InstalledTool,
    config: &DownloadConfiguration,
    deps: ToolUpdaterDeps,
) -> Result<Option<Installation>> {
    let updater = create_updater(&tool.installation, deps);
    run_updater(updater.as_ref(), tool, config).await
}

/// fetch -> prepare (stop) -> apply -> finalize: a failed download leaves the running tool untouched.
async fn run_updater(
    updater: &dyn ToolUpdater,
    tool: &InstalledTool,
    config: &DownloadConfiguration,
) -> Result<Option<Installation>> {
    let tool_id = &tool.tool_agent_id;

    info!(tool_id = %tool_id, "Phase 1: Downloading update");
    let fetched = updater.fetch(tool, config).await.with_context(|| {
        format!(
            "Failed to download update for: {}, the running tool was not touched",
            tool_id
        )
    })?;

    info!(tool_id = %tool_id, "Phase 2: Preparing update");
    let ctx = updater
        .prepare(tool)
        .await
        .with_context(|| format!("Failed to prepare update for: {}", tool_id))?;

    // A new binary that cannot start (e.g. blocked by security software) must not replace a working one
    let result = async {
        info!(tool_id = %tool_id, "Phase 3: Applying update");
        let new_installation = updater
            .apply(tool, config, fetched)
            .await
            .with_context(|| format!("Update failed for: {}", tool_id))?;

        info!(tool_id = %tool_id, "Phase 4: Finalizing update");
        let mut finalize_tool = tool.clone();
        if let Some(installation) = &new_installation {
            finalize_tool.installation = installation.clone();
        }
        updater
            .finalize(&finalize_tool, &ctx)
            .await
            .with_context(|| format!("Failed to finalize update for: {}", tool_id))?;
        Ok(new_installation)
    }
    .await;
    if let Err(e) = &result {
        error!(tool_id = %tool_id, error = %format!("{e:#}"), "Update failed, rolling back");
        if let Err(rollback_err) = updater.rollback(tool, &ctx).await {
            error!(tool_id = %tool_id, error = %rollback_err, "Rollback also failed");
        }
    }
    result
}

pub async fn run_migration(
    tool: &InstalledTool,
    config: &DownloadConfiguration,
    target_type: InstallationType,
    deps: ToolUpdaterDeps,
) -> Result<Installation> {
    let tool_id = &tool.tool_agent_id;

    let migrator = create_migrator(&tool.installation, target_type, deps)?.ok_or_else(|| {
        anyhow::anyhow!(
            "No migration needed: {:?} -> {:?}",
            tool.installation,
            target_type
        )
    })?;

    info!(tool_id = %tool_id, "Migration Phase 1: Preparing");
    let ctx = migrator
        .prepare(tool)
        .await
        .with_context(|| format!("Failed to prepare migration for: {}", tool_id))?;

    info!(tool_id = %tool_id, "Migration Phase 2: Migrating");
    match migrator.migrate(tool, config, &ctx).await {
        Ok(new_installation) => {
            info!(tool_id = %tool_id, "Migration Phase 3: Finalizing");
            migrator
                .finalize(tool, &new_installation, &ctx)
                .await
                .with_context(|| format!("Failed to finalize migration for: {}", tool_id))?;

            info!(tool_id = %tool_id, "Migration completed: {:?}", new_installation);
            Ok(new_installation)
        }
        Err(e) => {
            error!(tool_id = %tool_id, error = %e, "Migration failed, attempting rollback");
            if let Err(rollback_err) = migrator.rollback(tool, &ctx).await {
                error!(tool_id = %tool_id, error = %rollback_err, "Rollback also failed");
            }
            Err(e).with_context(|| format!("Migration failed for: {}", tool_id))
        }
    }
}

/// Delete a leftover `.old` rename-aside; returns false when it is locked.
pub(crate) async fn clear_aside_binary(exec_path: &Path, tool_agent_id: &str) -> bool {
    let aside = binary_writer::aside_path(exec_path);
    if !aside.exists() {
        return true;
    }
    match fs::remove_file(&aside).await {
        Ok(()) => {
            info!(tool_id = %tool_agent_id, "Removed stale aside binary: {}", aside.display());
            true
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => true,
        Err(e) => {
            warn!(tool_id = %tool_agent_id, "Cannot remove {}: {e}", aside.display());
            false
        }
    }
}

/// Whether a pre-update process still runs from the `.old` rename-aside. Any other holder (e.g. an AV scan) only leaves the file for the next update to delete.
#[cfg_attr(not(windows), allow(unused_variables))]
pub(crate) async fn old_binary_running(
    tool_kill_service: &ToolKillService,
    exec_path: &Path,
    tool_agent_id: &str,
) -> bool {
    if clear_aside_binary(exec_path, tool_agent_id).await {
        return false;
    }
    #[cfg(windows)]
    if !tool_kill_service.is_aside_running(exec_path).await {
        warn!(tool_id = %tool_agent_id,
              "The old binary is held, but no process runs from it; the next update deletes it");
        return false;
    }
    true
}

/// Post-kill visibility check: a surviving process keeps running the old version until it exits.
pub(crate) async fn log_update_survivors(deps: &ToolUpdaterDeps, tool: &InstalledTool) {
    if deps.tool_kill_service.is_installed_tool_running(tool).await {
        error!(tool_id = %tool.tool_agent_id,
               "Tool process still running after stop — update proceeds, but the running instance stays on the old version until it exits");
    }
}

pub(crate) async fn backup_binary(
    source_path: &Path,
    tool_agent_id: &str,
) -> Result<Option<PathBuf>> {
    if !source_path.exists() {
        info!(tool_id = %tool_agent_id, "No existing binary to backup at: {}", source_path.display());
        return Ok(None);
    }

    let backup_path = source_path.with_extension("backup");
    info!(tool_id = %tool_agent_id, "Backing up binary: {} -> {}",
          source_path.display(), backup_path.display());

    fs::copy(source_path, &backup_path)
        .await
        .with_context(|| format!("Failed to backup: {}", source_path.display()))?;

    Ok(Some(backup_path))
}

#[cfg(windows)]
pub(crate) async fn download_and_write_binary(
    deps: &ToolUpdaterDeps,
    config: &DownloadConfiguration,
    target_path: &Path,
    tool_agent_id: &str,
) -> Result<()> {
    info!(tool_id = %tool_agent_id, "Downloading binary from: {}", config.link);
    let binary_bytes = deps
        .github_download_service
        .download_and_extract(config)
        .await
        .with_context(|| format!("Failed to download: {}", tool_agent_id))?;

    info!(tool_id = %tool_agent_id, "Writing binary to: {}", target_path.display());
    binary_writer::write_executable(&binary_bytes, target_path)
        .await
        .with_context(|| format!("Failed to write binary for: {}", tool_agent_id))
}

pub(crate) async fn cleanup_backup(backup_path: Option<&PathBuf>, tool_agent_id: &str) {
    let Some(path) = backup_path else { return };

    if !path.exists() {
        return;
    }

    info!(tool_id = %tool_agent_id, "Removing backup: {}", path.display());
    if let Err(e) = fs::remove_file(path).await {
        warn!(tool_id = %tool_agent_id, "Failed to remove backup: {:#}", e);
    }
}

pub(crate) async fn restore_from_backup(
    backup_path: Option<&PathBuf>,
    target_path: &Path,
    tool_agent_id: &str,
) -> Result<()> {
    let Some(backup) = backup_path else {
        warn!(tool_id = %tool_agent_id, "No backup available for rollback");
        return Ok(());
    };

    if !backup.exists() {
        warn!(tool_id = %tool_agent_id, "Backup file not found: {}", backup.display());
        return Ok(());
    }

    info!(tool_id = %tool_agent_id, "Restoring from backup: {} -> {}",
          backup.display(), target_path.display());

    let bytes = fs::read(backup)
        .await
        .with_context(|| "Failed to read the backup")?;
    binary_writer::replace_executable(&bytes, target_path)
        .await
        .with_context(|| "Failed to restore from backup")?;

    cleanup_backup(backup_path, tool_agent_id).await;

    info!(tool_id = %tool_agent_id, "Rollback completed");
    Ok(())
}

#[cfg(test)]
#[path = "mod_tests.rs"]
mod tests;
