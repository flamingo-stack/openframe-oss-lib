use anyhow::Result;
use tracing::{info, warn};

use crate::models::{OsInfoReportMessage, OS_INFO_KIND};
use crate::platform::os_version;
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::status_outbox::StatusOutbox;

#[derive(Clone)]
pub struct OsInfoReportPublisher {
    outbox: StatusOutbox,
    config_service: AgentConfigurationService,
}

impl OsInfoReportPublisher {
    pub(crate) fn new(outbox: StatusOutbox, config_service: AgentConfigurationService) -> Self {
        Self {
            outbox,
            config_service,
        }
    }

    pub async fn publish(&self) {
        if let Err(e) = self.try_publish().await {
            warn!("Failed to publish OS info report: {:#}", e);
        }
    }

    async fn try_publish(&self) -> Result<()> {
        let os = os_version::current();
        let Some(version) = os.version.clone() else {
            warn!("Could not resolve the OS version - skipping OS info report");
            return Ok(());
        };
        let machine_id = self.config_service.get_machine_id()?;
        let subject = format!("machine.{}.{}", machine_id, OS_INFO_KIND);
        let message = OsInfoReportMessage {
            os_version: version,
            os_build: os.build.clone(),
        };
        self.outbox
            .publish_keyed(
                OS_INFO_KIND.to_string(),
                subject.clone(),
                serde_json::to_vec(&message)?,
            )
            .await?;
        info!(?message, "Reported OS info on {}", subject);
        Ok(())
    }
}

#[cfg(test)]
#[path = "os_info_report_publisher_tests.rs"]
mod tests;
