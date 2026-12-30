use super::{remove_binary_siblings, remove_legacy_alias, remove_orbit_dir};
use std::fs;
use std::path::Path;

fn touch(dir: &Path, name: &str) {
    fs::write(dir.join(name), b"x").unwrap();
}

fn remaining(dir: &Path) -> Vec<String> {
    let mut names: Vec<String> = fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().file_name().to_string_lossy().to_string())
        .collect();
    names.sort();
    names
}

#[test]
fn removes_update_leftovers_next_to_windows_binary() {
    let dir = tempfile::tempdir().unwrap();
    for name in [
        "openframe-client.exe",
        "openframe-client.exe.lkg",
        "openframe-client.exe.lkg.tmp",
        "openframe-client.exe.prev",
        "openframe-client.exe.old",
        "openframe-client.exe.bak",
        "openframe-client.exe.bad",
        "openframe-client.exe.backup.1700000000",
        "openframe-client-updater.exe",
        "openframe-client-updater.exe.lkg",
        "openframe.cmd",
    ] {
        touch(dir.path(), name);
    }

    remove_binary_siblings(&dir.path().join("openframe-client.exe"), None);

    assert_eq!(
        remaining(dir.path()),
        vec![
            "openframe-client-updater.exe",
            "openframe-client-updater.exe.lkg",
            "openframe-client.exe",
            "openframe.cmd",
        ]
    );
}

#[test]
fn removes_update_leftovers_next_to_unix_binary() {
    let dir = tempfile::tempdir().unwrap();
    for name in [
        "openframe-client",
        "openframe-client.lkg",
        "openframe-client.prev",
        "openframe-client.backup.1700000000",
        "openframe-client-updater",
        "openframe",
    ] {
        touch(dir.path(), name);
    }

    remove_binary_siblings(&dir.path().join("openframe-client"), None);

    assert_eq!(
        remaining(dir.path()),
        vec!["openframe", "openframe-client", "openframe-client-updater"]
    );
}

#[test]
fn a_reinstall_keeps_the_old_binary_it_still_needs() {
    let dir = tempfile::tempdir().unwrap();
    for name in [
        "openframe-client",
        "openframe-client.replaced",
        "openframe-client.prev",
    ] {
        touch(dir.path(), name);
    }
    let target = dir.path().join("openframe-client");

    remove_binary_siblings(&target, Some(&dir.path().join("openframe-client.replaced")));

    assert_eq!(
        remaining(dir.path()),
        vec!["openframe-client", "openframe-client.replaced"]
    );
}

#[test]
fn missing_directory_is_ignored() {
    let dir = tempfile::tempdir().unwrap();
    remove_binary_siblings(&dir.path().join("missing").join("openframe-client"), None);
}

#[tokio::test]
async fn removes_orbit_directory_with_enrollment_state() {
    let dir = tempfile::tempdir().unwrap();
    let orbit = dir.path().join("orbit");
    fs::create_dir_all(orbit.join("osquery.db")).unwrap();
    touch(&orbit, "secret-orbit-node-key.txt");
    touch(&orbit.join("osquery.db"), "CURRENT");

    remove_orbit_dir(&orbit).await;

    assert!(!orbit.exists());
    assert!(dir.path().exists());
}

#[tokio::test]
async fn missing_orbit_directory_is_ignored() {
    let dir = tempfile::tempdir().unwrap();
    remove_orbit_dir(&dir.path().join("orbit")).await;
}

#[cfg(target_os = "windows")]
#[test]
fn legacy_alias_removes_only_our_windows_shim() {
    let dir = tempfile::tempdir().unwrap();
    touch(dir.path(), "openframe-client.exe");
    touch(dir.path(), "openframe.exe");
    fs::write(
        dir.path().join("openframe.cmd"),
        "@\"%~dp0openframe-client.exe\" %*\r\n",
    )
    .unwrap();

    remove_legacy_alias(&dir.path().join("openframe-client.exe"));

    assert_eq!(
        remaining(dir.path()),
        vec!["openframe-client.exe", "openframe.exe"]
    );
}

#[cfg(target_os = "windows")]
#[test]
fn legacy_alias_keeps_a_foreign_windows_cmd() {
    let dir = tempfile::tempdir().unwrap();
    touch(dir.path(), "openframe-client.exe");
    fs::write(dir.path().join("openframe.cmd"), "@echo another tool\r\n").unwrap();

    remove_legacy_alias(&dir.path().join("openframe-client.exe"));

    assert_eq!(
        remaining(dir.path()),
        vec!["openframe-client.exe", "openframe.cmd"]
    );
}

#[cfg(target_os = "macos")]
#[test]
fn legacy_alias_removes_only_our_unix_symlink() {
    let dir = tempfile::tempdir().unwrap();
    let install_path = dir.path().join("openframe-client");
    touch(dir.path(), "openframe-client");
    std::os::unix::fs::symlink(&install_path, dir.path().join("openframe")).unwrap();

    remove_legacy_alias(&install_path);

    assert_eq!(remaining(dir.path()), vec!["openframe-client"]);
}

#[cfg(target_os = "macos")]
#[test]
fn legacy_alias_keeps_the_openframe_cli_binary() {
    let dir = tempfile::tempdir().unwrap();
    touch(dir.path(), "openframe-client");
    touch(dir.path(), "openframe");

    remove_legacy_alias(&dir.path().join("openframe-client"));

    assert_eq!(remaining(dir.path()), vec!["openframe", "openframe-client"]);
}

mod mdm {
    use super::super::mdm_kept_because;
    use crate::services::ToolsUninstalled;

    fn failed(tools: &[&str]) -> anyhow::Result<ToolsUninstalled> {
        Ok(ToolsUninstalled {
            failed: tools.iter().map(|tool| tool.to_string()).collect(),
        })
    }

    #[test]
    fn the_device_leaves_mdm_once_fleetd_is_uninstalled() {
        assert_eq!(mdm_kept_because(true, &failed(&[])), None);
        assert_eq!(
            mdm_kept_because(true, &failed(&["meshcentral-agent"])),
            None
        );
    }

    #[test]
    fn the_device_stays_in_mdm_while_fleetd_may_be_installed() {
        assert!(mdm_kept_because(true, &failed(&["fleetmdm-agent"])).is_some());
        assert!(
            mdm_kept_because(true, &failed(&["meshcentral-agent", "FleetMDM-Agent"])).is_some()
        );
        assert!(mdm_kept_because(true, &Err(anyhow::anyhow!("tools unreadable"))).is_some());
    }

    #[test]
    fn a_reinstall_keeps_the_device_in_mdm() {
        assert!(mdm_kept_because(false, &failed(&[])).is_some());
    }
}
