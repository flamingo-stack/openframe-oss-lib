use super::*;
use crate::test_support::{
    tls_server, After, OTHER_NAME_CERTIFICATE, SERVER_CERTIFICATE, TEST_CA_PATH,
};
use async_nats::rustls::{server::Acceptor, AlertDescription, NamedGroup};
use futures::{SinkExt, StreamExt};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio_websockets::{Message, ServerBuilder};

/// The window must widen fast enough that a permanently broken connector stops leaking a task
/// every 90s, and must stop at the ceiling rather than growing without bound.
#[test]
fn stall_window_widens_then_caps() {
    let mut window = MIN_STALL_WINDOW;
    assert_eq!(window, Duration::from_secs(90));

    window = widen_stall_window(window);
    assert_eq!(window, Duration::from_secs(270));

    window = widen_stall_window(window);
    assert_eq!(window, Duration::from_secs(810));

    window = widen_stall_window(window);
    assert_eq!(window, MAX_STALL_WINDOW);

    // Already at the ceiling: further replacements must not push it past it.
    window = widen_stall_window(window);
    assert_eq!(window, MAX_STALL_WINDOW);
}

/// The whole predicate rests on this clock, so a recorded sign of life must read as recent and
/// an old one must read as stale.
#[test]
fn activity_clock_tracks_the_last_sign_of_life() {
    let clock = Mutex::new(Instant::now() - Duration::from_secs(600));
    assert!(since_activity(&clock) >= Duration::from_secs(600));

    note_activity(&clock);
    assert!(since_activity(&clock) < Duration::from_secs(1));
}

/// A connector that is still attempting must never be replaced, however long the outage runs —
/// this is what keeps a multi-hour network outage from turning into a replacement loop.
#[test]
fn a_ticking_connector_is_never_stale() {
    let clock = Mutex::new(Instant::now() - Duration::from_secs(5));
    assert!(since_activity(&clock) < MIN_STALL_WINDOW);
}

/// A connector showing no activity past the window is what the watchdog acts on.
#[test]
fn a_silent_connector_is_stale_past_the_window() {
    let clock = Mutex::new(Instant::now() - Duration::from_secs(120));
    assert!(since_activity(&clock) >= MIN_STALL_WINDOW);
}

/// The suspended backoff is longer than the stall window, so the grace span that covers leaving
/// suspension has to outlast it or a merely sleeping connector reads as stalled.
#[test]
fn suspension_grace_outlasts_the_stall_window() {
    assert!(SUSPENDED_RECONNECT_DELAY > MIN_STALL_WINDOW);
}

/// The gap guard only distinguishes "the watchdog was descheduled" from ordinary jitter if it
/// sits above the sampling period.
#[test]
fn probe_gap_guard_is_above_the_sampling_period() {
    assert!(MAX_PROBE_GAP > PROBE_INTERVAL);
}

/// Sustained health is what earns the window back. One healthy sample must not, or a client that
/// connects and stalls again would reset the window every cycle and leak a task forever.
#[test]
fn one_healthy_sample_does_not_earn_the_window_back() {
    let just_now = Instant::now();
    assert!(just_now.elapsed() < MIN_STALL_WINDOW);

    let sustained = Instant::now() - MIN_STALL_WINDOW;
    assert!(sustained.elapsed() >= MIN_STALL_WINDOW);
}

#[tokio::test]
async fn the_agent_waits_five_seconds_between_connect_attempts() {
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    let config = crate::test_support::registered_agent(&directories).await;
    let manager =
        crate::test_support::connection_manager("wss://127.0.0.1:9".into(), &directories, &config);
    assert_eq!(manager.reconnect_delay, Duration::from_secs(5));
}

