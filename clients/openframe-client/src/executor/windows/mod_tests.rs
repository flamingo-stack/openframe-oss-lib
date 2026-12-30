use super::*;

const FINISHES: u32 = 120;

fn exited(retcode: u32, timed_out: bool) -> ExecResult {
    ExecResult {
        stdout: String::new(),
        stderr: String::new(),
        retcode: retcode as i32,
        timed_out,
        cancelled: false,
        agent_failure: None,
    }
}

#[test]
fn only_winget_refusing_the_admin_context_counts_as_refused() {
    assert!(refused_from_admin_context(&exited(0x8A15_007D, false)));
    for retcode in [0, 1, 85, 0x8A15_0068, 0x8A15_002B] {
        assert!(
            !refused_from_admin_context(&exited(retcode, false)),
            "0x{retcode:08X}"
        );
    }
}

#[test]
fn a_timed_out_run_is_not_a_refusal() {
    assert!(!refused_from_admin_context(&exited(0x8A15_007D, true)));
}

#[test]
fn resolves_powershell() {
    let i = resolve_interpreter("powershell").unwrap();
    assert!(
        i.exe.to_lowercase().ends_with("powershell.exe"),
        "exe was {:?}",
        i.exe
    );
    assert_eq!(i.ext, "ps1");
    assert_eq!(i.flags.last(), Some(&"-File"));
}

#[test]
fn resolves_cmd() {
    let i = resolve_interpreter("cmd").unwrap();
    assert!(
        i.exe.to_lowercase().ends_with("cmd.exe"),
        "exe was {:?}",
        i.exe
    );
    assert_eq!(i.ext, "bat");
}

#[test]
fn resolves_exe_to_absolute_system32() {
    let ps = resolve_interpreter("powershell").unwrap().exe;
    assert!(
        std::path::Path::new(&ps).is_absolute(),
        "expected absolute powershell path, got {ps:?}"
    );
}

#[test]
fn rejects_unknown_shell() {
    assert!(resolve_interpreter("bash").is_none());
    assert!(resolve_interpreter("").is_none());
}

#[tokio::test]
async fn unknown_shell_is_85() {
    let r = execute_script(ScriptParams {
        code: "echo hi",
        shell: "bash",
        args: &[],
        timeout_secs: FINISHES,
        privilege: crate::executor::Privilege::Agent,
        env_vars: &[],
    })
    .await;
    assert_eq!(r.retcode, 85);
    assert!(r.stderr.contains("unsupported shell"));
    assert_eq!(
        r.agent_failure,
        Some(crate::executor::AgentFailure::CouldNotLaunch)
    );
}

async fn run(shell: &str, code: &str, args: &[String], env: &[String], timeout: u32) -> ExecResult {
    execute_script(ScriptParams {
        code,
        shell,
        args,
        timeout_secs: timeout,
        privilege: crate::executor::Privilege::Agent,
        env_vars: env,
    })
    .await
}

#[tokio::test]
async fn powershell_happy_path() {
    let r = run("powershell", "Write-Output hi", &[], &[], FINISHES).await;
    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);
    assert_eq!(r.stdout.trim_end(), "hi");
    assert!(!r.timed_out);
}

#[tokio::test]
async fn powershell_preserves_unicode_script_literals() {
    assert_powershell_unicode("").await;
}

#[tokio::test]
async fn powershell_preserves_unicode_with_existing_boms() {
    assert_powershell_unicode("\u{feff}\u{feff}").await;
}

async fn assert_powershell_unicode(prefix: &str) {
    let code = format!(
        "{prefix}$text = '—Привет café'\n\
         $actual = ($text.ToCharArray() | ForEach-Object {{ [int]$_ }}) -join ','\n\
         if ($actual -ne '8212,1055,1088,1080,1074,1077,1090,32,99,97,102,233') {{ throw 'Unicode script literal corrupted' }}\n\
         Write-Output 'UNICODE_OK'"
    );

    let r = run("powershell", &code, &[], &[], FINISHES).await;

    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);
    assert_eq!(r.stdout.trim_end(), "UNICODE_OK");
    assert!(!r.timed_out);
}

#[tokio::test]
async fn cmd_happy_path() {
    let r = run("cmd", "@echo hi", &[], &[], FINISHES).await;
    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);
    assert!(r.stdout.contains("hi"), "stdout: {:?}", r.stdout);
    assert!(!r.timed_out);
}

#[tokio::test]
async fn cmd_exit_code() {
    let r = run("cmd", "@exit /b 42", &[], &[], FINISHES).await;
    assert_eq!(r.retcode, 42);
}

#[tokio::test]
async fn powershell_exit_code() {
    let r = run("powershell", "exit 42", &[], &[], FINISHES).await;
    assert_eq!(
        r.retcode, 42,
        "stdout: {:?} stderr: {:?}",
        r.stdout, r.stderr
    );
}

