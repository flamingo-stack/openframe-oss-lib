use std::time::Duration;

use anyhow::{Context, Result};
use reqwest::{
    header::{HeaderMap, HeaderValue},
    Client, StatusCode,
};
use serde::Deserialize;

use crate::{
    models::{AgentRegistrationRequest, AgentRegistrationResponse},
    platform::machine_info_persistence::PersistedMachineInfo,
};

/// Prefix of the `/reinstall` error codes (`CLIENT_SECRET_EMPTY`, `CLIENT_SECRET_INVALID`)
const CLIENT_SECRET_ERROR_PREFIX: &str = "CLIENT_SECRET_";

/// Prefix of the error codes for a refused registration key (`INITIAL_KEY_EMPTY`, `INITIAL_KEY_INVALID`)
const INITIAL_KEY_ERROR_PREFIX: &str = "INITIAL_KEY_";

const KEY_CHECK_RETRY_DELAYS: [Duration; 2] = [Duration::from_secs(1), Duration::from_secs(3)];

/// Outcome of a registration attempt that the caller needs to branch on.
#[derive(Debug, thiserror::Error)]
pub enum RegistrationError {
    /// The server rejected the saved machine credentials on `/reinstall`
    #[error("server rejected the machine credentials")]
    ClientSecretInvalid,
    /// Any other failure (network, validation, server error, ...).
    #[error(transparent)]
    Other(#[from] anyhow::Error),
}

#[derive(Debug, Deserialize)]
struct ApiError {
    code: String,
}

/// Outcome of the uninstall deregistration call.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeregistrationOutcome {
    /// The platform accepted the deregistration.
    Deregistered,
    /// The platform no longer knows this machine, or the endpoint is not deployed yet.
    AlreadyGone(StatusCode),
}

#[derive(Clone)]
pub struct RegistrationClient {
    http_client: Client,
    base_url: String,
}

impl RegistrationClient {
    pub fn new(base_url: String, http_client: Client) -> Result<Self> {
        Ok(Self {
            http_client,
            base_url,
        })
    }

    pub async fn register(
        &self,
        initial_key: &str,
        machine_info: Option<PersistedMachineInfo>,
        request: AgentRegistrationRequest,
    ) -> Result<AgentRegistrationResponse, RegistrationError> {
        let url = if machine_info.is_some() {
            format!("{}/clients/api/agents/reinstall", self.base_url)
        } else {
            format!("{}/clients/api/agents/register", self.base_url)
        };

        let mut headers = HeaderMap::new();
        headers.insert(
            "X-Initial-Key",
            initial_key
                .parse()
                .context("Failed to parse initial key header")?,
        );
        if let Some(machine_info) = machine_info {
            let parsed_client_secret = machine_info
                .client_secret
                .parse()
                .context("Failed to parse client secret header")?;
            let parsed_machine_id = machine_info
                .machine_id
                .parse()
                .context("Failed to parse machine id header")?;
            headers.insert("X-Client-Secret", parsed_client_secret);
            headers.insert("X-Machine-Id", parsed_machine_id);
        }
        headers.insert("Content-Type", HeaderValue::from_static("application/json"));

        let response = self
            .http_client
            .post(&url)
            .headers(headers)
            .json(&request)
            .send()
            .await
            .context("Failed to send registration request")?;

        let status = response.status();

        if !status.is_success() {
            let body = response.text().await.unwrap_or_default();
            if is_client_secret_error(status, &body) {
                return Err(RegistrationError::ClientSecretInvalid);
            }
            return Err(anyhow::anyhow!(
                "Failed to register agent with status {} and body {}",
                status,
                body
            )
            .into());
        }

        let registration_response: AgentRegistrationResponse = response
            .json()
            .await
            .context("Failed to parse registration response")?;

        Ok(registration_response)
    }

    /// Whether the server accepts the key; registers nothing.
    /// An error proves nothing about the key: a server without this endpoint answers 401 or 404 too.
    pub async fn accepts_key(
        &self,
        initial_key: &str,
        request: &AgentRegistrationRequest,
    ) -> Result<bool> {
        // No key has these, and the server may refuse such a header without naming the key
        if initial_key
            .chars()
            .any(|c| !c.is_ascii() || c.is_ascii_control())
        {
            return Ok(false);
        }
        let mut delays = KEY_CHECK_RETRY_DELAYS.into_iter();
        let response = loop {
            let answer = self
                .http_client
                .post(format!(
                    "{}/clients/api/agents/register/check",
                    self.base_url
                ))
                .header("X-Initial-Key", initial_key)
                .json(request)
                .send()
                .await;
            let transient = match &answer {
                Ok(response) => response.status().is_server_error(),
                Err(_) => true,
            };
            match delays.next() {
                Some(delay) if transient => tokio::time::sleep(delay).await,
                _ => break answer.context("Failed to send the key check")?,
            }
        };
        let status = response.status();
        if status.is_success() {
            return Ok(true);
        }
        let body = response.text().await.unwrap_or_default();
        if is_unauthorized_with(status, &body, INITIAL_KEY_ERROR_PREFIX) {
            return Ok(false);
        }
        anyhow::bail!("The key check answered {}", status)
    }

    /// Reports this machine's uninstall so the platform can run its deletion logic.
    pub async fn deregister(
        &self,
        machine_info: &PersistedMachineInfo,
    ) -> Result<DeregistrationOutcome> {
        let url = format!("{}/clients/api/agents/uninstall", self.base_url);

        let mut headers = HeaderMap::new();
        headers.insert(
            "X-Machine-Id",
            machine_info
                .machine_id
                .parse()
                .context("Failed to parse machine id header")?,
        );
        headers.insert(
            "X-Client-Secret",
            machine_info
                .client_secret
                .parse()
                .context("Failed to parse client secret header")?,
        );

        // A body is required: the GCP LB rejects body-less POSTs with 411.
        // Backend contract does not require this body.
        let body = serde_json::json!({
            "deletedAt": chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Micros, true)
        });

        let response = self
            .http_client
            .post(&url)
            .headers(headers)
            .json(&body)
            .send()
            .await
            .context("Failed to send deregistration request")?;

        let status = response.status();
        if status.is_success() {
            return Ok(DeregistrationOutcome::Deregistered);
        }
        if is_already_gone(status) {
            return Ok(DeregistrationOutcome::AlreadyGone(status));
        }
        let body = response.text().await.unwrap_or_default();
        Err(anyhow::anyhow!(
            "Deregistration failed with status {} and body {}",
            status,
            body
        ))
    }
}

/// Statuses proving a retry cannot help: the platform already forgot this machine
/// (401/403/410) or does not expose the endpoint yet (404).
fn is_already_gone(status: StatusCode) -> bool {
    matches!(
        status,
        StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN | StatusCode::NOT_FOUND | StatusCode::GONE
    )
}

/// Detects the HTTP 401 with a CLIENT_SECRET_* code.
fn is_client_secret_error(status: StatusCode, body: &str) -> bool {
    is_unauthorized_with(status, body, CLIENT_SECRET_ERROR_PREFIX)
}

fn is_unauthorized_with(status: StatusCode, body: &str, code_prefix: &str) -> bool {
    status == StatusCode::UNAUTHORIZED
        && serde_json::from_str::<ApiError>(body)
            .map(|error| error.code.starts_with(code_prefix))
            .unwrap_or(false)
}

#[cfg(test)]
#[path = "registration_client_tests.rs"]
mod tests;
