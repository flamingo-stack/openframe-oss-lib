use std::sync::mpsc::{channel, Sender};

use super::fake::{offered, with, FakeMachine, FakeSession, World, LCU, NET, SSU};
use super::*;
use crate::platform::os_updates::windows::fixtures::unreadable;
use crate::platform::os_updates::windows::{Manageability, RebootPending};
use crate::services::agent_work::WindowsRestart;
use crate::services::execution_service::ExecutionService;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ClientUpdatePendingFlag;
use crate::test_support::wait_until;
use crate::utils::latch::Latch;

struct Agent {
    updater: Arc<OsUpdater>,
    machine: Arc<FakeMachine>,
    installs: WindowsInstalls,
    installing: InProgress,
    client_update: ClientUpdatePendingFlag,
    agent_restart: Latch,
    windows_restart: WindowsRestart,
    uninstall: Latch,
    tool_ops: ToolOps,
    scripts: ExecutionService,
    package_upgrades: InProgress,
}

fn agent(machine: FakeMachine) -> Agent {
    let machine = Arc::new(machine);
    let activity = OsUpdateActivity::default();
    let client_update = ClientUpdatePendingFlag::default();
    let agent_restart = Latch::default();
    let windows_restart = WindowsRestart::default();
    let uninstall = Latch::default();
    let tool_ops = ToolOps::default();
    let scripts = ExecutionService::new(&crate::models::FeatureFlags::default());
    let package_upgrades = InProgress::default();
    let updater = OsUpdater::new(
        machine.clone(),
        activity.clone(),
        RestartSignals {
            client_update: client_update.view(),
            agent_restart: agent_restart.view(),
            windows_restart: windows_restart.clone(),
            uninstall: uninstall.view(),
        },
        AgentWork {
            busy_tools: tool_ops.busy_tools(),
            running_scripts: scripts.running_scripts(),
            client_update: client_update.view(),
            package_upgrades: package_upgrades.view(),
        },
    );
    Agent {
        updater: Arc::new(updater),
        machine,
        installs: activity.installs,
        installing: activity.installing,
        client_update,
        agent_restart,
        windows_restart,
        uninstall,
        tool_ops,
        scripts,
        package_upgrades,
    }
}

fn with_offered_lcu() -> FakeMachine {
    FakeMachine {
        session: FakeSession(Arc::new(std::sync::Mutex::new(World {
            updates: vec![offered(LCU), offered(NET)],
            ..World::default()
        }))),
        ..FakeMachine::default()
    }
}

/// Windows waits for a restart.
fn waiting_for_a_restart() -> FakeMachine {
    let machine = with_offered_lcu();
    machine.session.world().gate.reboot_pending = RebootPending::Yes;
    machine
}

/// The session opens only once the returned sender says so.
fn held(machine: FakeMachine) -> (FakeMachine, Sender<()>) {
    let (release, hold) = channel();
    *machine.hold.lock().unwrap() = Some(hold);
    (machine, release)
}

fn id(text: &str) -> UpdateId {
    text.parse().unwrap()
}

impl Agent {
    async fn turn_taken(&self) {
        let turn = self.updater.turn.clone();
        wait_until(move || turn.try_lock().is_err()).await;
    }

    async fn turn_free(&self) {
        let turn = self.updater.turn.clone();
        wait_until(move || turn.try_lock().is_ok()).await;
    }

    fn installs_seen(&self) -> usize {
        self.machine.session.world().installs.len()
    }
}

#[tokio::test]
async fn install_and_states_ask_windows_and_answer_once_per_id() {
    let agent = agent(with_offered_lcu());
    let lower = id(LCU);
    let upper = id(&LCU.to_ascii_uppercase());

    let report = agent
        .updater
        .install(vec![lower.clone(), upper, id(NET)], false, None)
        .await
        .unwrap();
    let states = agent.updater.states(vec![lower.clone()]).await.unwrap();

    assert_eq!(
        report.results.iter().map(|r| &r.id).collect::<Vec<_>>(),
        vec![&lower, &id(NET)]
    );
    assert_eq!(states, vec![(lower, UpdateState::Installed)]);
    assert!(!agent.installs.view().is_active());
}

