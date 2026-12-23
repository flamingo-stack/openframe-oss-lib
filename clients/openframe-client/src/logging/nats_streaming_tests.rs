use super::*;

#[test]
fn each_key_kind_uses_its_own_header() {
    assert_eq!(LogStreamKey::Log("k1".into()).header(), ("x-log-key", "k1"));
    assert_eq!(
        LogStreamKey::Initial("k2".into()).header(),
        ("x-initial-key", "k2")
    );
}

#[test]
fn a_stored_log_key_wins_over_the_initial_key() {
    assert_eq!(
        choose_key(Some("log".into()), Some("enroll".into())),
        Some(LogStreamKey::Log("log".into()))
    );
    assert_eq!(
        choose_key(Some(String::new()), Some("enroll".into())),
        Some(LogStreamKey::Initial("enroll".into()))
    );
    assert_eq!(
        choose_key(None, Some("enroll".into())),
        Some(LogStreamKey::Initial("enroll".into()))
    );
    assert_eq!(choose_key(Some(String::new()), Some(String::new())), None);
    assert_eq!(choose_key(None, None), None);
}

#[tokio::test]
async fn a_401_on_the_websocket_handshake_reaches_the_event_callback_as_a_client_error() {
    let server = crate::test_support::mock_server_with_body(&[401], "").await;
    let (tx, mut rx) = mpsc::unbounded_channel();
    let _client = async_nats::ConnectOptions::new()
        .retry_on_initial_connect()
        .event_callback(move |event| {
            let tx = tx.clone();
            async move {
                if let async_nats::Event::ClientError(err) = event {
                    let _ = tx.send(err);
                }
            }
        })
        .connect(server.url.replace("http://", "ws://").as_str())
        .await
        .unwrap();

    tokio::time::timeout(Duration::from_secs(10), rx.recv())
        .await
        .expect("a client error within the deadline")
        .unwrap();
}

#[test]
fn tenant_domain_drops_the_api_prefix() {
    assert_eq!(
        extract_tenant_domain("api.acme.openframe.ai"),
        "acme.openframe.ai"
    );
    assert_eq!(
        extract_tenant_domain("acme.openframe.ai"),
        "acme.openframe.ai"
    );
}

fn home_with_chat_log(root: &Path, name: &str, with_log: bool) -> PathBuf {
    let home = root.join(name);
    let logs_dir = get_chat_logs_directory(&home);
    std::fs::create_dir_all(&logs_dir).unwrap();
    if with_log {
        std::fs::write(
            logs_dir.join("openframe-chat.log"),
            "[2026-11-25][01:00:00][INFO][app_lib] old\n",
        )
        .unwrap();
    }
    home
}

#[test]
fn each_home_with_a_chat_log_becomes_one_source_once() {
    let tmp = tempfile::TempDir::new().unwrap();
    let secured = tmp.path().join("secured");
    std::fs::create_dir(&secured).unwrap();
    let homes = [
        home_with_chat_log(tmp.path(), "alice", true),
        home_with_chat_log(tmp.path(), "bob", false),
        home_with_chat_log(tmp.path(), "carol", true),
    ];
    let mut known = HashSet::new();

    let sources = new_chat_sources(&mut known, &homes, &secured);

    assert_eq!(sources.len(), 2);
    assert!(sources.iter().all(|s| s.name() == "openframe-chat"));
    assert!(new_chat_sources(&mut known, &homes, &secured).is_empty());
}

#[test]
fn a_chat_log_created_later_is_picked_up_on_the_next_scan() {
    let tmp = tempfile::TempDir::new().unwrap();
    let homes = [home_with_chat_log(tmp.path(), "alice", false)];
    let mut known = HashSet::new();
    assert!(new_chat_sources(&mut known, &homes, tmp.path()).is_empty());

    std::fs::write(
        get_chat_logs_directory(&homes[0]).join("openframe-chat.log"),
        "",
    )
    .unwrap();

    assert_eq!(new_chat_sources(&mut known, &homes, tmp.path()).len(), 1);
}

#[test]
fn the_offset_file_name_is_the_fnv1a_hash_of_the_log_path() {
    assert_eq!(path_hash(Path::new("")), 0xcbf2_9ce4_8422_2325);
    assert_eq!(path_hash(Path::new("a")), 0xaf63_dc4c_8601_ec8c);
}

const RECONNECT_DELAY: Duration = Duration::from_millis(200);

