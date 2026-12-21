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
