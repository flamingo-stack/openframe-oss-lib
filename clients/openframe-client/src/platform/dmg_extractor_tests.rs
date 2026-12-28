use super::DmgExtractor;
use bytes::Bytes;
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::Path;
use std::process::Command;

fn mode_of(path: &Path) -> u32 {
    fs::metadata(path).unwrap().permissions().mode() & 0o7777
}

/// Builds a DMG holding Tool.app with a 0700 Contents folder and a 0600 Info.plist.
fn tool_dmg(work: &Path) -> Bytes {
    let contents = work.join("src/Tool.app/Contents");
    fs::create_dir_all(&contents).unwrap();
    let plist = contents.join("Info.plist");
    fs::write(&plist, b"plist").unwrap();
    fs::set_permissions(&plist, fs::Permissions::from_mode(0o600)).unwrap();
    fs::set_permissions(&contents, fs::Permissions::from_mode(0o700)).unwrap();
    let hybrid = work.join("hybrid.dmg");
    let status = Command::new("hdiutil")
        .args(["makehybrid", "-quiet", "-hfs", "-o"])
        .arg(&hybrid)
        .arg(work.join("src"))
        .status()
        .unwrap();
    assert!(status.success(), "hdiutil makehybrid failed");
    let dmg = work.join("tool.dmg");
    let status = Command::new("hdiutil")
        .args(["convert", "-quiet", "-format", "UDZO", "-o"])
        .arg(&dmg)
        .arg(&hybrid)
        .status()
        .unwrap();
    assert!(status.success(), "hdiutil convert failed");
    Bytes::from(fs::read(&dmg).unwrap())
}

async fn install(dmg: Bytes, target: &Path) -> anyhow::Result<()> {
    DmgExtractor::new()
        .extract_all(dmg, target, Some("Tool.app"))
        .await
}

#[tokio::test]
async fn copied_bundle_gets_agent_decided_modes() {
    let work = tempfile::tempdir().unwrap();
    let target = work.path().join("target");
    fs::create_dir(&target).unwrap();

    install(tool_dmg(work.path()), &target).await.unwrap();

    assert_eq!(mode_of(&target.join("Tool.app/Contents")), 0o755);
    assert_eq!(mode_of(&target.join("Tool.app/Contents/Info.plist")), 0o644);
}

#[tokio::test]
async fn existing_bundle_is_replaced() {
    let work = tempfile::tempdir().unwrap();
    let target = work.path().join("target");
    fs::create_dir_all(target.join("Tool.app")).unwrap();
    fs::write(target.join("Tool.app/stale"), b"old").unwrap();

    install(tool_dmg(work.path()), &target).await.unwrap();

    assert!(!target.join("Tool.app/stale").exists());
    assert!(target.join("Tool.app/Contents/Info.plist").is_file());
}

#[tokio::test]
async fn install_fails_when_the_old_bundle_cannot_be_removed() {
    let work = tempfile::tempdir().unwrap();
    let target = work.path().join("target");
    fs::create_dir_all(target.join("Tool.app")).unwrap();
    fs::write(target.join("Tool.app/stale"), b"old").unwrap();
    fs::set_permissions(&target, fs::Permissions::from_mode(0o555)).unwrap();

    let result = install(tool_dmg(work.path()), &target).await;
    fs::set_permissions(&target, fs::Permissions::from_mode(0o755)).unwrap();

    let error = format!("{:#}", result.unwrap_err());
    assert!(
        error.contains("Failed to remove the existing item"),
        "{error}"
    );
    assert!(target.join("Tool.app/stale").is_file());
}

#[tokio::test]
async fn symlinked_destination_leaves_its_target_untouched() {
    let work = tempfile::tempdir().unwrap();
    let outside = work.path().join("outside");
    fs::create_dir(&outside).unwrap();
    fs::set_permissions(&outside, fs::Permissions::from_mode(0o700)).unwrap();
    let target = work.path().join("target");
    fs::create_dir(&target).unwrap();
    std::os::unix::fs::symlink(&outside, target.join("Tool.app")).unwrap();

    install(tool_dmg(work.path()), &target).await.unwrap();

    assert_eq!(mode_of(&outside), 0o700);
    assert!(!fs::symlink_metadata(target.join("Tool.app"))
        .unwrap()
        .is_symlink());
    assert!(target.join("Tool.app/Contents/Info.plist").is_file());
}
