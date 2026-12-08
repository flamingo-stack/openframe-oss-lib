use std::collections::{BTreeMap, HashMap};

use chrono::{DateTime, TimeDelta, Utc};
use serde::Serialize;

use crate::platform::os_updates::windows::{
    Failures, HistoryOperation, HistoryResult, InstallHistory, Reading, UpdateId,
};

/// Updates installed this far back are tracked.
pub const TRACKED: TimeDelta = TimeDelta::days(30);
/// History is read this far back, so a re-install inside `TRACKED` of an update first
/// installed before it is known as one.
pub const HISTORY_LOOKBACK: TimeDelta = TimeDelta::days(90);
/// Installs closer than this are one run: one Patch Tuesday lands within minutes.
const SAME_RUN: TimeDelta = TimeDelta::minutes(60);
const NAMED_APPS: usize = 10;

/// What went wrong after an update, counted from its run's install until the next run.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateStability {
    pub identifier: String,
    pub title: String,
    /// The start of the run the update was installed in.
    pub installed_at: DateTime<Utc>,
    /// The next run's start; `None` while this is the last run and the counts still grow.
    pub until: Option<DateTime<Utc>>,
    /// `None`: that log could not be read.
    pub blue_screens: Option<u32>,
    pub unexpected_shutdowns: Option<u32>,
    pub app_crashes: Option<u32>,
    /// The most frequent crashing programs, most first; crashes without a name are not listed.
    pub crashed_apps: Vec<CrashedApp>,
    /// The logs and the history reach back to `installed_at`; otherwise the counts are a lower
    /// bound and the start may be a re-install.
    pub complete: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CrashedApp {
    pub name: String,
    pub count: u32,
}

struct Install<'a> {
    at: DateTime<Utc>,
    id: UpdateId,
    title: &'a str,
}

/// Every update installed in the last `TRACKED`, with its run's counts. An update counts from
/// its first successful install in `history`; a re-install starts nothing.
pub fn stability(
    history: &InstallHistory,
    failures: &Failures,
    now: DateTime<Utc>,
) -> Vec<UpdateStability> {
    let mut first: HashMap<UpdateId, Install> = HashMap::new();
    for entry in &history.entries {
        let installed = entry.operation == Some(HistoryOperation::Install)
            && matches!(
                entry.result,
                Some(HistoryResult::Succeeded | HistoryResult::SucceededWithErrors)
            );
        let Some(at) = entry.date.filter(|_| installed) else {
            continue;
        };
        let id = UpdateId::new(&entry.update_id, entry.revision);
        if first.get(&id).is_some_and(|known| known.at <= at) {
            continue;
        }
        first.insert(
            id.clone(),
            Install {
                at,
                id,
                title: &entry.title,
            },
        );
    }
    let mut installs: Vec<Install> = first
        .into_values()
        .filter(|install| install.at >= now - TRACKED && install.at <= now)
        .collect();
    installs.sort_by(|a, b| (a.at, a.id.to_string()).cmp(&(b.at, b.id.to_string())));

    let mut runs: Vec<Vec<Install>> = Vec::new();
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

    let mut result = Vec::new();
    for (index, run) in runs.iter().enumerate() {
        let from = run[0].at;
        let until = runs.get(index + 1).map(|next| next[0].at);
        let within = |at: &DateTime<Utc>| *at >= from && until.map_or(*at <= now, |end| *at < end);
        let count = |events: &Reading<Vec<DateTime<Utc>>>| {
            events
                .as_ref()
                .ok()
                .map(|events| events.iter().filter(|at| within(at)).count() as u32)
        };
        let reaches = |since: &Reading<Option<DateTime<Utc>>>| matches!(since, Ok(Some(oldest)) if *oldest <= from);
        let crashes: Option<Vec<Option<&str>>> =
            failures.app_crashes.as_ref().ok().map(|crashes| {
                crashes
                    .iter()
                    .filter(|(at, _)| within(at))
                    .map(|(_, program)| program.as_deref())
                    .collect()
            });
        let blue_screens = count(&failures.blue_screens);
        let unexpected_shutdowns = count(&failures.unexpected_shutdowns);
        let app_crashes = crashes.as_ref().map(|crashes| crashes.len() as u32);
        let crashed_apps = crashes.as_deref().map(named).unwrap_or_default();
        let complete = history.reaches_back
            && reaches(&failures.system_since)
            && reaches(&failures.application_since);
        result.extend(run.iter().map(|install| UpdateStability {
            identifier: install.id.to_string(),
            title: install.title.to_string(),
            installed_at: from,
            until,
            blue_screens,
            unexpected_shutdowns,
            app_crashes,
            crashed_apps: crashed_apps.clone(),
            complete,
        }));
    }
    result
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
