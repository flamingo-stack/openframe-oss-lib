use super::{generate_binary_cleanup_script, get_powershell_path, RUN_SCRIPT_FROM_STDIN};
use std::fs;
use std::io::Write;
use std::process::{Command, Stdio};

#[test]
fn script_from_stdin_removes_binary_and_install_dirs() {
    let root = tempfile::tempdir().unwrap();
    let install_dir = root.path().join("Open'Frame");
    let bin_dir = install_dir.join("bin");
    let staging_dir = install_dir.join("update");
    fs::create_dir_all(&bin_dir).unwrap();
    fs::create_dir_all(&staging_dir).unwrap();
    let binary = bin_dir.join("openframe-client.exe");
    fs::write(&binary, b"x").unwrap();

    let mut exited = Command::new("cmd").args(["/C", "exit"]).spawn().unwrap();
    exited.wait().unwrap();

    let mut powershell = Command::new(get_powershell_path())
        .args([
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
            RUN_SCRIPT_FROM_STDIN,
        ])
        .stdin(Stdio::piped())
        .spawn()
        .unwrap();
    powershell
        .stdin
        .take()
        .unwrap()
        .write_all(
            generate_binary_cleanup_script(&binary, exited.id(), Some(&bin_dir), &staging_dir)
                .as_bytes(),
        )
        .unwrap();
    let status = powershell.wait().unwrap();

    assert!(status.success());
    assert!(!install_dir.exists());
}
