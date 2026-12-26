use super::*;
use crate::clients::AuthClient;
use crate::models::{
    DeliveryRef, DeliveryResult, DeliveryResultMessage, DownloadConfiguration, InstalledTool,
    CLIENT_UPDATE_DELIVERY_TYPE,
};
use crate::platform::updater_launcher::ExitWatch;
use crate::platform::DmgExtractor;
use crate::services::installed_agent_message_publisher::InstalledAgentMessagePublisher;
use crate::services::local_tls_config_provider::LocalTlsConfigProvider;
use crate::services::nats_connection_manager::NatsConnectionManager;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::os_updates::update::WindowsInstalls;
use crate::services::result_store::{LedgerState, ResultStore};
use crate::services::shared_token_service::SharedTokenService;
use crate::services::status_outbox::StatusOutbox;
use crate::services::update_cleanup_service::UpdateCleanupService;
use crate::services::{
    AgentAuthService, AgentConfigurationService, DeactivationService, InitialConfigurationService,
    InstalledToolsService, MachineIdService, ToolCommandParamsResolver, ToolKillService,
};
use crate::test_support::{directories, mock_server_with_body};
use crate::utils::in_progress::InProgress;
use tempfile::TempDir;
use tokio::sync::Notify;

const RUNNING: &str = env!("OPENFRAME_VERSION");
const OTHER: &str = "9.9.9";

struct Fixture {
    _dir: TempDir,
    service: OpenFrameClientUpdateService,
    store: Arc<ResultStore>,
    tool_ops: ToolOps,
    tool_run_manager: ToolRunManager,
    #[cfg(unix)]
    package_upgrades: InProgress,
    os_update_installs: WindowsInstalls,
    windows_restart: crate::services::agent_work::WindowsRestart,
}

fn fixture() -> Fixture {
    let dir = tempfile::tempdir().unwrap();
    let directories = directories(&dir);
    let config = AgentConfigurationService::new(directories.clone()).unwrap();
    let initial = InitialConfigurationService::new(directories.clone()).unwrap();
    let tool_ops = ToolOps::default();
    let tool_run_manager = ToolRunManager::new(
        InstalledToolsService::new(directories.clone()).unwrap(),
        ToolCommandParamsResolver::new(directories.clone(), initial.clone(), config.clone(), false),
        ToolKillService::new(),
        tool_ops.clone(),
    );
    let deactivation = DeactivationService::new(&directories);
    let auth = AgentAuthService::new(
        AuthClient::new(
            "http://127.0.0.1:9".into(),
            reqwest::Client::new(),
            deactivation.clone(),
        ),
        config.clone(),
        SharedTokenService::new(directories.clone(), false),
    );
    let nats = NatsConnectionManager::new(
        "nats://127.0.0.1:9".into(),
        config.clone(),
        initial.clone(),
        auth,
        LocalTlsConfigProvider::new(initial),
        deactivation,
        MachineIdService::new(&directories),
    );
    let update_state = UpdateStateService::new(directories.clone()).unwrap();
    let client_info = OpenFrameClientInfoService::new(directories.clone()).unwrap();
    let last_known_good = LastKnownGoodService::new(directories.clone()).unwrap();
    let store = Arc::new(ResultStore::open_or_degrade(
        directories.secured_dir().join("scheduled_outbox.redb"),
    ));
    let update_handler = UpdateHandlerService::new(
        update_state.clone(),
        client_info.clone(),
        UpdateCleanupService::for_binary(
            dir.path().join("openframe-client"),
            vec![dir.path().to_path_buf()],
        ),
        last_known_good.clone(),
        InstalledAgentMessagePublisher::new(StatusOutbox::new(
            NatsMessagePublisher::new(nats),
            store.clone(),
            Arc::new(Notify::new()),
        )),
        config,
        store.clone(),
    );
    let package_upgrades = InProgress::default();
    let os_update_installs = WindowsInstalls::default();
    let windows_restart = crate::services::agent_work::WindowsRestart::default();
    let service = OpenFrameClientUpdateService::new(
        client_info,
        GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
        update_state,
        last_known_good,
        tool_run_manager.clone(),
        tool_ops.clone(),
        package_upgrades.view(),
        os_update_installs.view(),
        windows_restart.clone(),
        update_handler,
    );
    Fixture {
        _dir: dir,
        service,
        store,
        tool_ops,
        tool_run_manager,
        #[cfg(unix)]
        package_upgrades,
        os_update_installs,
        windows_restart,
    }
}

fn update(version: &str) -> OpenFrameClientUpdateMessage {
    OpenFrameClientUpdateMessage {
        version: version.to_string(),
        download_configurations: Vec::new(),
    }
}

