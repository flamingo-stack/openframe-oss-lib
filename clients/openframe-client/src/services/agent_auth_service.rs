use anyhow::{Context, Result};
use tracing::info;

use crate::clients::{auth_client::ClientSecretRefused, AuthClient};
use crate::models::AgentTokenResponse;
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::shared_token_service::SharedTokenService;

#[derive(Clone)]
pub struct AgentAuthService {
    auth_client: AuthClient,
    config_service: AgentConfigurationService,
    shared_token_service: SharedTokenService,
}

impl AgentAuthService {
    pub fn new(
        auth_client: AuthClient,
        config_service: AgentConfigurationService,
        shared_token_service: SharedTokenService,
    ) -> Self {
        Self {
            auth_client,
            config_service,
            shared_token_service,
        }
    }

    pub async fn authenticate_initial(&self) -> Result<AgentTokenResponse> {
        let (client_id, client_secret) = self.config_service.get_client_credentials().await?;
        let token_response = self
            .auth_client
            .authenticate_with_secret(client_id, client_secret)
            .await?;

        self.save_tokens_to_config(&token_response).await?;

        Ok(token_response)
    }

    pub async fn reauthenticate(&self) -> Result<AgentTokenResponse> {
        // Try refresh token authentication first
        if let Ok(token_response) = self.try_refresh_token_authentication().await {
            return Ok(token_response);
        }

        // Fallback to client credentials authentication
        info!("Use client credentials to authenticate user");
        self.authenticate_with_client_credentials().await
    }

    /// Replaces the client secret once per device; the server then refuses the old one and the refresh tokens issued before. An `Err` is worth retrying.
    pub async fn replace_client_secret(
        &self,
        save_for_reinstall: impl Fn(&str, &str) -> Result<()>,
    ) -> Result<()> {
        let Some((current, new)) = self
            .config_service
            .prepare_client_secret_replacement()
            .await?
        else {
            return Ok(());
        };
        let machine_id = self.config_service.get_machine_id()?;
        // Once the server has the new secret, one that cannot be saved is lost to a reinstall.
        save_for_reinstall(&machine_id, &current)
            .context("Failed to save the client secret for a reinstall")?;

        let access_token = self.config_service.get_access_token().await?;
        if !self
            .auth_client
            .replace_client_secret(&access_token, &current, &new)
            .await?
        {
            return Ok(());
        }

        let saved = save_for_reinstall(&machine_id, &new);
        self.config_service
            .adopt_pending_client_secret(saved.is_ok())
            .await?;
        info!("Replaced the client secret");
        saved.context("Failed to save the new client secret for a reinstall")
    }

    async fn try_refresh_token_authentication(&self) -> Result<AgentTokenResponse> {
        let refresh_token = self.config_service.get_refresh_token().await?;

        match self
            .auth_client
            .authenticate_with_refresh_token(refresh_token)
            .await
        {
            Ok(token_response) => {
                info!("Authenticated with refresh token");
                self.save_tokens_to_config(&token_response).await?;
                info!("Successfully authenticated using refresh token");
                Ok(token_response)
            }
            Err(err) => {
                let err_msg = err.to_string();
                // TODO: refactore in scope of fallback task to use errors with context or result with status code
                if err_msg.contains("401") || err_msg.contains("403") {
                    info!("Refresh token rejected with 401/403. Will try client credentials");
                    Err(err) // Return error to trigger fallback
                } else {
                    Err(err.context("Refresh token flow failed"))
                }
            }
        }
    }

    async fn authenticate_with_client_credentials(&self) -> Result<AgentTokenResponse> {
        let (client_id, client_secret) = self.config_service.get_client_credentials().await?;

        let mut result = self
            .auth_client
            .authenticate_with_secret(client_id.clone(), client_secret)
            .await;
        if matches!(&result, Err(e) if e.is::<ClientSecretRefused>()) {
            // The server may have taken a replacement whose answer never reached this device.
            if let Some(pending) = self.config_service.get_pending_client_secret()? {
                if let Ok(token_response) = self
                    .auth_client
                    .authenticate_with_secret(client_id, pending)
                    .await
                {
                    info!("The server already uses the pending client secret");
                    self.config_service
                        .adopt_pending_client_secret(false)
                        .await?;
                    result = Ok(token_response);
                }
            }
        }
        let token_response = result.context("Failed to authenticate using client credentials")?;

        self.save_tokens_to_config(&token_response).await?;

        Ok(token_response)
    }

    async fn save_tokens_to_config(&self, token_response: &AgentTokenResponse) -> Result<()> {
        self.config_service
            .update_tokens(
                token_response.access_token.clone(),
                token_response.refresh_token.clone(),
            )
            .await
            .context("Failed to update configuration with new tokens")?;

        self.shared_token_service
            .update(token_response.access_token.clone())
            .context("Failed to update shared token")?;

        Ok(())
    }
}

#[cfg(test)]
#[path = "agent_auth_service_tests.rs"]
mod tests;
