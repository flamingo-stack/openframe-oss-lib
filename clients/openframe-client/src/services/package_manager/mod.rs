pub mod adopt;
#[cfg_attr(not(target_os = "macos"), allow(dead_code))]
pub(crate) mod brew;
pub mod package_update;
pub mod report_publisher;
pub mod report_run_manager;
mod state;
pub(crate) mod status_outbox;
mod support;
pub mod update_gate;

pub use support::is_supported;

use crate::models::PackageRef;
use serde::Serialize;
use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum ManagerId {
    Brew,
    Choco,
    Winget,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Presence {
    Present,
    Absent,
    Unknown,
}

impl ManagerId {
    pub fn of(package: &PackageRef) -> Self {
        match package {
            PackageRef::Winget { .. } => ManagerId::Winget,
            PackageRef::Brew { .. } => ManagerId::Brew,
            PackageRef::Choco { .. } => ManagerId::Choco,
        }
    }

    pub const ALL: &'static [ManagerId] = &[ManagerId::Brew, ManagerId::Choco, ManagerId::Winget];

    pub async fn presence(self) -> Presence {
        match self {
            ManagerId::Brew => {
                if brew::PATHS.iter().any(|path| Path::new(path).exists()) {
                    Presence::Present
                } else {
                    Presence::Absent
                }
            }
            ManagerId::Choco => choco_presence(),
            ManagerId::Winget => winget_presence().await,
        }
    }
}

#[cfg(target_os = "windows")]
fn choco_presence() -> Presence {
    use winreg::enums::HKEY_LOCAL_MACHINE;
    use winreg::RegKey;

    const ENVIRONMENT: &str = r"SYSTEM\CurrentControlSet\Control\Session Manager\Environment";

    let root = RegKey::predef(HKEY_LOCAL_MACHINE)
        .open_subkey(ENVIRONMENT)
        .ok()
        .and_then(|key| key.get_value::<String, _>("ChocolateyInstall").ok())
        .filter(|value| !value.trim().is_empty())
        .unwrap_or_else(|| {
            let program_data =
                std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".to_string());
            format!(r"{}\chocolatey", program_data)
        });

    if Path::new(&root).join("bin").join("choco.exe").exists() {
        Presence::Present
    } else {
        Presence::Absent
    }
}

#[cfg(not(target_os = "windows"))]
fn choco_presence() -> Presence {
    Presence::Unknown
}

#[cfg(target_os = "windows")]
const WINGET_PRESENCE_SCRIPT: &str = r#"$p = (Get-AppxPackage -Name Microsoft.DesktopAppInstaller -ErrorAction SilentlyContinue).InstallLocation
if ($p -and (Test-Path "$p\winget.exe")) { exit 0 }
exit 1
"#;

pub const PRESENCE_PROBE_TIMEOUT_SECS: u32 = 60;

#[cfg(target_os = "windows")]
async fn winget_presence() -> Presence {
    use crate::executor::{execute_script, Privilege, ScriptParams};

    const SETUP_FAILURE_RETCODE: i32 = 85;

    let result = execute_script(ScriptParams {
        code: WINGET_PRESENCE_SCRIPT,
        shell: "powershell",
        args: &[],
        timeout_secs: PRESENCE_PROBE_TIMEOUT_SECS,
        privilege: Privilege::User,
        env_vars: &[],
    })
    .await;

    if result.timed_out || result.retcode == SETUP_FAILURE_RETCODE {
        return Presence::Unknown;
    }

    match result.retcode {
        0 => Presence::Present,
        1 => Presence::Absent,
        _ => Presence::Unknown,
    }
}

#[cfg(not(target_os = "windows"))]
async fn winget_presence() -> Presence {
    Presence::Unknown
}

/// Something a present manager needs besides itself; the backend bootstraps it when missing.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Dependency {
    WingetClientModule,
}

impl Dependency {
    pub const ALL: &'static [Dependency] = &[Dependency::WingetClientModule];

    pub fn manager(self) -> ManagerId {
        match self {
            Dependency::WingetClientModule => ManagerId::Winget,
        }
    }

    pub fn presence(self) -> Presence {
        match self {
            Dependency::WingetClientModule => winget_client_module_presence(),
        }
    }
}

/// Only the all-users install counts: a copy in one user's Documents leaves every other user without it.
#[cfg(target_os = "windows")]
fn winget_client_module_presence() -> Presence {
    let program_files =
        std::env::var("ProgramFiles").unwrap_or_else(|_| r"C:\Program Files".to_string());
    let module =
        Path::new(&program_files).join(r"WindowsPowerShell\Modules\Microsoft.WinGet.Client");
    let installed = std::fs::read_dir(module)
        .into_iter()
        .flatten()
        .flatten()
        .any(|version| {
            version
                .path()
                .join("Microsoft.WinGet.Client.psd1")
                .is_file()
        });
    if installed {
        Presence::Present
    } else {
        Presence::Absent
    }
}

#[cfg(not(target_os = "windows"))]
fn winget_client_module_presence() -> Presence {
    Presence::Unknown
}

#[cfg_attr(not(any(target_os = "windows", target_os = "macos")), allow(dead_code))]
fn last_line(output: &str) -> &str {
    output
        .lines()
        .rev()
        .map(str::trim)
        .find(|line| !line.is_empty())
        .unwrap_or_default()
}

#[cfg(test)]
#[path = "mod_tests.rs"]
mod tests;
