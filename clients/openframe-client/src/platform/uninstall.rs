use anyhow::{Context, Result};
use std::path::Path;
use tracing::{info, warn};

use crate::platform::DirectoryManager;
#[cfg(target_os = "macos")]
use crate::service_adapter::{CrossPlatformServiceManager, ServiceConfig};
use crate::services::tool_connection_service::ToolConnectionService;
use crate::services::{
    AgentConfigurationService, DeregistrationService, InitialConfigurationService,
    InstalledToolsService, ToolCommandParamsResolver, ToolKillService, ToolUninstallService,
    ToolsUninstalled, UpdateCleanupService,
};

#[cfg(target_os = "macos")]
const SERVICE_NAME: &str = "client";
#[cfg(target_os = "macos")]
const DISPLAY_NAME: &str = "OpenFrame Client Service";
#[cfg(target_os = "macos")]
const DESCRIPTION: &str = "OpenFrame client service for remote management and monitoring";

/// CLI subcommand the detached process runs to remove the client.
const UNINSTALL_SUBCOMMAND: &str = "uninstall";

/// Removes the copies the update flow leaves next to the binary: `<exe>.lkg`,
/// `<exe>.prev`, `<exe>.old`, `<exe>.bad`, `<exe>.bak`, `<exe>.backup.<ts>`.
/// Matched by prefix on purpose: every sibling written next to the binary is
/// an update artefact, and an enumerated list would leave the next suffix
/// behind on uninstall again. `keep` survives.
#[cfg(any(target_os = "windows", target_os = "macos"))]
fn remove_binary_siblings(install_path: &Path, keep: Option<&Path>) {
    let Some(dir) = install_path.parent() else {
        return;
    };
    let Some(exe_name) = install_path
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
    else {
        return;
    };
    let prefix = format!("{exe_name}.");
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        if !entry.file_name().to_string_lossy().starts_with(&prefix) {
            continue;
        }
        let path = entry.path();
        if Some(path.as_path()) == keep {
            continue;
        }
        match std::fs::remove_file(&path) {
            Ok(()) => info!("Removed update leftover: {}", path.display()),
            Err(e) => warn!("Failed to remove update leftover {}: {}", path.display(), e),
        }
    }
}

/// Removes the `openframe` alias earlier versions created next to the binary, and
/// only that: `openframe` is also the openframe-cli binary name, so a file that is
/// not our symlink (unix) or shim (Windows) belongs to another tool and stays.
pub fn remove_legacy_alias(install_path: &Path) {
    let Some(dir) = install_path.parent() else {
        return;
    };

    #[cfg(target_os = "windows")]
    let (alias, ours) = {
        let alias = dir.join("openframe.cmd");
        let target = install_path
            .file_name()
            .map(|name| name.to_string_lossy().to_string())
            .unwrap_or_default();
        let shim = format!("@\"%~dp0{}\" %*\r\n", target);
        let ours = std::fs::read_to_string(&alias).is_ok_and(|content| content == shim);
        (alias, ours)
    };
    #[cfg(not(target_os = "windows"))]
    let (alias, ours) = {
        let alias = dir.join("openframe");
        let ours = std::fs::read_link(&alias).is_ok_and(|target| target == install_path);
        (alias, ours)
    };

    if !ours {
        return;
    }
    match std::fs::remove_file(&alias) {
        Ok(()) => info!("Removed legacy alias: {}", alias.display()),
        Err(e) => warn!("Failed to remove legacy alias {}: {}", alias.display(), e),
    }
}

#[cfg(any(target_os = "windows", target_os = "macos"))]
fn remove_update_temp_files() {
    // Leftovers of older clients; on macOS this is also the staging dir.
    UpdateCleanupService::sweep_update_leftovers(&std::env::temp_dir(), None);

    // Removed whole: the binary cleanup script removes Program Files\OpenFrame only when empty.
    #[cfg(target_os = "windows")]
    {
        let staging_dir = crate::platform::directories::get_update_staging_directory();
        match std::fs::remove_dir_all(&staging_dir) {
            Ok(()) => info!(
                "Removed update staging directory: {}",
                staging_dir.display()
            ),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => warn!(
                "Failed to remove update staging directory {}: {}",
                staging_dir.display(),
                e
            ),
        }
    }
}

/// Spawn a detached `openframe-client uninstall` that survives this service being stopped.
/// Self-uninstall stops the `com.openframe.client` service (our own process), so it must run
/// out-of-process. macOS + Windows only — Linux client self-uninstall is unsupported.
pub fn spawn_detached_uninstall(install_path: &Path) -> Result<()> {
    let child =
        crate::platform::detached_process::spawn_detached(install_path, UNINSTALL_SUBCOMMAND)?;
    info!("Self-uninstall process launched (PID: {})", child.id());
    Ok(())
}

