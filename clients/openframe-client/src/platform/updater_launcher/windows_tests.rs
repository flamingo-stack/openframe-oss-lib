use std::path::Path;

use tokio::time::{timeout, Duration};

use super::*;

const BOUND: Duration = Duration::from_secs(120);
const QUIET: Duration = Duration::from_secs(2);
const SERVICE: &str = "OpenFrameUpdaterTestNoSuchService\u{416}";

fn params(dir: &Path) -> UpdaterParams {
    for sub in ["update", "bin", "secured", "logs"] {
        std::fs::create_dir_all(dir.join(sub)).unwrap();
    }
    let binary = vec![0u8; 200 * 1024];
    std::fs::write(dir.join("update").join("openframe-client.exe"), &binary).unwrap();
    std::fs::write(dir.join("bin").join("openframe-client.exe"), &binary).unwrap();
    let state = dir.join("secured").join("update-state.json");
    std::fs::write(
        &state,
        r#"{"target_version":"9.9.9","phase":"updater_launched","boot_attempts":0,"started_at":"2026-12-10T00:00:00Z","last_error":null}"#,
    )
    .unwrap();
    UpdaterParams {
        binary_path: dir.join("update").join("openframe-client.exe"),
        target_exe: dir.join("bin").join("openframe-client.exe"),
        service_name: SERVICE.to_string(),
        update_state_path: state.display().to_string(),
        target_version: "9.9.9".to_string(),
        boot_marker_path: dir.join("secured").join("boot-marker"),
        lkg_path: dir.join("bin").join("openframe-client.exe.lkg"),
        transcript_path: dir.join("logs").join("updater-transcript.log"),
        rollback_only: false,
    }
}