fn log_connection(
    tmp: &tempfile::TempDir,
    url: String,
    deactivation: &Arc<DeactivationService>,
) -> NatsLogConnection {
    let dm = crate::test_support::directories(tmp);
    let initial = InitialConfigurationService::new(dm.clone()).unwrap();
    let agent = AgentConfigurationService::new(dm).unwrap();
    let log_key_service = Arc::new(LogKeyService::new(
        reqwest::Client::new(),
        "http://127.0.0.1:9".into(),
        initial,
        agent,
        deactivation.clone(),
    ));
    NatsLogConnection::new(
        url,
        "tenant".into(),
        LogStreamKey::Log("key".into()),
        "machine".into(),
        log_key_service,
        deactivation.clone(),
    )
}

#[test]
fn the_logs_client_waits_five_seconds_between_connect_attempts() {
    let tmp = tempfile::TempDir::new().unwrap();
    let deactivation = DeactivationService::new(&crate::test_support::directories(&tmp));
    let connection = log_connection(&tmp, "nats://127.0.0.1:9".into(), &deactivation);
    assert_eq!(connection.reconnect_delay, Duration::from_secs(5));
}

/// A log connection to the NATS server at `url`, returned once its client is connected.
async fn connected_log_connection(
    tmp: &tempfile::TempDir,
    url: String,
    deactivation: &Arc<DeactivationService>,
    reconnect_delay: Duration,
) -> NatsLogConnection {
    let mut connection =
        log_connection(tmp, url, deactivation).with_reconnect_delay(reconnect_delay);
    connection.connect().await.unwrap();
    let client = connection.jetstream.as_ref().unwrap().client();
    tokio::time::timeout(Duration::from_secs(10), async {
        while client.connection_state() != async_nats::connection::State::Connected {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the logs client connects");
    connection
}

/// Starts the shipper on `log_path` against the NATS server at `url`, once its client is connected.
async fn start_shipper(
    tmp: &tempfile::TempDir,
    url: String,
    log_path: &Path,
    batch_interval: Duration,
    deactivation: &Arc<DeactivationService>,
) -> tokio::task::JoinHandle<()> {
    let dm = crate::test_support::directories(tmp);
    let initial = InitialConfigurationService::new(dm.clone()).unwrap();
    let agent = AgentConfigurationService::new(dm).unwrap();
    let offset_path = tmp.path().join("log_stream_offset");
    let mut registry = LogSourceRegistry::new();
    registry.register(Box::new(FileLogSource::new(
        LogSourceKind::Openframe,
        log_path.to_path_buf(),
        offset_path.clone(),
    )));
    let connection = connected_log_connection(tmp, url, deactivation, RECONNECT_DELAY).await;
    let (_source_tx, source_rx) = mpsc::channel(1);

    tokio::spawn(log_streaming_loop(
        registry,
        source_rx,
        LogRotationManager::new(log_path.to_path_buf(), offset_path),
        connection,
        batch_interval,
        Duration::from_millis(100),
        "host".into(),
        "tenant".into(),
        initial,
        agent,
    ))
}

/// A TCP proxy in front of `nats_url` that reports each accepted connection.
struct Proxy {
    url: String,
    accepted: mpsc::UnboundedReceiver<()>,
    /// While false, new connections are closed at once.
    open: Arc<std::sync::atomic::AtomicBool>,
    links: Arc<std::sync::Mutex<Vec<tokio::task::JoinHandle<()>>>>,
    task: tokio::task::JoinHandle<()>,
}

impl Proxy {
    async fn start(nats_url: String) -> Self {
        let nats_addr = nats_url.replace("nats://", "");
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("nats://{}", listener.local_addr().unwrap());
        let (accepted_tx, accepted) = mpsc::unbounded_channel();
        let open = Arc::new(std::sync::atomic::AtomicBool::new(true));
        let links = Arc::new(std::sync::Mutex::new(Vec::new()));
        let (task_open, task_links) = (open.clone(), links.clone());
        let task = tokio::spawn(async move {
            while let Ok((mut inbound, _)) = listener.accept().await {
                let _ = accepted_tx.send(());
                if !task_open.load(std::sync::atomic::Ordering::Relaxed) {
                    continue;
                }
                let nats_addr = nats_addr.clone();
                task_links.lock().unwrap().push(tokio::spawn(async move {
                    let mut outbound = tokio::net::TcpStream::connect(nats_addr).await.unwrap();
                    let _ = tokio::io::copy_bidirectional(&mut inbound, &mut outbound).await;
                }));
            }
        });
        Self {
            url,
            accepted,
            open,
            links,
            task,
        }
    }

    /// Cuts every open connection and refuses new ones.
    fn cut(&self) {
        self.open.store(false, std::sync::atomic::Ordering::Relaxed);
        for link in self.links.lock().unwrap().drain(..) {
            link.abort();
        }
    }

    async fn accepts_within(&mut self, wait: Duration) -> usize {
        let mut count = 0;
        let _ = tokio::time::timeout(wait, async {
            while self.accepted.recv().await.is_some() {
                count += 1;
            }
        })
        .await;
        count
    }
}

impl Drop for Proxy {
    fn drop(&mut self) {
        self.task.abort();
        self.cut();
    }
}

async fn pause(deactivation: &DeactivationService) {
    for _ in 0..5 {
        deactivation
            .on_gateway_status(reqwest::StatusCode::FORBIDDEN)
            .await;
    }
    assert!(deactivation.is_suspended());
}

/// Waits until the shipper has saved `offset` as its position: after the ack, so after the stream holds the batch.
async fn wait_for_offset(tmp: &tempfile::TempDir, offset: usize, expect: &str) {
    let path = tmp.path().join("log_stream_offset");
    tokio::time::timeout(Duration::from_secs(10), async {
        while std::fs::read_to_string(&path).ok() != Some(offset.to_string()) {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect(expect);
}

fn write_log(tmp: &tempfile::TempDir, lines: usize) -> (PathBuf, String) {
    let log_path = tmp.path().join("openframe.log");
    let content: String = (0..lines)
        .map(|n| format!("2026-04-06T14:15:10.{n:03}Z INFO openframe::test: message {n}\n"))
        .collect();
    std::fs::write(&log_path, &content).unwrap();
    (log_path, content)
}

#[tokio::test]
async fn a_backlog_bigger_than_one_batch_is_shipped_in_one_tick() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let tester = async_nats::connect(server.url()).await.unwrap();
    let mut stream = jetstream::new(tester)
        .create_stream(jetstream::stream::Config {
            name: "AGENT_LOGS".into(),
            subjects: vec![NATS_SUBJECT.into()],
            ..Default::default()
        })
        .await
        .unwrap();
    let (log_path, backlog) = write_log(&tmp, 120);

    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        Duration::from_secs(BATCH_INTERVAL_SECS),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;

    wait_for_offset(
        &tmp,
        backlog.len(),
        "120 lines shipped in the first tick, not one batch per minute",
    )
    .await;
    shipper.abort();

    assert_eq!(stream.info().await.unwrap().state.messages, 3);
}

#[tokio::test]
async fn a_backlog_bigger_than_one_tick_keeps_draining_before_the_next_minute() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let tester = async_nats::connect(server.url()).await.unwrap();
    let mut stream = jetstream::new(tester)
        .create_stream(jetstream::stream::Config {
            name: "AGENT_LOGS".into(),
            subjects: vec![NATS_SUBJECT.into()],
            ..Default::default()
        })
        .await
        .unwrap();
    let lines = MAX_BATCHES_PER_TICK * MAX_LOGS_PER_BATCH * 2 + 200;
    let (log_path, backlog) = write_log(&tmp, lines);
    let logs = capture_logs();

    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        Duration::from_secs(BATCH_INTERVAL_SECS),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;

    wait_for_offset(
        &tmp,
        backlog.len(),
        "a backlog of several ticks drained without waiting a minute per tick",
    )
    .await;
    shipper.abort();

    assert_eq!(
        stream.info().await.unwrap().state.messages,
        lines.div_ceil(MAX_LOGS_PER_BATCH) as u64
    );
    let text = logs.text();
    assert_eq!(
        text.matches("NATS logs: backlog, sending every").count(),
        1,
        "{text}"
    );
    assert!(
        text.contains("NATS logs: backlog drained after 2 fast runs"),
        "{text}"
    );
}

/// Byte offset after the first `lines` lines of `content`.
fn offset_after(content: &str, lines: usize) -> usize {
    content
        .split_inclusive('\n')
        .take(lines)
        .map(str::len)
        .sum()
}

/// Log lines of this thread, which runs the shipper in a `#[tokio::test]`, while the returned value lives.
struct CapturedLogs {
    lines: Arc<std::sync::Mutex<Vec<u8>>>,
    _guard: tracing::subscriber::DefaultGuard,
}

impl CapturedLogs {
    fn text(&self) -> String {
        String::from_utf8_lossy(&self.lines.lock().unwrap()).into_owned()
    }
}

struct LogSink(Arc<std::sync::Mutex<Vec<u8>>>);

impl std::io::Write for LogSink {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        self.0.lock().unwrap().extend_from_slice(buf);
        Ok(buf.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

fn capture_logs() -> CapturedLogs {
    let lines = Arc::new(std::sync::Mutex::new(Vec::new()));
    let sink = lines.clone();
    let subscriber = tracing_subscriber::fmt()
        .with_ansi(false)
        .with_writer(move || LogSink(sink.clone()))
        .finish();
    CapturedLogs {
        lines,
        _guard: tracing::subscriber::set_default(subscriber),
    }
}

async fn logs_stream(server: &crate::test_support::NatsServer) -> jetstream::stream::Stream {
    let tester = async_nats::connect(server.url()).await.unwrap();
    jetstream::new(tester)
        .create_stream(jetstream::stream::Config {
            name: "AGENT_LOGS".into(),
            subjects: vec![NATS_SUBJECT.into()],
            ..Default::default()
        })
        .await
        .unwrap()
}

#[tokio::test]
async fn a_tick_that_empties_the_log_keeps_the_regular_pace() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let _stream = logs_stream(&server).await;
    let (log_path, first) = write_log(&tmp, MAX_LOGS_PER_BATCH * 2);

    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        Duration::from_secs(BATCH_INTERVAL_SECS),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;
    wait_for_offset(&tmp, first.len(), "the first tick ships the log").await;
    let more = "2026-04-06T14:15:11.000Z INFO openframe::test: later\n".repeat(10);
    std::fs::write(&log_path, format!("{first}{more}")).unwrap();

    tokio::time::sleep(Duration::from_secs(1)).await;
    shipper.abort();
    assert_eq!(
        std::fs::read_to_string(tmp.path().join("log_stream_offset")).unwrap(),
        first.len().to_string(),
        "lines written after a tick that emptied the log wait for the next regular tick"
    );
}

#[tokio::test]
async fn a_tick_whose_publish_fails_after_some_batches_keeps_the_regular_pace() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let tester = async_nats::connect(server.url()).await.unwrap();
    // The stream refuses a fourth message, so the first tick sends 3 batches and then fails.
    let _stream = jetstream::new(tester)
        .create_stream(jetstream::stream::Config {
            name: "AGENT_LOGS".into(),
            subjects: vec![NATS_SUBJECT.into()],
            max_messages: 3,
            discard: jetstream::stream::DiscardPolicy::New,
            ..Default::default()
        })
        .await
        .unwrap();
    let (log_path, backlog) = write_log(&tmp, MAX_BATCHES_PER_TICK * MAX_LOGS_PER_BATCH * 2);
    let logs = capture_logs();

    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        Duration::from_secs(BATCH_INTERVAL_SECS),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;
    wait_for_offset(
        &tmp,
        offset_after(&backlog, 3 * MAX_LOGS_PER_BATCH),
        "three batches are acked",
    )
    .await;

    tokio::time::sleep(Duration::from_secs(1)).await;
    shipper.abort();
    assert!(
        logs.text().contains("Failed to publish log batch"),
        "{}",
        logs.text()
    );
    assert!(
        !logs.text().contains("NATS logs: backlog"),
        "a failed tick is not a backlog tick: {}",
        logs.text()
    );
}

#[tokio::test]
async fn a_backlog_that_outlasts_the_fast_ticks_falls_back_to_the_regular_pace() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let _stream = logs_stream(&server).await;
    let per_tick = MAX_BATCHES_PER_TICK * MAX_LOGS_PER_BATCH;
    // The first tick plus MAX_BACKLOG_TICKS fast ones, and more lines than they can carry.
    let fast = per_tick * (MAX_BACKLOG_TICKS as usize + 1);
    let (log_path, backlog) = write_log(&tmp, fast + per_tick);

    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        Duration::from_secs(BATCH_INTERVAL_SECS),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;
    let offset = offset_after(&backlog, fast);
    wait_for_offset(&tmp, offset, "the fast ticks ship their share").await;

    tokio::time::sleep(Duration::from_secs(1)).await;
    shipper.abort();
    assert_eq!(
        std::fs::read_to_string(tmp.path().join("log_stream_offset")).unwrap(),
        offset.to_string(),
        "after MAX_BACKLOG_TICKS fast ticks the next one waits the regular minute"
    );
}

#[tokio::test]
async fn a_client_whose_publishes_keep_failing_is_replaced() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let mut proxy = Proxy::start(server.url()).await;
    // No stream on the subject, so every publish fails.
    let (log_path, _) = write_log(&tmp, 1);

    let shipper = start_shipper(
        &tmp,
        proxy.url.clone(),
        &log_path,
        Duration::from_millis(100),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;

    proxy.accepted.recv().await.expect("the first connection");
    tokio::time::timeout(Duration::from_secs(20), proxy.accepted.recv())
        .await
        .expect("a new connection after repeated publish failures")
        .unwrap();
    shipper.abort();
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn a_paused_client_that_loses_its_connection_waits_before_reconnecting() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let mut proxy = Proxy::start(server.url()).await;
    let deactivation = DeactivationService::new(&crate::test_support::directories(&tmp));
    let _connection =
        connected_log_connection(&tmp, proxy.url.clone(), &deactivation, RECONNECT_DELAY).await;
    proxy.accepted.recv().await.expect("the first connection");
    pause(&deactivation).await;

    proxy.cut();

    assert_eq!(
        proxy.accepts_within(RECONNECT_DELAY * 5).await,
        0,
        "no reconnect within five times the delay used outside a pause"
    );
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn a_client_replaced_before_the_pause_keeps_retrying_until_it_runs_out() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let mut proxy = Proxy::start(server.url()).await;
    let deactivation = DeactivationService::new(&crate::test_support::directories(&tmp));
    let delay = Duration::from_millis(500);
    let mut connection =
        connected_log_connection(&tmp, proxy.url.clone(), &deactivation, delay).await;
    proxy.accepted.recv().await.expect("the first connection");
    // The old client is reconnecting when it is replaced, as after repeated publish failures.
    proxy.cut();
    let old_client = connection.jetstream.as_ref().unwrap().client();
    tokio::time::timeout(Duration::from_secs(10), async {
        while old_client.connection_state() == async_nats::connection::State::Connected {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the old client notices the cut");
    drop(old_client);
    connection.connect().await.unwrap();
    pause(&deactivation).await;
    // Delays chosen before the pause still run out: the first attempts of both clients.
    proxy
        .accepts_within(delay + Duration::from_millis(800))
        .await;

    tokio::time::timeout(Duration::from_secs(3), proxy.accepted.recv())
        .await
        .expect("the replaced client keeps the short delay, so it does not linger for hours")
        .unwrap();
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn a_paused_agent_ships_no_logs_until_the_pause_ends() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let tester = async_nats::connect(server.url()).await.unwrap();
    let mut stream = jetstream::new(tester)
        .create_stream(jetstream::stream::Config {
            name: "AGENT_LOGS".into(),
            subjects: vec![NATS_SUBJECT.into()],
            ..Default::default()
        })
        .await
        .unwrap();
    let deactivation = DeactivationService::new(&crate::test_support::directories(&tmp));
    let (log_path, _) = write_log(&tmp, 0);
    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        Duration::from_millis(100),
        &deactivation,
    )
    .await;
    pause(&deactivation).await;

    let (_, line) = write_log(&tmp, 1);
    tokio::time::sleep(Duration::from_secs(1)).await;
    assert_eq!(
        stream.info().await.unwrap().state.messages,
        0,
        "nothing published while paused"
    );

    deactivation
        .on_gateway_status(reqwest::StatusCode::OK)
        .await;
    wait_for_offset(
        &tmp,
        line.len(),
        "the line written during the pause is shipped once it ends",
    )
    .await;
    shipper.abort();
}

#[tokio::test]
async fn ticks_missed_while_the_process_was_frozen_are_not_replayed() {
    use futures::StreamExt;
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let tester = async_nats::connect(server.url()).await.unwrap();
    // A full stream that refuses new messages, so every publish fails at once.
    let js = jetstream::new(tester.clone());
    js.create_stream(jetstream::stream::Config {
        name: "AGENT_LOGS".into(),
        subjects: vec![NATS_SUBJECT.into()],
        max_messages: 1,
        discard: jetstream::stream::DiscardPolicy::New,
        ..Default::default()
    })
    .await
    .unwrap();
    js.publish(NATS_SUBJECT, "full".into())
        .await
        .unwrap()
        .await
        .unwrap();
    // Core subscribers see every publish attempt, refused or not.
    let mut attempts = tester.subscribe(NATS_SUBJECT).await.unwrap();
    tester.flush().await.unwrap();
    let (log_path, _) = write_log(&tmp, 1);
    let interval = Duration::from_millis(400);
    let shipper = start_shipper(
        &tmp,
        server.url(),
        &log_path,
        interval,
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;
    tokio::time::timeout(Duration::from_secs(10), attempts.next())
        .await
        .expect("the first tick publishes");

    // Freeze the current-thread runtime for 5 intervals, as a suspended process does.
    std::thread::sleep(interval * 5);

    let mut after_freeze = 0;
    let _ = tokio::time::timeout(interval / 2, async {
        while attempts.next().await.is_some() {
            after_freeze += 1;
        }
    })
    .await;
    assert_eq!(
        after_freeze, 1,
        "one publish right after the freeze, not one per missed tick"
    );
    shipper.abort();
}
