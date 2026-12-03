use super::*;
use anyhow::anyhow;

fn unsigned() -> Result<()> {
    Err(anyhow!("no signature"))
}

fn service() -> GithubDownloadService {
    GithubDownloadService::new(Client::new(), crate::platform::DmgExtractor::new())
}

#[test]
fn a_signed_file_passes_either_way() {
    assert!(settle_signature(Ok(()), true, "the tool").is_ok());
    assert!(settle_signature(Ok(()), false, "the tool").is_ok());
}

#[test]
fn an_unsigned_file_is_refused_only_when_enforced() {
    let refused = settle_signature(unsigned(), true, "the tool").unwrap_err();
    assert!(format!("{refused:#}").contains("the tool is not signed by Flamingo"));
    assert!(settle_signature(unsigned(), false, "the tool").is_ok());
}

#[tokio::test]
async fn an_unsigned_download_only_warns_while_signatures_are_not_enforced() {
    let checked = service()
        .verify_executable(&[0x5a; 4096], "agent", None, "the tool")
        .await;
    assert_eq!(checked.is_ok(), !ENFORCE_CODE_SIGNATURES);
}