pub fn orbit_dir() -> std::path::PathBuf {
    #[cfg(target_os = "windows")]
    {
        std::path::PathBuf::from(
            std::env::var("ProgramFiles").unwrap_or_else(|_| "C:\\Program Files".to_string()),
        )
        .join("Orbit")
    }
    #[cfg(any(target_os = "macos", target_os = "linux"))]
    {
        std::path::PathBuf::from("/opt/orbit")
    }
}

/// Orbit's node key and osquery.db live here; left behind, a reinstall re-joins the old Fleet team.
#[cfg(any(target_os = "windows", target_os = "macos"))]
async fn remove_orbit_dir(dir: &Path) {
    if !dir.exists() {
        return;
    }
    info!("Cleaning up Orbit directory: {}", dir.display());
    if let Err(e) = remove_directory_with_retry(dir, 5).await {
        warn!("Failed to remove Orbit directory: {}", e);
    }
}

/// Remove a directory with retry logic for locked files
pub async fn remove_directory_with_retry(path: &Path, max_retries: u32) -> Result<()> {
    if !path.exists() {
        info!("Directory does not exist: {}", path.display());
        return Ok(());
    }

    for attempt in 1..=max_retries {
        if !path.exists() {
            info!("Directory no longer exists: {}", path.display());
            return Ok(());
        }

        if attempt == max_retries - 1 {
            info!(
                "Attempting to unlock files in directory: {}",
                path.display()
            );
            if let Err(e) = unlock_directory_files(path).await {
                warn!("Failed to unlock files: {}", e);
            }
        }

        match std::fs::remove_dir_all(path) {
            Ok(_) => {
                info!("Successfully removed directory: {}", path.display());
                return Ok(());
            }
            Err(e) => {
                // Sharing violation (os error 32): a process holds a file open without
                // FILE_SHARE_DELETE. Identify the holders, evict the safe ones, and retry.
                #[cfg(target_os = "windows")]
                if crate::platform::file_lock::is_file_in_use_error(&e) {
                    warn!(
                        "Removal of {} blocked by a sharing violation on attempt {}/{}; attempting lock-aware recovery",
                        path.display(),
                        attempt,
                        max_retries
                    );
                    crate::platform::lock_recovery::evict_holders_for_removal(path).await;
                }

                if attempt < max_retries {
                    let wait_secs = std::cmp::min(2_u64.pow(attempt - 1), 8); // Exponential backoff, max 8 seconds
                    warn!(
                        "Failed to remove directory {} (attempt {}/{}): {}. Retrying in {} seconds...",
                        path.display(),
                        attempt,
                        max_retries,
                        e,
                        wait_secs
                    );
                    tokio::time::sleep(std::time::Duration::from_secs(wait_secs)).await;
                } else {
                    // Last attempt - try force deletion with system commands
                    warn!(
                        "Standard removal failed after {} attempts for {}. Attempting force deletion...",
                        max_retries,
                        path.display()
                    );

                    match force_remove_directory(path).await {
                        Ok(_) => {
                            info!("Successfully force-removed directory: {}", path.display());
                            return Ok(());
                        }
                        Err(force_err) => {
                            return Err(anyhow::anyhow!(
                                "Failed to remove directory {} after {} attempts. Last error: {}. Force removal error: {}",
                                path.display(),
                                max_retries,
                                e,
                                force_err
                            ));
                        }
                    }
                }
            }
        }
    }

    Ok(())
}

/// Attempt to unlock files in a directory by removing read-only attributes
#[cfg(target_os = "windows")]
async fn unlock_directory_files(path: &Path) -> Result<()> {
    use super::process_command::tokio_command;

    // Use attrib command to remove read-only, system, and hidden attributes recursively
    let output = tokio_command("attrib")
        .args(["-R", "-S", "-H", "/S", "/D"])
        .arg(path)
        .output()
        .await
        .context("Failed to execute attrib command")?;

    if output.status.success() {
        info!("Successfully unlocked files in: {}", path.display());
        Ok(())
    } else {
        let stderr = String::from_utf8_lossy(&output.stderr);
        Err(anyhow::anyhow!("attrib command failed: {}", stderr))
    }
}

