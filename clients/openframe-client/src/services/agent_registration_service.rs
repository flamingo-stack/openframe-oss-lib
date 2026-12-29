use std::time::Duration;

use anyhow::{Context, Result};
use tracing::{error, info, warn};

use crate::clients::{build_agent_http_client, RegistrationClient, RegistrationError};
use crate::models::{AgentRegistrationRequest, AgentRegistrationResponse, InitialConfiguration};
use crate::platform::machine_info_persistence::{self, PersistedMachineInfo};
use crate::platform::os_version;
use crate::platform::DirectoryManager;
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::device_data_fetcher::DeviceDataFetcher;
use crate::services::InitialConfigurationService;
use crate::services::MachineIdService;

/// Backoff between persisted-read retries before falling back to a fresh install.
const READ_RETRY_DELAYS: [Duration; 3] = [
    Duration::from_secs(1),
    Duration::from_secs(3),
    Duration::from_secs(5),
];

const KEY_CHECK_TIMEOUT: Duration = Duration::from_secs(15);

/// For an install, before it touches the old agent. Fails only when the server refuses the key.
pub(crate) async fn ensure_key_accepted(
    config: &InitialConfiguration,
    dir_manager: &DirectoryManager,
) -> Result<()> {
    let accepted = async {
        let machine_id = MachineIdService::new(dir_manager).get_or_create()?;
        let local_mode = cfg!(feature = "local-mode") && config.local_mode;
        let http_client = build_agent_http_client(&machine_id, KEY_CHECK_TIMEOUT, local_mode)?;
        let device = DeviceDataFetcher::new();
        let os = os_version::current();
        let request = AgentRegistrationRequest {
            hostname: device.get_hostname().unwrap_or_default(),
            agent_version: device.get_agent_version().unwrap_or_default(),
            organization_id: config.org_id.clone(),
            user_id: config.user_id.clone(),
            os_type: device.get_os_type(),
            os_version: os.version.clone(),
            os_build: os.build.clone(),
            tags: Vec::new(),
        };
        RegistrationClient::new(format!("https://{}", config.server_host), http_client)?
            .accepts_key(&config.initial_key, &request)
            .await
    }
    .await;
    stop_if_refused(accepted)
}

fn stop_if_refused(accepted: Result<bool>) -> Result<()> {
    match accepted {
        Ok(accepted) => anyhow::ensure!(
            accepted,
            "The registration key is not valid. Copy the install command from Add device again"
        ),
        Err(e) => warn!(
            "Could not check the registration key, installing anyway: {:#}",
            e
        ),
    }
    Ok(())
}

#[derive(Clone)]
pub struct AgentRegistrationService {
    registration_client: RegistrationClient,
    device_data_fetcher: DeviceDataFetcher,
    config_service: AgentConfigurationService,
    initial_configuration_service: InitialConfigurationService,
    machine_id_service: MachineIdService,
}

impl AgentRegistrationService {
    pub fn new(
        registration_client: RegistrationClient,
        device_data_fetcher: DeviceDataFetcher,
        config_service: AgentConfigurationService,
        initial_configuration_service: InitialConfigurationService,
        machine_id_service: MachineIdService,
    ) -> Self {
        Self {
            registration_client,
            device_data_fetcher,
            config_service,
            initial_configuration_service,
            machine_id_service,
        }
    }

    pub async fn register_agent(&self) -> Result<AgentRegistrationResponse> {
        let initial_key = self.initial_configuration_service.get_initial_key()?;
        anyhow::ensure!(
            !initial_key.is_empty(),
            "Initial key is empty: it is cleared once a device holds a log key, so registering again needs a fresh install command"
        );

        let credentials = Self::read_persisted_credentials().await?;

        let user_id = self.resolve_user_id(credentials.as_ref());

        let response = match credentials {
            Some(credentials) => {
                info!(
                    "Found saved credentials from a previous install; reinstalling with machine_id: {}",
                    credentials.machine_id
                );
                self.reinstall(&initial_key, credentials, &user_id).await?
            }
            None => {
                info!("No saved credentials found; performing a fresh registration");
                self.fresh_install(&initial_key, &user_id).await?
            }
        };

        let machine_info = PersistedMachineInfo {
            machine_id: response.machine_id.clone(),
            client_secret: response.client_secret.clone(),
            user_id: (!user_id.is_empty()).then(|| user_id.clone()),
            local_machine_id: self.local_machine_id(),
        };
        if let Err(e) = machine_info_persistence::write(&machine_info) {
            error!("Failed to persist machine info: {}", e);
        }

        self.config_service
            .save_registration_data(
                response.machine_id.clone(),
                response.client_id.clone(),
                response.client_secret.clone(),
            )
            .await?;

        Ok(response)
    }

