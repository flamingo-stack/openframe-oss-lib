use super::*;
use crate::services::InitialConfigurationService;
use crate::test_support::directories;

#[tokio::test]
async fn a_refused_key_is_not_saved() {
    let dir = tempfile::tempdir().unwrap();
    let dm = directories(&dir);
    let params = InstallConfigParams {
        server_url: Some("acme.openframe.ai".into()),
        // Refused without asking the server
        initial_key: Some("key\u{201d}".into()),
        log_key: Some("log".into()),
        org_id: Some("org".into()),
        ..Default::default()
    };

    let err = save_authentication(params, dm.clone()).await.unwrap_err();

    assert!(err.to_string().contains("registration key is not valid"));
    let saved = InitialConfigurationService::new(dm).unwrap();
    assert!(!saved.is_configured());
}
