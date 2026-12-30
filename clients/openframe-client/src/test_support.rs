use std::collections::VecDeque;
use std::net::{TcpListener, TcpStream};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use async_nats::rustls::pki_types::PrivatePkcs8KeyDer;
use async_nats::rustls::ServerConfig;
use futures::SinkExt;
use tempfile::TempDir;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio_rustls::TlsAcceptor;
use tokio_websockets::ServerBuilder;

use crate::clients::AuthClient;
use crate::platform::directories::DirectoryManager;
use crate::services::backend_call_retry::RetryTiming;
use crate::services::local_tls_config_provider::LocalTlsConfigProvider;
use crate::services::nats_connection_manager::NatsConnectionManager;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::result_outbox_run_manager::ResultOutboxRunManager;
use crate::services::result_store::ResultStore;
use crate::services::shared_token_service::SharedTokenService;
use crate::services::status_outbox::StatusOutbox;
use crate::services::{
    AgentAuthService, AgentConfigurationService, DeactivationService, InitialConfigurationService,
    MachineIdService,
};

const READY_BOUND: Duration = Duration::from_secs(10);

pub(crate) struct NatsServer {
    child: Child,
    port: u16,
    _store: TempDir,
}

impl NatsServer {
    pub(crate) fn start() -> Option<Self> {
        let binary = std::env::var("NATS_SERVER_BIN").unwrap_or_else(|_| "nats-server".to_string());
        let port = TcpListener::bind("127.0.0.1:0")
            .and_then(|listener| listener.local_addr())
            .expect("no free local port")
            .port();
        let store = tempfile::tempdir().unwrap();

        let spawned = Command::new(&binary)
            .args(["-a", "127.0.0.1", "-p", &port.to_string(), "-js", "-sd"])
            .arg(store.path())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn();
        let child = match spawned {
            Ok(child) => child,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
                if std::env::var("REQUIRE_NATS_SERVER").as_deref() == Ok("1") {
                    panic!("REQUIRE_NATS_SERVER=1 but `{binary}` is not installed");
                }
                eprintln!("skipping: `{binary}` is not installed (brew install nats-server)");
                return None;
            }
            Err(e) => panic!("failed to start `{binary}`: {e}"),
        };

        let server = Self {
            child,
            port,
            _store: store,
        };
        let started = Instant::now();
        while TcpStream::connect(("127.0.0.1", port)).is_err() {
            assert!(
                started.elapsed() < READY_BOUND,
                "nats-server did not start listening on {port}"
            );
            std::thread::sleep(Duration::from_millis(20));
        }
        Some(server)
    }

    pub(crate) fn url(&self) -> String {
        format!("nats://127.0.0.1:{}", self.port)
    }
}

impl Drop for NatsServer {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

pub(crate) const FAST: RetryTiming = RetryTiming {
    initial: Duration::from_millis(20),
    max: Duration::from_millis(40),
};

pub(crate) fn directories(dir: &TempDir) -> DirectoryManager {
    DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().join("app"),
        dir.path().join("secured"),
    )
}

/// Agent configuration of a registered machine whose access token is `machine-token`.
pub(crate) async fn registered_agent(dm: &DirectoryManager) -> AgentConfigurationService {
    let agent = AgentConfigurationService::new(dm.clone()).unwrap();
    agent
        .save_registration_data("machine".into(), "client".into(), "secret".into())
        .await
        .unwrap();
    agent
        .update_tokens("machine-token".into(), "refresh".into())
        .await
        .unwrap();
    agent
}

/// The agent's NATS connection manager for `url`, with an auth endpoint nothing listens on.
pub(crate) fn connection_manager(
    url: String,
    directories: &DirectoryManager,
    config: &AgentConfigurationService,
) -> NatsConnectionManager {
    let initial = InitialConfigurationService::new(directories.clone()).unwrap();
    let deactivation = DeactivationService::new(directories);
    let auth = AgentAuthService::new(
        AuthClient::new(
            "http://127.0.0.1:9".into(),
            reqwest::Client::new(),
            deactivation.clone(),
        ),
        config.clone(),
        SharedTokenService::new(directories.clone(), false),
    );
    NatsConnectionManager::new(
        url,
        config.clone(),
        initial.clone(),
        auth,
        LocalTlsConfigProvider::new(initial),
        deactivation,
        MachineIdService::new(directories),
    )
}