#[cfg(not(target_os = "windows"))]
async fn unlock_directory_files(path: &Path) -> Result<()> {
    use tokio::process::Command;

    // Use chmod to make everything writable
    let output = Command::new("chmod")
        .args(["-R", "777"])
        .arg(path)
        .output()
        .await
        .context("Failed to execute chmod command")?;

    if output.status.success() {
        info!("Successfully unlocked files in: {}", path.display());
        Ok(())
    } else {
        let stderr = String::from_utf8_lossy(&output.stderr);
        Err(anyhow::anyhow!("chmod command failed: {}", stderr))
    }
}

/// Force remove a directory using system commands
#[cfg(target_os = "windows")]
async fn force_remove_directory(path: &Path) -> Result<()> {
    use super::process_command::tokio_command;

    info!(
        "Attempting force removal using Windows rd command for: {}",
        path.display()
    );

    let _ = crate::platform::file_acl::ensure_writable(path).await;

    // Wait for permissions to take effect
    tokio::time::sleep(std::time::Duration::from_millis(500)).await;

    // Use rd (rmdir) command with force and recursive flags
    let output = tokio_command("cmd")
        .args(["/C", "rd", "/S", "/Q"])
        .arg(path)
        .output()
        .await
        .context("Failed to execute rd command")?;

    // Verify directory was removed
    tokio::time::sleep(std::time::Duration::from_millis(500)).await;

    if !path.exists() {
        info!("Force removal successful: {}", path.display());
        Ok(())
    } else if output.status.success() {
        // Command succeeded but directory still exists - might be a timing issue
        warn!("rd command succeeded but directory still exists, waiting and rechecking...");
        tokio::time::sleep(std::time::Duration::from_secs(2)).await;

        if !path.exists() {
            info!("Directory removed after delay: {}", path.display());
            Ok(())
        } else {
            Err(anyhow::anyhow!(
                "Directory still exists after force removal"
            ))
        }
    } else {
        let stderr = String::from_utf8_lossy(&output.stderr);
        let stdout = String::from_utf8_lossy(&output.stdout);
        Err(anyhow::anyhow!(
            "rd command failed\nstdout: {}\nstderr: {}",
            stdout,
            stderr
        ))
    }
}

#[cfg(not(target_os = "windows"))]
async fn force_remove_directory(path: &Path) -> Result<()> {
    use tokio::process::Command;

    info!(
        "Attempting force removal using rm command for: {}",
        path.display()
    );

    // Use rm -rf for force removal
    let output = Command::new("rm")
        .args(["-rf"])
        .arg(path)
        .output()
        .await
        .context("Failed to execute rm command")?;

    // Verify directory was removed
    tokio::time::sleep(std::time::Duration::from_millis(500)).await;

    if !path.exists() {
        info!("Force removal successful: {}", path.display());
        Ok(())
    } else if output.status.success() {
        // Command succeeded but directory still exists - might be a timing issue
        warn!("rm command succeeded but directory still exists, waiting and rechecking...");
        tokio::time::sleep(std::time::Duration::from_secs(2)).await;

        if !path.exists() {
            info!("Directory removed after delay: {}", path.display());
            Ok(())
        } else {
            Err(anyhow::anyhow!(
                "Directory still exists after force removal"
            ))
        }
    } else {
        let stderr = String::from_utf8_lossy(&output.stderr);
        Err(anyhow::anyhow!("rm command failed: {}", stderr))
    }
}

/// Uninstall all integrated tools
pub async fn uninstall_integrated_tools(
    dir_manager: &DirectoryManager,
) -> Result<ToolsUninstalled> {
    // Initialize services needed for tool uninstallation
    let installed_tools_service = InstalledToolsService::new(dir_manager.clone())
        .context("Failed to initialize InstalledToolsService")?;

    let initial_config_service = InitialConfigurationService::new(dir_manager.clone())
        .context("Failed to initialize InitialConfigurationService")?;

    let agent_config_service = AgentConfigurationService::new(dir_manager.clone())
        .context("Failed to initialize AgentConfigurationService")?;

    // Uninstall args never carry the token key, so the token-key-free flag changes nothing here.
    let command_params_resolver = ToolCommandParamsResolver::new(
        dir_manager.clone(),
        initial_config_service,
        agent_config_service,
        false,
    );

    let tool_kill_service = ToolKillService::new();

    let tool_connection_service = ToolConnectionService::new(dir_manager.clone())
        .context("Failed to initialize ToolConnectionService")?;

    let tool_uninstall_service = ToolUninstallService::new(
        installed_tools_service,
        command_params_resolver,
        tool_kill_service,
        dir_manager.clone(),
        tool_connection_service,
    );

    tool_uninstall_service
        .uninstall_all()
        .await
        .context("Failed to uninstall integrated tools")
}

