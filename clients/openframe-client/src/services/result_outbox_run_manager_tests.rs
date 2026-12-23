use std::sync::Mutex;

use anyhow::Result;
use tempfile::tempdir;

use super::*;

struct FakePublisher {
    max_payload: Option<usize>,
    published: Mutex<Vec<(String, usize)>>,
    connected: bool,
}

impl ResultPublisher for FakePublisher {
    async fn publish_raw(&self, subject: &str, bytes: &[u8]) -> Result<()> {
        self.published
            .lock()
            .unwrap()
            .push((subject.to_string(), bytes.len()));
        Ok(())
    }

    async fn publish_acked(&self, subject: &str, bytes: &[u8]) -> Result<()> {
        self.publish_raw(subject, bytes).await
    }

    async fn max_payload(&self) -> Option<usize> {
        self.max_payload
    }

    async fn connected(&self) -> bool {
        self.connected
    }
}

#[tokio::test]
async fn an_entry_over_the_limit_is_dropped_and_the_rest_still_go_out() {
    let dir = tempdir().unwrap();
    let store = ResultStore::open_or_degrade(dir.path().join("outbox.redb"));
    let limit = payload_limit(None);
    store
        .enqueue(
            "big".to_string(),
            "machine.m.script-execution.result".to_string(),
            vec![b'x'; limit + 1],
        )
        .await
        .unwrap();
    store
        .enqueue(
            "ok".to_string(),
            "machine.m.script-execution.result".to_string(),
            vec![b'x'; 10],
        )
        .await
        .unwrap();
    let publisher = FakePublisher {
        max_payload: None,
        published: Mutex::new(Vec::new()),
        connected: true,
    };

    flush_pass(&store, &publisher, Duration::from_secs(5)).await;

    assert!(store.pending_keys().await.unwrap().is_empty());
    assert_eq!(
        *publisher.published.lock().unwrap(),
        vec![("machine.m.script-execution.result".to_string(), 10)]
    );
}

#[tokio::test]
async fn an_entry_over_a_small_server_limit_but_under_the_frame_limit_is_kept() {
    let dir = tempdir().unwrap();
    let store = ResultStore::open_or_degrade(dir.path().join("outbox.redb"));
    store
        .enqueue(
            "mid".to_string(),
            "machine.m.script-execution.result".to_string(),
            vec![b'x'; 600 * 1024],
        )
        .await
        .unwrap();
    let publisher = FakePublisher {
        max_payload: Some(512 * 1024),
        published: Mutex::new(Vec::new()),
        connected: true,
    };

    flush_pass(&store, &publisher, Duration::from_secs(5)).await;

    assert_eq!(store.pending_keys().await.unwrap().len(), 1);
    assert!(publisher.published.lock().unwrap().is_empty());
}

#[tokio::test]
async fn nothing_is_published_while_the_agent_is_offline() {
    let dir = tempdir().unwrap();
    let store = ResultStore::open_or_degrade(dir.path().join("outbox.redb"));
    store
        .enqueue(
            "result".to_string(),
            "machine.m.os-update-install.result".to_string(),
            vec![b'x'; 10],
        )
        .await
        .unwrap();
    let publisher = FakePublisher {
        max_payload: None,
        published: Mutex::new(Vec::new()),
        connected: false,
    };

    flush_pass(&store, &publisher, Duration::from_secs(5)).await;

    assert_eq!(store.pending_keys().await.unwrap().len(), 1);
    assert!(publisher.published.lock().unwrap().is_empty());
}

/// Queues a newer payload under the key being delivered while its publish is in flight.
struct RequeueingPublisher {
    store: Arc<ResultStore>,
    key: String,
}

impl ResultPublisher for RequeueingPublisher {
    async fn publish_raw(&self, subject: &str, _bytes: &[u8]) -> Result<()> {
        self.store
            .enqueue(self.key.clone(), subject.to_string(), b"newer".to_vec())
            .await
    }

    async fn publish_acked(&self, subject: &str, bytes: &[u8]) -> Result<()> {
        self.publish_raw(subject, bytes).await
    }

    async fn max_payload(&self) -> Option<usize> {
        None
    }

    async fn connected(&self) -> bool {
        true
    }
}

#[tokio::test]
async fn a_payload_queued_under_the_same_key_during_delivery_stays_queued() {
    let dir = tempdir().unwrap();
    let store = Arc::new(ResultStore::open_or_degrade(dir.path().join("outbox.redb")));
    let key = "installed-agent:openframe-chat".to_string();
    store
        .enqueue(
            key.clone(),
            "machine.m.installed-agent".to_string(),
            b"older".to_vec(),
        )
        .await
        .unwrap();
    let publisher = RequeueingPublisher {
        store: store.clone(),
        key: key.clone(),
    };

    flush_pass(&store, &publisher, Duration::from_secs(5)).await;

    assert_eq!(
        store.load_payload(key).await.unwrap(),
        Some(b"newer".to_vec())
    );
}
