use crate::services::device_data_fetcher::DeviceDataFetcher;
use crate::services::machine_timezone_publisher::MachineTimezonePublisher;
use crate::services::nats_connection_manager::NatsConnectionManager;
use async_nats::connection::State;
use tokio::sync::broadcast::error::RecvError;
use tokio::time::{interval, sleep, timeout, Duration, Instant};
use tracing::{error, info, warn};

const TIMEZONE_POLL_INTERVAL: Duration = Duration::from_secs(300);
/// The backend keeps a time zone message an hour: one it missed is sent again well within that,
/// one poll and a slow publish included.
const TIMEZONE_RESEND_INTERVAL: Duration = Duration::from_secs(50 * 60);
const TIMEZONE_PUBLISH_TIMEOUT: Duration = Duration::from_secs(30);
const CONNECT_WAIT_POLL: Duration = Duration::from_millis(500);

#[derive(Clone)]
pub struct MachineTimezoneRunManager {
    publisher: MachineTimezonePublisher,
    device_data_fetcher: DeviceDataFetcher,
    nats_connection_manager: NatsConnectionManager,
}

impl MachineTimezoneRunManager {
    pub fn new(
        publisher: MachineTimezonePublisher,
        device_data_fetcher: DeviceDataFetcher,
        nats_connection_manager: NatsConnectionManager,
    ) -> Self {
        Self {
            publisher,
            device_data_fetcher,
            nats_connection_manager,
        }
    }

    pub fn start(&self) {
        info!("Starting machine timezone run manager");

        tokio::spawn(self.clone().run());
    }

    async fn run(self) {
        let mut reconnect_rx = self.nats_connection_manager.subscribe_reconnect();

        while !self
            .nats_connection_manager
            .get_client()
            .await
            .is_ok_and(|client| matches!(client.connection_state(), State::Connected))
        {
            sleep(CONNECT_WAIT_POLL).await;
        }

        let mut interval = interval(TIMEZONE_POLL_INTERVAL);
        let mut last_sent: Option<(String, Instant)> = None;

        loop {
            let on_reconnect = tokio::select! {
                _ = interval.tick() => false,
                received = reconnect_rx.recv() => match received {
                    Ok(()) | Err(RecvError::Lagged(_)) => true,
                    Err(RecvError::Closed) => {
                        error!("Reconnect channel closed, stopping machine timezone run manager");
                        return;
                    }
                },
            };

            let Some(timezone) = self.device_data_fetcher.get_timezone() else {
                warn!("Could not resolve system timezone - skipping timezone report");
                continue;
            };

            if !on_reconnect && !due(last_sent.as_ref(), &timezone) {
                continue;
            }

            match timeout(
                TIMEZONE_PUBLISH_TIMEOUT,
                self.publisher.publish_timezone(&timezone),
            )
            .await
            {
                Ok(Ok(())) => last_sent = Some((timezone, Instant::now())),
                Ok(Err(e)) => error!("Failed to send timezone: {:#}", e),
                Err(_) => error!("Timezone report timed out - NATS may be disconnected"),
            }
        }
    }
}

/// A new time zone goes out at once, the same one again once the backend may have dropped it.
fn due(last_sent: Option<&(String, Instant)>, timezone: &str) -> bool {
    !last_sent.is_some_and(|(sent, at)| sent == timezone && at.elapsed() < TIMEZONE_RESEND_INTERVAL)
}

#[cfg(test)]
#[path = "machine_timezone_run_manager_tests.rs"]
mod tests;
