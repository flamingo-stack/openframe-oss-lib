use std::future::Future;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use anyhow::{anyhow, Result};
use tokio::sync::Notify;
use tokio::time::{sleep, timeout, Duration, Instant};
use tracing::{error, info, warn};

use super::auto_update;
use super::defender::definitions_stale;
use super::policy::OsUpdatePolicyService;
use super::read;
use super::report::report;
use super::report_publisher::OsUpdatesReportPublisher;
use crate::platform::os_updates;
use crate::platform::os_updates::windows::{
    Manageability, NotManageableReason, Source, StabilitySignals, WindowsInventory,
};
use crate::utils::failure_log_backoff::FailureLogBackoff;
use crate::utils::in_progress::{InProgress, InProgressView};

const TIMING: ReportTiming = ReportTiming {
    first: Duration::from_secs(120),
    interval: Duration::from_secs(3600),
    retry: Duration::from_secs(900),
    unread_retry: Duration::from_secs(120),
    unread_reads: 20,
    read_limit: Duration::from_secs(11 * 60),
    scan_limit: Duration::from_secs(30 * 60),
    stability_limit: Duration::from_secs(60),
};
const PUBLISH_TIMEOUT: Duration = Duration::from_secs(30);

type OsUpdates = (WindowsInventory, Manageability);

struct ReportTiming {
    first: Duration,
    interval: Duration,
    retry: Duration,
    /// After a read Windows did not answer in time, all else read and open.
    unread_retry: Duration,
    /// So many of them in a row are not reported: a busy Windows does not answer for a while,
    /// and the report of a device that cannot be read takes its updates off the backend. Those
    /// during the agent's own install are not counted and always held back.
    unread_reads: u32,
    read_limit: Duration,
    /// A read that has Windows look for updates first.
    scan_limit: Duration,
    stability_limit: Duration,
}

pub struct OsUpdatesReportRunManager {
    publisher: OsUpdatesReportPublisher,
    /// The agent patches the device: without it the inventory is all that is read and reported.
    patching: bool,
    policy: Arc<OsUpdatePolicyService>,
    installing: InProgressView,
    wake: Arc<Notify>,
}

impl OsUpdatesReportRunManager {
    pub fn new(
        publisher: OsUpdatesReportPublisher,
        patching: bool,
        policy: Arc<OsUpdatePolicyService>,
        installing: InProgressView,
    ) -> Self {
        Self {
            publisher,
            patching,
            policy,
            installing,
            wake: Arc::new(Notify::new()),
        }
    }

    /// Scan now: Windows looks for updates and the report is published at once, after a read
    /// that runs, or once Windows answers.
    pub fn wake_handle(&self) -> Arc<Notify> {
        self.wake.clone()
    }

    pub fn start(&self) {
        info!("Starting OS updates report run manager");

        let patching = self.patching;
        let policy = self.policy.clone();
        let reported_policy = self.policy.clone();
        let installing = self.installing.clone();
        tokio::spawn(run(
            self.publisher.clone(),
            patching,
            move || reported_policy.auto_update_by_policy(),
            scanned(
                patching,
                settled(
                    patching,
                    os_updates::read_from,
                    move |patching, manageability: &Manageability| {
                        auto_update::settle(patching, policy.takes_over(), manageability)
                    },
                ),
                self.wake.clone(),
            ),
            move || patching.then(os_updates::read_stability).flatten(),
            os_updates::refresh_defender_definitions,
            self.wake.clone(),
            move || installing.is_active(),
            TIMING,
        ));
    }
}