#[tokio::test]
async fn powershell_stderr_captured() {
    let r = run(
        "powershell",
        "[Console]::Error.WriteLine('boom')",
        &[],
        &[],
        FINISHES,
    )
    .await;
    assert!(r.stderr.contains("boom"), "stderr: {:?}", r.stderr);
}

#[tokio::test]
async fn powershell_timeout_is_98() {
    let r = run("powershell", "Start-Sleep -Seconds 60", &[], &[], 2).await;
    assert_eq!(r.retcode, 98);
    assert!(r.timed_out);
}

#[tokio::test]
async fn powershell_passes_args() {
    let args = vec!["alpha".to_string(), "beta".to_string()];
    let r = run(
        "powershell",
        "Write-Output \"$($args[0]) $($args[1])\"",
        &args,
        &[],
        FINISHES,
    )
    .await;
    assert_eq!(r.stdout.trim_end(), "alpha beta", "stderr: {}", r.stderr);
}

#[tokio::test]
async fn powershell_applies_env_vars() {
    let env = vec!["FOO=bar".to_string()];
    let r = run("powershell", "Write-Output $env:FOO", &[], &env, FINISHES).await;
    assert_eq!(r.stdout.trim_end(), "bar", "stderr: {}", r.stderr);
}

#[tokio::test]
async fn cmd_applies_env_vars() {
    let env = vec!["FOO=bar".to_string()];
    let r = run("cmd", "@echo %FOO%", &[], &env, FINISHES).await;
    assert_eq!(r.stdout.trim_end(), "bar", "stderr: {}", r.stderr);
}

#[tokio::test]
async fn env_value_with_equals() {
    let env = vec!["K=a=b".to_string()];
    let r = run("powershell", "Write-Output $env:K", &[], &env, FINISHES).await;
    assert_eq!(r.stdout.trim_end(), "a=b", "stderr: {}", r.stderr);
}

#[tokio::test]
async fn empty_code_runs_ok() {
    let r = run("powershell", "", &[], &[], FINISHES).await;
    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);
}

#[tokio::test]
#[ignore = "spawns real child processes; run explicitly with --ignored"]
async fn timeout_tree_kills_grandchild() {
    let marker = std::env::temp_dir().join(format!(
        "ofcmd_heartbeat_{}.txt",
        uuid::Uuid::new_v4().simple()
    ));
    let marker_ps = marker.to_string_lossy().replace('\'', "''");
    let code = format!(
        "$gc = '$m = ''{m}''; while ($true) {{ Set-Content -Path $m -Value ([DateTime]::UtcNow.Ticks); Start-Sleep -Milliseconds 200 }}'\n\
             Start-Process powershell -WindowStyle Hidden -ArgumentList '-NoProfile','-Command',$gc\n\
             Start-Sleep -Seconds 120\n",
        m = marker_ps
    );

    let r = run("powershell", &code, &[], &[], 3).await;
    assert_eq!(r.retcode, 98, "expected timeout; stderr: {}", r.stderr);
    assert!(r.timed_out);

    let mut waited = 0;
    while !marker.exists() && waited < 5000 {
        tokio::time::sleep(std::time::Duration::from_millis(100)).await;
        waited += 100;
    }
    assert!(marker.exists(), "grandchild never wrote heartbeat marker");

    let first = std::fs::read_to_string(&marker).unwrap_or_default();
    tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
    let second = std::fs::read_to_string(&marker).unwrap_or_default();
    let _ = std::fs::remove_file(&marker);

    assert_eq!(
        first, second,
        "heartbeat still advancing after timeout — grandchild escaped the Job Object tree-kill"
    );
}

#[tokio::test]
#[ignore = "context-dependent: asserts 85 only when agent is NOT SYSTEM"]
async fn run_as_without_privilege_hard_fails_85() {
    let r = execute_script(ScriptParams {
        code: "Write-Output whoami",
        shell: "powershell",
        args: &[],
        timeout_secs: FINISHES,
        privilege: crate::executor::Privilege::User,
        env_vars: &[],
    })
    .await;
    assert_eq!(
        r.retcode, 85,
        "expected hard-fail 85 (no silent fallback); got {} stdout={:?} stderr={:?}",
        r.retcode, r.stdout, r.stderr
    );
    assert!(
        r.stdout.is_empty(),
        "must not have run anything: {:?}",
        r.stdout
    );
}

#[tokio::test]
#[ignore = "requires agent running as SYSTEM with an active interactive session"]
async fn run_as_user_impersonates_interactive_user() {
    let r = execute_script(ScriptParams {
        code: "whoami",
        shell: "cmd",
        args: &[],
        timeout_secs: FINISHES,
        privilege: crate::executor::Privilege::User,
        env_vars: &[],
    })
    .await;
    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);
    let who = r.stdout.trim().to_lowercase();
    assert!(
        !who.ends_with("\\system") && who != "nt authority\\system",
        "expected the interactive user, not SYSTEM; got {who:?}"
    );
}

