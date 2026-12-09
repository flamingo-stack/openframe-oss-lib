use chrono::TimeZone;

use super::*;
use crate::platform::os_updates::windows::{HistoryEntry, ReadError};

const LCU: &str = "11111111-2222-3333-4444-555555555555";
const NET: &str = "22222222-2222-3333-4444-555555555555";
const DRIVER: &str = "33333333-2222-3333-4444-555555555555";

type Change = fn(&mut Failures);

fn now() -> DateTime<Utc> {
    Utc.with_ymd_and_hms(2026, 12, 2, 12, 0, 0).unwrap()
}

fn at(day: u32, hour: u32, minute: u32) -> DateTime<Utc> {
    Utc.with_ymd_and_hms(2026, 11, day, hour, minute, 0)
        .unwrap()
}

fn entry(update_id: &str, date: DateTime<Utc>) -> HistoryEntry {
    HistoryEntry {
        date: Some(date),
        operation: Some(HistoryOperation::Install),
        result: Some(HistoryResult::Succeeded),
        hresult: 0,
        update_id: update_id.to_string(),
        revision: 1,
        title: format!("Update {update_id}"),
        client_application_id: "UpdateOrchestrator".to_string(),
    }
}

/// `entries` oldest first, as a test reads; the history keeps them newest first, as WUA does.
fn history(mut entries: Vec<HistoryEntry>) -> InstallHistory {
    entries.reverse();
    InstallHistory {
        entries,
        reaches_back: true,
    }
}

fn failures() -> Failures {
    Failures {
        blue_screens: Ok(Vec::new()),
        unexpected_shutdowns: Ok(Vec::new()),
        app_crashes: Ok(Vec::new()),
        system_since: Ok(Some(at(1, 0, 0) - TimeDelta::days(60))),
        application_since: Ok(Some(at(1, 0, 0) - TimeDelta::days(60))),
    }
}

fn unreadable<T>() -> Reading<T> {
    Err(ReadError {
        step: "EvtQuery",
        hresult: Some(-1),
        message: "scripted".to_string(),
    })
}

fn by_id(result: &[UpdateStability], update_id: &str) -> UpdateStability {
    result
        .iter()
        .find(|s| s.identifier == format!("{update_id}:1"))
        .unwrap_or_else(|| panic!("{update_id} is tracked"))
        .clone()
}

#[test]
fn updates_installed_together_share_a_window_that_ends_at_the_next_install() {
    let history = history(vec![
        entry(LCU, at(11, 3, 0)),
        entry(NET, at(11, 3, 40)),
        entry(DRIVER, at(20, 9, 0)),
    ]);
    let mut failures = failures();
    failures.blue_screens = Ok(vec![
        at(12, 8, 0),
        at(20, 8, 59),
        at(20, 9, 0),
        at(25, 1, 0),
    ]);
    failures.unexpected_shutdowns = Ok(vec![at(11, 2, 59), at(13, 0, 0)]);
    failures.app_crashes = Ok(vec![(at(21, 0, 0), Some("a.exe".to_string()))]);

    let result = stability(&history, &failures, now());

    let (lcu, net, driver) = (
        by_id(&result, LCU),
        by_id(&result, NET),
        by_id(&result, DRIVER),
    );
    assert_eq!(lcu.installed_at, at(11, 3, 0));
    assert_eq!(
        net.installed_at,
        at(11, 3, 40),
        "each update keeps its own install time"
    );
    assert_eq!(lcu.until, Some(at(20, 9, 0)));
    assert_eq!(net.until, lcu.until, "40 minutes later is the same run");
    assert_eq!(
        (lcu.blue_screens, lcu.unexpected_shutdowns, lcu.app_crashes),
        (Some(2), Some(1), Some(0)),
        "the counts start at the install and stop at the next one"
    );
    assert_eq!(
        (net.blue_screens, net.unexpected_shutdowns),
        (lcu.blue_screens, lcu.unexpected_shutdowns)
    );
    assert_eq!(driver.until, None, "the last run still grows");
    assert_eq!(
        (
            driver.blue_screens,
            driver.unexpected_shutdowns,
            driver.app_crashes
        ),
        (Some(2), Some(0), Some(1)),
        "the count starts again at every install"
    );
    assert!(lcu.complete && driver.complete);
}

