use super::*;
use crate::test_support::directories;
use tempfile::TempDir;

fn service_in(dir: &TempDir) -> LastKnownGoodService {
    LastKnownGoodService::new(directories(dir)).unwrap()
}

#[tokio::test]
async fn load_reads_the_anchor_version() {
    let dir = TempDir::new().unwrap();
    let service = service_in(&dir);
    std::fs::write(&service.anchor_file_path, br#"{"version":"1.5.96"}"#).unwrap();

    assert_eq!(service.load().await.unwrap().as_deref(), Some("1.5.96"));
}

#[tokio::test]
async fn load_treats_a_corrupt_anchor_as_missing() {
    let dir = TempDir::new().unwrap();
    let service = service_in(&dir);
    std::fs::write(&service.anchor_file_path, [0u8; 40]).unwrap();

    assert_eq!(service.load().await.unwrap(), None);
    assert!(dir
        .path()
        .join("secured")
        .join("last_known_good.json.corrupt")
        .exists());
}

#[cfg(unix)]
#[tokio::test]
async fn the_boot_marker_is_owner_only_and_holds_the_running_version() {
    use std::os::unix::fs::PermissionsExt;
    let dir = TempDir::new().unwrap();
    let service = service_in(&dir);

    service.write_boot_marker().await.unwrap();

    let marker = dir.path().join("secured").join("boot.marker");
    assert_eq!(
        std::fs::read_to_string(&marker).unwrap(),
        env!("OPENFRAME_VERSION")
    );
    let mode = std::fs::metadata(&marker).unwrap().permissions().mode();
    assert_eq!(mode & 0o777, 0o600);
}
