use super::{launchable_gui_app, shutdown_break, ClientUpdatePendingFlag, ToolRunManager};
use crate::models::{Installation, InstalledTool, ToolRecordState};
use crate::platform::DirectoryManager;
use crate::services::tactical_cleanup_service::TACTICAL_TOOL_AGENT_ID;
use crate::services::{
    AgentConfigurationService, InitialConfigurationService, InstalledToolsService,
    ToolCommandParamsResolver, ToolKillService, ToolOps,
};
use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;
use tempfile::TempDir;
use tokio::sync::RwLock;

const LONG_TTL: Duration = Duration::from_secs(3600);

#[tokio::test]
async fn work_longer_than_the_ttl_stays_pending() {
    let flag = ClientUpdatePendingFlag::default();
    let ttl = Duration::from_millis(100);
    // a client download three TTLs long, renewing the mark every 20 ms
    flag.keep_marked(Duration::from_millis(20), tokio::time::sleep(ttl * 3))
        .await;
    assert!(flag.is_pending(ttl));
}

#[test]
fn not_pending_before_first_mark() {
    let flag = ClientUpdatePendingFlag::default();
    assert!(!flag.is_pending(LONG_TTL));
}

#[test]
fn pending_after_mark_within_ttl() {
    let flag = ClientUpdatePendingFlag::default();
    flag.mark();
    assert!(flag.is_pending(LONG_TTL));
}

#[test]
fn expired_when_ttl_elapsed() {
    let flag = ClientUpdatePendingFlag::default();
    flag.mark();
    assert!(!flag.is_pending(Duration::ZERO));
}

#[tokio::test]
async fn remark_refreshes_the_ttl() {
    let flag = ClientUpdatePendingFlag::default();
    flag.mark();
    tokio::time::sleep(Duration::from_millis(30)).await;
    assert!(!flag.is_pending(Duration::from_millis(10)));
    flag.mark();
    assert!(flag.is_pending(Duration::from_millis(10)));
}

#[test]
fn clones_share_state() {
    let flag = ClientUpdatePendingFlag::default();
    let clone = flag.clone();
    clone.mark();
    assert!(flag.is_pending(LONG_TTL));
}

#[tokio::test]
async fn shutdown_break_drops_supervision_only_once_signalled() {
    let shutting_down = AtomicBool::new(false);
    let running_tools = RwLock::new(HashSet::from(["mesh".to_string()]));
    assert!(!shutdown_break(&shutting_down, &running_tools, "mesh").await);
    assert!(running_tools.read().await.contains("mesh"));

    shutting_down.store(true, Ordering::Release);
    assert!(shutdown_break(&shutting_down, &running_tools, "mesh").await);
    assert!(!running_tools.read().await.contains("mesh"));
}

#[test]
fn clear_releases_the_flag() {
    let flag = ClientUpdatePendingFlag::default();
    flag.mark();
    assert!(flag.is_pending(LONG_TTL));
    flag.clear();
    assert!(!flag.is_pending(LONG_TTL));
}

#[test]
fn the_view_follows_the_flag() {
    let flag = ClientUpdatePendingFlag::default();
    let view = flag.view();
    assert!(!view.is_pending());

    flag.mark();
    assert!(view.is_pending());

    flag.clear();
    assert!(!view.is_pending());
}

fn gui_app_record(state: ToolRecordState) -> InstalledTool {
    InstalledTool {
        tool_agent_id: "openframe-chat".to_string(),
        installation: Installation::GuiApp {
            executable_path: "/Applications/OpenFrame.app/Contents/MacOS/openframe-chat".into(),
            bundle_id: Some("com.openframe.chat".into()),
        },
        state,
        ..Default::default()
    }
}

#[test]
fn an_installed_gui_app_is_launchable() {
    let tool = launchable_gui_app(Some(gui_app_record(ToolRecordState::Installed)));
    assert_eq!(
        tool.map(|t| t.tool_agent_id).as_deref(),
        Some("openframe-chat")
    );
}

#[test]
fn a_missing_record_is_not_launchable() {
    assert!(launchable_gui_app(None).is_none());
}

#[test]
fn a_record_still_installing_is_not_launchable() {
    assert!(launchable_gui_app(Some(gui_app_record(ToolRecordState::Installing))).is_none());
}

#[test]
fn a_standard_record_is_not_launchable() {
    let standard = InstalledTool {
        installation: Installation::Standard {
            executable_path: Some("agent".into()),
        },
        ..gui_app_record(ToolRecordState::Installed)
    };
    assert!(launchable_gui_app(Some(standard)).is_none());
}

#[cfg(any(windows, target_os = "macos"))]
#[test]
fn chat_always_launches_in_background() {
    use super::gui_launch_flag;
    use crate::models::CHAT_TOOL_AGENT_ID;

    assert_eq!(gui_launch_flag(CHAT_TOOL_AGENT_ID), Some("--background"));
    assert_eq!(gui_launch_flag("other-tool"), None);
}

