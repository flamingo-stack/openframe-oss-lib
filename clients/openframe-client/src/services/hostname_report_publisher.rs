use anyhow::Result;
use tracing::{info, warn};

use crate::models::{HostnameReportMessage, HOSTNAME_KIND};
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::device_data_fetcher::DeviceDataFetcher;
use crate::services::status_outbox::StatusOutbox;

/// Reports the machine's current hostname once per client startup so a renamed
/// device resyncs without reinstalling. The backend owns the old-vs-new comparison.
#[derive(Clone)]
pub struct HostnameReportPublisher {
    outbox: StatusOutbox,
    config_service: AgentConfigurationService,
    device_data_fetcher: DeviceDataFetcher,
}

impl HostnameReportPublisher {
    pub(crate) fn new(
        outbox: StatusOutbox,
        config_service: AgentConfigurationService,
        device_data_fetcher: DeviceDataFetcher,
    ) -> Self {
        Self {
            outbox,
            config_service,
            device_data_fetcher,
        }
    }

    pub async fn publish(&self) {
        if let Err(e) = self.try_publish().await {
            warn!("Failed to publish hostname report: {:#}", e);
        }
    }

    async fn try_publish(&self) -> Result<()> {
        let Some(hostname) = self.device_data_fetcher.get_hostname() else {
            warn!("Could not resolve hostname - skipping hostname report");
            return Ok(());
        };

        let machine_id = self.config_service.get_machine_id()?;
        let message = HostnameReportMessage {
            hostname: hostname.clone(),
        };

        let subject = format!("machine.{}.{}", machine_id, HOSTNAME_KIND);
        self.outbox
            .publish_keyed(
                HOSTNAME_KIND.to_string(),
                subject.clone(),
                serde_json::to_vec(&message)?,
            )
            .await?;
        info!("Reported hostname '{}' on {}", hostname, subject);
        Ok(())
    }
}

#[cfg(test)]
#[path = "hostname_report_publisher_tests.rs"]
mod tests;
