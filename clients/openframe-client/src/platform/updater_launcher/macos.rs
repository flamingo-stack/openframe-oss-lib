use anyhow::{anyhow, Context, Result};
use std::os::unix::fs::PermissionsExt;
use std::path::Path;
use std::process::Command;
use std::time::Duration;
use tracing::info;
use uuid::Uuid;

use super::{LaunchedUpdater, UpdaterParams};
use crate::config::update_config::BOOT_MARKER_WAIT_SECS;
use crate::platform::directories::get_update_staging_directory;
use crate::platform::system_service::running_pid;
use crate::platform::update_scripts::{UPDATER_PLIST_TEMPLATE, UPDATE_SCRIPT_MACOS};

const UPDATER_LABEL: &str = "com.openframe.updater";
const UPDATER_STOP_POLLS: usize = 100;

/// Stops a running client update; true when there was one.
pub(crate) async fn stop_updater(_target_exe: &Path) -> Result<bool> {
    if running_pid(UPDATER_LABEL).await?.is_none() {
        return Ok(false);
    }
    info!("Stopping a running client update");
    tokio::process::Command::new("launchctl")
        .args(["remove", UPDATER_LABEL])
        .output()
        .await
        .context("Failed to run launchctl remove")?;
    for _ in 0..UPDATER_STOP_POLLS {
        if running_pid(UPDATER_LABEL).await?.is_none() {
            return Ok(true);
        }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    Err(anyhow!(
        "A client update is running and could not be stopped"
    ))
}

/// Launch bash updater script on macOS
/// Creates a temporary launchd job to ensure the script survives service stop
pub async fn launch_updater(params: UpdaterParams) -> Result<LaunchedUpdater> {
    info!("Launching macOS bash updater");

    let staging_dir = get_update_staging_directory();
    tokio::fs::create_dir_all(&staging_dir)
        .await
        .context("Failed to create update staging directory")?;
    let script_path = staging_dir.join(format!("openframe-updater-{}.sh", Uuid::new_v4()));

    tokio::fs::write(&script_path, UPDATE_SCRIPT_MACOS)
        .await
        .context("Failed to write bash script")?;

    // Make script executable
    let mut perms = std::fs::metadata(&script_path)?.permissions();
    perms.set_mode(0o755);
    std::fs::set_permissions(&script_path, perms)
        .context("Failed to set script executable permissions")?;

    info!("Bash script saved to: {}", script_path.display());

    info!(
        "Launching updater with: binary={}, service={}, target={}, state={}",
        params.binary_path.display(),
        params.service_name,
        params.target_exe.display(),
        params.update_state_path
    );

    // Create a temporary plist to run the update script as a one-shot launchd job
    // This ensures the script survives when our service is stopped
    let plist_path = staging_dir.join("com.openframe.updater.plist");

    // Remove any leftover updater job from a previous failed update
    let _ = Command::new("launchctl")
        .arg("remove")
        .arg(UPDATER_LABEL)
        .output();

    let plist_content = UPDATER_PLIST_TEMPLATE
        .replace("{SCRIPT_PATH}", &script_path.to_string_lossy())
        .replace("{BINARY_PATH}", &params.binary_path.to_string_lossy())
        .replace("{SERVICE_LABEL}", &params.service_name)
        .replace("{TARGET_EXE}", &params.target_exe.to_string_lossy())
        .replace("{UPDATE_STATE_PATH}", &params.update_state_path)
        .replace("{TARGET_VERSION}", &params.target_version)
        .replace(
            "{BOOT_MARKER_PATH}",
            &params.boot_marker_path.to_string_lossy(),
        )
        .replace("{LKG_PATH}", &params.lkg_path.to_string_lossy())
        .replace(
            "{BOOT_MARKER_WAIT_SECS}",
            &BOOT_MARKER_WAIT_SECS.to_string(),
        )
        .replace(
            "{ROLLBACK_ONLY}",
            if params.rollback_only { "1" } else { "0" },
        )
        .replace(
            "{TRANSCRIPT_PATH}",
            &params.transcript_path.to_string_lossy(),
        );

    std::fs::write(&plist_path, &plist_content).context("Failed to write updater plist")?;

    info!("Updater plist created at: {}", plist_path.display());

    // Load the plist to start the updater job
    let output = Command::new("launchctl")
        .arg("load")
        .arg(&plist_path)
        .output()
        .context("Failed to load updater plist")?;

    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        return Err(anyhow!("Failed to load updater plist: {}", stderr));
    }

    info!("macOS bash updater launched via launchd");

    // launchd owns the job, so an early exit is only noticed on the next boot
    Ok(LaunchedUpdater { exit_watch: None })
}