#[cfg(windows)]
#[tokio::test]
#[ignore = "needs admin: writes HKLM; run in a Windows VM as SYSTEM"]
async fn the_chat_launch_copies_follow_token_key_free_both_ways() {
    use crate::utils::windows_helpers::{register_autorun, unregister_autorun, write_app_config};

    let chat_id = format!("openframe-test-chat-{}", std::process::id());
    let dir = TempDir::new().unwrap();
    let directories = crate::test_support::directories(&dir);
    let installed = InstalledToolsService::new(directories.clone()).unwrap();
    let with_key: Vec<String> = ["--serverUrl", "s", "--openframe-secret", "K"]
        .map(String::from)
        .into();
    installed
        .save(InstalledTool {
            tool_agent_id: chat_id.clone(),
            installation: Installation::GuiApp {
                executable_path: "openframe-chat.exe".into(),
                bundle_id: None,
            },
            state: ToolRecordState::Installed,
            run_command_args: with_key.clone(),
            ..Default::default()
        })
        .await
        .unwrap();
    let manager = |token_key_free| {
        ToolRunManager::new(
            installed.clone(),
            ToolCommandParamsResolver::new(
                directories.clone(),
                InitialConfigurationService::new(directories.clone()).unwrap(),
                AgentConfigurationService::new(directories.clone()).unwrap(),
                token_key_free,
            ),
            ToolKillService::new(),
            ToolOps::default(),
        )
    };
    let hklm = winreg::RegKey::predef(winreg::enums::HKEY_LOCAL_MACHINE);
    let config = format!(r"SOFTWARE\OpenFrame\{chat_id}");
    let copies = || {
        let run: String = hklm
            .open_subkey(r"Software\Microsoft\Windows\CurrentVersion\Run")
            .and_then(|key| key.get_value(&chat_id))
            .unwrap();
        let secret = hklm
            .open_subkey(&config)
            .and_then(|key| key.get_value::<String, _>("openframe-secret"))
            .ok();
        (run, secret)
    };
    register_autorun(&chat_id, "openframe-chat.exe", &with_key).unwrap();
    write_app_config(&chat_id, &with_key).unwrap();

    manager(true).align_chat_token_key(&chat_id).await.unwrap();
    let (run_on, secret_on) = copies();
    manager(false).align_chat_token_key(&chat_id).await.unwrap();
    let (run_off, secret_off) = copies();
    unregister_autorun(&chat_id);
    let _ = hklm.delete_subkey_all(&config);

    assert!(run_on.ends_with("--serverUrl s"), "{run_on}");
    assert_eq!(secret_on, None);
    assert!(run_off.ends_with("--openframe-secret K"), "{run_off}");
    assert_eq!(secret_off.as_deref(), Some("K"));
}

const FLEET: &str = "fleetmdm-agent";

struct RepairFixture {
    _dir: TempDir,
    directory_manager: DirectoryManager,
    installed_tools: InstalledToolsService,
    manager: ToolRunManager,
}

