use super::*;
use serde_json::json;

fn read(command: serde_json::Value) -> OsUpdateRestartMessage {
    serde_json::from_value(command).unwrap()
}

#[test]
fn the_backends_command_is_read() {
    let forced = read(json!({
        "delivery": { "type": "OS_UPDATE_RESTART" },
        "requestId": "r-1",
        "mode": "FORCE",
        "countdownSeconds": 300,
        "validUntil": "2026-12-16T18:30:00.123Z",
    }));
    let asked = read(json!({ "requestId": "r-2", "mode": "ASK" }));
    let without_a_mode = read(json!({ "requestId": "r-3" }));
    let newer = read(json!({ "requestId": "r-4", "mode": "TONIGHT" }));

    assert_eq!(
        (forced.mode, forced.countdown_seconds),
        (OsUpdateRestartMode::Force, Some(300))
    );
    assert_eq!(
        forced.valid_until.map(|until| until.to_rfc3339()),
        Some("2026-12-16T18:30:00.123+00:00".to_string())
    );
    assert_eq!(asked.valid_until, None);
    assert_eq!(asked.mode, OsUpdateRestartMode::Ask);
    assert_eq!(without_a_mode.mode, OsUpdateRestartMode::Force);
    assert_eq!(newer.mode, OsUpdateRestartMode::Unknown);
}

#[test]
fn the_prompt_is_asked_on_the_backends_subject() {
    let asked = OsUpdateRestartStatusMessage {
        event_id: "e-1".into(),
        request_id: "r-1".into(),
        machine_id: "m-1".into(),
        at: "2026-12-11T10:00:00.000Z".into(),
        state: OsUpdateRestartState::Asked,
        restart_now: Some(false),
    };

    assert_eq!(
        serde_json::to_value(&asked).unwrap(),
        json!({
            "eventId": "e-1",
            "requestId": "r-1",
            "machineId": "m-1",
            "at": "2026-12-11T10:00:00.000Z",
            "state": "ASKED",
            "restartNow": false,
        })
    );
    assert_eq!(
        os_update_restart_status_subject("m-1"),
        "machine.m-1.os-update.restart-status"
    );
    assert!(crate::models::requires_stream_ack(
        &os_update_restart_status_subject("m-1")
    ));
}
