use super::*;

#[test]
fn start_retry_delays_follow_the_backoff_schedule_then_stop() {
    let delays: Vec<u64> = (1..=SERVICE_START_RETRY_DELAYS_SECS.len())
        .map(|attempt| service_start_retry_delay(attempt).unwrap().as_secs())
        .collect();
    assert_eq!(delays, vec![1, 2, 4, 8, 15]);
    assert_eq!(
        service_start_retry_delay(SERVICE_START_RETRY_DELAYS_SECS.len() + 1),
        None
    );
    assert_eq!(service_start_retry_delay(0), None);
}

#[test]
fn transient_scm_codes_are_retried() {
    // 32 sharing violation, 1053 request timeout, 1055 database locked, 5 access denied
    for code in [32, 1053, 1055, 5] {
        assert!(
            !is_permanent_service_start_code(code),
            "code {code} must be retried"
        );
    }
}

#[test]
fn permanent_scm_codes_fail_fast() {
    // 1060 does not exist, 1058 disabled, 2/3 image path missing, 1072 marked for delete
    for code in [1060, 1058, 2, 3, 1072] {
        assert!(
            is_permanent_service_start_code(code),
            "code {code} must not be retried"
        );
    }
}

#[cfg(target_os = "windows")]
#[test]
fn scm_errors_classify_by_os_code_and_keep_the_stage() {
    let winapi = |code| windows_service::Error::Winapi(std::io::Error::from_raw_os_error(code));
    let missing = ServiceStartFailure::from_scm("open service", &winapi(1060));
    assert!(matches!(missing, ServiceStartFailure::Permanent(_)));
    assert!(missing.message().starts_with("open service: "));
    let held = ServiceStartFailure::from_scm("start call", &winapi(32));
    assert!(matches!(held, ServiceStartFailure::Transient(_)));
    assert!(held.message().contains("os error 32"));
}

#[cfg(target_os = "windows")]
#[test]
fn a_busy_pool_retries_but_a_parked_start_call_bails() {
    let busy = PermitPoolError::Busy {
        what: "SCM start call for service Mesh Agent".to_string(),
        max: 4,
    };
    assert!(matches!(
        classify_pool_failure(busy),
        ServiceStartFailure::Transient(_)
    ));

    let parked = PermitPoolError::TimedOut {
        what: "SCM start call for service Mesh Agent".to_string(),
        ms: 30000,
    };
    assert!(matches!(
        classify_pool_failure(parked),
        ServiceStartFailure::ScmUnresponsive(_)
    ));
}

#[cfg(target_os = "windows")]
fn mesh_like_failure_actions() -> windows_service::service::ServiceFailureActions {
    use windows_service::service::{
        ServiceAction, ServiceActionType, ServiceFailureActions, ServiceFailureResetPeriod,
    };
    ServiceFailureActions {
        reset_period: ServiceFailureResetPeriod::After(Duration::from_secs(7200)),
        reboot_msg: None,
        command: None,
        actions: Some(vec![
            ServiceAction {
                action_type: ServiceActionType::Restart,
                delay: Duration::from_millis(5000),
            };
            3
        ]),
    }
}

#[cfg(target_os = "windows")]
#[test]
fn saved_failure_actions_turn_back_into_the_same_actions() {
    let actions = mesh_like_failure_actions();

    let saved = SavedFailureActions::of(&actions);

    assert_eq!(saved.to_actions(), Some(actions));
}

#[cfg(target_os = "windows")]
#[test]
fn saved_failure_actions_survive_in_the_registry_until_forgotten() {
    let path = format!(
        r"Software\OpenFrameTest\SavedFailureActions-{}",
        std::process::id()
    );
    let hkcu = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER);
    let saved = SavedFailureActions::of(&mesh_like_failure_actions());

    for _ in 0..2 {
        assert!(open_failure_actions_store(&hkcu, &path).unwrap().is_none());
        let (store, _) = hkcu.create_subkey(&path).unwrap();
        save_failure_actions(&store, "Test Service", &saved).unwrap();
        assert_eq!(
            saved_failure_actions(&store, "Test Service").unwrap(),
            Some(SavedFailureActions::of(&mesh_like_failure_actions()))
        );
        assert_eq!(all_saved_failure_actions(&store).len(), 1);
        drop(store);

        forget_failure_actions(&hkcu, &path, "Test Service").unwrap();
        forget_failure_actions(&hkcu, &path, "Test Service").unwrap();
        assert!(
            open_failure_actions_store(&hkcu, &path).unwrap().is_none(),
            "the key is removed once no saved copy is left"
        );
    }
}

#[cfg(target_os = "windows")]
#[tokio::test]
#[ignore = "needs admin: creates a throwaway service; run in a Windows VM as SYSTEM"]
async fn a_disabled_service_is_set_back_to_automatic_start() {
    let name = format!("OpenFrameTestDisabled{}", std::process::id());
    let sc = |args: &[&str]| {
        std::process::Command::new("sc.exe")
            .args(args)
            .output()
            .unwrap()
    };
    sc(&[
        "create",
        &name,
        "binPath=",
        "C:\\missing.exe",
        "start=",
        "disabled",
    ]);

    let enabled = enable_if_disabled(&name).await;
    let again = enable_if_disabled(&name).await;
    let config = String::from_utf8_lossy(&sc(&["qc", &name]).stdout).into_owned();
    sc(&["delete", &name]);

    assert!(
        enabled.unwrap(),
        "the disabled service is reported as enabled"
    );
    assert!(!again.unwrap(), "an enabled service is left as it is");
    assert!(config.contains("AUTO_START"), "{config}");
}

