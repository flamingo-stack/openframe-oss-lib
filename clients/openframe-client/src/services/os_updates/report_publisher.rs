use anyhow::Result;
use serde::Serialize;
use tracing::{info, warn};

use super::message::{ListConfidence, MachineOsUpdatesMessage, UpdateSet};
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::result_store::payload_limit;

const OS_UPDATES_SUBJECT: &str = "os-updates";

#[derive(Clone)]
pub struct OsUpdatesReportPublisher {
    nats_publisher: NatsMessagePublisher,
    config_service: AgentConfigurationService,
    /// The agent takes OS update install and restart commands.
    installs: bool,
}

/// The report as sent: the backend sends install and restart commands only to an agent that takes
/// them; one without the field is older than it.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Sent<'a> {
    #[serde(flatten)]
    message: &'a MachineOsUpdatesMessage,
    os_update_install: bool,
}

impl OsUpdatesReportPublisher {
    pub fn new(
        nats_publisher: NatsMessagePublisher,
        config_service: AgentConfigurationService,
        installs: bool,
    ) -> Self {
        Self {
            nats_publisher,
            config_service,
            installs,
        }
    }

    fn encode(&self, message: &MachineOsUpdatesMessage) -> serde_json::Result<Vec<u8>> {
        serde_json::to_vec(&Sent {
            message,
            os_update_install: self.installs,
        })
    }

    pub async fn publish(&self, mut message: MachineOsUpdatesMessage) -> Result<()> {
        let machine_id = self.config_service.get_machine_id()?;
        let subject = format!("machine.{}.{}", machine_id, OS_UPDATES_SUBJECT);

        let limit = payload_limit(self.nats_publisher.max_payload().await);
        let mut bytes = self.encode(&message)?;
        if bytes.len() > limit {
            if let Some(state) = &mut message.state {
                if state.stability.take().is_some() {
                    warn!(
                        bytes = bytes.len(),
                        limit, "OS updates report is too large, sending it without the stability"
                    );
                    bytes = self.encode(&message)?;
                }
            }
        }
        if bytes.len() > limit {
            warn!(
                bytes = bytes.len(),
                limit, "OS updates report is too large, sending it without the update list"
            );
            if let Some(state) = &mut message.state {
                state.updates = UpdateSet {
                    confidence: ListConfidence::TooLarge,
                    items: None,
                };
            }
            bytes = self.encode(&message)?;
        }

        self.nats_publisher.publish_acked(&subject, &bytes).await?;

        info!(
            bytes = bytes.len(),
            manageability = ?message.manageability,
            patch_state = ?message.state.as_ref().map(|state| state.patch_state),
            scan_state = ?message.state.as_ref().map(|state| state.scan_state),
            "Reported OS updates on {}",
            subject
        );
        Ok(())
    }
}

#[cfg(test)]
#[path = "report_publisher_tests.rs"]
pub(super) mod tests;
