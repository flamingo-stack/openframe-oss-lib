use super::{matches_declared_format, GithubDownloadService};
use crate::clients::build_download_clients;
use crate::platform::DmgExtractor;
use crate::test_support::{download_clients, untrusted_tls_config};
use rustls::server::Acceptor;
use rustls::{NamedGroup, Stream};
use std::io::{Read, Write};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{mpsc, Arc};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::time::Duration;

const DROP_CONNECTION: u16 = 0;

async fn download(replies: &'static [u16]) -> (Option<Vec<u8>>, usize) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/asset.zip", listener.local_addr().unwrap());
    let hits = Arc::new(AtomicUsize::new(0));
    let counter = hits.clone();
    tokio::spawn(async move {
        while let Ok((mut socket, _)) = listener.accept().await {
            let hit = counter.fetch_add(1, Ordering::SeqCst);
            let status = replies[hit.min(replies.len() - 1)];
            let mut buf = vec![0u8; 8192];
            let mut read = 0;
            while !String::from_utf8_lossy(&buf[..read]).contains("\r\n\r\n") {
                match socket.read(&mut buf[read..]).await {
                    Ok(0) | Err(_) => break,
                    Ok(n) => read += n,
                }
            }
            if status != DROP_CONNECTION {
                let reply = format!(
                    "HTTP/1.1 {status} Reply\r\nContent-Length: 4\r\nConnection: close\r\n\r\nbody"
                );
                let _ = socket.write_all(reply.as_bytes()).await;
            }
            let _ = socket.shutdown().await;
        }
    });

    let service = GithubDownloadService::new(download_clients(), DmgExtractor::new());
    let result = service.download_with_retry(&url).await;
    (
        result.ok().map(|bytes| bytes.to_vec()),
        hits.load(Ordering::SeqCst),
    )
}

#[tokio::test]
async fn retries_a_server_error() {
    assert_eq!(download(&[504, 200]).await, (Some(b"body".to_vec()), 2));
}

#[tokio::test]
async fn retries_a_rate_limit() {
    assert_eq!(download(&[429, 200]).await, (Some(b"body".to_vec()), 2));
}

#[tokio::test]
async fn retries_a_forbidden_reply() {
    assert_eq!(download(&[403, 200]).await, (Some(b"body".to_vec()), 2));
}

#[tokio::test]
async fn retries_a_dropped_connection() {
    assert_eq!(
        download(&[DROP_CONNECTION, 200]).await,
        (Some(b"body".to_vec()), 2)
    );
}

#[tokio::test]
async fn fails_at_once_on_not_found() {
    assert_eq!(download(&[404, 200]).await, (None, 1));
}

/// HTTPS server behind a network that cuts every connection with a post-quantum ClientHello.
/// The receiver gets, per connection, whether its ClientHello was post-quantum.
fn server_without_post_quantum() -> (String, mpsc::Receiver<bool>) {
    let (hellos, seen) = mpsc::channel();
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("https://{}/asset.zip", listener.local_addr().unwrap());
    let config = Arc::new(untrusted_tls_config());
    std::thread::spawn(move || {
        for socket in listener.incoming() {
            let mut socket = socket.unwrap();
            let mut acceptor = Acceptor::default();
            let accepted = loop {
                assert!(acceptor.read_tls(&mut socket).unwrap() > 0);
                if let Some(accepted) = acceptor.accept().map_err(|(error, _)| error).unwrap() {
                    break accepted;
                }
            };
            let groups = accepted.client_hello().named_groups().unwrap().to_vec();
            let post_quantum = groups.contains(&NamedGroup::X25519MLKEM768);
            hellos.send(post_quantum).unwrap();
            if post_quantum {
                continue;
            }
            let mut tls = accepted
                .into_connection(config.clone())
                .map_err(|(error, _)| error)
                .unwrap();
            let mut stream = Stream::new(&mut tls, &mut socket);
            let _ = stream.read(&mut [0; 8192]).unwrap();
            stream
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nbody")
                .unwrap();
        }
    });
    (url, seen)
}

#[tokio::test]
async fn downloads_through_a_network_that_cuts_post_quantum_connections() {
    let timeout = Duration::from_secs(30);
    let service = GithubDownloadService::new(
        build_download_clients("machine", timeout, true).unwrap(),
        DmgExtractor::new(),
    );

    let (url, seen) = server_without_post_quantum();

    let bytes = service.download_with_retry(&url).await.unwrap();

    assert_eq!(bytes.as_ref(), b"body");
    assert_eq!(seen.try_iter().collect::<Vec<_>>(), [true, false]);
}

#[test]
fn a_block_page_is_not_an_archive() {
    let page = b"<!DOCTYPE html><html>blocked</html>";
    assert!(!matches_declared_format("agent.zip", page));
    assert!(!matches_declared_format("agent.tar.gz", page));
    assert!(matches_declared_format("agent.zip", b"PK\x03\x04rest"));
    assert!(matches_declared_format("agent.tgz", &[0x1f, 0x8b, 8]));
}
