// Suspension only exists where self-uninstall is supported.
#![cfg(any(target_os = "macos", target_os = "windows"))]

use super::*;
use crate::services::os_updates::update::WindowsInstalls;
use crate::test_support::directories;
use crate::utils::in_progress::InProgress;

struct Fixture {
    _dir: tempfile::TempDir,
    marker: PathBuf,
    service: Arc<DeactivationService>,
    commands: mpsc::UnboundedReceiver<DeactivationCommand>,
}

impl Fixture {
    fn new() -> Self {
        let dir = tempfile::tempdir().unwrap();
        let dm = directories(&dir);
        std::fs::create_dir_all(dm.secured_dir()).unwrap();
        let service = DeactivationService::new(&dm);
        let commands = service.commands_rx.lock().unwrap().take().unwrap();
        Self {
            marker: marker_path(dm.secured_dir()),
            _dir: dir,
            service,
            commands,
        }
    }

    async fn feed(&self, status: StatusCode, times: usize) {
        for _ in 0..times {
            self.service.on_gateway_status(status).await;
        }
    }

    fn sent(&mut self) -> Vec<DeactivationCommand> {
        std::iter::from_fn(|| self.commands.try_recv().ok()).collect()
    }

    async fn probe_delays_secs(&self, count: usize) -> Vec<u64> {
        let mut secs = Vec::new();
        for _ in 0..count {
            secs.push(self.service.next_probe_delay().await.as_secs());
        }
        secs
    }
}

#[tokio::test]
async fn repeated_403s_pause_without_a_gone_marker() {
    let mut fx = Fixture::new();
    fx.feed(StatusCode::FORBIDDEN, 4).await;
    for transient in [
        StatusCode::UNAUTHORIZED,
        StatusCode::TOO_MANY_REQUESTS,
        StatusCode::BAD_GATEWAY,
    ] {
        fx.feed(transient, 1).await;
    }
    assert!(!fx.service.is_suspended(), "four stay healthy");

    fx.feed(StatusCode::FORBIDDEN, 1).await;
    assert!(fx.service.is_suspended(), "the fifth pauses");
    assert_eq!(fx.sent(), [DeactivationCommand::StopTools]);
    assert!(!fx.marker.exists(), "no tenant-gone marker");
}

#[tokio::test]
async fn a_403_the_fallback_recovers_from_never_pauses() {
    let mut fx = Fixture::new();
    for _ in 0..10 {
        fx.feed(StatusCode::FORBIDDEN, 1).await;
        fx.feed(StatusCode::OK, 1).await;
    }
    assert!(!fx.service.is_suspended());
    assert!(fx.sent().is_empty());
}

#[tokio::test]
async fn first_success_ends_a_403_pause_and_restarts_the_tools() {
    let mut fx = Fixture::new();
    fx.feed(StatusCode::FORBIDDEN, 5).await;
    assert!(fx.service.is_suspended());
    fx.feed(StatusCode::UNAUTHORIZED, 3).await;
    fx.feed(StatusCode::TOO_MANY_REQUESTS, 3).await;
    fx.feed(StatusCode::BAD_GATEWAY, 3).await;
    assert!(fx.service.is_suspended(), "401, 429 and 5xx are transient");

    fx.feed(StatusCode::OK, 1).await;
    assert!(!fx.service.is_suspended());
    assert_eq!(
        fx.sent(),
        [
            DeactivationCommand::StopTools,
            DeactivationCommand::RestartTools
        ]
    );
}

#[tokio::test]
async fn a_pause_probes_back_off_up_to_ten_minutes() {
    for status in [StatusCode::FORBIDDEN, StatusCode::GONE] {
        let fx = Fixture::new();
        fx.feed(status, 5).await;
        assert!(fx.service.is_suspended(), "{status}");
        assert_eq!(
            fx.marker.exists(),
            status == StatusCode::GONE,
            "{status}: tenant-gone marker"
        );
        assert_eq!(
            fx.probe_delays_secs(7).await,
            [60, 120, 240, 480, 600, 600, 600],
            "{status}"
        );
    }
}

