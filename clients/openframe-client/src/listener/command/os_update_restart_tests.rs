use super::*;
use crate::platform::os_updates::windows::{Presence, RebootPending};
use crate::services::os_updates::update::fake::{FakeMachine, FakeSession, World};
use crate::services::os_updates::update::updater_over;
use crate::utils::in_progress::InProgress;

const FAST: BusyWait = BusyWait {
    limit: Duration::from_millis(400),
    poll: Duration::from_millis(20),
};

/// A server someone works on.
fn machine(reboot_pending: RebootPending) -> Arc<FakeMachine> {
    let mut world = World::default();
    world.gate.reboot_pending = reboot_pending;
    Arc::new(FakeMachine {
        session: FakeSession(Arc::new(std::sync::Mutex::new(world))),
        presence: std::sync::Mutex::new(vec![Ok(Presence::Active)]),
        server: Some(Ok(Some(true))),
        ..FakeMachine::default()
    })
}

fn handler(machine: &Arc<FakeMachine>, upgrades: &InProgress) -> OsUpdateRestartHandler {
    OsUpdateRestartHandler {
        updater: Arc::new(updater_over(machine.clone(), upgrades.view())),
        busy: FAST,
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

#[tokio::test]
async fn a_prompt_this_agent_cannot_show_restarts_nothing() {
    let machine = machine(RebootPending::Yes);
    let delivery = DeliveryRef {
        delivery_type: "OS_UPDATE_RESTART".into(),
        target_id: "r-1".into(),
        dispatch_id: "d-1".into(),
        sequence: None,
    };
    for mode in [OsUpdateRestartMode::Ask, OsUpdateRestartMode::Unknown] {
        let command = OsUpdateRestartMessage {
            mode,
            ..command(None)
        };

        let outcome = handler(&machine, &InProgress::default())
            .run("m", &delivery, command, ())
            .await;

        assert!(matches!(outcome, Outcome::NotSupported(_)));
    }
    assert!(restarts(&machine).is_empty());
}

#[test]
fn the_command_comes_on_the_backends_subject() {
    assert_eq!(
        OsUpdateRestartHandler::subject("m-1"),
        "machine.m-1.os-update-restart"
    );
}
