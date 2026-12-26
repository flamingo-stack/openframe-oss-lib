use super::*;
use crate::models::{PrivilegeLevel, PrivilegePolicy, ScriptShell};

fn req(code: &str) -> ExecutionRequest<'_> {
    ExecutionRequest {
        execution_id: "exec-1",
        code,
        shell: ScriptShell::Bash,
        privilege: PrivilegeLevel::Admin,
        args: &[],
        timeout_secs: 30,
        env_vars: Vec::new(),
        script_id: None,
        schedule_id: None,
        privilege_policy: PrivilegePolicy::default(),
    }
}

#[test]
fn cancellation_is_latched_only_for_a_matching_in_flight_execution() {
    let service = ExecutionService::default();
    assert!(!service.cancel("first"));

    let first = service.register_cancellable("first").unwrap();
    let second = service.register_cancellable("second").unwrap();
    assert!(service.register_cancellable("first").is_none());
    assert!(!first.cancellation.is_cancelled());

    assert!(service.cancel("first"));
    assert!(!service.cancel("first"));
    assert!(first.cancellation.is_cancelled());
    assert!(!second.cancellation.is_cancelled());

    drop(first);
    assert!(!service.cancel("first"));
    assert!(!service
        .register_cancellable("first")
        .unwrap()
        .cancellation
        .is_cancelled());
}

#[tokio::test]
async fn maps_successful_execution() {
    let r = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
        .execute(&req("#!/bin/sh\necho hi\n"), "machine-1")
        .await;
    assert_eq!(r.execution_id, "exec-1");
    assert_eq!(r.machine_id, "machine-1");
    assert_eq!(r.stdout, "hi\n");
    assert_eq!(r.exit_code, 0);
    assert!(!r.timed_out);
    assert!(r.error.is_none());
    assert_eq!(r.failure_reason, None);
}

#[tokio::test]
async fn maps_timeout() {
    let mut r = req("#!/bin/sh\nsleep 5\n");
    r.timeout_secs = 1;
    let r = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
        .execute(&r, "m")
        .await;
    assert_eq!(r.exit_code, 98);
    assert!(r.timed_out);
    assert_eq!(r.failure_reason, Some(FailureReason::AgentTimedOut));
}

#[tokio::test]
async fn maps_spawn_failure_to_error() {
    let r = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
        .execute(&req("#!/nonexistent/ofcmd-bad\necho hi\n"), "m")
        .await;
    assert_eq!(r.exit_code, 85);
    assert!(r.error.is_some());
    assert!(!r.timed_out);
    assert_eq!(r.failure_reason, Some(FailureReason::CouldNotLaunch));
}

#[tokio::test]
async fn a_script_own_exit_code_is_not_a_failure_reason() {
    for code in [1, 85, 98] {
        let script = format!("#!/bin/sh\necho boom >&2\nexit {code}\n");
        let r = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
            .execute(&req(&script), "m")
            .await;
        assert_eq!(r.exit_code, code);
        assert_eq!(r.stderr, "boom\n");
        assert!(!r.timed_out, "exit {code}");
        assert!(r.error.is_none(), "exit {code}");
        assert_eq!(r.failure_reason, None, "exit {code}");
    }
}

#[tokio::test]
async fn a_script_counts_as_running_until_it_finishes() {
    let service = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]));
    let running = service.running_scripts();
    assert!(!running.any());

    let dir = tempfile::tempdir().unwrap();
    let go = dir.path().join("go");
    let code = format!(
        "#!/bin/sh\nuntil [ -e '{}' ]; do sleep 0.01; done\n",
        go.display()
    );
    let script = tokio::spawn({
        let service = service.clone();
        async move { service.execute(&req(&code), "m").await }
    });
    tokio::time::timeout(std::time::Duration::from_secs(10), async {
        while !running.any() {
            tokio::task::yield_now().await;
        }
    })
    .await
    .expect("the script never started");
    tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    assert!(!script.is_finished() && running.any());

    std::fs::write(&go, "").unwrap();
    let result = script.await.unwrap();
    assert_eq!(result.exit_code, 0);
    assert!(!running.any());
}

#[test]
fn each_agent_failure_goes_out_as_its_reason() {
    use crate::executor::{AgentFailure, ExecResult};

    let result = |timed_out, agent_failure| ExecResult {
        stdout: String::new(),
        stderr: String::new(),
        retcode: 85,
        timed_out,
        cancelled: false,
        agent_failure,
    };
    for (timed_out, agent_failure, expected) in [
        (false, None, None),
        (true, None, Some(FailureReason::AgentTimedOut)),
        (
            false,
            Some(AgentFailure::NoUserSession),
            Some(FailureReason::NoUserSession),
        ),
        (
            false,
            Some(AgentFailure::CouldNotLaunch),
            Some(FailureReason::CouldNotLaunch),
        ),
        (
            false,
            Some(AgentFailure::LostProcess),
            Some(FailureReason::CouldNotLaunch),
        ),
    ] {
        assert_eq!(
            failure_reason(&result(timed_out, agent_failure)),
            expected,
            "{agent_failure:?} timed_out={timed_out}"
        );
    }
}

#[tokio::test]
async fn with_the_flag_off_a_result_has_the_shape_it_had_before_failure_reasons() {
    let off = ExecutionService::new(&FeatureFlags::default());

    let mut slow = req("#!/bin/sh\nsleep 5\n");
    slow.timeout_secs = 1;
    let timed_out = off.execute(&slow, "m").await;
    assert!(timed_out.timed_out);
    assert_eq!(timed_out.failure_reason, None);
    assert!(timed_out.error.is_none());

    let launch = off
        .execute(&req("#!/nonexistent/ofcmd-bad\necho hi\n"), "m")
        .await;
    assert_eq!(launch.exit_code, 85);
    assert_eq!(launch.failure_reason, None);
    assert_eq!(launch.error.as_deref(), Some(launch.stderr.as_str()));

    let own_85 = off
        .execute(&req("#!/bin/sh\necho boom >&2\nexit 85\n"), "m")
        .await;
    assert_eq!(own_85.failure_reason, None);
    assert_eq!(own_85.error.as_deref(), Some("boom\n"));
}