fn update_from(
    version: &str,
    link: String,
    target_file_name: &str,
) -> OpenFrameClientUpdateMessage {
    OpenFrameClientUpdateMessage {
        version: version.to_string(),
        download_configurations: vec![DownloadConfiguration {
            os: std::env::consts::OS.to_string(),
            file_name: "openframe-client.tar.gz".to_string(),
            target_file_name: target_file_name.to_string(),
            link,
            installation_type: Default::default(),
            bundle_id: None,
            service_name: None,
            min_os_version: None,
        }],
    }
}

#[tokio::test]
async fn an_attempt_that_fails_before_the_launch_leaves_no_update_state() {
    let f = fixture();
    let server = mock_server_with_body(&[200], "too small to be a release").await;
    let failures = [
        (update(OTHER), "No download configuration found"),
        (
            update_from(
                OTHER,
                format!("{}/openframe-client.tar.gz", server.url),
                "openframe-client",
            ),
            "Failed to download and extract update",
        ),
    ];

    for (message, expected) in failures {
        // a launch from an earlier attempt that never resolved
        let mut stale = UpdateState::new("1.0.0".to_string());
        stale.set_phase(UpdatePhase::UpdaterLaunched);
        f.service.update_state_service.save(&stale).await.unwrap();

        let guard = f.service.reserve(&message).unwrap();
        let reason = format!("{:#}", f.service.apply(message, guard).await.err().unwrap());

        assert!(reason.contains(expected), "{reason}");
        assert!(matches!(
            f.service.update_state_service.read_state().await.unwrap(),
            JsonFile::Missing
        ));
        assert_eq!(
            f.service.client_info_service.get().await.unwrap().status,
            ClientUpdateStatus::Failed
        );
    }
}

#[tokio::test]
async fn only_an_update_to_another_version_waits_for_busy_tools_and_parks_them() {
    let f = fixture();
    let busy = f.tool_ops.try_lock("mesh").expect("free tool").mark_busy();

    drop(f.service.reserve(&update(RUNNING)).unwrap());
    assert!(!f.tool_run_manager.is_client_update_pending());

    let err = f.service.reserve(&update(OTHER)).err().unwrap();
    assert!(format!("{err:#}").contains("Tool operation in progress"));
    assert!(f.tool_run_manager.is_client_update_pending());

    drop(busy);
    let other_update = f.service.reserve(&update(OTHER)).unwrap();
    let err = f.service.reserve(&update(RUNNING)).err().unwrap();
    assert!(format!("{err:#}").contains("Update already in progress"));

    drop(other_update);
    let guard = f.service.reserve(&update(RUNNING)).unwrap();
    let launch = f.service.apply(update(RUNNING), guard).await.unwrap();
    assert_eq!(launch, UpdateLaunch::Skipped);
    assert!(
        !f.tool_run_manager.is_client_update_pending(),
        "a skip releases parked tools, like the downgrade skip; a live deferred update parks them again"
    );
}

#[tokio::test]
async fn an_update_waits_for_a_windows_update_install_and_is_marked_pending_first() {
    let f = fixture();
    let install = f.os_update_installs.begin(None);

    let err = f.service.reserve(&update(OTHER)).err().unwrap();

    assert!(format!("{err:#}").contains("Windows update install in progress"));
    assert!(
        f.tool_run_manager.is_client_update_pending(),
        "the mark comes before the check, so an install starting now sees the update"
    );
    drop(install);
    assert!(f.service.reserve(&update(OTHER)).is_ok());
}

#[tokio::test]
async fn an_update_waits_while_windows_is_about_to_restart() {
    let f = fixture();
    f.windows_restart.expect(std::time::Duration::from_secs(60));

    let err = f.service.reserve(&update(OTHER)).err().unwrap();

    assert!(format!("{err:#}").contains("Windows restart in progress"));
    f.windows_restart.set(None);
    assert!(f.service.reserve(&update(OTHER)).is_ok());
}

#[cfg(unix)]
mod staged_version_check {
    use super::*;
    use std::io::Write;

