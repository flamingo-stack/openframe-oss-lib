use std::sync::Arc;

use tokio::sync::Notify;
use tokio::time::{interval, timeout, Duration};
use tracing::{error, info, warn};

use crate::config::update_config::{FLUSH_PUBLISH_TIMEOUT_SECS, OUTBOX_FLUSH_INTERVAL_SECS};
use crate::models::requires_stream_ack;
use crate::services::result_store::{payload_limit, ResultPublisher, ResultStore};

pub struct ResultOutboxRunManager<P: ResultPublisher> {
    store: Arc<ResultStore>,
    publisher: Arc<P>,
    notify: Arc<Notify>,
}

impl<P: ResultPublisher + 'static> ResultOutboxRunManager<P> {
    pub fn new(store: Arc<ResultStore>, publisher: Arc<P>, notify: Arc<Notify>) -> Self {
        Self {
            store,
            publisher,
            notify,
        }
    }

    pub fn wake(&self) {
        self.notify.notify_one();
    }

    pub fn start(&self) {
        if !self.store.enabled() {
            info!("Result store not durable, outbox flusher disabled");
            return;
        }
        let store = self.store.clone();
        let publisher = self.publisher.clone();
        let notify = self.notify.clone();

        info!("Starting result outbox run manager");

        tokio::spawn(async move {
            let mut interval = interval(Duration::from_secs(OUTBOX_FLUSH_INTERVAL_SECS));
            let publish_timeout = Duration::from_secs(FLUSH_PUBLISH_TIMEOUT_SECS);

            loop {
                tokio::select! {
                    _ = interval.tick() => {}
                    _ = notify.notified() => {}
                }

                flush_pass(&store, publisher.as_ref(), publish_timeout).await;
            }
        });
    }
}

async fn flush_pass<P: ResultPublisher>(
    store: &ResultStore,
    publisher: &P,
    publish_timeout: Duration,
) {
    if !publisher.connected().await {
        return;
    }
    let keys = match store.pending_keys().await {
        Ok(keys) => keys,
        Err(e) => {
            error!(error = %e, "Failed to read outbox pending keys");
            return;
        }
    };

    let limit = payload_limit(publisher.max_payload().await);

    for (key, subject) in keys {
        let bytes = match store.load_payload(key.clone()).await {
            Ok(Some(bytes)) => bytes,
            Ok(None) => {
                let _ = store.remove(key).await;
                continue;
            }
            Err(e) => {
                warn!(error = %e, "Failed to load outbox payload, retrying next tick");
                return;
            }
        };

        if bytes.len() > payload_limit(None) {
            warn!(
                key = %key,
                size = bytes.len(),
                "Outbox entry exceeds the gateway frame limit and can never be delivered, dropping it"
            );
            let _ = store.remove(key).await;
            continue;
        }

        if bytes.len() > limit {
            warn!(
                key = %key,
                size = bytes.len(),
                "Outbox entry exceeds the server max payload, keeping it for a later pass"
            );
            continue;
        }

        let outcome = if requires_stream_ack(&subject) {
            timeout(publish_timeout, publisher.publish_acked(&subject, &bytes)).await
        } else {
            timeout(publish_timeout, publisher.publish_raw(&subject, &bytes)).await
        };
        match outcome {
            Ok(Ok(())) => {
                info!(key = %key, subject = %subject, "Delivered outbox entry");
                if let Err(e) = store.remove_delivered(key, bytes).await {
                    warn!(error = %e, "Delivered result but failed to remove from outbox");
                }
            }
            Ok(Err(e)) => {
                warn!(key = %key, subject = %subject, error = %e, "Outbox publish failed, retrying next tick");
                continue;
            }
            Err(_) => {
                warn!(key = %key, subject = %subject, "Outbox publish timed out, retrying next tick");
                continue;
            }
        }
    }
}

#[cfg(test)]
#[path = "result_outbox_run_manager_tests.rs"]
mod tests;
