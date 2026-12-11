use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::Result;
use tokio::sync::Notify;
use tokio::time::{timeout, Duration};
use tracing::{error, info, warn};

use crate::config::update_config::FLUSH_PUBLISH_TIMEOUT_SECS;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::result_store::ResultStore;

/// Publishes status events through the durable outbox, so a report survives a disconnect.
#[derive(Clone)]
pub(crate) struct StatusOutbox {
    publisher: NatsMessagePublisher,
    store: Arc<ResultStore>,
    flush: Arc<Notify>,
}

impl StatusOutbox {
    pub(crate) fn new(
        publisher: NatsMessagePublisher,
        store: Arc<ResultStore>,
        flush: Arc<Notify>,
    ) -> Self {
        Self {
            publisher,
            store,
            flush,
        }
    }

    /// `false`: the event is neither kept nor sent.
    pub(crate) async fn publish(
        &self,
        kind: &str,
        subject: String,
        event_id: &str,
        bytes: Vec<u8>,
    ) -> bool {
        let at = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|elapsed| elapsed.as_nanos())
            .unwrap_or_default();
        if self
            .enqueue(outbox_key(kind, at, event_id), &subject, &bytes)
            .await
        {
            return true;
        }
        let sent = send(&self.publisher, &subject, &bytes).await;
        if let Err(e) = &sent {
            warn!(
                event_id,
                kind, "Failed to publish a status event without a durable store: {:#}", e
            );
        }
        sent.is_ok()
    }

    /// One pending entry per key: an event under a key that is still queued replaces it.
    pub(crate) async fn publish_keyed(&self, key: String, subject: String, bytes: Vec<u8>) {
        if self.enqueue(key, &subject, &bytes).await {
            return;
        }
        let publisher = self.publisher.clone();
        tokio::spawn(async move {
            if let Err(e) = send(&publisher, &subject, &bytes).await {
                warn!(
                    subject,
                    "Failed to publish without a durable store: {:#}", e
                );
            }
        });
    }

    pub(crate) async fn withdraw(&self, key: String) {
        if !self.store.enabled() {
            return;
        }
        if let Err(e) = self.store.remove(key.clone()).await {
            warn!(key, "Failed to withdraw a queued event: {:#}", e);
        }
    }

    async fn enqueue(&self, key: String, subject: &str, bytes: &[u8]) -> bool {
        if !self.store.enabled() {
            return false;
        }
        match self
            .store
            .enqueue(key.clone(), subject.to_string(), bytes.to_vec())
            .await
        {
            Ok(()) => {
                self.flush.notify_one();
                true
            }
            Err(e) => {
                error!(
                    key,
                    "Failed to persist an event, sending it without the store: {:#}", e
                );
                false
            }
        }
    }
}

async fn send(publisher: &NatsMessagePublisher, subject: &str, bytes: &[u8]) -> Result<()> {
    timeout(
        Duration::from_secs(FLUSH_PUBLISH_TIMEOUT_SECS),
        publisher.publish_acked(subject, bytes),
    )
    .await
    .unwrap_or_else(|_| Err(anyhow::anyhow!("publish timed out")))?;
    info!(subject, "Delivered without a durable store");
    Ok(())
}

/// Time first: the outbox sends in key order, so the events of a request leave in the order they happened.
fn outbox_key(kind: &str, unix_nanos: u128, event_id: &str) -> String {
    format!("{kind}:{unix_nanos:020}:{event_id}")
}

#[cfg(test)]
#[path = "status_outbox_tests.rs"]
mod tests;
