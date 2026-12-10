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
    }));
    let asked = read(json!({ "requestId": "r-2", "mode": "ASK" }));
    let without_a_mode = read(json!({ "requestId": "r-3" }));
    let newer = read(json!({ "requestId": "r-4", "mode": "TONIGHT" }));

    assert_eq!(
        (forced.mode, forced.countdown_seconds),
        (OsUpdateRestartMode::Force, Some(300))
    );
    assert_eq!(asked.mode, OsUpdateRestartMode::Ask);
    assert_eq!(without_a_mode.mode, OsUpdateRestartMode::Force);
    assert_eq!(newer.mode, OsUpdateRestartMode::Unknown);
}
