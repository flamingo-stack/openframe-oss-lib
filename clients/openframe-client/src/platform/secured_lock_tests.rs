#[cfg(target_os = "macos")]
#[tokio::test]
async fn secured_becomes_owner_only_without_following_links() {
    use std::os::unix::fs::PermissionsExt;

    use crate::platform::DirectoryManager;

    let dir = tempfile::tempdir().unwrap();
    let secured = dir.path().join("secured");
    let outside = dir.path().join("outside");
    std::fs::create_dir(&secured).unwrap();
    std::fs::write(secured.join("agent_config.json"), "{}").unwrap();
    std::fs::write(&outside, "x").unwrap();
    std::os::unix::fs::symlink(&outside, secured.join("link")).unwrap();
    for path in [&secured, &secured.join("agent_config.json"), &outside] {
        std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o755)).unwrap();
    }
    let directories = DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().to_path_buf(),
        secured.clone(),
    );
    let mode =
        |path: &std::path::Path| std::fs::metadata(path).unwrap().permissions().mode() & 0o777;

    for _ in 0..2 {
        super::apply(&directories).await.unwrap();

        assert_eq!(mode(&secured), 0o700);
        assert_eq!(mode(&secured.join("agent_config.json")), 0o600);
        assert_eq!(mode(&outside), 0o755);
    }
}

#[cfg(windows)]
fn run(command: &mut std::process::Command) {
    assert!(command.status().unwrap().success(), "{command:?}");
}

#[cfg(windows)]
fn icacls(path: &std::path::Path, args: &[&str]) {
    run(std::process::Command::new("icacls").arg(path).args(args));
}

#[cfg(windows)]
fn sddl(path: &std::path::Path) -> String {
    let script = format!("(Get-Acl -LiteralPath '{}').Sddl", path.display());
    let output = std::process::Command::new("powershell")
        .args(["-NoProfile", "-Command", &script])
        .output()
        .unwrap();
    String::from_utf8_lossy(&output.stdout).trim().to_string()
}

#[cfg(windows)]
#[tokio::test]
async fn lock_leaves_junction_targets_alone() {
    use crate::platform::DirectoryManager;

    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("root");
    let secured = root.join("secured");
    let outside = dir.path().join("outside");
    let victim = outside.join("victim.txt");
    std::fs::create_dir_all(root.join("tool")).unwrap();
    std::fs::create_dir_all(&secured).unwrap();
    std::fs::create_dir_all(&outside).unwrap();
    std::fs::write(&victim, "x").unwrap();
    icacls(
        &outside,
        &["/inheritance:r", "/grant:r", "*S-1-1-0:(OI)(CI)F"],
    );
    icacls(&victim, &["/inheritance:r", "/grant:r", "*S-1-1-0:F"]);
    for link in [
        root.join("link"),
        root.join("tool").join("link"),
        secured.join("link"),
    ] {
        run(std::process::Command::new("cmd")
            .args(["/c", "mklink", "/J"])
            .arg(link)
            .arg(&outside));
    }
    let directories =
        DirectoryManager::with_custom_dirs(dir.path().join("logs"), root.clone(), secured.clone());
    let before = [sddl(&outside), sddl(&victim)];

    // Unelevated, the setowner calls fail; the target must stay untouched either way.
    let _ = super::apply(&directories).await;

    assert_eq!([sddl(&outside), sddl(&victim)], before);
}

#[cfg(windows)]
#[tokio::test]
async fn lock_resets_planted_items_even_those_that_deny_everyone() {
    use crate::platform::DirectoryManager;

    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("root");
    let secured = root.join("secured");
    let denied = root.join("tool").join("denied");
    let planted = root.join("tool").join("planted");
    let hidden = planted.join("hidden.dll");
    for folder in [&secured, &denied, &planted] {
        std::fs::create_dir_all(folder).unwrap();
    }
    std::fs::write(&hidden, "").unwrap();
    std::fs::write(denied.join("inside.dll"), "").unwrap();
    icacls(
        &planted,
        &["/inheritance:r", "/grant:r", "*S-1-1-0:(OI)(CI)F"],
    );
    icacls(&hidden, &["/inheritance:r", "/grant:r", "*S-1-1-0:F"]);
    run(std::process::Command::new("attrib")
        .args(["+h", "+s"])
        .arg(&hidden));
    icacls(&denied, &["/deny", "*S-1-1-0:(OI)(CI)F"]);
    let directories =
        DirectoryManager::with_custom_dirs(dir.path().join("logs"), root.clone(), secured.clone());

    // Needs elevation, as the service and CI have.
    super::apply(&directories).await.unwrap();

    for path in [&planted, &hidden, &denied, &denied.join("inside.dll")] {
        let acl = sddl(path);
        assert!(
            !acl.contains(";;;WD)") && acl.contains("ID;0x1200a9;;;BU)"),
            "{}: {acl}",
            path.display()
        );
    }
    assert!(!sddl(&secured).contains(";BU)"));
}