#[test]
fn an_install_an_hour_later_starts_a_new_run() {
    let history = history(vec![entry(LCU, at(11, 3, 0)), entry(NET, at(11, 4, 0))]);

    let result = stability(&history, &failures(), now());

    assert_eq!(by_id(&result, LCU).until, Some(at(11, 4, 0)));
    assert_eq!(by_id(&result, NET).installed_at, at(11, 4, 0));
}

#[test]
fn a_reinstall_of_the_same_update_neither_moves_its_start_nor_cuts_other_windows() {
    let mut entries = vec![entry(LCU, at(11, 3, 0)), entry(DRIVER, at(12, 3, 0))];
    entries.extend((13..30).map(|day| entry(DRIVER, at(day, 3, 0))));
    let mut failures = failures();
    failures.blue_screens = Ok(vec![at(11, 9, 0), at(25, 9, 0)]);

    let result = stability(&history(entries), &failures, now());

    assert_eq!(result.len(), 2);
    assert_eq!(by_id(&result, DRIVER).installed_at, at(12, 3, 0));
    assert_eq!(by_id(&result, DRIVER).blue_screens, Some(1));
    assert_eq!(by_id(&result, LCU).until, Some(at(12, 3, 0)));
}

#[test]
fn installs_of_the_last_30_days_are_tracked_with_their_result() {
    let mut failed = entry(NET, at(15, 0, 0));
    failed.result = Some(HistoryResult::Failed);
    let mut removed = entry(DRIVER, at(16, 0, 0));
    removed.operation = Some(HistoryOperation::Uninstall);
    let mut undated = entry("44444444-2222-3333-4444-555555555555", at(17, 0, 0));
    undated.date = None;
    let mut with_errors = entry("55555555-2222-3333-4444-555555555555", at(18, 0, 0));
    with_errors.result = Some(HistoryResult::SucceededWithErrors);
    let old = entry(LCU, now() - TRACKED - TimeDelta::minutes(1));
    let reinstalled_old = entry(LCU, at(20, 0, 0));
    let future = entry(
        "66666666-2222-3333-4444-555555555555",
        now() + TimeDelta::hours(1),
    );

    let result = stability(
        &history(vec![
            failed,
            removed,
            undated,
            with_errors,
            old,
            reinstalled_old,
            future,
        ]),
        &failures(),
        now(),
    );

    assert_eq!(
        result
            .iter()
            .map(|s| (s.identifier.as_str(), s.install_result))
            .collect::<Vec<_>>(),
        vec![
            (
                "22222222-2222-3333-4444-555555555555:1",
                InstallResult::Failed
            ),
            (
                "55555555-2222-3333-4444-555555555555:1",
                InstallResult::Succeeded
            ),
        ]
    );
}

#[test]
fn a_log_that_cannot_be_read_gives_no_count_rather_than_zero() {
    let mut failures = failures();
    failures.blue_screens = unreadable();
    failures.app_crashes = unreadable();

    let result = stability(&history(vec![entry(LCU, at(11, 3, 0))]), &failures, now());

    assert_eq!(result[0].blue_screens, None);
    assert_eq!(result[0].unexpected_shutdowns, Some(0));
    assert_eq!(result[0].app_crashes, None);
    assert!(result[0].crashed_apps.is_empty());
}

#[test]
fn counts_are_a_lower_bound_when_a_log_no_longer_reaches_the_install() {
    let cases: [(&str, Change); 4] = [
        ("system starts later", |f| {
            f.system_since = Ok(Some(at(12, 0, 0)))
        }),
        ("application starts later", |f| {
            f.application_since = Ok(Some(at(12, 0, 0)))
        }),
        ("system empty", |f| f.system_since = Ok(None)),
        ("system unreadable", |f| f.system_since = unreadable()),
    ];
    for (case, change) in cases {
        let mut failures = failures();
        change(&mut failures);

        let result = stability(&history(vec![entry(LCU, at(11, 3, 0))]), &failures, now());

        assert!(!result[0].complete, "{case}");
    }
}

