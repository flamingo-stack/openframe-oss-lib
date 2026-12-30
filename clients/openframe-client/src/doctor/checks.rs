use std::io::ErrorKind;
use std::path::Path;

use super::{Code, Finding};
use crate::installation_initial_config_service::InstallConfigParams;
#[cfg(any(target_os = "macos", test))]
use crate::models::OsVersionNumber;
use crate::platform::permissions::PermissionUtils;
use crate::services::initial_configuration_service::server_host;

const MIN_FREE_MB: u64 = 200;

pub(super) fn check_required_args(params: &InstallConfigParams, command: &str) -> Finding {
    let mut missing = Vec::new();
    if params.server_host().is_none() {
        missing.push("--serverUrl");
    }
    if params
        .initial_key
        .as_ref()
        .is_none_or(|s| s.trim().is_empty())
    {
        missing.push("--initialKey");
    }
    if params.org_id.as_ref().is_none_or(|s| s.trim().is_empty()) {
        missing.push("--orgId");
    }

    if missing.is_empty() {
        Finding::pass(
            Code::Arguments,
            "Arguments: all required arguments provided",
        )
    } else {
        Finding::fail(
            Code::Arguments,
            "Arguments: required arguments missing",
            format!(
                "Missing: {}. Usage: openframe-client {} --serverUrl <url> --initialKey <key> --orgId <id>",
                missing.join(", "),
                command
            ),
        )
    }
}

pub(super) fn check_admin_privileges(command: &str) -> Finding {
    let title = "Admin privileges";
    if PermissionUtils::is_admin() {
        return Finding::pass(Code::Admin, title);
    }
    let advice = if cfg!(windows) {
        format!("Please run 'openframe-client {command}' again as Administrator (right-click \u{2192} Run as administrator).")
    } else {
        format!("Please run 'openframe-client {command}' again with sudo.")
    };
    Finding::fail(Code::Admin, title, advice)
}

/// What only one OS has: the PowerShell language mode on Windows, the version on macOS.
pub(super) async fn check_platform() -> Vec<Finding> {
    #[cfg(target_os = "windows")]
    {
        vec![language_mode_finding(
            crate::platform::powershell::language_mode().await,
        )]
    }
    #[cfg(target_os = "macos")]
    {
        let version = crate::platform::os_version::current().version.as_ref();
        vec![macos_version_finding(version)]
    }
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        Vec::new()
    }
}

#[cfg(any(target_os = "windows", test))]
fn language_mode_finding(answer: anyhow::Result<String>) -> Finding {
    let code = Code::PowershellLanguageMode;
    match answer {
        Ok(mode) if mode == "FullLanguage" => {
            Finding::pass(code, "PowerShell: FullLanguage mode")
        }
        Ok(mode) => Finding::warn(
            code,
            format!("PowerShell: {mode} mode"),
            "Scripts that use .NET types or COM objects fail in this mode. The AppLocker or App Control policy has to allow OpenFrame's scripts.",
        ),
        Err(e) => Finding::warn(
            code,
            "PowerShell: language mode unknown",
            format!("PowerShell gave no answer ({e:#}). If an AppLocker or App Control policy restricts it, the policy has to allow OpenFrame's scripts."),
        ),
    }
}

#[cfg(any(target_os = "macos", test))]
fn macos_version_finding(version: Option<&OsVersionNumber>) -> Finding {
    let code = Code::MacosVersion;
    let advice =
        "Inventory (Fleet) needs macOS 13 or newer. Update macOS if this Mac runs an older one.";
    match version {
        Some(version) if version.major() > 12 => Finding::pass(code, format!("macOS: {version}")),
        Some(version) => Finding::warn(code, format!("macOS: {version}"), advice),
        None => Finding::warn(code, "macOS: version unknown", advice),
    }
}

pub(super) fn check_dir_writable(path: &Path) -> Finding {
    let test_dir = if path.exists() {
        path
    } else if let Some(parent) = path.ancestors().find(|p| p.exists()) {
        parent
    } else {
        return Finding::fail(
            Code::DirectoryWritable,
            format!("Disk: {} \u{2014} not writable", path.display()),
            format!(
                "Path {} does not exist and has no accessible parent.",
                path.display()
            ),
        );
    };

    let probe = test_dir.join(".openframe_write_test");
    match std::fs::write(&probe, b"ok") {
        Ok(_) => {
            let _ = std::fs::remove_file(&probe);
            Finding::pass(
                Code::DirectoryWritable,
                format!("Disk: {} \u{2014} writable", path.display()),
            )
        }
        Err(_) => Finding::fail(
            Code::DirectoryWritable,
            format!("Disk: {} \u{2014} not writable", path.display()),
            format!(
                "Cannot write to {}. Please check directory permissions.",
                path.display()
            ),
        ),
    }
}