#[tokio::test]
#[ignore = "requires agent running as SYSTEM with an active interactive session"]
async fn run_as_user_sees_env_vars() {
    let env = vec!["OF_RUNAS_PROBE=present".to_string()];
    let r = execute_script(ScriptParams {
        code: "Write-Output $env:OF_RUNAS_PROBE",
        shell: "powershell",
        args: &[],
        timeout_secs: FINISHES,
        privilege: crate::executor::Privilege::User,
        env_vars: &env,
    })
    .await;
    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);
    assert_eq!(r.stdout.trim_end(), "present", "stderr: {}", r.stderr);
}

#[tokio::test]
#[ignore = "requires agent running as SYSTEM with an interactive local administrator"]
async fn elevated_user_runs_as_interactive_user_with_admin_rights() {
    let code = r#"$id = [Security.Principal.WindowsIdentity]::GetCurrent()
Write-Output $id.Name
Write-Output ([Security.Principal.WindowsPrincipal]$id).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
"#;
    let r = execute_script(ScriptParams {
        code,
        shell: "powershell",
        args: &[],
        timeout_secs: FINISHES,
        privilege: crate::executor::Privilege::ElevatedUser,
        env_vars: &[],
    })
    .await;
    assert_eq!(r.retcode, 0, "stderr: {}", r.stderr);

    let lines: Vec<&str> = r.stdout.lines().map(str::trim).collect();
    let who = lines.first().unwrap_or(&"").to_lowercase();
    assert!(
        !who.ends_with(r"\system") && who != r"nt authority\system",
        "expected the interactive user, not SYSTEM; got {who:?}"
    );
    assert_eq!(
        lines.get(1).copied().unwrap_or(""),
        "True",
        "expected an elevated token; stdout={:?}",
        r.stdout
    );
}

#[tokio::test]
async fn a_script_file_that_cannot_be_opened_is_not_launched() {
    let missing = std::env::temp_dir().join(format!(
        "ofcmd_missing_{}.bat",
        uuid::Uuid::new_v4().simple()
    ));
    let interpreter = resolve_interpreter("cmd").unwrap();
    let params = ScriptParams {
        code: "echo should not run",
        shell: "cmd",
        args: &[],
        timeout_secs: FINISHES,
        privilege: crate::executor::Privilege::Agent,
        env_vars: &[],
    };
    let r = launch(
        &interpreter,
        &missing,
        &params,
        None,
        ExecutionCancellation::default(),
    )
    .await;
    assert_eq!(r.retcode, 85);
    assert!(r.stdout.is_empty(), "stdout: {}", r.stdout);
    assert!(
        r.stderr
            .starts_with("Script file not readable before launch"),
        "stderr: {}",
        r.stderr
    );
    assert_eq!(
        r.agent_failure,
        Some(crate::executor::AgentFailure::CouldNotLaunch)
    );
}

#[tokio::test]
async fn an_interpreter_that_fails_to_load_is_could_not_launch_and_says_why() {
    let r = run("cmd", "@exit /b -1073741515", &[], &[], FINISHES).await;
    assert_eq!(r.retcode, 0xC000_0135u32 as i32, "stderr: {}", r.stderr);
    assert_eq!(
        r.agent_failure,
        Some(crate::executor::AgentFailure::CouldNotLaunch)
    );
    assert_eq!(
        r.stderr,
        "A required DLL failed to load (0xC0000135): the interpreter or a program the script ran"
    );
}

#[test]
fn a_loader_failure_is_could_not_launch_and_a_script_exit_is_not() {
    use crate::executor::AgentFailure;

    let exited = |retcode: i32, stderr: &str| {
        classify_exit(ExecResult {
            stdout: String::new(),
            stderr: stderr.to_string(),
            retcode,
            timed_out: false,
            cancelled: false,
            agent_failure: None,
        })
    };
    for code in [0xC000_0135u32, 0xC000_0142, 0xC000_007B] {
        let r = exited(code as i32, "partial");
        assert_eq!(
            r.agent_failure,
            Some(AgentFailure::CouldNotLaunch),
            "{code:#x}"
        );
        assert_eq!(
            r.stderr,
            format!("partial\nA required DLL failed to load ({code:#010X}): the interpreter or a program the script ran")
        );
    }
    for code in [0, 1, 85, 98, 255, -1] {
        let r = exited(code, "boom");
        assert_eq!(r.agent_failure, None, "{code}");
        assert_eq!(r.stderr, "boom", "{code}");
    }
}
