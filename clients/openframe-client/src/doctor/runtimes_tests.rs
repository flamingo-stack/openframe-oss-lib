use std::cell::Cell;
use std::sync::atomic::{AtomicBool, Ordering};

use super::*;
use crate::doctor::Status;
use crate::platform::dotnet_framework::DOTNET_4_8_RELEASE;
use crate::services::agent_work::WindowsRestart;
use crate::services::tool_run_manager::ClientUpdatePendingFlag;
use crate::utils::latch::Latch;

const LAST: u64 = 1_000_000;
const DOTNET: Remediation = Remediation::InstallDotnet48;

fn failures(count: u32) -> Option<Hold> {
    Some(Hold::Failed(Failures {
        count,
        last_at: LAST,
    }))
}

fn boot() -> WindowsBoot {
    WindowsBoot {
        at: LAST,
        build: "17763.1".to_string(),
    }
}

fn failed() -> HealOutcome {
    HealOutcome::Failed("exited with 1603".to_string())
}

struct Agent {
    gates: AgentGates,
    uninstall: Latch,
    suspended: Arc<AtomicBool>,
}

fn agent() -> Agent {
    let uninstall = Latch::default();
    let suspended = Arc::new(AtomicBool::new(false));
    let is_suspended = suspended.clone();
    Agent {
        gates: AgentGates {
            signals: RestartSignals {
                client_update: ClientUpdatePendingFlag::default().view(),
                agent_restart: Latch::default().view(),
                windows_restart: WindowsRestart::default(),
                uninstall: uninstall.view(),
            },
            package_upgrades: InProgress::default(),
            installs: InProgress::default(),
            suspended: Arc::new(move || is_suspended.load(Ordering::SeqCst)),
        },
        uninstall,
        suspended,
    }
}

/// One pass over a record that holds `hold`: how often the install ran, and what the record holds after.
async fn pass(
    hold: Option<Hold>,
    caller: Caller<'_>,
    outcome: fn() -> HealOutcome,
) -> (u32, Option<Hold>) {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join(RECORD_FILE);
    save(&path, DOTNET, hold);
    let installs = Cell::new(0);

    heal_recorded(dir.path(), &[DOTNET], caller, |remediation| {
        installs.set(installs.get() + 1);
        async move {
            HealResult {
                remediation,
                outcome: outcome(),
            }
        }
    })
    .await;

    (installs.get(), load(&path).unwrap().dotnet48)
}

#[test]
fn three_failures_in_a_row_wait_a_day() {
    assert!(!resting(None, LAST));
    assert!(!resting(
        failures(FAILURES_BEFORE_DAILY - 1).as_ref(),
        LAST + 60
    ));

    assert!(resting(
        failures(FAILURES_BEFORE_DAILY).as_ref(),
        LAST + DAILY_SECS - 1
    ));
    assert!(!resting(
        failures(FAILURES_BEFORE_DAILY).as_ref(),
        LAST + DAILY_SECS
    ));
}

#[test]
fn a_clock_set_back_never_waits() {
    assert!(!resting(failures(FAILURES_BEFORE_DAILY).as_ref(), LAST - 1));
}

#[test]
fn a_hold_stands_until_windows_restarts_or_changes() {
    let awaiting = |booted_at| Hold::AwaitingRestart { booted_at };
    let unsupported = |build: &str| Hold::Unsupported {
        build: build.to_string(),
    };

    assert!(matches!(
        held(Some(&awaiting(LAST + BOOT_DRIFT_SECS)), &boot()),
        Some(HealOutcome::RestartRequired)
    ));
    assert!(held(Some(&awaiting(LAST - BOOT_DRIFT_SECS - 1)), &boot()).is_none());
    assert!(matches!(
        held(Some(&unsupported("17763.1")), &boot()),
        Some(HealOutcome::Unsupported)
    ));
    assert!(held(Some(&unsupported("17763.2")), &boot()).is_none());
    assert!(held(failures(FAILURES_BEFORE_DAILY).as_ref(), &boot()).is_none());
    assert!(held(None, &boot()).is_none());
}

