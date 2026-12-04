use crate::config::update_config::{ALLOW_DOWNGRADE, STAGED_VERSION_PROBE_TIMEOUT_SECS};
use crate::models::openframe_client_info::ClientUpdateStatus;
use crate::models::openframe_client_update_message::OpenFrameClientUpdateMessage;
use crate::models::update_state::{UpdatePhase, UpdateState};
use crate::platform::binary_version;
use crate::platform::directories::get_update_staging_directory;
use crate::platform::updater_launcher::{self, LaunchedUpdater, UpdaterParams};
use crate::service::FULL_SERVICE_NAME;
use crate::services::github_download_service::GithubDownloadService;
use crate::services::last_known_good_service::LastKnownGoodService;
use crate::services::openframe_client_info_service::OpenFrameClientInfoService;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::update_handler_service::UpdateHandlerService;
use crate::services::update_state_service::UpdateStateService;
use crate::utils::fs::JsonFile;
use crate::utils::in_progress::InProgressView;
use crate::utils::version_comparator;
use anyhow::{anyhow, Context, Result};
use semver::Version;
use std::path::{Path, PathBuf};
use std::process::ExitStatus;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tracing::{error, info, warn};
use uuid::Uuid;

#[derive(Debug, PartialEq)]
pub enum UpdateLaunch {
    Launched,
    Skipped,
}

/// Marks an update as in progress until dropped
pub struct UpdateGuard(Arc<AtomicBool>);

impl UpdateGuard {
    fn acquire(flag: &Arc<AtomicBool>) -> Option<Self> {
        flag.compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
            .is_ok()
            .then(|| Self(flag.clone()))
    }
}

impl Drop for UpdateGuard {
    fn drop(&mut self) {
        self.0.store(false, Ordering::Release);
        info!("Released update lock");
    }
}

#[derive(Clone)]
pub struct OpenFrameClientUpdateService {
    client_info_service: OpenFrameClientInfoService,
    github_download_service: GithubDownloadService,
    update_state_service: UpdateStateService,
    last_known_good_service: LastKnownGoodService,
    tool_run_manager: ToolRunManager,
    tool_ops: ToolOps,
    package_upgrades: InProgressView,
    update_handler_service: UpdateHandlerService,
    /// Set from the update request until the updater is done with this process
    update_in_progress: Arc<AtomicBool>,
    #[cfg(test)]
    running_client_trusted: bool,
}

