use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result};
use tokio::sync::Notify;
use tokio::time::{timeout, Duration};
use tracing::error;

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

    pub(crate) async fn publish(
        &self,
        kind: &str,
        subject: String,
        event_id: &str,
        bytes: Vec<u8>,
    ) {
        let at = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|elapsed| elapsed.as_nanos())
            .unwrap_or_default();
        if let Err(e) = self
            .publish_keyed(outbox_key(kind, at, event_id), subject, bytes)
            .await
        {
            error!(event_id, kind, "Status event not delivered: {:#}", e);
        }
    }

    /// One pending entry per key: an event under a key that is still queued replaces it.
    pub(crate) async fn publish_keyed(
        &self,
        key: String,
        subject: String,
        bytes: Vec<u8>,
    ) -> Result<()> {
        if self.store.enabled() {
            self.store
                .enqueue(key, subject, bytes)
                .await
                .context("Failed to persist the event, it is lost")?;
            self.flush.notify_one();
            return Ok(());
        }
        let publisher = self.publisher.clone();
        tokio::spawn(async move {
            let published = timeout(
                Duration::from_secs(FLUSH_PUBLISH_TIMEOUT_SECS),
                publisher.publish_acked(&subject, &bytes),
            )
            .await
            .unwrap_or_else(|_| Err(anyhow::anyhow!("publish timed out")));
            if let Err(e) = published {
                error!(
                    subject,
                    "Failed to publish without a durable store: {:#}", e
                );
            }
        });
        Ok(())
    }
}

/// Time first: the outbox sends in key order, so the events of a request leave in the order they happened.
fn outbox_key(kind: &str, unix_nanos: u128, event_id: &str) -> String {
    format!("{kind}:{unix_nanos:020}:{event_id}")
}

#[cfg(test)]
#[path = "status_outbox_tests.rs"]
mod tests;
