use std::convert::Infallible;

use chrono::{TimeDelta, TimeZone};

use super::*;
use crate::platform::os_updates::windows::{HistoryOperation, HistoryResult};

const NOW: i64 = 1_796_000_000;
const DAY: i64 = 24;

fn now() -> DateTime<Utc> {
    Utc.timestamp_opt(NOW, 0).unwrap()
}

/// A row `hours` old; `None` has no date.
fn entry(name: &str, hours: Option<i64>, os_install: bool) -> HistoryEntry {
    HistoryEntry {
        date: hours.map(|hours| now() - TimeDelta::hours(hours)),
        operation: Some(HistoryOperation::Install),
        result: Some(HistoryResult::Succeeded),
        hresult: 0,
        update_id: name.into(),
        revision: 1,
        title: if os_install {
            format!("{name} (KB5000001)")
        } else {
            format!("{name} driver")
        },
        client_application_id: String::new(),
    }
}

fn keep(rows: Vec<Row>, reached_first: bool) -> (HistoryWindow, usize) {
    let mut keep = HistoryKeep::new(rows.len() as i32, now() - TimeDelta::hours(90 * DAY));
    let mut read = 0;
    for row in rows {
        read += 1;
        if !keep.take(row) {
            break;
        }
    }
    (keep.finish(reached_first), read)
}

fn names(window: &HistoryWindow) -> Vec<&str> {
    window
        .entries
        .iter()
        .map(|entry| entry.update_id.as_str())
        .collect()
}

#[test]
fn a_row_is_a_definition_a_blank_row_an_operation_or_a_failure() {
    let unexpected = 0x8024_0FFF_u32 as i32;
    let cases = [
        (
            "Security Intelligence Update (KB2267602)",
            Ok(1),
            Ok(Kind::Definition),
        ),
        (
            "Security Intelligence Update (KB2267602)",
            Err(-5),
            Ok(Kind::Definition),
        ),
        ("", Err(unexpected), Ok(Kind::Unreadable)),
        (
            "2025-07 Cumulative Update (KB5062560)",
            Ok(2),
            Ok(Kind::Operation(2)),
        ),
        ("2025-07 Cumulative Update (KB5062560)", Err(-5), Err(-5)),
    ];
    for (title, operation, expected) in cases {
        assert_eq!(
            row_kind(title, operation),
            expected,
            "{title} {operation:?}"
        );
    }
}

fn walk(total: i32, scan_limit: i32, stop_after: usize, empty_from: i32) -> (Vec<i32>, bool) {
    let mut taken = Vec::new();
    let reached_first = walk_history(
        total,
        scan_limit,
        |start, count| {
            let end = (start + count).min(empty_from.max(start));
            Ok::<_, Infallible>((start..end).collect())
        },
        |index| {
            taken.push(index);
            Ok(taken.len() < stop_after)
        },
    )
    .unwrap();
    (taken, reached_first)
}

#[test]
fn the_walk_reads_page_by_page_to_the_first_entry() {
    let (taken, reached_first) = walk(250, 5_000, usize::MAX, i32::MAX);

    assert_eq!(taken, (0..250).collect::<Vec<_>>());
    assert!(reached_first);
}

#[test]
fn the_walk_stops_at_the_scan_limit_or_when_asked() {
    assert_eq!(
        walk(250, 120, usize::MAX, i32::MAX),
        ((0..120).collect(), false)
    );
    assert_eq!(walk(250, 5_000, 3, i32::MAX), ((0..3).collect(), false));
}

#[test]
fn an_empty_page_ends_the_walk_short_of_the_first_entry() {
    assert_eq!(
        walk(250, 5_000, usize::MAX, 150),
        ((0..150).collect(), false)
    );
}

/// `count` drivers installed before the window.
fn old_drivers(count: u32) -> impl Iterator<Item = Row> {
    (0..count).map(|index| {
        Row::Entry(entry(
            &format!("old driver {index}"),
            Some(100 * DAY + i64::from(index)),
            false,
        ))
    })
}

