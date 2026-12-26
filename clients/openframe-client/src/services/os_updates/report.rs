use chrono::{DateTime, SubsecRound, TimeDelta, Utc};

use super::message::{
    AppCrash, HistoryEntry, LastOsInstall, ListConfidence, MachineOsUpdatesMessage, OsPlatform,
    OsProductType, OsUpdateAuthorization, PatchState, ScanState, Stability, UpdateItem, UpdateSet,
    UpdateState, WindowsDetails, WindowsUpdateDetails,
};
use crate::platform::os_updates::windows::{
    self, Manageability, Reading, StabilitySignals, SystemFacts, UpdateId, UpdateType,
    WindowsInventory, HISTORY_WINDOW,
};

const FRESH_SCAN: TimeDelta = TimeDelta::hours(48);
const AGING_SCAN: TimeDelta = TimeDelta::days(7);
/// A program that crashes in a loop must not swell the report; past it the oldest are left out.
const MAX_FAILURES: usize = 500;
/// The size Windows gives is an upper bound, about 100 GB for a cumulative update; no update
/// downloads that much, so a size past this says nothing.
const MAX_DOWNLOAD: u64 = 20_000_000_000;

pub fn report(
    inventory: &WindowsInventory,
    manageability: &Manageability,
    stability: Option<&StabilitySignals>,
    installs: bool,
    by_policy: bool,
) -> MachineOsUpdatesMessage {
    let system = inventory.system.as_ref().ok();
    MachineOsUpdatesMessage {
        reported_at: inventory.read_at,
        platform: OsPlatform::Windows,
        architecture: system.and_then(|system| system.native_architecture),
        os_version: system.and_then(os_version),
        os_build: system.map(os_build),
        os_product_name: system.and_then(SystemFacts::os_name),
        os_product_type: system.and_then(os_product_type),
        os_update_authorization: OsUpdateAuthorization::NotRequired,
        manageability: manageability.clone(),
        os_update_install: installs,
        auto_update_by_policy: by_policy,
        state: match (manageability, system) {
            (Manageability::Manageable, Some(system)) => {
                Some(update_state(inventory, system, stability))
            }
            _ => None,
        },
    }
}

fn os_version(system: &SystemFacts) -> Option<String> {
    let version = system
        .display_version
        .as_ref()
        .or(system.release_id.as_ref())?;
    let name = system.os_name().unwrap_or_default();
    match name
        .split_whitespace()
        .find(|word| word.parse::<u32>().is_ok())
    {
        Some(family) => Some(format!("{family} {version}")),
        None => Some(version.clone()),
    }
}

fn os_product_type(system: &SystemFacts) -> Option<OsProductType> {
    system.is_server().map(|server| {
        if server {
            OsProductType::Server
        } else {
            OsProductType::Workstation
        }
    })
}

fn os_build(system: &SystemFacts) -> String {
    match system.ubr {
        Some(ubr) => format!("{}.{ubr}", system.current_build),
        None => system.current_build.clone(),
    }
}

fn update_state(
    inventory: &WindowsInventory,
    system: &SystemFacts,
    stability: Option<&StabilitySignals>,
) -> UpdateState {
    let last_scan_at = inventory
        .last_scan
        .as_ref()
        .ok()
        .and_then(|dates| dates.last_search_success_at);
    let scan_state = scan_state(inventory.read_at, last_scan_at);
    let confidence = match &inventory.applicable {
        Err(_) => ListConfidence::Unreadable,
        Ok(set) if set.search_succeeded && last_scan_at.is_some() => ListConfidence::Confirmed,
        Ok(_) => ListConfidence::Unconfirmed,
    };
    let applicable = inventory.applicable.as_ref().ok().map(|set| {
        set.updates
            .iter()
            .filter(|update| !update.is_definition())
            .collect::<Vec<_>>()
    });
    let behind = applicable.iter().flatten().any(|update| {
        update.update_type != Some(UpdateType::Driver)
            && !update.browse_only
            && !update.is_upgrade()
    });
    let paused_until = inventory.paused_until();
    UpdateState {
        reboot_pending: inventory.reboot_pending,
        patch_state: match (confidence, behind, scan_state) {
            (ListConfidence::Confirmed, true, _) => PatchState::UpdatesAvailable,
            // Windows offers nothing while updates are paused.
            _ if paused_until.is_some() => PatchState::Unknown,
            (ListConfidence::Confirmed, false, ScanState::Fresh | ScanState::Aging) => {
                PatchState::UpToDate
            }
            _ => PatchState::Unknown,
        },
        scan_state,
        last_scan_at,
        updates: UpdateSet {
            confidence,
            items: applicable.map(|updates| updates.into_iter().map(update_item).collect()),
        },
        last_os_install: last_os_install(inventory),
        stability: stability.map(self::stability),
        windows: WindowsDetails {
            edition_id: system.edition_id.clone(),
            display_version: system.display_version.clone(),
            installation_type: system.installation_type.clone(),
            product_type: system.product_type.clone(),
            domain_joined: inventory.management.domain_joined.as_ref().ok().copied(),
            domain_controller: system.is_domain_controller(),
            cluster_node: system.cluster_node,
            defender: inventory.defender.as_ref().ok().cloned().flatten(),
            update_services: inventory.management.update_services.as_ref().ok().cloned(),
            paused_until: paused_until.map(|until| until.trunc_subsecs(0)),
            pause_lifted_at: inventory.pause_lifted_at.map(|at| at.trunc_subsecs(0)),
            history: history(inventory),
        },
    }
}

