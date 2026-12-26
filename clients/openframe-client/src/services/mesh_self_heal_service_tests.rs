use super::*;

const FAILED_0_0_22_NO_HTTP: &str = "Connection FAILED: No HTTP response (fd=0, status=Complete/Disconnected, authState=0, connState=0, tls=down, elapsedMs=20016, attempt=ABCD1234-2100)";
const FAILED_0_0_22_TIMEOUT: &str = "Connection FAILED: Network timeout - server unreachable or gateway blocking (tls=down, elapsedMs=21016, attempt=ABCD1234-2101)";
const FAILED_0_0_23_PLUS: &str = "Connection FAILED (latest attempt): No HTTP response (fd=0, status=Complete/Disconnected, authState=0, connState=0, tls=down, elapsedMs=20016, attempt=ABCD1234-2102)";
const AUTHENTICATED: &str = "Server fully authenticated (authState=3)";
const CORE_OK_0_0_26: &str = "Received CoreOk from server (coreTimeout=0x0)";
const VERIFIED_0_0_27_LAUNCH: &str = "Server verified meshcore... Launching meshcore...";
const VERIFIED_0_0_27_RUNNING: &str = "Server verified meshcore... meshcore already running...";
// The 0.0.27 line as the client's stdout capture actually writes it: the agent's unterminated prefix, then the wrapped line.
const VERIFIED_0_0_27_AS_LOGGED: &str = "Server verified meshcore...2026-09-03T11:27:28.412Z INFO Server verified meshcore... Launching meshcore... tool_id=meshcentral-agent";

#[test]
fn failure_marker_matches_0_0_22_formats() {
    assert!(FAILED_0_0_22_NO_HTTP.contains(FAILURE_MARKER));
    assert!(FAILED_0_0_22_TIMEOUT.contains(FAILURE_MARKER));
}

#[test]
fn failure_marker_matches_0_0_23_plus_format() {
    assert!(FAILED_0_0_23_PLUS.contains(FAILURE_MARKER));
}

#[test]
fn markers_ignore_unrelated_lines() {
    for line in [
        "Connection: dialing uri=wss://x.openframe.ai/ws/tools/agent/meshcentral-server/agent.ashx host=x.openframe.ai port=443 family=IPv4 ip=1.2.3.4 useproxy=0 proxy=DIRECT attempt=ABCD1234-2103 suppressed=2",
        "AutoRetry Connect in 299066 milliseconds",
        "Control channel established [fd=12]",
        "Handshake: Server confirmed agent authentication (authState=1->3)",
        "Connection LOST: Disconnected after authentication (fd=12) - server closed connection",
        "Connection LOST: Disconnected before full authentication (fd=0, authState=1) - possible gateway/firewall issue",
        "Control channel disconnected [fd=12, authState=3]",
    ] {
        assert!(!line.contains(FAILURE_MARKER), "{line}");
        assert!(!is_healthy_line(line), "{line}");
    }
}

#[test]
fn healthy_markers_cover_every_agent_generation() {
    for line in [
        AUTHENTICATED,
        CORE_OK_0_0_26,
        VERIFIED_0_0_27_LAUNCH,
        VERIFIED_0_0_27_RUNNING,
        VERIFIED_0_0_27_AS_LOGGED,
    ] {
        assert!(is_healthy_line(line), "{line}");
    }
}

#[test]
fn busy_log_without_a_healthy_marker_still_counts_as_disconnected() {
    // The blind spot this branch exists for: chatty agent, no failure marker, no session.
    assert!(is_disconnected(
        Some(DISCONNECTED_DURATION),
        Duration::from_secs(0)
    ));
    assert!(!is_disconnected(
        Some(DISCONNECTED_DURATION - Duration::from_secs(1)),
        Duration::from_secs(0)
    ));
}

#[test]
fn watcher_uptime_is_the_grace_window_before_any_marker() {
    assert!(!is_disconnected(None, Duration::from_secs(0)));
    assert!(!is_disconnected(
        None,
        DISCONNECTED_DURATION - Duration::from_secs(1)
    ));
    assert!(is_disconnected(None, DISCONNECTED_DURATION));
}