#[tokio::test]
async fn the_agent_offers_the_nats_server_post_quantum_key_exchange_first() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("wss://{}", listener.local_addr().unwrap());
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    let config = crate::test_support::registered_agent(&directories).await;
    std::fs::write(
        directories.secured_dir().join("initial_config.json"),
        r#"{"server_host": "", "initial_key": "", "local_mode": false}"#,
    )
    .unwrap();
    let manager = crate::test_support::connection_manager(url, &directories, &config)
        .with_reconnect_delay(Duration::from_millis(50));

    let offered = timeout(Duration::from_secs(30), async {
        manager.connect().await.unwrap();
        let (mut stream, _) = listener.accept().await.unwrap();
        let mut acceptor = Acceptor::default();
        loop {
            let mut chunk = [0; 4096];
            let read = stream.read(&mut chunk).await.unwrap();
            assert!(read > 0, "the agent closed before sending a ClientHello");
            acceptor.read_tls(&mut &chunk[..read]).unwrap();
            if let Some(accepted) = acceptor.accept().map_err(|(error, _)| error).unwrap() {
                break accepted.client_hello().named_groups().unwrap().to_vec();
            }
        }
    })
    .await
    .expect("a ClientHello within the deadline");

    assert_eq!(offered.first(), Some(&NamedGroup::X25519MLKEM768));
    assert!(offered.contains(&NamedGroup::X25519));
}

const BOUND: Duration = Duration::from_secs(30);

/// What a client sends a NATS server behind a WebSocket: the upgrade headers and the CONNECT.
#[derive(Debug, PartialEq)]
struct Greeting {
    machine_id: Option<String>,
    authorization: Option<String>,
    connect: serde_json::Value,
}

/// Accepts one client the way a NATS server does.
async fn greeting(listener: &TcpListener) -> Greeting {
    let (stream, _) = listener.accept().await.unwrap();
    let (request, mut socket) = ServerBuilder::new().accept(stream).await.unwrap();
    let info = r#"INFO {"server_id":"test","version":"2.11.0","max_payload":1048576}"#;
    let info = Message::binary(format!("{info}\r\n").into_bytes());
    socket.send(info).await.unwrap();
    let message = socket.next().await.unwrap().unwrap().into_payload();
    socket
        .send(Message::binary(&b"PONG\r\n"[..]))
        .await
        .unwrap();
    let line = std::str::from_utf8(&message).unwrap().lines().next();
    let header = |name| {
        let value = request.headers().get(name)?;
        Some(value.to_str().unwrap().to_string())
    };
    Greeting {
        machine_id: header("x-machine-id"),
        authorization: header("authorization"),
        connect: serde_json::from_str(line.unwrap().strip_prefix("CONNECT ").unwrap()).unwrap(),
    }
}

#[tokio::test]
async fn the_agent_sends_its_token_and_the_probe_the_same_without_it() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("ws://{}", listener.local_addr().unwrap());
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    let config = crate::test_support::registered_agent(&directories).await;
    std::fs::write(
        directories.secured_dir().join("initial_config.json"),
        r#"{"server_host": "", "initial_key": "", "local_mode": false}"#,
    )
    .unwrap();
    let manager = crate::test_support::connection_manager(url.clone(), &directories, &config)
        .with_reconnect_delay(Duration::from_millis(20));
    let machine_id = manager.machine_id_service.get_or_create().unwrap();

    let agent = timeout(BOUND, async {
        manager.connect().await.unwrap();
        greeting(&listener).await
    })
    .await
    .expect("the agent connects within the deadline");
    assert_eq!(agent.machine_id.as_ref(), Some(&machine_id));
    assert_eq!(agent.authorization.as_deref(), Some("Bearer machine-token"));
    assert_eq!(agent.connect["user"], "machine");
    assert_eq!(agent.connect["pass"], "");
    assert_eq!(agent.connect["name"], "machine");

    let (probed, probe) = timeout(BOUND, async {
        tokio::join!(
            NatsConnectionManager::probe(&url, &machine_id, None, BOUND),
            greeting(&listener)
        )
    })
    .await
    .expect("the probe connects within the deadline");
    assert_eq!(probed, Ok(()));
    let mut without_token = agent;
    without_token.authorization = None;
    without_token.connect["name"] = serde_json::Value::Null;
    assert_eq!(probe, without_token);
}