#[test]
fn the_most_frequent_crashing_programs_are_named() {
    let mut crashes = Vec::new();
    for (index, name) in [
        "a.exe", "b.exe", "c.exe", "d.exe", "e.exe", "f.exe", "g.exe", "h.exe", "i.exe", "j.exe",
        "k.exe",
    ]
    .iter()
    .enumerate()
    {
        for minute in 0..=index.min(3) {
            crashes.push((at(12, 0, minute as u32), Some(name.to_string())));
        }
    }
    let mut failures = failures();
    failures.app_crashes = Ok(crashes);

    let result = stability(&history(vec![entry(LCU, at(11, 3, 0))]), &failures, now());

    let apps = &result[0].crashed_apps;
    assert_eq!(apps.len(), 10);
    assert_eq!(
        apps[..3]
            .iter()
            .map(|a| (a.name.as_str(), a.count))
            .collect::<Vec<_>>(),
        vec![("d.exe", 4), ("e.exe", 4), ("f.exe", 4)],
        "most first, then by name"
    );
    assert_eq!(result[0].app_crashes, Some(4 * 8 + 1 + 2 + 3));
}

#[test]
fn no_install_tracks_nothing() {
    assert!(stability(&history(Vec::new()), &failures(), now()).is_empty());
}

#[test]
fn a_history_that_does_not_reach_back_makes_the_counts_a_lower_bound() {
    let mut history = history(vec![entry(LCU, at(11, 3, 0))]);
    history.reaches_back = false;

    let result = stability(&history, &failures(), now());

    assert!(!result[0].complete);
}

#[test]
fn a_crash_without_a_program_name_is_counted_but_not_named() {
    let mut failures = failures();
    failures.app_crashes = Ok(vec![
        (at(12, 0, 0), None),
        (at(12, 1, 0), Some("a.exe".to_string())),
    ]);

    let result = stability(&history(vec![entry(LCU, at(11, 3, 0))]), &failures, now());

    assert_eq!(result[0].app_crashes, Some(2));
    assert_eq!(
        result[0].crashed_apps,
        vec![CrashedApp {
            name: "a.exe".to_string(),
            count: 1
        }]
    );
}

#[test]
fn a_retried_update_is_tracked_once_per_result() {
    let mut failed = entry(LCU, at(11, 3, 0));
    failed.result = Some(HistoryResult::Failed);

    let result = stability(
        &history(vec![failed, entry(LCU, at(12, 3, 0))]),
        &failures(),
        now(),
    );

    assert_eq!(
        result
            .iter()
            .map(|s| (s.install_result, s.installed_at, s.until))
            .collect::<Vec<_>>(),
        vec![
            (InstallResult::Failed, at(11, 3, 0), Some(at(12, 3, 0))),
            (InstallResult::Succeeded, at(12, 3, 0), None),
        ]
    );
}

#[test]
fn defender_platform_and_msrt_installs_neither_count_nor_end_a_window() {
    let mut platform = entry(NET, at(14, 3, 0));
    platform.title =
        "Update for Microsoft Defender Antivirus antimalware platform - KB4052623".into();
    let mut msrt = entry(DRIVER, at(16, 3, 0));
    msrt.title = "Windows Malicious Software Removal Tool x64 - v5.147 (KB890830)".into();
    let mut failures = failures();
    failures.blue_screens = Ok(vec![at(17, 0, 0)]);

    let result = stability(
        &history(vec![entry(LCU, at(11, 3, 0)), platform, msrt]),
        &failures,
        now(),
    );

    assert_eq!(result.len(), 1);
    assert_eq!(
        (result[0].until, result[0].blue_screens),
        (None, Some(1)),
        "the blue screen is the cumulative update's"
    );
}

#[test]
fn an_uninstall_ends_the_updates_window() {
    let mut removed = entry(LCU, at(13, 0, 0));
    removed.operation = Some(HistoryOperation::Uninstall);
    let mut failures = failures();
    failures.blue_screens = Ok(vec![at(12, 0, 0), at(14, 0, 0)]);

    let result = stability(
        &history(vec![
            entry(LCU, at(11, 3, 0)),
            removed,
            entry(NET, at(20, 0, 0)),
        ]),
        &failures,
        now(),
    );

    let lcu = by_id(&result, LCU);
    assert_eq!((lcu.until, lcu.blue_screens), (Some(at(13, 0, 0)), Some(1)));
}

