use tokio::time::{timeout, Duration};

use super::*;

async fn scan(report: &Arc<Notify>, patching: bool) -> Outcome {
    let handler = OsUpdateScanHandler::new(report.clone(), patching);
    let delivery = DeliveryRef {
        delivery_type: "OS_UPDATE_SCAN".into(),
        target_id: "r-1".into(),
        dispatch_id: "d-1".into(),
        sequence: None,
    };
    let command = serde_json::from_str(r#"{"requestId": "r-1"}"#).unwrap();

    handler.run("m", &delivery, command, ()).await
}

#[tokio::test]
async fn a_scan_wakes_the_report() {
    let report = Arc::new(Notify::new());

    let outcome = scan(&report, true).await;

    let woken = timeout(Duration::from_millis(50), report.notified()).await;
    if cfg!(target_os = "windows") {
        assert_eq!(outcome, Outcome::Done);
        assert!(woken.is_ok());
    } else {
        assert!(matches!(outcome, Outcome::NotSupported(_)));
        assert!(woken.is_err());
    }
}

#[tokio::test]
async fn an_agent_that_does_not_patch_answers_and_does_not_scan() {
    let report = Arc::new(Notify::new());

    let outcome = scan(&report, false).await;

    assert!(matches!(outcome, Outcome::NotSupported(_)));
    let woken = timeout(Duration::from_millis(50), report.notified()).await;
    assert!(woken.is_err());
}

#[test]
fn the_command_comes_on_the_backends_subject() {
    assert_eq!(
        OsUpdateScanHandler::subject("m-1"),
        "machine.m-1.os-update-scan"
    );
}
