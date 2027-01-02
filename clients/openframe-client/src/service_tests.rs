use super::UninstallPlan;

#[test]
fn a_reinstall_neither_deregisters_nor_leaves_mdm() {
    assert_eq!(
        UninstallPlan::for_reinstall_flag(Some("1")),
        UninstallPlan {
            deregister: false,
            leave_mdm: false
        }
    );
}

#[test]
fn an_uninstall_deregisters_and_leaves_mdm() {
    for flag in [None, Some("0"), Some(""), Some("true")] {
        assert_eq!(
            UninstallPlan::for_reinstall_flag(flag),
            UninstallPlan {
                deregister: true,
                leave_mdm: true
            },
            "{flag:?}"
        );
    }
}

#[cfg(windows)]
#[tokio::test]
async fn install_empties_secured_after_the_lock() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("root");
    let secured = root.join("secured");
    std::fs::create_dir_all(secured.join("planted")).unwrap();
    std::fs::write(secured.join("planted").join("x.dll"), "").unwrap();
    for file in ["installed_tools.json", "initial_config.json"] {
        std::fs::write(secured.join(file), "{}").unwrap();
    }
    let directories = crate::platform::DirectoryManager::with_custom_dirs(
        root.join("logs"),
        root.clone(),
        secured.clone(),
    );

    // Needs elevation, as the service and CI have.
    super::Service::prepare_data_folder(&directories)
        .await
        .unwrap();

    assert_eq!(std::fs::read_dir(&secured).unwrap().count(), 0);
}

#[cfg(windows)]
#[tokio::test(start_paused = true)]
async fn install_empties_secured_around_what_a_leftover_tool_or_runtime_install_holds() {
    use std::os::windows::fs::OpenOptionsExt;
    use windows::Win32::Storage::FileSystem::{FILE_SHARE_READ, FILE_SHARE_WRITE};

    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("root");
    let secured = root.join("secured");
    std::fs::create_dir_all(&secured).unwrap();
    let directories = crate::platform::DirectoryManager::with_custom_dirs(
        root.join("logs"),
        root.clone(),
        secured.clone(),
    );
    // Open the way a tool's leftover process holds its input: no delete sharing.
    let hold = |name: &str| {
        std::fs::write(secured.join(name), "x").unwrap();
        std::fs::OpenOptions::new()
            .read(true)
            .share_mode((FILE_SHARE_READ | FILE_SHARE_WRITE).0)
            .open(secured.join(name))
            .unwrap()
    };
    let _token = hold(openframe_common::auth::shared_token::FILE_NAME);
    let _secret = hold("fleetmdm-agent.enroll_secret");
    let _installer = hold("ndp48-x86-x64-allos-enu-1b4e28ba.exe");
    let _log = hold("dotnet48-install.txt");
    let _package_log = hold("dotnet48-install-MSI_netfx_Full_x64.msi.txt");
    std::fs::write(secured.join("agent_config.json"), "{}").unwrap();

    super::Service::prepare_data_folder(&directories)
        .await
        .unwrap();

    let mut left: Vec<_> = std::fs::read_dir(&secured)
        .unwrap()
        .map(|entry| entry.unwrap().file_name())
        .collect();
    left.sort();
    assert_eq!(
        left,
        [
            "dotnet48-install-MSI_netfx_Full_x64.msi.txt",
            "dotnet48-install.txt",
            "fleetmdm-agent.enroll_secret",
            "ndp48-x86-x64-allos-enu-1b4e28ba.exe",
            "shared_token.enc"
        ]
    );

    let _state = hold("installed_tools.json");
    assert!(super::Service::prepare_data_folder(&directories)
        .await
        .is_err());
}

#[cfg(windows)]
#[tokio::test(start_paused = true)]
async fn install_empties_secured_once_a_state_file_held_for_a_moment_is_released() {
    use std::os::windows::fs::OpenOptionsExt;
    use windows::Win32::Storage::FileSystem::{FILE_SHARE_READ, FILE_SHARE_WRITE};

    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("root");
    let secured = root.join("secured");
    std::fs::create_dir_all(&secured).unwrap();
    std::fs::write(secured.join("installed_tools.json"), "{}").unwrap();
    let directories = crate::platform::DirectoryManager::with_custom_dirs(
        root.join("logs"),
        root.clone(),
        secured.clone(),
    );
    let held = std::fs::OpenOptions::new()
        .read(true)
        .share_mode((FILE_SHARE_READ | FILE_SHARE_WRITE).0)
        .open(secured.join("installed_tools.json"))
        .unwrap();
    // The paused clock gets here only once the first removal failed and its retry waits.
    let release = async move {
        tokio::time::sleep(std::time::Duration::from_millis(500)).await;
        drop(held);
    };

    let (prepared, ()) = tokio::join!(super::Service::prepare_data_folder(&directories), release);

    prepared.unwrap();
    assert_eq!(std::fs::read_dir(&secured).unwrap().count(), 0);
}

#[cfg(target_os = "macos")]
#[tokio::test]
async fn the_start_lock_leaves_secured_and_its_files_to_their_owner() {
    use std::os::unix::fs::PermissionsExt;

    let dir = tempfile::tempdir().unwrap();
    let secured = dir.path().join("secured");
    let file = secured.join("agent_config.json");
    std::fs::create_dir(&secured).unwrap();
    std::fs::write(&file, "{}").unwrap();
    for (path, mode) in [(&secured, 0o755), (&file, 0o644)] {
        std::fs::set_permissions(path, std::fs::Permissions::from_mode(mode)).unwrap();
    }
    let directories = crate::platform::DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().to_path_buf(),
        secured.clone(),
    );

    assert!(super::Service::lock_data_folder(&directories).await);

    let mode =
        |path: &std::path::Path| std::fs::metadata(path).unwrap().permissions().mode() & 0o777;
    assert_eq!((mode(&secured), mode(&file)), (0o700, 0o600));
}

#[test]
fn an_install_without_parameters_stops_only_over_a_connected_agent() {
    use crate::installation_initial_config_service::InstallConfigParams;
    let dir = tempfile::tempdir().unwrap();
    let dm = crate::test_support::directories(&dir);
    let install = |reinstall| {
        super::Service::install_configuration(InstallConfigParams::default(), reinstall, &dm)
    };
    // First install, then an agent that still waits for `auth`
    assert!(install(false).unwrap().is_none());
    assert!(install(true).unwrap().is_none());

    crate::services::InitialConfigurationService::new(dm.clone())
        .unwrap()
        .save(&crate::models::InitialConfiguration {
            server_host: "acme.openframe.ai".into(),
            ..Default::default()
        })
        .unwrap();

    let err = install(true).unwrap_err();
    assert!(err.to_string().contains("already has a connected agent"));
    // Left behind by a removed service
    assert!(install(false).unwrap().is_none());
}
