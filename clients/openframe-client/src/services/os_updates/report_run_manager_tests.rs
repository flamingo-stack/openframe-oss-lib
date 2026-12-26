use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::Arc;
use std::time::Instant;

use tempfile::TempDir;
use tokio::sync::mpsc::{unbounded_channel, UnboundedReceiver};

use super::super::defender::tests::stale;
use super::super::report_publisher::tests::Backend;
use super::*;
use crate::platform::os_updates::windows::fixtures::{manageable, stable};
use crate::platform::os_updates::windows::{ReadError, RegValue, SHUTTING_DOWN, TIMED_OUT};
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::test_support::{connection_manager, directories, registered_agent};

const BOUND: Duration = Duration::from_secs(10);
const QUIET: Duration = Duration::from_millis(300);
const NEVER: Duration = Duration::from_secs(3600);
const SOON: Duration = Duration::from_millis(50);

async fn disconnected() -> (TempDir, OsUpdatesReportPublisher) {
    let dir = tempfile::tempdir().unwrap();
    let directories = directories(&dir);
    let config = registered_agent(&directories).await;
    let manager = connection_manager("nats://127.0.0.1:9".into(), &directories, &config);
    let publisher = OsUpdatesReportPublisher::new(NatsMessagePublisher::new(manager), config);
    (dir, publisher)
}

fn readable() -> Option<OsUpdates> {
    Some((manageable(), Manageability::Manageable))
}

fn recorded(
    source: impl Fn(u32) -> Option<OsUpdates> + Clone + Send + 'static,
) -> (
    impl Fn(Source) -> Option<OsUpdates> + Clone + Send + 'static,
    UnboundedReceiver<Instant>,
) {
    let (reads, received) = unbounded_channel();
    let count = Arc::new(AtomicU32::new(0));
    let recording = move |_| {
        let _ = reads.send(Instant::now());
        source(count.fetch_add(1, Ordering::SeqCst))
    };
    (recording, received)
}

async fn untouched_defender() -> Result<()> {
    panic!("Defender is asked to update only when its definitions are stale")
}

async fn next(reads: &mut UnboundedReceiver<Instant>) -> Instant {
    timeout(BOUND, reads.recv())
        .await
        .expect("a read within the bound")
        .expect("the run manager is alive")
}

#[test]
fn the_cadence_is_the_agreed_one() {
    assert_eq!(TIMING.first, Duration::from_secs(120));
    assert_eq!(TIMING.interval, Duration::from_secs(3600));
    assert_eq!(TIMING.retry, Duration::from_secs(900));
    assert_eq!(TIMING.unread_retry, Duration::from_secs(120));
    assert_eq!(TIMING.unread_reads, 20);
    assert_eq!(TIMING.read_limit, Duration::from_secs(660));
    assert_eq!(TIMING.scan_limit, Duration::from_secs(1800));
    assert_eq!(TIMING.stability_limit, Duration::from_secs(60));
}

#[tokio::test]
async fn the_first_read_waits_for_its_delay() {
    let (_dir, publisher) = disconnected().await;
    let (source, mut reads) = recorded(|_| readable());
    let started = Instant::now();

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: QUIET,
            interval: NEVER,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    assert!(next(&mut reads).await - started >= QUIET);
    running.abort();
}

#[tokio::test]
async fn a_report_that_is_not_delivered_is_read_again_after_the_retry_delay() {
    let (_dir, publisher) = disconnected().await;
    let (source, mut reads) = recorded(|_| readable());

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: QUIET,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    let first = next(&mut reads).await;
    let second = next(&mut reads).await;
    assert!(second - first >= QUIET);
    running.abort();
}

#[tokio::test]
async fn a_reader_that_panics_is_tried_again() {
    let (_dir, publisher) = disconnected().await;
    let (source, mut reads) = recorded(|read| match read {
        0 => panic!("the reader broke"),
        _ => readable(),
    });

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    next(&mut reads).await;
    next(&mut reads).await;
    assert!(!running.is_finished());
    running.abort();
}

