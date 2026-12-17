use crate::models::INSTALLED_AGENT_KIND;
use crate::services::status_outbox::StatusOutbox;
use anyhow::Context;
use openframe_common::protocol::InstalledAgentMessage;

#[derive(Clone)]
pub struct InstalledAgentMessagePublisher {
    outbox: StatusOutbox,
}

impl InstalledAgentMessagePublisher {
    pub(crate) fn new(outbox: StatusOutbox) -> Self {
        Self { outbox }
    }

    pub async fn publish(
        &self,
        machine_id: String,
        agent_type: String,
        version: String,
    ) -> anyhow::Result<()> {
        let topic = Self::build_topic_name(machine_id);
        let key = Self::build_key(&agent_type);
        let message = serde_json::to_vec(&Self::build_message(agent_type, version))
            .context("Failed to serialize installed agent message")?;
        self.outbox.publish_keyed(key, topic, message).await;
        Ok(())
    }

    pub(crate) async fn withdraw(&self, agent_type: &str) {
        self.outbox.withdraw(Self::build_key(agent_type)).await;
    }

    fn build_key(agent_type: &str) -> String {
        format!("{INSTALLED_AGENT_KIND}:{agent_type}")
    }

    fn build_topic_name(machine_id: String) -> String {
        format!("machine.{}.{}", machine_id, INSTALLED_AGENT_KIND)
    }

    fn build_message(agent_type: String, version: String) -> InstalledAgentMessage {
        InstalledAgentMessage {
            agent_type,
            version,
        }
    }
}

#[cfg(test)]
#[path = "installed_agent_message_publisher_tests.rs"]
mod tests;
