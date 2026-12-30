use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use async_nats::connection::State;
use async_nats::jetstream;
use tempfile::TempDir;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::Notify;
use tokio::task::JoinHandle;
use tokio::time::{timeout, Duration};

use super::*;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::result_store::ResultStore;
use crate::test_support::{
    connection_manager, directories, registered_agent, status_outbox, NatsServer,
};

const BOUND: Duration = Duration::from_secs(20);

/// Forwards to nats-server; can swallow what the client sends and drop every open connection.
struct Proxy {
    url: String,
    swallow: Arc<AtomicBool>,
    swallowed: Arc<AtomicUsize>,
    accepted: Arc<AtomicUsize>,
    links: Arc<Mutex<Vec<JoinHandle<()>>>>,
    accept: JoinHandle<()>,
}

impl Proxy {
    async fn start(server: &NatsServer) -> Self {
        let upstream = server.url().replace("nats://", "");
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("nats://{}", listener.local_addr().unwrap());
        let swallow = Arc::new(AtomicBool::new(false));
        let swallowed = Arc::new(AtomicUsize::new(0));
        let accepted = Arc::new(AtomicUsize::new(0));
        let links: Arc<Mutex<Vec<JoinHandle<()>>>> = Arc::default();
        let accept = tokio::spawn({
            let (swallow, swallowed, accepted, links) = (
                swallow.clone(),
                swallowed.clone(),
                accepted.clone(),
                links.clone(),
            );
            async move {
                while let Ok((inbound, _)) = listener.accept().await {
                    let outbound = TcpStream::connect(&upstream).await.unwrap();
                    let (mut from_client, mut to_client) = inbound.into_split();
                    let (mut from_server, mut to_server) = outbound.into_split();
                    let (swallow, swallowed) = (swallow.clone(), swallowed.clone());
                    let up = tokio::spawn(async move {
                        let mut buf = [0u8; 16 * 1024];
                        loop {
                            let n = match from_client.read(&mut buf).await {
                                Ok(0) | Err(_) => break,
                                Ok(n) => n,
                            };
                            if swallow.load(Ordering::SeqCst) {
                                swallowed.fetch_add(n, Ordering::SeqCst);
                                continue;
                            }
                            if to_server.write_all(&buf[..n]).await.is_err() {
                                break;
                            }
                        }
                    });
                    let down = tokio::spawn(async move {
                        let _ = tokio::io::copy(&mut from_server, &mut to_client).await;
                    });
                    links.lock().unwrap().extend([up, down]);
                    accepted.fetch_add(1, Ordering::SeqCst);
                }
            }
        });
        Self {
            url,
            swallow,
            swallowed,
            accepted,
            links,
            accept,
        }
    }

    fn drop_connections(&self) {
        for link in self.links.lock().unwrap().drain(..) {
            link.abort();
        }
    }
}

impl Drop for Proxy {
    fn drop(&mut self) {
        self.drop_connections();
        self.accept.abort();
    }
}

struct Device {
    publisher: InstalledAgentMessagePublisher,
    client: async_nats::Client,
    store: Arc<ResultStore>,
    flush: Arc<Notify>,
    _dir: TempDir,
}

/// The publisher as `lib.rs` wires it: the durable outbox and its flusher on a connection to `url`.
async fn device_on(url: String, ack_timeout: Option<Duration>) -> Device {
    let dir = TempDir::new().unwrap();
    let dm = directories(&dir);
    let config = registered_agent(&dm).await;
    let manager = connection_manager(url.clone(), &dm, &config);
    let client = async_nats::connect(url).await.unwrap();
    manager.use_client_for_tests(client.clone());
    let mut publisher = NatsMessagePublisher::new(manager);
    if let Some(timeout) = ack_timeout {
        publisher = publisher.with_ack_timeout(timeout);
    }
    let (outbox, store, flush) = status_outbox(publisher, &dm);
    Device {
        publisher: InstalledAgentMessagePublisher::new(outbox),
        client,
        store,
        flush,
        _dir: dir,
    }
}

async fn create_stream(js: &jetstream::Context) {
    js.create_stream(jetstream::stream::Config {
        name: "INSTALLED_AGENTS".into(),
        subjects: vec!["machine.*.installed-agent".into()],
        ..Default::default()
    })
    .await
    .unwrap();
}

async fn stored_versions(js: &jetstream::Context) -> Vec<String> {
    let Ok(stream) = js.get_stream("INSTALLED_AGENTS").await else {
        return Vec::new();
    };
    let last = stream.cached_info().state.last_sequence;
    let mut versions = Vec::new();
    for seq in 1..=last {
        if let Ok(message) = stream.get_raw_message(seq).await {
            let body: serde_json::Value = serde_json::from_slice(&message.payload).unwrap();
            versions.push(body["version"].as_str().unwrap_or_default().to_string());
        }
    }
    versions
}

/// Waits until the outbox drained and the newest stored report is `version`; returns every stored version.
async fn until_stored_last(
    js: &jetstream::Context,
    store: &ResultStore,
    version: &str,
) -> Vec<String> {
    timeout(BOUND, async {
        loop {
            let versions = stored_versions(js).await;
            if versions.last().map(String::as_str) == Some(version)
                && store.len().await.unwrap() == 0
            {
                return versions;
            }
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
    })
    .await
    .unwrap_or_else(|_| panic!("{version} never became the newest report in INSTALLED_AGENTS"))
}

#[tokio::test]
async fn a_report_on_a_healthy_connection_is_stored() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let js = jetstream::new(async_nats::connect(server.url()).await.unwrap());
    create_stream(&js).await;
    let device = device_on(server.url(), None).await;

    device
        .publisher
        .publish("machine".into(), "openframe-chat".into(), "1.7.118".into())
        .await
        .unwrap();

    assert_eq!(
        until_stored_last(&js, &device.store, "1.7.118").await,
        vec!["1.7.118"]
    );
}

