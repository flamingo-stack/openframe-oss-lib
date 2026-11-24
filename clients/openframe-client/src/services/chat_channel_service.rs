use std::path::PathBuf;

use anyhow::{Context, Error, Result};
use openframe_common::chat_channel::{ChatSettings, ENDPOINT};
use tokio::time::{sleep, timeout, Duration};
use tracing::{debug, info, warn};

use crate::models::CHAT_TOOL_AGENT_ID;
use crate::platform::chat_channel::{Caller, Connection, Listener};
use crate::platform::DirectoryManager;
use crate::services::{
    AgentConfigurationService, InitialConfigurationService, InstalledToolsService,
};
use crate::utils::failure_log_backoff::FailureLogBackoff;

/// The previous agent process may still hold the endpoint.
const BIND_RETRY: Duration = Duration::from_secs(3);
/// The chat stops waiting after about this long, so a slower step answers nobody.
const STEP_BOUND: Duration = Duration::from_secs(2);

/// Answers the installed chat with the agent's token, server address and machine id.
#[derive(Clone)]
pub struct ChatChannelService {
    agent_configuration_service: AgentConfigurationService,
    initial_configuration_service: InitialConfigurationService,
    installed_tools_service: InstalledToolsService,
    directory_manager: DirectoryManager,
    dev_mode: bool,
    endpoint: String,
    // Swapped in tests: the session of a CI job may have no graphic access.
    check_session: fn(&Caller) -> Result<()>,
}

impl ChatChannelService {
    pub fn new(
        agent_configuration_service: AgentConfigurationService,
        initial_configuration_service: InitialConfigurationService,
        installed_tools_service: InstalledToolsService,
        directory_manager: DirectoryManager,
        dev_mode: bool,
    ) -> Self {
        Self {
            agent_configuration_service,
            initial_configuration_service,
            installed_tools_service,
            directory_manager,
            dev_mode,
            endpoint: ENDPOINT.to_string(),
            check_session: Caller::check_session,
        }
    }

    /// Serves the endpoint in the background for the life of the process.
    pub fn start(&self) {
        let service = self.clone();
        tokio::spawn(async move { service.run().await });
    }

    async fn run(&self) {
        let mut failures = FailureLogBackoff::new();
        let mut unanswered = FailureLogBackoff::new();
        loop {
            let error = match Listener::bind(&self.endpoint) {
                Ok(listener) => {
                    info!("Chat channel is listening on {}", self.endpoint);
                    self.serve(listener, &mut unanswered).await
                }
                Err(e) => e,
            };
            let log = failures.should_log();
            if log {
                warn!(
                    "Chat channel is not available: {:#}. Retrying in {}s",
                    error,
                    BIND_RETRY.as_secs()
                );
            }
            failures.record_failure(log);
            sleep(BIND_RETRY).await;
        }
    }

    /// Answers callers one at a time until accepting them fails.
    async fn serve(&self, mut listener: Listener, unanswered: &mut FailureLogBackoff) -> Error {
        loop {
            let connection = match listener.accept().await {
                Ok(connection) => connection,
                Err(e) => return e,
            };
            if let Err(e) = self.handle(connection).await {
                let log = unanswered.should_log();
                if log {
                    warn!("{:#}", e);
                }
                unanswered.record_failure(log);
            }
        }
    }

    async fn handle(&self, connection: Connection) -> Result<()> {
        let caller = connection
            .caller()
            .context("Chat channel refused a caller")?;
        self.check(&caller)
            .await
            .with_context(|| format!("Chat channel refused a caller ({caller})"))?;

        let Some(payload) = self
            .answer()
            .await
            .context("Chat channel cannot read its answer")?
        else {
            debug!("Chat channel has no token or machine id yet ({})", caller);
            return Ok(());
        };
        let sent = timeout(STEP_BOUND, connection.answer(&payload)).await;
        match sent.unwrap_or_else(|e| Err(e.into())) {
            Ok(()) => debug!("Chat channel answered a caller ({})", caller),
            Err(e) => debug!("Chat channel lost a caller ({}): {:#}", caller, e),
        }
        Ok(())
    }

    async fn check(&self, caller: &Caller) -> Result<()> {
        (self.check_session)(caller)?;
        if self.dev_mode {
            return Ok(());
        }
        timeout(STEP_BOUND, caller.check_binary(self.installed_chat()))
            .await
            .context("its binary was not checked in time")?
    }

    async fn installed_chat(&self) -> Result<PathBuf> {
        let chat = self
            .installed_tools_service
            .get_by_tool_agent_id(CHAT_TOOL_AGENT_ID)
            .await?
            .context("no chat is installed")?;
        Ok(self
            .directory_manager
            .get_tool_executable_path(&chat.tool_agent_id, chat.installation.executable_path()))
    }

    async fn answer(&self) -> Result<Option<Vec<u8>>> {
        let token = self.agent_configuration_service.get_access_token().await?;
        let machine_id = self.agent_configuration_service.get_machine_id()?;
        if token.is_empty() || machine_id.is_empty() {
            return Ok(None);
        }
        let server_host = self.initial_configuration_service.get_server_url()?;
        let settings = ChatSettings {
            token,
            server_url: format!("https://{server_host}"),
            machine_id,
        };
        Ok(Some(serde_json::to_vec(&settings)?))
    }
}

#[cfg(all(test, target_os = "macos"))]
#[path = "chat_channel_service_tests.rs"]
mod tests;
