use std::future::Future;
use std::io;
use std::net::{SocketAddr, TcpStream};
use std::time::Duration;

use anyhow::Result;
use async_nats::rustls::{CertificateError, ClientConfig};
use tokio::time::timeout;

use super::{Code, Finding, Status};
use crate::clients::build_agent_http_client;
use crate::services::nats_connection_manager::{NatsConnectionManager, ProbeError};

const PROBE_TIMEOUT: Duration = Duration::from_secs(10);
// Longer than a resolver needs to pass by a dead DNS server.
const DNS_TIMEOUT: Duration = Duration::from_secs(30);

/// `local_tls`: the agent's TLS settings when it runs in local mode.
pub(super) async fn check_network(
    host: &str,
    machine_id: &str,
    local_tls: Option<Result<ClientConfig>>,
) -> Vec<Finding> {
    let lookup = tokio::net::lookup_host(address(host));
    let (dns, addresses) = check_dns_resolve(host, lookup).await;
    if dns.status == Status::Fail {
        return vec![dns];
    }

    let mut findings = vec![dns, check_tcp_connect(host, &addresses)];
    // The agent's own client, so the probe goes the way the agent goes: past any proxy, with the header the firewall wants.
    match build_agent_http_client(machine_id, PROBE_TIMEOUT, local_tls.is_some()) {
        Ok(client) => findings.push(check_tls_handshake(&client, host).await),
        Err(e) => findings.push(Finding::warn(
            Code::Tls,
            "Network: TLS handshake",
            format!("Failed to create the HTTP client for the TLS check: {e:#}"),
        )),
    }
    let connected = match local_tls.transpose() {
        Ok(local_tls) => {
            let url = format!("wss://{host}");
            NatsConnectionManager::probe(&url, machine_id, local_tls, PROBE_TIMEOUT).await
        }
        Err(e) => Err(ProbeError::RootCertificates(format!("{e:#}"))),
    };
    findings.push(nats_finding(host, connected));
    findings.extend(check_proxy_env());
    findings
}

async fn check_dns_resolve(
    host: &str,
    lookup: impl Future<Output = io::Result<impl Iterator<Item = SocketAddr>>>,
) -> (Finding, Vec<SocketAddr>) {
    let addresses: Vec<_> = match timeout(DNS_TIMEOUT, lookup).await {
        Ok(Ok(addresses)) => addresses.collect(),
        _ => Vec::new(),
    };

    let finding = if addresses.is_empty() {
        Finding::fail(
            Code::Dns,
            format!("Network: DNS resolve {}", host),
            format!(
                "Cannot resolve '{}'. Please check your DNS settings or verify the server URL is correct.",
                host
            ),
        )
    } else {
        Finding::pass(Code::Dns, format!("Network: DNS resolves {}", host))
    };
    (finding, addresses)
}

fn check_tcp_connect(host: &str, addresses: &[SocketAddr]) -> Finding {
    let addr = address(host);
    let connected = addresses
        .iter()
        .any(|a| TcpStream::connect_timeout(a, Duration::from_secs(5)).is_ok());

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

/// A server that answers and only misses the token is what a device that can connect sees.
fn nats_finding(host: &str, connected: std::result::Result<(), ProbeError>) -> Finding {
    let title = "Network: NATS connection";
    let direct = "The agent does not use a proxy: allow direct HTTPS and WebSocket to this host.";
    let advice = match connected {
        Ok(()) => return Finding::pass(Code::Nats, "Network: NATS connection ok"),
        Err(ProbeError::Upgrade(Some(status))) => {
            return Finding::warn(
                Code::Nats,
                title,
                format!("The server answered the WebSocket upgrade with HTTP {status}. This can be temporary: try again in a few minutes. If it stays, a firewall or gateway in between has to let the WebSocket upgrade (HTTP 101) through."),
            )
        }
        Err(ProbeError::Upgrade(None)) => format!("The connection to {host} was cut during the WebSocket upgrade. A firewall or proxy in between has to let WebSocket through to this host."),
        Err(ProbeError::Timeout) => format!("{host} did not answer the agent in time. {direct}"),
        Err(ProbeError::Unreachable(reason)) => format!("The agent cannot connect to {host} ({reason}). {direct}"),
        Err(ProbeError::Certificate(error)) => certificate_advice(host, &error),
        Err(ProbeError::Tls(error)) => format!("TLS with {host} failed ({error}). The agent needs TLS 1.3 to this host: a firewall or antivirus that inspects TLS has to allow it or exclude this host from inspection."),
        Err(ProbeError::RootCertificates(reason)) => format!("The root certificates of this device cannot be read ({reason}), so the agent cannot verify the server. Repair the certificate store of this device."),
    };
    // The installer reads the advice as one line, and an error can hold several.
    Finding::fail(
        Code::Nats,
        title,
        advice.split_whitespace().collect::<Vec<_>>().join(" "),
    )
}

fn certificate_advice(host: &str, error: &CertificateError) -> String {
    use CertificateError::*;
    match error {
        NotValidForName | NotValidForNameContext { .. } => format!("Another server answers for {host}: its certificate is for a different name. Check the DNS settings of this device, and whether a Wi-Fi or guest network wants you to sign in on a web page first."),
        Expired | ExpiredContext { .. } => dates_advice(host, "has expired"),
        NotValidYet | NotValidYetContext { .. } => dates_advice(host, "is not valid yet"),
        _ => format!("This device does not trust the certificate of {host}. If a firewall or antivirus inspects TLS, exclude this host from inspection. If none does, install the missing root certificate on this device."),
    }
}

fn dates_advice(host: &str, state: &str) -> String {
    format!("The certificate of {host} {state}. Check the date and time of this device first.")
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

#[cfg(test)]
#[path = "network_tests.rs"]
mod tests;
