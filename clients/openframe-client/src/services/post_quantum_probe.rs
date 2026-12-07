use crate::services::nats_connection_manager::classical_tls_provider;
use anyhow::{Context, Result};
use rustls::crypto::{aws_lc_rs, CryptoProvider};
use rustls::pki_types::ServerName;
use rustls::{ClientConfig, RootCertStore};
use std::sync::Arc;
use tokio::net::TcpStream;
use tokio::time::{interval, timeout, Duration, MissedTickBehavior};
use tokio_rustls::TlsConnector;
use tracing::info;

const PROBE_INTERVAL: Duration = Duration::from_secs(24 * 60 * 60);
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
const DEFAULT_TLS_PORT: u16 = 443;

pub fn start(server_host: String) {
    tokio::spawn(run(server_host));
}

async fn run(server_host: String) {
    let mut probe = interval(PROBE_INTERVAL);
    probe.set_missed_tick_behavior(MissedTickBehavior::Delay);
    loop {
        probe.tick().await;
        let roots = native_roots();
        let line = probe_round(&server_host, roots, HANDSHAKE_TIMEOUT).await;
        info!("PQ TLS probe: {}", line);
    }
}

fn native_roots() -> RootCertStore {
    let mut roots = RootCertStore::empty();
    roots.add_parsable_certificates(rustls_native_certs::load_native_certs().certs);
    roots
}

async fn probe_round(server_host: &str, roots: RootCertStore, limit: Duration) -> String {
    let classical = handshake(server_host, classical_tls_provider(), roots.clone(), limit).await;
    let mut post_quantum = handshake(
        server_host,
        aws_lc_rs::default_provider(),
        roots.clone(),
        limit,
    )
    .await;
    if classical.is_ok() && post_quantum.is_err() {
        post_quantum = handshake(server_host, aws_lc_rs::default_provider(), roots, limit).await;
    }
    format!(
        "pq={} classical={}",
        outcome(&post_quantum),
        outcome(&classical)
    )
}

fn outcome(result: &Result<String>) -> String {
    match result {
        Ok(group) => format!("ok({group})"),
        Err(e) => format!("failed({e:#})"),
    }
}

async fn handshake(
    server_host: &str,
    provider: CryptoProvider,
    roots: RootCertStore,
    limit: Duration,
) -> Result<String> {
    let (host, port) = match server_host.rsplit_once(':') {
        Some((host, port)) => (host, port.parse().context("invalid server port")?),
        None => (server_host, DEFAULT_TLS_PORT),
    };
    let name = ServerName::try_from(host.to_string()).context("invalid server name")?;
    let config = ClientConfig::builder_with_provider(Arc::new(provider))
        .with_safe_default_protocol_versions()?
        .with_root_certificates(roots)
        .with_no_client_auth();

    let stream = timeout(limit, async {
        let tcp = TcpStream::connect((host, port)).await?;
        TlsConnector::from(Arc::new(config))
            .connect(name, tcp)
            .await
    })
    .await
    .context("timed out")??;

    let group = stream
        .get_ref()
        .1
        .negotiated_key_exchange_group()
        .context("no key exchange group negotiated")?;
    Ok(format!("{:?}", group.name()))
}

#[cfg(test)]
#[path = "post_quantum_probe_tests.rs"]
mod tests;