#[cfg(unix)]
#[tokio::test]
async fn the_tenant_gone_marker_is_owner_only() {
    use std::os::unix::fs::PermissionsExt;
    let fx = Fixture::new();

    fx.feed(StatusCode::GONE, 5).await;

    let mode = std::fs::metadata(&fx.marker).unwrap().permissions().mode();
    assert_eq!(mode & 0o777, 0o600);
}

#[tokio::test]
async fn a_410_during_a_403_pause_starts_the_gone_clock() {
    let fx = Fixture::new();
    fx.feed(StatusCode::FORBIDDEN, 5).await;
    fx.feed(StatusCode::GONE, 1).await;
    assert!(fx.marker.exists());
}

#[tokio::test]
async fn a_403_pause_needs_five_410s_to_uninstall_past_the_gone_deadline() {
    let Some(started) = Instant::now().checked_sub(POST_RESTART_GRACE) else {
        return;
    };
    let mut fx = Fixture::new();
    {
        let mut st = fx.service.state.lock().await;
        st.process_started = started;
        let past_deadline = UNINSTALL_AFTER + Duration::from_secs(60);
        st.gone_since = Some(Utc::now() - chrono::Duration::from_std(past_deadline).unwrap());
    }

    fx.feed(StatusCode::FORBIDDEN, 5).await;
    fx.feed(StatusCode::GONE, 1).await;
    assert_eq!(
        fx.sent(),
        [DeactivationCommand::StopTools],
        "one 410 after a 403 pause uninstalled"
    );

    fx.feed(StatusCode::GONE, 4).await;
    assert_eq!(fx.sent(), [DeactivationCommand::Uninstall]);
}

static LAUNCHES: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
static FAILED_LAUNCHES: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
static LAUNCHES_AFTER_RESTART: std::sync::atomic::AtomicUsize =
    std::sync::atomic::AtomicUsize::new(0);

fn launched_after_restart(_: &Path) -> anyhow::Result<()> {
    LAUNCHES_AFTER_RESTART.fetch_add(1, Ordering::SeqCst);
    Ok(())
}

static LAUNCHES_AFTER_RUNTIME: std::sync::atomic::AtomicUsize =
    std::sync::atomic::AtomicUsize::new(0);

fn launched_after_runtime(_: &Path) -> anyhow::Result<()> {
    LAUNCHES_AFTER_RUNTIME.fetch_add(1, Ordering::SeqCst);
    Ok(())
}

fn launched(_: &Path) -> anyhow::Result<()> {
    LAUNCHES.fetch_add(1, Ordering::SeqCst);
    Ok(())
}

fn cannot_launch(_: &Path) -> anyhow::Result<()> {
    FAILED_LAUNCHES.fetch_add(1, Ordering::SeqCst);
    anyhow::bail!("spawn refused")
}

fn tool_run_manager(dm: &DirectoryManager) -> ToolRunManager {
    use crate::services::tool_ops::ToolOps;
    use crate::services::{
        AgentConfigurationService, InitialConfigurationService, InstalledToolsService,
        ToolCommandParamsResolver, ToolKillService,
    };

    std::fs::create_dir_all(dm.secured_dir()).unwrap();
    let config = AgentConfigurationService::new(dm.clone()).unwrap();
    let initial = InitialConfigurationService::new(dm.clone()).unwrap();
    ToolRunManager::new(
        InstalledToolsService::new(dm.clone()).unwrap(),
        ToolCommandParamsResolver::new(dm.clone(), initial, config, false),
        ToolKillService::new(),
        ToolOps::default(),
    )
}

