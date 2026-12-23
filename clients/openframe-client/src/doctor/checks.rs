use std::net::{TcpStream, ToSocketAddrs};
use std::path::Path;
use std::time::Duration;

use super::{CheckCategory, CheckResult};
use crate::installation_initial_config_service::InstallConfigParams;
use crate::platform::permissions::PermissionUtils;
use crate::services::initial_configuration_service::server_host;
use crate::services::MACHINE_ID_HEADER;

pub fn check_required_args(params: &InstallConfigParams) -> CheckResult {
    let mut missing = Vec::new();
    if params
        .server_url
        .as_ref()
        .is_none_or(|url| server_host(url).is_empty())
    {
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
        CheckResult::pass(
            CheckCategory::Command,
            "Install command: all required arguments provided",
        )
    } else {
        CheckResult::fail(
            CheckCategory::Command,
            "Install command: missing required arguments",
            format!(
                "Missing: {}. Usage: openframe-client install --serverUrl <url> --initialKey <key> --orgId <id>",
                missing.join(", ")
            ),
        )
    }
}

pub fn check_admin_privileges() -> CheckResult {
    if PermissionUtils::is_admin() {
        CheckResult::pass(CheckCategory::Admin, "Admin privileges")
    } else {
        let hint = if cfg!(windows) {
            "Please run the installer as Administrator (right-click \u{2192} Run as administrator)."
        } else {
            "Please run with sudo: sudo openframe-client install ..."
        };
        CheckResult::fail(CheckCategory::Admin, "Admin privileges", hint)
    }
}

pub fn check_dir_writable(path: &Path, label: &str) -> CheckResult {
    let name = format!("Disk: {} \u{2014} writable", label);

    let test_dir = if path.exists() {
        path
    } else if let Some(parent) = path.ancestors().find(|p| p.exists()) {
        parent
    } else {
        return CheckResult::fail(
            CheckCategory::Disk,
            &name,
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
            CheckResult::pass(CheckCategory::Disk, &name)
        }
        Err(_) => CheckResult::fail(
            CheckCategory::Disk,
            &name,
            format!(
                "Cannot write to {}. Please check directory permissions.",
                path.display()
            ),
        ),
    }
}

