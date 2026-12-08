use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::Arc;

use chrono::{DateTime, TimeDelta};
use tokio::time::timeout;

use super::*;
use crate::platform::os_updates::windows::{
    HistoryEntry, HistoryOperation, HistoryResult, ReadError,
};

const BOUND: Duration = Duration::from_secs(10);
const SOON: Duration = Duration::from_millis(20);
const NEVER: Duration = Duration::from_secs(3600);

fn installed(hours_ago: i64) -> InstallHistory {
    InstallHistory {
        reaches_back: true,
        entries: vec![HistoryEntry {
            date: Some(Utc::now() - TimeDelta::hours(hours_ago)),
            operation: Some(HistoryOperation::Install),
            result: Some(HistoryResult::Succeeded),
            hresult: 0,
            update_id: "11111111-2222-3333-4444-555555555555".to_string(),
            revision: 1,
            title: "LCU".to_string(),
            client_application_id: "UpdateOrchestrator".to_string(),
        }],
    }
}

fn failures(blue_screens: Vec<DateTime<Utc>>) -> Failures {
    let long_ago = Some(Utc::now() - TimeDelta::days(90));
    Failures {
        blue_screens: Ok(blue_screens),
        unexpected_shutdowns: Ok(Vec::new()),
        app_crashes: Ok(Vec::new()),
        system_since: Ok(long_ago),
        application_since: Ok(long_ago),
    }
}

fn busy() -> ReadError {
    ReadError {
        step: "WUA",
        hresult: None,
        message: "the previous read has not finished".to_string(),
    }
}

fn timing(first: Duration, interval: Duration) -> StabilityTiming {
    StabilityTiming {
        first,
        interval,
        read_limit: BOUND,
    }
}

async fn next(latest: &mut watch::Receiver<Vec<UpdateStability>>) -> Vec<UpdateStability> {
    timeout(BOUND, latest.changed())
        .await
        .expect("a read within the bound")
        .expect("the run manager is alive");
    latest.borrow_and_update().clone()
}

#[tokio::test]
async fn every_read_recounts_and_keeps_the_latest_counts() {
    let reads = Arc::new(AtomicU32::new(0));
    let counted = reads.clone();
    let source = move || {
        let read = counted.fetch_add(1, Ordering::SeqCst);
        let blue_screens = (0..read)
            .map(|_| Utc::now() - TimeDelta::minutes(5))
            .collect();
        Some((Ok(installed(2)), failures(blue_screens)))
    };
    let manager = UpdateStabilityRunManager::default();
    let mut latest = manager.latest();

    let running = tokio::spawn(run(
        source,
        manager.latest.clone(),
        timing(Duration::ZERO, SOON),
    ));

    assert_eq!(next(&mut latest).await[0].blue_screens, Some(0));
    assert_eq!(next(&mut latest).await[0].blue_screens, Some(1));
    assert_eq!(
        next(&mut latest).await[0].blue_screens,
        Some(2),
        "the counts grow with time"
    );
    running.abort();
}

#[tokio::test]
async fn a_history_that_cannot_be_read_keeps_the_last_counts() {
    let reads = Arc::new(AtomicU32::new(0));
    let counted = reads.clone();
    let source = move || match counted.fetch_add(1, Ordering::SeqCst) {
        0 => Some((Ok(installed(2)), failures(vec![Utc::now()]))),
        _ => Some((Err(busy()), failures(Vec::new()))),
    };
    let manager = UpdateStabilityRunManager::default();
    let mut latest = manager.latest();

    let running = tokio::spawn(run(
        source,
        manager.latest.clone(),
        timing(Duration::ZERO, SOON),
    ));
    let first = next(&mut latest).await;
    timeout(BOUND, async {
        while reads.load(Ordering::SeqCst) < 4 {
            sleep(SOON).await;
        }
    })
    .await
    .expect("more reads happened");

    assert_eq!(first[0].blue_screens, Some(1));
    assert_eq!(*manager.latest().borrow(), first);
    running.abort();
}

#[tokio::test]
async fn the_first_read_waits_for_its_delay_and_an_os_without_readers_ends_the_run() {
    let manager = UpdateStabilityRunManager::default();
    let started = std::time::Instant::now();

    timeout(
        BOUND,
        run(
            || None,
            manager.latest.clone(),
            timing(Duration::from_millis(200), NEVER),
        ),
    )
    .await
    .expect("the run ends");

    assert!(started.elapsed() >= Duration::from_millis(200));
    assert!(manager.latest().borrow().is_empty());
}

#[test]
fn the_cadence_is_every_half_hour() {
    assert_eq!(TIMING.first, Duration::from_secs(180));
    assert_eq!(TIMING.interval, Duration::from_secs(1800));
}