#[tokio::test]
async fn the_updater_script_runs_and_records_its_reason_in_constrained_language_mode() {
    let root = tempfile::tempdir().unwrap();
    let dir = root.path().join("O'Brien files");
    let invocation = format!(
        "$ExecutionContext.SessionState.LanguageMode = 'ConstrainedLanguage'; {}",
        script_invocation(&params(&dir))
    );
    let mut powershell = tokio::process::Command::new(get_powershell_path())
        .args([
            "-ExecutionPolicy",
            "Bypass",
            "-NoProfile",
            "-NonInteractive",
            "-Command",
        ])
        .arg(invocation)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap();
    let mut script_input = powershell.stdin.take().unwrap();
    script_input
        .write_all(UPDATE_SCRIPT_WINDOWS.as_bytes())
        .await
        .unwrap();
    drop(script_input);

    let output = timeout(BOUND, powershell.wait_with_output())
        .await
        .expect("PowerShell exits")
        .unwrap();

    let printed = format!(
        "{}{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );
    assert_eq!(output.status.code(), Some(1), "{printed}");
    assert!(
        printed.contains("Updater failed: Service not found: OpenFrameUpdaterTestNoSuchService"),
        "{printed}"
    );
    assert!(!printed.contains("language mode"), "{printed}");
    let state: serde_json::Value = serde_json::from_str(
        &std::fs::read_to_string(dir.join("secured").join("update-state.json")).unwrap(),
    )
    .unwrap();
    assert_eq!(state["phase"], "failed");
}

#[tokio::test]
async fn a_failure_before_the_service_stops_comes_back_with_the_scripts_reason() {
    let root = tempfile::tempdir().unwrap();
    let dir = root.path().join("O'Brien files");
    let launched = launch_updater(params(&dir)).await.unwrap();

    let early_exit = timeout(
        BOUND,
        launched.exit_watch.expect("Windows watches the updater"),
    )
    .await
    .expect("PowerShell exits")
    .unwrap()
    .expect("the exit is seen");

    assert!(matches!(early_exit.cause, EarlyExitCause::Exited(status) if status.code() == Some(1)));
    assert!(
        early_exit
            .output
            .contains(&format!("Updater failed: Service not found: {SERVICE}")),
        "{}",
        early_exit.output
    );
    let state: serde_json::Value = serde_json::from_str(
        &std::fs::read_to_string(dir.join("secured").join("update-state.json")).unwrap(),
    )
    .unwrap();
    assert_eq!(state["phase"], "failed");
    assert!(
        state["last_error"]
            .as_str()
            .unwrap()
            .contains("Service not found: OpenFrameUpdaterTestNoSuchService"),
        "{state}"
    );
}

#[tokio::test]
async fn an_updater_that_hangs_before_the_service_stops_is_ended_and_reported() {
    let root = tempfile::tempdir().unwrap();
    let output_path = root.path().join("updater.out.log");
    std::fs::write(&output_path, "Updater starting: target version '9.9.9'").unwrap();
    let hung = tokio::process::Command::new(get_powershell_path())
        .args(["-NoProfile", "-NonInteractive", "-Command", "-"])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .spawn();
    let mut hung = hung.unwrap();
    let _stdin = hung.stdin.take().unwrap();
    let mut stdout = hung.stdout.take().unwrap();

    let early_exit = timeout(BOUND, watch_exit(hung, output_path, Duration::from_secs(1)))
        .await
        .expect("the watch gives up on a hung updater")
        .expect("the hang is reported");

    assert!(
        matches!(early_exit.cause, EarlyExitCause::Hung(limit) if limit == Duration::from_secs(1))
    );
    assert_eq!(
        early_exit.output,
        "Updater starting: target version '9.9.9'"
    );
    let mut printed = Vec::new();
    timeout(
        BOUND,
        tokio::io::AsyncReadExt::read_to_end(&mut stdout, &mut printed),
    )
    .await
    .expect("the hung updater is gone, so its output closes")
    .unwrap();
}

#[tokio::test]
async fn an_updater_that_is_stopping_the_service_is_not_ended_at_the_limit() {
    const BLOCKED_STOP: &str = "function Get-Service { New-Object PSObject -Property @{ Status = 'Running' } }; function Stop-Service { while (-not (Test-Path $env:RELEASE_STOP)) { Start-Sleep -Milliseconds 100 }; throw 'stop released' }; ";
    let root = tempfile::tempdir().unwrap();
    let dir = root.path().join("files");
    let release = root.path().join("release");
    let output_path = root.path().join("updater.out.log");
    let invocation = format!("{BLOCKED_STOP}{}", script_invocation(&params(&dir)));
    let mut updater = tokio::process::Command::new(get_powershell_path())
        .args([
            "-ExecutionPolicy",
            "Bypass",
            "-NoProfile",
            "-NonInteractive",
            "-Command",
        ])
        .arg(invocation)
        .env("RELEASE_STOP", &release)
        .stdin(Stdio::piped())
        .stdout(std::fs::File::create(&output_path).unwrap())
        .kill_on_drop(true)
        .spawn()
        .unwrap();
    let mut script_input = updater.stdin.take().unwrap();
    script_input
        .write_all(UPDATE_SCRIPT_WINDOWS.as_bytes())
        .await
        .unwrap();
    drop(script_input);
    timeout(BOUND, async {
        while !std::fs::read_to_string(&output_path)
            .unwrap()
            .contains(STOPPING_SERVICE_LINE)
        {
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
    })
    .await
    .expect("the script announces the stop before it makes the request");

    let mut watch = tokio::spawn(watch_exit(updater, output_path, Duration::ZERO));
    assert!(
        timeout(QUIET, &mut watch).await.is_err(),
        "the updater is left running"
    );
    std::fs::write(&release, "").unwrap();
    let early_exit = timeout(BOUND, watch)
        .await
        .expect("the updater exits once its stop request returns")
        .unwrap()
        .expect("the exit is seen");

    assert!(matches!(early_exit.cause, EarlyExitCause::Exited(status) if status.code() == Some(1)));
    assert!(
        early_exit.output.contains("Updater failed: stop released"),
        "{}",
        early_exit.output
    );
}

#[tokio::test(start_paused = true)]
async fn time_the_machine_spends_asleep_does_not_count_towards_the_limit() {
    let waiting = timeout_awake(Duration::from_secs(240), std::future::pending::<()>());
    tokio::pin!(waiting);
    assert!(futures::poll!(&mut waiting).is_pending());

    tokio::time::advance(Duration::from_secs(3600)).await;

    assert!(
        futures::poll!(&mut waiting).is_pending(),
        "an hour asleep does not use up the limit"
    );
    assert!(waiting.await.is_none());
}