pub fn check_disk_space(path: &Path, min_mb: u64) -> CheckResult {
    let disks = sysinfo::Disks::new_with_refreshed_list();
    let available = available_at(
        path,
        disks.iter().map(|d| (d.mount_point(), d.available_space())),
    );

    let Some(available) = available else {
        return CheckResult::warn(
            CheckCategory::Disk,
            "Disk: free space unknown",
            format!(
                "Could not determine the free space for {}. At least {}MB is recommended.",
                path.display(),
                min_mb
            ),
        );
    };
    let available_mb = available / (1024 * 1024);
    if available_mb >= min_mb {
        CheckResult::pass(
            CheckCategory::Disk,
            &format!("Disk: {} GB free", available_mb / 1024),
        )
    } else {
        CheckResult::fail(
            CheckCategory::Disk,
            &format!("Disk: {} MB free", available_mb),
            format!(
                "Low disk space: {}MB available, at least {}MB recommended.",
                available_mb, min_mb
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

pub fn check_service_config_writable() -> CheckResult {
    let path = service_config_dir();
    check_dir_writable(&path, &path.display().to_string())
}

pub fn check_dns_resolve(host: &str) -> CheckResult {
    let resolved = address(host)
        .to_socket_addrs()
        .map(|mut a| a.next().is_some())
        .unwrap_or(false);

    if resolved {
        CheckResult::pass(
            CheckCategory::Network,
            &format!("Network: DNS resolves {}", host),
        )
    } else {
        CheckResult::fail(
            CheckCategory::Network,
            &format!("Network: DNS resolve {}", host),
            format!(
                "Cannot resolve '{}'. Please check your DNS settings or verify the server URL is correct.",
                host
            ),
        )
    }
}

pub fn check_tcp_connect(host: &str) -> CheckResult {
    let addr = address(host);

    match addr.to_socket_addrs() {
        Ok(addrs) => {
            let connected = addrs
                .into_iter()
                .any(|a| TcpStream::connect_timeout(&a, Duration::from_secs(5)).is_ok());

            if connected {
                CheckResult::pass(
                    CheckCategory::Network,
                    &format!("Network: TCP {} reachable", addr),
                )
            } else {
                CheckResult::warn(
                    CheckCategory::Network,
                    &format!("Network: TCP {}", addr),
                    format!(
                        "Cannot reach {}. Please check that your firewall allows outbound connections on this port.",
                        addr
                    ),
                )
            }
        }
        Err(_) => CheckResult::warn(
            CheckCategory::Network,
            &format!("Network: TCP {}", addr),
            format!("Cannot resolve '{}' for TCP connection.", host),
        ),
    }
}

/// The platform firewall drops client requests without it, so probes must carry it to reach the gateway.
fn with_machine_id(
    request: reqwest::RequestBuilder,
    machine_id: Option<&str>,
) -> reqwest::RequestBuilder {
    match machine_id {
        Some(id) => request.header(MACHINE_ID_HEADER, id),
        None => request,
    }
}

pub async fn check_tls_handshake(host: &str, machine_id: Option<&str>) -> CheckResult {
    let url = format!("https://{}", host);

    let client = match reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .build()
    {
        Ok(c) => c,
        Err(_) => {
            return CheckResult::warn(
                CheckCategory::Network,
                "Network: TLS handshake",
                "Failed to create HTTP client for TLS check.",
            );
        }
    };

    match with_machine_id(client.get(&url), machine_id).send().await {
        Ok(_) => CheckResult::pass(CheckCategory::Network, "Network: TLS handshake ok"),
        Err(e) if e.is_connect() => CheckResult::warn(
            CheckCategory::Network,
            "Network: TLS handshake",
            format!(
                "TLS handshake failed with {}. If behind a corporate proxy, you may need to add a CA certificate.",
                host
            ),
        ),
        Err(_) => CheckResult::warn(
            CheckCategory::Network,
            "Network: TLS handshake",
            format!(
                "Could not connect to {}. Please verify the server is running.",
                host
            ),
        ),
    }
}

/// We send a WebSocket upgrade request to /ws/nats without auth.
/// Any HTTP response (even 401/403) means the path is reachable.
/// A connection error means a proxy or firewall is blocking WebSocket.
pub async fn check_websocket_upgrade(host: &str, machine_id: Option<&str>) -> CheckResult {
    let ws_url = format!("https://{}/ws/nats", host);

    let client = match reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .build()
    {
        Ok(c) => c,
        Err(_) => {
            return CheckResult::warn(
                CheckCategory::Network,
                "Network: WebSocket upgrade",
                "Failed to create HTTP client for WebSocket check.",
            );
        }
    };

    match with_machine_id(client.get(&ws_url), machine_id)
        .header("Upgrade", "websocket")
        .header("Connection", "Upgrade")
        .header("Sec-WebSocket-Version", "13")
        .header("Sec-WebSocket-Key", "dGhlIHNhbXBsZSBub25jZQ==")
        .send()
        .await
    {
        Ok(resp) => {
            let status = resp.status().as_u16();
            if matches!(status, 101 | 400 | 401 | 403 | 426) {
                CheckResult::pass(CheckCategory::Network, "Network: WebSocket upgrade supported")
            } else {
                CheckResult::warn(
                    CheckCategory::Network,
                    "Network: WebSocket upgrade",
                    format!(
                        "WebSocket endpoint returned unexpected status {}. If behind a proxy, ensure it supports WebSocket upgrade (HTTP 101).",
                        status
                    ),
                )
            }
        }
        Err(_) => CheckResult::fail(
            CheckCategory::Network,
            "Network: WebSocket upgrade",
            format!(
                "WebSocket connection to {} was blocked. If behind a proxy, ensure it supports WebSocket upgrade (HTTP 101).",
                host
            ),
        ),
    }
}

pub fn check_proxy_env() -> Option<CheckResult> {
    let mut detected = Vec::new();
    for var in ["HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy"] {
        if std::env::var(var).is_ok() {
            detected.push(var);
        }
    }

    if detected.is_empty() {
        None
    } else {
        Some(CheckResult::info(
            CheckCategory::Network,
            &format!("Proxy: {} is set", detected.join(", ")),
        ))
    }
}

/// `host:port` the agent connects to: port 443 unless the server URL names one.
fn address(host: &str) -> String {
    if host.contains(':') {
        host.to_string()
    } else {
        format!("{}:443", host)
    }
}

fn service_config_dir() -> std::path::PathBuf {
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
