use crate::models::{InstalledTool, ToolRecordState};
use crate::platform::directories::DirectoryManager;
use crate::utils::fs::{atomic_write, read_json};
use anyhow::{Context, Result};
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::Mutex;

#[derive(Clone)]
pub struct InstalledToolsService {
    file_path: PathBuf,
    writer: Arc<Mutex<()>>,
}

impl InstalledToolsService {
    pub(crate) const FILE_NAME: &'static str = "installed_tools.json";

    pub fn new(directory_manager: DirectoryManager) -> Result<Self> {
        let path = directory_manager.secured_dir().join(Self::FILE_NAME);
        directory_manager
            .ensure_directories()
            .with_context(|| "Failed to ensure secured directory exists")?;
        Ok(Self {
            file_path: path,
            writer: Arc::new(Mutex::new(())),
        })
    }

    pub async fn save(&self, mut tool: InstalledTool) -> Result<()> {
        if tool.state == ToolRecordState::Installed {
            settle_install(&mut tool);
        }
        let _guard = self.writer.lock().await;
        let mut tools = self.get_all().await?;

        if let Some(existing) = tools
            .iter_mut()
            .find(|t| t.tool_agent_id == tool.tool_agent_id)
        {
            *existing = tool;
        } else {
            tools.push(tool);
        }

        self.persist(&tools).await
    }

    pub async fn set_state(&self, tool_agent_id: &str, state: ToolRecordState) -> Result<bool> {
        self.modify(tool_agent_id, |tool| {
            if state == ToolRecordState::Installed {
                settle_install(tool);
            }
            tool.state = state;
        })
        .await
    }

    /// Marks the record Installing with the install message ToolInstallRetryService replays if the install never finishes.
    pub async fn mark_installing(
        &self,
        tool_agent_id: &str,
        pending_install: Option<serde_json::Value>,
    ) -> Result<bool> {
        self.modify(tool_agent_id, |tool| {
            tool.state = ToolRecordState::Installing;
            tool.pending_install = pending_install;
        })
        .await
    }

    /// Marks the record Installing with `message` as a full reinstall, for ToolInstallRetryService to replay.
    pub async fn mark_reinstall(
        &self,
        tool_agent_id: &str,
        mut message: serde_json::Value,
    ) -> Result<bool> {
        if let Some(message) = message.as_object_mut() {
            message.insert("reinstall".to_string(), serde_json::Value::Bool(true));
        }
        self.mark_installing(tool_agent_id, Some(message)).await
    }

    pub async fn clear_pending_install(&self, tool_agent_id: &str) -> Result<bool> {
        self.modify(tool_agent_id, |tool| tool.pending_install = None)
            .await
    }

    pub async fn clear_uninstallation_command(&self, tool_agent_id: &str) -> Result<bool> {
        self.modify(tool_agent_id, |tool| {
            tool.uninstallation_command_args = None
        })
        .await
    }

    async fn modify(
        &self,
        tool_agent_id: &str,
        change: impl FnOnce(&mut InstalledTool),
    ) -> Result<bool> {
        let _guard = self.writer.lock().await;
        let mut tools = self.get_all().await?;
        let Some(existing) = tools.iter_mut().find(|t| t.tool_agent_id == tool_agent_id) else {
            return Ok(false);
        };
        change(existing);
        self.persist(&tools).await?;
        Ok(true)
    }

    pub async fn get_by_tool_agent_id(&self, tool_id: &str) -> Result<Option<InstalledTool>> {
        let tools = self.get_all().await?;
        Ok(tools.into_iter().find(|t| t.tool_agent_id == tool_id))
    }

    pub async fn get_all(&self) -> Result<Vec<InstalledTool>> {
        Ok(read_json(&self.file_path)?.unwrap_or_default())
    }

    /// Delete an installed tool by its tool_agent_id
    pub async fn delete_by_tool_agent_id(&self, tool_agent_id: &str) -> Result<bool> {
        let _guard = self.writer.lock().await;
        let mut tools = self.get_all().await?;
        let initial_len = tools.len();
        tools.retain(|t| t.tool_agent_id != tool_agent_id);

        if tools.len() != initial_len {
            self.persist(&tools).await?;
            Ok(true)
        } else {
            Ok(false)
        }
    }

    async fn persist(&self, tools: &[InstalledTool]) -> Result<()> {
        let json = serde_json::to_string_pretty(tools)
            .context("Failed to serialize installed tools to JSON")?;

        atomic_write(&self.file_path, json)
            .with_context(|| format!("Failed to write tools file: {:?}", self.file_path))
    }
}

/// An Installed record keeps its install message, but never as a reinstall: a later replay must repair, not wipe.
fn settle_install(tool: &mut InstalledTool) {
    if let Some(serde_json::Value::Object(message)) = tool.pending_install.as_mut() {
        message.insert("reinstall".to_string(), serde_json::Value::Bool(false));
    }
}

#[cfg(test)]
#[path = "installed_tools_service_tests.rs"]
mod tests;
