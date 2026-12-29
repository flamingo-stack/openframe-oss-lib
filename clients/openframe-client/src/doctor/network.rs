use std::future::Future;
use std::io;
use std::net::{SocketAddr, TcpStream};
use std::time::Duration;

use anyhow::Result;
use async_nats::rustls::{CertificateError, ClientConfig};
use chrono::{DateTime, TimeDelta, Utc};
use reqwest::header::DATE;
use reqwest::{redirect, tls::TlsInfo, Client, ClientBuilder};
use tokio::time::timeout;

use super::{certificate, Code, Finding, Status};
use crate::clients::build_agent_http_client;
use crate::services::nats_connection_manager::{NatsConnectionManager, ProbeError};
use crate::services::token_refresh_run_manager::SKEW_WARN;

const PROBE_TIMEOUT: Duration = Duration::from_secs(10);
// Longer than a resolver needs to pass by a dead DNS server.
const DNS_TIMEOUT: Duration = Duration::from_secs(30);
const ALLOW_DIRECT: &str =
    "The agent does not use a proxy: allow direct HTTPS with TLS 1.3 and WebSocket to this host.";

/// `local_tls`: the agent's TLS settings when it runs in local mode.
pub(super) async fn check_network(
    host: &str,
    machine_id: &str,
    local_tls: Option<Result<ClientConfig>>,
) -> Vec<Finding> {
    let lookup = tokio::net::lookup_host(address(host));
    let (dns, addresses) = check_dns_resolve(host, lookup).await;
    let mut findings = vec![dns];
    if !addresses.is_empty() {
        findings.push(check_tcp_connect(host, &addresses));
    }
    if findings
        .iter()
        .any(|finding| finding.status == Status::Fail)
    {
        findings.extend(check_proxy(host, true).await);
        return findings;
    }

    let (https, seen) = tokio::join!(
        ask_https(host, machine_id, local_tls.is_some()),
        observe(host, Client::builder().no_proxy(), PROBE_TIMEOUT)
    );
    // After HTTPS, as in the agent: Windows adds a missing root certificate only when its own TLS needs it.
    let connected = match local_tls.transpose() {
        Ok(local_tls) => {
            let url = format!("wss://{host}");
            NatsConnectionManager::probe(&url, machine_id, local_tls, PROBE_TIMEOUT).await
        }
        Err(e) => Err(ProbeError::RootCertificates(format!("{e:#}"))),
    };

    let answers_directly = seen.is_some();
    let seen = seen.unwrap_or_default();
    // Without verified HTTPS the clock may be a stranger's.
    let clock = seen.clock_ahead.filter(|_| https.is_ok());
    findings.extend(https_finding(host, https, &connected, &seen));
    let nats = nats_finding(host, connected, &seen);
    let blocked = nats.status == Status::Fail && !answers_directly;
    findings.push(nats);
    findings.extend(clock.map(clock_finding));
    findings.extend(check_proxy(host, blocked).await);
    findings
}

/// What a request that verifies nothing shows of the server. Anyone in between can answer it: only for texts.
#[derive(Debug, Default)]
struct Observation {
    issuer: Option<String>,
    /// Device clock minus server clock.
    clock_ahead: Option<TimeDelta>,
}

async fn observe(host: &str, client: ClientBuilder, limit: Duration) -> Option<Observation> {
    let response = client
        .danger_accept_invalid_certs(true)
        .tls_info(true)
        .redirect(redirect::Policy::none())
        .timeout(limit)
        .build()
        .ok()?
        .get(format!("https://{host}/ws/nats"))
        .send()
        .await
        .ok()?;
    let certificate = response
        .extensions()
        .get::<TlsInfo>()
        .and_then(TlsInfo::peer_certificate);
    let server_time = response
        .headers()
        .get(DATE)
        .and_then(|date| DateTime::parse_from_rfc2822(date.to_str().ok()?).ok());
    Some(Observation {
        issuer: certificate.and_then(certificate::issuer),
        clock_ahead: server_time.map(|time| Utc::now().signed_duration_since(time)),
    })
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
        Finding::fail(
            Code::Tcp,
            format!("Network: TCP {}", addr),
            format!("Cannot reach {addr}. The agent does not use a proxy: your firewall has to allow direct outbound connections to this address and port."),
        )
    }
}