#[tokio::test]
async fn an_os_without_a_reader_ends_the_run() {
    let (_dir, publisher) = disconnected().await;

    timeout(
        BOUND,
        run(
            publisher,
            true,
            || true,
            |_| None,
            || None,
            untouched_defender,
            Arc::new(Notify::new()),
            || false,
            ReportTiming {
                first: Duration::ZERO,
                interval: SOON,
                retry: SOON,
                unread_retry: SOON,
                unread_reads: 0,
                read_limit: BOUND,
                scan_limit: BOUND,
                stability_limit: QUIET,
            },
        ),
    )
    .await
    .expect("the run ends");
}

#[test]
fn a_read_in_progress_does_not_hold_the_runtime() {
    let runtime = tokio::runtime::Runtime::new().unwrap();
    let (started, mut reading) = unbounded_channel();
    let (release, held) = std::sync::mpsc::channel::<()>();
    let held = Arc::new(std::sync::Mutex::new(held));
    runtime.spawn(async move {
        let _ = read(
            &InProgress::default(),
            "test-read",
            move || {
                let _ = started.send(());
                let _ = held.lock().unwrap().recv_timeout(BOUND);
                None::<OsUpdates>
            },
            NEVER,
        )
        .await;
    });
    runtime.block_on(async { reading.recv().await.unwrap() });

    let dropped = Instant::now();
    drop(runtime);

    assert!(
        dropped.elapsed() < BOUND / 2,
        "dropping the runtime waited for the reader"
    );
    drop(release);
}

#[tokio::test]
async fn an_agent_that_does_not_install_says_so_in_its_report() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let (source, mut reads) = recorded(|_| readable());

    let running = tokio::spawn(run(
        backend.publisher.clone(),
        false,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    next(&mut reads).await;
    tokio::time::timeout(BOUND, async {
        while backend.stored_count().await == 0 {
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("the report is stored");
    assert_eq!(backend.stored(1).await["osUpdateInstall"], false);
    running.abort();
}

#[tokio::test]
async fn a_delivered_report_is_repeated_after_the_interval() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let (source, mut reads) = recorded(|_| readable());

    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: QUIET,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    let first = next(&mut reads).await;
    let second = next(&mut reads).await;
    next(&mut reads).await;
    assert!(second - first >= QUIET);
    assert!(backend.stored_count().await >= 2);
    assert_eq!(backend.stored(1).await, backend.stored(2).await);
    running.abort();
}

#[tokio::test]
async fn a_report_is_delivered_once_the_backend_has_its_stream() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    let (source, mut reads) = recorded(|_| readable());
    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: SOON,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));
    next(&mut reads).await;
    next(&mut reads).await;

    backend.create_stream().await;

    timeout(BOUND, async {
        while backend.stored_count().await == 0 {
            next(&mut reads).await;
        }
    })
    .await
    .expect("the report is delivered");
    running.abort();
}

#[tokio::test]
async fn a_hung_read_is_given_up_and_not_started_twice() {
    let reads = InProgress::default();
    let (release, held) = std::sync::mpsc::channel::<()>();
    let held = Arc::new(std::sync::Mutex::new(held));
    let hanging = move || {
        let _ = held.lock().unwrap().recv_timeout(BOUND);
        readable()
    };

    let given_up = read(&reads, "test-read", hanging, QUIET).await.unwrap_err();
    let refused = read(&reads, "test-read", readable, BOUND)
        .await
        .unwrap_err();
    release.send(()).unwrap();
    crate::test_support::wait_until(|| !reads.view().is_active()).await;
    let again = read(&reads, "test-read", readable, BOUND).await.unwrap();

    assert_eq!(given_up.to_string(), "no answer within 300ms");
    assert_eq!(refused.to_string(), "the previous read has not finished");
    assert!(again.is_some());
}

#[tokio::test]
async fn an_unreadable_device_is_read_again_after_the_retry_delay() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let (source, mut reads) = recorded(|_| {
        Some((
            manageable(),
            Manageability::NotManageable {
                reasons: vec![NotManageableReason::Unreadable, NotManageableReason::Mdm],
            },
        ))
    });

    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: QUIET,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    let first = next(&mut reads).await;
    let second = next(&mut reads).await;
    assert!(second - first >= QUIET);
    assert!(backend.stored_count().await >= 1);
    running.abort();
}

