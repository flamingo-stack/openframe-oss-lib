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

pub fn start(server_host: String) {
    tokio::spawn(async move {
        let mut probe = interval(Duration::from_secs(24 * 60 * 60));
        probe.set_missed_tick_behavior(MissedTickBehavior::Delay);
        loop {
            probe.tick().await;
            let classical = handshake(&server_host, classical_tls_provider()).await;
            let post_quantum = handshake(&server_host, aws_lc_rs::default_provider()).await;
            info!("PQ TLS probe: pq={post_quantum} classical={classical}");
        }
    });
}

async fn handshake(server_host: &str, provider: CryptoProvider) -> String {
    match try_handshake(server_host, provider).await {
        Ok(group) => format!("ok({group})"),
        Err(e) => format!("failed({e:#})"),
    }
}

async fn try_handshake(server_host: &str, provider: CryptoProvider) -> Result<String> {
    let mut roots = RootCertStore::empty();
    roots.add_parsable_certificates(rustls_native_certs::load_native_certs().certs);
    let config = ClientConfig::builder_with_provider(Arc::new(provider))
        .with_safe_default_protocol_versions()?
        .with_root_certificates(roots)
        .with_no_client_auth();
    let (host, port) = match server_host.rsplit_once(':') {
        Some((host, port)) => (host, port.parse().context("invalid server port")?),
        None => (server_host, 443u16),
    };
    let name = ServerName::try_from(host.to_string()).context("invalid server name")?;
    let stream = timeout(Duration::from_secs(10), async {
        let tcp = TcpStream::connect((host, port)).await?;
        TlsConnector::from(Arc::new(config))
            .connect(name, tcp)
            .await
    })
    .await
    .context("timed out")??;
    let group = stream.get_ref().1.negotiated_key_exchange_group();
    Ok(group.map_or("none".to_string(), |g| format!("{:?}", g.name())))
}
