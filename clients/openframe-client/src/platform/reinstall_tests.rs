use super::undo_update;
use crate::platform::binary_swap::beside;
use std::fs;

#[test]
fn a_stopped_update_gives_the_binary_from_before_back() {
    let dir = tempfile::tempdir().unwrap();
    let target = dir.path().join("openframe-client");
    fs::write(&target, "half an update").unwrap();
    fs::write(beside(&target, ".prev"), "old").unwrap();
    for _ in 0..2 {
        undo_update(&target).unwrap();
        assert_eq!(fs::read_to_string(&target).unwrap(), "old");
    }
}

#[cfg(target_os = "macos")]
#[tokio::test]
async fn the_new_binary_has_to_run_a_second_time() {
    let dir = tempfile::tempdir().unwrap();
    for (second_run, passes) in [("", true), ("[ -e \"$0.ran\" ] && exit 1", false)] {
        let binary = dir.path().join(format!("openframe-client-{passes}"));
        let script =
            format!("#!/bin/sh\n{second_run}\ntouch \"$0.ran\"\necho openframe-client 1.0.0\n");
        fs::write(&binary, script).unwrap();

        let checked = super::check_new_binary(&binary, std::time::Duration::ZERO).await;

        assert_eq!(checked.is_ok(), passes, "{checked:?}");
    }
}
