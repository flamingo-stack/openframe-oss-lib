use super::*;

fn service() -> GithubDownloadService {
    GithubDownloadService::new(Client::new(), crate::platform::DmgExtractor::new())
}

async fn verify_unsigned(downloads: GithubDownloadService) -> Result<()> {
    downloads
        .verify_executable(&[0x5a; 4096], "agent", None, "the tool")
        .await
}

#[tokio::test]
async fn an_unsigned_executable_only_warns_until_signatures_are_enforced() {
    let checked = verify_unsigned(service()).await;
    assert_eq!(checked.is_ok(), !ENFORCE_CODE_SIGNATURES);
}

#[cfg(any(target_os = "macos", windows))]
#[tokio::test]
async fn an_unsigned_executable_is_refused_when_signatures_are_enforced() {
    let refused = verify_unsigned(service().enforcing_signatures())
        .await
        .unwrap_err();
    assert!(format!("{refused:#}").contains("the tool is not signed by Flamingo"));
}
