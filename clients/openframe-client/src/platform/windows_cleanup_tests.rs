use super::{
    binary_cleanup_command, get_powershell_path, stop_binary_cleanup_scripts, BINARY_CLEANUP_SCRIPT,
};
use std::fs;
use std::io::Write;
use std::path::Path;
use std::process::{Child, Command, Stdio};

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

/// A cleanup script for `binary` that waits for this test process, so it never gets to the delete.
fn waiting_script(binary: &Path) -> Child {
    let mut script = Command::new(get_powershell_path())
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command"])
        .arg(binary_cleanup_command(
            binary,
            std::process::id(),
            None,
            Path::new(""),
        ))
        .stdin(Stdio::piped())
        .spawn()
        .unwrap();
    script
        .stdin
        .take()
        .unwrap()
        .write_all(BINARY_CLEANUP_SCRIPT.as_bytes())
        .unwrap();
    script
}

#[tokio::test]
async fn stops_the_cleanup_scripts_of_this_install_only() {
    let root = tempfile::tempdir().unwrap();
    let binary = root.path().join("bin").join("openframe-client.exe");
    let other_binary = root.path().join("other").join("openframe-client.exe");
    let script_file = root.path().join("openframe_binary_cleanup_1.ps1");
    fs::write(&script_file, "Start-Sleep -Seconds 30").unwrap();

    let mut from_stdin = waiting_script(&binary);
    let mut from_file = Command::new(get_powershell_path())
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-File"])
        .arg(&script_file)
        .spawn()
        .unwrap();
    let mut other = waiting_script(&other_binary);

    stop_binary_cleanup_scripts(&binary).await;

    let states = [&mut from_stdin, &mut from_file, &mut other]
        .map(|script| script.try_wait().unwrap().is_some());
    let _ = other.kill();
    let _ = from_stdin.kill();
    let _ = from_file.kill();
    assert_eq!(
        states,
        [true, true, false],
        "stopped: from stdin, from a file, another install's"
    );
}
