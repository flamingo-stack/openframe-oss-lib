use anyhow::{Context, Result};
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::Mutex;
use tracing::{error, warn};
use uuid::Uuid;

use crate::models::AgentConfiguration;
use crate::platform::directories::DirectoryManager;
use crate::platform::machine_info_persistence::PersistedMachineInfo;
use crate::utils::fs::{atomic_write, quarantine_path, read_json, CorruptJson};

#[derive(Clone)]
pub struct AgentConfigurationService {
    config_file_path: PathBuf,
    // Serializes read-modify-write of the config so concurrent savers can't lose each other's fields.
    write_lock: Arc<Mutex<()>>,
}

impl AgentConfigurationService {
    pub(crate) const FILE_NAME: &'static str = "agent_config.json";

    pub fn new(directory_manager: DirectoryManager) -> Result<Self> {
        let config_file_path = directory_manager.secured_dir().join(Self::FILE_NAME);

        directory_manager
            .ensure_directories()
            .with_context(|| "Failed to ensure secured directory exists")?;

        Ok(Self {
            config_file_path,
            write_lock: Arc::new(Mutex::new(())),
        })
    }

    pub async fn save_registration_data(
        &self,
        machine_id: String,
        client_id: String,
        client_secret: String,
    ) -> Result<()> {
        let _guard = self.write_lock.lock().await;
        let mut config = self.get()?;
        config.machine_id = machine_id;
        config.client_id = client_id;
        config.client_secret = client_secret;
        config.pending_client_secret = None;
        config.client_secret_replaced = false;

        self.save(&config).await?;

        Ok(())
    }

    /// The current client secret and the one to replace it with, saved before the server hears of it; `None` once replaced.
    pub async fn prepare_client_secret_replacement(&self) -> Result<Option<(String, String)>> {
        let _guard = self.write_lock.lock().await;
        let mut config = self.get()?;
        if config.client_secret_replaced {
            return Ok(None);
        }
        let new = match &config.pending_client_secret {
            Some(pending) => pending.clone(),
            None => {
                let new = format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple());
                config.pending_client_secret = Some(new.clone());
                self.save(&config).await?;
                new
            }
        };
        Ok(Some((config.client_secret, new)))
    }

    /// Puts the pending client secret in use; `replaced` ends the replacement, otherwise the next start repeats it.
    pub async fn adopt_pending_client_secret(&self, replaced: bool) -> Result<()> {
        let _guard = self.write_lock.lock().await;
        let mut config = self.get()?;
        let Some(pending) = config.pending_client_secret.take() else {
            return Ok(());
        };
        config.client_secret = pending;
        config.client_secret_replaced = replaced;
        self.save(&config).await
    }

    pub async fn update_tokens(&self, access_token: String, refresh_token: String) -> Result<()> {
        let _guard = self.write_lock.lock().await;
        let mut config = self.get()?;
        config.access_token = access_token;
        config.refresh_token = refresh_token;

        self.save(&config).await?;

        Ok(())
    }

    pub fn get_machine_id(&self) -> Result<String> {
        let config = self.get()?;
        Ok(config.machine_id.clone())
    }

    pub fn get_registration_credentials(&self) -> Result<(String, String)> {
        let config = self.get()?;
        Ok((config.machine_id, config.client_secret))
    }

    pub async fn get_client_credentials(&self) -> Result<(String, String)> {
        let config = self.get()?;
        Ok((config.client_id.clone(), config.client_secret.clone()))
    }

    pub fn get_pending_client_secret(&self) -> Result<Option<String>> {
        Ok(self.get()?.pending_client_secret)
    }

    pub async fn get_access_token(&self) -> Result<String> {
        let config = self.get()?;
        Ok(config.access_token.clone())
    }

    pub async fn get_refresh_token(&self) -> Result<String> {
        let config = self.get()?;
        Ok(config.refresh_token.clone())
    }

    /// Replaces a config that doesn't parse, copied first to `agent_config.json.corrupt`: rebuilt from `saved` with empty tokens, or emptied so the device registers again.
    pub async fn replace_corrupt(&self, saved: Option<&PersistedMachineInfo>) -> Result<()> {
        let _guard = self.write_lock.lock().await;
        let corrupt = match self.get() {
            Ok(_) => return Ok(()),
            Err(e) if e.is::<CorruptJson>() => e,
            Err(e) => return Err(e),
        };

        let copy = quarantine_path(&self.config_file_path);
        if let Err(e) = std::fs::copy(&self.config_file_path, &copy) {
            warn!(
                "Failed to copy the corrupt agent configuration to {}: {}",
                copy.display(),
                e
            );
        }

        match saved {
            Some(saved) => {
                self.save(&AgentConfiguration {
                    machine_id: saved.machine_id.clone(),
                    // The backend builds the client id from this template at registration.
                    client_id: format!("agent_{}", saved.machine_id),
                    client_secret: saved.client_secret.clone(),
                    ..AgentConfiguration::default()
                })
                .await?;
                warn!(
                    machine_id = %saved.machine_id,
                    "{:#}; rebuilt it from the saved machine record",
                    corrupt
                );
            }
            None => {
                self.save(&AgentConfiguration::default()).await?;
                error!(
                    "{:#}; no saved machine record to rebuild it from, so the device must register again: run `openframe-client auth` with the install command's arguments",
                    corrupt
                );
            }
        }
        Ok(())
    }

    fn get(&self) -> Result<AgentConfiguration> {
        Ok(read_json(&self.config_file_path)?.unwrap_or_default())
    }

    async fn save(&self, config: &AgentConfiguration) -> Result<()> {
        let json_content = serde_json::to_string_pretty(config)
            .context("Failed to serialize agent configuration to JSON")?;

        atomic_write(&self.config_file_path, json_content)
            .with_context(|| format!("Failed to write config file: {:?}", self.config_file_path))?;

        Ok(())
    }
}

#[cfg(test)]
#[path = "agent_configuration_service_tests.rs"]
mod tests;