#[derive(Debug)]
enum HttpsError {
    NoConnection(String),
    /// Connected, but no answer to the request.
    NoAnswer(String),
}

/// Asks with the client, and so the TLS, that the agent registers with. Any answer counts.
async fn ask_https(
    host: &str,
    machine_id: &str,
    local_mode: bool,
) -> std::result::Result<(), HttpsError> {
    let client = build_agent_http_client(machine_id, PROBE_TIMEOUT, local_mode)
        .map_err(|e| HttpsError::NoConnection(format!("{e:#}")))?;
    // Not the front page: it can redirect to another host, and that one can be blocked.
    let answer = client.get(format!("https://{host}/ws/nats")).send().await;
    answer.map(drop).map_err(|e| {
        let connects = !e.is_connect();
        let reason = anyhow::Error::from(e).root_cause().to_string();
        if connects {
            HttpsError::NoAnswer(reason)
        } else {
            HttpsError::NoConnection(reason)
        }
    })
}

/// Nothing when the NATS finding already says what blocks both.
fn https_finding(
    host: &str,
    https: std::result::Result<(), HttpsError>,
    connected: &std::result::Result<(), ProbeError>,
    seen: &Observation,
) -> Option<Finding> {
    let title = "Network: HTTPS connection";
    let nats_after_tls = matches!(connected, Ok(()) | Err(ProbeError::Upgrade(_)));
    match https {
        Ok(()) => {
            let issued_by = seen.issuer.as_ref().map_or_else(String::new, |issuer| {
                format!(", certificate issued by '{issuer}'")
            });
            Some(Finding::pass(Code::Tls, format!("{title} ok{issued_by}")))
        }
        Err(_) if !nats_after_tls => None,
        Err(HttpsError::NoConnection(reason)) => Some(Finding::fail(
            Code::Tls,
            title,
            one_line(&format!("The TLS of this system cannot connect to {host} ({reason}), so the agent cannot register. Install the system updates of this device, and make sure that TLS 1.2 or newer is turned on.")),
        )),
        Err(HttpsError::NoAnswer(reason)) => Some(Finding::warn(
            Code::Tls,
            title,
            one_line(&format!("{host} did not answer a request ({reason}). This can be temporary: try again in a few minutes. If it stays, a firewall in between has to let HTTPS through to this host.")),
        )),
    }
}

