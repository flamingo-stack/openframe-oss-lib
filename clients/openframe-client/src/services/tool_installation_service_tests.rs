use super::*;
use crate::platform::DmgExtractor;
use crate::services::tool_ops::ToolOps;
use crate::services::{
    InitialConfigurationService, NatsMessagePublisher, ToolConnectionMessagePublisher,
};
use crate::test_support::{connection_manager, status_outbox};

fn service(dir: &std::path::Path) -> ToolInstallationService {
    let directories =
        DirectoryManager::with_custom_dirs(dir.join("logs"), dir.join("app"), dir.join("secured"));
    let config = AgentConfigurationService::new(directories.clone()).unwrap();
    let initial = InitialConfigurationService::new(directories.clone()).unwrap();
    let resolver =
        ToolCommandParamsResolver::new(directories.clone(), initial.clone(), config.clone(), false);
    let installed_tools = InstalledToolsService::new(directories.clone()).unwrap();
    let connections = ToolConnectionService::new(directories.clone()).unwrap();
    let tool_ops = ToolOps::default();
    let publisher = NatsMessagePublisher::new(connection_manager(
        "nats://127.0.0.1:9".into(),
        &directories,
        &config,
    ));
    ToolInstallationService::new(
        GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
        ToolApiClient::new(
            reqwest::Client::new(),
            "http://127.0.0.1:9".into(),
            config.clone(),
        ),
        resolver.clone(),
        ToolUrlParamsResolver::new(initial),
        installed_tools.clone(),
        directories.clone(),
        ToolRunManager::new(
            installed_tools.clone(),
            resolver.clone(),
            ToolKillService::new(),
            tool_ops.clone(),
        ),
        ToolConnectionProcessingManager::new(
            installed_tools,
            resolver,
            ToolConnectionMessagePublisher::new(publisher.clone()),
            config.clone(),
            connections.clone(),
            tool_ops,
        ),
        config,
        InstalledAgentMessagePublisher::new(status_outbox(publisher, &directories).0),
        connections,
    )
}

#[tokio::test(start_paused = true)]
async fn installs_wait_for_a_stopped_tool_to_settle() {
    let dir = tempfile::tempdir().unwrap();
    let service = service(dir.path());

    let started = tokio::time::Instant::now();
    service.settle(std::time::Duration::from_secs(2)).await;
    assert!(started.elapsed() >= std::time::Duration::from_secs(2));

    let service = service.without_settle_for_tests();
    let started = tokio::time::Instant::now();
    service.settle(std::time::Duration::from_secs(2)).await;
    assert_eq!(started.elapsed(), std::time::Duration::ZERO);
}

#[cfg(windows)]
const PLANTED_TOOL: &str = "planted-tool";
#[cfg(windows)]
static REAL_OSQUERYD: [u8; 150 * 1024] = [7; 150 * 1024];

// A first install into a tool folder a user filled before the lock, with `version.dll` held open without delete sharing if `hold`.
#[cfg(windows)]
async fn install_into_planted_folder(
    dir: &std::path::Path,
    hold: bool,
) -> (Result<()>, ToolInstallationService, ToolInstallationMessage) {
    use crate::test_support::{agent_bytes, mock_server_with_body, release_archive};
    use serde_json::json;
    use std::os::windows::fs::OpenOptionsExt;
    use windows::Win32::Storage::FileSystem::{FILE_SHARE_READ, FILE_SHARE_WRITE};

    let service = service(dir).without_settle_for_tests();
    let folder = dir.join("app").join(PLANTED_TOOL);
    std::fs::create_dir_all(&folder).unwrap();
    std::fs::write(folder.join("osqueryd.exe"), "planted").unwrap();
    std::fs::write(folder.join("version.dll"), "planted").unwrap();
    let (agent_file, agent_archive) = release_archive(&[("agent.exe", &agent_bytes())]);
    let release = mock_server_with_body(&[200], agent_archive).await;
    let (asset_file, asset_archive) = release_archive(&[("osqueryd.exe", &REAL_OSQUERYD)]);
    let asset = mock_server_with_body(&[200], asset_archive).await;
    let download = |file: &str, entry: &str, url: &str| json!([{"os": "windows", "fileName": file, "agentFileName": entry, "link": format!("{url}/{file}"), "installationType": "STANDARD"}]);
    let message: ToolInstallationMessage = serde_json::from_value(json!({
        "toolAgentId": PLANTED_TOOL,
        "toolId": "planted-tool-server",
        "toolType": "",
        "version": "1.0.0",
        "reinstall": false,
        "downloadConfigurations": download(agent_file, "agent.exe", &release.url),
        "runCommandArgs": [],
        "assets": [{
            "id": "osqueryd",
            "localFilenameConfiguration": [{"filename": "osqueryd", "os": "windows"}],
            "source": "GITHUB",
            "executable": true,
            "downloadConfigurations": download(asset_file, "osqueryd.exe", &asset.url),
        }],
    }))
    .unwrap();

    let _held = hold.then(|| {
        std::fs::OpenOptions::new()
            .read(true)
            .share_mode((FILE_SHARE_READ | FILE_SHARE_WRITE).0)
            .open(folder.join("version.dll"))
            .unwrap()
    });

    (
        service.install_inner(message.clone()).await,
        service,
        message,
    )
}

