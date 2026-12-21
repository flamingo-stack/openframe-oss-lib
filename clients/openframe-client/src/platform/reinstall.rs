//! Reinstall: the old agent is removed only after the new binary has run.

use anyhow::{bail, Context, Result};
use std::path::Path;
use std::time::Duration;
#[cfg(windows)]
use std::time::Instant;
use tracing::warn;

use super::binary_swap::{beside, BinarySwap};
#[cfg(target_os = "macos")]
use super::binary_version;
#[cfg(windows)]
use super::system_service::{remove_service, service_running_state, start_service_with_args};
use super::system_service::{start_service, stop_service, suspend_restart, verify_keeps_running};
use super::updater_launcher::stop_updater;
#[cfg(windows)]
use super::windows_cleanup;
use super::{uninstall, DirectoryManager};
use crate::service::FULL_SERVICE_NAME;
#[cfg(windows)]
use crate::service::TRIAL_START_ARG;
use crate::service_adapter::CrossPlatformServiceManager;
use crate::services::UpdateStateService;

/// Another program can hold a deleted service open.
#[cfg(windows)]
const OLD_SERVICE_REMOVAL_TIMEOUT: Duration = Duration::from_secs(60);
/// Antivirus may block a new binary shortly after its first start.
const TRIAL_RUN: Duration = Duration::from_secs(3);
/// macOS scans a new binary at its first start.
#[cfg(target_os = "macos")]
const VERSION_LIMIT: Duration = Duration::from_secs(30);

/// Replaces the installed agent with `new_exe`; if the new binary does not run, puts the old agent back.
/// True: replaced, the service is kept but stopped.
/// False: there was no service to keep, install from scratch.
pub(crate) async fn replace_agent(
    service: &CrossPlatformServiceManager,
    dir_manager: &DirectoryManager,
    new_exe: &Path,
) -> Result<bool> {
    let target = &service.config.exec_path;
    #[cfg(windows)]
    if !service
        .update_registration()
        .context("Failed to update the existing service")?
    {
        wait_until_service_removed().await?;
        uninstall::remove_agent_for_reinstall(dir_manager, target).await;
        return Ok(false);
    }

    #[cfg(windows)]
    windows_cleanup::stop_binary_cleanup_scripts(target).await;
    let mut swap = if new_exe == target.as_path() {
        None
    } else {
        Some(BinarySwap::stage(new_exe, target).await?)
    };

    // The system must not start the service until the old agent is removed
    let restart = suspend_restart(FULL_SERVICE_NAME).await;
    if let Err(e) = try_new_binary(dir_manager, target, swap.as_mut()).await {
        let put_back = put_old_agent_back(swap.as_ref()).await;
        restart.restore().await;
        return Err(match put_back {
            Ok(()) => e.context("The new agent could not take over, the old one was put back"),
            Err(back) => e.context(format!(
                "The new agent could not take over and the old one could not be put back ({back:#})"
            )),
        });
    }
    if let Some(swap) = &swap {
        swap.confirm();
    }
    uninstall::remove_agent_for_reinstall(dir_manager, target).await;
    restart.restore().await;
    Ok(true)
}

async fn try_new_binary(
    dir_manager: &DirectoryManager,
    target: &Path,
    swap: Option<&mut BinarySwap>,
) -> Result<()> {
    // A client update still running would swap its own binary in; without the state file it does not roll back
    UpdateStateService::new(dir_manager.clone())?
        .clear()
        .await?;
    let update_stopped = stop_updater(target).await?;
    stop_service(FULL_SERVICE_NAME, false).await?;
    // An updater that died after moving the binary aside left only `.prev`
    if update_stopped || !target.exists() {
        undo_update(target)?;
    }
    let Some(swap) = swap else {
        return Ok(());
    };
    swap.apply()?;
    check_new_binary(target, TRIAL_RUN).await
}

/// The service only idles, so broken old settings cannot fail the check.
#[cfg(windows)]
async fn check_new_binary(_target: &Path, run: Duration) -> Result<()> {
    start_service_with_args(FULL_SERVICE_NAME, &[TRIAL_START_ARG]).await?;
    tokio::time::sleep(run).await;
    if service_running_state(FULL_SERVICE_NAME).await != Some(true) {
        bail!("The service stopped right after its start");
    }
    stop_service(FULL_SERVICE_NAME, false).await
}

/// Not started as the service: a crash here would leave a test plist registered.
#[cfg(target_os = "macos")]
async fn check_new_binary(target: &Path, gap: Duration) -> Result<()> {
    for wait in [Duration::ZERO, gap] {
        tokio::time::sleep(wait).await;
        // Any version will do: `dev` builds have no number
        if binary_version::version_output(target, VERSION_LIMIT)
            .await?
            .is_none()
        {
            bail!("The new binary does not run");
        }
    }
    Ok(())
}

async fn put_old_agent_back(swap: Option<&BinarySwap>) -> Result<()> {
    if let Err(e) = stop_service(FULL_SERVICE_NAME, false).await {
        warn!("Failed to stop the new agent: {:#}", e);
    }
    if let Some(swap) = swap {
        swap.restore()?;
    }
    start_service(FULL_SERVICE_NAME).await?;
    verify_keeps_running(FULL_SERVICE_NAME).await
}

#[cfg(windows)]
async fn wait_until_service_removed() -> Result<()> {
    let deadline = Instant::now() + OLD_SERVICE_REMOVAL_TIMEOUT;
    while let Err(e) = remove_service(FULL_SERVICE_NAME).await {
        warn!("Failed to remove the existing service: {:#}", e);
        if Instant::now() >= deadline {
            return Err(e).context(
                "Windows is still deleting the old service, another program holds it open. Restart the computer and install again",
            );
        }
        tokio::time::sleep(Duration::from_secs(1)).await;
    }
    Ok(())
}

/// A stopped updater may have left its own binary or none; `.prev` is the one from before.
fn undo_update(target: &Path) -> Result<()> {
    let previous = beside(target, ".prev");
    if previous.exists() {
        std::fs::rename(&previous, target)
            .with_context(|| format!("Failed to restore {}", target.display()))?;
    }
    Ok(())
}

#[cfg(test)]
#[path = "reinstall_tests.rs"]
mod tests;
