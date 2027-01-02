use std::sync::Mutex;

use super::*;
use crate::services::DeactivationService;
use crate::test_support::{
    directories, mock_server_with_body, registered_agent, MockServer, Recorded,
};
use tempfile::TempDir;

const TOKENS: &str =
    r#"{"accessToken":"new-access","refreshToken":"new-refresh","tokenType":"Bearer"}"#;
const REPLACE: &str = "PUT /clients/agent/client-secret HTTP/1.1";

struct Fixture {
    auth: AgentAuthService,
    config: AgentConfigurationService,
    server: MockServer,
    /// Machine id and secret of every save for a reinstall.
    saved: Mutex<Vec<(String, String)>>,
    _dir: TempDir,
}

impl Fixture {
    /// A registered device whose secret is `secret`, against a server answering with `statuses` in order.
    async fn new(statuses: &[u16]) -> Self {
        let dir = tempfile::tempdir().unwrap();
        let directories = directories(&dir);
        let config = registered_agent(&directories).await;
        let server = mock_server_with_body(statuses, TOKENS).await;
        let auth = AgentAuthService::new(
            AuthClient::new(
                server.url.clone(),
                reqwest::Client::new(),
                DeactivationService::new(&directories),
            ),
            config.clone(),
            SharedTokenService::new(directories, false),
        );
        Self {
            auth,
            config,
            server,
            saved: Mutex::default(),
            _dir: dir,
        }
    }

    async fn replace(&self) -> Result<()> {
        self.auth
            .replace_client_secret(|machine_id, secret| {
                let entry = (machine_id.to_string(), secret.to_string());
                self.saved.lock().unwrap().push(entry);
                Ok(())
            })
            .await
    }

    async fn secret(&self) -> String {
        self.config.get_client_credentials().await.unwrap().1
    }

    fn last_saved(&self) -> String {
        self.saved.lock().unwrap().last().unwrap().1.clone()
    }

    /// New secrets the server was asked to take, in order.
    fn requested(&self) -> Vec<String> {
        self.server
            .requests()
            .iter()
            .filter(|r| r.request_line == REPLACE)
            .map(new_secret)
            .collect()
    }
}

fn new_secret(request: &Recorded) -> String {
    let body: serde_json::Value = serde_json::from_str(&request.body).unwrap();
    body["clientSecret"].as_str().unwrap().to_string()
}

#[tokio::test]
async fn the_client_secret_is_replaced_once() {
    let f = Fixture::new(&[200]).await;

    f.replace().await.unwrap();
    f.replace().await.unwrap();

    let requests = f.server.requests();
    assert_eq!(requests.len(), 1);
    assert_eq!(requests[0].request_line, REPLACE);
    let head = requests[0].head.to_ascii_lowercase();
    assert!(head.contains("authorization: bearer machine-token"));
    assert!(head.contains("x-client-secret: secret\r\n"));
    let new = new_secret(&requests[0]);
    // What the server accepts.
    assert!((32..=72).contains(&new.len()));
    assert!(new
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_'));
    assert_eq!(f.secret().await, new);
    let saved = |secret: &str| ("machine".to_string(), secret.to_string());
    assert_eq!(*f.saved.lock().unwrap(), [saved("secret"), saved(&new)]);
}

#[tokio::test]
async fn a_failed_replacement_keeps_the_current_secret_and_repeats_the_same_new_one() {
    for (status, retried_now) in [
        (400, false),
        (403, false),
        (404, false),
        (401, true),
        (500, true),
    ] {
        let f = Fixture::new(&[status, 200]).await;

        assert_eq!(f.replace().await.is_err(), retried_now, "{status}");
        assert_eq!(f.secret().await, "secret", "{status}");
        assert_eq!(f.last_saved(), "secret", "{status}");

        f.replace().await.unwrap();
        let requested = f.requested();
        assert_eq!(requested[0], requested[1], "{status}");
        assert_eq!(f.secret().await, requested[1], "{status}");
    }
}

#[tokio::test]
async fn a_replacement_only_the_server_finished_still_authenticates() {
    // The replacement's answer is lost; later the server refuses the refresh token and the old secret.
    let f = Fixture::new(&[500, 401, 401, 200]).await;
    assert!(f.replace().await.is_err());
    let new = f.requested().remove(0);

    f.auth.reauthenticate().await.unwrap();

    let last = f.server.requests().pop().unwrap();
    assert!(last.body.contains(&format!("client_secret={new}")));
    assert_eq!(f.secret().await, new);
    assert_eq!(f.config.get_access_token().await.unwrap(), "new-access");
    // The reinstall record still has the old secret, so the next start replaces it again.
    f.replace().await.unwrap();
    assert_eq!(f.secret().await, f.last_saved());
}

#[tokio::test]
async fn only_a_refused_secret_tries_the_pending_one() {
    // 403 pauses the device after a few in a row, so a blocked tenant must not cost extra requests.
    for status in [403, 410, 500] {
        let f = Fixture::new(&[500, status]).await;
        assert!(f.replace().await.is_err());

        assert!(f.auth.reauthenticate().await.is_err());

        let tokens = f.server.requests().len() - f.requested().len();
        assert_eq!(tokens, 2, "{status}: the refresh token and the secret");
    }
}

#[tokio::test]
async fn a_replacement_not_saved_for_a_reinstall_is_repeated() {
    let f = Fixture::new(&[200]).await;

    let failed = f
        .auth
        .replace_client_secret(|_, secret| {
            anyhow::ensure!(secret == "secret", "no access");
            Ok(())
        })
        .await;

    assert!(failed.is_err());
    let first = f.requested().remove(0);
    assert_eq!(f.secret().await, first);
    f.replace().await.unwrap();
    assert_ne!(f.secret().await, first);
    assert_eq!(f.secret().await, f.last_saved());
}

#[tokio::test]
async fn the_server_is_not_asked_while_a_reinstall_could_not_get_the_new_secret() {
    let f = Fixture::new(&[200]).await;

    let failed = f
        .auth
        .replace_client_secret(|_, _| anyhow::bail!("no access"))
        .await;

    assert!(failed.is_err());
    assert!(f.server.requests().is_empty());
    assert_eq!(f.secret().await, "secret");
}

#[tokio::test]
async fn a_new_registration_gets_its_secret_replaced_too() {
    let f = Fixture::new(&[200]).await;
    f.replace().await.unwrap();

    f.config
        .save_registration_data("machine".into(), "client".into(), "registered".into())
        .await
        .unwrap();
    f.replace().await.unwrap();

    assert_eq!(f.requested().len(), 2);
    assert_eq!(f.secret().await, f.requested()[1]);
}