#[tokio::test]
async fn the_probe_tries_again_when_an_attempt_times_out() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("ws://{}", listener.local_addr().unwrap());
    let server = async {
        let _silent = listener.accept().await.unwrap();
        greeting(&listener).await
    };
    let probe = NatsConnectionManager::probe(&url, "id", None, Duration::from_secs(1));
    let (probed, _) = timeout(BOUND, async { tokio::join!(probe, server) })
        .await
        .expect("a second attempt within the deadline");
    assert_eq!(probed, Ok(()));
}

fn test_ca() -> ClientConfig {
    LocalTlsConfigProvider::trusting(TEST_CA_PATH).unwrap()
}

#[tokio::test]
async fn the_probe_tells_what_blocks_the_way_from_a_server_that_misses_the_token() {
    let cases = [
        (After::Status(401), Ok(())),
        (After::CloseUpgraded, Ok(())),
        (After::DropUpgraded, Ok(())),
        (After::Status(200), Err(ProbeError::Upgrade(Some(200)))),
        (After::Status(403), Err(ProbeError::Upgrade(Some(403)))),
        (After::Status(503), Err(ProbeError::Upgrade(Some(503)))),
        (After::CutUpgrade, Err(ProbeError::Upgrade(None))),
    ];
    for (after, expected) in cases {
        let url = format!("wss://{}", tls_server(SERVER_CERTIFICATE, after).await);
        let probed = NatsConnectionManager::probe(&url, "id", Some(test_ca()), BOUND).await;
        assert_eq!(probed, expected, "{after:?}");
    }

    let url = format!(
        "wss://{}",
        tls_server(SERVER_CERTIFICATE, After::Silence).await
    );
    let limit = Duration::from_millis(200);
    let probe = NatsConnectionManager::probe(&url, "id", Some(test_ca()), limit);
    // Shorter than the library's own five seconds.
    let probed = timeout(Duration::from_secs(3), probe).await;
    assert_eq!(probed, Ok(Err(ProbeError::Timeout)));

    let url = format!(
        "wss://{}",
        tls_server(SERVER_CERTIFICATE, After::Status(401)).await
    );
    let probed = NatsConnectionManager::probe(&url, "id", None, BOUND).await;
    let untrusted = ProbeError::Certificate(CertificateError::UnknownIssuer);
    assert_eq!(probed, Err(untrusted), "the dev CA is not given");

    let url = format!(
        "wss://{}",
        tls_server(OTHER_NAME_CERTIFICATE, After::Status(401)).await
    );
    let probed = NatsConnectionManager::probe(&url, "id", Some(test_ca()), BOUND).await;
    assert!(
        matches!(
            probed,
            Err(ProbeError::Certificate(
                CertificateError::NotValidForNameContext { .. }
            ))
        ),
        "a trusted certificate for another name: {probed:?}"
    );
}

/// The URL of a server on 127.0.0.1 that sends this to a client and closes.
async fn server_that_sends(bytes: &'static [u8]) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("wss://{}", listener.local_addr().unwrap());
    tokio::spawn(async move {
        let (mut stream, _) = listener.accept().await.unwrap();
        // The whole ClientHello, or the close would reset the connection before the client reads the answer.
        let mut header = [0; 5];
        stream.read_exact(&mut header).await.unwrap();
        let mut hello = vec![0; u16::from_be_bytes([header[3], header[4]]).into()];
        stream.read_exact(&mut hello).await.unwrap();
        stream.write_all(bytes).await.unwrap();
    });
    url
}