#[test]
fn a_recent_healthy_marker_outranks_a_long_watch() {
    assert!(!is_disconnected(
        Some(Duration::from_secs(0)),
        DISCONNECTED_DURATION * 10
    ));
}

#[test]
fn cooldown_backs_off_then_caps() {
    assert_eq!(cooldown_for(0), ACTION_COOLDOWN);
    assert_eq!(cooldown_for(1), ACTION_COOLDOWN * 2);
    let capped = ACTION_COOLDOWN * 2u32.pow(MAX_COOLDOWN_BACKOFF_SHIFT);
    assert_eq!(cooldown_for(MAX_COOLDOWN_BACKOFF_SHIFT), capped);
    assert_eq!(cooldown_for(MAX_COOLDOWN_BACKOFF_SHIFT + 1), capped);
    assert_eq!(cooldown_for(u32::MAX), capped);
}

#[tokio::test]
async fn tail_seed_reports_last_marker() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("meshcentral-agent.log");

    assert_eq!(last_marker_in_tail(&path).await, None);

    tokio::fs::write(&path, "startup\nno markers here\n")
        .await
        .unwrap();
    assert_eq!(last_marker_in_tail(&path).await, None);

    tokio::fs::write(
        &path,
        format!("{FAILED_0_0_22_NO_HTTP}\n{CORE_OK_0_0_26}\n"),
    )
    .await
    .unwrap();
    assert_eq!(last_marker_in_tail(&path).await, Some(true));

    // A 0.0.27 agent recovering from the hourly recycle: the new wording must clear the failure just like CoreOk did.
    tokio::fs::write(
        &path,
        format!("{FAILED_0_0_23_PLUS}\n{AUTHENTICATED}\n{VERIFIED_0_0_27_AS_LOGGED}\n"),
    )
    .await
    .unwrap();
    assert_eq!(last_marker_in_tail(&path).await, Some(true));

    tokio::fs::write(
        &path,
        format!("{CORE_OK_0_0_26}\n{FAILED_0_0_23_PLUS}\n{FAILED_0_0_22_TIMEOUT}\n"),
    )
    .await
    .unwrap();
    assert_eq!(last_marker_in_tail(&path).await, Some(false));
}

mod broken_install {
    use super::*;
    use crate::models::InstalledTool;
    use crate::services::tool_run_manager::ToolRunManager;
    use crate::services::ToolCommandParamsResolver;

    fn service(dir: &tempfile::TempDir) -> MeshSelfHealService {
        let directories = crate::test_support::directories(dir);
        let installed = InstalledToolsService::new(directories.clone()).unwrap();
        let initial = InitialConfigurationService::new(directories.clone()).unwrap();
        let config = AgentConfigurationService::new(directories.clone()).unwrap();
        let tool_ops = ToolOps::default();
        let run_manager = ToolRunManager::new(
            installed.clone(),
            ToolCommandParamsResolver::new(
                directories.clone(),
                initial.clone(),
                config.clone(),
                false,
            ),
            ToolKillService::new(),
            tool_ops.clone(),
        );
        MeshSelfHealService::new(
            directories.clone(),
            installed.clone(),
            ToolKillService::new(),
            ToolRestartService::new(
                installed,
                ToolKillService::new(),
                run_manager,
                tool_ops.clone(),
            ),
            initial,
            config,
            tool_ops,
            DeactivationService::new(&directories),
            reqwest::Client::new(),
            false,
        )
    }

    async fn save_installed(service: &MeshSelfHealService, message: Option<serde_json::Value>) {
        service
            .installed_tools
            .save(InstalledTool {
                tool_agent_id: MESH_TOOL_ID.into(),
                state: ToolRecordState::Installed,
                pending_install: message,
                ..Default::default()
            })
            .await
            .unwrap();
    }