#[allow(clippy::too_many_arguments)]
async fn run<Refresh: Future<Output = Result<()>> + Send>(
    publisher: OsUpdatesReportPublisher,
    installs: bool,
    by_policy: impl Fn() -> bool + Send + 'static,
    source: impl Fn(Source) -> Option<OsUpdates> + Clone + Send + 'static,
    read_stability: impl Fn() -> Option<StabilitySignals> + Clone + Send + 'static,
    refresh_defender_definitions: impl Fn() -> Refresh + Send + 'static,
    wake: Arc<Notify>,
    installing: impl Fn() -> bool + Send + 'static,
    timing: ReportTiming,
) {
    let reads = InProgress::default();
    let stability_reads = InProgress::default();
    let mut logged_unread = String::new();
    let mut scan_asked = false;
    let mut backoff = FailureLogBackoff::new();
    let mut defender_backoff = FailureLogBackoff::new();
    let mut logged_manageability = None;
    let mut logged_history = None;
    let mut unsettled = false;
    let mut unread_reads = 0;
    let mut silent_since = None;
    let mut defender_asked_at: Option<Instant> = None;
    let mut delay = timing.first;

    loop {
        tokio::select! {
            _ = sleep(delay) => {}
            _ = wake.notified() => {
                info!("OS updates are read now on request");
                scan_asked = true;
            }
        }
        let (from, limit) = if scan_asked {
            (Source::Online, timing.scan_limit)
        } else {
            (Source::Cache, timing.read_limit)
        };
        let source = source.clone();

        let (inventory, manageability) =
            match read(&reads, "os-updates-report", move || source(from), limit).await {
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

        if inventory.shutting_down() || windows_silent(&inventory, &manageability) {
            if silent_since.is_none() {
                info!(
                    shutting_down = inventory.shutting_down(),
                    unread = ?inventory.unread(),
                    applicable = ?inventory.applicable.as_ref().err(),
                    last_scan = ?inventory.last_scan.as_ref().err(),
                    "Windows does not answer now: the report waits, the last one stands"
                );
                silent_since = Some(Instant::now());
            }
            let own_install = installing();
            if !own_install {
                unread_reads += 1;
            }
            if own_install || unread_reads <= timing.unread_reads {
                if defender_asked_at.is_none_or(|at| at.elapsed() >= timing.interval) {
                    defender_asked_at = Some(Instant::now());
                    refresh_defender(
                        &inventory,
                        &refresh_defender_definitions,
                        &mut defender_backoff,
                    )
                    .await;
                }
                delay = timing.unread_retry;
                continue;
            }
            if unread_reads == timing.unread_reads + 1 {
                warn!(
                    reads = unread_reads,
                    "Windows has not answered so many reads in a row: the device is reported unread"
                );
            }
        } else {
            unread_reads = 0;
            if !inventory.unread().iter().any(|error| error.unanswered()) {
                if let Some(since) = silent_since.take() {
                    info!(
                        waited = ?since.elapsed(),
                        "Windows answers again"
                    );
                }
                scan_asked = false;
            }
        }

        if let Ok(history) = &inventory.history {
            let (complete, unreadable) = (history.complete, history.unreadable_entries);
            let whole = complete && unreadable == 0;
            if !whole && logged_history != Some((complete, unreadable)) {
                info!(
                    complete,
                    unreadable, "The Windows Update history was not read whole"
                );
            }
            logged_history = Some((complete, unreadable));
        }

        let stability = match manageability {
            Manageability::Manageable => {
                read(
                    &stability_reads,
                    "os-updates-stability",
                    read_stability.clone(),
                    timing.stability_limit,
                )
                .await
            }
            Manageability::NotManageable { .. } => Ok(None),
        };
        let unread = match &stability {
            Ok(Some(signals)) => match signals.unread() {
                unread if unread.is_empty() => String::new(),
                unread => format!("{unread:?}"),
            },
            Ok(None) => String::new(),
            Err(e) => format!("{e:#}"),
        };
        if unread != logged_unread {
            if !unread.is_empty() {
                warn!(
                    unread,
                    "The stability of updates is not reported whole on this device"
                );
            }
            logged_unread = unread;
        }
        let stability = stability.ok().flatten();

        match publish(
            &publisher,
            &inventory,
            &manageability,
            stability.as_ref(),
            installs,
            by_policy(),
        )
        .await
        {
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
                if scan_asked {
                    delay = delay.min(timing.retry);
                }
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

        refresh_defender(
            &inventory,
            &refresh_defender_definitions,
            &mut defender_backoff,
        )
        .await;
    }
}

/// Windows gave no answer in time, and nothing else that was read closes the device or failed.
fn windows_silent(inventory: &WindowsInventory, manageability: &Manageability) -> bool {
    let only_unread = matches!(
        manageability,
        Manageability::NotManageable { reasons }
            if reasons.iter().all(|reason| *reason == NotManageableReason::Unreadable)
    );
    let unread = inventory.unread();
    only_unread && !unread.is_empty() && unread.iter().all(|error| error.unanswered())
}

async fn refresh_defender<Refresh: Future<Output = Result<()>>>(
    inventory: &WindowsInventory,
    refresh: &impl Fn() -> Refresh,
    backoff: &mut FailureLogBackoff,
) {
    if !definitions_stale(inventory) {
        return;
    }
    let defender = inventory.defender.as_ref().ok().cloned().flatten();
    let log = backoff.should_log();
    if log {
        info!(
            ?defender,
            "Defender definitions are stale, asking Defender to update them"
        );
    }
    match refresh().await {
        Ok(()) => {
            backoff.record_success();
            info!("Defender updated its definitions");
        }
        Err(e) => {
            let failures = backoff.record_failure(log);
            if log {
                warn!(failures, "Defender did not update its definitions: {:#}", e);
            }
        }
    }
}

/// `read`, and a scan right after the report when Windows does not know when it last looked for
/// updates: after a restart it may not, for it does not count the agent's own searches, and until it
/// looks by itself the backend cannot tell that an installed update is in.
fn scanned(
    patching: bool,
    read: impl Fn(Source) -> Option<OsUpdates> + Clone,
    scan: Arc<Notify>,
) -> impl Fn(Source) -> Option<OsUpdates> + Clone {
    move |from| {
        let read = read(from);
        let never = read.as_ref().is_some_and(|(inventory, manageability)| {
            let scans = inventory.last_scan.as_ref();
            *manageability == Manageability::Manageable
                && scans.is_ok_and(|scans| scans.last_search_success_at.is_none())
        });
        if patching && from == Source::Cache && never {
            scan.notify_one();
        }
        read
    }
}

/// `read`, after who manages the device is settled: a pause is lifted before Microsoft is asked, so
/// one search is enough. Read again when that changed what Windows offers. A device read whole as
/// ours keeps counting as ours while Windows is only silent: something may have removed the
/// agent's hold on the automatic updates, and Windows installs by itself until it is set again.
fn settled(
    patching: bool,
    read: impl Fn(Source) -> Option<OsUpdates> + Clone,
    settle: impl Fn(bool, &Manageability) -> bool + Clone,
) -> impl Fn(Source) -> Option<OsUpdates> + Clone {
    let read_manageable = Arc::new(AtomicBool::new(false));
    move |from| {
        let found = read(Source::Cache)?;
        let silent = windows_silent(&found.0, &found.1);
        if !silent {
            read_manageable.store(found.1 == Manageability::Manageable, Ordering::Relaxed);
        }
        let manageability = if silent && read_manageable.load(Ordering::Relaxed) {
            &Manageability::Manageable
        } else {
            &found.1
        };
        let changed = settle(patching, manageability);
        let search = from == Source::Online && found.1 == Manageability::Manageable;
        if changed || search {
            return read(from);
        }
        Some(found)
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
    stability: Option<&StabilitySignals>,
    installs: bool,
    by_policy: bool,
) -> Result<()> {
    timeout(
        PUBLISH_TIMEOUT,
        publisher.publish(report(
            inventory,
            manageability,
            stability,
            installs,
            by_policy,
        )),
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
