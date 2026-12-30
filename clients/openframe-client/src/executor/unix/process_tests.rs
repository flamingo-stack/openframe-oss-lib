use super::*;
use crate::executor::unix::run_as_user::{configure_preexec, RunAs};

fn sh(script: &str) -> Command {
    let mut cmd = Command::new("/bin/sh");
    cmd.arg("-c").arg(script);
    configure_preexec(&mut cmd, &RunAs::Current).unwrap();
    cmd
}

#[tokio::test]
async fn timeout_yields_98() {
    let r = execute_with_timeout(sh("sleep 5"), 1, ExecutionCancellation::default()).await;
    assert_eq!(r.retcode, 98);
    assert!(r.timed_out);
    assert!(r.stderr.contains("timed out"));
}

#[tokio::test]
async fn instant_exit_zero() {
    let r = execute_with_timeout(sh("exit 0"), 30, ExecutionCancellation::default()).await;
    assert_eq!(r.retcode, 0);
    assert!(!r.timed_out);
}

#[tokio::test]
async fn large_timeout_ok() {
    let r = execute_with_timeout(sh("echo hi"), 999_999, ExecutionCancellation::default()).await;
    assert_eq!(r.retcode, 0);
    assert_eq!(r.stdout, "hi\n");
}

#[tokio::test]
async fn output_capped_and_no_hang() {
    let r = execute_with_timeout(
        sh("yes | head -c 11534336"),
        30,
        ExecutionCancellation::default(),
    )
    .await;
    assert_eq!(r.stdout.len(), crate::executor::output::MAX_OUTPUT_SIZE);
    assert!(!r.timed_out);
}

#[tokio::test]
async fn backgrounded_child_does_not_hang() {
    let started = std::time::Instant::now();
    let r = execute_with_grace(
        sh("sleep 30 & exit 0"),
        30,
        ExecutionCancellation::default(),
        Duration::from_millis(200),
    )
    .await;
    assert_eq!(r.retcode, 0);
    assert!(!r.timed_out);
    assert!(started.elapsed() < Duration::from_secs(5));
}

#[test]
fn a_backgrounded_child_gets_five_seconds_to_close_its_output() {
    assert_eq!(READ_GRACE, Duration::from_secs(5));
}

#[tokio::test]
async fn signal_kill_yields_137() {
    let r = execute_with_timeout(sh("kill -9 $$"), 30, ExecutionCancellation::default()).await;
    assert_eq!(r.retcode, 137);
    assert!(!r.timed_out);
}

#[tokio::test]
async fn signal_term_yields_143() {
    let r = execute_with_timeout(sh("kill -15 $$"), 30, ExecutionCancellation::default()).await;
    assert_eq!(r.retcode, 143);
}

#[tokio::test]
async fn spawn_with_retry_returns_non_etxtbsy_error() {
    let mut cmd = Command::new("/nonexistent/ofcmd-no-such-binary");
    let result = spawn_with_retry(&mut cmd, 5).await;
    assert!(result.is_err());
}

#[test]
fn kill_process_group_zero_is_refused() {
    assert_eq!(
        signal_process_group(0, libc::SIGKILL).unwrap_err().kind(),
        io::ErrorKind::InvalidInput
    );
}