/// The installer reads the advice as one line, and an error can hold several.
fn one_line(advice: &str) -> String {
    advice.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// A server that answers and only misses the token is what a device that can connect sees.
fn nats_finding(
    host: &str,
    connected: std::result::Result<(), ProbeError>,
    seen: &Observation,
) -> Finding {
    let title = "Network: NATS connection";
    let advice = match connected {
        Ok(()) => return Finding::pass(Code::Nats, "Network: NATS connection ok"),
        Err(ProbeError::Upgrade(Some(status))) => {
            let next = match status {
                // The gateway's answer for a deleted tenant.
                410 => "This OpenFrame address is no longer in use. Check the server URL.",
                _ => "Check the server URL. If it is right, try again in a few minutes. If this stays, a firewall or gateway in between has to let the WebSocket upgrade (HTTP 101) through.",
            };
            return Finding::warn(
                Code::Nats,
                title,
                format!("The server answered the WebSocket upgrade with HTTP {status}. {next}"),
            );
        }
        Err(ProbeError::Upgrade(None)) => format!("The connection to {host} was cut during the WebSocket upgrade. A firewall or proxy in between has to let WebSocket through to this host."),
        Err(ProbeError::Timeout) => format!("{host} did not answer the agent in time. {ALLOW_DIRECT}"),
        Err(ProbeError::Unreachable(reason)) => format!("The agent cannot connect to {host} ({reason}). {ALLOW_DIRECT}"),
        Err(ProbeError::Certificate(error)) => certificate_advice(host, &error, seen),
        Err(ProbeError::Tls(error)) => {
            let seen_there = seen.issuer.as_ref().map_or_else(String::new, |issuer| {
                format!(" The certificate there is issued by '{issuer}'.")
            });
            format!("TLS with {host} failed ({error}).{seen_there} The agent needs TLS 1.3 to this host: a firewall or antivirus that inspects TLS has to allow it or exclude this host from inspection.")
        }
        Err(ProbeError::RootCertificates(reason)) => format!("The root certificates of this device cannot be read ({reason}), so the agent cannot verify the server. Repair the certificate store of this device."),
    };
    Finding::fail(Code::Nats, title, one_line(&advice))
}

fn certificate_advice(host: &str, error: &CertificateError, seen: &Observation) -> String {
    use CertificateError::*;
    let issued_by = seen
        .issuer
        .as_ref()
        .map_or_else(String::new, |issuer| format!(" (issued by '{issuer}')"));
    match error {
        NotValidForName | NotValidForNameContext { .. } => format!("Another server answers for {host}: it has a certificate for a different name{issued_by}. Check the DNS settings of this device, and whether a Wi-Fi or guest network wants you to sign in on a web page first."),
        Expired | ExpiredContext { .. } => dates_advice(host, "has expired", seen, &issued_by),
        NotValidYet | NotValidYetContext { .. } => dates_advice(host, "is not valid yet", seen, &issued_by),
        _ => format!("This device does not trust the certificate of {host}{issued_by}. If a firewall or antivirus inspects TLS, exclude this host from inspection. If none does, install the missing root certificate for the whole computer, on Windows in the 'Local Machine' store: the agent does not see the certificates of a single user."),
    }
}

fn dates_advice(host: &str, state: &str, seen: &Observation, issued_by: &str) -> String {
    match seen.clock_ahead.map(clock_error) {
        Some(None) => format!("The certificate of {host}{issued_by} {state}. The clock of this device is right, so the certificate itself is the problem and has to be replaced."),
        Some(Some(error)) => format!("The certificate of {host} {state}, and the clock of this device is {error} the server. Set the correct date and time first."),
        None => format!("The certificate of {host} {state}. Check the date and time of this device first."),
    }
}

fn clock_finding(ahead: TimeDelta) -> Finding {
    match clock_error(ahead) {
        None => Finding::pass(Code::Clock, "Clock: matches the server"),
        Some(error) => Finding::warn(
            Code::Clock,
            format!("Clock: {error} the server"),
            "With a wrong clock, valid certificates and sign-ins can be refused. Set the correct date and time on this device.",
        ),
    }
}

/// "3 hours behind", from the difference on that the agent warns about.
fn clock_error(ahead: TimeDelta) -> Option<String> {
    if ahead.num_seconds().unsigned_abs() < SKEW_WARN.as_secs() {
        return None;
    }
    let off = ahead.abs();
    let (count, unit) = [(off.num_days(), "days"), (off.num_hours(), "hours")]
        .into_iter()
        .find(|(count, _)| *count > 1)
        .unwrap_or((off.num_minutes(), "minutes"));
    let direction = if ahead > TimeDelta::zero() {
        "ahead of"
    } else {
        "behind"
    };
    Some(format!("{count} {unit} {direction}"))
}

/// `blocked`: nothing on this host answers directly.
async fn check_proxy(host: &str, blocked: bool) -> Option<Finding> {
    // Without a proxy for this host the first client connects directly too, so the second has to fail.
    if blocked
        && observe(host, Client::builder(), PROBE_TIMEOUT)
            .await
            .is_some()
        && observe(host, Client::builder().no_proxy(), PROBE_TIMEOUT)
            .await
            .is_none()
    {
        return Some(Finding::fail(
            Code::Proxy,
            format!("Proxy: {host} answers only through a proxy"),
            ALLOW_DIRECT,
        ));
    }
    check_proxy_env()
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
