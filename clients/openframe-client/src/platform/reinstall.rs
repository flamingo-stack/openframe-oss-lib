//! Reinstall: the old agent is removed only after the new binary has run.

use anyhow::{bail, Context, Result};
use std::path::{Path, PathBuf};
use std::time::Duration;
#[cfg(windows)]
use std::time::Instant;
use tracing::warn;

use super::binary_swap::{beside, discard, BinarySwap};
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
/// Antivirus can hold the new binary for a while after its check.
const RESTORE_ATTEMPTS: u32 = 5;

/// Nothing was swapped, so there is nothing to put back.
#[derive(Debug, thiserror::Error)]
#[error("The old agent did not stop")]
struct StopFailed;

/// The old agent was replaced; its binary is kept until the new agent keeps running.
pub(crate) struct Replaced {
    target: PathBuf,
    swap: Option<BinarySwap>,
}

impl Replaced {
    /// `installed`: the rest of the install, up to the new agent running.
    pub(crate) async fn settle(
        self,
        dir_manager: &DirectoryManager,
        installed: Result<()>,
    ) -> Result<()> {
        self.settle_with(&Os { dir_manager }, installed).await
    }

    async fn settle_with(self, agent: &impl Agent, installed: Result<()>) -> Result<()> {
        let Err(e) = installed else {
            if let Some(swap) = &self.swap {
                swap.confirm();
            }
            return Ok(());
        };
        let put_back = put_old_agent_back(agent, &self.target, self.swap.as_ref()).await;
        Err(put_back_error(e, put_back))
    }
}

/// Replaces the installed agent with `new_exe`; if the new binary does not run, puts the old agent back.
/// Some: replaced, the service is kept but stopped.
/// None: there was no service to keep, install from scratch.
pub(crate) async fn replace_agent(
    service: &CrossPlatformServiceManager,
    dir_manager: &DirectoryManager,
    new_exe: &Path,
) -> Result<Option<Replaced>> {
    let target = &service.config.exec_path;
    // The binary running this install is the new one, so it is known to start
    #[cfg(windows)]
    if !service
        .update_registration()
        .context("Failed to update the existing service")?
    {
        wait_until_service_removed().await?;
        uninstall::remove_agent_for_reinstall(dir_manager, target, None).await;
        return Ok(None);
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
    if let Err(e) = take_over(&Os { dir_manager }, target, &mut swap).await {
        // Stuck in StopPending: only deleting the service frees it
        #[cfg(windows)]
        if e.downcast_ref::<StopFailed>().is_some() {
            warn!("{:#}, creating the service again", e);
            super::process_kill::kill_processes_running_from(target).await;
            let removed = wait_until_service_removed().await;
            restart.restore().await;
            removed?;
            uninstall::remove_agent_for_reinstall(dir_manager, target, None).await;
            return Ok(None);
        }
        restart.restore().await;
        return Err(e);
    }
    uninstall::remove_agent_for_reinstall(dir_manager, target, swap.as_ref().map(BinarySwap::old))
        .await;
    restart.restore().await;
    Ok(Some(Replaced {
        target: target.clone(),
        swap,
    }))
}

/// What a reinstall does to the service, apart from the files.
trait Agent {
    /// True when an update was running.
    async fn stop_updater(&self, target: &Path) -> Result<bool>;
    async fn forget_update(&self) -> Result<()>;
    async fn stop(&self) -> Result<()>;
    async fn check(&self, target: &Path) -> Result<()>;
    /// Starts the agent and waits until it keeps running.
    async fn start(&self) -> Result<()>;
}

struct Os<'a> {
    dir_manager: &'a DirectoryManager,
}

impl Agent for Os<'_> {
    async fn stop_updater(&self, target: &Path) -> Result<bool> {
        stop_updater(target).await
    }

    async fn forget_update(&self) -> Result<()> {
        UpdateStateService::new(self.dir_manager.clone())?
            .clear()
            .await
    }

    async fn stop(&self) -> Result<()> {
        stop_service(FULL_SERVICE_NAME, false).await
    }

    async fn check(&self, target: &Path) -> Result<()> {
        check_new_binary(target, TRIAL_RUN).await
    }

    async fn start(&self) -> Result<()> {
        start_service(FULL_SERVICE_NAME).await?;
        verify_keeps_running(FULL_SERVICE_NAME).await
    }
}

/// On failure the old agent is put back and started, unless it never stopped.
async fn take_over(agent: &impl Agent, target: &Path, swap: &mut Option<BinarySwap>) -> Result<()> {
    let Err(e) = try_new_binary(agent, target, swap.as_mut()).await else {
        return Ok(());
    };
    if e.downcast_ref::<StopFailed>().is_some() {
        return Err(e);
    }
    let put_back = put_old_agent_back(agent, target, swap.as_ref()).await;
    Err(put_back_error(e, put_back))
}

async fn try_new_binary(
    agent: &impl Agent,
    target: &Path,
    swap: Option<&mut BinarySwap>,
) -> Result<()> {
    stop_update(agent, target).await?;
    agent.stop().await.context(StopFailed)?;
    // It may have launched an updater before it stopped
    stop_update(agent, target).await?;
    // Only once the updater is gone: if it cannot be stopped, the old agent still sees its update
    agent.forget_update().await?;
    let Some(swap) = swap else {
        return Ok(());
    };
    swap.apply()?;
    agent.check(target).await
}

async fn stop_update(agent: &impl Agent, target: &Path) -> Result<()> {
    // An updater that died after moving the binary aside left only `.prev`
    if agent.stop_updater(target).await? || !target.exists() {
        undo_update(target)?;
    }
    Ok(())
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

async fn put_old_agent_back(
    agent: &impl Agent,
    target: &Path,
    swap: Option<&BinarySwap>,
) -> Result<()> {
    // The new agent may have launched an updater that works on the same files
    if let Err(e) = stop_update(agent, target).await {
        warn!("Failed to stop the updater of the new agent: {:#}", e);
    }
    if let Err(e) = agent.stop().await {
        warn!("Failed to stop the new agent: {:#}", e);
    }
    let restored = match swap {
        Some(swap) => restore(swap).await,
        None => Ok(()),
    };
    // Whatever binary is there beats a stopped agent
    let started = agent.start().await;
    restored.and(started)
}

async fn restore(swap: &BinarySwap) -> Result<()> {
    let mut attempt = 1;
    loop {
        match swap.restore() {
            Err(e) if attempt < RESTORE_ATTEMPTS => {
                warn!(
                    "Failed to put the old binary back (attempt {attempt}): {:#}",
                    e
                );
                attempt += 1;
                tokio::time::sleep(Duration::from_secs(1)).await;
            }
            restored => return restored,
        }
    }
}

fn put_back_error(e: anyhow::Error, put_back: Result<()>) -> anyhow::Error {
    match put_back {
        Ok(()) => e.context("The new agent could not take over, the old one was put back"),
        Err(back) => e.context(format!(
            "The new agent could not take over and the old one could not be put back ({back:#})"
        )),
    }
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
        // Windows cannot rename over an image that is still exiting
        if target.exists() {
            discard(target)?;
        }
        std::fs::rename(&previous, target)
            .with_context(|| format!("Failed to restore {}", target.display()))?;
    }
    Ok(())
}

#[cfg(test)]
#[path = "reinstall_tests.rs"]
mod tests;
