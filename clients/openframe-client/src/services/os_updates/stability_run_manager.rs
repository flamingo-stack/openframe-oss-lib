use chrono::Utc;
use tokio::sync::watch;
use tokio::time::{sleep, Duration};
use tracing::{info, warn};

use super::read;
use super::stability::{stability, UpdateStability, HISTORY_LOOKBACK, TRACKED};
use crate::platform::os_updates::{
    self, windows::Failures, windows::InstallHistory, windows::Reading,
};
use crate::utils::failure_log_backoff::FailureLogBackoff;
use crate::utils::in_progress::InProgress;

const TIMING: StabilityTiming = StabilityTiming {
    first: Duration::from_secs(180),
    interval: Duration::from_secs(1800),
    read_limit: Duration::from_secs(240),
};

type Inputs = (Reading<InstallHistory>, Failures);

struct StabilityTiming {
    first: Duration,
    interval: Duration,
    read_limit: Duration,
}

/// Every 30 minutes counts what went wrong after each update; keeps the latest counts.
pub struct UpdateStabilityRunManager {
    latest: watch::Sender<Vec<UpdateStability>>,
}

impl Default for UpdateStabilityRunManager {
    fn default() -> Self {
        Self {
            latest: watch::Sender::new(Vec::new()),
        }
    }
}

impl UpdateStabilityRunManager {
    pub fn start(&self) {
        info!("Starting update stability run manager");
        tokio::spawn(run(inputs, self.latest.clone(), TIMING));
    }

    /// The counts of the last read; empty until the first one.
    pub fn latest(&self) -> watch::Receiver<Vec<UpdateStability>> {
        self.latest.subscribe()
    }
}

fn inputs() -> Option<Inputs> {
    let now = Utc::now();
    os_updates::read_stability_inputs(now - HISTORY_LOOKBACK, now - TRACKED)
}

async fn run(
    source: impl Fn() -> Option<Inputs> + Clone + Send + 'static,
    latest: watch::Sender<Vec<UpdateStability>>,
    timing: StabilityTiming,
) {
    let reads = InProgress::default();
    let mut backoff = FailureLogBackoff::new();
    let mut delay = timing.first;
    loop {
        sleep(delay).await;
        delay = timing.interval;

        let (history, failures) = match read(
            &reads,
            "update-stability",
            source.clone(),
            timing.read_limit,
        )
        .await
        {
            Ok(Some(inputs)) => inputs,
            Ok(None) => {
                info!("Update stability is not read on this OS");
                return;
            }
            Err(error) => {
                warn_with(&mut backoff, format!("{error:#}"));
                continue;
            }
        };
        let history = match history {
            Ok(history) => history,
            Err(error) => {
                warn_with(&mut backoff, format!("Windows Update history: {error:?}"));
                continue;
            }
        };
        let unread: Vec<String> = [
            failures.blue_screens.as_ref().err(),
            failures.unexpected_shutdowns.as_ref().err(),
            failures.app_crashes.as_ref().err(),
        ]
        .into_iter()
        .flatten()
        .map(|error| format!("{error:?}"))
        .collect();
        if unread.is_empty() {
            if let Some((failures, failing_for)) = backoff.record_success() {
                info!(failures, ?failing_for, "Update stability is read again");
            }
        } else {
            warn_with(&mut backoff, format!("event log: {}", unread.join("; ")));
        }

        let counts = stability(&history, &failures, Utc::now());
        if *latest.borrow() != counts {
            log_counts(&counts);
        }
        latest.send_replace(counts);
    }
}

fn warn_with(backoff: &mut FailureLogBackoff, message: String) {
    let log = backoff.should_log();
    let failures = backoff.record_failure(log);
    if log {
        warn!(failures, "Update stability could not be read: {message}");
    }
}

fn log_counts(counts: &[UpdateStability]) {
    match counts.last() {
        Some(last) => info!(
            updates = counts.len(),
            last_install = %last.installed_at,
            blue_screens = ?last.blue_screens,
            unexpected_shutdowns = ?last.unexpected_shutdowns,
            app_crashes = ?last.app_crashes,
            complete = last.complete,
            "Update stability changed"
        ),
        None => info!("Update stability: no update installed in the tracked days"),
    }
}

#[cfg(test)]
#[path = "stability_run_manager_tests.rs"]
mod tests;