const NO_ANSWER: ReadError = ReadError {
    step: "WUA",
    hresult: Some(TIMED_OUT),
    message: String::new(),
};

/// The gate's answer when `failed` is the one reading that could not be made.
fn closed(failed: ReadError, reasons: &[NotManageableReason]) -> Option<OsUpdates> {
    let mut inventory = manageable();
    inventory.management.update_services = Err(failed);
    Some((
        inventory,
        Manageability::NotManageable {
            reasons: reasons.to_vec(),
        },
    ))
}

fn silent() -> Option<OsUpdates> {
    closed(NO_ANSWER, &[NotManageableReason::Unreadable])
}

/// Automatic updates are turned off, and the domain's policy that decides about them could not be
/// read.
fn without_domain(read: Option<OsUpdates>, hresult: Option<i32>) -> Option<OsUpdates> {
    let (mut inventory, manageability) = read?;
    inventory.management.wu_au_policy = Ok(Some(
        [("NoAutoUpdate".to_string(), RegValue::Number(1))].into(),
    ));
    inventory.management.domain_sets_updates = Err(ReadError {
        step: "NetGetJoinInformation",
        hresult,
        message: String::new(),
    });
    Some((inventory, manageability))
}

#[test]
fn one_reading_that_failed_on_a_shutdown_is_enough() {
    let failed = || ReadError {
        step: "Search",
        hresult: Some(SHUTTING_DOWN),
        message: String::new(),
    };
    let after = |change: fn(&mut WindowsInventory, ReadError)| {
        let mut inventory = manageable();
        change(&mut inventory, failed());
        inventory.shutting_down()
    };
    assert!(after(|inventory, error| inventory.applicable = Err(error)));
    assert!(after(|inventory, error| inventory.last_scan = Err(error)));
    assert!(after(|inventory, error| inventory.bitlocker = Err(error)));
    assert!(!after(|_, _| {}));

    let (mut domain, _) = without_domain(readable(), Some(SHUTTING_DOWN)).unwrap();
    assert!(domain.shutting_down());
    let au_policy = domain.management.wu_au_policy.as_mut().unwrap();
    au_policy
        .as_mut()
        .unwrap()
        .insert("AUOptions".into(), RegValue::Number(3));
    assert!(domain.shutting_down(), "beside a server's stock value");
}

#[test]
fn only_a_windows_that_gives_no_answer_holds_the_report_back() {
    use NotManageableReason::{Mdm, Unreadable};
    let com_error = ReadError {
        hresult: Some(0x8007_0422_u32 as i32),
        ..NO_ANSWER
    };
    let registry = ReadError {
        step: "RegOpenKeyExW",
        hresult: None,
        message: String::new(),
    };
    let bitlocker = |hresult| {
        let mut inventory = manageable();
        inventory.bitlocker = Err(ReadError {
            step: "BitLocker",
            hresult,
            message: String::new(),
        });
        let manageability = Manageability::NotManageable {
            reasons: vec![Unreadable],
        };
        Some((inventory, manageability))
    };
    let cases = [
        (bitlocker(Some(TIMED_OUT)), true),
        (bitlocker(None), false),
        (closed(NO_ANSWER, &[Unreadable]), true),
        (closed(NO_ANSWER, &[Unreadable, Mdm]), false),
        (
            without_domain(closed(NO_ANSWER, &[Unreadable]), None),
            false,
        ),
        (closed(com_error, &[Unreadable]), false),
        (closed(registry, &[Unreadable]), false),
        (
            Some((
                manageable(),
                Manageability::NotManageable {
                    reasons: vec![Unreadable],
                },
            )),
            false,
        ),
        (readable(), false),
    ];
    for (read, silent) in cases {
        let (inventory, manageability) = read.unwrap();
        assert_eq!(
            windows_silent(&inventory, &manageability),
            silent,
            "{manageability:?} {:?}",
            inventory.unread()
        );
    }
}