#[cfg(windows)]
#[tokio::test]
async fn a_first_install_starts_from_an_empty_tool_folder() {
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().join("app").join(PLANTED_TOOL);

    install_into_planted_folder(dir.path(), false)
        .await
        .0
        .unwrap();

    assert_eq!(
        std::fs::read(folder.join("osqueryd.exe")).unwrap(),
        REAL_OSQUERYD
    );
    assert!(!folder.join("version.dll").exists());
}

#[cfg(windows)]
#[tokio::test]
async fn a_first_install_fails_over_a_tool_folder_it_cannot_empty() {
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().join("app").join(PLANTED_TOOL);

    let (result, service, message) = install_into_planted_folder(dir.path(), true).await;

    assert!(result.is_err());
    assert!(folder.join("version.dll").exists());
    assert_ne!(
        std::fs::read(folder.join("osqueryd.exe")).ok().as_deref(),
        Some(&REAL_OSQUERYD[..])
    );
    assert!(!service
        .directory_manager
        .get_agent_path(PLANTED_TOOL)
        .exists());
    // The backend runs the install again; with the holder gone it goes through.
    service.install_inner(message).await.unwrap();
    assert_eq!(
        std::fs::read(folder.join("osqueryd.exe")).unwrap(),
        REAL_OSQUERYD
    );
}

// A copy of ping running for minutes from `exe`, killed when dropped.
#[cfg(windows)]
fn run_from(exe: &std::path::Path) -> tokio::process::Child {
    let ping =
        std::path::Path::new(&std::env::var("SystemRoot").unwrap()).join(r"System32\PING.EXE");
    std::fs::copy(ping, exe).unwrap();
    tokio::process::Command::new(exe)
        .args(["-n", "600", "127.0.0.1"])
        .stdout(std::process::Stdio::null())
        .kill_on_drop(true)
        .spawn()
        .unwrap()
}

#[cfg(windows)]
#[tokio::test]
async fn a_first_install_stops_what_runs_from_the_tool_folder() {
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().join("app").join(PLANTED_TOOL);
    std::fs::create_dir_all(&folder).unwrap();
    let mut leftover = run_from(&folder.join("leftover.exe"));

    install_into_planted_folder(dir.path(), false)
        .await
        .0
        .unwrap();

    assert!(leftover.try_wait().unwrap().is_some());
    assert!(!folder.join("leftover.exe").exists());
}

#[cfg(windows)]
#[tokio::test]
async fn a_first_install_acts_through_no_held_link_at_or_in_the_tool_folder() {
    use std::os::windows::fs::OpenOptionsExt;
    use std::process::Command;
    use windows::Win32::Storage::FileSystem::{
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_SHARE_READ, FILE_SHARE_WRITE,
    };

    for inside in [false, true] {
        let dir = tempfile::tempdir().unwrap();
        let target = dir.path().join("target");
        std::fs::create_dir_all(&target).unwrap();
        std::fs::write(target.join("victim.txt"), "x").unwrap();
        // A non-admin owner, so a takeown through the link would show.
        assert!(Command::new("icacls")
            .arg(&target)
            .args(["/setowner", "*S-1-5-32-545", "/T"])
            .status()
            .unwrap()
            .success());
        let mut shell = run_from(&target.join("shell.exe"));
        let acls = || {
            [target.clone(), target.join("victim.txt")].map(|path| {
                let script = format!("(Get-Acl -LiteralPath '{}').Sddl", path.display());
                Command::new("powershell")
                    .args(["-NoProfile", "-Command", &script])
                    .output()
                    .unwrap()
                    .stdout
            })
        };
        let before = acls();
        let folder = dir.path().join("app").join(PLANTED_TOOL);
        let link = if inside { folder.join("link") } else { folder };
        std::fs::create_dir_all(link.parent().unwrap()).unwrap();
        assert!(Command::new("cmd")
            .args(["/c", "mklink", "/J"])
            .arg(&link)
            .arg(&target)
            .status()
            .unwrap()
            .success());
        let _held = std::fs::OpenOptions::new()
            .read(true)
            .share_mode((FILE_SHARE_READ | FILE_SHARE_WRITE).0)
            .custom_flags((FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT).0)
            .open(&link)
            .unwrap();

        let (result, _, _) = install_into_planted_folder(dir.path(), false).await;

        assert!(result.is_err(), "inside: {inside}");
        assert_eq!(acls(), before, "inside: {inside}");
        assert!(shell.try_wait().unwrap().is_none(), "inside: {inside}");
        shell.kill().await.unwrap();
    }
}