fn repair_fixture() -> RepairFixture {
    let dir = TempDir::new().unwrap();
    // The real path, so it matches the executable path the OS reports (macOS /private, Windows long names)
    let root = &PathBuf::from(
        dir.path()
            .canonicalize()
            .unwrap()
            .to_string_lossy()
            .trim_start_matches(r"\\?\")
            .to_string(),
    );
    let directory_manager = DirectoryManager::with_custom_dirs(
        root.join("logs"),
        root.join("app_support"),
        root.join("secured"),
    );
    let installed_tools = InstalledToolsService::new(directory_manager.clone()).unwrap();
    let manager = ToolRunManager::new(
        installed_tools.clone(),
        ToolCommandParamsResolver::new(
            directory_manager.clone(),
            InitialConfigurationService::new(directory_manager.clone()).unwrap(),
            AgentConfigurationService::new(directory_manager.clone()).unwrap(),
            false,
        ),
        ToolKillService::new(),
        ToolOps::default(),
    );
    RepairFixture {
        _dir: dir,
        directory_manager,
        installed_tools,
        manager,
    }
}

async fn fleet_left_installing(f: &RepairFixture) {
    f.installed_tools
        .save(InstalledTool {
            tool_agent_id: FLEET.to_string(),
            run_command_args: vec![
                "--openframe-osquery-path".to_string(),
                "${client.assetPath.osqueryd}".to_string(),
            ],
            installation: Installation::Standard {
                executable_path: None,
            },
            state: ToolRecordState::Installing,
            ..Default::default()
        })
        .await
        .unwrap();
    std::fs::create_dir_all(f.directory_manager.get_tool_folder(FLEET)).unwrap();
    std::fs::write(f.directory_manager.get_agent_path(FLEET), b"orbit").unwrap();
}

async fn state_after_startup_repair(f: &RepairFixture) -> ToolRecordState {
    assert!(f.manager.try_mark_running(FLEET).await);
    f.manager.run().await.unwrap();
    f.installed_tools
        .get_by_tool_agent_id(FLEET)
        .await
        .unwrap()
        .expect("record kept")
        .state
}

#[tokio::test]
async fn a_record_left_installing_without_the_asset_its_command_launches_stays_installing() {
    let f = repair_fixture();
    fleet_left_installing(&f).await;

    assert_eq!(
        state_after_startup_repair(&f).await,
        ToolRecordState::Installing
    );
}

#[tokio::test]
async fn a_record_left_installing_with_its_binary_and_assets_is_marked_installed() {
    let f = repair_fixture();
    fleet_left_installing(&f).await;
    std::fs::write(
        f.directory_manager.get_asset_path(FLEET, "osqueryd", true),
        b"osqueryd",
    )
    .unwrap();

    assert_eq!(
        state_after_startup_repair(&f).await,
        ToolRecordState::Installed
    );
}

#[tokio::test]
async fn the_decommissioned_tactical_agent_is_never_started() {
    let f = repair_fixture();
    f.installed_tools
        .save(InstalledTool {
            tool_agent_id: TACTICAL_TOOL_AGENT_ID.to_string(),
            ..Default::default()
        })
        .await
        .unwrap();

    f.manager.run().await.unwrap();

    assert!(
        f.manager.try_mark_running(TACTICAL_TOOL_AGENT_ID).await,
        "a run loop supervises it"
    );
}

const SLEEPING_HELPER: &str = "services::tool_kill_service::tests::sleeping_helper";
const BOUND: Duration = Duration::from_secs(30);

fn running_from(exe: &Path) -> Vec<u32> {
    use sysinfo::{ProcessRefreshKind, System, UpdateKind};
    let mut sys = System::new();
    sys.refresh_processes_specifics(ProcessRefreshKind::new().with_exe(UpdateKind::Always));
    let target = exe.to_string_lossy().to_lowercase();
    sys.processes()
        .iter()
        .filter(|(_, p)| {
            p.exe()
                .is_some_and(|e| e.to_string_lossy().to_lowercase() == target)
        })
        .map(|(pid, _)| pid.as_u32())
        .collect()
}

fn within(bound: Duration, done: impl Fn() -> bool) -> bool {
    let deadline = std::time::Instant::now() + bound;
    while !done() {
        if std::time::Instant::now() >= deadline {
            return false;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    true
}

/// Starts `exe` through a shell that exits at once, so the process is left without a live parent.
fn start_orphan(exe: &Path) {
    #[cfg(unix)]
    let mut command = {
        let mut command = Command::new("sh");
        command.arg("-c").arg(format!(
            "'{}' --ignored --exact {SLEEPING_HELPER} >/dev/null 2>&1 &",
            exe.display()
        ));
        command
    };
    #[cfg(windows)]
    let mut command = {
        let mut command = Command::new("powershell");
        command.args([
            "-NoProfile",
            "-Command",
            &format!(
                "Start-Process -FilePath '{}' -ArgumentList '--ignored','--exact','{SLEEPING_HELPER}' -WindowStyle Hidden",
                exe.display()
            ),
        ]);
        command
    };
    let status = command
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .expect("run the launcher");
    assert!(status.success(), "the launcher failed");
}

#[tokio::test]
async fn stop_all_stops_an_osqueryd_its_fleet_agent_left_behind() {
    let f = repair_fixture();
    let tool_id = "stop-all-test-fleet";
    f.installed_tools
        .save(InstalledTool {
            tool_agent_id: tool_id.to_string(),
            run_command_args: vec![
                "--openframe-osquery-path".to_string(),
                "${client.assetPath.osqueryd}".to_string(),
            ],
            installation: Installation::Standard {
                executable_path: None,
            },
            ..Default::default()
        })
        .await
        .unwrap();
    let osqueryd = f
        .directory_manager
        .get_asset_path(tool_id, "osqueryd", true);
    std::fs::create_dir_all(osqueryd.parent().unwrap()).unwrap();
    std::fs::copy(std::env::current_exe().unwrap(), &osqueryd).unwrap();
    start_orphan(&osqueryd);
    assert!(
        within(BOUND, || !running_from(&osqueryd).is_empty()),
        "the orphaned osqueryd should be running"
    );

    f.manager.stop_all().await.unwrap();
    let stopped = within(BOUND, || running_from(&osqueryd).is_empty());
    for pid in running_from(&osqueryd) {
        let _ = crate::platform::process_kill::terminate(pid);
    }

    assert!(
        stopped,
        "an osqueryd left behind by its Fleet agent outlived stop_all"
    );
}