/// What the run asked `source` for in its first `reads` reads, which leave `reports` reports.
async fn unread_run(
    backend: &Backend,
    source: impl Fn(u32) -> Option<OsUpdates> + Clone + Send + 'static,
    installing: impl Fn() -> bool + Send + 'static,
    reads: usize,
    reports: u64,
) -> Vec<Source> {
    let (asked, mut sources) = unbounded_channel();
    let count = Arc::new(AtomicU32::new(0));
    let (release, held) = std::sync::mpsc::channel::<()>();
    let held = Arc::new(std::sync::Mutex::new(held));
    let wake = Arc::new(Notify::new());
    wake.notify_one();
    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        move |from| {
            let _ = asked.send(from);
            let read = count.fetch_add(1, Ordering::SeqCst);
            if read as usize >= reads {
                let _ = held.lock().unwrap().recv();
                return None;
            }
            source(read)
        },
        || None,
        untouched_defender,
        wake,
        installing,
        ReportTiming {
            first: NEVER,
            interval: SOON,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 2,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));
    let mut seen = Vec::new();
    for _ in 0..reads {
        seen.push(timeout(BOUND, sources.recv()).await.unwrap().unwrap());
    }
    // The read after them starts once they are reported, and waits.
    timeout(BOUND, sources.recv()).await.unwrap().unwrap();
    let stored = backend.stored_count().await;
    drop(release);
    running.abort();
    assert_eq!(stored, reports);
    seen
}

#[tokio::test]
async fn a_busy_windows_is_not_reported_and_the_scan_is_still_owed() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let busy_twice = |read| match read {
        0 | 1 => silent(),
        _ => readable(),
    };

    let seen = unread_run(&backend, busy_twice, || false, 3, 1).await;

    assert_eq!(seen, [Source::Online; 3]);
}

#[tokio::test]
async fn nothing_read_while_windows_shuts_down_is_reported() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let failed = |step, hresult| ReadError {
        step,
        hresult,
        message: String::new(),
    };
    let shutting_down = move |read| match read {
        0 => {
            let (mut inventory, manageability) = closed(
                failed("UpdateServiceManager", Some(SHUTTING_DOWN)),
                &[NotManageableReason::Unreadable],
            )?;
            inventory.bitlocker = Err(failed("BitLocker", None));
            Some((inventory, manageability))
        }
        1 => {
            let (mut inventory, manageability) = readable()?;
            inventory.applicable = Err(failed("Search", Some(SHUTTING_DOWN)));
            Some((inventory, manageability))
        }
        _ => readable(),
    };

    unread_run(&backend, shutting_down, || false, 3, 1).await;

    assert_eq!(
        backend.stored(1).await["manageability"]["state"],
        "MANAGEABLE"
    );
}

#[tokio::test]
async fn a_windows_that_never_answers_is_reported_after_the_agreed_reads() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    unread_run(&backend, |_| silent(), || false, 3, 1).await;
}

#[tokio::test]
async fn a_windows_busy_with_the_agents_own_install_is_never_reported_unread() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    unread_run(&backend, |_| silent(), || true, 8, 0).await;
}

#[tokio::test]
async fn a_lasting_reason_is_reported_at_once_though_windows_is_busy() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let managed = |_| {
        closed(
            NO_ANSWER,
            &[NotManageableReason::Unreadable, NotManageableReason::Mdm],
        )
    };

    unread_run(&backend, managed, || false, 1, 1).await;
}

#[tokio::test]
async fn a_scan_stays_owed_after_the_device_is_reported_unread() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;

    let seen = unread_run(&backend, |_| silent(), || false, 4, 2).await;

    assert_eq!(seen, [Source::Online; 4]);
}

#[tokio::test]
async fn an_answer_between_silent_reads_starts_the_count_again() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let answered_once = |read| match read {
        1 => readable(),
        _ => silent(),
    };

    unread_run(&backend, answered_once, || false, 4, 1).await;
}

#[tokio::test]
async fn an_install_after_the_device_was_reported_unread_is_not_reported_unread_again() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let calls = Arc::new(AtomicU32::new(0));
    let installing_from_the_fourth_read = move || calls.fetch_add(1, Ordering::SeqCst) >= 3;

    unread_run(
        &backend,
        |_| silent(),
        installing_from_the_fourth_read,
        5,
        1,
    )
    .await;
}