#[tokio::test]
async fn an_install_ends_a_users_pause_only_while_a_policy_covers_the_device() {
    use std::sync::atomic::{AtomicBool, Ordering};

    let mut agent = agent(with_offered_lcu());
    let covered = Arc::new(AtomicBool::new(false));
    let policy = covered.clone();
    let updater = Arc::into_inner(agent.updater).unwrap();
    agent.updater = Arc::new(updater.taking_over_while(move || policy.load(Ordering::Relaxed)));
    agent.machine.session.world().paused = true;

    for says in [false, true] {
        covered.store(says, Ordering::Relaxed);
        agent
            .updater
            .install(vec![id(LCU)], false, None)
            .await
            .unwrap();
        assert_eq!(agent.machine.session.world().paused, !says);
    }
}

#[tokio::test]
async fn one_step_at_a_time_and_no_restart_meanwhile() {
    let (machine, release) = held(with_offered_lcu());
    let agent = agent(machine);
    let updater = agent.updater.clone();
    let first = tokio::spawn(async move { updater.install(vec![id(LCU)], false, None).await });
    agent.turn_taken().await;

    assert!(matches!(
        agent.updater.states(vec![id(LCU)]).await,
        Err(UpdateError::Busy)
    ));
    assert!(matches!(
        agent.updater.install(vec![id(NET)], false, None).await,
        Err(UpdateError::Busy)
    ));
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy)
    );

    release.send(()).unwrap();
    assert!(first.await.unwrap().is_ok());
    assert!(agent.machine.restart.lock().unwrap().is_empty());
}

#[tokio::test]
async fn past_the_limit_the_caller_is_answered_and_no_install_starts_after_it() {
    let (machine, release) = held(with_offered_lcu());
    let mut agent = agent(machine);
    Arc::get_mut(&mut agent.updater).unwrap().limits.install = Duration::from_millis(50);

    let answer = agent.updater.install(vec![id(LCU)], false, None).await;

    assert!(matches!(answer, Err(UpdateError::StillRunning)));
    assert!(matches!(
        agent.updater.states(vec![id(LCU)]).await,
        Err(UpdateError::Busy)
    ));
    release.send(()).unwrap();
    agent.turn_free().await;
    assert_eq!(
        agent.updater.states(vec![id(LCU)]).await.unwrap(),
        vec![(id(LCU), UpdateState::Offered)],
        "Windows is not asked to install after the caller was told the limit passed"
    );
    assert_eq!(agent.installs_seen(), 0);
}

#[tokio::test]
async fn nothing_is_installed_once_the_callers_start_bound_passed() {
    let agent = agent(with_offered_lcu());

    let report = agent
        .updater
        .install(vec![id(LCU)], false, Some(std::time::Instant::now()))
        .await
        .unwrap();

    assert_eq!(
        report.results[0].outcome,
        InstallOutcome::Skipped(Skip::StartBoundPassed)
    );
    assert_eq!(agent.installs_seen(), 0);
}

#[tokio::test]
async fn a_step_that_panics_is_an_internal_error_and_frees_the_turn() {
    let agent = agent(FakeMachine {
        panics: true,
        ..with_offered_lcu()
    });

    assert!(matches!(
        agent.updater.install(vec![id(LCU)], false, None).await,
        Err(UpdateError::Internal)
    ));
    agent.turn_free().await;
    assert!(!agent.installs.view().is_active());
}

#[tokio::test]
async fn nothing_starts_while_the_agent_is_about_to_restart_or_be_replaced() {
    let restarting = agent(with_offered_lcu());
    restarting.agent_restart.set();
    let replaced = agent(with_offered_lcu());
    replaced.client_update.mark();
    let uninstalled = agent(with_offered_lcu());
    uninstalled.uninstall.set();

    for agent in [&restarting, &replaced, &uninstalled] {
        assert!(matches!(
            agent.updater.install(vec![id(LCU)], false, None).await,
            Err(UpdateError::Busy)
        ));
        assert!(agent.machine.session.world().searches.is_empty());
        assert!(
            agent.updater.states(vec![id(LCU)]).await.is_ok(),
            "states only read"
        );
        assert_eq!(agent.installs_seen(), 0);
    }
}