#[cfg(any(target_os = "windows", all(test, target_os = "macos")))]
fn mdm_kept_because(leave_mdm: bool, tools: &Result<ToolsUninstalled>) -> Option<&'static str> {
    if !leave_mdm {
        return Some("a reinstall keeps the device in MDM");
    }
    match tools {
        Err(_) => Some("the tools uninstall failed, so fleetd may still be installed"),
        Ok(tools) if tools.fleet_left_installed() => {
            Some("fleetd could not be uninstalled and would enroll the device again")
        }
        Ok(_) => None,
    }
}

/// Call after the service stop, or the agent takes Windows Update over again.
#[cfg(target_os = "windows")]
fn give_back_auto_update() {
    match crate::platform::os_updates::give_back_auto_update() {
        Ok(true) => info!("The agent's hold on Windows' automatic updates is removed"),
        Ok(false) => {}
        Err(e) => warn!(
            "The agent's hold on Windows' automatic updates could not be removed: {}",
            e
        ),
    }
}

#[cfg(any(target_os = "windows", target_os = "macos"))]
async fn remove_agent_directories(dir_manager: &DirectoryManager) {
    if dir_manager.logs_dir().exists() && dir_manager.logs_dir() != dir_manager.app_support_dir() {
        info!(
            "Cleaning up logs directory: {}",
            dir_manager.logs_dir().display()
        );
        if let Err(e) = remove_directory_with_retry(dir_manager.logs_dir(), 5).await {
            warn!("Failed to remove logs directory: {}", e);
        }
    }

    if dir_manager.app_support_dir().exists() {
        info!(
            "Cleaning up app support directory: {}",
            dir_manager.app_support_dir().display()
        );
        if let Err(e) = remove_directory_with_retry(dir_manager.app_support_dir(), 5).await {
            warn!("Failed to remove app support directory: {}", e);
        }
    }

    #[cfg(target_os = "macos")]
    if let Some(channel_dir) = Path::new(openframe_common::chat_channel::ENDPOINT).parent() {
        if let Err(e) = remove_directory_with_retry(channel_dir, 5).await {
            warn!("Failed to remove chat channel directory: {}", e);
        }
    }

    #[cfg(target_os = "macos")]
    crate::platform::remove_chat_notifiers(&crate::platform::user_session::user_homes()).await;

    remove_orbit_dir(&orbit_dir()).await;
}

/// Uninstall for a reinstall: keeps the service, the binary, MDM and, on Windows, PATH and the Apps & Features entry.
/// Call after the service stop. `keep`: the old binary, still needed until the new agent runs.
#[cfg(any(target_os = "windows", target_os = "macos"))]
pub(crate) async fn remove_agent_for_reinstall(
    dir_manager: &DirectoryManager,
    install_path: &Path,
    keep: Option<&Path>,
) {
    #[cfg(target_os = "windows")]
    give_back_auto_update();
    if let Err(e) = uninstall_integrated_tools(dir_manager).await {
        warn!("Tools uninstall warning: {:#} (continuing with cleanup)", e);
    }
    remove_agent_directories(dir_manager).await;
    remove_binary_siblings(install_path, keep);
    remove_update_temp_files();
}

