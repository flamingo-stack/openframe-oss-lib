use std::collections::{BTreeMap, HashMap};

use chrono::{DateTime, TimeDelta, Utc};
use serde::Serialize;

use crate::platform::os_updates::windows::{
    is_maintenance_update, Failures, HistoryEntry, HistoryOperation, HistoryResult, InstallHistory,
    Reading, UpdateId,
};

/// Updates installed this far back are tracked.
pub const TRACKED: TimeDelta = TimeDelta::days(30);
/// History is read this far back, so a re-install inside `TRACKED` of an update first
/// installed before it is known as one.
pub const HISTORY_LOOKBACK: TimeDelta = TimeDelta::days(90);
/// An install less than this after the previous one joins its run: one Patch Tuesday lands
/// within minutes.
const SAME_RUN: TimeDelta = TimeDelta::minutes(60);
/// How long a failed install is watched: a blue screen on its restart rolls it back.
const FAILED_WINDOW: TimeDelta = TimeDelta::hours(24);
const NAMED_APPS: usize = 10;
/// Any local program may write Application Error 1000: its name is cut to this.
const APP_NAME_CHARS: usize = 64;

/// What went wrong after an update, counted from its own install.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateStability {
    pub identifier: String,
    pub title: String,
    pub install_result: InstallResult,
    /// When Windows Update finished the install (its history date), not the next boot.
    pub installed_at: DateTime<Utc>,
    /// The first install of the run the update came in; a failed install is its own run.
    pub run_started_at: DateTime<Utc>,
    /// Where the counts stop: the next run, or the update's uninstall, whichever is first; a
    /// failed install also stops after a day or at its next successful install. `None` while
    /// the counts still grow.
    pub until: Option<DateTime<Utc>>,
    /// `None`: that log could not be read.
    pub blue_screens: Option<u32>,
    pub unexpected_shutdowns: Option<u32>,
    pub app_crashes: Option<u32>,
    /// The most frequent crashing programs, most first; crashes without a name are not listed.
    pub crashed_apps: Vec<CrashedApp>,
    /// Every count was read and the logs and the history read reach back to `installed_at`.
    /// Not a promise that nothing is missing: an update first installed before the history
    /// lookback and installed again now is taken for a first install.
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

/// One tracked install and where its own history ends it.
struct Install<'a> {
    at: DateTime<Utc>,
    id: UpdateId,
    result: InstallResult,
    title: &'a str,
    /// Succeeded: its uninstall. Failed: the next successful install of the same update.
    ended_at: Option<DateTime<Utc>>,
}

/// Every update installed, or failed to install, in the last `TRACKED`, with its counts.
pub fn stability(
    history: &InstallHistory,
    failures: &Failures,
    now: DateTime<Utc>,
) -> Vec<UpdateStability> {
    let installs = tracked_installs(history, now);
    let succeeded: Vec<&Install> = installs
        .iter()
        .filter(|install| install.result == InstallResult::Succeeded)
        .collect();
    let runs = runs(&succeeded);
    let next_run = |after: DateTime<Utc>| {
        runs.iter()
            .map(|run| run[0].at)
            .find(|start| *start > after)
    };
    let mut result: Vec<UpdateStability> = Vec::new();
    for run in &runs {
        let started = run[0].at;
        for install in run {
            let until = [next_run(started), install.ended_at]
                .into_iter()
                .flatten()
                .min();
            result.push(counted(install, started, until, history, failures, now));
        }
    }
    for install in installs
        .iter()
        .filter(|install| install.result == InstallResult::Failed)
    {
        let until = [
            Some(install.at + FAILED_WINDOW),
            install.ended_at,
            next_run(install.at),
        ]
        .into_iter()
        .flatten()
        .min();
        result.push(counted(install, install.at, until, history, failures, now));
    }
    result.sort_by(|a, b| {
        (
            a.installed_at,
            &a.identifier,
            a.install_result == InstallResult::Succeeded,
        )
            .cmp(&(
                b.installed_at,
                &b.identifier,
                b.install_result == InstallResult::Succeeded,
            ))
    });
    result
}