#[tokio::test]
async fn an_agent_restart_asked_while_the_session_opens_stops_the_install_before_windows_starts() {
    let (machine, release) = held(with_offered_lcu());
    let agent = agent(machine);
    let updater = agent.updater.clone();
    let install = tokio::spawn(async move { updater.install(vec![id(LCU)], false, None).await });
    agent.turn_taken().await;

    agent.agent_restart.set();
    release.send(()).unwrap();

    assert!(matches!(install.await.unwrap(), Err(UpdateError::Busy)));
    assert_eq!(agent.installs_seen(), 0);
    assert!(!agent.installs.view().is_active());
}

#[tokio::test]
async fn a_restart_windows_accepted_stops_later_installs() {
    let agent = agent(with_offered_lcu());

    let answer = agent.updater.restart(Duration::from_secs(300)).await;

    assert_eq!(answer, Ok(RestartAnswer::Started));
    assert!(
        agent.windows_restart.is_pending(),
        "package updates and the self-update hold back too"
    );
    assert!(matches!(
        agent.updater.install(vec![id(LCU)], false, None).await,
        Err(UpdateError::Busy)
    ));
    assert_eq!(
        agent.updater.states(vec![id(LCU)]).await.unwrap(),
        vec![(id(LCU), UpdateState::Offered)],
        "states still answer: the restart may be cancelled"
    );
}

#[tokio::test]
async fn a_restart_someone_cancelled_is_asked_for_again() {
    let agent = agent(with_offered_lcu());
    agent.windows_restart.expect(Duration::from_secs(60));

    assert_eq!(
        agent.updater.restart(Duration::from_secs(300)).await,
        Ok(RestartAnswer::Started),
        "Windows has none scheduled"
    );
    assert!(agent.windows_restart.is_pending());
}

#[tokio::test]
async fn a_restart_asked_while_the_agent_starts_work_is_withdrawn() {
    let agent = agent(with_offered_lcu());
    let upgrade = agent.package_upgrades.begin();

    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy)
    );
    assert!(!agent.windows_restart.is_pending());
    drop(upgrade);
}

#[tokio::test]
async fn an_install_waits_while_a_restart_someone_else_in_the_agent_asked_for_is_coming() {
    let agent = agent(with_offered_lcu());
    agent.windows_restart.expect(Duration::from_secs(60));

    assert!(matches!(
        agent.updater.install(vec![id(LCU)], false, None).await,
        Err(UpdateError::Busy)
    ));
    assert_eq!(agent.installs_seen(), 0);
}

#[tokio::test]
async fn reading_states_holds_back_nothing_else_in_the_agent() {
    let (machine, release) = held(with_offered_lcu());
    let agent = agent(machine);
    let updater = agent.updater.clone();
    let states = tokio::spawn(async move { updater.states(vec![id(LCU)]).await });
    agent.turn_taken().await;

    assert!(!agent.installs.view().is_active());

    release.send(()).unwrap();
    states.await.unwrap().unwrap();
}

#[tokio::test]
async fn a_restart_windows_refused_changes_nothing() {
    let agent = agent(FakeMachine {
        restart_answer: Some(Err(RestartFailure::Denied)),
        ..with_offered_lcu()
    });

    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Windows(RestartFailure::Denied))
    );
    assert!(!agent.windows_restart.is_pending());
    assert!(agent
        .updater
        .install(vec![id(LCU)], false, None)
        .await
        .is_ok());
}

#[tokio::test]
async fn windows_is_not_restarted_under_work_of_the_agent() {
    let agent = agent(with_offered_lcu());

    let tool = agent.tool_ops.try_lock("mesh").unwrap().mark_busy();
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy)
    );
    drop(tool);

    let script = agent.scripts.running_for_tests();
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy)
    );
    drop(script);

    let upgrade = agent.package_upgrades.begin();
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy)
    );
    drop(upgrade);

    agent.client_update.mark();
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy)
    );
    agent.client_update.clear();

    assert!(agent.machine.restart.lock().unwrap().is_empty());
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Ok(RestartAnswer::Started)
    );
}