#[test]
fn an_outcome_settles_what_the_record_holds() {
    let now = LAST + 10;
    let settled = |hold, outcome| settled(hold, &outcome, now, &boot());

    assert_eq!(settled(failures(2), HealOutcome::Healed), None);
    assert_eq!(settled(failures(2), HealOutcome::StillRunning), failures(2));
    assert_eq!(
        settled(failures(2), HealOutcome::RestartRequired),
        Some(Hold::AwaitingRestart { booted_at: LAST })
    );
    assert_eq!(
        settled(None, HealOutcome::Unsupported),
        Some(Hold::Unsupported {
            build: "17763.1".to_string()
        })
    );
    for (before, count) in [
        (None, 1),
        (failures(2), 3),
        (Some(Hold::AwaitingRestart { booted_at: 1 }), 1),
    ] {
        assert_eq!(
            settled(before, failed()),
            Some(Hold::Failed(Failures {
                count,
                last_at: now,
            }))
        );
    }
}

#[test]
fn records_each_remediation_on_its_own() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join(RECORD_FILE);
    assert_eq!(load(&path).unwrap(), Record::default());

    save(&path, DOTNET, failures(1));
    save(&path, Remediation::InstallWebview2, failures(2));
    save(&path, Remediation::InstallWebview2, None);
    save(&path, Remediation::InstallWebview2, None);

    assert_eq!(
        load(&path).unwrap(),
        Record {
            webview2: None,
            dotnet48: failures(1),
        }
    );
}

#[test]
fn a_corrupt_record_counts_as_no_failures() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join(RECORD_FILE);
    std::fs::write(&path, b"{not json").unwrap();

    assert_eq!(load(&path).unwrap(), Record::default());
}

#[test]
fn a_second_holder_cannot_take_the_lock_until_the_first_lets_go() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join(RECORD_FILE);

    let first = lock(&path).unwrap();
    assert!(first.is_some());
    assert!(lock(&path).unwrap().is_none());

    // Not only dropped: a child process another test starts right now would keep the lock for a moment.
    first.unwrap().unlock().unwrap();
    assert!(lock(&path).unwrap().is_some());
}

#[tokio::test]
async fn a_pass_installs_nothing_while_another_process_holds_the_lock() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join(RECORD_FILE);
    let _held = lock(&path).unwrap().expect("the lock is free");
    let installs = Cell::new(0);

    let heals = heal_recorded(dir.path(), &[DOTNET], Caller::Command, |remediation| {
        installs.set(installs.get() + 1);
        async move {
            HealResult {
                remediation,
                outcome: HealOutcome::Healed,
            }
        }
    })
    .await;

    assert_eq!(installs.get(), 0);
    assert!(matches!(
        heals[..],
        [HealResult {
            outcome: HealOutcome::StillRunning,
            ..
        }]
    ));
}

#[tokio::test]
async fn an_agent_pass_installs_only_what_no_hold_stands_against() {
    let boot = WindowsBoot::current();
    let three_failures = |last_at| {
        Some(Hold::Failed(Failures {
            count: FAILURES_BEFORE_DAILY,
            last_at,
        }))
    };
    let awaiting = |booted_at| Some(Hold::AwaitingRestart { booted_at });
    let unsupported = |build: &str| {
        Some(Hold::Unsupported {
            build: build.to_string(),
        })
    };

    for (hold, installs) in [
        (None, 1),
        (three_failures(now_secs()), 0),
        (three_failures(now_secs() - DAILY_SECS), 1),
        (awaiting(boot.at), 0),
        (awaiting(boot.at - 60 * 60), 1),
        (unsupported(&boot.build), 0),
        (unsupported("another build"), 1),
    ] {
        let agent = agent();
        let ran = pass(hold.clone(), Caller::Agent(&agent.gates), failed)
            .await
            .0;
        assert_eq!(ran, installs, "{hold:?}");
    }

    let by_command = pass(three_failures(now_secs()), Caller::Command, failed)
        .await
        .0;
    assert_eq!(by_command, 1, "the command does not rest");
    let by_command = pass(awaiting(boot.at), Caller::Command, failed).await.0;
    assert_eq!(by_command, 0, "the command waits for the restart too");
}

