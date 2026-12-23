use super::*;

fn message(request_id: &str) -> OsUpdateInstallMessage {
    OsUpdateInstallMessage {
        request_id: request_id.into(),
        identifiers: vec!["u:1".into()],
        start_before: None,
        restart_deadline_seconds: None,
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
            may_restart: false,
            started: false,
        }
    );

    reloaded.finish("r-1", None, None).unwrap();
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
    queue.finish("r-1", None, None).unwrap();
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
        queue.finish(&request_id, None, None).unwrap();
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
fn a_start_and_the_restarts_are_remembered_across_a_restart() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    let queue = InstallQueue::load(path.clone());
    let at = |secs| DateTime::from_timestamp(secs, 0);
    for request_id in ["r-1", "r-2"] {
        queue.accept("m", message(request_id), 1).unwrap();
    }

    queue.mark_started("r-2").unwrap();
    queue.finish("r-1", at(500), None).unwrap();

    let reloaded = InstallQueue::load(path);
    assert!(reloaded.next().unwrap().started);
    assert_eq!(reloaded.restarts().owed_until, at(500));
    reloaded.finish("r-2", None, None).unwrap();
    assert_eq!(reloaded.restarts().owed_until, at(500), "still owed");
}

#[test]
fn a_file_of_an_agent_that_did_not_count_restarts_keeps_its_command_and_owed_restart() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    let written = serde_json::json!({
        "pending": [{
            "machine_id": "m",
            "request_id": "r-1",
            "identifiers": ["u-1"],
            "accepted_at": 1
        }],
        "restarts": {
            "owed_until": "2026-12-21T12:00:00Z",
            "last": "2026-12-20T12:00:00Z"
        }
    });
    std::fs::write(&path, written.to_string()).unwrap();

    let queue = InstallQueue::load(path);

    assert_eq!(queue.next().unwrap().request_id, "r-1");
    let restarts = queue.restarts();
    assert_eq!(
        restarts.owed_until,
        Some("2026-12-21T12:00:00Z".parse().unwrap())
    );
    assert_eq!(restarts.in_a_row, 0);
}

#[test]
fn the_window_of_the_newest_command_bounds_an_owed_restart() {
    let dir = tempfile::tempdir().unwrap();
    let queue = InstallQueue::load(dir.path().join("q.json"));
    let at = |secs| DateTime::from_timestamp(secs, 0);

    for until in [500, 300, 700] {
        queue.finish("r", at(until), None).unwrap();
        assert_eq!(queue.restarts().owed_until, at(until));
    }
}

#[test]
fn a_file_that_cannot_be_read_is_not_written_over() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    // Reading a directory fails with something other than "not found".
    std::fs::create_dir(&path).unwrap();
    let queue = InstallQueue::load(path.clone());

    assert!(queue.accept("m", message("r-1"), 1).is_err());
    assert!(queue.next().is_none());

    std::fs::remove_dir(&path).unwrap();
    assert_eq!(queue.accept("m", message("r-1"), 1).unwrap(), Accepted::New);
}

#[cfg(windows)]
#[test]
fn a_file_another_process_held_at_the_start_keeps_its_commands() {
    use std::os::windows::fs::OpenOptionsExt;

    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    InstallQueue::load(path.clone())
        .accept("m", message("r-1"), 1)
        .unwrap();
    let held = std::fs::OpenOptions::new()
        .read(true)
        .share_mode(0)
        .open(&path)
        .unwrap();
    let queue = InstallQueue::load(path);
    assert!(queue.is_unread());
    assert!(queue.next().is_none());

    drop(held);
    queue.accept("m", message("r-2"), 1).unwrap();

    assert_eq!(queue.next().unwrap().request_id, "r-1");
}

#[test]
fn only_a_new_restart_takes_the_place_of_a_prompt_and_it_is_kept_across_a_restart() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    let queue = InstallQueue::load(path.clone());
    let prompt = |request_id: &str| Prompt {
        machine_id: "m".into(),
        request_id: request_id.into(),
        event_id: None,
        sent: false,
        seen_at: None,
    };
    let left = |request_id: &str, asks| {
        queue.accept("m", message(request_id), 1).unwrap();
        queue.finish(request_id, None, asks).unwrap();
        let prompt = InstallQueue::load(path.clone()).prompt();
        prompt.map(|prompt| prompt.request_id)
    };

    let still = |request_id| Some(Asks::Still(prompt(request_id)));
    assert_eq!(left("r-1", still("r-1")).as_deref(), Some("r-1"));
    assert_eq!(left("r-2", still("r-2")).as_deref(), Some("r-1"));
    let anew = Some(Asks::Anew(prompt("r-3")));
    assert_eq!(left("r-3", anew).as_deref(), Some("r-3"));
    assert_eq!(left("r-4", None).as_deref(), Some("r-3"));
}

#[test]
fn the_agent_restarts_for_a_hang_once_a_day() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("q.json");
    let now = Utc::now();

    assert!(InstallQueue::load(path.clone()).take_hang_restart(now));
    let queue = InstallQueue::load(path);
    assert!(!queue.take_hang_restart(now + TimeDelta::hours(23)));
    assert!(
        !queue.take_hang_restart(now - TimeDelta::hours(1)),
        "the clock was set back"
    );
    assert!(queue.take_hang_restart(now + TimeDelta::hours(24)));
}

#[test]
fn the_agent_does_not_restart_for_a_hang_it_cannot_write_down() {
    let dir = tempfile::tempdir().unwrap();
    let blocker = dir.path().join("not-a-dir");
    std::fs::write(&blocker, b"x").unwrap();

    assert!(!InstallQueue::load(blocker.join("q.json")).take_hang_restart(Utc::now()));
}