#[tokio::test]
async fn reads_during_the_agents_own_install_are_not_counted_and_start_nothing_again() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let calls = Arc::new(AtomicU32::new(0));
    let installing = move || calls.fetch_add(1, Ordering::SeqCst) == 1;

    unread_run(&backend, |_| silent(), installing, 4, 1).await;
}

#[test]
fn only_the_first_unsettled_report_is_retried_early() {
    let mut unsettled = false;
    let mut delays = Vec::new();
    for settled in [false, false, false, true, false, true, true] {
        delays.push(next_delay(&TIMING, &mut unsettled, settled));
    }
    assert_eq!(
        delays,
        [
            TIMING.retry,
            TIMING.interval,
            TIMING.interval,
            TIMING.interval,
            TIMING.retry,
            TIMING.interval,
            TIMING.interval
        ]
    );
}

#[tokio::test]
async fn a_backend_that_never_takes_the_report_is_not_hammered() {
    let (_dir, publisher) = disconnected().await;
    let (source, mut reads) = recorded(|_| readable());

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    next(&mut reads).await;
    next(&mut reads).await;
    assert!(timeout(QUIET * 2, reads.recv()).await.is_err());
    running.abort();
}

#[tokio::test]
async fn a_device_closed_for_a_lasting_reason_waits_the_interval() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let (source, mut reads) = recorded(|_| {
        Some((
            manageable(),
            Manageability::NotManageable {
                reasons: vec![NotManageableReason::Wsus],
            },
        ))
    });

    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        source,
        || None,
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    next(&mut reads).await;
    assert!(timeout(QUIET * 2, reads.recv()).await.is_err());
    assert_eq!(backend.stored_count().await, 1);
    running.abort();
}

#[tokio::test]
async fn stale_defender_definitions_are_refreshed_and_a_failed_refresh_keeps_the_run_going() {
    let (_dir, publisher) = disconnected().await;
    let (refreshed, mut refreshes) = unbounded_channel();

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        |_| Some((stale(), Manageability::Manageable)),
        || None,
        move || {
            let _ = refreshed.send(());
            async { Err(anyhow!("no network")) }
        },
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: SOON,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    for _ in 0..2 {
        timeout(BOUND, refreshes.recv())
            .await
            .expect("a refresh within the bound")
            .expect("the run manager is alive");
    }
    running.abort();
}

#[tokio::test]
async fn stale_defender_definitions_are_refreshed_while_the_report_waits() {
    let (_dir, publisher) = disconnected().await;
    let (refreshed, mut refreshes) = unbounded_channel();
    let silent_and_stale = || {
        let mut inventory = stale();
        inventory.management.update_services = Err(NO_ANSWER);
        let reasons = vec![NotManageableReason::Unreadable];
        Some((inventory, Manageability::NotManageable { reasons }))
    };

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        move |_| silent_and_stale(),
        || None,
        move || {
            let _ = refreshed.send(Instant::now());
            async { Ok(()) }
        },
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: QUIET,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: u32::MAX,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    let mut at = Vec::new();
    for _ in 0..2 {
        at.push(
            timeout(BOUND, refreshes.recv())
                .await
                .expect("a refresh within the bound")
                .expect("the run manager is alive"),
        );
    }
    let (first, second) = (at[0], at[1]);
    assert!(
        second - first >= QUIET,
        "once an interval, not on every reread"
    );
    running.abort();
}

#[tokio::test]
async fn scan_now_reads_and_publishes_at_once_and_a_wake_during_a_read_reads_once_more() {
    let (_dir, publisher) = disconnected().await;
    let (release, held) = std::sync::mpsc::channel::<()>();
    let held = Arc::new(std::sync::Mutex::new(held));
    let (source, mut reads) = recorded(move |count| {
        if count == 0 {
            let _ = held.lock().unwrap().recv_timeout(BOUND);
        }
        readable()
    });
    let wake = Arc::new(Notify::new());

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        source,
        || None,
        untouched_defender,
        wake.clone(),
        || false,
        ReportTiming {
            first: NEVER,
            interval: NEVER,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    wake.notify_one();
    next(&mut reads).await;
    wake.notify_one();
    wake.notify_one();
    release.send(()).unwrap();
    next(&mut reads).await;
    assert!(
        timeout(QUIET, reads.recv()).await.is_err(),
        "wakes during a read make one more read, not one each"
    );
    running.abort();
}

#[tokio::test]
async fn only_scan_now_asks_microsoft() {
    let (_dir, publisher) = disconnected().await;
    let (asked, mut sources) = unbounded_channel();
    let wake = Arc::new(Notify::new());

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        move |from| {
            let _ = asked.send(from);
            readable()
        },
        || None,
        untouched_defender,
        wake.clone(),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: NEVER,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: QUIET,
        },
    ));

    let first = timeout(BOUND, sources.recv()).await.unwrap();
    wake.notify_one();
    let woken = timeout(BOUND, sources.recv()).await.unwrap();
    assert_eq!((first, woken), (Some(Source::Cache), Some(Source::Online)));
    running.abort();
}

