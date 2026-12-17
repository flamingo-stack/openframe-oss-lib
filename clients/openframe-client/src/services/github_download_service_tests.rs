use super::{safe_join, GithubDownloadService};
use crate::config::update_config::MIN_BINARY_SIZE_BYTES;
use crate::models::{DownloadConfiguration, InstallationType};
use crate::platform::DmgExtractor;
use bytes::Bytes;
use flate2::write::GzEncoder;
use flate2::Compression;
use std::fs;
use std::os::unix::fs::{MetadataExt, PermissionsExt};
use std::path::{Path, PathBuf};

fn target() -> PathBuf {
    PathBuf::from("/Applications")
}

fn join(entry: &str) -> Option<PathBuf> {
    safe_join(&target(), Path::new(entry)).ok()
}

#[test]
fn accepts_leading_current_dir() {
    assert_eq!(
        join("./OpenFrame.app/Contents/MacOS/openframe-chat"),
        Some(target().join("./OpenFrame.app/Contents/MacOS/openframe-chat"))
    );
}

#[test]
fn accepts_a_plain_nested_entry() {
    assert_eq!(
        join("OpenFrame.app/Contents/Info.plist"),
        Some(target().join("OpenFrame.app/Contents/Info.plist"))
    );
}

#[test]
fn accepts_a_bare_filename() {
    assert_eq!(
        join("pax_global_header"),
        Some(target().join("pax_global_header"))
    );
}

#[test]
fn rejects_an_absolute_entry() {
    assert!(join("/Library/LaunchDaemons/evil.plist").is_none());
}

#[test]
fn rejects_parent_traversal() {
    assert!(join("../../../../etc/cron.d/evil").is_none());
}
#[test]
fn rejects_interior_parent_traversal() {
    assert!(join("OpenFrame.app/../../../etc/passwd").is_none());
}

#[test]
fn rejects_a_root_relative_entry() {
    assert!(join("//srv/evil").is_none());
}
#[test]
fn rejection_names_the_offending_entry() {
    let err = safe_join(&target(), Path::new("../escape"))
        .expect_err("traversal must be refused")
        .to_string();
    assert!(err.contains("../escape"), "unhelpful error: {err}");
}

fn service() -> GithubDownloadService {
    GithubDownloadService::new(crate::test_support::download_clients(), DmgExtractor::new())
}

const FILE_CONTENTS: &[u8] = &[7; MIN_BINARY_SIZE_BYTES as usize];

fn tar_gz(entries: &[(&str, u32)]) -> Bytes {
    let mut builder = tar::Builder::new(GzEncoder::new(Vec::new(), Compression::fast()));
    for (path, mode) in entries {
        let contents: &[u8] = if path.ends_with('/') {
            b""
        } else {
            FILE_CONTENTS
        };
        let mut header = tar::Header::new_gnu();
        if contents.is_empty() {
            header.set_entry_type(tar::EntryType::Directory);
        }
        header.set_size(contents.len() as u64);
        header.set_mode(*mode);
        header.set_cksum();
        builder.append_data(&mut header, path, contents).unwrap();
    }
    Bytes::from(builder.into_inner().unwrap().finish().unwrap())
}

fn mode_of(path: &Path) -> u32 {
    fs::metadata(path).unwrap().permissions().mode() & 0o7777
}

#[test]
fn extracted_files_get_agent_decided_modes_not_archive_modes() {
    let target = tempfile::tempdir().unwrap();
    let archive = tar_gz(&[
        ("bin/setuid-tool", 0o4755),
        ("bin/setgid-tool", 0o2711),
        ("shared-writable", 0o777),
        ("data.json", 0o666),
    ]);

    service()
        .extract_all_from_tar_gz(archive, target.path())
        .unwrap();

    assert_eq!(mode_of(&target.path().join("bin/setuid-tool")), 0o755);
    assert_eq!(mode_of(&target.path().join("bin/setgid-tool")), 0o755);
    assert_eq!(mode_of(&target.path().join("shared-writable")), 0o755);
    assert_eq!(mode_of(&target.path().join("data.json")), 0o644);
}

#[test]
fn existing_setuid_file_is_reset_when_overwritten() {
    let target = tempfile::tempdir().unwrap();
    let existing = target.path().join("tool");
    fs::write(&existing, b"old").unwrap();
    fs::set_permissions(&existing, fs::Permissions::from_mode(0o4755)).unwrap();

    service()
        .extract_all_from_tar_gz(tar_gz(&[("tool", 0o4755)]), target.path())
        .unwrap();

    assert_eq!(mode_of(&existing), 0o755);
}

#[test]
fn existing_directory_listed_in_the_archive_gets_0755() {
    let target = tempfile::tempdir().unwrap();
    let existing = target.path().join("bin");
    fs::create_dir(&existing).unwrap();
    fs::set_permissions(&existing, fs::Permissions::from_mode(0o777)).unwrap();

    service()
        .extract_all_from_tar_gz(tar_gz(&[("bin/", 0o1777)]), target.path())
        .unwrap();

    assert_eq!(mode_of(&existing), 0o755);
}

#[test]
fn current_dir_entry_leaves_the_target_folder_mode_alone() {
    let target = tempfile::tempdir().unwrap();
    fs::set_permissions(target.path(), fs::Permissions::from_mode(0o775)).unwrap();

    service()
        .extract_all_from_tar_gz(tar_gz(&[("./", 0o755), ("./tool", 0o755)]), target.path())
        .unwrap();

    assert_eq!(mode_of(target.path()), 0o775);
    assert_eq!(mode_of(&target.path().join("tool")), 0o755);
}

#[tokio::test]
async fn installing_over_an_existing_agent_gives_it_a_new_inode() {
    for target_file_name in ["agent", "Agent.app/Contents/MacOS/agent"] {
        let folder = tempfile::tempdir().unwrap();
        let existing = folder.path().join(target_file_name);
        fs::create_dir_all(existing.parent().unwrap()).unwrap();
        fs::write(&existing, b"old").unwrap();
        let old_ino = fs::metadata(&existing).unwrap().ino();
        let config = DownloadConfiguration {
            os: "macos".to_string(),
            file_name: "agent.tar.gz".to_string(),
            target_file_name: target_file_name.to_string(),
            link: "https://example.invalid/agent.tar.gz".to_string(),
            installation_type: InstallationType::Standard,
            bundle_id: None,
            service_name: None,
            min_os_version: None,
        };

        service()
            .save_archive(
                tar_gz(&[(target_file_name, 0o755)]),
                &config,
                folder.path(),
                &folder.path().join("agent"),
            )
            .await
            .unwrap();

        assert!(fs::read(&existing).unwrap() == FILE_CONTENTS);
        assert_ne!(
            fs::metadata(&existing).unwrap().ino(),
            old_ino,
            "{target_file_name}"
        );
    }
}
