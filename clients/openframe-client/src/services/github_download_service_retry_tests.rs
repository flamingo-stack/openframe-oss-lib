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
    let service = GithubDownloadService {
        timings: DownloadTimings {
            retry_budget: Duration::from_secs(10),
            first_retry_delay: Duration::from_millis(50),
            max_retry_delay: Duration::from_millis(50),
            ..DownloadTimings::default()
        },
        ..GithubDownloadService::new(client, DmgExtractor::new())
    };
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

/// What the test server does on one connection.
#[derive(Clone, Copy)]
enum Serve {
    /// Accepts the request and never answers.
    Silent,
    /// Sends the head for `body_len` bytes, then `sent` of them one per `pause`, then holds the connection open.
    Body {
        body_len: usize,
        sent: usize,
        pause: Duration,
    },
}

/// Connection N gets `plan[N]`, the last entry repeating.
async fn slow_download(plan: &'static [Serve]) -> (Option<Vec<u8>>, usize) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/asset.zip", listener.local_addr().unwrap());
    let hits = Arc::new(AtomicUsize::new(0));
    let counter = hits.clone();
    tokio::spawn(async move {
        while let Ok((mut socket, _)) = listener.accept().await {
            let hit = counter.fetch_add(1, Ordering::SeqCst);
            let serve = plan[hit.min(plan.len() - 1)];
            tokio::spawn(async move {
                read_request(&mut socket).await;
                if let Serve::Body {
                    body_len,
                    sent,
                    pause,
                } = serve
                {
                    let head = format!("HTTP/1.1 200 OK\r\nContent-Length: {body_len}\r\n\r\n");
                    let _ = socket.write_all(head.as_bytes()).await;
                    for _ in 0..sent {
                        tokio::time::sleep(pause).await;
                        let _ = socket.write_all(b"x").await;
                    }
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
    // the per-request timeout replaces the client's, so a broken stall check would hang here, not fail
    let result = tokio::time::timeout(Duration::from_secs(10), service.download_with_retry(&url))
        .await
        .expect("download_with_retry did not end within 10 s");
    (
        result.ok().map(|bytes| bytes.to_vec()),
        hits.load(Ordering::SeqCst),
    )
}

/// Attempts within the 1 s budget: a 500 ms stall each, 100 ms and 200 ms pauses between them.
fn assert_retried(hits: usize) {
    assert!(
        (2..=3).contains(&hits),
        "expected 2 or 3 attempts within the budget, got {hits}"
    );
}

#[tokio::test]
async fn finishes_a_download_that_keeps_sending_past_the_timeouts() {
    // 12 bytes, one every 250 ms: 3 s in all, past the 1 s retry budget and the 2 s client timeout
    const PLAN: &[Serve] = &[Serve::Body {
        body_len: 12,
        sent: 12,
        pause: Duration::from_millis(250),
    }];
    assert_eq!(slow_download(PLAN).await, (Some(vec![b'x'; 12]), 1));
}

#[tokio::test]
async fn retries_a_download_that_stops_sending() {
    const PLAN: &[Serve] = &[Serve::Body {
        body_len: 1,
        sent: 0,
        pause: Duration::ZERO,
    }];
    let (bytes, hits) = slow_download(PLAN).await;
    assert_eq!(bytes, None);
    assert_retried(hits);
}

#[tokio::test]
async fn retries_a_server_that_never_answers() {
    let (bytes, hits) = slow_download(&[Serve::Silent]).await;
    assert_eq!(bytes, None);
    assert_retried(hits);
}

#[tokio::test]
async fn finishes_on_the_next_attempt_after_a_stall_midway() {
    const PLAN: &[Serve] = &[
        Serve::Body {
            body_len: 4,
            sent: 2,
            pause: Duration::ZERO,
        },
        Serve::Body {
            body_len: 4,
            sent: 4,
            pause: Duration::ZERO,
        },
    ];
    assert_eq!(slow_download(PLAN).await, (Some(vec![b'x'; 4]), 2));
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