    async fn record(service: &MeshSelfHealService) -> InstalledTool {
        service
            .installed_tools
            .get_by_tool_agent_id(MESH_TOOL_ID)
            .await
            .unwrap()
            .unwrap()
    }

    #[tokio::test]
    async fn a_missing_agent_executable_queues_a_reinstall_from_the_kept_message() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        save_installed(
            &service,
            Some(serde_json::json!({"toolAgentId": MESH_TOOL_ID})),
        )
        .await;

        let Some(InstallFault::Broken(fault)) = service.install_fault().await else {
            panic!("a missing executable must be reported");
        };
        service.queue_reinstall(&fault).await;

        let tool = record(&service).await;
        assert_eq!(tool.state, ToolRecordState::Installing);
        assert_eq!(tool.pending_install.unwrap()["reinstall"], true);
        assert!(service.reinstall_queued().await);
    }

    #[tokio::test]
    async fn without_a_kept_message_nothing_is_queued() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        save_installed(&service, None).await;

        service.queue_reinstall("executable missing").await;

        assert_eq!(record(&service).await.state, ToolRecordState::Installed);
        assert!(!service.reinstall_queued().await);
    }

    #[tokio::test]
    async fn a_busy_agent_is_not_queued_for_a_reinstall() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        save_installed(
            &service,
            Some(serde_json::json!({"toolAgentId": MESH_TOOL_ID})),
        )
        .await;
        let _update = service.tool_ops.try_lock(MESH_TOOL_ID).unwrap();

        service.queue_reinstall("executable missing").await;

        assert_eq!(record(&service).await.state, ToolRecordState::Installed);
    }

    #[tokio::test]
    async fn a_second_reinstall_waits_even_after_the_agent_came_back() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        save_installed(
            &service,
            Some(serde_json::json!({"toolAgentId": MESH_TOOL_ID})),
        )
        .await;
        service.queue_reinstall("executable missing").await;
        // The replay succeeded and the agent connected; the antivirus removes it again
        service
            .installed_tools
            .set_state(MESH_TOOL_ID, ToolRecordState::Installed)
            .await
            .unwrap();

        service.queue_reinstall("executable missing").await;

        assert_eq!(record(&service).await.state, ToolRecordState::Installed);
    }

    #[tokio::test]
    async fn an_install_left_without_a_message_does_not_pause_the_heal_loop() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        service
            .installed_tools
            .save(InstalledTool {
                tool_agent_id: MESH_TOOL_ID.into(),
                state: ToolRecordState::Installing,
                ..Default::default()
            })
            .await
            .unwrap();

        assert!(!service.reinstall_queued().await);
    }

    #[cfg(target_os = "windows")]
    #[tokio::test]
    #[ignore = "needs admin: creates a throwaway service; run in a Windows VM as SYSTEM"]
    async fn a_service_that_runs_another_executable_is_a_broken_install() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        let name = format!("OpenFrameTestOtherExe{}", std::process::id());
        let ours = dir.path().join("agent.exe");
        std::fs::write(&ours, b"agent").unwrap();
        let other = dir.path().join("MeshAgent.exe");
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
            &format!("\"{}\" --openframe-mode", other.display()),
        ]);
        service
            .installed_tools
            .save(InstalledTool {
                tool_agent_id: MESH_TOOL_ID.into(),
                installation: Installation::Service {
                    service_name: name.clone(),
                    executable_path: Some(ours.display().to_string()),
                },
                state: ToolRecordState::Installed,
                ..Default::default()
            })
            .await
            .unwrap();

        let fault = service.install_fault().await;
        let other_spelling = ours.display().to_string().replace('\\', "/");
        sc(&[
            "config",
            &name,
            "binPath=",
            &format!("\"{other_spelling}\""),
        ]);
        let same_exe = service.install_fault().await;
        sc(&["delete", &name]);

        let Some(InstallFault::Broken(fault)) = fault else {
            panic!("a service running another executable must be a broken install");
        };
        assert!(fault.contains("MeshAgent.exe"), "{fault}");
        assert!(
            !matches!(same_exe, Some(InstallFault::Broken(_))),
            "another spelling of our own exe is not a broken install: {same_exe:?}"
        );
    }

    #[cfg(target_os = "windows")]
    #[tokio::test]
    #[ignore = "needs admin: creates a throwaway service; run in a Windows VM as SYSTEM"]
    async fn the_mesh_service_carries_the_token_key_unless_token_key_free_is_on() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        let name = format!("OpenFrameTestTokenKey{}", std::process::id());
        let exe = service
            .directory_manager
            .get_tool_folder(MESH_TOOL_ID)
            .join("agent.exe");
        let image = format!("\"{}\" --openframe-mode", exe.display());
        let sc = |args: &[&str]| {
            std::process::Command::new("sc.exe")
                .args(args)
                .output()
                .unwrap()
        };
        sc(&["create", &name, "binPath=", &image]);
        service
            .installed_tools
            .save(InstalledTool {
                tool_agent_id: MESH_TOOL_ID.into(),
                installation: Installation::Service {
                    service_name: name.clone(),
                    executable_path: None,
                },
                state: ToolRecordState::Installed,
                ..Default::default()
            })
            .await
            .unwrap();
        let image_path = || -> String {
            winreg::RegKey::predef(winreg::enums::HKEY_LOCAL_MACHINE)
                .open_subkey(format!(r"SYSTEM\CurrentControlSet\Services\{name}"))
                .and_then(|key| key.get_value("ImagePath"))
                .unwrap()
        };

        assert!(service.try_align_token_key().await);
        let flag_off = image_path();
        assert!(
            MeshSelfHealService {
                token_key_free: true,
                ..service
            }
            .try_align_token_key()
            .await
        );
        let flag_on = image_path();
        sc(&["delete", &name]);

        assert_eq!(
            flag_off,
            format!("{image} --openframe-secret \"{}\"", shared_token::KEY)
        );
        assert_eq!(flag_on, image);
    }

    #[tokio::test(start_paused = true)]
    async fn the_token_key_alignment_waits_while_mesh_is_busy() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        service
            .installed_tools
            .save(InstalledTool {
                tool_agent_id: MESH_TOOL_ID.into(),
                installation: Installation::Service {
                    service_name: format!("OpenFrameTestMissing{}", std::process::id()),
                    executable_path: None,
                },
                state: ToolRecordState::Installed,
                ..Default::default()
            })
            .await
            .unwrap();
        let busy = service.tool_ops.try_lock(MESH_TOOL_ID).unwrap();
        let align = service.align_token_key(Duration::from_secs(1));
        tokio::pin!(align);

        let waited = tokio::time::timeout(Duration::from_secs(5), &mut align).await;
        assert!(waited.is_err(), "ran while mesh was busy");
        drop(busy);
        tokio::time::timeout(Duration::from_secs(2), align)
            .await
            .expect("runs once mesh is free");
    }

    #[cfg(target_os = "windows")]
    #[tokio::test]
    async fn an_agent_whose_service_cannot_start_is_queued_for_a_reinstall() {
        let dir = tempfile::tempdir().unwrap();
        let service = service(&dir);
        service
            .installed_tools
            .save(InstalledTool {
                tool_agent_id: MESH_TOOL_ID.into(),
                installation: Installation::Service {
                    service_name: format!("OpenFrameTestMissing{}", std::process::id()),
                    // Not the default agent path, which a real Mesh on the machine would match
                    executable_path: Some(dir.path().join("agent.exe").display().to_string()),
                },
                state: ToolRecordState::Installed,
                pending_install: Some(serde_json::json!({"toolAgentId": MESH_TOOL_ID})),
                ..Default::default()
            })
            .await
            .unwrap();

        service.heal("the agent service is not running").await;

        let tool = record(&service).await;
        assert_eq!(tool.state, ToolRecordState::Installing);
        assert_eq!(tool.pending_install.unwrap()["reinstall"], true);
    }
}