    /// A tar.gz holding a script that answers `--version` with `reported`, padded and stored uncompressed past the minimum download size.
    fn release_archive(target_file_name: &str, reported: &str) -> Vec<u8> {
        let mut script = format!("#!/bin/sh\necho \"openframe-client {reported}\"\nexit 0\n");
        while script.len() < 200 * 1024 {
            script.push_str("# padding to pass the minimum binary size check\n");
        }
        let mut header = tar::Header::new_gnu();
        header.set_size(script.len() as u64);
        header.set_mode(0o644);
        header.set_cksum();
        let mut archive = tar::Builder::new(Vec::new());
        archive
            .append_data(&mut header, target_file_name, script.as_bytes())
            .unwrap();
        let mut gz = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::none());
        gz.write_all(&archive.into_inner().unwrap()).unwrap();
        gz.finish().unwrap()
    }

    #[tokio::test]
    async fn only_a_clear_mismatch_or_a_crash_refuses_the_staged_binary() {
        let dir = tempfile::tempdir().unwrap();
        let expected = Version::parse("1.5.107").unwrap();
        let verdict = |reported: &str| {
            let path = dir.path().join(format!("staged-{reported}"));
            std::fs::write(&path, format!("#!/bin/sh\necho \"{reported}\"\n")).unwrap();
            let expected = expected.clone();
            async move { OpenFrameClientUpdateService::verify_staged_version(&path, &expected).await }
        };

        for reported in ["openframe-client 1.5.103", "openframe-client 1.5.107-rc.1"] {
            let reason = format!("{:#}", verdict(reported).await.expect_err(reported));
            assert!(reason.contains("expected 1.5.107"), "{reason}");
        }
        for reported in ["openframe-client v1.5.107+build.9", "openframe-client dev"] {
            verdict(reported)
                .await
                .unwrap_or_else(|e| panic!("{reported}: {e:#}"));
        }

        let crashing = dir.path().join("staged-crashing");
        std::fs::write(&crashing, "#!/bin/sh\nexit 3\n").unwrap();
        let err = OpenFrameClientUpdateService::verify_staged_version(&crashing, &expected)
            .await
            .unwrap_err();
        assert!(format!("{err:#}").contains("exit status: 3"), "{err:#}");
    }

    fn staged_copies(target_file_name: &str) -> Vec<PathBuf> {
        std::fs::read_dir(get_update_staging_directory())
            .unwrap()
            .filter_map(|e| e.ok().map(|e| e.path()))
            .filter(|p| p.to_string_lossy().ends_with(target_file_name))
            .collect()
    }

    #[tokio::test]
    async fn a_downloaded_build_of_another_version_is_refused_before_the_updater_runs() {
        let f = fixture();
        let target_file_name = format!("openframe-client-{}", Uuid::new_v4());
        let server =
            mock_server_with_body(&[200], release_archive(&target_file_name, "1.5.103")).await;
        let link = format!("{}/openframe-client.tar.gz", server.url);
        let message = update_from("1.5.107", link, &target_file_name);

        let guard = f.service.reserve(&message).unwrap();
        // should the check let the build through, the late busy check still stops it before an updater launches
        let _upgrade = f.package_upgrades.begin();
        let err = f.service.apply(message, guard).await.err().unwrap();

        let reason = format!("{err:#}");
        assert!(reason.contains("reports version 1.5.103"), "{reason}");
        assert!(reason.contains("expected 1.5.107"), "{reason}");
        assert!(staged_copies(&target_file_name).is_empty());
        assert!(matches!(
            f.service.update_state_service.read_state().await.unwrap(),
            JsonFile::Missing
        ));
        assert_eq!(
            f.service.client_info_service.get().await.unwrap().status,
            ClientUpdateStatus::Failed
        );
    }
}

#[cfg(windows)]
fn failed_with_exit_code_1() -> std::process::ExitStatus {
    use std::os::windows::process::ExitStatusExt;
    std::process::ExitStatus::from_raw(1)
}

#[cfg(unix)]
fn failed_with_exit_code_1() -> std::process::ExitStatus {
    use std::os::unix::process::ExitStatusExt;
    std::process::ExitStatus::from_raw(1 << 8)
}

#[tokio::test]
async fn an_updater_that_exits_before_stopping_the_service_reports_its_output_to_the_backend() {
    let exited = || EarlyExitCause::Exited(failed_with_exit_code_1());
    let denied = "Access to the path 'C:\\Program Files\\OpenFrame\\update\\openframe-updater-1.ps1' is denied.";
    let recorded = "Updater failed: Service not found: OpenFrameClient";
    for (phase, cause, output, expected) in [
        (
            UpdatePhase::UpdaterLaunched,
            exited(),
            denied,
            format!("before stopping the service: {denied}"),
        ),
        (
            UpdatePhase::UpdaterLaunched,
            exited(),
            "",
            "before stopping the service".to_string(),
        ),
        (
            UpdatePhase::UpdaterLaunched,
            EarlyExitCause::Hung(std::time::Duration::from_secs(240)),
            "Updater starting",
            "updater was ended after hanging for 240 s before stopping the service: Updater starting".to_string(),
        ),
        (UpdatePhase::Failed, exited(), denied, recorded.to_string()),
    ] {
        let f = fixture();
        let delivery = DeliveryRef {
            delivery_type: CLIENT_UPDATE_DELIVERY_TYPE.to_string(),
            target_id: "machine".to_string(),
            dispatch_id: "d-1".to_string(),
            sequence: Some(1),
        };
        f.store
            .delivery_accept("subject".to_string(), delivery, LedgerState::InFlight)
            .await
            .unwrap();
        f.store
            .delivery_await_restart("d-1".to_string())
            .await
            .unwrap();
        let mut launched = UpdateState::new(OTHER.to_string());
        if phase == UpdatePhase::Failed {
            launched.last_error = Some(recorded.to_string());
        }
        launched.set_phase(phase);
        f.service
            .update_state_service
            .save(&launched)
            .await
            .unwrap();

        f.service
            .handle_updater_early_exit(
                EarlyExit {
                    cause,
                    output: output.to_string(),
                },
                &f._dir.path().join("staged-openframe-client"),
                OTHER,
            )
            .await;

        let keys = f.store.pending_keys().await.unwrap();
        assert_eq!(keys.len(), 1, "one queued delivery result: {keys:?}");
        let payload = f
            .store
            .load_payload(keys[0].0.clone())
            .await
            .unwrap()
            .unwrap();
        let result: DeliveryResultMessage = serde_json::from_slice(&payload).unwrap();
        assert_eq!(result.result, DeliveryResult::Failed);
        let error = result.error.unwrap();
        assert!(error.ends_with(&expected), "{error}");
    }
}

