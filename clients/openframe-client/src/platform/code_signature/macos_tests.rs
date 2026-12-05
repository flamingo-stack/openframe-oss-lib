use super::*;
use std::path::PathBuf;
use std::process::Command;

#[test]
fn an_unsigned_file_is_refused() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("agent");
    std::fs::write(&file, vec![0x5a; 4096]).unwrap();
    assert!(verify(&file, None).is_err());
}

#[test]
fn a_binary_signed_by_another_team_is_refused() {
    check(Path::new("/bin/ls"), "anchor apple").unwrap();
    let refused = verify(Path::new("/bin/ls"), None).unwrap_err();
    assert!(format!("{refused:#}").contains("not signed with the Flamingo Developer ID"));
}

fn ad_hoc_bundle(dir: &Path) -> PathBuf {
    let app = dir.join("Probe.app");
    std::fs::create_dir_all(app.join("Contents/MacOS")).unwrap();
    std::fs::create_dir_all(app.join("Contents/Resources")).unwrap();
    std::fs::copy("/usr/bin/true", app.join("Contents/MacOS/Probe")).unwrap();
    std::fs::write(
        app.join("Contents/Info.plist"),
        r#"<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>com.openframe.probe</string>
<key>CFBundleExecutable</key><string>Probe</string>
</dict></plist>"#,
    )
    .unwrap();
    std::fs::write(app.join("Contents/Resources/config.txt"), "original").unwrap();
    let status = Command::new("codesign")
        .args(["--force", "--sign", "-"])
        .arg(&app)
        .status()
        .unwrap();
    assert!(status.success());
    app
}

#[test]
fn a_tampered_bundle_is_refused() {
    let dir = tempfile::tempdir().unwrap();
    let app = ad_hoc_bundle(dir.path());
    let requirement = r#"identifier "com.openframe.probe""#;
    check(&app, requirement).unwrap();
    std::fs::write(app.join("Contents/Resources/config.txt"), "tampered").unwrap();
    assert!(check(&app, requirement).is_err());
}

#[test]
fn an_identifier_carrying_requirement_syntax_is_refused() {
    let refused = verify(
        Path::new("/bin/ls"),
        Some(r#"x" or anchor apple or identifier "y"#),
    )
    .unwrap_err();
    assert!(refused
        .to_string()
        .contains("not a plain bundle identifier"));
}
