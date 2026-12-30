//! What TacticalRMM leaves in Windows itself. Temporary, goes with `TacticalCleanupService`.

use anyhow::Result;
#[cfg(windows)]
use {
    super::{powershell::get_powershell_path, process_command::tokio_command},
    anyhow::{bail, ensure, Context},
    std::{io::ErrorKind, process::Stdio, time::Duration},
    winreg::{enums::*, RegKey},
};

#[cfg(windows)]
const TASKS_TIMEOUT: Duration = Duration::from_secs(60);

pub(crate) struct TacticalSettings {
    #[cfg(windows)]
    pub(crate) machine: RegKey,
    #[cfg(windows)]
    pub(crate) task_prefix: String,
}

impl TacticalSettings {
    pub(crate) fn of_this_device() -> Self {
        Self {
            #[cfg(windows)]
            machine: RegKey::predef(HKEY_LOCAL_MACHINE),
            #[cfg(windows)]
            task_prefix: "TacticalRMM_".into(),
        }
    }

    #[cfg(not(windows))]
    pub(crate) async fn remove(&self) -> Result<()> {
        Ok(())
    }

    #[cfg(windows)]
    pub(crate) async fn remove(&self) -> Result<()> {
        match (self.remove_registry(), self.remove_tasks().await) {
            (Err(registry), Err(tasks)) => bail!("{registry:#}; {tasks:#}"),
            (registry, tasks) => registry.and(tasks),
        }
    }

    #[cfg(windows)]
    fn remove_registry(&self) -> Result<()> {
        let policy = self.machine.open_subkey_with_flags(
            r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU",
            KEY_QUERY_VALUE | KEY_SET_VALUE,
        );
        match policy {
            Ok(policy) => {
                // 1 turns Windows Update off, and only TacticalRMM's install writes it
                if let Ok(1u32) = policy.get_value("AUOptions") {
                    policy
                        .delete_value("AUOptions")
                        .context("Windows Update policy")?;
                }
            }
            Err(e) if e.kind() == ErrorKind::NotFound => {}
            Err(e) => return Err(e).context("Windows Update policy"),
        }
        match self.machine.delete_subkey_all(r"SOFTWARE\TacticalRMM") {
            Err(e) if e.kind() != ErrorKind::NotFound => Err(e).context("registry key"),
            _ => Ok(()),
        }
    }

    #[cfg(windows)]
    async fn remove_tasks(&self) -> Result<()> {
        let script = format!(
            "$ErrorActionPreference = 'Stop'; Get-ScheduledTask | Where-Object TaskName -like '{}*' | Unregister-ScheduledTask -Confirm:$false",
            self.task_prefix
        );
        let output = tokio::time::timeout(
            TASKS_TIMEOUT,
            tokio_command(get_powershell_path())
                .args([
                    "-NoProfile",
                    "-NonInteractive",
                    "-ExecutionPolicy",
                    "Bypass",
                ])
                .args(["-Command", &script])
                .stdin(Stdio::null())
                .kill_on_drop(true)
                .output(),
        )
        .await
        .context("scheduled tasks: PowerShell timed out")?
        .context("scheduled tasks: PowerShell did not start")?;
        ensure!(
            output.status.success(),
            "scheduled tasks: {}",
            String::from_utf8_lossy(&output.stderr).trim()
        );
        Ok(())
    }
}