#[test]
fn a_count_that_failed_leaves_the_counts_incomplete() {
    let mut failures = failures();
    failures.unexpected_shutdowns = unreadable();

    let result = stability(&history(vec![entry(LCU, at(11, 3, 0))]), &failures, now());

    assert_eq!(result[0].unexpected_shutdowns, None);
    assert!(!result[0].complete);
}

#[test]
fn a_failed_install_has_its_own_day_and_cuts_no_window() {
    let mut failed = entry(NET, at(15, 0, 0));
    failed.result = Some(HistoryResult::Aborted);
    let mut failures = failures();
    failures.blue_screens = Ok(vec![at(15, 0, 5), at(17, 0, 0)]);

    let result = stability(
        &history(vec![entry(LCU, at(11, 3, 0)), failed]),
        &failures,
        now(),
    );

    let lcu = by_id(&result, LCU);
    assert_eq!(
        (lcu.until, lcu.blue_screens),
        (None, Some(2)),
        "a failed install changed nothing: the installed update keeps its window"
    );
    let net = by_id(&result, NET);
    assert_eq!(net.install_result, InstallResult::Failed);
    assert_eq!(net.run_started_at, at(15, 0, 0));
    assert_eq!((net.until, net.blue_screens), (Some(at(16, 0, 0)), Some(1)));
}

#[test]
fn a_run_chains_installs_less_than_an_hour_apart_and_each_counts_from_its_own() {
    let mut failures = failures();
    failures.blue_screens = Ok(vec![at(11, 3, 45)]);

    let result = stability(
        &history(vec![
            entry(LCU, at(11, 3, 0)),
            entry(NET, at(11, 3, 50)),
            entry(DRIVER, at(11, 4, 40)),
            entry("44444444-2222-3333-4444-555555555555", at(11, 6, 0)),
        ]),
        &failures,
        now(),
    );

    let (lcu, net, driver) = (
        by_id(&result, LCU),
        by_id(&result, NET),
        by_id(&result, DRIVER),
    );
    assert_eq!(
        [
            lcu.run_started_at,
            net.run_started_at,
            driver.run_started_at
        ],
        [at(11, 3, 0); 3],
        "50 minutes after the one before: the same run"
    );
    assert_eq!(
        driver.until,
        Some(at(11, 6, 0)),
        "80 minutes later: a new run"
    );
    assert_eq!(
        (lcu.blue_screens, net.blue_screens),
        (Some(1), Some(0)),
        "nothing before an update's own install is its"
    );
}

#[test]
fn an_uninstalled_and_reinstalled_update_has_a_window_per_install() {
    let mut removed = entry(LCU, at(13, 0, 0));
    removed.operation = Some(HistoryOperation::Uninstall);
    let mut failures = failures();
    failures.blue_screens = Ok(vec![at(12, 0, 0), at(14, 0, 0), at(16, 0, 0)]);

    let result = stability(
        &history(vec![
            entry(LCU, at(11, 3, 0)),
            removed,
            entry(LCU, at(15, 0, 0)),
        ]),
        &failures,
        now(),
    );

    assert_eq!(
        result
            .iter()
            .map(|s| (s.installed_at, s.until, s.blue_screens))
            .collect::<Vec<_>>(),
        vec![
            (at(11, 3, 0), Some(at(13, 0, 0)), Some(1)),
            (at(15, 0, 0), None, Some(1)),
        ]
    );
}

#[test]
fn a_crashed_program_name_is_cut() {
    let long = "x".repeat(100);
    let mut failures = failures();
    failures.app_crashes = Ok(vec![
        (at(12, 0, 0), Some(format!("{long}.exe"))),
        (at(12, 1, 0), Some(format!("{long}2.exe"))),
    ]);

    let result = stability(&history(vec![entry(LCU, at(11, 3, 0))]), &failures, now());

    assert_eq!(
        result[0].crashed_apps,
        vec![CrashedApp {
            name: "x".repeat(64),
            count: 2
        }]
    );
}
