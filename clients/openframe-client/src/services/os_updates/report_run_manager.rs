use std::future::Future;
use std::sync::Arc;

use anyhow::{anyhow, Result};
use tokio::sync::Notify;
use tokio::time::{sleep, timeout, Duration};
use tracing::{debug, error, info, warn};

use super::auto_update;
use super::defender::definitions_stale;
use super::read;
use super::report::report;
use super::report_publisher::OsUpdatesReportPublisher;
use crate::platform::os_updates;
use crate::platform::os_updates::windows::{
    Manageability, NotManageableReason, Source, WindowsInventory,
};
use crate::utils::failure_log_backoff::FailureLogBackoff;
use crate::utils::in_progress::InProgress;

const TIMING: ReportTiming = ReportTiming {
    first: Duration::from_secs(120),
    interval: Duration::from_secs(3600),
    retry: Duration::from_secs(900),
    read_limit: Duration::from_secs(300),
};
const PUBLISH_TIMEOUT: Duration = Duration::from_secs(30);

type OsUpdates = (WindowsInventory, Manageability);

struct ReportTiming {
    first: Duration,
    interval: Duration,
    retry: Duration,
    read_limit: Duration,
}

pub struct OsUpdatesReportRunManager {
    publisher: OsUpdatesReportPublisher,
    install_enabled: bool,
    wake: Arc<Notify>,
}

impl OsUpdatesReportRunManager {
    pub fn new(publisher: OsUpdatesReportPublisher, install_enabled: bool) -> Self {
        Self {
            publisher,
            install_enabled,
            wake: Arc::new(Notify::new()),
        }
    }

    /// Scan now: Windows looks for updates and the report is published at once, after a read
    /// that runs.
    pub fn wake_handle(&self) -> Arc<Notify> {
        self.wake.clone()
    }

    pub fn start(&self) {
        info!("Starting OS updates report run manager");

        let install_enabled = self.install_enabled;
        let source = move |from| {
            let read = os_updates::read_from(from)?;
            auto_update::settle(install_enabled, &read.1);
            Some(read)
        };
        tokio::spawn(run(
            self.publisher.clone(),
            source,
            os_updates::refresh_defender_definitions,
            self.wake.clone(),
            TIMING,
        ));
    }
}

async fn run<Refresh: Future<Output = Result<()>> + Send>(
    publisher: OsUpdatesReportPublisher,
    source: impl Fn(Source) -> Option<OsUpdates> + Clone + Send + 'static,
    refresh_defender_definitions: impl Fn() -> Refresh + Send + 'static,
    wake: Arc<Notify>,
    timing: ReportTiming,
) {
    let reads = InProgress::default();
    let mut backoff = FailureLogBackoff::new();
    let mut defender_backoff = FailureLogBackoff::new();
    let mut logged_manageability = None;
    let mut unsettled = false;
    let mut delay = timing.first;

    loop {
        let from = tokio::select! {
            _ = sleep(delay) => Source::Cache,
            _ = wake.notified() => {
                info!("OS updates are read now on request");
                Source::Online
            }
        };
        let source = source.clone();

        let (inventory, manageability) = match read(
            &reads,
            "os-updates-report",
            move || source(from),
            timing.read_limit,
        )
        .await
        {
            Ok(Some(read)) => read,
            Ok(None) => {
                info!("OS updates are not reported on this OS");
                return;
            }
            Err(e) => {
                error!("Failed to read OS updates: {:#}", e);
                delay = next_delay(&timing, &mut unsettled, false);
                continue;
            }
        };

        if logged_manageability.as_ref() != Some(&manageability) {
            log_manageability(&inventory, &manageability);
            logged_manageability = Some(manageability.clone());
        }

        if let Ok(history) = &inventory.history {
            if !history.complete || history.unreadable_entries > 0 {
                debug!(
                    complete = history.complete,
                    unreadable = history.unreadable_entries,
                    "The Windows Update history was not read whole"
                );
            }
        }

        match publish(&publisher, &inventory, &manageability).await {
            Ok(()) => {
                if let Some((failures, failing_for)) = backoff.record_success() {
                    info!(
                        failures,
                        ?failing_for,
                        "OS updates report is delivered again"
                    );
                }
                let unreadable = matches!(
                    &manageability,
                    Manageability::NotManageable { reasons }
                        if reasons.contains(&NotManageableReason::Unreadable)
                );
                delay = next_delay(&timing, &mut unsettled, !unreadable);
            }
            Err(e) => {
                let log = backoff.should_log();
                let failures = backoff.record_failure(log);
                if log {
                    warn!(failures, "Failed to report OS updates: {:#}", e);
                }
                delay = next_delay(&timing, &mut unsettled, false);
            }
        }

        if definitions_stale(&inventory) {
            let defender = inventory.defender.as_ref().ok().cloned().flatten();
            let log = defender_backoff.should_log();
            if log {
                info!(
                    ?defender,
                    "Defender definitions are stale, asking Defender to update them"
                );
            }
            match refresh_defender_definitions().await {
                Ok(()) => {
                    defender_backoff.record_success();
                    info!("Defender updated its definitions");
                }
                Err(e) => {
                    let failures = defender_backoff.record_failure(log);
                    if log {
                        warn!(failures, "Defender did not update its definitions: {:#}", e);
                    }
                }
            }
        }
    }
}

fn next_delay(timing: &ReportTiming, unsettled: &mut bool, settled: bool) -> Duration {
    let retried = std::mem::replace(unsettled, !settled);
    if settled || retried {
        timing.interval
    } else {
        timing.retry
    }
}

async fn publish(
    publisher: &OsUpdatesReportPublisher,
    inventory: &WindowsInventory,
    manageability: &Manageability,
) -> Result<()> {
    timeout(
        PUBLISH_TIMEOUT,
        publisher.publish(report(inventory, manageability)),
    )
    .await
    .map_err(|_| anyhow!("timed out after {PUBLISH_TIMEOUT:?}, NATS may be disconnected"))?
}

fn log_manageability(inventory: &WindowsInventory, manageability: &Manageability) {
    match manageability {
        Manageability::Manageable => info!("OS updates on this device are manageable"),
        Manageability::NotManageable { reasons } => info!(
            ?reasons,
            system = ?inventory.system,
            management = ?inventory.management,
            write_filter = ?inventory.write_filter,
            bitlocker = ?inventory.bitlocker,
            "OS updates on this device are not manageable"
        ),
    }
}

#[cfg(test)]
#[path = "report_run_manager_tests.rs"]
mod tests;
