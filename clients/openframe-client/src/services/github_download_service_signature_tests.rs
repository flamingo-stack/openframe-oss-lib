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
