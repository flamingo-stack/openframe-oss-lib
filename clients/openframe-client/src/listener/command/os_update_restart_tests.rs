use super::*;
use crate::platform::os_updates::windows::{
    Manageability, NotManageableReason, Presence, RebootPending, RestartFailure,
};
use crate::services::os_updates::update::fake::{FakeMachine, FakeSession, World};
use crate::services::os_updates::update::updater_over;
use crate::utils::in_progress::InProgress;

const FAST: BusyWait = BusyWait {
    limit: Duration::from_millis(400),
    poll: Duration::from_millis(20),
};

fn machine(reboot_pending: RebootPending) -> Arc<FakeMachine> {
    Arc::new(server(reboot_pending))
}

/// A server someone works on.
fn server(reboot_pending: RebootPending) -> FakeMachine {
    let mut world = World::default();
    world.gate.reboot_pending = reboot_pending;
    FakeMachine {
        session: FakeSession(Arc::new(std::sync::Mutex::new(world))),
        presence: std::sync::Mutex::new(vec![Ok(Presence::Active)]),
        server: Some(Ok(Some(true))),
        ..FakeMachine::default()
    }
}

/// A handler whose queue file goes with it.
struct Handler {
    handler: OsUpdateRestartHandler,
    _dir: tempfile::TempDir,
}

impl std::ops::Deref for Handler {
    type Target = OsUpdateRestartHandler;

    fn deref(&self) -> &OsUpdateRestartHandler {
        &self.handler
    }
}

fn handler(machine: &Arc<FakeMachine>, upgrades: &InProgress) -> Handler {
    let dir = tempfile::tempdir().unwrap();
    Handler {
        handler: OsUpdateRestartHandler {
            updater: Arc::new(updater_over(machine.clone(), upgrades.view())),
            queue: Arc::new(InstallQueue::load(dir.path().join("q.json"))),
            busy: FAST,
        },
        _dir: dir,
    }
}

fn command(countdown_seconds: Option<u32>) -> OsUpdateRestartMessage {
    OsUpdateRestartMessage {
        request_id: "r-1".into(),
        mode: OsUpdateRestartMode::Force,
        countdown_seconds,
    }
}

fn restarts(machine: &FakeMachine) -> Vec<Duration> {
    machine.restart.lock().unwrap().clone()
}

#[tokio::test]
async fn a_forced_restart_comes_after_its_countdown_whoever_is_signed_in_and_on_a_server() {
    for (countdown, expected) in [(Some(300), 300), (Some(5), 60), (None, 60)] {
        let machine = machine(RebootPending::Yes);

        let outcome = handler(&machine, &InProgress::default())
            .restart(&command(countdown))
            .await;

        assert_eq!(outcome, Outcome::Done);
        assert_eq!(restarts(&machine), [Duration::from_secs(expected)]);
    }
}

#[tokio::test]
async fn a_device_that_needs_no_restart_is_left_running() {
    let machine = machine(RebootPending::No);

    let outcome = handler(&machine, &InProgress::default())
        .restart(&command(None))
        .await;

    assert_eq!(outcome, Outcome::Done);
    assert!(restarts(&machine).is_empty());
}

#[tokio::test]
async fn a_restart_waits_for_work_it_would_cut_off_and_then_gives_up() {
    let busy = machine(RebootPending::Yes);
    let upgrades = InProgress::default();
    let upgrade = upgrades.begin();
    let restart = handler(&busy, &upgrades);

    let given_up = restart.restart(&command(None)).await;
    assert!(matches!(given_up, Outcome::Failed(_)));
    assert!(restarts(&busy).is_empty());

    let ends = tokio::spawn(async move {
        sleep(Duration::from_millis(100)).await;
        drop(upgrade);
    });
    assert_eq!(restart.restart(&command(None)).await, Outcome::Done);
    ends.await.unwrap();
    assert_eq!(restarts(&busy).len(), 1);
}

fn delivery() -> DeliveryRef {
    DeliveryRef {
        delivery_type: "OS_UPDATE_RESTART".into(),
        target_id: "r-1".into(),
        dispatch_id: "d-1".into(),
        sequence: None,
    }
}

#[tokio::test]
async fn only_the_forced_mode_restarts_the_device() {
    for mode in [OsUpdateRestartMode::Force, OsUpdateRestartMode::Unknown] {
        let machine = machine(RebootPending::Yes);
        let forced = mode == OsUpdateRestartMode::Force && cfg!(target_os = "windows");
        let command = OsUpdateRestartMessage {
            mode,
            ..command(None)
        };

        let outcome = handler(&machine, &InProgress::default())
            .run("m", &delivery(), command, ())
            .await;

        assert_eq!(outcome == Outcome::Done, forced);
        assert_eq!(restarts(&machine).len(), usize::from(forced));
    }
}

#[tokio::test]
async fn ask_owes_the_prompt_again_and_restarts_nothing() {
    let machine = machine(RebootPending::Yes);
    let handler = handler(&machine, &InProgress::default());
    let command = OsUpdateRestartMessage {
        mode: OsUpdateRestartMode::Ask,
        ..command(None)
    };

    let outcome = handler.run("m", &delivery(), command, ()).await;

    if cfg!(target_os = "windows") {
        assert_eq!(outcome, Outcome::Done);
        assert_eq!(
            handler.queue.prompt(),
            Some(Prompt {
                machine_id: "m".into(),
                request_id: "r-1".into(),
                event_id: None,
                sent: false,
                seen_at: None,
            })
        );
    } else {
        assert!(matches!(outcome, Outcome::NotSupported(_)));
    }
    assert!(restarts(&machine).is_empty());
}

#[tokio::test]
async fn a_restart_that_is_refused_fails_its_delivery() {
    let managed_by_someone_else = server(RebootPending::Yes);
    managed_by_someone_else.session.world().gate.manageability = Manageability::NotManageable {
        reasons: vec![NotManageableReason::Mdm],
    };
    let shut_down_by_someone_else = FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::ShutdownScheduled)),
        ..server(RebootPending::Yes)
    };
    let denied = FakeMachine {
        restart_answer: Some(Err(RestartFailure::Denied)),
        ..server(RebootPending::Yes)
    };
    for machine in [
        managed_by_someone_else,
        shut_down_by_someone_else,
        denied,
        server(RebootPending::Unknown),
    ] {
        let outcome = handler(&Arc::new(machine), &InProgress::default())
            .restart(&command(None))
            .await;

        assert!(matches!(outcome, Outcome::Failed(_)));
    }
}

#[tokio::test]
async fn a_wait_that_ran_out_does_not_end_in_a_restart() {
    let busy = machine(RebootPending::Yes);
    let upgrades = InProgress::default();
    let upgrade = upgrades.begin();
    let mut restart = handler(&busy, &upgrades);
    restart.handler.busy = BusyWait {
        limit: Duration::from_millis(50),
        poll: Duration::from_millis(300),
    };
    let ends = tokio::spawn(async move {
        sleep(Duration::from_millis(100)).await;
        drop(upgrade);
    });

    let outcome = restart.restart(&command(None)).await;

    ends.await.unwrap();
    assert!(matches!(outcome, Outcome::Failed(_)));
    assert!(restarts(&busy).is_empty());
}

#[test]
fn the_command_comes_on_the_backends_subject() {
    assert_eq!(
        OsUpdateRestartHandler::subject("m-1"),
        "machine.m-1.os-update-restart"
    );
}
