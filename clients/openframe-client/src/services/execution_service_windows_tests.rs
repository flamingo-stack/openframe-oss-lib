use super::*;
use crate::models::{PrivilegeLevel, PrivilegePolicy, ScriptShell};

fn req(shell: ScriptShell, code: &str) -> ExecutionRequest<'_> {
    ExecutionRequest {
        execution_id: "exec-1",
        code,
        shell,
        privilege: PrivilegeLevel::Admin,
        args: &[],
        timeout_secs: 30,
        env_vars: Vec::new(),
        script_id: None,
        schedule_id: None,
        privilege_policy: PrivilegePolicy::default(),
    }
}

fn exited(retcode: u32) -> crate::executor::ExecResult {
    crate::executor::ExecResult {
        stdout: String::new(),
        stderr: String::new(),
        retcode: retcode as i32,
        timed_out: false,
        cancelled: false,
        agent_failure: None,
    }
}

#[test]
fn only_an_elevated_run_refused_by_winget_falls_back_to_the_console_user() {
    let refused = exited(0x8A15_007D);
    assert_eq!(
        fallback_privilege(Privilege::ElevatedUser, &refused),
        Some(Privilege::User)
    );
    assert_eq!(fallback_privilege(Privilege::User, &refused), None);
    assert_eq!(fallback_privilege(Privilege::Agent, &refused), None);
    assert_eq!(
        fallback_privilege(Privilege::ElevatedUser, &exited(0x8A15_0068)),
        None
    );
}

async fn run_recording(
    privilege: Privilege,
    first_retcode: u32,
) -> (Privilege, crate::executor::ExecResult, Vec<Privilege>) {
    let calls = std::sync::Mutex::new(Vec::new());
    let (ran_as, result) = run_with_fallback("exec-1", privilege, |privilege| {
        let first = calls.lock().unwrap().is_empty();
        calls.lock().unwrap().push(privilege);
        let result = if first {
            exited(first_retcode)
        } else {
            crate::executor::ExecResult {
                stderr: "done".to_string(),
                ..exited(0)
            }
        };
        async move { result }
    })
    .await;
    (ran_as, result, calls.into_inner().unwrap())
}

#[tokio::test]
async fn a_refused_elevated_script_runs_again_as_the_user_and_says_so() {
    let (ran_as, result, calls) = run_recording(Privilege::ElevatedUser, 0x8A15_007D).await;

    assert_eq!(calls, vec![Privilege::ElevatedUser, Privilege::User]);
    assert_eq!(ran_as, Privilege::User);
    assert_eq!(result.retcode, 0);
    assert_eq!(
        result.stderr,
        "winget refused the elevated run (exit 0x8A15007D), ran it again as the console user\ndone"
    );
}

#[tokio::test]
async fn a_script_that_was_not_refused_runs_once() {
    let (ran_as, result, calls) = run_recording(Privilege::ElevatedUser, 1).await;

    assert_eq!(calls, vec![Privilege::ElevatedUser]);
    assert_eq!(ran_as, Privilege::ElevatedUser);
    assert_eq!(result.retcode, 1);
}

#[tokio::test]
async fn maps_powershell_execution() {
    let r = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
        .execute(&req(ScriptShell::Powershell, "Write-Output hi"), "m")
        .await;
    assert_eq!(r.exit_code, 0, "stderr: {}", r.stderr);
    assert_eq!(r.stdout.trim_end(), "hi");
    assert!(r.error.is_none());
}

#[tokio::test]
async fn maps_unsupported_shell_to_error() {
    let r = ExecutionService::new(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
        .execute(&req(ScriptShell::Python, "print('x')"), "m")
        .await;
    assert_eq!(r.exit_code, 85);
    assert!(r.error.is_some());
    assert_eq!(r.failure_reason, Some(FailureReason::CouldNotLaunch));
}
