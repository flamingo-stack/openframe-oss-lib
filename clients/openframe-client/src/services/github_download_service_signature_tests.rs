use super::*;

#[cfg(any(target_os = "macos", windows))]
#[tokio::test]
async fn an_unsigned_executable_is_refused() {
    let refused = GithubDownloadService::new(Client::new(), crate::platform::DmgExtractor::new())
        .verify_executable(&[0x5a; 4096], "agent", None, "the tool")
        .await
        .unwrap_err();
    assert!(format!("{refused:#}").contains("the tool failed the Flamingo signature check"));
}

#[cfg(any(target_os = "macos", windows))]
#[tokio::test]
async fn a_client_update_is_refused_only_where_the_running_client_passes_the_same_check() {
    let dir = tempfile::tempdir().unwrap();
    let update = dir.path().join("openframe-client");
    std::fs::write(&update, vec![0x5a; 4096]).unwrap();
    let downloads =
        || GithubDownloadService::new(Client::new(), crate::platform::DmgExtractor::new());

    downloads()
        .require_signed_like_the_running_client(&update, "the update")
        .await
        .expect("the unsigned test binary cannot vouch for this host, so the update goes through");
    let refused = downloads()
        .trusting_the_running_client()
        .require_signed_like_the_running_client(&update, "the update")
        .await
        .unwrap_err();
    assert!(format!("{refused:#}").contains("the update at"));
}
