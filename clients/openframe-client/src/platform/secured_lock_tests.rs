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
#[tokio::test]
async fn lock_leaves_a_junction_target_alone() {
    use std::process::Command;

    use crate::platform::DirectoryManager;

    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("root");
    let secured = root.join("secured");
    let victim = dir.path().join("outside").join("victim.txt");
    std::fs::create_dir_all(&secured).unwrap();
    std::fs::create_dir_all(victim.parent().unwrap()).unwrap();
    std::fs::write(&victim, "x").unwrap();
    let icacls = |args: &[&str]| {
        let output = Command::new("icacls")
            .arg(&victim)
            .args(args)
            .output()
            .unwrap();
        assert!(output.status.success(), "icacls {args:?}");
        String::from_utf8_lossy(&output.stdout).into_owned()
    };
    icacls(&["/inheritance:r", "/grant:r", "*S-1-1-0:F"]);
    let mklink = Command::new("cmd")
        .args(["/c", "mklink", "/J"])
        .arg(root.join("link"))
        .arg(victim.parent().unwrap())
        .status()
        .unwrap();
    assert!(mklink.success());
    let directories =
        DirectoryManager::with_custom_dirs(dir.path().join("logs"), root.clone(), secured.clone());
    let before = icacls(&[]);

    // Unelevated, the setowner pass fails; the target must stay untouched either way.
    let _ = super::apply(&directories).await;

    assert_eq!(icacls(&[]), before);
}
