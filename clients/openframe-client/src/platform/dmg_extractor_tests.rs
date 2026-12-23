use super::DmgExtractor;
use bytes::Bytes;
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::Path;
use std::process::Command;

fn mode_of(path: &Path) -> u32 {
    fs::metadata(path).unwrap().permissions().mode() & 0o7777
}

#[tokio::test]
async fn copied_bundle_gets_agent_decided_modes() {
    let work = tempfile::tempdir().unwrap();
    let contents = work.path().join("src/Tool.app/Contents");
    fs::create_dir_all(&contents).unwrap();
    let plist = contents.join("Info.plist");
    fs::write(&plist, b"plist").unwrap();
    fs::set_permissions(&plist, fs::Permissions::from_mode(0o600)).unwrap();
    fs::set_permissions(&contents, fs::Permissions::from_mode(0o700)).unwrap();
    let hybrid = work.path().join("hybrid.dmg");
    let status = Command::new("hdiutil")
        .args(["makehybrid", "-quiet", "-hfs", "-o"])
        .arg(&hybrid)
        .arg(work.path().join("src"))
        .status()
        .unwrap();
    assert!(status.success(), "hdiutil makehybrid failed");
    let dmg = work.path().join("tool.dmg");
    let status = Command::new("hdiutil")
        .args(["convert", "-quiet", "-format", "UDZO", "-o"])
        .arg(&dmg)
        .arg(&hybrid)
        .status()
        .unwrap();
    assert!(status.success(), "hdiutil convert failed");
    let target = work.path().join("target");
    fs::create_dir(&target).unwrap();

    DmgExtractor::new()
        .extract_all(
            Bytes::from(fs::read(&dmg).unwrap()),
            &target,
            Some("Tool.app"),
        )
        .await
        .unwrap();

    assert_eq!(mode_of(&target.join("Tool.app/Contents")), 0o755);
    assert_eq!(mode_of(&target.join("Tool.app/Contents/Info.plist")), 0o644);
}