/// Windows-specific uninstall implementation
#[cfg(target_os = "windows")]
pub async fn uninstall_windows(
    dir_manager: &DirectoryManager,
    install_path: &Path,
    deregistration_service: Option<DeregistrationService>,
    leave_mdm: bool,
) -> Result<()> {
    info!("========================================");
    info!("OpenFrame Uninstallation");
    info!("========================================");
    info!("");

    let our_server = InitialConfigurationService::new(dir_manager.clone())
        .and_then(|config| config.get_server_url())
        .map_err(|e| {
            warn!(
                "Server address unknown, the device will not leave MDM: {:#}",
                e
            )
        })
        .ok();

    info!("Step 1: Stopping and uninstalling Windows service...");
    // The SCM API, not service-manager's sc.exe: this console-less helper can't start sc.exe on a full desktop heap.
    match crate::platform::system_service::remove_service(crate::service::FULL_SERVICE_NAME).await {
        Ok(()) => info!("Service uninstalled successfully"),
        Err(e) => warn!("Service uninstall warning: {e:#} (may not be installed)"),
    }

    give_back_auto_update();

    // After the service stop so a heartbeat can't resurrect the deleted machine record.
    if let Some(deregistration_service) = &deregistration_service {
        deregistration_service.deregister_best_effort().await;
    }

    info!("Step 2: Gracefully uninstalling integrated tools...");
    let tools = uninstall_integrated_tools(dir_manager).await;
    match &tools {
        Ok(_) => info!("Tools uninstalled"),
        Err(e) => warn!("Tools uninstall warning: {} (continuing with cleanup)", e),
    }

    match mdm_kept_because(leave_mdm, &tools) {
        Some(reason) => info!("The device stays in MDM: {}", reason),
        None => crate::platform::mdm_unenroll::leave_our_mdm(our_server.as_deref()),
    }

    info!("Step 3: Cleaning up directories and files...");
    remove_agent_directories(dir_manager).await;

    // Final chance to report the uninstall, before the cleanup script starts waiting on our exit.
    if let Some(deregistration_service) = &deregistration_service {
        deregistration_service.retry_if_unreported().await;
    }

    remove_binary_siblings(install_path, None);
    remove_update_temp_files();

    if let Err(e) = crate::platform::apps_entry::unregister() {
        warn!("Failed to remove Apps & Features entry: {:#}", e);
    }

    if let Some(bin_dir) = install_path.parent() {
        if let Err(e) = crate::service::Service::remove_from_windows_path(bin_dir) {
            warn!(
                "Failed to remove {} from system PATH: {:#}",
                bin_dir.display(),
                e
            );
        }
    }

    // Launch cleanup script to remove binary after process exit
    if install_path.exists() {
        info!("Launching binary cleanup script...");

        let install_path_buf = install_path.to_path_buf();
        let bin_dir = install_path.parent().map(|p| p.to_path_buf());

        use crate::platform::windows_cleanup::execute_binary_cleanup_script;

        match execute_binary_cleanup_script(&install_path_buf, bin_dir.as_ref()) {
            Ok(_) => info!("Binary cleanup script launched successfully"),
            Err(e) => warn!("Failed to launch binary cleanup script: {}", e),
        }
    }

    info!("");
    info!("========================================");
    info!("OpenFrame service uninstalled successfully");
    info!("========================================");

    Ok(())
}

/// macOS-specific uninstall implementation
#[cfg(target_os = "macos")]
pub async fn uninstall_macos(
    dir_manager: &DirectoryManager,
    install_path: &Path,
    deregistration_service: Option<DeregistrationService>,
) -> Result<()> {
    info!("========================================");
    info!("OpenFrame Uninstallation");
    info!("========================================");
    info!("");

    info!("Step 1: Stopping and uninstalling macOS service...");
    let exec_path = std::env::current_exe().context("Failed to get current executable path")?;
    let config = ServiceConfig {
        name: SERVICE_NAME.to_string(),
        display_name: DISPLAY_NAME.to_string(),
        description: DESCRIPTION.to_string(),
        exec_path,
        ..ServiceConfig::default()
    };
    let service = CrossPlatformServiceManager::with_config(config);

    match service.uninstall() {
        Ok(_) => info!("Service uninstalled successfully"),
        Err(e) => warn!("Service uninstall warning: {} (may not be installed)", e),
    }

    // After the service stop so a heartbeat can't resurrect the deleted machine record.
    if let Some(deregistration_service) = &deregistration_service {
        deregistration_service.deregister_best_effort().await;
    }

    info!("Step 2: Gracefully uninstalling integrated tools...");
    match uninstall_integrated_tools(dir_manager).await {
        Ok(_) => info!("✓ Tools uninstalled successfully"),
        Err(e) => warn!("Tools uninstall warning: {} (continuing with cleanup)", e),
    }

    info!("Step 3: Cleaning up directories and files...");
    remove_agent_directories(dir_manager).await;

    if install_path.exists() {
        info!("Removing installed binary: {}", install_path.display());

        let mut removed = false;
        for attempt in 1..=3 {
            match std::fs::remove_file(install_path) {
                Ok(_) => {
                    info!("Successfully removed binary");
                    removed = true;
                    break;
                }
                Err(e) => {
                    if attempt < 3 {
                        warn!(
                            "Failed to remove binary (attempt {}/3): {}. Retrying in 1 second...",
                            attempt, e
                        );
                        tokio::time::sleep(std::time::Duration::from_secs(1)).await;
                    } else {
                        warn!("Failed to remove binary after 3 attempts: {}", e);
                    }
                }
            }
        }

        if !removed {
            warn!("Binary could not be removed, may require manual cleanup");
        }
    }

    remove_binary_siblings(install_path, None);
    remove_update_temp_files();

    // Final chance to report the uninstall now that the wipe is done.
    if let Some(deregistration_service) = &deregistration_service {
        deregistration_service.retry_if_unreported().await;
    }

    info!("");
    info!("========================================");
    info!("OpenFrame service uninstalled successfully");
    info!("========================================");

    Ok(())
}

#[cfg(all(test, any(target_os = "windows", target_os = "macos")))]
#[path = "uninstall_tests.rs"]
mod tests;