#[tokio::test(start_paused = true)]
async fn the_self_uninstall_stops_new_installs_waits_for_the_running_one_then_launches_once() {
    let dir = tempfile::tempdir().unwrap();
    let dm = directories(&dir);
    let service = DeactivationService::new(&dm);
    let installs = WindowsInstalls::default();
    let uninstall_wanted = Latch::default();
    let install = installs.begin(None);
    service.start(
        tool_run_manager(&dm),
        installs.view(),
        InProgress::default().view(),
        uninstall_wanted.clone(),
        WindowsRestart::default(),
        launched,
    );

    service.request_uninstall().await;
    let latch = uninstall_wanted.clone();
    crate::test_support::wait_until(move || latch.is_set()).await;
    tokio::time::sleep(Duration::from_secs(60)).await;
    assert_eq!(
        LAUNCHES.load(Ordering::SeqCst),
        0,
        "not while Windows installs"
    );

    drop(install);
    crate::test_support::wait_until(|| LAUNCHES.load(Ordering::SeqCst) == 1).await;
    tokio::time::sleep(Duration::from_secs(60)).await;
    assert_eq!(LAUNCHES.load(Ordering::SeqCst), 1);
    assert!(
        uninstall_wanted.is_set(),
        "nothing may start under the uninstall"
    );
}

#[tokio::test(start_paused = true)]
async fn the_self_uninstall_waits_for_the_windows_restart_the_agent_asked_for() {
    let dir = tempfile::tempdir().unwrap();
    let dm = directories(&dir);
    let service = DeactivationService::new(&dm);
    let restart = WindowsRestart::default();
    restart.expect(Duration::from_secs(60));
    service.start(
        tool_run_manager(&dm),
        WindowsInstalls::default().view(),
        InProgress::default().view(),
        Latch::default(),
        restart.clone(),
        launched_after_restart,
    );

    service.request_uninstall().await;
    tokio::time::sleep(Duration::from_secs(60)).await;
    assert_eq!(
        LAUNCHES_AFTER_RESTART.load(Ordering::SeqCst),
        0,
        "not while Windows is about to restart"
    );

    restart.set(None);
    crate::test_support::wait_until(|| LAUNCHES_AFTER_RESTART.load(Ordering::SeqCst) == 1).await;
}

#[tokio::test(start_paused = true)]
async fn the_self_uninstall_waits_for_a_running_runtime_install() {
    let dir = tempfile::tempdir().unwrap();
    let dm = directories(&dir);
    let service = DeactivationService::new(&dm);
    let runtime_installs = InProgress::default();
    let install = runtime_installs.begin();
    service.start(
        tool_run_manager(&dm),
        WindowsInstalls::default().view(),
        runtime_installs.view(),
        Latch::default(),
        WindowsRestart::default(),
        launched_after_runtime,
    );

    service.request_uninstall().await;
    tokio::time::sleep(Duration::from_secs(60)).await;
    assert_eq!(
        LAUNCHES_AFTER_RUNTIME.load(Ordering::SeqCst),
        0,
        "not while a runtime installs"
    );

    drop(install);
    crate::test_support::wait_until(|| LAUNCHES_AFTER_RUNTIME.load(Ordering::SeqCst) == 1).await;
}

#[tokio::test(start_paused = true)]
async fn a_self_uninstall_that_cannot_launch_lets_updates_go_on() {
    let dir = tempfile::tempdir().unwrap();
    let dm = directories(&dir);
    let service = DeactivationService::new(&dm);
    let uninstall_wanted = Latch::default();
    service.start(
        tool_run_manager(&dm),
        WindowsInstalls::default().view(),
        InProgress::default().view(),
        uninstall_wanted.clone(),
        WindowsRestart::default(),
        cannot_launch,
    );

    service.request_uninstall().await;
    tokio::time::sleep(Duration::from_secs(10 * 60)).await;

    assert_eq!(FAILED_LAUNCHES.load(Ordering::SeqCst), 3);
    assert!(!uninstall_wanted.is_set());
}