impl OpenFrameClientUpdateService {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        client_info_service: OpenFrameClientInfoService,
        github_download_service: GithubDownloadService,
        update_state_service: UpdateStateService,
        last_known_good_service: LastKnownGoodService,
        tool_run_manager: ToolRunManager,
        tool_ops: ToolOps,
        package_upgrades: InProgressView,
        update_handler_service: UpdateHandlerService,
    ) -> Self {
        Self {
            client_info_service,
            github_download_service,
            update_state_service,
            last_known_good_service,
            tool_run_manager,
            tool_ops,
            package_upgrades,
            update_handler_service,
            update_in_progress: Arc::new(AtomicBool::new(false)),
            #[cfg(test)]
            running_client_trusted: false,
        }
    }

    /// Tests have no Flamingo-signed binary to stand for the running client.
    #[cfg(all(test, any(target_os = "macos", windows)))]
    pub(crate) fn trusting_the_running_client(mut self) -> Self {
        self.running_client_trusted = true;
        self
    }

    /// Takes the update slot and parks new tool operations, unless another update, a tool or a package upgrade holds them
    pub fn reserve(&self, message: &OpenFrameClientUpdateMessage) -> Result<UpdateGuard> {
        let requested_version = message.version.trim();
        info!("Received update request for version: {}", requested_version);

        // 1. Held until the updater is done with this process, so a redelivery cannot overlap a live script
        let Some(guard) = UpdateGuard::acquire(&self.update_in_progress) else {
            warn!(
                "Update already in progress, ignoring duplicate request for version: {}",
                requested_version
            );
            return Err(anyhow!("Update already in progress"));
        };
        info!("Acquired update lock for version: {}", requested_version);

        // apply() skips the running version, so it neither parks tool operations nor waits for them
        if Self::is_running_version(requested_version) {
            return Ok(guard);
        }

        self.tool_run_manager.mark_client_update_pending();

        if let Some(busy) = self.busy_with() {
            warn!(
                "{} in progress, deferring client update to version {} (will redeliver)",
                busy, requested_version
            );
            return Err(anyhow!("{} in progress, deferring client update", busy));
        }
        Ok(guard)
    }

    /// What must finish before the agent may be replaced; the client update waits for it.
    fn busy_with(&self) -> Option<&'static str> {
        if self.tool_ops.any_busy() {
            Some("Tool operation")
        } else if self.package_upgrades.is_active() {
            Some("Package upgrade")
        } else {
            None
        }
    }

    /// Update processing with version validation and safety checks, under a reserved update slot
    pub async fn apply(
        &self,
        message: OpenFrameClientUpdateMessage,
        guard: UpdateGuard,
    ) -> Result<UpdateLaunch> {
        let requested_version = message.version.trim();

        // 2. Validate version format
        if !Self::is_valid_version(requested_version) {
            error!("Invalid version format: {}", requested_version);
            return Err(anyhow!("Invalid version format: {}", requested_version));
        }

        let requested_semver = Self::parse_version(requested_version)
            .with_context(|| format!("Failed to parse requested version: {}", requested_version))?;
        let canonical_version = requested_semver.to_string();

        if Self::is_running_version(requested_version) {
            info!(
                "Already running version {}, ignoring update request",
                canonical_version
            );
            self.tool_run_manager.clear_client_update_pending();
            return Ok(UpdateLaunch::Skipped);
        }

        if !ALLOW_DOWNGRADE {
            let anchor = match self.last_known_good_service.load().await {
                Ok(anchor) => anchor,
                Err(e) => {
                    warn!(
                        "Failed to load last-known-good anchor, skipping downgrade guard: {:#}",
                        e
                    );
                    None
                }
            };
            if let Some(anchor) = anchor {
                match Self::parse_version(&anchor) {
                    Ok(anchor_semver)
                        if version_comparator::precedence(&requested_semver, &anchor_semver)
                            == std::cmp::Ordering::Less =>
                    {
                        warn!(
                            "refusing downgrade to {} — anchored at {}",
                            requested_version, anchor
                        );
                        self.tool_run_manager.clear_client_update_pending();
                        return Ok(UpdateLaunch::Skipped);
                    }
                    Ok(_) => {}
                    Err(e) => warn!(
                        "Failed to parse last-known-good anchor '{}': {:#}",
                        anchor, e
                    ),
                }
            }
        }

        // 4. Log current version for informational purposes
        match self.client_info_service.get().await {
            Ok(client_info) if !client_info.current_version.is_empty() => info!(
                "Updating from version {} to {}",
                client_info.current_version, requested_version
            ),
            Ok(_) => info!(
                "No current version set, installing version: {}",
                requested_version
            ),
            Err(e) => error!(
                "Failed to get current client info, updating to {} anyway: {:#}",
                requested_version, e
            ),
        }

        // 5. Track the update; it is saved once, right before the updater launches
        let mut update_state = UpdateState::new(canonical_version.clone());

        // 6. Set update status to updating; bookkeeping only, so a failure must not block the update
        if let Err(e) = self
            .client_info_service
            .set_update_status(
                ClientUpdateStatus::Updating,
                Some(canonical_version.clone()),
            )
            .await
        {
            error!("Failed to set update status to Updating: {:#}", e);
        }

        info!("Starting update to version {}", requested_version);

        // Execute update with status rollback
        let update_result = self
            .execute_update(&message, &requested_semver, &mut update_state, guard)
            .await;

        // Handle errors: set status to Failed and drop any update state (execute_update removed the staged binary)
        if let Err(ref e) = update_result {
            error!("Update failed: {:#}", e);

            // Set status to Failed
            if let Err(status_err) = self
                .client_info_service
                .set_update_status(ClientUpdateStatus::Failed, Some(canonical_version.clone()))
                .await
            {
                error!("Failed to set update status to Failed: {:#}", status_err);
            }

            // a stale state from an earlier attempt would otherwise feed the boot crash-loop guard
            if let Err(clear_err) = self.update_state_service.clear().await {
                warn!("Failed to clear the update state: {:#}", clear_err);
            }

            info!("Update failed, NATS will retry");
        }

        update_result.map(|()| UpdateLaunch::Launched)
    }

    /// Execute the actual update process
    async fn execute_update(
        &self,
        message: &OpenFrameClientUpdateMessage,
        expected_version: &Version,
        update_state: &mut UpdateState,
        guard: UpdateGuard,
    ) -> Result<()> {
        // 1. Find the appropriate download configuration for current OS
        let download_config = self
            .github_download_service
            .find_config_for_current_os(&message.download_configurations)
            .context("Failed to find download configuration for current OS")?;

        info!(
            "Using download configuration for OS: {}",
            download_config.os
        );

        // 2. Download and extract binary using GithubDownloadService
        let binary_bytes = match self
            .github_download_service
            .download_unchecked(download_config)
            .await
        {
            Ok(bytes) => bytes,
            Err(e) => {
                error!("Download failed: {:#}", e);
                return Err(e.context("Failed to download and extract update"));
            }
        };

        info!(
            "Binary downloaded and extracted ({} bytes)",
            binary_bytes.len()
        );

        self.tool_run_manager.mark_client_update_pending();

        let current_exe =
            std::env::current_exe().context("Failed to get current executable path")?;

        // 3. Stage the extracted binary for the updater script
        let staged_path = match self
            .stage_binary(&binary_bytes, &download_config.target_file_name)
            .await
        {
            Ok(path) => path,
            Err(e) => {
                error!("Failed to stage binary: {:#}", e);
                return Err(e.context("Failed to stage update binary"));
            }
        };

        info!("Update binary staged: {}", staged_path.display());

        if let Err(e) = self.require_signed_update(&staged_path, &current_exe).await {
            error!("Staged binary rejected: {:#}", e);
            Self::remove_staged_binary(&staged_path, "the signature check");
            return Err(e);
        }

        // Refused before the service stops, so a wrong build costs no restart; the delivery engine re-runs a failed update
        if let Err(e) = Self::verify_staged_version(&staged_path, expected_version).await {
            error!("Staged binary rejected: {:#}", e);
            Self::remove_staged_binary(&staged_path, "the version check");
            return Err(e);
        }

        // 4. Launch update process (platform-specific)
        let params = UpdaterParams {
            binary_path: staged_path.clone(),
            target_exe: current_exe,
            service_name: FULL_SERVICE_NAME.to_string(),
            update_state_path: self.update_state_service.get_state_file_path(),
            target_version: update_state.target_version.clone(),
            boot_marker_path: self
                .last_known_good_service
                .boot_marker_path()
                .to_path_buf(),
            lkg_path: self.last_known_good_service.reserve_path().to_path_buf(),
            transcript_path: self
                .last_known_good_service
                .new_transcript_path(&update_state.target_version),
            rollback_only: false,
        };

        if let Some(busy) = self.busy_with() {
            warn!(
                "{} started during client download, deferring client update (will redeliver)",
                busy
            );
            Self::remove_staged_binary(&staged_path, "deferring");
            return Err(anyhow!(
                "{} started during download, deferring client update",
                busy
            ));
        }

        // The updater script needs the state file; any earlier failure leaves none behind
        update_state.set_phase(UpdatePhase::UpdaterLaunched);
        if let Err(e) = self.update_state_service.save(update_state).await {
            Self::remove_staged_binary(&staged_path, "the state save failure");
            return Err(e);
        }

        // If launch failed, cleanup staged binary and state
        let launched = match updater_launcher::launch_updater(params).await {
            Ok(launched) => launched,
            Err(e) => {
                error!("Failed to launch updater: {:#}", e);
                Self::remove_staged_binary(&staged_path, "launch failure");
                return Err(e);
            }
        };

        // Stop all tool run loops to prevent launching processes during shutdown.
        self.tool_run_manager.signal_shutdown();
        self.watch_updater_exit(
            launched,
            guard,
            staged_path,
            update_state.target_version.clone(),
        );

        info!("Update process launched, service will be stopped by update script");
        Ok(())
    }

    /// The script's first real action stops this service, so an exit seen while we are alive means it failed before the swap.
    fn watch_updater_exit(
        &self,
        launched: LaunchedUpdater,
        guard: UpdateGuard,
        staged_path: PathBuf,
        target_version: String,
    ) {
        let Some(exit_watch) = launched.exit_watch else {
            return;
        };
        let this = self.clone();
        tokio::spawn(async move {
            let _guard = guard;
            if let Ok(Some(status)) = exit_watch.await {
                this.handle_updater_early_exit(status, &staged_path, &target_version)
                    .await;
            }
        });
    }

    /// Finishes the failure here instead of waiting for a boot that never comes: report it, clear the state, resume the tools.
    async fn handle_updater_early_exit(
        &self,
        status: ExitStatus,
        staged_path: &Path,
        target_version: &str,
    ) {
        if status.success() {
            warn!(
                "Updater for {} reported success while this process is still running, leaving the update state to the next boot",
                target_version
            );
            return;
        }

        if let Err(e) = tokio::fs::remove_file(staged_path).await {
            if e.kind() != std::io::ErrorKind::NotFound {
                warn!(
                    "Failed to remove staged binary {}: {}",
                    staged_path.display(),
                    e
                );
            }
        }

        let mut state = match self.update_state_service.read_state().await {
            Ok(JsonFile::Parsed(state)) => state,
            Ok(JsonFile::Missing) => {
                warn!(
                    "Updater for {} exited early and the update state is gone (client uninstalled?), nothing to finish",
                    target_version
                );
                return;
            }
            Ok(JsonFile::Corrupt) => UpdateState::new(target_version.to_string()),
            Err(e) => {
                warn!(
                    "Updater for {} exited early and the update state is unreadable: {:#}",
                    target_version, e
                );
                UpdateState::new(target_version.to_string())
            }
        };

        // Died before stamping a phase (parse error, killed): record what the launcher saw
        if !matches!(state.phase, UpdatePhase::Failed | UpdatePhase::RolledBack) {
            state.set_phase(UpdatePhase::Failed);
            state.last_error = Some(format!(
                "updater exited with {} before stopping the service, see its output log",
                status
            ));
        }

        if let Err(e) = self.update_handler_service.handle_failure(state).await {
            warn!(
                "Failed to finish the aborted update to {}: {:#}",
                target_version, e
            );
        }

        self.tool_run_manager.clear_client_update_pending();
        if let Err(e) = self.tool_run_manager.resume_after_update_failure().await {
            warn!(
                "Failed to resume tool supervision after the aborted update to {}: {:#}",
                target_version, e
            );
        }
    }

    /// Writes the extracted binary to the staging dir for the updater script. The UUID name means
    /// nothing can read it before we return, so no atomic-rename or fsync ceremony is needed.
    async fn stage_binary(&self, binary_bytes: &[u8], binary_name: &str) -> Result<PathBuf> {
        let staging_dir = get_update_staging_directory();
        tokio::fs::create_dir_all(&staging_dir)
            .await
            .context("Failed to create update staging directory")?;
        let binary_path = staging_dir.join(format!(
            "openframe-update-{}-{}",
            Uuid::new_v4(),
            binary_name
        ));
        tokio::fs::write(&binary_path, binary_bytes)
            .await
            .context("Failed to write staged binary")?;
        Ok(binary_path)
    }

    /// A refusal stands only when the running client passes the same check. When it fails too, this host
    /// cannot verify our signatures, and refusing would end every later update here.
    async fn require_signed_update(&self, staged_path: &Path, running_client: &Path) -> Result<()> {
        let downloads = &self.github_download_service;
        let Err(refused) = downloads
            .require_signed(staged_path, None, "the staged client update")
            .await
        else {
            return Ok(());
        };
        if self.running_client_signed(running_client).await {
            return Err(refused);
        }
        error!("The running client fails the same signature check, so this host cannot verify signatures; installing the update: {refused:#}");
        Ok(())
    }

    async fn running_client_signed(&self, running_client: &Path) -> bool {
        #[cfg(test)]
        if self.running_client_trusted {
            return true;
        }
        self.github_download_service
            .require_signed(running_client, None, "the running client")
            .await
            .is_ok()
    }

    fn remove_staged_binary(staged_path: &Path, after: &str) {
        if let Err(e) = std::fs::remove_file(staged_path) {
            warn!("Failed to remove staged binary after {}: {}", after, e);
        }
    }

    /// Parse version string into semver Version
    /// Supports formats like: "1.2.3", "v1.2.3", "1.2.3-beta", "1.2.3+build"
    fn parse_version(version: &str) -> Result<Version> {
        version_comparator::parse_version(version)
            .with_context(|| format!("Failed to parse version: {}", version))
    }

    /// Refuses the staged binary only when it clearly reports another version; one that cannot tell is installed unverified
    async fn verify_staged_version(staged_path: &Path, expected: &Version) -> Result<()> {
        let limit = Duration::from_secs(STAGED_VERSION_PROBE_TIMEOUT_SECS);
        let Some(reported) = binary_version::reported_version(staged_path, limit).await else {
            warn!(
                "Could not read the version of the staged binary, installing it unverified as {}",
                expected
            );
            return Ok(());
        };
        if version_comparator::precedence(&reported, expected) != std::cmp::Ordering::Equal {
            return Err(anyhow!(
                "Downloaded binary reports version {}, expected {}; not installing it",
                reported,
                expected
            ));
        }
        info!("Staged binary reports the expected version {}", reported);
        Ok(())
    }

    /// The request names the version this binary was built as
    fn is_running_version(version: &str) -> bool {
        Self::is_valid_version(version)
            && Self::parse_version(version)
                .is_ok_and(|parsed| parsed.to_string() == env!("OPENFRAME_VERSION"))
    }

    /// Validate version format (basic semver check)
    fn is_valid_version(version: &str) -> bool {
        !version.is_empty()
            && version
                .chars()
                .next()
                .map(|c| c.is_ascii_digit() || c == 'v')
                .unwrap_or(false)
            && version
                .trim_start_matches('v')
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-' || c == '+')
    }
}

#[cfg(test)]
#[path = "openframe_client_update_service_tests.rs"]
mod tests;