pub(crate) async fn wait_until(condition: impl Fn() -> bool) {
    tokio::time::timeout(Duration::from_secs(5), async {
        while !condition() {
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("condition met within the deadline");
}

/// Raw HTTP request as the mock server received it.
#[derive(Debug, Clone)]
pub(crate) struct Recorded {
    pub(crate) request_line: String,
    pub(crate) head: String,
    pub(crate) body: String,
}

/// Minimal HTTP/1.1 server answering with `statuses` in order and repeating the last one.
pub(crate) struct MockServer {
    pub(crate) url: String,
    requests: Arc<Mutex<Vec<Recorded>>>,
}

impl MockServer {
    pub(crate) fn requests(&self) -> Vec<Recorded> {
        self.requests.lock().unwrap().clone()
    }
}

pub(crate) async fn mock_server(statuses: &[u16]) -> MockServer {
    mock_server_with_body(statuses, "").await
}

/// Same as [`mock_server`], with `body` in every response.
pub(crate) async fn mock_server_with_body(statuses: &[u16], body: impl AsRef<[u8]>) -> MockServer {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    let requests = Arc::new(Mutex::new(Vec::new()));
    let recorder = requests.clone();
    let statuses = Arc::new(Mutex::new(
        statuses.iter().copied().collect::<VecDeque<_>>(),
    ));
    let reply_body = body.as_ref().to_vec();
    tokio::spawn(async move {
        while let Ok((mut socket, _)) = listener.accept().await {
            let recorder = recorder.clone();
            let statuses = statuses.clone();
            let reply_body = reply_body.clone();
            tokio::spawn(async move {
                let mut buf = vec![0u8; 8192];
                let mut read = 0;
                let (head_end, body_len) = loop {
                    let n = socket.read(&mut buf[read..]).await.unwrap_or(0);
                    read += n;
                    let text = String::from_utf8_lossy(&buf[..read]).to_string();
                    if let Some(end) = text.find("\r\n\r\n") {
                        let body_len = text
                            .to_ascii_lowercase()
                            .lines()
                            .find_map(|l| l.strip_prefix("content-length:"))
                            .and_then(|v| v.trim().parse::<usize>().ok())
                            .unwrap_or(0);
                        if read >= end + 4 + body_len || n == 0 {
                            break (end, body_len);
                        }
                    } else if n == 0 {
                        return;
                    }
                };
                let text = String::from_utf8_lossy(&buf[..read]).to_string();
                let head = text[..head_end].to_string();
                recorder.lock().unwrap().push(Recorded {
                    request_line: head.lines().next().unwrap_or_default().to_string(),
                    body: text[head_end + 4..(head_end + 4 + body_len).min(read)].to_string(),
                    head,
                });
                let status = {
                    let mut queue = statuses.lock().unwrap();
                    if queue.len() > 1 {
                        queue.pop_front().unwrap()
                    } else {
                        *queue.front().unwrap()
                    }
                };
                let reply_head = format!(
                    "HTTP/1.1 {status} X\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    reply_body.len()
                );
                let _ = socket.write_all(reply_head.as_bytes()).await;
                let _ = socket.write_all(&reply_body).await;
                let _ = socket.shutdown().await;
            });
        }
    });
    MockServer { url, requests }
}

/// Issued by the test CA for 127.0.0.1.
pub(crate) const SERVER_CERTIFICATE: &str = include_str!("test_support/server.pem");
/// Issued by the test CA for another name.
pub(crate) const OTHER_NAME_CERTIFICATE: &str = include_str!("test_support/other_name.pem");
/// The key of both.
pub(crate) const SERVER_KEY: &str = include_str!("test_support/server.key");
pub(crate) const TEST_CA_PATH: &str =
    concat!(env!("CARGO_MANIFEST_DIR"), "/src/test_support/ca.pem");

/// What [`tls_server`] does with a client after TLS.
#[derive(Clone, Copy, Debug)]
pub(crate) enum After {
    /// Answers the request with this HTTP status.
    Status(u16),
    CutUpgrade,
    CloseUpgraded,
    DropUpgraded,
    Silence,
}

/// The `host:port` of a server that speaks TLS 1.3 and WebSocket.
pub(crate) async fn tls_server(certificate: &str, after: After) -> String {
    let certificates = rustls_pemfile::certs(&mut certificate.as_bytes()).unwrap();
    let key = rustls_pemfile::pkcs8_private_keys(&mut SERVER_KEY.as_bytes()).unwrap();
    let config = ServerConfig::builder()
        .with_no_client_auth()
        .with_single_cert(
            certificates.into_iter().map(Into::into).collect(),
            PrivatePkcs8KeyDer::from(key[0].clone()).into(),
        )
        .unwrap();
    let acceptor = TlsAcceptor::from(Arc::new(config));
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let host = listener.local_addr().unwrap().to_string();
    tokio::spawn(async move {
        while let Ok((stream, _)) = listener.accept().await {
            // A client that only connects or refuses the certificate ends the handshake.
            if let Ok(stream) = acceptor.accept(stream).await {
                let _ = serve_after_tls(stream, after).await;
            }
        }
    });
    host
}

async fn serve_after_tls(
    mut stream: tokio_rustls::server::TlsStream<tokio::net::TcpStream>,
    after: After,
) -> Result<(), tokio_websockets::Error> {
    if let After::CloseUpgraded | After::DropUpgraded = after {
        let (_, mut socket) = ServerBuilder::new().accept(stream).await?;
        if let After::CloseUpgraded = after {
            socket.close().await?;
        }
        return Ok(());
    }
    if stream.read(&mut [0; 4096]).await? == 0 {
        return Ok(());
    }
    match after {
        After::Status(status) => {
            let answer = format!("HTTP/1.1 {status} X\r\nContent-Length: 0\r\n\r\n");
            stream.write_all(answer.as_bytes()).await?;
            stream.shutdown().await?;
        }
        After::Silence => std::future::pending().await,
        _ => {}
    }
    Ok(())
}

/// Reruns the test in a process of its own, since a process reads the proxy variables once. True in that process.
pub(crate) fn runs_behind_proxy(test: &str, proxy: &str) -> bool {
    const CHILD: &str = "OPENFRAME_TEST_BEHIND_PROXY";
    if std::env::var_os(CHILD).is_some() {
        return true;
    }
    let mut child = Command::new(std::env::current_exe().unwrap());
    child
        .args(["--exact", test])
        .envs([(CHILD, "1"), ("HTTPS_PROXY", proxy)]);
    for other in ["NO_PROXY", "no_proxy", "ALL_PROXY", "all_proxy"] {
        child.env_remove(other);
    }
    let child = child.output().unwrap();
    let output = String::from_utf8_lossy(&child.stdout);
    assert!(
        child.status.success() && output.contains("1 passed"),
        "{output}"
    );
    false
}

/// The durable status outbox as `lib.rs` wires it, with its flusher running; the store shows what is still pending,
/// the notifier starts a flush pass.
pub(crate) fn status_outbox(
    publisher: NatsMessagePublisher,
    directories: &DirectoryManager,
) -> (StatusOutbox, Arc<ResultStore>, Arc<tokio::sync::Notify>) {
    let store = Arc::new(ResultStore::open_or_degrade(
        directories.secured_dir().join("scheduled_outbox.redb"),
    ));
    let flush = Arc::new(tokio::sync::Notify::new());
    ResultOutboxRunManager::new(store.clone(), Arc::new(publisher.clone()), flush.clone()).start();
    (
        StatusOutbox::new(publisher, store.clone(), flush.clone()),
        store,
        flush,
    )
}

/// Waits until every queued status event was delivered.
pub(crate) async fn until_outbox_drained(store: &ResultStore) {
    tokio::time::timeout(Duration::from_secs(20), async {
        while store.len().await.unwrap() > 0 {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the status outbox never drained");
}

/// Bytes that do not compress, so the archive stays above the minimum download size.
pub(crate) fn agent_bytes() -> Vec<u8> {
    let mut state = 0x2545_f491_u32;
    (0..150 * 1024)
        .map(|_| {
            state ^= state << 13;
            state ^= state >> 17;
            state ^= state << 5;
            state as u8
        })
        .collect()
}

/// A release archive in the format this OS extracts, holding `entries`.
pub(crate) fn release_archive(entries: &[(&str, &[u8])]) -> (&'static str, Vec<u8>) {
    #[cfg(windows)]
    {
        use std::io::Write;
        let mut archive = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
        for (entry, bytes) in entries {
            archive
                .start_file(
                    *entry,
                    zip::write::SimpleFileOptions::default()
                        .compression_method(zip::CompressionMethod::Stored),
                )
                .unwrap();
            archive.write_all(bytes).unwrap();
        }
        ("release.zip", archive.finish().unwrap().into_inner())
    }
    #[cfg(unix)]
    {
        let mut archive = tar::Builder::new(flate2::write::GzEncoder::new(
            Vec::new(),
            flate2::Compression::fast(),
        ));
        for (entry, bytes) in entries {
            let mut header = tar::Header::new_gnu();
            header.set_size(bytes.len() as u64);
            header.set_mode(0o755);
            header.set_cksum();
            archive.append_data(&mut header, entry, *bytes).unwrap();
        }
        (
            "release.tar.gz",
            archive.into_inner().unwrap().finish().unwrap(),
        )
    }
}
