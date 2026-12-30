use anyhow::{anyhow, Context, Result};
use std::path::PathBuf;
use tracing::info;

use crate::models::{DeviceTag, InitialConfiguration, RemoteAccessMode};
use crate::platform::process_command::std_command;
use crate::platform::DirectoryManager;
use crate::services::initial_configuration_service::server_host;
use crate::services::InitialConfigurationService;

#[derive(Clone)]
pub struct InstallationInitialConfigService {
    initial_service: InitialConfigurationService,
}

#[derive(Debug, Clone, Default)]
pub struct InstallConfigParams {
    pub server_url: Option<String>,
    pub initial_key: Option<String>,
    pub log_key: Option<String>,
    pub org_id: Option<String>,
    pub user_id: Option<String>,
    pub local_mode: bool,
    pub tags: Vec<String>,
    pub remote_access_mode: Option<RemoteAccessMode>,
}

impl InstallConfigParams {
    /// True when the install was invoked with no arguments at all — the two-step
    /// flow where configuration arrives later via `auth`. Any provided argument
    /// (even a partial set) means a parameterized install, which keeps failing
    /// validation so a mangled command is caught instead of silently deferred.
    pub fn is_parameterless(&self) -> bool {
        fn blank(v: &Option<String>) -> bool {
            v.as_ref().is_none_or(|s| s.trim().is_empty())
        }
        blank(&self.server_url)
            && blank(&self.initial_key)
            && blank(&self.log_key)
            && blank(&self.org_id)
            && blank(&self.user_id)
            && !self.local_mode
            && self.tags.is_empty()
            && self.remote_access_mode.is_none()
    }

    /// The server's `host[:port]`, or `None` when the typed URL has no host in it.
    pub(crate) fn server_host(&self) -> Option<&str> {
        self.server_url
            .as_deref()
            .map(server_host)
            .filter(|host| !host.is_empty())
    }
}

impl InstallationInitialConfigService {
    pub fn new(directory_manager: DirectoryManager) -> Result<Self> {
        let initial_service = InitialConfigurationService::new(directory_manager)
            .context("Failed to initialize initial configuration service")?;
        Ok(Self { initial_service })
    }

    /// Build and persist InitialConfiguration based on provided install parameters.
    pub fn build_and_save(&self, params: InstallConfigParams) -> Result<()> {
        self.initial_service
            .save(&Self::build(params)?)
            .context("Failed to save initial configuration")
    }

    /// Validates the install parameters; writes nothing.
    pub(crate) fn build(params: InstallConfigParams) -> Result<InitialConfiguration> {
        // Validate required params
        let server_host = params
            .server_host()
            .ok_or_else(|| anyhow!("serverUrl is required"))?
            .to_string();
        let initial_key = params
            .initial_key
            .filter(|s| !s.trim().is_empty())
            .ok_or_else(|| anyhow!("initialKey is required"))?;
        let org_id = params
            .org_id
            .filter(|s| !s.trim().is_empty())
            .ok_or_else(|| anyhow!("orgId is required"))?;

        let mut cfg = InitialConfiguration {
            server_host,
            initial_key,
            log_key: params
                .log_key
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_default(),
            org_id,
            user_id: params.user_id.clone().unwrap_or_default(),
            local_mode: params.local_mode,
            tags: DeviceTag::parse_from_cli(params.tags.clone()),
            remote_access_mode: params.remote_access_mode.map(RemoteAccessMode::wire_name),
            ..Default::default()
        };

        // Only resolve local CA path via mkcert if running in local mode
        if params.local_mode {
            cfg.local_ca_cert_path = Self::local_ca_cert_path()?;
            info!("Resolved local CA cert path: {}", cfg.local_ca_cert_path);
        } else {
            info!("Skipping mkcert CAROOT resolution (local mode disabled)");
        }

        Ok(cfg)
    }

    /// The certificate authority mkcert made on this machine, which signs the dev server's certificate.
    pub(crate) fn local_ca_cert_path() -> Result<String> {
        info!("Resolving mkcert CAROOT during install (local mode enabled)...");
        let output = std_command("mkcert")
            .arg("-CAROOT")
            .output()
            .context("Failed to execute 'mkcert -CAROOT' during install")?;

        if !output.status.success() {
            let stderr = String::from_utf8_lossy(&output.stderr);
            return Err(anyhow!(
                "'mkcert -CAROOT' failed with status {}: {}",
                output.status,
                stderr
            ));
        }

        let root = String::from_utf8_lossy(&output.stdout).trim().to_string();
        if root.is_empty() {
            return Err(anyhow!("'mkcert -CAROOT' returned empty output"));
        }

        let ca = PathBuf::from(&root).join("rootCA.pem");
        if !ca.exists() {
            return Err(anyhow!(
                "rootCA.pem not found at {} (from mkcert -CAROOT)",
                ca.to_string_lossy()
            ));
        }

        Ok(ca.to_string_lossy().to_string())
    }
}

#[cfg(test)]
#[path = "installation_initial_config_service_tests.rs"]
mod tests;