#[tokio::test]
async fn a_hung_stability_read_costs_the_report_nothing_but_the_stability() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let (source, mut reads) = recorded(|_| readable());
    let (release, held) = std::sync::mpsc::channel::<()>();
    let held = Arc::new(std::sync::Mutex::new(held));

    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        source,
        move || {
            let _ = held.lock().unwrap().recv_timeout(BOUND);
            Some(stable())
        },
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: SOON,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: SOON,
        },
    ));

    next(&mut reads).await;
    next(&mut reads).await;
    let stored = backend.stored(1).await;
    assert_eq!(stored["manageability"]["state"], "MANAGEABLE");
    assert!(stored.get("stability").is_none());
    release.send(()).unwrap();
    running.abort();
}

#[tokio::test]
async fn the_stability_is_reported_for_a_manageable_device_only() {
    let Some(backend) = Backend::start().await else {
        return;
    };
    backend.create_stream().await;
    let (source, mut reads) = recorded(|read| {
        let gate = match read {
            0 => Manageability::Manageable,
            _ => Manageability::NotManageable {
                reasons: vec![NotManageableReason::Wsus],
            },
        };
        Some((manageable(), gate))
    });
    let asked = Arc::new(AtomicU32::new(0));
    let count = asked.clone();

    let running = tokio::spawn(run(
        backend.publisher.clone(),
        true,
        || true,
        source,
        move || {
            count.fetch_add(1, Ordering::SeqCst);
            Some(stable())
        },
        untouched_defender,
        Arc::new(Notify::new()),
        || false,
        ReportTiming {
            first: Duration::ZERO,
            interval: SOON,
            retry: NEVER,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: BOUND,
        },
    ));

    for _ in 0..3 {
        next(&mut reads).await;
    }
    assert_eq!(backend.stored(1).await["stability"]["windowsIndex"], 9.5);
    assert_eq!(asked.load(Ordering::SeqCst), 1);
    running.abort();
}

#[tokio::test]
async fn a_scan_whose_read_failed_is_still_owed() {
    let (_dir, publisher) = disconnected().await;
    let (asked, mut sources) = unbounded_channel();
    let wake = Arc::new(Notify::new());
    wake.notify_one();
    let first = AtomicU32::new(0);
    let first = Arc::new(first);

    let running = tokio::spawn(run(
        publisher,
        true,
        || true,
        move |from| {
            let _ = asked.send(from);
            if first.fetch_add(1, Ordering::SeqCst) == 0 {
                panic!("the reader broke");
            }
            readable()
        },
        || None,
        untouched_defender,
        wake,
        || false,
        ReportTiming {
            first: NEVER,
            interval: SOON,
            retry: SOON,
            unread_retry: SOON,
            unread_reads: 0,
            read_limit: BOUND,
            scan_limit: BOUND,
            stability_limit: BOUND,
        },
    ));

    let mut seen = Vec::new();
    for _ in 0..3 {
        seen.push(timeout(BOUND, sources.recv()).await.unwrap().unwrap());
    }
    assert_eq!(seen, [Source::Online, Source::Online, Source::Cache]);
    running.abort();
}

