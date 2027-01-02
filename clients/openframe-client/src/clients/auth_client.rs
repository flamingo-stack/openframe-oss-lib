use anyhow::{Context, Result};
use reqwest::{
    header::{HeaderMap, HeaderValue},
    Client, StatusCode,
};
use std::collections::HashMap;
use std::sync::Arc;
use tracing::warn;

use crate::models::AgentTokenResponse;
use crate::services::deactivation_service::DeactivationService;

/// The server knows another secret for this client, or no such client.
#[derive(Debug, thiserror::Error)]
#[error("{0}")]
pub struct ClientSecretRefused(String);

#[derive(Clone)]
pub struct AuthClient {
    http_client: Client,
    base_url: String,
    deactivation: Arc<DeactivationService>,
}

impl AuthClient {
    pub fn new(
        base_url: String,
        http_client: Client,
        deactivation: Arc<DeactivationService>,
    ) -> Self {
        Self {
            http_client,
            base_url,
            deactivation,
        }
    }

    pub async fn authenticate_with_secret(
        &self,
        client_id: String,
        client_secret: String,
    ) -> Result<AgentTokenResponse> {
        let url = format!("{}/clients/oauth/token", self.base_url);

        let mut headers = HeaderMap::new();
        headers.insert(
            "Content-Type",
            HeaderValue::from_static("application/x-www-form-urlencoded"),
        );

        let mut form_data = HashMap::new();
        form_data.insert("grant_type", "client_credentials".to_string());
        form_data.insert("client_id", client_id);
        form_data.insert("client_secret", client_secret);

        let response = self
            .http_client
            .post(&url)
            .headers(headers)
            .form(&form_data)
            .send()
            .await
            .context("Failed to send token request")?;

        let status = response.status();
        self.deactivation.on_gateway_status(status).await;

        if !status.is_success() {
            let message = format!(
                "Failed to obtain access token: with status {} and body {}",
                status,
                response.text().await?
            );
            return Err(match status {
                StatusCode::UNAUTHORIZED => ClientSecretRefused(message).into(),
                _ => anyhow::anyhow!(message),
            });
        }

        let token_response: AgentTokenResponse = response
            .json()
            .await
            .context("Failed to parse token response")?;

        Ok(token_response)
    }

    pub async fn authenticate_with_refresh_token(
        &self,
        refresh_token: String,
    ) -> Result<AgentTokenResponse> {
        let url = format!("{}/clients/oauth/token", self.base_url);

        let mut headers = HeaderMap::new();
        headers.insert(
            "Content-Type",
            HeaderValue::from_static("application/x-www-form-urlencoded"),
        );

        let mut form_data = HashMap::new();
        form_data.insert("grant_type", "refresh_token".to_string());
        form_data.insert("refresh_token", refresh_token);

        let response = self
            .http_client
            .post(&url)
            .headers(headers)
            .form(&form_data)
            .send()
            .await
            .context("Failed to send refresh token request")?;

        let status = response.status();
        self.deactivation.on_gateway_status(status).await;

        if !status.is_success() {
            return Err(anyhow::anyhow!(
                "Failed to refresh access token: HTTP {}",
                status
            ));
        }

        let token_response: AgentTokenResponse = response
            .json()
            .await
            .context("Failed to parse refresh token response")?;

        Ok(token_response)
    }

    /// Asks the server to take `new_secret` instead of `current_secret`, `false` when it won't; an `Err` is worth retrying with the same `new_secret`.
    pub async fn replace_client_secret(
        &self,
        access_token: &str,
        current_secret: &str,
        new_secret: &str,
    ) -> Result<bool> {
        let response = self
            .http_client
            .put(format!("{}/clients/agent/client-secret", self.base_url))
            .bearer_auth(access_token)
            .header("X-Client-Secret", current_secret)
            .json(&serde_json::json!({ "clientSecret": new_secret }))
            .send()
            .await
            .context("Failed to send the client secret replacement")?;

        match response.status() {
            status if status.is_success() => Ok(true),
            status @ (StatusCode::BAD_REQUEST | StatusCode::FORBIDDEN | StatusCode::NOT_FOUND) => {
                warn!(
                    "The server won't replace the client secret: HTTP {}",
                    status
                );
                Ok(false)
            }
            // 401 is mostly an expired access token.
            status => anyhow::bail!("HTTP {}", status),
        }
    }
}