#[tokio::test]
async fn a_restarted_agent_does_not_install_again_what_waits_for_windows() {
    for outcome in [|| HealOutcome::RestartRequired, || HealOutcome::Unsupported] {
        let (installs, hold) = pass(None, Caller::Agent(&agent().gates), outcome).await;
        assert_eq!(installs, 1);

        let again = pass(hold.clone(), Caller::Agent(&agent().gates), outcome).await;
        assert_eq!(again, (0, hold));
    }
}

#[tokio::test]
async fn the_agent_installs_nothing_while_suspended_or_about_to_uninstall() {
    let agent = agent();
    let installs = |agent: &Agent| {
        let gates = agent.gates.clone();
        async move { pass(None, Caller::Agent(&gates), failed).await.0 }
    };

    agent.suspended.store(true, Ordering::SeqCst);
    assert_eq!(installs(&agent).await, 0, "suspended");
    agent.suspended.store(false, Ordering::SeqCst);
    agent.uninstall.set();
    assert_eq!(installs(&agent).await, 0, "about to uninstall");
    agent.uninstall.clear();
    assert_eq!(installs(&agent).await, 1);

    assert!(!agent.gates.package_upgrades.view().is_active());
    assert!(!agent.gates.installs.view().is_active());
}

#[tokio::test]
async fn an_agent_install_holds_back_restarts_and_the_uninstall_while_it_runs() {
    let agent = agent();
    let dir = tempfile::tempdir().unwrap();
    let held = Cell::new(false);
    let busy = || {
        agent.gates.package_upgrades.view().is_active() && agent.gates.installs.view().is_active()
    };

    heal_recorded(
        dir.path(),
        &[DOTNET],
        Caller::Agent(&agent.gates),
        |remediation| {
            held.set(busy());
            async move {
                HealResult {
                    remediation,
                    outcome: HealOutcome::Healed,
                }
            }
        },
    )
    .await;

    assert!(held.get());
    assert!(!busy());
}

#[test]
fn without_the_chocolatey_flag_dotnet_is_never_checked() {
    assert!(!checks_for(false)
        .iter()
        .any(|finding| finding.code == Code::DotnetFramework));
}

#[tokio::test(start_paused = true)]
async fn without_the_chocolatey_flag_the_agent_start_only_removes_leftovers() {
    let (removed, checked, healed) = (Cell::new(0), Cell::new(0), Cell::new(0));

    let start = on_start(
        false,
        Duration::ZERO,
        || removed.set(removed.get() + 1),
        || {
            checked.set(checked.get() + 1);
            vec![DOTNET]
        },
        |_| {
            healed.set(healed.get() + 1);
            async {}
        },
    );
    tokio::time::timeout(Duration::from_secs(60), start)
        .await
        .expect("returns at once");

    assert_eq!((removed.get(), checked.get(), healed.get()), (1, 0, 0));
}

#[tokio::test(start_paused = true)]
async fn a_missing_runtime_is_tried_every_hour_until_it_is_there() {
    let (checks, attempts) = (Cell::new(0), Cell::new(0));
    let started = tokio::time::Instant::now();

    on_start(
        true,
        Duration::from_secs(7),
        || {},
        || {
            checks.set(checks.get() + 1);
            if checks.get() <= 4 {
                vec![DOTNET]
            } else {
                Vec::new()
            }
        },
        |_| {
            attempts.set(attempts.get() + 1);
            async {}
        },
    )
    .await;

    assert_eq!(attempts.get(), 3);
    assert_eq!(started.elapsed(), Duration::from_secs(7 + 3 * 60 * 60));
}

#[test]
fn dotnet_framework_below_4_8_is_offered_the_install() {
    let older = dotnet_framework_result(DOTNET_4_8_RELEASE - 1);
    assert_eq!(older.status, Status::Warn);
    assert_eq!(older.remediation, Some(DOTNET));

    let current = dotnet_framework_result(DOTNET_4_8_RELEASE);
    assert_eq!(current.status, Status::Pass);
    assert_eq!(current.remediation, None);
}
