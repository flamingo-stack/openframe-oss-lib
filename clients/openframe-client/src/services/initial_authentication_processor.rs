use anyhow::{Context, Result};
use tokio::time::{sleep, Duration};
use tracing::{error, info, warn};

use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::shared_token_service::SharedTokenService;
use crate::services::AgentAuthService;

#[derive(Clone)]
pub struct InitialAuthenticationProcessor {
    auth_service: AgentAuthService,
    config_service: AgentConfigurationService,
    shared_token_service: SharedTokenService,
}

impl InitialAuthenticationProcessor {
    pub fn new(
        auth_service: AgentAuthService,
        config_service: AgentConfigurationService,
        shared_token_service: SharedTokenService,
    ) -> Self {
        Self {
            auth_service,
            config_service,
            shared_token_service,
        }
    }

    pub async fn process(&self) -> Result<()> {
        let access_token = self
            .config_service
            .get_access_token()
            .await
            .context("Failed to read existing access token")?;
        if !access_token.is_empty() {
            info!("Existing access_token detected. Skipping initial authentication.");
            // The token-key-free flag may have changed the shared token's format since it was written.
            if let Err(e) = self.shared_token_service.update(access_token) {
                error!("Failed to rewrite the shared token: {:#}", e);
            }
            return Ok(());
        }

        info!("No access_token found – starting authentication loop");
        loop {
            match self.attempt_authentication().await {
                Ok(_) => {
                    info!("Initial authentication succeeded");
                    return Ok(());
                }
                Err(e) => {
                    warn!(
                        "Authentication attempt failed: {}. Retrying in 60 seconds…",
                        e
                    );
                    // TODO: Add exponential backoff
                    sleep(Duration::from_secs(60)).await;
                }
            }
        }
    }

    async fn attempt_authentication(&self) -> Result<()> {
        self.auth_service
            .authenticate_initial()
            .await
            .context("Authentication service init returned an error")?;
        Ok(())
    }
}

#[cfg(test)]
#[path = "initial_authentication_processor_tests.rs"]
mod tests;
