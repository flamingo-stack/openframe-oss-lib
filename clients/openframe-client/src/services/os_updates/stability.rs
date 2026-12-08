use std::collections::{BTreeMap, HashMap};

use chrono::{DateTime, TimeDelta, Utc};
use serde::Serialize;

use crate::platform::os_updates::windows::{
    Failures, HistoryEntry, HistoryOperation, HistoryResult, InstallHistory, Reading, UpdateId,
    DEFENDER_PLATFORM_KB, MALICIOUS_SOFTWARE_REMOVAL_KB,
};

/// Updates installed this far back are tracked.
pub const TRACKED: TimeDelta = TimeDelta::days(30);
/// History is read this far back, so a re-install inside `TRACKED` of an update first
/// installed before it is known as one.
pub const HISTORY_LOOKBACK: TimeDelta = TimeDelta::days(90);
/// Installs within this of a run's first install join it: one Patch Tuesday lands within
/// minutes.
const SAME_RUN: TimeDelta = TimeDelta::minutes(60);
const NAMED_APPS: usize = 10;
/// Monthly Defender platform and MSRT installs change nothing a crash would come from; they
/// neither get counts nor end another update's window.
const NOT_TRACKED_KBS: [&str; 2] = [DEFENDER_PLATFORM_KB, MALICIOUS_SOFTWARE_REMOVAL_KB];

/// What went wrong after an update, counted from its install until the next run.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateStability {
    pub identifier: String,
    pub title: String,
    pub install_result: InstallResult,
    pub installed_at: DateTime<Utc>,
    /// The next run's start or the update's uninstall, whichever is first; `None` while the
    /// counts still grow.
    pub until: Option<DateTime<Utc>>,
    /// `None`: that log could not be read.
    pub blue_screens: Option<u32>,
    pub unexpected_shutdowns: Option<u32>,
    pub app_crashes: Option<u32>,
    /// The most frequent crashing programs, most first; crashes without a name are not listed.
    pub crashed_apps: Vec<CrashedApp>,
    /// Every count was read, and the logs and the history reach back to `installed_at`;
    /// otherwise the counts are a lower bound and the start may be a re-install.
    pub complete: bool,
}

/// A failed install is tracked too: a blue screen on its restart rolls it back.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum InstallResult {
    Succeeded,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CrashedApp {
    pub name: String,
    pub count: u32,
}

struct Install<'a> {
    at: DateTime<Utc>,
    id: UpdateId,
    result: InstallResult,
    title: &'a str,
}

/// Every update installed, or failed to install, in the last `TRACKED`, with its counts. An
/// update counts from its first install of each result in `history`; a re-install starts
/// nothing.
pub fn stability(
    history: &InstallHistory,
    failures: &Failures,
    now: DateTime<Utc>,
) -> Vec<UpdateStability> {
    let mut first: HashMap<(UpdateId, InstallResult), Install> = HashMap::new();
    let mut uninstalls: HashMap<UpdateId, Vec<DateTime<Utc>>> = HashMap::new();
    for entry in &history.entries {
        let Some(at) = entry.date else {
            continue;
        };
        if NOT_TRACKED_KBS.iter().any(|kb| entry.title.contains(kb)) {
            continue;
        }
        let id = UpdateId::new(&entry.update_id, entry.revision);
        match (entry.operation, install_result(entry)) {
            (Some(HistoryOperation::Install), Some(result)) => {
                let key = (id, result);
                if first.get(&key).is_some_and(|known| known.at <= at) {
                    continue;
                }
                first.insert(
                    key.clone(),
                    Install {
                        at,
                        id: key.0,
                        result,
                        title: &entry.title,
                    },
                );
            }
            (Some(HistoryOperation::Uninstall), Some(InstallResult::Succeeded)) => {
                uninstalls.entry(id).or_default().push(at);
            }
            _ => {}
        }
    }
    let mut installs: Vec<Install> = first
        .into_values()
        .filter(|install| install.at >= now - TRACKED && install.at <= now)
        .collect();
    installs.sort_by_key(|install| (install.at, install.id.to_string()));

    let mut runs: Vec<Vec<Install>> = Vec::new();
    for install in installs {
        match runs.last_mut() {
            Some(run) if install.at - run[0].at < SAME_RUN => run.push(install),
            _ => runs.push(vec![install]),
        }
    }

    let mut result = Vec::new();
    for (index, run) in runs.iter().enumerate() {
        let next_run = runs.get(index + 1).map(|next| next[0].at);
        for install in run {
            let from = install.at;
            let uninstalled = uninstalls
                .get(&install.id)
                .into_iter()
                .flatten()
                .filter(|at| **at > from)
                .min()
                .copied();
            let until = [next_run, uninstalled].into_iter().flatten().min();
            result.push(counted(install, until, history, failures, now));
        }
    }
    result
}

fn install_result(entry: &HistoryEntry) -> Option<InstallResult> {
    match entry.result? {
        HistoryResult::Succeeded | HistoryResult::SucceededWithErrors => {
            Some(InstallResult::Succeeded)
        }
        HistoryResult::Failed | HistoryResult::Aborted => Some(InstallResult::Failed),
    }
}

fn counted(
    install: &Install,
    until: Option<DateTime<Utc>>,
    history: &InstallHistory,
    failures: &Failures,
    now: DateTime<Utc>,
) -> UpdateStability {
    let from = install.at;
    let within = |at: &DateTime<Utc>| *at >= from && until.map_or(*at <= now, |end| *at < end);
    let count = |events: &Reading<Vec<DateTime<Utc>>>| {
        events
            .as_ref()
            .ok()
            .map(|events| events.iter().filter(|at| within(at)).count() as u32)
    };
    let reaches = |since: &Reading<Option<DateTime<Utc>>>| matches!(since, Ok(Some(oldest)) if *oldest <= from);
    let crashes: Option<Vec<Option<&str>>> = failures.app_crashes.as_ref().ok().map(|crashes| {
        crashes
            .iter()
            .filter(|(at, _)| within(at))
            .map(|(_, program)| program.as_deref())
            .collect()
    });
    let blue_screens = count(&failures.blue_screens);
    let unexpected_shutdowns = count(&failures.unexpected_shutdowns);
    let app_crashes = crashes.as_ref().map(|crashes| crashes.len() as u32);
    let complete = history.reaches_back
        && reaches(&failures.system_since)
        && reaches(&failures.application_since)
        && blue_screens.is_some()
        && unexpected_shutdowns.is_some()
        && app_crashes.is_some();
    UpdateStability {
        identifier: install.id.to_string(),
        title: install.title.to_string(),
        install_result: install.result,
        installed_at: from,
        until,
        blue_screens,
        unexpected_shutdowns,
        app_crashes,
        crashed_apps: crashes.as_deref().map(named).unwrap_or_default(),
        complete,
    }
}

fn named(crashes: &[Option<&str>]) -> Vec<CrashedApp> {
    let mut counts: BTreeMap<&str, u32> = BTreeMap::new();
    for name in crashes.iter().flatten() {
        *counts.entry(name).or_default() += 1;
    }
    let mut apps: Vec<CrashedApp> = counts
        .into_iter()
        .map(|(name, count)| CrashedApp {
            name: name.to_string(),
            count,
        })
        .collect();
    apps.sort_by(|a, b| b.count.cmp(&a.count).then_with(|| a.name.cmp(&b.name)));
    apps.truncate(NAMED_APPS);
    apps
}

#[cfg(test)]
#[path = "stability_tests.rs"]
mod tests;
