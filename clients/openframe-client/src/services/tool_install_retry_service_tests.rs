use std::time::Duration;

use reqwest::StatusCode;
use serde_json::json;
use tempfile::TempDir;

use super::*;
use crate::clients::ToolApiClient;
use crate::models::InstalledTool;
use crate::platform::{DirectoryManager, DmgExtractor};
use crate::services::installed_agent_message_publisher::InstalledAgentMessagePublisher;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::{
    AgentConfigurationService, GithubDownloadService, InitialConfigurationService,
    ToolCommandParamsResolver, ToolConnectionMessagePublisher, ToolConnectionProcessingManager,
    ToolConnectionService, ToolKillService, ToolUrlParamsResolver,
};
use crate::test_support::{connection_manager, mock_server, wait_until, MockServer};

const TOOL: &str = "retry-test-tool";
const PERIOD: Duration = Duration::from_millis(50);

struct Fixture {
    _dir: TempDir,
    directories: DirectoryManager,
    service: ToolInstallRetryService,
    release: MockServer,
}

/// A tool record left Installing with a saved install whose download answers 404; `config` overrides the download config.
async fn fixture(overrides: serde_json::Value) -> Fixture {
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
    let tool_run_manager = ToolRunManager::new(
        installed_tools.clone(),
        resolver.clone(),
        ToolKillService::new(),
        tool_ops.clone(),
    );
    let publisher = NatsMessagePublisher::new(connection_manager(
        "nats://127.0.0.1:9".into(),
        &directories,
        &config,
    ));
    let installation = ToolInstallationService::new(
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
        tool_run_manager.clone(),
        ToolConnectionProcessingManager::new(
            installed_tools.clone(),
            resolver,
            ToolConnectionMessagePublisher::new(publisher.clone()),
            config.clone(),
            connections.clone(),
            tool_ops.clone(),
        ),
        config,
        InstalledAgentMessagePublisher::new(publisher),
        connections,
    );

    let release = mock_server(&[404]).await;
    let mut download = json!({"os": std::env::consts::OS, "fileName": "agent.zip", "agentFileName": "agent", "link": format!("{}/agent.zip", release.url), "installationType": "STANDARD"});
    download
        .as_object_mut()
        .unwrap()
        .extend(overrides.as_object().unwrap().clone());
    let message = json!({
        "toolAgentId": TOOL,
        "toolId": "retry-test-tool-server",
        "toolType": "",
        "version": "1.0.0",
        "reinstall": true,
        "downloadConfigurations": [download],
        "runCommandArgs": [],
    });
    installed_tools
        .save(InstalledTool {
            tool_agent_id: TOOL.into(),
            version: "1.0.0".into(),
            state: ToolRecordState::Installing,
            pending_install: Some(message),
            ..Default::default()
        })
        .await
        .unwrap();

    let service = ToolInstallRetryService::new(
        installation,
        installed_tools,
        tool_ops,
        tool_run_manager.client_update_pending(),
        DeactivationService::new(&directories),
    );
    Fixture {
        _dir: dir,
        directories,
        service,
        release,
    }
}

fn has_pending(directories: &DirectoryManager) -> bool {
    crate::utils::fs::read_json::<Vec<InstalledTool>>(
        &directories.secured_dir().join("installed_tools.json"),
    )
    .unwrap()
    .unwrap()
    .iter()
    .any(|t| t.tool_agent_id == TOOL && t.pending_install.is_some())
}

#[tokio::test]
async fn an_install_left_installing_is_replayed_and_kept_while_it_fails() {
    let f = fixture(json!({})).await;
    tokio::spawn(f.service.clone().retry_loop(PERIOD));

    wait_until(|| f.release.requests().len() >= 2).await;

    assert!(has_pending(&f.directories));
}

#[tokio::test]
async fn an_install_the_os_does_not_support_is_dropped_without_a_download() {
    let f = fixture(json!({"minOsVersion": "999.0"})).await;
    tokio::spawn(f.service.clone().retry_loop(PERIOD));

    wait_until(|| !has_pending(&f.directories)).await;

    assert!(f.release.requests().is_empty());
}

#[tokio::test]
async fn a_saved_install_that_does_not_parse_is_dropped_without_a_download() {
    let f = fixture(json!({})).await;
    f.service
        .installed_tools
        .mark_installing(TOOL, Some(json!({"toolAgentId": 5})))
        .await
        .unwrap();
    tokio::spawn(f.service.clone().retry_loop(PERIOD));

    wait_until(|| !has_pending(&f.directories)).await;

    assert!(f.release.requests().is_empty());
}

// Suspension only exists where self-uninstall is supported.
#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn no_install_is_replayed_while_the_client_is_suspended() {
    let f = fixture(json!({})).await;
    for _ in 0..5 {
        f.service
            .deactivation
            .on_gateway_status(StatusCode::FORBIDDEN)
            .await;
    }
    assert!(f.service.deactivation.is_suspended());
    tokio::spawn(f.service.clone().retry_loop(PERIOD));

    tokio::time::sleep(PERIOD * 10).await;

    assert!(f.release.requests().is_empty());
    assert!(has_pending(&f.directories));
}