pub(super) fn check_disk_space(path: &Path) -> Finding {
    let disks = sysinfo::Disks::new_with_refreshed_list();
    let available = available_at(
        path,
        disks.iter().map(|d| (d.mount_point(), d.available_space())),
    );

    disk_space_finding(path, available)
}

fn disk_space_finding(path: &Path, available: Option<u64>) -> Finding {
    let Some(available) = available else {
        return Finding::warn(
            Code::DiskSpace,
            "Disk: free space unknown",
            format!(
                "Could not determine the free space for {}. At least {}MB is recommended.",
                path.display(),
                MIN_FREE_MB
            ),
        );
    };
    let available_mb = available / (1024 * 1024);
    if available_mb >= MIN_FREE_MB {
        Finding::pass(
            Code::DiskSpace,
            format!("Disk: {} GB free", available_mb / 1024),
        )
    } else {
        Finding::fail(
            Code::DiskSpace,
            format!("Disk: {} MB free", available_mb),
            format!(
                "Low disk space: {}MB available, at least {}MB recommended.",
                available_mb, MIN_FREE_MB
            ),
        )
    }
}

/// Free bytes of the disk that holds `path`, out of `(mount point, free bytes)` pairs.
fn available_at<'a>(path: &Path, disks: impl Iterator<Item = (&'a Path, u64)>) -> Option<u64> {
    // Compared as paths, not text: Windows may spell the drive letter of the two in different case.
    disks
        .filter(|(mount_point, _)| path.starts_with(mount_point))
        .max_by_key(|(mount_point, _)| mount_point.components().count())
        .map(|(_, available)| available)
}

/// The finding and, when the saved configuration names a server, its host.
pub(super) fn check_config(path: &Path, installed: bool) -> (Finding, Option<String>) {
    let not_installed = || {
        Finding::info(
            Code::Config,
            "The client is not installed",
            "Install it with the command from your OpenFrame dashboard (Devices, Add Device).",
        )
    };
    let title = "Config: initial_config.json";
    let json = match std::fs::read_to_string(path) {
        Ok(json) => json,
        Err(e) if e.kind() == ErrorKind::NotFound && !installed => return (not_installed(), None),
        // Not an error: an install without parameters waits for `auth` to write the file.
        Err(e) if e.kind() == ErrorKind::NotFound => {
            let finding = Finding::info(
                Code::Config,
                "Awaiting authentication",
                "Run 'openframe-client auth' with your tenant parameters to connect this device.",
            );
            return (finding, None);
        }
        Err(e) => {
            let advice = format!("Cannot read {}: {}", path.display(), e);
            return (Finding::fail(Code::Config, title, advice), None);
        }
    };
    let Ok(config) = serde_json::from_str::<serde_json::Value>(&json) else {
        let advice = format!("Config file is corrupted: {}", path.display());
        return (Finding::fail(Code::Config, title, advice), None);
    };
    match config["server_host"].as_str().map(server_host) {
        Some(host) if !host.is_empty() => {
            // `auth` saves the file on a device without the client too.
            let finding = if installed {
                Finding::pass(Code::Config, "Config: initial_config.json loaded")
            } else {
                not_installed()
            };
            (finding, Some(host.to_string()))
        }
        _ => {
            let advice = format!("'server_host' missing or empty in {}", path.display());
            (Finding::fail(Code::Config, title, advice), None)
        }
    }
}

pub(super) fn service_config_dir() -> std::path::PathBuf {
    #[cfg(target_os = "macos")]
    {
        std::path::PathBuf::from("/Library/LaunchDaemons")
    }
    #[cfg(target_os = "linux")]
    {
        std::path::PathBuf::from("/etc/systemd/system")
    }
    #[cfg(target_os = "windows")]
    {
        crate::platform::directories::get_install_directory().join("bin")
    }
}

#[cfg(test)]
#[path = "checks_tests.rs"]
mod tests;