/// An installed `tool` whose supervision is paused by a launched update, and that update's lock.
async fn launched_update(f: &Fixture, tool: &str) -> UpdateGuard {
    InstalledToolsService::new(directories(&f._dir))
        .unwrap()
        .save(InstalledTool {
            tool_agent_id: tool.to_string(),
            ..Default::default()
        })
        .await
        .unwrap();
    let mut launched = UpdateState::new(OTHER.to_string());
    launched.set_phase(UpdatePhase::UpdaterLaunched);
    f.service
        .update_state_service
        .save(&launched)
        .await
        .unwrap();
    let guard = f.service.reserve(&update(OTHER)).unwrap();
    f.tool_run_manager.signal_shutdown();
    guard
}

async fn next_update(f: &Fixture, within_secs: u64) -> UpdateGuard {
    tokio::time::timeout(std::time::Duration::from_secs(within_secs), async {
        loop {
            if let Ok(guard) = f.service.reserve(&update(OTHER)) {
                return guard;
            }
            tokio::time::sleep(std::time::Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("the next update is accepted")
}

#[tokio::test]
async fn after_a_hung_updater_is_ended_the_tools_resume_and_the_next_update_is_accepted() {
    const TOOL: &str = "openframe-hung-updater-test-tool";
    let f = fixture();
    let staged = f._dir.path().join("staged-openframe-client");
    std::fs::write(&staged, b"new").unwrap();
    let guard = launched_update(&f, TOOL).await;
    let (end_updater, updater_ended) = tokio::sync::oneshot::channel();
    let (_, left_running) = tokio::sync::oneshot::channel();

    f.service.watch_updater_exit(
        LaunchedUpdater {
            exit_watch: Some(ExitWatch {
                exit: tokio::spawn(async { updater_ended.await.ok() }),
                left_running,
            }),
        },
        guard,
        staged.clone(),
        OTHER.to_string(),
    );
    assert!(f.service.reserve(&update(OTHER)).is_err());
    assert!(!f.tool_run_manager.supervises(TOOL).await);
    end_updater
        .send(EarlyExit {
            cause: EarlyExitCause::Hung(std::time::Duration::from_secs(240)),
            output: String::new(),
        })
        .ok()
        .unwrap();

    drop(next_update(&f, 10).await);
    assert!(f.tool_run_manager.supervises(TOOL).await);
    assert!(!staged.exists());
}

#[cfg(windows)]
#[tokio::test]
async fn while_the_updater_is_stuck_stopping_the_service_the_tools_run_and_the_lock_is_held() {
    const TOOL: &str = "openframe-stuck-updater-test-tool";
    let f = fixture();
    let guard = launched_update(&f, TOOL).await;
    let dir = f._dir.path().join("updater");
    let (launched, release) =
        crate::platform::updater_launcher::launch_updater_blocked_in_stop(&dir).await;

    f.service.watch_updater_exit(
        launched,
        guard,
        dir.join("update").join("openframe-client.exe"),
        OTHER.to_string(),
    );
    tokio::time::timeout(std::time::Duration::from_secs(60), async {
        while !f.tool_run_manager.supervises(TOOL).await {
            tokio::time::sleep(std::time::Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("the tools resume while the updater is stuck");
    tokio::time::sleep(std::time::Duration::from_secs(2)).await;
    assert!(f.service.reserve(&update(OTHER)).is_err());

    std::fs::write(&release, "").unwrap();
    drop(next_update(&f, 60).await);
    assert!(f.tool_run_manager.supervises(TOOL).await);
}