#[tokio::test]
async fn a_session_windows_does_not_open_is_a_windows_error() {
    let agent = agent(FakeMachine::default());
    let machine = Arc::new(NoSession);
    let updater = OsUpdater::new(
        machine,
        OsUpdateActivity::default(),
        agent.updater.signals.clone(),
        agent.updater.busy.clone(),
    );

    assert!(matches!(
        updater.states(vec![id(LCU)]).await,
        Err(UpdateError::Windows(_))
    ));
}

struct NoSession;

impl Machine for NoSession {
    fn open_session(
        &self,
    ) -> crate::platform::os_updates::windows::Reading<Box<dyn UpdateSession>> {
        Err(ReadError {
            step: "UpdateSession",
            hresult: Some(-1),
            message: "no WUA".to_string(),
        })
    }

    fn restart(&self, _grace: Duration) -> Result<RestartAnswer, RestartFailure> {
        Err(RestartFailure::Denied)
    }

    fn presence(&self) -> crate::platform::os_updates::windows::Reading<Presence> {
        Ok(Presence::Nobody)
    }

    fn signed_in(&self) -> crate::platform::os_updates::windows::Reading<usize> {
        Ok(0)
    }

    fn is_server(&self) -> crate::platform::os_updates::windows::Reading<Option<bool>> {
        Ok(Some(false))
    }
}

#[tokio::test]
async fn a_hung_install_holds_the_agent_until_its_hold_ends_and_blocks_new_steps_until_windows_answers(
) {
    let mut agent = agent(with_offered_lcu());
    let limits = &mut Arc::get_mut(&mut agent.updater).unwrap().limits;
    limits.install = Duration::from_millis(50);
    limits.install_hold = Duration::from_millis(300);
    let (release, hold) = channel();
    agent.machine.session.world().install_hold = Some(hold);

    let answer = agent.updater.install(vec![id(LCU)], false, None).await;

    assert!(matches!(answer, Err(UpdateError::StillRunning)));
    assert_eq!(agent.updater.hang(), Some(Hang::Stays));
    assert!(
        agent.installs.view().is_active(),
        "the agent restart, self-update and uninstall wait within the hold"
    );
    let installs = agent.installs.view();
    wait_until(move || !installs.is_active()).await;
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Busy),
        "no second step while Windows still works on the first"
    );
    release.send(()).unwrap();
    agent.turn_free().await;
    assert!(agent.machine.restart.lock().unwrap().is_empty());
}

#[tokio::test]
async fn an_install_is_seen_from_its_download_on_and_holds_the_agent_only_once_windows_installs() {
    let agent = agent(with_offered_lcu());
    let (release, hold) = channel();
    {
        let mut world = agent.machine.session.world();
        world.updates[0].update.is_downloaded = false;
        world.download_hold = Some(hold);
    }
    let updater = agent.updater.clone();
    let install = tokio::spawn(async move { updater.install(vec![id(LCU)], false, None).await });

    let machine = agent.machine.clone();
    wait_until(move || !machine.session.world().downloads.is_empty()).await;
    assert!(agent.installing.view().is_active());
    assert!(!agent.installs.view().is_active());

    release.send(()).unwrap();
    install.await.unwrap().unwrap();
    assert!(!agent.installing.view().is_active());
}

#[tokio::test]
async fn an_agent_suspended_meanwhile_starts_no_batch_and_restarts_nothing() {
    let mut agent = agent(with_offered_lcu());
    Arc::get_mut(&mut agent.updater).unwrap().suspended = Arc::new(|| true);

    let installed = agent.updater.install(vec![id(LCU)], false, None).await;
    assert!(matches!(installed, Err(UpdateError::Busy)));
    assert_eq!(agent.installs_seen(), 0);

    agent.machine.session.world().gate.reboot_pending = RebootPending::Yes;
    let restarted = agent
        .updater
        .restart_unattended(Duration::ZERO, || true)
        .await;
    assert_eq!(restarted, Err(RestartError::Busy));
    assert!(agent.machine.restart.lock().unwrap().is_empty());
}

