use std::path::Path;

use tokio::time::{timeout, Duration};

use super::*;

const BOUND: Duration = Duration::from_secs(120);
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
        stop_claim_path: dir.join("update").join("updater.stop-claim"),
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
        launched
            .exit_watch
            .expect("Windows watches the updater")
            .exit,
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

    let stop_claim_path = root.path().join("stop-claim");
    let (report_left_running, left_running) = oneshot::channel();

    let early_exit = timeout(
        BOUND,
        watch_exit(
            hung,
            output_path,
            stop_claim_path.clone(),
            Duration::from_secs(1),
            report_left_running,
        ),
    )
    .await
    .expect("the watch gives up on a hung updater")
    .expect("the hang is reported");

    assert!(
        stop_claim_path.exists(),
        "the updater can no longer stop the service"
    );
    assert!(left_running.await.is_err());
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

async fn start_with(stubs: &str, params: &UpdaterParams) -> (Child, PathBuf) {
    start(params, format!("{stubs}{}", script_invocation(params)))
        .await
        .unwrap()
}

fn quoted(path: &Path) -> String {
    format!("'{}'", path.display().to_string().replace('\'', "''"))
}

/// The real script, blocked in `Stop-Service` until the returned file exists and watched with its limit already over.
pub(crate) async fn launch_updater_blocked_in_stop(dir: &Path) -> (LaunchedUpdater, PathBuf) {
    let params = params(dir);
    let release = dir.join("release");
    let stubs = format!(
        "function Get-Service {{ New-Object PSObject -Property @{{ Status = 'Running' }} }}; function Stop-Service {{ for ($i = 0; $i -lt 1200 -and -not (Test-Path {}); $i++) {{ Start-Sleep -Milliseconds 100 }}; throw 'stop released' }}; ",
        quoted(&release)
    );
    let (updater, output_path) = start_with(&stubs, &params).await;
    timeout(BOUND, async {
        while !params.stop_claim_path.exists() {
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
    })
    .await
    .expect("the script claims the stop before it makes the request");
    (
        watch(updater, output_path, params.stop_claim_path, Duration::ZERO),
        release,
    )
}

#[tokio::test]
async fn a_rollback_after_the_swap_stops_the_service_again_and_restores_the_reserve() {
    const SERVICE_STATE: &str = "$global:status = 'Running'; function Get-Service { New-Object PSObject -Property @{ Status = $global:status } }; function Stop-Service { $global:status = 'Stopped'; Write-Output 'stub stop' }; function Start-Service { $global:status = 'Running' }; ";
    let root = tempfile::tempdir().unwrap();
    let params = params(&root.path().join("files"));
    std::fs::write(&params.lkg_path, "reserve").unwrap();
    let full_wait = format!("-BootMarkerWaitSecs '{BOOT_MARKER_WAIT_SECS}'");
    let invocation = script_invocation(&params);
    assert!(invocation.contains(&full_wait));

    let (mut updater, output_path) = start(
        &params,
        format!(
            "{SERVICE_STATE}{}",
            invocation.replace(&full_wait, "-BootMarkerWaitSecs '1'")
        ),
    )
    .await
    .unwrap();
    let status = timeout(BOUND, updater.wait())
        .await
        .expect("the updater rolls back")
        .unwrap();

    let printed = std::fs::read_to_string(&output_path).unwrap();
    assert_eq!(status.code(), Some(1), "{printed}");
    assert_eq!(printed.matches("stub stop").count(), 2, "{printed}");
    assert!(printed.contains("Rollback complete"), "{printed}");
    assert_eq!(std::fs::read(&params.target_exe).unwrap(), b"reserve");
    assert!(std::fs::read_to_string(&params.update_state_path)
        .unwrap()
        .contains("rolled_back"));
}

#[tokio::test]
async fn an_updater_whose_stop_the_client_claimed_never_stops_the_service() {
    for rollback_only in [false, true] {
        let root = tempfile::tempdir().unwrap();
        let params = UpdaterParams {
            rollback_only,
            ..params(&root.path().join("files"))
        };
        let stopped = root.path().join("stopped");
        let stubs = format!(
            "function Get-Service {{ New-Object PSObject -Property @{{ Status = 'Running' }} }}; function Stop-Service {{ New-Item -ItemType File -Path {} | Out-Null }}; ",
            quoted(&stopped)
        );
        std::fs::write(&params.stop_claim_path, "").unwrap();

        let (mut updater, output_path) = start_with(&stubs, &params).await;
        let status = timeout(BOUND, updater.wait())
            .await
            .expect("the updater gives up")
            .unwrap();

        let printed = std::fs::read_to_string(&output_path).unwrap();
        assert_eq!(status.code(), Some(1), "{printed}");
        assert!(printed.contains("updater.stop-claim"), "{printed}");
        assert!(!stopped.exists(), "{printed}");
    }
}

#[tokio::test]
async fn the_folder_of_the_stop_claim_is_created_for_the_updater() {
    let root = tempfile::tempdir().unwrap();
    let dir = root.path().join("files");
    let claim_dir = dir.join("removed");
    let params = UpdaterParams {
        stop_claim_path: claim_dir.join("updater.stop-claim"),
        ..params(&dir)
    };

    let launched = launch_updater(params).await.unwrap();

    assert!(claim_dir.is_dir());
    timeout(BOUND, launched.exit_watch.unwrap().exit)
        .await
        .expect("the updater exits")
        .unwrap();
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

#[tokio::test]
async fn a_reinstall_stops_the_updater_of_this_install_only() {
    let root = tempfile::tempdir().unwrap();
    let (dir, other) = (root.path().join("files"), root.path().join("other"));
    let (updater, _release) = launch_updater_blocked_in_stop(&dir).await;
    let (other_updater, other_release) = launch_updater_blocked_in_stop(&other).await;
    let target = dir.join("bin").join("openframe-client.exe");

    assert!(stop_updater(&target).await.unwrap());
    timeout(BOUND, updater.exit_watch.unwrap().exit)
        .await
        .expect("the updater is stopped")
        .unwrap();
    assert!(!stop_updater(&target).await.unwrap());

    let other_exit = other_updater.exit_watch.unwrap().exit;
    assert!(!other_exit.is_finished());
    std::fs::write(other_release, "").unwrap();
    timeout(BOUND, other_exit)
        .await
        .expect("the other updater goes on until it is released")
        .unwrap();
}
