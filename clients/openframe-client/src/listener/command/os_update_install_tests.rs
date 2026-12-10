use super::*;

fn delivery() -> DeliveryRef {
    DeliveryRef {
        delivery_type: "OS_UPDATE_INSTALL".into(),
        target_id: "r-1".into(),
        dispatch_id: "d-1".into(),
        sequence: None,
    }
}

fn command() -> OsUpdateInstallMessage {
    OsUpdateInstallMessage {
        request_id: "r-1".into(),
        identifiers: vec!["u:1".into()],
        start_before: None,
        restart_deadline_seconds: None,
    }
}

#[tokio::test]
async fn a_command_is_done_once_written_down_and_a_repeat_is_done_too() {
    let dir = tempfile::tempdir().unwrap();
    let queue = Arc::new(InstallQueue::load(dir.path().join("q.json")));
    let handler = OsUpdateInstallHandler::new(queue.clone(), ServerClock::default());

    let first = handler.run("m", &delivery(), command(), ()).await;
    let again = handler.run("m", &delivery(), command(), ()).await;

    if cfg!(target_os = "windows") {
        assert_eq!(first, Outcome::Done);
        assert_eq!(again, Outcome::Done);
        assert_eq!(queue.next().unwrap().request_id, "r-1");
        assert_eq!(
            InstallQueue::load(dir.path().join("q.json"))
                .next()
                .unwrap()
                .identifiers,
            ["u:1"]
        );
    } else {
        assert!(matches!(first, Outcome::NotSupported(_)));
        assert!(queue.next().is_none());
    }
}

#[tokio::test]
async fn a_command_that_cannot_be_written_fails_its_delivery() {
    if !cfg!(target_os = "windows") {
        return;
    }
    let dir = tempfile::tempdir().unwrap();
    let blocker = dir.path().join("not-a-dir");
    std::fs::write(&blocker, b"x").unwrap();
    let handler = OsUpdateInstallHandler::new(
        Arc::new(InstallQueue::load(blocker.join("q.json"))),
        ServerClock::default(),
    );

    assert!(matches!(
        handler.run("m", &delivery(), command(), ()).await,
        Outcome::Failed(_)
    ));
}

#[test]
fn the_command_comes_on_the_backends_subject() {
    assert_eq!(
        OsUpdateInstallHandler::subject("m-1"),
        "machine.m-1.os-update-install"
    );
}
