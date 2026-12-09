use super::*;

fn message(request_id: &str) -> OsUpdateInstallMessage {
    OsUpdateInstallMessage {
        request_id: request_id.into(),
        identifiers: vec!["u:1".into()],
        start_before: None,
    }
}

#[test]
fn an_accepted_command_survives_a_restart_until_it_finishes() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("os_update_installs.json");

    let queue = InstallQueue::load(path.clone());
    assert_eq!(
        queue.accept("m", message("r-1"), 10).unwrap(),
        Accepted::New
    );
    assert_eq!(
        queue.accept("m", message("r-2"), 20).unwrap(),
        Accepted::New
    );

    let reloaded = InstallQueue::load(path.clone());
    let next = reloaded.next().unwrap();
    assert_eq!(
        next,
        InstallCommand {
            machine_id: "m".into(),
            request_id: "r-1".into(),
            identifiers: vec!["u:1".into()],
            accepted_at: 10,
            start_before: None,
            restart_asked: false,
        }
    );

    reloaded.finish("r-1").unwrap();
    assert_eq!(InstallQueue::load(path).next().unwrap().request_id, "r-2");
}

#[test]
fn a_repeat_attaches_while_pending_and_is_not_run_again_once_finished() {
    let dir = tempfile::tempdir().unwrap();
    let queue = InstallQueue::load(dir.path().join("q.json"));

    queue.accept("m", message("r-1"), 10).unwrap();
    assert_eq!(
        queue.accept("m", message("r-1"), 11).unwrap(),
        Accepted::AlreadyPending
    );
    queue.finish("r-1").unwrap();
    assert_eq!(
        queue.accept("m", message("r-1"), 12).unwrap(),
        Accepted::AlreadyFinished
    );
    assert!(queue.next().is_none());
}

#[test]
fn only_the_latest_finished_requests_are_remembered() {
    let dir = tempfile::tempdir().unwrap();
    let queue = InstallQueue::load(dir.path().join("q.json"));
    for index in 0..=FINISHED_MEMORY {
        let request_id = format!("r-{index}");
        queue.accept("m", message(&request_id), 1).unwrap();
        queue.finish(&request_id).unwrap();
    }

    assert_eq!(queue.accept("m", message("r-0"), 2).unwrap(), Accepted::New);
    assert_eq!(
        queue.accept("m", message("r-1"), 2).unwrap(),
        Accepted::AlreadyFinished
    );
}

#[test]
fn a_command_that_cannot_be_written_is_not_accepted() {
    let dir = tempfile::tempdir().unwrap();
    let blocker = dir.path().join("not-a-dir");
    std::fs::write(&blocker, b"x").unwrap();
    let queue = InstallQueue::load(blocker.join("q.json"));

    assert!(queue.accept("m", message("r-1"), 1).is_err());
    assert!(queue.next().is_none());
}

#[test]
fn a_restart_asked_for_a_command_is_remembered_across_a_restart() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    let queue = InstallQueue::load(path.clone());
    queue.accept("m", message("r-1"), 1).unwrap();

    queue.mark_restart_asked("r-1").unwrap();

    assert!(InstallQueue::load(path).next().unwrap().restart_asked);
}