fn stability(signals: &StabilitySignals) -> Stability {
    let failures = &signals.failures;
    let whole_from = signals.read_at - HISTORY_WINDOW;
    let (blue_screens, blue_screens_from) = newest(dates(&failures.blue_screens), |at| at);
    let (unexpected_shutdowns, shutdowns_from) =
        newest(dates(&failures.unexpected_shutdowns), |at| at);
    let (app_crashes, crashes_from) = newest(
        failures.app_crashes.as_ref().ok().map(|crashes| {
            crashes
                .iter()
                .map(|(at, program)| AppCrash {
                    at: *at,
                    program: program.clone(),
                })
                .collect()
        }),
        |crash| &mut crash.at,
    );
    // An empty log holds nothing from before the read.
    let since = |log: &Reading<Option<DateTime<Utc>>>, kept_from: &[Option<DateTime<Utc>>]| {
        let log_from = log.as_ref().ok()?.unwrap_or(signals.read_at);
        let latest = kept_from.iter().flatten().copied().fold(log_from, Ord::max);
        Some(latest.max(whole_from).trunc_subsecs(0))
    };
    Stability {
        windows_index: signals.reliability_index.as_ref().ok().copied().flatten(),
        since: since(&failures.system_since, &[blue_screens_from, shutdowns_from]),
        blue_screens,
        unexpected_shutdowns,
        app_crashes_since: since(&failures.application_since, &[crashes_from]),
        app_crashes,
        last_boot_at: signals
            .booted_at
            .as_ref()
            .ok()
            .map(|booted_at| booted_at.trunc_subsecs(0)),
    }
}

fn dates(reading: &Reading<Vec<DateTime<Utc>>>) -> Option<Vec<DateTime<Utc>>> {
    reading.as_ref().ok().cloned()
}

/// The newest `MAX_FAILURES` of `events`, oldest first, to the second, and the time of the oldest
/// kept when some were left out.
fn newest<T>(
    events: Option<Vec<T>>,
    at: impl Fn(&mut T) -> &mut DateTime<Utc>,
) -> (Option<Vec<T>>, Option<DateTime<Utc>>) {
    let Some(mut events) = events else {
        return (None, None);
    };
    let left_out = events.len().saturating_sub(MAX_FAILURES);
    let mut kept = events.split_off(left_out);
    for event in &mut kept {
        let at = at(event);
        *at = at.trunc_subsecs(0);
    }
    let from = kept
        .first_mut()
        .map(|event| *at(event))
        .filter(|_| left_out > 0);
    (Some(kept), from)
}

fn scan_state(now: DateTime<Utc>, last_scan_at: Option<DateTime<Utc>>) -> ScanState {
    let Some(age) = last_scan_at.map(|scanned_at| now - scanned_at) else {
        return ScanState::Unknown;
    };
    if age < TimeDelta::zero() {
        ScanState::Unknown
    } else if age <= FRESH_SCAN {
        ScanState::Fresh
    } else if age <= AGING_SCAN {
        ScanState::Aging
    } else {
        ScanState::Stale
    }
}

fn update_item(update: &windows::WindowsUpdate) -> UpdateItem {
    UpdateItem {
        identifier: UpdateId::new(&update.update_id, update.revision).to_string(),
        display_name: update.title.clone(),
        windows: WindowsUpdateDetails {
            kb_article_ids: update.kb_article_ids.clone(),
            msrc_severity: update.msrc_severity.clone(),
            categories: update.categories.clone(),
            cve_ids: update.cve_ids.clone(),
            published_at: update.last_deployment_change,
            max_download_bytes: update
                .max_download_bytes
                .filter(|bytes| *bytes <= MAX_DOWNLOAD),
            is_downloaded: update.is_downloaded,
            reboot_behavior: update.reboot_behavior,
            browse_only: update.browse_only,
            update_type: update.update_type,
            reboot_required: update.reboot_required,
            requires_exclusive_install: update.requires_exclusive_install,
            can_request_user_input: update.can_request_user_input,
            eula_accepted: update.eula_accepted,
            auto_select_on_web_sites: update.auto_select_on_web_sites,
            is_uninstallable: update.is_uninstallable,
        },
    }
}

fn history(inventory: &WindowsInventory) -> Option<Vec<HistoryEntry>> {
    let oldest = inventory.read_at - HISTORY_WINDOW;
    let window = inventory.history.as_ref().ok()?;
    Some(
        window
            .entries
            .iter()
            .filter_map(finished)
            .filter(|entry| entry.installed_at > oldest)
            .collect(),
    )
}

fn last_os_install(inventory: &WindowsInventory) -> Option<LastOsInstall> {
    inventory
        .history
        .as_ref()
        .ok()?
        .entries
        .iter()
        .filter(|entry| windows::is_os_install(entry))
        .filter_map(finished)
        .max_by_key(|entry| entry.installed_at)
        .map(|entry| LastOsInstall {
            identifier: UpdateId::new(&entry.update_id, entry.revision).to_string(),
            display_name: entry.title,
            installed_at: entry.installed_at,
        })
}

fn finished(entry: &windows::HistoryEntry) -> Option<HistoryEntry> {
    Some(HistoryEntry {
        update_id: entry.update_id.clone(),
        revision: entry.revision,
        title: entry.title.clone(),
        installed_at: entry.date?,
        operation: entry.operation?,
        result_code: entry.result?,
        hresult: entry.hresult,
        os_install: windows::is_os_install(entry),
    })
}

#[cfg(test)]
#[path = "report_tests.rs"]
mod tests;
