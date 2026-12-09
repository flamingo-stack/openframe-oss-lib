use chrono::{Duration, TimeZone};

use super::*;

#[test]
fn a_filetime_is_a_utc_moment() {
    let at = Utc.with_ymd_and_hms(2026, 11, 13, 19, 50, 15).unwrap();
    let ticks = (at.timestamp() + FILETIME_UNIX_EPOCH_SECS) as u64 * 10_000_000 + 2_490_461;

    assert_eq!(
        filetime(ticks),
        Some(at + Duration::nanoseconds(249_046_100))
    );
    assert_eq!(filetime(0).unwrap().timestamp(), -FILETIME_UNIX_EPOCH_SECS);
}

#[test]
fn a_query_names_the_provider_the_event_and_the_start() {
    assert_eq!(
        query(BUGCHECK_REPORT, "2026-11-01T00:00:00.000Z"),
        "*[System[Provider[@Name='Microsoft-Windows-WER-SystemErrorReporting'] and EventID=1001 and TimeCreated[@SystemTime>='2026-11-01T00:00:00.000Z']]]"
    );
    assert_eq!(
        query(POWER_LOSS, "2026-11-01T00:00:00.000Z"),
        "*[System[Provider[@Name='Microsoft-Windows-Kernel-Power'] and EventID=41 and TimeCreated[@SystemTime>='2026-11-01T00:00:00.000Z']]]",
        "every 41: its bugcheck code tells a blue screen from a power loss"
    );
}

fn events(count: usize, newest: DateTime<Utc>) -> Reading<Events<Value>> {
    Ok((0..count)
        .map(|index| (newest - Duration::minutes(index as i64), None))
        .collect())
}

#[test]
fn a_log_is_whole_from_its_oldest_event_while_no_count_hits_the_cap() {
    let oldest = Utc.with_ymd_and_hms(2026, 10, 1, 0, 0, 0).unwrap();
    let newest = Utc.with_ymd_and_hms(2026, 11, 20, 0, 0, 0).unwrap();
    let below = events(MAX_EVENTS - 1, newest);

    assert_eq!(capped(&below), None);
    assert_eq!(whole_from(Some(oldest), &[capped(&below)]), Some(oldest));
}

#[test]
fn a_count_at_the_cap_moves_the_start_to_its_oldest_kept_event() {
    let oldest = Utc.with_ymd_and_hms(2026, 10, 1, 0, 0, 0).unwrap();
    let newest = Utc.with_ymd_and_hms(2026, 11, 20, 0, 0, 0).unwrap();
    let capped_count = events(MAX_EVENTS, newest);
    let below = events(3, newest);
    let unreadable: Reading<Events<Value>> = Err(ReadError {
        step: "EvtNext",
        hresult: None,
        message: "scripted".to_string(),
    });

    assert_eq!(
        whole_from(
            Some(oldest),
            &[capped(&below), capped(&capped_count), capped(&unreadable)]
        ),
        Some(newest - Duration::minutes(MAX_EVENTS as i64 - 1))
    );
}

#[test]
fn an_empty_log_is_whole_from_nowhere() {
    assert_eq!(whole_from(None, &[capped(&events(0, Utc::now()))]), None);
}

#[test]
#[ignore = "reads the live System and Application logs; read-only, run explicitly with --ignored"]
fn the_live_logs_answer_every_failure_kind() {
    let since = Utc::now() - Duration::days(30);

    let failures = read_failures(since);

    let blue_screens = failures.blue_screens.expect("blue screens read");
    let shutdowns = failures.unexpected_shutdowns.expect("shutdowns read");
    let crashes = failures.app_crashes.expect("crashes read");
    assert!(blue_screens
        .iter()
        .chain(shutdowns.iter())
        .all(|at| *at >= since));
    assert!(crashes
        .iter()
        .all(|(at, program)| *at >= since && program.as_deref() != Some("")));
    assert!(
        blue_screens.windows(2).all(|pair| pair[0] <= pair[1]),
        "oldest first"
    );
    let oldest = failures
        .system_since
        .expect("system log read")
        .expect("not empty");
    assert!(oldest <= Utc::now());
    assert!(
        crashes.windows(2).all(|pair| pair[0].0 <= pair[1].0),
        "oldest first"
    );
    assert!(failures
        .application_since
        .expect("application log read")
        .is_some());
    eprintln!(
        "30 days: {} blue screens, {} unexpected shutdowns, {} crashes; System since {oldest}",
        blue_screens.len(),
        shutdowns.len(),
        crashes.len()
    );
}
