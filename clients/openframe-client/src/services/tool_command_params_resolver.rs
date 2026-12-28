use crate::models::InstalledTool;
use crate::platform::DirectoryManager;
use crate::services::{AgentConfigurationService, InitialConfigurationService};
use crate::utils::fs::atomic_write;
use anyhow::{Context, Result};
use openframe_common::auth::shared_token;
use regex::Regex;
use std::path::PathBuf;
use std::sync::LazyLock;

/// Regex for matching assets path placeholders like ${client.assetsPath.osquery}
static ASSETS_PATH_REGEX: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"\$\{client\.assetPath\.([^}]+)\}").unwrap());

#[derive(Clone)]
pub struct ToolCommandParamsResolver {
    pub directory_manager: DirectoryManager,
    pub initial_configuration_service: InitialConfigurationService,
    pub agent_configuration_service: AgentConfigurationService,
    pub(crate) token_key_free: bool,
}

impl ToolCommandParamsResolver {
    const SERVER_URL_PLACEHOLDER: &'static str = "${client.serverUrl}";
    const OPENFRAME_SECRET_PLACEHOLDER: &'static str = "${client.openframeSecret}";
    const OPENFRAME_TOKEN_PATH_PLACEHOLDER: &'static str = "${client.openframeTokenPath}";
    const MACHINE_ID_PLACEHOLDER: &'static str = "${client.machineId}";
    pub const OPENFRAME_SECRET_FLAG: &'static str = "--openframe-secret";
    pub(crate) const ENROLL_SECRET_EXTENSION: &'static str = "enroll_secret";

    pub fn new(
        directory_manager: DirectoryManager,
        initial_configuration_service: InitialConfigurationService,
        agent_configuration_service: AgentConfigurationService,
        token_key_free: bool,
    ) -> Self {
        Self {
            directory_manager,
            initial_configuration_service,
            agent_configuration_service,
            token_key_free,
        }
    }

    pub fn process(&self, tool_agent_id: &str, command_args: Vec<String>) -> Result<Vec<String>> {
        let uses = |placeholder: &str| command_args.iter().any(|arg| arg.contains(placeholder));
        let server_url = if uses(Self::SERVER_URL_PLACEHOLDER) {
            format!(
                "https://{}",
                self.initial_configuration_service.get_server_url()?
            )
        } else {
            String::new()
        };
        let token_path = self.build_token_path();
        let machine_id = if uses(Self::MACHINE_ID_PLACEHOLDER) {
            self.agent_configuration_service.get_machine_id()?
        } else {
            String::new()
        };

        let mut args = Vec::with_capacity(command_args.len() + 2);
        let mut rest = command_args.into_iter();
        while let Some(arg) = rest.next() {
            if self.token_key_free && arg == Self::OPENFRAME_SECRET_FLAG {
                rest.next();
                continue;
            }
            // Orbit reads the Fleet enroll secret from a file, so it stays off the command line.
            if arg == "--enroll-secret" {
                if let Some(secret) = rest.next() {
                    args.extend([
                        "--enroll-secret-path".to_string(),
                        self.write_enroll_secret(tool_agent_id, &secret)?,
                        "--disable-keystore".to_string(),
                    ]);
                    continue;
                }
            }
            args.push(arg);
        }

        Ok(args
            .into_iter()
            // Resolve standard placeholders
            .map(|arg| {
                arg.replace(Self::SERVER_URL_PLACEHOLDER, &server_url)
                    .replace(Self::OPENFRAME_SECRET_PLACEHOLDER, shared_token::KEY)
                    .replace(Self::OPENFRAME_TOKEN_PATH_PLACEHOLDER, &token_path)
                    .replace(Self::MACHINE_ID_PLACEHOLDER, &machine_id)
            })
            // Resolve dynamic asset path placeholders
            .map(|arg| self.process_assets_placeholders(&arg, tool_agent_id))
            .collect())
    }

    pub async fn missing_command_asset(&self, tool: &InstalledTool) -> Option<PathBuf> {
        let asset_paths: Vec<PathBuf> = tool
            .tool_agent_id_command_args
            .iter()
            .chain(&tool.run_command_args)
            .flat_map(|arg| ASSETS_PATH_REGEX.captures_iter(arg))
            .map(|caps| self.command_asset_path(&tool.tool_agent_id, &caps[1]))
            .collect();
        for path in asset_paths {
            if !self
                .directory_manager
                .tool_artifact_present(&path, false)
                .await
            {
                return Some(path);
            }
        }
        None
    }

    pub fn enroll_secret_path(&self, tool_agent_id: &str) -> PathBuf {
        self.directory_manager
            .secured_dir()
            .join(format!("{tool_agent_id}.{}", Self::ENROLL_SECRET_EXTENSION))
    }

    fn write_enroll_secret(&self, tool_agent_id: &str, secret: &str) -> Result<String> {
        let path = self.enroll_secret_path(tool_agent_id);
        if std::fs::read(&path).ok().as_deref() != Some(secret.as_bytes()) {
            atomic_write(&path, secret).context("Failed to write the enroll secret file")?;
        }
        Ok(path.to_string_lossy().into_owned())
    }

    fn build_token_path(&self) -> String {
        self.directory_manager
            .secured_dir()
            .join(shared_token::FILE_NAME)
            .to_string_lossy()
            .to_string()
    }

    fn command_asset_path(&self, tool_agent_id: &str, asset_name: &str) -> PathBuf {
        self.directory_manager
            .get_asset_path(tool_agent_id, asset_name, true)
    }

    fn process_assets_placeholders(&self, arg: &str, tool_agent_id: &str) -> String {
        ASSETS_PATH_REGEX
            .replace_all(arg, |caps: &regex::Captures| {
                self.command_asset_path(tool_agent_id, &caps[1])
                    .to_string_lossy()
                    .into_owned()
            })
            .to_string()
    }
}

#[cfg(test)]
#[path = "tool_command_params_resolver_tests.rs"]
mod tests;
