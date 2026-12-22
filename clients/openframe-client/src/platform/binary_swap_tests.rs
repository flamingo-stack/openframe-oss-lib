use super::{beside, place_binary, BinarySwap};
use std::fs;
use std::path::PathBuf;

#[cfg(windows)]
const EXE: &str = "openframe-client.exe";
#[cfg(unix)]
const EXE: &str = "openframe-client";

struct Install {
    _dir: tempfile::TempDir,
    new_exe: PathBuf,
    target: PathBuf,
}

impl Install {
    fn new(old: Option<&str>) -> Self {
        let dir = tempfile::tempdir().unwrap();
        let new_exe = dir.path().join("downloaded");
        fs::write(&new_exe, "new").unwrap();
        let target = dir.path().join("bin").join(EXE);
        fs::create_dir_all(target.parent().unwrap()).unwrap();
        if let Some(old) = old {
            fs::write(&target, old).unwrap();
        }
        Self {
            _dir: dir,
            new_exe,
            target,
        }
    }

    async fn stage(&self) -> BinarySwap {
        BinarySwap::stage(&self.new_exe, &self.target)
            .await
            .unwrap()
    }

    fn installed(&self) -> Option<String> {
        fs::read_to_string(&self.target).ok()
    }

    fn files(&self) -> Vec<String> {
        let mut names: Vec<String> = fs::read_dir(self.target.parent().unwrap())
            .unwrap()
            .map(|entry| entry.unwrap().file_name().into_string().unwrap())
            .collect();
        names.sort();
        names
    }
}

#[tokio::test]
async fn restore_puts_the_old_binary_back() {
    let install = Install::new(Some("old"));
    let mut swap = install.stage().await;
    swap.apply().unwrap();
    assert_eq!(install.installed().as_deref(), Some("new"));
    swap.restore().unwrap();
    drop(swap);
    assert_eq!(install.installed().as_deref(), Some("old"));
    assert_eq!(install.files(), [EXE]);
}

#[tokio::test]
async fn a_new_binary_removed_before_the_swap_gets_the_old_one_back() {
    let install = Install::new(Some("old"));
    let mut swap = install.stage().await;
    fs::remove_file(&swap.staged).unwrap();
    assert!(swap.apply().is_err());
    swap.restore().unwrap();
    assert_eq!(install.installed().as_deref(), Some("old"));
}

#[tokio::test]
async fn a_new_binary_removed_after_the_swap_gets_the_old_one_back() {
    let install = Install::new(Some("old"));
    let mut swap = install.stage().await;
    swap.apply().unwrap();
    fs::remove_file(&install.target).unwrap();
    swap.restore().unwrap();
    assert_eq!(install.installed().as_deref(), Some("old"));
}

#[tokio::test]
async fn a_missing_old_binary_is_replaced_but_not_reported_as_put_back() {
    let install = Install::new(None);
    let mut swap = install.stage().await;
    swap.apply().unwrap();
    assert_eq!(install.installed().as_deref(), Some("new"));
    assert!(swap.restore().is_err());
}

#[tokio::test]
async fn a_retry_after_an_interrupted_reinstall_keeps_the_last_working_binary() {
    let install = Install::new(Some("old"));
    let mut interrupted = install.stage().await;
    interrupted.apply().unwrap();
    std::mem::forget(interrupted);

    fs::write(&install.new_exe, "second").unwrap();
    let mut retry = install.stage().await;
    retry.apply().unwrap();
    assert_eq!(install.installed().as_deref(), Some("second"));
    retry.restore().unwrap();
    assert_eq!(install.installed().as_deref(), Some("old"));
}

#[tokio::test]
async fn an_only_copy_left_by_an_interrupted_reinstall_is_put_back() {
    let install = Install::new(None);
    fs::write(beside(&install.target, ".replaced"), "old").unwrap();
    let mut swap = install.stage().await;
    swap.apply().unwrap();
    swap.restore().unwrap();
    assert_eq!(install.installed().as_deref(), Some("old"));
}

#[tokio::test]
async fn a_swap_that_never_ran_keeps_the_installed_binary() {
    let install = Install::new(Some("newer"));
    fs::write(beside(&install.target, ".replaced"), "older").unwrap();
    let swap = install.stage().await;
    swap.restore().unwrap();
    assert_eq!(install.installed().as_deref(), Some("newer"));
}

#[tokio::test]
async fn a_placed_binary_leaves_nothing_else_behind() {
    let install = Install::new(Some("old"));
    place_binary(&install.new_exe, &install.target)
        .await
        .unwrap();
    assert_eq!(install.installed().as_deref(), Some("new"));
    assert_eq!(install.files(), [EXE]);
}

#[cfg(windows)]
#[tokio::test]
async fn a_running_old_binary_blocks_neither_the_swap_nor_the_next_one() {
    let install = Install::new(None);
    let system = std::env::var("SystemRoot").unwrap();
    fs::copy(format!(r"{system}\System32\ping.exe"), &install.target).unwrap();
    let mut running = std::process::Command::new(&install.target)
        .args(["-n", "60", "127.0.0.1"])
        .stdout(std::process::Stdio::null())
        .spawn()
        .unwrap();
    let first = place_binary(&install.new_exe, &install.target).await;
    let kept = beside(&install.target, ".replaced").exists();
    let second = place_binary(&install.new_exe, &install.target).await;
    let still_running = running.try_wait().unwrap().is_none();
    running.kill().unwrap();
    running.wait().unwrap();

    assert!(still_running);
    first.unwrap();
    assert!(
        !kept,
        "the old binary still has the name of an unchecked swap"
    );
    second.unwrap();
    assert_eq!(install.installed().as_deref(), Some("new"));
}

#[cfg(unix)]
#[tokio::test]
async fn staging_writes_a_new_executable_file_not_through_a_planted_link() {
    use std::os::unix::fs::PermissionsExt;
    let install = Install::new(Some("old"));
    let victim = install.new_exe.with_file_name("victim");
    fs::write(&victim, "untouched").unwrap();
    std::os::unix::fs::symlink(&victim, beside(&install.target, ".new")).unwrap();

    install.stage().await.apply().unwrap();

    assert_eq!(fs::read_to_string(&victim).unwrap(), "untouched");
    let placed = fs::symlink_metadata(&install.target).unwrap();
    assert!(placed.is_file());
    assert_eq!(placed.permissions().mode() & 0o777, 0o755);
}