    fn local_machine_id(&self) -> Option<String> {
        let id = self.machine_id_service.get();
        (!id.is_empty()).then_some(id)
    }

    pub async fn read_persisted_credentials() -> Result<Option<PersistedMachineInfo>> {
        let mut attempt = 0;
        loop {
            match machine_info_persistence::read() {
                Ok(credentials) => return Ok(credentials),
                Err(e) => match READ_RETRY_DELAYS.get(attempt) {
                    Some(&delay) => {
                        warn!(
                            "Failed to read persisted machine info (attempt {}): {:#}; retrying in {:?}",
                            attempt + 1,
                            e,
                            delay
                        );
                        tokio::time::sleep(delay).await;
                        attempt += 1;
                    }
                    None => {
                        error!(
                            "Failed to read persisted machine info after {} attempts: {:#}; performing a fresh registration",
                            attempt + 1,
                            e
                        );
                        return Ok(None);
                    }
                },
            }
        }
    }

    /// Install-time userId wins; a reinstall without one falls back to the value
    /// persisted at the original install, so the association survives uninstall cycles.
    fn resolve_user_id(&self, credentials: Option<&PersistedMachineInfo>) -> String {
        let configured = self
            .initial_configuration_service
            .get_user_id()
            .unwrap_or_default();
        if !configured.is_empty() {
            return configured;
        }
        credentials
            .and_then(|info| info.user_id.clone())
            .unwrap_or_default()
    }

    /// First install: the server generates machineId, clientSecret
    async fn fresh_install(
        &self,
        initial_key: &str,
        user_id: &str,
    ) -> Result<AgentRegistrationResponse> {
        let request = self.build_registration_request(user_id)?;
        self.registration_client
            .register(initial_key, None, request)
            .await
            .context("Failed to register agent")
    }

    /// Reinstall: send the saved machineId + clientSecret.
    /// If the server rejects the secret, register cleanly.
    async fn reinstall(
        &self,
        initial_key: &str,
        machine_info: PersistedMachineInfo,
        user_id: &str,
    ) -> Result<AgentRegistrationResponse> {
        let request = self.build_registration_request(user_id)?;
        let restored_local_machine_id = machine_info.local_machine_id.clone();

        match self
            .registration_client
            .register(initial_key, Some(machine_info), request)
            .await
        {
            Ok(response) => Ok(response),
            Err(RegistrationError::ClientSecretInvalid) => {
                warn!(
                    "Server rejected the saved machine credentials; registering as a new machine"
                );
                self.machine_id_service
                    .renew_if_restored(restored_local_machine_id.as_deref())?;
                self.fresh_install(initial_key, user_id).await
            }
            Err(RegistrationError::Other(e)) => Err(e).context("Failed to reinstall agent"),
        }
    }

    fn build_registration_request(&self, user_id: &str) -> Result<AgentRegistrationRequest> {
        let hostname = self.device_data_fetcher.get_hostname().unwrap_or_default();
        if hostname.is_empty() {
            warn!("Could not resolve any hostname — registering with an empty one");
        }
        info!("Registering with hostname: '{}'", hostname);
        let agent_version = self
            .device_data_fetcher
            .get_agent_version()
            .unwrap_or_default();
        let os_type = self.device_data_fetcher.get_os_type();
        let os = os_version::current();
        let organization_id = self
            .initial_configuration_service
            .get_org_id()
            .unwrap_or_default();
        let tags = self
            .initial_configuration_service
            .get_tags()
            .unwrap_or_default();

        let request = AgentRegistrationRequest {
            hostname,
            agent_version,
            organization_id,
            user_id: user_id.to_string(),
            os_type,
            os_version: os.version.clone(),
            os_build: os.build.clone(),
            tags,
        };

        Ok(request)
    }
}

#[cfg(test)]
#[path = "agent_registration_service_tests.rs"]
mod tests;