/// What a settled source read and settled, in order.
fn settled_reads(
    patching: bool,
    from: Source,
    manageability: Manageability,
    changed: bool,
) -> (Vec<Source>, Vec<(bool, Manageability)>) {
    let reads = Arc::new(std::sync::Mutex::new(Vec::new()));
    let settles = Arc::new(std::sync::Mutex::new(Vec::new()));
    let (read, settle) = (reads.clone(), settles.clone());
    let source = settled(
        patching,
        move |from| {
            read.lock().unwrap().push(from);
            Some((manageable(), manageability.clone()))
        },
        move |patching, manageability: &Manageability| {
            let mut settles = settle.lock().unwrap();
            settles.push((patching, manageability.clone()));
            changed
        },
    );
    assert!(source(from).is_some());
    let reads = reads.lock().unwrap().clone();
    let settles = settles.lock().unwrap().clone();
    (reads, settles)
}

fn managed_elsewhere() -> Manageability {
    Manageability::NotManageable {
        reasons: vec![NotManageableReason::Wsus],
    }
}

#[test]
fn every_read_settles_whose_updates_they_are() {
    for patching in [true, false] {
        for whose in [Manageability::Manageable, managed_elsewhere()] {
            let (reads, settles) = settled_reads(patching, Source::Cache, whose.clone(), false);
            assert_eq!(reads, [Source::Cache]);
            assert_eq!(settles, [(patching, whose)]);
        }
    }
}

#[test]
fn a_silent_windows_update_keeps_the_automatic_updates_taken_only_after_a_whole_read() {
    let answers = [
        silent(),
        readable(),
        silent(),
        closed(NO_ANSWER, &[NotManageableReason::Wsus]),
        silent(),
    ];
    let count = Arc::new(AtomicU32::new(0));
    let settles = Arc::new(std::sync::Mutex::new(Vec::new()));
    let (read, settle) = (count.clone(), settles.clone());
    let source = settled(
        true,
        move |_| answers[read.fetch_add(1, Ordering::SeqCst) as usize].clone(),
        move |_, whose: &Manageability| {
            settle.lock().unwrap().push(whose.clone());
            false
        },
    );

    for _ in 0..5 {
        source(Source::Cache);
    }

    let unread = Manageability::NotManageable {
        reasons: vec![NotManageableReason::Unreadable],
    };
    assert_eq!(
        *settles.lock().unwrap(),
        [
            unread.clone(),
            Manageability::Manageable,
            Manageability::Manageable,
            managed_elsewhere(),
            unread
        ]
    );
}

#[test]
fn a_lifted_pause_is_read_behind_and_microsoft_is_asked_once_after_it() {
    let reads = |from, changed| settled_reads(true, from, Manageability::Manageable, changed).0;

    assert_eq!(reads(Source::Cache, true), [Source::Cache, Source::Cache]);
    for changed in [true, false] {
        assert_eq!(
            reads(Source::Online, changed),
            [Source::Cache, Source::Online]
        );
    }
}

#[test]
fn microsoft_is_not_asked_for_a_device_someone_else_manages() {
    let (reads, _) = settled_reads(true, Source::Online, managed_elsewhere(), false);

    assert_eq!(reads, [Source::Cache]);
}

#[tokio::test]
async fn a_scan_is_owed_only_where_windows_does_not_know_its_last_one() {
    let known = manageable();
    let mut unknown = manageable();
    unknown.last_scan.as_mut().unwrap().last_search_success_at = None;
    let managed = Manageability::NotManageable {
        reasons: vec![NotManageableReason::Mdm],
    };
    let cases = [
        (
            true,
            Source::Cache,
            &unknown,
            Manageability::Manageable,
            true,
        ),
        (
            true,
            Source::Cache,
            &known,
            Manageability::Manageable,
            false,
        ),
        (
            true,
            Source::Online,
            &unknown,
            Manageability::Manageable,
            false,
        ),
        (
            false,
            Source::Cache,
            &unknown,
            Manageability::Manageable,
            false,
        ),
        (true, Source::Cache, &unknown, managed, false),
    ];
    for (patching, from, inventory, manageability, owed) in cases {
        let scan = Arc::new(Notify::new());
        let read = {
            let read = (inventory.clone(), manageability.clone());
            move |_| Some(read.clone())
        };

        assert!(scanned(patching, read, scan.clone())(from).is_some());

        let woken = timeout(SOON, scan.notified()).await.is_ok();
        assert_eq!(woken, owed, "{patching} {from:?} {manageability:?}");
    }
}