#[cfg(target_os = "windows")]
#[test]
fn a_forced_stop_spares_only_what_runs_from_the_secured_dir_itself() {
    use std::path::Path;
    let secured = Path::new(r"C:\ProgramData\OpenFrame\secured");

    for (image, spared) in [
        (
            r"C:\ProgramData\OpenFrame\secured\ndp48-x86-x64-allos-enu-1b4e28ba.exe",
            true,
        ),
        (
            r"c:\programdata\openframe\SECURED\MicrosoftEdgeWebView2Setup-1b4e28ba.exe",
            true,
        ),
        (r"C:\ProgramData\OpenFrame\secured\tool\agent.exe", false),
        (r"C:\Program Files\OpenFrame\openframe-client.exe", false),
    ] {
        assert_eq!(staged_in(Path::new(image), secured), spared, "{image}");
    }
}

#[cfg(target_os = "macos")]
#[test]
fn a_launchd_job_runs_only_while_it_has_a_process() {
    let job = |pid: &str| {
        format!("{{\n\t\"Label\" = \"meshagent\";\n\t\"LastExitStatus\" = 19968;\n{pid}}};\n")
    };
    assert_eq!(launchd_pid(&job("\t\"PID\" = 512;\n")), Some(512));
    assert_eq!(launchd_pid(&job("")), None);
    assert_eq!(launchd_pid(""), None);
}

#[cfg(target_os = "macos")]
#[test]
fn a_launchd_job_is_disabled_only_by_its_own_override() {
    let out = "disabled services = {\n\t\"com.apple.ftpd\" => disabled\n\t\"meshagent\" => disabled\n\t\"meshagent2\" => enabled\n}\n";
    assert!(launchd_job_disabled(out, "meshagent"));
    assert!(!launchd_job_disabled(out, "meshagent2"));
    assert!(!launchd_job_disabled(out, "mesh"));
    assert!(launchd_job_disabled(
        "\t\"meshagent\" => true\n",
        "meshagent"
    ));
    assert!(!launchd_job_disabled(
        "\t\"meshagent\" => false\n",
        "meshagent"
    ));
}

#[test]
fn the_token_key_pair_in_an_image_path_follows_present() {
    let with_key = r#""C:\ProgramData\OpenFrame\meshcentral-agent\agent.exe" --openframe-mode --openframe-token-path "C:\ProgramData\OpenFrame\secured\shared_token.enc" --openframe-secret "K""#;
    let without_key = r#""C:\ProgramData\OpenFrame\meshcentral-agent\agent.exe" --openframe-mode --openframe-token-path "C:\ProgramData\OpenFrame\secured\shared_token.enc""#;

    assert_eq!(
        image_path_with_arg(with_key, "--openframe-secret", "K", false).as_deref(),
        Some(without_key)
    );
    assert_eq!(
        image_path_with_arg(without_key, "--openframe-secret", "K", true).as_deref(),
        Some(with_key)
    );
    assert_eq!(
        image_path_with_arg(with_key, "--openframe-secret", "K", true),
        None
    );
    assert_eq!(
        image_path_with_arg(without_key, "--openframe-secret", "K", false),
        None
    );
}

#[cfg(target_os = "macos")]
#[test]
fn the_token_key_pair_in_a_plist_follows_present_for_our_program_only() {
    let dir = tempfile::tempdir().unwrap();
    let tool_dir = dir.path().join("meshcentral-agent");
    let plist = dir.path().join("meshagent.plist");
    let program_arguments = |program: &std::path::Path, args: &[&str]| {
        let mut dict = plist::Dictionary::new();
        dict.insert("Label".into(), "meshagent".into());
        dict.insert(
            "ProgramArguments".into(),
            std::iter::once(program.to_string_lossy().into_owned())
                .chain(args.iter().map(|a| a.to_string()))
                .map(plist::Value::from)
                .collect::<Vec<_>>()
                .into(),
        );
        plist::Value::from(dict)
    };
    let program = tool_dir.join("MeshAgent.app/Contents/MacOS/meshagent");
    let with_key = program_arguments(&program, &["--openframe-mode", "--openframe-secret", "K"]);
    let without_key = program_arguments(&program, &["--openframe-mode"]);
    with_key.to_file_xml(&plist).unwrap();

    for (present, expected, changed) in [
        (false, &without_key, true),
        (false, &without_key, false),
        (true, &with_key, true),
        (true, &with_key, false),
    ] {
        assert_eq!(
            set_plist_arg(&plist, &tool_dir, "--openframe-secret", "K", present).unwrap(),
            changed
        );
        assert_eq!(&plist::Value::from_file(&plist).unwrap(), expected);
    }

    let foreign = program_arguments(
        std::path::Path::new("/usr/local/mesh_services/meshagent"),
        &[],
    );
    foreign.to_file_xml(&plist).unwrap();
    assert!(!set_plist_arg(&plist, &tool_dir, "--openframe-secret", "K", true).unwrap());
    assert_eq!(plist::Value::from_file(&plist).unwrap(), foreign);
}

#[cfg(any(target_os = "windows", target_os = "macos"))]
#[tokio::test(start_paused = true)]
async fn only_a_service_that_keeps_one_pid_counts_as_running() {
    for (case, pids, runs) in [
        ("stable", vec![Some(7)], true),
        ("restarted once", vec![Some(7), Some(8)], true),
        ("restarting", (1..).take(40).map(Some).collect(), false),
        ("stopped", vec![None], false),
    ] {
        let mut calls = 0;
        let checked = keeps_running("test", || {
            let pid = pids[calls.min(pids.len() - 1)];
            calls += 1;
            async move { Ok(pid) }
        })
        .await;
        assert_eq!(checked.is_ok(), runs, "{case}: {checked:?}");
    }
}
