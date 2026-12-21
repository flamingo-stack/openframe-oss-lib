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
#[tokio::test]
async fn install_empties_secured_around_tool_inputs_a_leftover_tool_holds() {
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
    std::fs::write(secured.join("agent_config.json"), "{}").unwrap();

    super::Service::prepare_data_folder(&directories)
        .await
        .unwrap();

    let mut left: Vec<_> = std::fs::read_dir(&secured)
        .unwrap()
        .map(|entry| entry.unwrap().file_name())
        .collect();
    left.sort();
    assert_eq!(left, ["fleetmdm-agent.enroll_secret", "shared_token.enc"]);

    let _state = hold("installed_tools.json");
    assert!(super::Service::prepare_data_folder(&directories)
        .await
        .is_err());
}
