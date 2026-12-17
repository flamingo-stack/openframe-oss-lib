use super::*;
use crate::platform::DmgExtractor;
use crate::services::tool_ops::ToolOps;
use crate::services::{
    InitialConfigurationService, NatsMessagePublisher, ToolConnectionMessagePublisher,
};
use crate::test_support::{connection_manager, status_outbox};

#[tokio::test]
async fn installs_wait_for_a_stopped_tool_to_settle() {
    let dir = tempfile::tempdir().unwrap();
    let directories = DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().join("app"),
        dir.path().join("secured"),
    );
    let config = AgentConfigurationService::new(directories.clone()).unwrap();
    let initial = InitialConfigurationService::new(directories.clone()).unwrap();
    let resolver =
        ToolCommandParamsResolver::new(directories.clone(), initial.clone(), config.clone());
    let installed_tools = InstalledToolsService::new(directories.clone()).unwrap();
    let connections = ToolConnectionService::new(directories.clone()).unwrap();
    let tool_ops = ToolOps::default();
    let publisher = NatsMessagePublisher::new(connection_manager(
        "nats://127.0.0.1:9".into(),
        &directories,
        &config,
    ));
    let service = ToolInstallationService::new(
        GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
        ToolApiClient::new(
            reqwest::Client::new(),
            "http://127.0.0.1:9".into(),
            config.clone(),
        ),
        resolver.clone(),
        ToolUrlParamsResolver::new(initial),
        installed_tools.clone(),
        directories.clone(),
        ToolRunManager::new(
            installed_tools.clone(),
            resolver.clone(),
            ToolKillService::new(),
            tool_ops.clone(),
        ),
        ToolConnectionProcessingManager::new(
            installed_tools,
            resolver,
            ToolConnectionMessagePublisher::new(publisher.clone()),
            config.clone(),
            connections.clone(),
            tool_ops,
        ),
        config,
        InstalledAgentMessagePublisher::new(status_outbox(publisher, &directories).0),
        connections,
    );
    assert!(!service.skip_settle);
}