/// The installs to track, oldest first, from each update's own history: its first successful
/// install, and again the first one after each uninstall; its first failed install. A re-install
/// of an installed update starts nothing. Defender platform and MSRT installs are not tracked.
fn tracked_installs(history: &InstallHistory, now: DateTime<Utc>) -> Vec<Install<'_>> {
    let mut by_update: HashMap<UpdateId, Vec<(DateTime<Utc>, &HistoryEntry)>> = HashMap::new();
    for entry in &history.entries {
        let Some(at) = entry.date else {
            continue;
        };
        if is_maintenance_update(&entry.title) {
            continue;
        }
        by_update
            .entry(UpdateId::new(&entry.update_id, entry.revision))
            .or_default()
            .push((at, entry));
    }
    let mut installs = Vec::new();
    for (id, mut entries) in by_update {
        entries.sort_by_key(|(at, _)| *at);
        let mut installed: Option<usize> = None;
        let mut failed: Option<usize> = None;
        for (at, entry) in entries {
            match (entry.operation, install_result(entry)) {
                (Some(HistoryOperation::Install), Some(InstallResult::Succeeded)) => {
                    if let Some(index) = failed.filter(|index| {
                        installs
                            .get(*index)
                            .is_some_and(|install: &Install| install.ended_at.is_none())
                    }) {
                        installs[index].ended_at = Some(at);
                    }
                    if installed.is_none() {
                        installed = Some(installs.len());
                        installs.push(Install {
                            at,
                            id: id.clone(),
                            result: InstallResult::Succeeded,
                            title: &entry.title,
                            ended_at: None,
                        });
                    }
                }
                (Some(HistoryOperation::Install), Some(InstallResult::Failed)) => {
                    if failed.is_none() {
                        failed = Some(installs.len());
                        installs.push(Install {
                            at,
                            id: id.clone(),
                            result: InstallResult::Failed,
                            title: &entry.title,
                            ended_at: None,
                        });
                    }
                }
                (Some(HistoryOperation::Uninstall), Some(InstallResult::Succeeded)) => {
                    if let Some(index) = installed.take() {
                        installs[index].ended_at = Some(at);
                    }
                }
                _ => {}
            }
        }
    }
    installs.retain(|install| install.at >= now - TRACKED && install.at <= now);
    installs.sort_by_key(|install| (install.at, install.id.to_string()));
    installs
}

/// Successful installs, oldest first, grouped into runs: each less than `SAME_RUN` after the
/// one before.
fn runs<'a, 'b>(installs: &[&'b Install<'a>]) -> Vec<Vec<&'b Install<'a>>> {
    let mut runs: Vec<Vec<&Install>> = Vec::new();
    for install in installs {
        match runs.last_mut() {
            Some(run)
                if run
                    .last()
                    .is_some_and(|last| install.at - last.at < SAME_RUN) =>
            {
                run.push(install)
            }
            _ => runs.push(vec![install]),
        }
    }
    runs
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
    run_started_at: DateTime<Utc>,
    until: Option<DateTime<Utc>>,
    history: &InstallHistory,
    failures: &Failures,
    now: DateTime<Utc>,
) -> UpdateStability {
    let from = install.at;
    let until = until.filter(|end| *end <= now);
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
        run_started_at,
        until,
        blue_screens,
        unexpected_shutdowns,
        app_crashes,
        crashed_apps: crashes.as_deref().map(named).unwrap_or_default(),
        complete,
    }
}

fn named(crashes: &[Option<&str>]) -> Vec<CrashedApp> {
    let mut counts: BTreeMap<String, u32> = BTreeMap::new();
    for name in crashes.iter().flatten() {
        *counts
            .entry(name.chars().take(APP_NAME_CHARS).collect())
            .or_default() += 1;
    }
    let mut apps: Vec<CrashedApp> = counts
        .into_iter()
        .map(|(name, count)| CrashedApp { name, count })
        .collect();
    apps.sort_by(|a, b| b.count.cmp(&a.count).then_with(|| a.name.cmp(&b.name)));
    apps.truncate(NAMED_APPS);
    apps
}

#[cfg(test)]
#[path = "stability_tests.rs"]
mod tests;
