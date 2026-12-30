use super::*;

#[test]
fn detects_client_secret_invalid() {
    let body = r#"{"code":"CLIENT_SECRET_INVALID","message":"Invalid client secret"}"#;
    assert!(is_client_secret_error(StatusCode::UNAUTHORIZED, body));
}

#[test]
fn detects_client_secret_empty() {
    let body = r#"{"code":"CLIENT_SECRET_EMPTY","message":"Client secret is empty"}"#;
    assert!(is_client_secret_error(StatusCode::UNAUTHORIZED, body));
}

#[test]
fn ignores_other_401_error_codes() {
    let body = r#"{"code":"INITIAL_KEY_INVALID","message":"..."}"#;
    assert!(!is_client_secret_error(StatusCode::UNAUTHORIZED, body));
}

#[test]
fn ignores_client_secret_error_on_non_401() {
    let body = r#"{"code":"CLIENT_SECRET_INVALID"}"#;
    assert!(!is_client_secret_error(StatusCode::BAD_REQUEST, body));
}

#[test]
fn handles_non_json_body() {
    assert!(!is_client_secret_error(
        StatusCode::UNAUTHORIZED,
        "gateway timeout"
    ));
}

#[test]
fn terminal_statuses_are_already_gone() {
    for status in [
        StatusCode::UNAUTHORIZED,
        StatusCode::FORBIDDEN,
        StatusCode::NOT_FOUND,
        StatusCode::GONE,
    ] {
        assert!(is_already_gone(status), "{status} should be terminal");
    }
}

#[test]
fn transient_statuses_are_not_already_gone() {
    for status in [
        StatusCode::BAD_REQUEST,
        StatusCode::TOO_MANY_REQUESTS,
        StatusCode::INTERNAL_SERVER_ERROR,
        StatusCode::BAD_GATEWAY,
        StatusCode::SERVICE_UNAVAILABLE,
    ] {
        assert!(!is_already_gone(status), "{status} should be retried");
    }
}

/// Answers one request per `(status, body)`, in order.
async fn server(answers: &[(&str, &str)]) -> String {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    let answers: Vec<String> = answers
        .iter()
        .map(|(status, body)| {
            format!(
                "HTTP/1.1 {status}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}",
                body.len()
            )
        })
        .collect();
    tokio::spawn(async move {
        for answer in answers {
            let (mut socket, _) = listener.accept().await.unwrap();
            let _ = socket.read(&mut [0; 4096]).await;
            socket.write_all(answer.as_bytes()).await.unwrap();
        }
    });
    url
}

async fn accepts_key(key: &str, answers: &[(&str, &str)]) -> Option<bool> {
    let request = AgentRegistrationRequest {
        hostname: "host".into(),
        agent_version: "1.0.0".into(),
        organization_id: "org".into(),
        user_id: String::new(),
        os_type: "WINDOWS".into(),
        os_version: None,
        os_build: String::new(),
        tags: Vec::new(),
    };
    let http_client = Client::builder().no_proxy().build().unwrap();
    RegistrationClient::new(server(answers).await, http_client)
        .unwrap()
        .accepts_key(key, &request)
        .await
        .ok()
}

const REFUSED: (&str, &str) = ("401 Unauthorized", r#"{"code":"INITIAL_KEY_INVALID"}"#);
const DOWN: (&str, &str) = ("503 Service Unavailable", "");

#[tokio::test(start_paused = true)]
async fn only_the_server_naming_the_key_refuses_it() {
    for (answers, accepts) in [
        (&[("204 No Content", "")][..], Some(true)),
        (&[REFUSED], Some(false)),
        // A server without the endpoint; a retry would reach the refusal
        (&[("401 Unauthorized", ""), REFUSED], None),
        (
            &[("404 Not Found", r#"{"code":"NOT_FOUND"}"#), REFUSED],
            None,
        ),
        // A short outage hides neither answer, a long one does
        (&[DOWN, REFUSED], Some(false)),
        (&[DOWN, DOWN, ("204 No Content", "")], Some(true)),
        (&[DOWN, DOWN, DOWN, REFUSED], None),
    ] {
        assert_eq!(accepts_key("key", answers).await, accepts, "{answers:?}");
    }
}

#[tokio::test]
async fn a_key_with_characters_no_key_has_is_refused() {
    for key in ["key\u{201d}", "key\n"] {
        assert_eq!(accepts_key(key, &[]).await, Some(false), "{key:?}");
    }
}
