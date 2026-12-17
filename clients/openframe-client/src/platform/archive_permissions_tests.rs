use super::{normalize_tree, normalized_mode};
use std::fs;
use std::os::unix::fs::{symlink, PermissionsExt};
use std::path::Path;

fn mode_of(path: &Path) -> u32 {
    fs::symlink_metadata(path).unwrap().permissions().mode() & 0o7777
}

fn chmod(path: &Path, mode: u32) {
    fs::set_permissions(path, fs::Permissions::from_mode(mode)).unwrap();
}

#[test]
fn executable_bits_become_0755_without_special_bits() {
    for source in [0o4755, 0o2755, 0o6755, 0o777, 0o700, 0o100, 0o001] {
        assert_eq!(normalized_mode(false, source), 0o755, "source {source:o}");
    }
}

#[test]
fn non_executable_files_become_0644() {
    for source in [0o666, 0o644, 0o600, 0o4644, 0o000] {
        assert_eq!(normalized_mode(false, source), 0o644, "source {source:o}");
    }
}

#[test]
fn directories_become_0755() {
    for source in [0o2777, 0o1777, 0o700, 0o000] {
        assert_eq!(normalized_mode(true, source), 0o755, "source {source:o}");
    }
}

#[test]
fn tree_loses_setuid_setgid_and_shared_write_and_is_stable_on_rerun() {
    let temp = tempfile::tempdir().unwrap();
    let app = temp.path().join("Tool.app");
    let macos = app.join("Contents").join("MacOS");
    fs::create_dir_all(&macos).unwrap();
    let binary = macos.join("tool");
    let helper = macos.join("helper");
    let plist = app.join("Contents").join("Info.plist");
    fs::write(&binary, b"bin").unwrap();
    fs::write(&helper, b"bin").unwrap();
    fs::write(&plist, b"plist").unwrap();
    chmod(&binary, 0o4755);
    chmod(&helper, 0o2777);
    chmod(&plist, 0o666);
    chmod(&macos, 0o2777);

    for _ in 0..2 {
        normalize_tree(&app).unwrap();
        assert_eq!(mode_of(&binary), 0o755);
        assert_eq!(mode_of(&helper), 0o755);
        assert_eq!(mode_of(&plist), 0o644);
        assert_eq!(mode_of(&macos), 0o755);
        assert_eq!(mode_of(&app), 0o755);
    }
}

#[test]
fn symlink_targets_outside_the_tree_keep_their_mode() {
    let temp = tempfile::tempdir().unwrap();
    let outside = temp.path().join("outside");
    fs::write(&outside, b"secret").unwrap();
    chmod(&outside, 0o600);
    let tree = temp.path().join("tree");
    fs::create_dir(&tree).unwrap();
    symlink(&outside, tree.join("link")).unwrap();

    normalize_tree(&tree).unwrap();

    assert_eq!(mode_of(&outside), 0o600);
}

#[test]
fn missing_root_is_an_error() {
    let temp = tempfile::tempdir().unwrap();
    assert!(normalize_tree(&temp.path().join("absent")).is_err());
}

#[test]
fn hard_linked_file_is_refused_and_keeps_its_mode() {
    let temp = tempfile::tempdir().unwrap();
    let outside = temp.path().join("outside");
    fs::write(&outside, b"secret").unwrap();
    chmod(&outside, 0o600);
    let tree = temp.path().join("tree");
    fs::create_dir(&tree).unwrap();
    fs::hard_link(&outside, tree.join("link")).unwrap();

    let error = normalize_tree(&tree).unwrap_err().to_string();

    assert!(error.contains("hard-linked"), "{error}");
    assert_eq!(mode_of(&outside), 0o600);
}
