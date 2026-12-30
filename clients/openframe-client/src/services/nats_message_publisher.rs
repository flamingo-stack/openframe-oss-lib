use crate::services::nats_connection_manager::NatsConnectionManager;
use anyhow::{Context, Result};
use async_nats::connection::State;
use serde::Serialize;
use std::time::Duration;

#[derive(Clone)]
pub struct NatsMessagePublisher {
    nats_connection_manager: NatsConnectionManager,
    ack_timeout: Option<Duration>,
}

impl NatsMessagePublisher {
    pub fn new(nats_connection_manager: NatsConnectionManager) -> Self {
        Self {
            nats_connection_manager,
            ack_timeout: None,
        }
    }

    #[cfg(test)]
    pub(crate) fn with_ack_timeout(mut self, timeout: Duration) -> Self {
        self.ack_timeout = Some(timeout);
        self
    }

    pub async fn connected(&self) -> bool {
        self.nats_connection_manager
            .get_client()
            .await
            .is_ok_and(|client| client.connection_state() == State::Connected)
    }

    pub async fn publish<T: Serialize>(&self, subject: &str, payload: T) -> Result<()> {
        let payload_json =
            serde_json::to_string(&payload).context("Failed to serialize payload")?;

        let client = self.nats_connection_manager.get_client().await?;

        client
            .publish(subject.to_string(), payload_json.into())
            .await
            .context("Failed to publish message to NATS")?;
        client
            .flush()
            .await
            .context("Failed to flush NATS publish")?;
        Ok(())
    }

    pub async fn publish_raw(&self, subject: &str, bytes: &[u8]) -> Result<()> {
        let client = self.nats_connection_manager.get_client().await?;

        client
            .publish(subject.to_string(), bytes.to_vec().into())
            .await
            .context("Failed to publish message to NATS")?;
        client
            .flush()
            .await
            .context("Failed to flush NATS publish")?;
        Ok(())
    }

    pub async fn publish_acked(&self, subject: &str, bytes: &[u8]) -> Result<()> {
        let client = self.nats_connection_manager.get_client().await?;
        let mut js = async_nats::jetstream::new((*client).clone());
        if let Some(timeout) = self.ack_timeout {
            js.set_timeout(timeout);
        }

        js.publish(subject.to_string(), bytes.to_vec().into())
            .await
            .context("Failed to publish to JetStream")?
            .await
            .context("Failed to receive JetStream ack")?;
        Ok(())
    }

    pub async fn max_payload(&self) -> Option<usize> {
        let client = self.nats_connection_manager.get_client().await.ok()?;
        client.try_server_info().map(|info| info.max_payload)
    }
}

impl crate::services::result_store::ResultPublisher for NatsMessagePublisher {
    fn publish_raw(
        &self,
        subject: &str,
        bytes: &[u8],
    ) -> impl std::future::Future<Output = Result<()>> + Send {
        NatsMessagePublisher::publish_raw(self, subject, bytes)
    }

    fn publish_acked(
        &self,
        subject: &str,
        bytes: &[u8],
    ) -> impl std::future::Future<Output = Result<()>> + Send {
        NatsMessagePublisher::publish_acked(self, subject, bytes)
    }

    fn max_payload(&self) -> impl std::future::Future<Output = Option<usize>> + Send {
        NatsMessagePublisher::max_payload(self)
    }

    fn connected(&self) -> impl std::future::Future<Output = bool> + Send {
        NatsMessagePublisher::connected(self)
    }
}

#[cfg(test)]
#[path = "nats_message_publisher_tests.rs"]
mod tests;