/// it-noch 2026-12-07 22:44:08: the report was written, the connection died 18 ms later, no error.
#[tokio::test]
async fn a_report_written_into_a_connection_that_then_drops_reaches_the_stream() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let js = jetstream::new(async_nats::connect(server.url()).await.unwrap());
    create_stream(&js).await;
    let proxy = Proxy::start(&server).await;
    let device = device_on(proxy.url.clone(), Some(Duration::from_secs(1))).await;

    proxy.swallow.store(true, Ordering::SeqCst);
    device
        .publisher
        .publish("machine".into(), "openframe-chat".into(), "1.7.118".into())
        .await
        .unwrap();
    timeout(BOUND, async {
        while proxy.swallowed.load(Ordering::SeqCst) == 0 {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the report is written into the connection");
    proxy.drop_connections();
    proxy.swallow.store(false, Ordering::SeqCst);

    timeout(BOUND, async {
        while proxy.accepted.load(Ordering::SeqCst) < 2
            || device.client.connection_state() != State::Connected
        {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the client reconnects through the proxy");
    device.flush.notify_one();

    assert_eq!(
        until_stored_last(&js, &device.store, "1.7.118").await,
        vec!["1.7.118"]
    );
}

#[tokio::test]
async fn reports_sent_before_the_stream_exists_end_with_the_newest_version_once_it_does() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let js = jetstream::new(async_nats::connect(server.url()).await.unwrap());
    let device = device_on(server.url(), None).await;

    for version in ["1.7.99", "1.7.118"] {
        device
            .publisher
            .publish("machine".into(), "openframe-chat".into(), version.into())
            .await
            .unwrap();
    }
    create_stream(&js).await;
    device.flush.notify_one();

    until_stored_last(&js, &device.store, "1.7.118").await;
}

#[tokio::test]
async fn reports_of_two_tools_sent_before_the_stream_exists_both_arrive() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let js = jetstream::new(async_nats::connect(server.url()).await.unwrap());
    let device = device_on(server.url(), None).await;

    for (agent_type, version) in [("openframe-chat", "1.7.118"), ("fleetmdm-server", "4.1.0")] {
        device
            .publisher
            .publish("machine".into(), agent_type.into(), version.into())
            .await
            .unwrap();
    }
    create_stream(&js).await;
    device.flush.notify_one();

    timeout(BOUND, async {
        loop {
            let mut versions = stored_versions(&js).await;
            versions.sort();
            if versions == ["1.7.118", "4.1.0"] && device.store.len().await.unwrap() == 0 {
                return;
            }
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
    })
    .await
    .expect("the reports of both tools reach INSTALLED_AGENTS");
}

/// The publisher as `lib.rs` wires it when the result store could not open.
async fn degraded_outbox_on(url: String) -> (StatusOutbox, TempDir) {
    let dir = TempDir::new().unwrap();
    let dm = directories(&dir);
    let config = registered_agent(&dm).await;
    let manager = connection_manager(url.clone(), &dm, &config);
    manager.use_client_for_tests(async_nats::connect(url).await.unwrap());
    let store = Arc::new(ResultStore::open_or_degrade(
        dir.path().join("missing").join("outbox.redb"),
    ));
    assert!(!store.enabled());
    let outbox = StatusOutbox::new(
        NatsMessagePublisher::new(manager),
        store,
        Arc::new(Notify::new()),
    );
    (outbox, dir)
}

#[tokio::test]
async fn without_a_durable_store_a_report_does_not_wait_for_its_ack() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let js = jetstream::new(async_nats::connect(server.url()).await.unwrap());
    create_stream(&js).await;
    let proxy = Proxy::start(&server).await;
    let (outbox, _dir) = degraded_outbox_on(proxy.url.clone()).await;
    let publisher = InstalledAgentMessagePublisher::new(outbox);

    proxy.swallow.store(true, Ordering::SeqCst);
    timeout(
        Duration::from_secs(1),
        publisher.publish("machine".into(), "openframe-chat".into(), "1.7.118".into()),
    )
    .await
    .expect("the report returns before the 5 s ack timeout")
    .unwrap();
}

#[tokio::test]
async fn without_a_durable_store_a_report_still_reaches_the_stream() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let js = jetstream::new(async_nats::connect(server.url()).await.unwrap());
    create_stream(&js).await;
    let (outbox, _dir) = degraded_outbox_on(server.url()).await;
    let publisher = InstalledAgentMessagePublisher::new(outbox);

    publisher
        .publish("machine".into(), "openframe-chat".into(), "1.7.118".into())
        .await
        .unwrap();

    timeout(BOUND, async {
        while stored_versions(&js).await != vec!["1.7.118"] {
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
    })
    .await
    .expect("the report reaches INSTALLED_AGENTS");
}

#[tokio::test]
async fn without_a_durable_store_a_status_event_waits_for_its_ack() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let proxy = Proxy::start(&server).await;
    let (outbox, _dir) = degraded_outbox_on(proxy.url.clone()).await;

    proxy.swallow.store(true, Ordering::SeqCst);
    let publish = tokio::spawn(async move {
        outbox
            .publish(
                "package-update-status",
                "machine.machine.package-update.status".into(),
                "e-1",
                b"{}".to_vec(),
            )
            .await
    });
    timeout(BOUND, async {
        while proxy.swallowed.load(Ordering::SeqCst) == 0 {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the event is written into the connection");

    assert!(
        !publish.is_finished(),
        "publish returned before the event was acked"
    );
    publish.abort();
}
