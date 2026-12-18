use super::*;
use crate::models::ToolInstallationMessage;

#[test]
fn an_update_moves_the_kept_install_message_to_the_new_version() {
    let mut kept = Some(serde_json::json!({
        "toolAgentId": "meshcentral-agent",
        "toolId": "mesh",
        "toolType": "MESHCENTRAL",
        "version": "1.0.0",
        "reinstall": false,
        "runCommandArgs": [],
        "downloadConfigurations": [],
        "unknownField": "kept"
    }));
    let update: ToolAgentUpdateMessage = serde_json::from_value(serde_json::json!({
        "toolAgentId": "meshcentral-agent",
        "version": "2.0.0",
        "downloadConfigurations": [{
            "os": "any",
            "fileName": "agent-2.0.0.zip",
            "targetFileName": "agent",
            "link": "https://example.invalid/agent-2.0.0.zip"
        }]
    }))
    .unwrap();

    refresh_install(&mut kept, &update);

    let kept = kept.unwrap();
    assert_eq!(kept["unknownField"], "kept");
    let install: ToolInstallationMessage = serde_json::from_value(kept).unwrap();
    assert_eq!(install.version, "2.0.0");
    assert_eq!(
        install.download_configurations[0].file_name,
        "agent-2.0.0.zip"
    );
}

#[cfg(target_os = "windows")]
#[tokio::test]
async fn an_update_of_a_service_that_no_longer_exists_queues_a_full_reinstall() {
    use crate::platform::DmgExtractor;
    use crate::services::nats_message_publisher::NatsMessagePublisher;
    use crate::services::{InitialConfigurationService, ToolOps};
    use crate::test_support::{connection_manager, directories, status_outbox};

    let dir = tempfile::tempdir().unwrap();
    let directories = directories(&dir);
    let installed = InstalledToolsService::new(directories.clone()).unwrap();
    let config = AgentConfigurationService::new(directories.clone()).unwrap();
    let resolver = ToolCommandParamsResolver::new(
        directories.clone(),
        InitialConfigurationService::new(directories.clone()).unwrap(),
        config.clone(),
        false,
    );
    let publisher = NatsMessagePublisher::new(connection_manager(
        "nats://127.0.0.1:9".into(),
        &directories,
        &config,
    ));
    let service = ToolAgentUpdateService::new(
        GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
        installed.clone(),
        ToolKillService::new(),
        ToolRunManager::new(
            installed.clone(),
            resolver.clone(),
            ToolKillService::new(),
            ToolOps::default(),
        ),
        directories.clone(),
        config,
        InstalledAgentMessagePublisher::new(status_outbox(publisher, &directories).0),
        resolver,
    );
    installed
        .save(InstalledTool {
            tool_agent_id: "meshcentral-agent".into(),
            version: "1.0.0".into(),
            installation: Installation::Service {
                service_name: format!("OpenFrameTestGone{}", std::process::id()),
                executable_path: None,
            },
            state: ToolRecordState::Installed,
            pending_install: Some(
                serde_json::json!({"toolAgentId": "meshcentral-agent", "version": "1.0.0"}),
            ),
            ..Default::default()
        })
        .await
        .unwrap();
    let update: ToolAgentUpdateMessage = serde_json::from_value(serde_json::json!({
        "toolAgentId": "meshcentral-agent",
        "version": "2.0.0",
        "downloadConfigurations": []
    }))
    .unwrap();

    service.process_update(update).await.unwrap();

    let tool = installed
        .get_by_tool_agent_id("meshcentral-agent")
        .await
        .unwrap()
        .unwrap();
    assert_eq!(tool.state, ToolRecordState::Installing);
    let install = tool.pending_install.unwrap();
    assert_eq!(install["reinstall"], true);
    assert_eq!(install["version"], "2.0.0");
}