#[tokio::test]
async fn the_agents_own_restart_far_ahead_is_not_taken_for_someone_elses() {
    let agent = agent(FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::ShutdownScheduled)),
        ..with_offered_lcu()
    });
    agent
        .windows_restart
        .expect(Duration::from_secs(4 * 60 * 60));

    assert_eq!(
        agent.updater.restart(Duration::from_secs(60)).await,
        Ok(RestartAnswer::AlreadyUnderway)
    );
    assert!(!agent.windows_restart.is_pending(), "still hours away");
}

#[tokio::test]
async fn a_later_batch_does_not_lengthen_the_hold() {
    let agent = agent(FakeMachine {
        session: FakeSession(Arc::new(std::sync::Mutex::new(World {
            updates: vec![
                with(offered(SSU), |f| f.update.requires_exclusive_install = true),
                offered(LCU),
            ],
            ..World::default()
        }))),
        ..FakeMachine::default()
    });
    let (first_ends, first) = channel();
    let (second_ends, second) = channel();
    agent.machine.session.world().install_hold = Some(first);
    let updater = agent.updater.clone();
    let install =
        tokio::spawn(async move { updater.install(vec![id(SSU), id(LCU)], false, None).await });

    let installs = agent.installs.view();
    wait_until(|| installs.is_active()).await;
    let held_until = agent.installs.lock().until;
    wait_until(|| agent.machine.session.world().install_hold.is_none()).await;
    agent.machine.session.world().install_hold = Some(second);
    first_ends.send(()).unwrap();
    wait_until(|| {
        let world = agent.machine.session.world();
        world.installs.len() == 1 && world.install_hold.is_none()
    })
    .await;

    assert!(held_until.is_some());
    assert_eq!(agent.installs.lock().until, held_until);
    second_ends.send(()).unwrap();
    install.await.unwrap().unwrap();
}

#[tokio::test]
async fn a_shutdown_someone_scheduled_is_not_counted_as_the_agents_restart() {
    let agent = agent(FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::ShutdownScheduled)),
        ..with_offered_lcu()
    });

    assert_eq!(
        agent.updater.restart(Duration::from_secs(60)).await,
        Ok(RestartAnswer::ShutdownScheduled)
    );
    assert!(!agent.windows_restart.is_pending());
}

#[tokio::test]
async fn a_grace_longer_than_windows_takes_is_cut_to_its_longest() {
    let agent = agent(with_offered_lcu());

    assert_eq!(
        agent.updater.restart(Duration::MAX).await,
        Ok(RestartAnswer::Started)
    );
    assert_eq!(
        *agent.machine.restart.lock().unwrap(),
        [Duration::from_secs(315_360_000)]
    );
}

#[tokio::test]
async fn a_restart_windows_fails_passes_its_code_on_and_may_be_asked_again() {
    let agent = agent(FakeMachine {
        restart_answer: Some(Err(RestartFailure::Failed { code: 1190 })),
        ..with_offered_lcu()
    });

    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Windows(RestartFailure::Failed { code: 1190 }))
    );
    assert_eq!(
        agent.updater.restart(Duration::ZERO).await,
        Err(RestartError::Windows(RestartFailure::Failed { code: 1190 }))
    );
    assert_eq!(agent.machine.restart.lock().unwrap().len(), 2);
}

#[tokio::test]
async fn an_unattended_restart_happens_only_while_nobody_is_signed_in() {
    let cases = [
        (
            Ok(Presence::Nobody),
            Ok(RestartAnswer::Started),
            "nobody signed in",
        ),
        (
            Ok(Presence::Away),
            Err(RestartError::UserSignedIn),
            "locked or disconnected: open work may wait behind the lock",
        ),
        (
            Ok(Presence::Active),
            Err(RestartError::UserSignedIn),
            "someone works",
        ),
        (unreadable(), Err(RestartError::UserSignedIn), "cannot tell"),
    ];
    for (presence, expected, case) in cases {
        let agent = agent(FakeMachine {
            presence: std::sync::Mutex::new(vec![presence]),
            ..waiting_for_a_restart()
        });

        let answer = agent
            .updater
            .restart_unattended(Duration::from_millis(30), || true)
            .await;

        assert_eq!(answer, expected, "{case}");
        let asked = expected.is_ok().then_some(Duration::ZERO);
        assert_eq!(
            agent.machine.restart.lock().unwrap().first().copied(),
            asked,
            "{case}"
        );
        assert_eq!(
            agent.windows_restart.is_pending(),
            expected.is_ok(),
            "{case}"
        );
    }
}

