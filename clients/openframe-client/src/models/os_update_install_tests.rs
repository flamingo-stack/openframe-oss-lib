use serde_json::json;

use super::*;

#[test]
fn the_command_reads_as_the_backend_sends_it() {
    let message: OsUpdateInstallMessage = serde_json::from_value(json!({
        "delivery": {"type": "OS_UPDATE_INSTALL", "targetId": "r-1", "dispatchId": "d-1"},
        "requestId": "r-1",
        "identifiers": ["2071c0f7-f5d7-42b2-a704-1dd0f4ff4582:200"],
        "startBefore": "2026-12-10T01:00:00Z",
        "restartDeadlineSeconds": 604800,
        "issuedAt": "2026-12-09T22:30:00.123Z",
    }))
    .unwrap();

    assert_eq!(message.request_id, "r-1");
    assert_eq!(
        message.identifiers,
        ["2071c0f7-f5d7-42b2-a704-1dd0f4ff4582:200"]
    );
    assert_eq!(
        message.start_before.unwrap().to_rfc3339(),
        "2026-12-10T01:00:00+00:00"
    );

    let now: OsUpdateInstallMessage =
        serde_json::from_value(json!({"requestId": "r-2", "identifiers": []})).unwrap();
    assert_eq!(message.restart_deadline_seconds, Some(604_800));
    assert_eq!(
        (now.start_before, now.restart_deadline_seconds),
        (None, None)
    );
}

#[test]
fn a_result_goes_out_in_the_backends_shape() {
    let failed = OsUpdateInstallResultMessage {
        request_id: "r-1".into(),
        identifier: "u:1".into(),
        outcome: OsUpdateInstallOutcome::Failed,
        error_code: Some("0x80070002".into()),
    };
    let installed = OsUpdateInstallResultMessage {
        outcome: OsUpdateInstallOutcome::RestartPending,
        error_code: None,
        ..failed.clone()
    };

    assert_eq!(
        serde_json::to_value(&failed).unwrap(),
        json!({"requestId": "r-1", "identifier": "u:1", "outcome": "FAILED", "errorCode": "0x80070002"})
    );
    assert_eq!(
        serde_json::to_value(&installed).unwrap(),
        json!({"requestId": "r-1", "identifier": "u:1", "outcome": "RESTART_PENDING"})
    );
    assert_eq!(
        serde_json::to_value(OsUpdateInstallOutcome::NotStarted).unwrap(),
        json!("NOT_STARTED")
    );
    assert_eq!(
        os_update_install_result_subject("m-1"),
        "machine.m-1.os-update.install-result"
    );
    assert!(
        crate::models::execution::requires_stream_ack(&os_update_install_result_subject("m-1")),
        "the outbox keeps it until the stream has it"
    );
}