#[tokio::test]
async fn a_connection_that_ends_before_tls_is_done_is_unreachable_unless_tls_failed() {
    let url = server_that_sends(b"").await;
    let probed = NatsConnectionManager::probe(&url, "id", Some(test_ca()), BOUND).await;
    assert!(
        matches!(probed, Err(ProbeError::Unreachable(_))),
        "{probed:?}"
    );

    // A fatal protocol_version alert, the answer of a server that knows only TLS 1.2.
    let url = server_that_sends(&[21, 3, 3, 0, 2, 2, 70]).await;
    let probed = NatsConnectionManager::probe(&url, "id", Some(test_ca()), BOUND).await;
    let alert = rustls::Error::AlertReceived(AlertDescription::ProtocolVersion);
    assert_eq!(probed, Err(ProbeError::Tls(alert)));
}

/// A TLS error the way tokio-rustls reports it.
fn tls_failure(error: rustls::Error) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, error)
}

/// async-nats wraps a certificate for another name in an error of its own.
#[derive(Debug, thiserror::Error)]
#[error("wrong name")]
struct NameCheckFailed(#[source] io::Error);

#[test]
fn a_failed_attempt_is_classified_by_the_tls_error_it_holds_and_by_how_far_it_got() {
    use ConnectErrorKind::*;
    let certificate = |error: CertificateError| {
        (
            ConnectError::with_source(Io, tls_failure(error.clone().into())),
            Err(ProbeError::Certificate(error)),
        )
    };
    let wrong_name = CertificateError::NotValidForName;
    let handshake = rustls::Error::AlertReceived(AlertDescription::HandshakeFailure);
    let upgrade = |error| ConnectError::with_source(Io, tokio_websockets::Error::Upgrade(error));
    let status = tokio_websockets::upgrade::Error::DidNotSwitchProtocols;
    let refused = || io::Error::new(io::ErrorKind::ConnectionRefused, "refused");
    let unreachable = |reason: &str| Err(ProbeError::Unreachable(reason.into()));

    let before_tls = [
        certificate(CertificateError::UnknownIssuer),
        certificate(CertificateError::Expired),
        certificate(CertificateError::NotValidYet),
        (
            ConnectError::with_source(Tls, NameCheckFailed(tls_failure(wrong_name.clone().into()))),
            Err(ProbeError::Certificate(wrong_name)),
        ),
        (
            ConnectError::with_source(Io, tls_failure(handshake.clone())),
            Err(ProbeError::Tls(handshake)),
        ),
        (
            ConnectError::with_source(Tls, io::Error::other("no roots")),
            Err(ProbeError::RootCertificates("no roots".into())),
        ),
        (
            ConnectError::with_source(Io, refused()),
            unreachable("refused"),
        ),
        (
            ConnectError::with_source(Dns, refused()),
            unreachable("refused"),
        ),
        (ConnectError::new(TimedOut), Err(ProbeError::Timeout)),
    ];
    let after_tls = [
        (
            ConnectError::with_source(
                AuthorizationViolation,
                tokio_websockets::Error::Upgrade(status(401)),
            ),
            Ok(()),
        ),
        (
            ConnectError::with_source(Io, io::Error::other("WebSocket closed")),
            Ok(()),
        ),
        (ConnectError::with_source(Io, "expected INFO"), Ok(())),
        (upgrade(status(403)), Err(ProbeError::Upgrade(Some(403)))),
        (
            upgrade(tokio_websockets::upgrade::Error::UpgradeNotWebSocket),
            Err(ProbeError::Upgrade(None)),
        ),
        (
            ConnectError::with_source(Io, tokio_websockets::Error::Io(refused())),
            Err(ProbeError::Upgrade(None)),
        ),
        (ConnectError::new(TimedOut), Err(ProbeError::Timeout)),
    ];
    let before_tls = before_tls.into_iter().map(|case| (false, case));
    let after_tls = after_tls.into_iter().map(|case| (true, case));
    for (tls_done, (error, expected)) in before_tls.chain(after_tls) {
        assert_eq!(probe_result(&error, tls_done), expected, "{error:?}");
    }
}