#[tokio::test]
async fn a_server_or_a_device_of_unknown_kind_is_never_restarted_unattended() {
    for (server, case) in [
        (Ok(Some(true)), "a server"),
        (Ok(None), "a product type Windows does not write"),
        (unreadable(), "the product type cannot be read"),
    ] {
        let agent = agent(FakeMachine {
            server: Some(server),
            ..waiting_for_a_restart()
        });

        assert_eq!(
            agent
                .updater
                .restart_unattended(Duration::ZERO, || true)
                .await,
            Err(RestartError::Server),
            "{case}"
        );
        assert!(agent.machine.restart.lock().unwrap().is_empty(), "{case}");
    }
}

#[tokio::test]
async fn a_sign_in_during_the_grace_keeps_the_session() {
    let agent = agent(FakeMachine {
        presence: std::sync::Mutex::new(vec![Ok(Presence::Nobody), Ok(Presence::Active)]),
        ..waiting_for_a_restart()
    });

    let answer = agent
        .updater
        .restart_unattended(Duration::from_millis(30), || true)
        .await;

    assert_eq!(answer, Err(RestartError::UserSignedIn));
    assert!(agent.machine.restart.lock().unwrap().is_empty());
    assert!(!agent.windows_restart.is_pending());
}

#[tokio::test]
async fn an_unattended_restart_asks_windows_whether_one_is_still_coming() {
    let coming = agent(FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::ShutdownScheduled)),
        ..waiting_for_a_restart()
    });
    coming.windows_restart.expect(Duration::from_secs(60));
    assert_eq!(
        coming
            .updater
            .restart_unattended(Duration::ZERO, || true)
            .await,
        Ok(RestartAnswer::AlreadyUnderway)
    );

    let cancelled = agent(waiting_for_a_restart());
    cancelled.windows_restart.expect(Duration::from_secs(60));
    assert_eq!(
        cancelled
            .updater
            .restart_unattended(Duration::ZERO, || true)
            .await,
        Ok(RestartAnswer::Started),
        "someone cancelled the one the agent remembers"
    );
}

#[tokio::test]
async fn a_second_restart_order_does_not_end_the_hold_of_the_first() {
    let agent = agent(FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::AlreadyUnderway)),
        ..with_offered_lcu()
    });
    agent.windows_restart.expect(Duration::from_secs(50 * 60));
    let earlier = agent.windows_restart.expected();

    assert_eq!(
        agent.updater.restart(Duration::from_secs(60)).await,
        Ok(RestartAnswer::AlreadyUnderway)
    );
    assert_eq!(agent.windows_restart.expected(), earlier);
}

#[tokio::test]
async fn a_shutdown_underway_the_agent_did_not_ask_for_holds_it_back() {
    let agent = agent(FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::AlreadyUnderway)),
        ..with_offered_lcu()
    });

    agent
        .updater
        .restart(Duration::from_secs(60))
        .await
        .unwrap();

    assert!(agent.windows_restart.is_pending());
}

#[tokio::test]
async fn windows_that_waits_for_no_restart_is_not_restarted() {
    let cases = [
        (RebootPending::No, RestartError::NotNeeded),
        (RebootPending::Unknown, RestartError::Unreadable),
    ];
    for (reboot_pending, refused) in cases {
        let machine = with_offered_lcu();
        machine.session.world().gate.reboot_pending = reboot_pending;
        let agent = agent(machine);

        assert_eq!(
            agent.updater.restart_if_needed(Duration::ZERO).await,
            Err(refused)
        );
        assert_eq!(
            agent
                .updater
                .restart_unattended(Duration::ZERO, || true)
                .await,
            Err(refused)
        );
        assert!(agent.machine.restart.lock().unwrap().is_empty());
    }
}

