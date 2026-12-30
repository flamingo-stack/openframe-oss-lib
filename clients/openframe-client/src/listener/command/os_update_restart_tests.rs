use super::*;
use crate::platform::os_updates::windows::{
    Manageability, NotManageableReason, Presence, RebootPending, RestartFailure,
};
use crate::services::os_updates::update::fake::{FakeMachine, FakeSession, World};
use crate::services::os_updates::update::updater_over;
use crate::utils::boot_clock;
use crate::utils::in_progress::InProgress;
use crate::utils::server_clock::ServerClock;
use chrono::TimeDelta;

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
        handler: OsUpdateRestartHandler::new(
            Arc::new(updater_over(machine.clone(), upgrades.view())),
            Arc::new(InstallQueue::load(dir.path().join("q.json"))),
            ServerClock::default(),
        ),
        _dir: dir,
    }
}

fn command(countdown_seconds: Option<u32>) -> OsUpdateRestartMessage {
    OsUpdateRestartMessage {
        request_id: "r-1".into(),
        mode: OsUpdateRestartMode::Force,
        countdown_seconds,
        valid_until: None,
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
            .restart("m-1", &command(countdown))
            .await;

        assert_eq!(outcome, Outcome::Done);
        assert_eq!(restarts(&machine), [Duration::from_secs(expected)]);
    }
}

#[tokio::test]
async fn a_device_that_needs_no_restart_is_left_running() {
    let machine = machine(RebootPending::No);

    let outcome = handler(&machine, &InProgress::default())
        .restart("m-1", &command(None))
        .await;

    assert_eq!(outcome, Outcome::Done);
    assert!(restarts(&machine).is_empty());
}

#[tokio::test]
async fn a_busy_agent_keeps_no_restart_windows_does_not_wait_for() {
    let machine = machine(RebootPending::No);
    let upgrades = InProgress::default();
    let _upgrade = upgrades.begin();
    let handler = handler(&machine, &upgrades);

    assert_eq!(handler.restart("m-1", &command(None)).await, Outcome::Done);

    assert_eq!(handler.queue.forced(), None);
}

#[tokio::test]
async fn a_restart_that_cannot_be_made_now_is_left_to_the_worker() {
    let busy = machine(RebootPending::Yes);
    let upgrades = InProgress::default();
    let _upgrade = upgrades.begin();
    let unreadable = machine(RebootPending::Unknown);

    for (machine, upgrades) in [(busy, upgrades), (unreadable, InProgress::default())] {
        let handler = handler(&machine, &upgrades);

        let outcome = handler.restart("m-1", &command(Some(300))).await;

        assert_eq!(outcome, Outcome::Done);
        assert!(restarts(&machine).is_empty());
        let waits = handler.queue.forced().unwrap();
        assert_eq!(
            (waits.request_id.as_str(), waits.countdown_seconds),
            ("r-1", 300)
        );
    }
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
async fn the_user_is_asked_again_unless_windows_restarts() {
    for answer in [RestartAnswer::ShutdownScheduled, RestartAnswer::Started] {
        asked_again_after(answer).await;
    }
}

async fn asked_again_after(answer: RestartAnswer) {
    let machine = Arc::new(FakeMachine {
        restart_answer: Some(Ok(answer)),
        ..server(RebootPending::Yes)
    });
    let handler = handler(&machine, &InProgress::default());
    let owed = Prompt {
        machine_id: "m".into(),
        request_id: "r-1".into(),
        event_id: None,
        sent: false,
        seen_at: None,
    };
    let shown = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed.clone()
    };
    handler.queue.set_prompt(Some(shown)).unwrap();

    handler.restart("m-1", &command(None)).await;

    assert_eq!(handler.queue.prompt(), Some(owed), "{answer:?}");
    assert_eq!(
        handler.updater.restart_coming(),
        answer == RestartAnswer::Started,
        "nobody is asked while it comes"
    );
}

#[tokio::test]
async fn a_forced_restart_past_its_limit_is_not_made_now_or_later() {
    let machine = machine(RebootPending::Yes);
    let late = handler(&machine, &InProgress::default());
    let busy = InProgress::default();
    let _upgrade = busy.begin();
    let kept = handler(&machine, &busy);
    let until = |seconds| OsUpdateRestartMessage {
        valid_until: Some(Utc::now() + TimeDelta::seconds(seconds)),
        ..command(Some(300))
    };

    let outcome = late.restart("m-1", &until(-1)).await;
    kept.restart("m-1", &until(600)).await;

    assert!(matches!(outcome, Outcome::Failed(_)));
    assert!(restarts(&machine).is_empty());
    assert!(kept
        .queue
        .forced()
        .is_some_and(|forced| forced.valid_until.is_some()));

    let behind = handler(&machine, &InProgress::default());
    let clock = ServerClock::default();
    clock.set(Utc::now() + TimeDelta::hours(1), boot_clock::now());
    let behind = OsUpdateRestartHandler {
        clock,
        ..behind.handler.clone()
    };
    let outcome = behind.restart("m-1", &until(600)).await;
    assert!(
        matches!(outcome, Outcome::Failed(_)),
        "past the backend's limit, with the device clock an hour behind"
    );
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
    for machine in [managed_by_someone_else, shut_down_by_someone_else, denied] {
        let outcome = handler(&Arc::new(machine), &InProgress::default())
            .restart("m-1", &command(None))
            .await;

        assert!(matches!(outcome, Outcome::Failed(_)));
    }
}

#[test]
fn the_command_comes_on_the_backends_subject() {
    assert_eq!(
        OsUpdateRestartHandler::subject("m-1"),
        "machine.m-1.os-update-restart"
    );
}
