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
