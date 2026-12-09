use super::*;
use std::io::{Read, Write};
use std::sync::Arc;

use rustls::{NamedGroup, ServerConnection};

#[tokio::test]
async fn the_agent_offers_the_gateway_post_quantum_key_exchange_first() {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("https://{}", listener.local_addr().unwrap());
    let client = build_agent_http_client("machine", Duration::from_secs(30), false).unwrap();

    let offered = tokio::select! {
        offered = crate::test_support::offered_key_exchange_groups(&listener) => offered,
        response = client.get(&url).send() => panic!("the request ended early: {response:?}"),
    };

    assert_eq!(offered.first(), Some(&NamedGroup::X25519MLKEM768));
    assert!(offered.contains(&NamedGroup::X25519));
}

/// HTTPS server on a certificate no OS trusts. Answers one request with 204.
fn untrusted_https_server() -> String {
    let config = crate::test_support::untrusted_tls_config();
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("https://{}", listener.local_addr().unwrap());
    std::thread::spawn(move || {
        let (mut socket, _) = listener.accept().unwrap();
        let mut tls = ServerConnection::new(Arc::new(config)).unwrap();
        let mut stream = rustls::Stream::new(&mut tls, &mut socket);
        if stream.read(&mut [0; 4096]).is_ok() {
            let _ = stream.write_all(b"HTTP/1.1 204 No Content\r\n\r\n");
        }
    });
    url
}

#[tokio::test]
async fn a_certificate_the_os_does_not_trust_is_refused() {
    let client = build_agent_http_client("machine", Duration::from_secs(30), false).unwrap();

    let error = client
        .get(untrusted_https_server())
        .send()
        .await
        .unwrap_err();

    let error = format!("{:#}", anyhow::Error::from(error));
    assert!(error.contains("invalid peer certificate"), "{error}");
}

#[tokio::test]
async fn local_mode_accepts_a_certificate_the_os_does_not_trust() {
    let client = build_agent_http_client("machine", Duration::from_secs(30), true).unwrap();

    let response = client.get(untrusted_https_server()).send().await.unwrap();

    assert_eq!(response.status(), reqwest::StatusCode::NO_CONTENT);
}

#[tokio::test(start_paused = true)]
async fn a_server_silent_after_the_client_hello_is_a_failed_connection() {
    let silent = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("https://{}", silent.local_addr().unwrap());
    let client = build_agent_http_client("machine", Duration::from_secs(300), false).unwrap();

    let error = client.get(url).send().await.unwrap_err();

    assert!(error.is_connect(), "{error:?}");
}
