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
    let agent = AgentConfigurationService::new(dm.clone()).unwrap();
    let offset_path = tmp.path().join("log_stream_offset");
    let mut registry = LogSourceRegistry::new();
    registry.register(Box::new(FileLogSource::new(
        LogSourceKind::Openframe,
        log_path.to_path_buf(),
        offset_path.clone(),
    )));
    let log_key_service = Arc::new(LogKeyService::new(
        reqwest::Client::new(),
        "http://127.0.0.1:9".into(),
        initial.clone(),
        agent.clone(),
        deactivation.clone(),
    ));
    let mut connection = NatsLogConnection::new(
        url,
        "tenant".into(),
        LogStreamKey::Log("key".into()),
        "machine".into(),
        log_key_service,
        deactivation.clone(),
    );
    connection.connect().await.unwrap();
    let client = connection.jetstream.as_ref().unwrap().client();
    tokio::time::timeout(Duration::from_secs(10), async {
        while client.connection_state() != async_nats::connection::State::Connected {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the logs client connects");
    let (_source_tx, source_rx) = mpsc::channel(1);

    tokio::spawn(log_streaming_loop(
        registry,
        source_rx,
        LogRotationManager::new(log_path.to_path_buf(), offset_path),
        connection,
        batch_interval,
        "host".into(),
        "tenant".into(),
        initial,
        agent,
    ))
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

    tokio::time::timeout(Duration::from_secs(10), async {
        while stream.info().await.unwrap().state.messages < 3 {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("120 lines shipped as 3 batches in the first tick, not one batch per minute");
    shipper.abort();

    assert_eq!(
        std::fs::read_to_string(tmp.path().join("log_stream_offset")).unwrap(),
        backlog.len().to_string()
    );
}

#[tokio::test]
async fn a_client_whose_publishes_keep_failing_is_replaced() {
    let Some(server) = crate::test_support::NatsServer::start() else {
        return;
    };
    let tmp = tempfile::TempDir::new().unwrap();
    let nats_addr = server.url().replace("nats://", "");
    let proxy = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let proxy_url = format!("nats://{}", proxy.local_addr().unwrap());
    let (accepted_tx, mut accepted) = mpsc::unbounded_channel();
    let proxy_task = tokio::spawn(async move {
        while let Ok((mut inbound, _)) = proxy.accept().await {
            let _ = accepted_tx.send(());
            let nats_addr = nats_addr.clone();
            tokio::spawn(async move {
                let mut outbound = tokio::net::TcpStream::connect(nats_addr).await.unwrap();
                let _ = tokio::io::copy_bidirectional(&mut inbound, &mut outbound).await;
            });
        }
    });
    // No stream on the subject, so every publish fails.
    let (log_path, _) = write_log(&tmp, 1);

    let shipper = start_shipper(
        &tmp,
        proxy_url,
        &log_path,
        Duration::from_millis(100),
        &DeactivationService::new(&crate::test_support::directories(&tmp)),
    )
    .await;

    accepted.recv().await.expect("the first connection");
    tokio::time::timeout(Duration::from_secs(20), accepted.recv())
        .await
        .expect("a new connection after repeated publish failures")
        .unwrap();
    shipper.abort();
    proxy_task.abort();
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
    for _ in 0..5 {
        deactivation
            .on_gateway_status(reqwest::StatusCode::FORBIDDEN)
            .await;
    }
    assert!(deactivation.is_suspended());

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
    tokio::time::timeout(Duration::from_secs(10), async {
        while stream.info().await.unwrap().state.messages < 1 {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the line written during the pause is shipped once it ends");
    shipper.abort();

    assert_eq!(
        std::fs::read_to_string(tmp.path().join("log_stream_offset")).unwrap(),
        line.len().to_string()
    );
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
    let interval = Duration::from_secs(1);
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