#[test]
fn the_window_is_kept_and_the_walk_stops_past_it_once_an_os_install_is_kept() {
    let mut rows = vec![
        Row::Entry(entry("new", Some(1), true)),
        Row::Entry(entry("edge", Some(90 * DAY - 1), false)),
        Row::Entry(entry("old", Some(91 * DAY), true)),
    ];
    rows.extend(old_drivers(100));

    let (window, read) = keep(rows, false);

    assert_eq!(names(&window), ["new", "edge"]);
    assert_eq!(read, 2 + PAST_WINDOW_RUN as usize);
    assert!(window.complete);
}

#[test]
fn a_device_not_patched_for_months_still_keeps_its_last_os_install() {
    let mut rows = vec![Row::Entry(entry("driver", Some(10 * DAY), false))];
    rows.extend(old_drivers(30));
    rows.push(Row::Entry(entry("lcu", Some(110 * DAY), true)));
    rows.push(Row::Entry(entry("older lcu", Some(120 * DAY), true)));

    let (window, read) = keep(rows, false);

    assert_eq!(names(&window), ["driver", "lcu"]);
    assert_eq!(read, 32);
    assert!(window.complete);
}

#[test]
fn rows_a_wrong_clock_dated_before_the_window_do_not_end_it() {
    let mut rows = vec![Row::Entry(entry("lcu", Some(DAY), true))];
    rows.extend(old_drivers(3));
    rows.push(Row::Entry(entry("driver", Some(2 * DAY), false)));

    let (window, _) = keep(rows, false);

    assert_eq!(names(&window), ["lcu", "driver"]);
    assert!(!window.complete, "the walk ended inside the window");
}

#[test]
fn a_row_without_a_date_counts_as_inside_and_does_not_stop_the_walk() {
    let (window, _) = keep(
        vec![
            Row::Entry(entry("undated", None, false)),
            Row::Entry(entry("lcu", Some(DAY), true)),
        ],
        true,
    );

    assert_eq!(names(&window), ["undated", "lcu"]);
    assert!(window.complete);
}

#[test]
fn definitions_and_blank_rows_are_counted_not_kept_and_not_held_against_the_limit() {
    let mut rows: Vec<Row> = (0..HISTORY_KEEP_LIMIT + 50)
        .map(|_| Row::Definition(Some(now())))
        .collect();
    rows.push(Row::Unreadable);
    rows.push(Row::Entry(entry("lcu", Some(DAY), true)));

    let (window, _) = keep(rows, true);

    assert_eq!(names(&window), ["lcu"]);
    assert_eq!(
        window.dropped_definition_updates as usize,
        HISTORY_KEEP_LIMIT + 50
    );
    assert_eq!(window.unreadable_entries, 1);
    assert!(window.complete);
}

#[test]
fn a_full_keep_cuts_the_window_but_still_finds_an_os_install() {
    let mut rows: Vec<Row> = (0..HISTORY_KEEP_LIMIT + 5)
        .map(|index| Row::Entry(entry(&format!("driver {index}"), Some(1), false)))
        .collect();
    rows.push(Row::Entry(entry("lcu", Some(2 * DAY), true)));
    rows.push(Row::Entry(entry("never read", Some(3 * DAY), true)));

    let (window, read) = keep(rows, false);

    assert_eq!(window.entries.len(), HISTORY_KEEP_LIMIT + 1);
    assert_eq!(names(&window).last(), Some(&"lcu"));
    assert_eq!(read, HISTORY_KEEP_LIMIT + 6);
    assert!(!window.complete);
}

#[test]
fn a_row_read_twice_across_pages_is_kept_once() {
    let (window, _) = keep(
        vec![
            Row::Entry(entry("lcu", Some(DAY), true)),
            Row::Entry(entry("lcu", Some(DAY), true)),
        ],
        true,
    );

    assert_eq!(names(&window), ["lcu"]);
}