#[tokio::test]
async fn a_device_someone_else_manages_is_not_restarted() {
    let machine = waiting_for_a_restart();
    machine.session.world().gate.manageability = Manageability::NotManageable {
        reasons: vec![NotManageableReason::Mdm],
    };
    let agent = agent(machine);

    assert_eq!(
        agent.updater.restart_if_needed(Duration::ZERO).await,
        Err(RestartError::NotManageable)
    );
    assert!(agent.machine.restart.lock().unwrap().is_empty());
}

#[tokio::test]
async fn a_restart_refused_at_the_last_moment_is_not_asked_for() {
    let agent = agent(waiting_for_a_restart());

    assert_eq!(
        agent
            .updater
            .restart_unattended(Duration::ZERO, || false)
            .await,
        Err(RestartError::Busy)
    );
    assert!(agent.machine.restart.lock().unwrap().is_empty());
}

#[tokio::test]
async fn any_step_past_its_limit_asks_for_an_agent_restart() {
    let (machine, release) = held(with_offered_lcu());
    let mut agent = agent(machine);
    let asked = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let count = asked.clone();
    let updater = Arc::get_mut(&mut agent.updater).unwrap();
    updater.limits.states = Duration::from_millis(20);
    updater.on_hung = Arc::new(move || {
        count.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
        true
    });

    let answer = agent.updater.states(vec![id(LCU)]).await;

    assert!(matches!(answer, Err(UpdateError::StillRunning)));
    assert_eq!(agent.updater.hang(), Some(Hang::AgentRestarts));
    assert_eq!(asked.load(std::sync::atomic::Ordering::SeqCst), 1);
    release.send(()).unwrap();
}

#[tokio::test]
async fn a_hang_the_agent_does_not_restart_for_ends_when_windows_answers() {
    let (machine, release) = held(with_offered_lcu());
    let mut agent = agent(machine);
    Arc::get_mut(&mut agent.updater).unwrap().limits.states = Duration::from_millis(20);

    let answer = agent.updater.states(vec![id(LCU)]).await;

    assert!(matches!(answer, Err(UpdateError::StillRunning)));
    assert_eq!(agent.updater.hang(), Some(Hang::Stays));
    release.send(()).unwrap();
    agent.turn_free().await;
    assert_eq!(agent.updater.hang(), None);
}

#[tokio::test]
async fn a_hang_that_stays_has_the_agent_restart_once_it_may_again() {
    let (machine, release) = held(with_offered_lcu());
    let mut agent = agent(machine);
    let allowed = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let may = allowed.clone();
    let updater = Arc::get_mut(&mut agent.updater).unwrap();
    updater.limits.states = Duration::from_millis(20);
    updater.on_hung = Arc::new(move || may.load(std::sync::atomic::Ordering::SeqCst));

    let _ = agent.updater.states(vec![id(LCU)]).await;
    assert_eq!(agent.updater.hang(), Some(Hang::Stays));

    allowed.store(true, std::sync::atomic::Ordering::SeqCst);
    assert_eq!(agent.updater.hang(), Some(Hang::AgentRestarts));
    release.send(()).unwrap();
}

#[tokio::test]
async fn a_step_that_runs_after_a_hang_is_not_taken_for_it() {
    let (machine, release) = held(with_offered_lcu());
    let mut agent = agent(machine);
    Arc::get_mut(&mut agent.updater).unwrap().limits.states = Duration::from_millis(20);
    let _ = agent.updater.states(vec![id(LCU)]).await;
    release.send(()).unwrap();
    agent.turn_free().await;

    let (next_ends, next) = channel();
    agent.machine.session.world().install_hold = Some(next);
    let updater = agent.updater.clone();
    let install = tokio::spawn(async move { updater.install(vec![id(LCU)], false, None).await });
    let installs = agent.installs.view();
    wait_until(move || installs.is_active()).await;

    assert_eq!(agent.updater.hang(), None);
    next_ends.send(()).unwrap();
    install.await.unwrap().unwrap();
}
