use openframe_common::auth::shared_token;

use super::InitialAuthenticationProcessor;
use crate::clients::AuthClient;
use crate::services::{AgentAuthService, DeactivationService, SharedTokenService};

#[tokio::test]
async fn a_start_rewrites_the_token_file_in_the_format_of_the_flag() {
    for token_key_free in [true, false] {
        let dir = tempfile::tempdir().unwrap();
        let directories = crate::test_support::directories(&dir);
        let config = crate::test_support::registered_agent(&directories).await;
        // Written while the flag had the other value.
        SharedTokenService::new(directories.clone(), !token_key_free)
            .update("machine-token".into())
            .unwrap();
        let shared = SharedTokenService::new(directories.clone(), token_key_free);
        let auth = AgentAuthService::new(
            AuthClient::new(
                "http://127.0.0.1:9".into(),
                reqwest::Client::new(),
                DeactivationService::new(&directories),
            ),
            config.clone(),
            shared.clone(),
        );

        InitialAuthenticationProcessor::new(auth, config, shared)
            .process()
            .await
            .unwrap();

        let stored =
            std::fs::read_to_string(directories.secured_dir().join(shared_token::FILE_NAME))
                .unwrap();
        let token = match token_key_free {
            true => Ok(stored),
            false => shared_token::decrypt(shared_token::KEY.as_bytes(), &stored),
        };
        assert_eq!(
            token.ok().as_deref(),
            Some("machine-token"),
            "{token_key_free}"
        );
    }
}
