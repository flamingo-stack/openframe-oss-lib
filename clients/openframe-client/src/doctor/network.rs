use std::net::{TcpStream, ToSocketAddrs};
use std::time::Duration;

use super::{Code, Finding, Status};
use crate::clients::build_agent_http_client;

const PROBE_TIMEOUT: Duration = Duration::from_secs(10);

pub(super) async fn check_network(host: &str, machine_id: &str, local_mode: bool) -> Vec<Finding> {
    let dns = check_dns_resolve(host);
    if dns.status == Status::Fail {
        return vec![dns];
    }

    let mut findings = vec![dns, check_tcp_connect(host)];
    // The agent's own client, so the probes go the way the agent goes: past any proxy, with the header the firewall wants.
    match build_agent_http_client(machine_id, PROBE_TIMEOUT, local_mode) {
        Ok(client) => {
            findings.push(check_tls_handshake(&client, host).await);
            findings.push(check_websocket_upgrade(&client, host).await);
        }
        Err(e) => findings.push(Finding::warn(
            Code::Tls,
            "Network: TLS handshake",
            format!("Failed to create the HTTP client for the TLS and WebSocket checks: {e:#}"),
        )),
    }
    findings.extend(check_proxy_env());
    findings
}

fn check_dns_resolve(host: &str) -> Finding {
    let resolved = address(host)
        .to_socket_addrs()
        .map(|mut a| a.next().is_some())
        .unwrap_or(false);

    if resolved {
        Finding::pass(Code::Dns, format!("Network: DNS resolves {}", host))
    } else {
        Finding::fail(
            Code::Dns,
            format!("Network: DNS resolve {}", host),
            format!(
                "Cannot resolve '{}'. Please check your DNS settings or verify the server URL is correct.",
                host
            ),
        )
    }
}

fn check_tcp_connect(host: &str) -> Finding {
    let addr = address(host);

    match addr.to_socket_addrs() {
        Ok(addrs) => {
            let connected = addrs
                .into_iter()
                .any(|a| TcpStream::connect_timeout(&a, Duration::from_secs(5)).is_ok());

            if connected {
                Finding::pass(Code::Tcp, format!("Network: TCP {} reachable", addr))
            } else {
                Finding::warn(
                    Code::Tcp,
                    format!("Network: TCP {}", addr),
                    format!(
                        "Cannot reach {}. Please check that your firewall allows outbound connections on this port.",
                        addr
                    ),
                )
            }
        }
        Err(_) => Finding::warn(
            Code::Tcp,
            format!("Network: TCP {}", addr),
            format!("Cannot resolve '{}' for TCP connection.", host),
        ),
    }
}

async fn check_tls_handshake(client: &reqwest::Client, host: &str) -> Finding {
    match client.get(format!("https://{}", host)).send().await {
        Ok(_) => Finding::pass(Code::Tls, "Network: TLS handshake ok"),
        Err(e) if e.is_connect() => Finding::warn(
            Code::Tls,
            "Network: TLS handshake",
            format!(
                "TLS handshake failed with {}. The agent does not use a proxy: allow direct HTTPS to this host. If the network inspects TLS, you may need to add a CA certificate.",
                host
            ),
        ),
        Err(_) => Finding::warn(
            Code::Tls,
            "Network: TLS handshake",
            format!(
                "Could not connect to {}. The agent does not use a proxy: allow direct HTTPS to this host, and verify the server is running.",
                host
            ),
        ),
    }
}

/// We send a WebSocket upgrade request to /ws/nats without auth.
/// Any HTTP response (even 401/403) means the path is reachable.
/// A connection error means a proxy or firewall is blocking WebSocket.
async fn check_websocket_upgrade(client: &reqwest::Client, host: &str) -> Finding {
    match client
        .get(format!("https://{}/ws/nats", host))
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
                Finding::pass(Code::Websocket, "Network: WebSocket upgrade supported")
            } else {
                Finding::warn(
                    Code::Websocket,
                    "Network: WebSocket upgrade",
                    format!(
                        "WebSocket endpoint returned unexpected status {}. A firewall or gateway in between has to let the WebSocket upgrade (HTTP 101) through.",
                        status
                    ),
                )
            }
        }
        Err(_) => Finding::fail(
            Code::Websocket,
            "Network: WebSocket upgrade",
            format!(
                "WebSocket connection to {} was blocked. The agent does not use a proxy: allow direct HTTPS and WebSocket to this host.",
                host
            ),
        ),
    }
}

fn check_proxy_env() -> Option<Finding> {
    let mut detected = Vec::new();
    for var in ["HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy"] {
        if std::env::var(var).is_ok() {
            detected.push(var);
        }
    }

    if detected.is_empty() {
        None
    } else {
        Some(Finding::info(
            Code::Proxy,
            format!("Proxy: {} is set", detected.join(", ")),
            "The agent connects directly and does not use the proxy, so the network has to let it reach the server without one.",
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
