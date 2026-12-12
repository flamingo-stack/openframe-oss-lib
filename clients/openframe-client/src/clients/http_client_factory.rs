use anyhow::{Context, Result};
use reqwest::header::{HeaderMap, HeaderValue};
use reqwest::tls::Version;
use reqwest::{Client, ClientBuilder};
use std::time::Duration;

use crate::config::update_config::HTTP_CONNECT_TIMEOUT_SECS;
use crate::services::MACHINE_ID_HEADER;

pub fn build_agent_http_client(
    machine_id: &str,
    timeout: Duration,
    accept_invalid_certs: bool,
) -> Result<Client> {
    Ok(client_builder(machine_id, timeout, accept_invalid_certs)?.build()?)
}

#[derive(Clone)]
pub struct DownloadClients {
    pub default: Client,
    /// For networks that drop the larger post-quantum ClientHello: TLS 1.2 has no such key exchange.
    pub tls12: Client,
}

pub fn build_download_clients(
    machine_id: &str,
    timeout: Duration,
    accept_invalid_certs: bool,
) -> Result<DownloadClients> {
    let builder = || client_builder(machine_id, timeout, accept_invalid_certs);
    Ok(DownloadClients {
        default: builder()?.build()?,
        tls12: builder()?.tls_version_max(Version::TLS_1_2).build()?,
    })
}

fn client_builder(
    machine_id: &str,
    timeout: Duration,
    accept_invalid_certs: bool,
) -> Result<ClientBuilder> {
    let mut headers = HeaderMap::new();
    headers.insert(
        MACHINE_ID_HEADER,
        HeaderValue::from_str(machine_id).context("Invalid machine ID for header")?,
    );

    Ok(Client::builder()
        .timeout(timeout)
        .connect_timeout(Duration::from_secs(HTTP_CONNECT_TIMEOUT_SECS))
        .default_headers(headers)
        .danger_accept_invalid_certs(accept_invalid_certs)
        .no_proxy()
        // disable connection pooling to force fresh DNS lookup on each request
        .pool_max_idle_per_host(0))
}

#[cfg(test)]
#[path = "http_client_factory_tests.rs"]
mod tests;
