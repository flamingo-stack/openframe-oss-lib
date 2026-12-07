use super::*;

fn settings() -> ChatSettings {
    ChatSettings {
        token: "device-token".to_string(),
        server_url: "https://acme.openframe.ai".to_string(),
        machine_id: "machine-1".to_string(),
    }
}

#[test]
fn chat_settings_keep_their_wire_shape() {
    assert_eq!(
        serde_json::to_string(&settings()).unwrap(),
        r#"{"token":"device-token","serverUrl":"https://acme.openframe.ai","machineId":"machine-1"}"#
    );
}

#[test]
fn chat_settings_from_a_newer_agent_still_parse() {
    let parsed: ChatSettings = serde_json::from_str(
        r#"{"token":"device-token","serverUrl":"https://acme.openframe.ai","machineId":"machine-1","added":1}"#,
    )
    .unwrap();
    assert_eq!(parsed, settings());
}

#[test]
fn debug_output_hides_the_token() {
    assert!(!format!("{:?}", settings()).contains("device-token"));
}