#[tokio::test]
async fn cancellation_stops_a_child_in_a_separate_process_group() {
    let dir = tempfile::tempdir().unwrap();
    let marker = dir.path().join("child");
    let mut cmd = Command::new("/bin/bash");
    cmd.args([
        "-c",
        r#"
        echo 'partial stdout'
        echo 'partial stderr' >&2
        set -m
        /bin/sleep 15 >/dev/null 2>&1 &
        printf '%s %s\n' "$$" "$!" > "$1"
        wait "$!"
        "#,
        "bash",
    ])
    .arg(&marker);
    configure_preexec(&mut cmd, &RunAs::Current).unwrap();
    let (cancel, requested) = tokio::sync::watch::channel(false);
    let run = tokio::spawn(execute_with_grace(
        cmd,
        10,
        ExecutionCancellation::new(requested),
        Duration::from_secs(2),
    ));

    let (root, child) = timeout(Duration::from_secs(3), async {
        loop {
            if let Ok(pids) = std::fs::read_to_string(&marker) {
                if let Some((root, child)) = pids.trim().split_once(' ') {
                    if let (Ok(root), Ok(child)) = (root.parse::<i32>(), child.parse::<i32>()) {
                        break (root, child);
                    }
                }
            }
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("script did not report both processes");
    let root_group = unsafe { libc::getpgid(root) };
    let child_group = unsafe { libc::getpgid(child) };
    let pid = sysinfo::Pid::from_u32(child as u32);
    let mut system = sysinfo::System::new();
    system.refresh_process(pid);
    let started = system.process(pid).map(sysinfo::Process::start_time);
    let _ = cancel.send(true);

    let result = run.await;
    let mut child_is_alive = || {
        system.refresh_process(pid)
            && system.process(pid).is_some_and(|process| {
                started == Some(process.start_time())
                    && !matches!(
                        process.status(),
                        sysinfo::ProcessStatus::Zombie | sysinfo::ProcessStatus::Dead
                    )
            })
    };
    // A killed child can still be listed for a moment.
    let deadline = std::time::Instant::now() + Duration::from_secs(2);
    while child_is_alive() && std::time::Instant::now() < deadline {
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    let survived = child_is_alive();
    if survived {
        // Clean up this fixture's child even if the cancellation assertion fails.
        unsafe { libc::kill(child, libc::SIGKILL) };
    }

    assert_eq!(root_group, root);
    assert_eq!(child_group, child);
    assert_ne!(root, child);
    assert!(
        started.is_some(),
        "the fixture child was not observed alive"
    );
    let result = result.unwrap();
    assert!(result.cancelled, "{}", result.stderr);
    assert_eq!(result.stdout, "partial stdout\n");
    // On macOS bash sometimes adds its own "child setpgid" warning after `set -m`.
    assert!(
        result.stderr.starts_with("partial stderr\n"),
        "{}",
        result.stderr
    );
    assert!(
        !survived,
        "the separate process group survived cancellation"
    );
}

#[tokio::test]
async fn cancellation_is_not_confirmed_while_a_detached_process_holds_the_output() {
    let dir = tempfile::tempdir().unwrap();
    let marker = dir.path().join("detached");
    let ready = dir.path().join("ready");
    // Perl because macOS has no setsid(1). `ready` appears once the parent subshell is gone.
    let mut cmd = sh(r#"
        echo 'partial stdout'
        (perl -MPOSIX=setsid -e 'setsid(); open F, ">", shift; print F $$; close F; exec "sleep", "30"' "$MARKER" &)
        while [ ! -s "$MARKER" ]; do sleep 0.05; done
        touch "$READY"
        sleep 30
        "#);
    cmd.env("MARKER", &marker).env("READY", &ready);
    let (cancel, requested) = tokio::sync::watch::channel(false);
    let run = tokio::spawn(execute_with_grace(
        cmd,
        20,
        ExecutionCancellation::new(requested),
        Duration::from_secs(1),
    ));
    timeout(Duration::from_secs(10), async {
        while !ready.exists() {
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("the script did not detach its process");
    let detached: i32 = std::fs::read_to_string(&marker).unwrap().parse().unwrap();
    let _ = cancel.send(true);

    let result = run.await;
    let survived = unsafe { libc::kill(detached, libc::SIGKILL) } == 0;

    assert!(survived, "the fixture process did not outlive the script");
    let result = result.unwrap();
    assert!(!result.cancelled);
    assert_eq!(
        result.agent_failure,
        Some(crate::executor::AgentFailure::LostProcess)
    );
    assert_eq!(result.stdout, "partial stdout\n");
    assert!(
        result.stderr.contains("output streams did not close"),
        "{}",
        result.stderr
    );
}
