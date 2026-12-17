use super::{matches_declared_format, DownloadTimings, GithubDownloadService};
use crate::platform::DmgExtractor;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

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
            read_request(&mut socket).await;
            if status != DROP_CONNECTION {
                let reply = format!(
                    "HTTP/1.1 {status} Reply\r\nContent-Length: 4\r\nConnection: close\r\n\r\nbody"
                );
                let _ = socket.write_all(reply.as_bytes()).await;
            }
            let _ = socket.shutdown().await;
        }
    });

    let client = reqwest::Client::builder().no_proxy().build().unwrap();
    let service = GithubDownloadService::new(client, DmgExtractor::new());
    let result = service.download_with_retry(&url).await;
    (
        result.ok().map(|bytes| bytes.to_vec()),
        hits.load(Ordering::SeqCst),
    )
}

async fn read_request(socket: &mut TcpStream) {
    let mut buf = vec![0u8; 8192];
    let mut read = 0;
    while !String::from_utf8_lossy(&buf[..read]).contains("\r\n\r\n") {
        match socket.read(&mut buf[read..]).await {
            Ok(0) | Err(_) => break,
            Ok(n) => read += n,
        }
    }
}

/// Promises `body_len` bytes, sends `sent` of them one per `pause`, then holds the connection open.
/// Without `head` it answers nothing at all.
async fn slow_download(
    head: bool,
    body_len: usize,
    sent: usize,
    pause: Duration,
) -> (Option<Vec<u8>>, usize) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/asset.zip", listener.local_addr().unwrap());
    let hits = Arc::new(AtomicUsize::new(0));
    let counter = hits.clone();
    tokio::spawn(async move {
        while let Ok((mut socket, _)) = listener.accept().await {
            counter.fetch_add(1, Ordering::SeqCst);
            tokio::spawn(async move {
                read_request(&mut socket).await;
                if head {
                    let head = format!("HTTP/1.1 200 OK\r\nContent-Length: {body_len}\r\n\r\n");
                    let _ = socket.write_all(head.as_bytes()).await;
                }
                for _ in 0..sent {
                    tokio::time::sleep(pause).await;
                    let _ = socket.write_all(b"x").await;
                }
                tokio::time::sleep(Duration::from_secs(24 * 3600)).await;
            });
        }
    });

    // like the production download client: a total timeout per request, here shorter than the download
    let client = reqwest::Client::builder()
        .no_proxy()
        .timeout(Duration::from_secs(2))
        .build()
        .unwrap();
    let service = GithubDownloadService {
        timings: DownloadTimings {
            retry_budget: Duration::from_secs(1),
            first_retry_delay: Duration::from_millis(100),
            max_retry_delay: Duration::from_millis(400),
            stall: Duration::from_millis(500),
        },
        ..GithubDownloadService::new(client, DmgExtractor::new())
    };
    let result = service.download_with_retry(&url).await;
    (
        result.ok().map(|bytes| bytes.to_vec()),
        hits.load(Ordering::SeqCst),
    )
}

#[tokio::test]
async fn finishes_a_download_that_keeps_sending_past_the_timeouts() {
    // 12 bytes, one every 250 ms: 3 s in all, past the 1 s retry budget and the 2 s client timeout
    let pause = Duration::from_millis(250);
    assert_eq!(
        slow_download(true, 12, 12, pause).await,
        (Some(vec![b'x'; 12]), 1)
    );
}

#[tokio::test]
async fn retries_a_download_that_stops_sending() {
    let (bytes, hits) = slow_download(true, 1, 0, Duration::ZERO).await;
    assert_eq!(bytes, None);
    assert!(
        hits > 1,
        "a stalled attempt was not retried: {hits} attempt(s)"
    );
}

#[tokio::test]
async fn retries_a_server_that_never_answers() {
    let (bytes, hits) = slow_download(false, 0, 0, Duration::ZERO).await;
    assert_eq!(bytes, None);
    assert!(
        hits > 1,
        "an unanswered attempt was not retried: {hits} attempt(s)"
    );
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

#[test]
fn a_block_page_is_not_an_archive() {
    let page = b"<!DOCTYPE html><html>blocked</html>";
    assert!(!matches_declared_format("agent.zip", page));
    assert!(!matches_declared_format("agent.tar.gz", page));
    assert!(matches_declared_format("agent.zip", b"PK\x03\x04rest"));
    assert!(matches_declared_format("agent.tgz", &[0x1f, 0x8b, 8]));
}