#[test]
fn an_os_install_a_wrong_clock_dated_does_not_hide_the_real_last_one() {
    let mut rows = vec![
        Row::Entry(entry("wrong clock", Some(9_000 * DAY), true)),
        Row::Entry(entry("driver", Some(DAY), false)),
    ];
    rows.extend(old_drivers(30));
    rows.push(Row::Entry(entry("lcu", Some(150 * DAY), true)));

    let (window, _) = keep(rows, true);

    assert_eq!(names(&window), ["driver", "lcu"]);
}

#[test]
fn an_update_that_failed_and_then_installed_keeps_both_rows() {
    let failed = HistoryEntry {
        result: Some(HistoryResult::Failed),
        ..entry("lcu", Some(2 * DAY), true)
    };
    let (window, _) = keep(
        vec![
            Row::Entry(entry("lcu", Some(DAY), true)),
            Row::Entry(failed),
        ],
        true,
    );

    assert_eq!(names(&window), ["lcu", "lcu"]);
}

#[test]
fn only_an_update_of_windows_itself_is_an_os_install() {
    let cases = [
        ("2026-12 Cumulative Update for Windows 11 Version 24H2 for x64-based Systems (KB5070001)", true),
        ("2026-12 Security Update (KB5070001) (26100.9999)", true),
        ("2026-12 Cumulative Update for Microsoft server operating system version 21H2 for x64-based Systems (KB5070002)", true),
        ("Servicing Stack Update for Windows 10 Version 22H2 for x64-based Systems (KB5070003)", true),
        ("Update for Windows Security platform - KB5007651 (Version 10.0)", false),
        ("2026-12 Cumulative Update for .NET Framework 3.5 and 4.8.1 for Windows 11 (KB5070004)", false),
        ("2026-12 .NET 8.0.30 Security Update for x64 Client (KB5070005)", false),
        ("Security Update for Microsoft Office 2016 (KB5070006) 32-Bit Edition", false),
        ("Update for Microsoft Excel 2016 (KB5070007) 64-Bit Edition", false),
        ("Security Update For Exchange Server 2019 CU15 (KB5070008)", false),
        ("Security Update for Microsoft SharePoint Server 2019 Core (KB5070009)", false),
        ("Security Update for Microsoft Visual C++ 2015-2022 Redistributable (KB5070010)", false),
        ("Update for Microsoft Defender for Endpoint EDR Sensor (KB5005292)", false),
    ];
    for (title, expected) in cases {
        let mut update = entry("update", Some(DAY), true);
        update.title = title.into();
        assert_eq!(is_os_install(&update), expected, "{title}");
    }
}

#[test]
fn a_walk_cut_by_the_scan_limit_inside_the_window_is_incomplete() {
    let (window, _) = keep(vec![Row::Entry(entry("lcu", Some(DAY), true))], false);

    assert!(!window.complete);
}

#[test]
fn the_search_for_an_os_install_past_the_window_is_bounded() {
    let old = now() - TimeDelta::hours(100 * DAY);
    let mut rows = vec![Row::Entry(entry("driver", Some(DAY), false))];
    rows.extend((0..1_000).map(|_| Row::Definition(Some(old))));
    rows.extend(old_drivers(1_000));

    let (window, read) = keep(rows, false);

    assert_eq!(
        read,
        1 + 1_000 + PAST_WINDOW_LIMIT as usize,
        "definitions do not count"
    );
    assert!(window.complete);
}

#[test]
fn an_os_install_without_a_date_does_not_end_the_search_for_one_with_it() {
    let (window, _) = keep(
        vec![
            Row::Entry(entry("undated", None, true)),
            Row::Entry(entry("old driver", Some(95 * DAY), false)),
            Row::Entry(entry("lcu", Some(100 * DAY), true)),
        ],
        false,
    );

    assert_eq!(names(&window), ["undated", "lcu"]);
}
