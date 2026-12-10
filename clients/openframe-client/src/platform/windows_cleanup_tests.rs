use super::{binary_cleanup_command, get_powershell_path, BINARY_CLEANUP_SCRIPT};
use std::fs;
use std::io::Write;
use std::process::{Command, Stdio};

#[test]
fn script_from_stdin_removes_binary_and_install_dirs() {
    let root = tempfile::tempdir().unwrap();
    let install_dir = root.path().join("Open'Frame \u{416}");
    let bin_dir = install_dir.join("bin");
    let staging_dir = install_dir.join("update");
    fs::create_dir_all(&bin_dir).unwrap();
    fs::create_dir_all(&staging_dir).unwrap();
    let binary = bin_dir.join("openframe-client.exe");
    fs::write(&binary, b"x").unwrap();

    let mut exited = Command::new("cmd").args(["/C", "exit"]).spawn().unwrap();
    exited.wait().unwrap();

    let mut powershell = Command::new(get_powershell_path())
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command"])
        .arg(binary_cleanup_command(
            &binary,
            exited.id(),
            Some(&bin_dir),
            &staging_dir,
        ))
        .stdin(Stdio::piped())
        .spawn()
        .unwrap();
    powershell
        .stdin
        .take()
        .unwrap()
        .write_all(BINARY_CLEANUP_SCRIPT.as_bytes())
        .unwrap();
    let status = powershell.wait().unwrap();

    assert!(status.success());
    assert!(!install_dir.exists());
}

#[test]
fn binary_cleanup_script_is_ascii() {
    assert!(
        BINARY_CLEANUP_SCRIPT.is_ascii(),
        "BINARY_CLEANUP_SCRIPT must stay pure ASCII"
    );
}
