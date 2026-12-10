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
        rollback_only: false,
    }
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

    assert_eq!(early_exit.status.code(), Some(1));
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
