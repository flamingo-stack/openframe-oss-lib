use std::sync::Mutex;

use super::*;
use crate::models::OsUpdateInstallMessage;
use crate::platform::os_updates::windows::{Presence, RebootPending};
use crate::services::agent_work::{AgentWork, RestartSignals, WindowsRestart};
use crate::services::execution_service::ExecutionService;
use crate::services::os_updates::update::fake::{
    id, offered, succeeded, with, FakeMachine, FakeSession, World, LCU, NET, SSU,
};
use crate::services::os_updates::update::OsUpdateActivity;
use crate::services::result_store::now_secs;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ClientUpdatePendingFlag;
use crate::utils::boot_clock;
use crate::utils::in_progress::InProgress;
use crate::utils::latch::Latch;
use OsUpdateInstallOutcome::{Installed, NotStarted, RestartPending};

#[derive(Default)]
pub(super) struct Published {
    results: Vec<(String, OsUpdateInstallOutcome, Option<String>)>,
    /// How many of the next results cannot be kept.
    refused: usize,
}

impl Published {
    pub(super) fn take(&mut self, result: &OsUpdateInstallResultMessage) -> bool {
        if self.refused > 0 {
            self.refused -= 1;
            return false;
        }
        self.results.push((
            result.identifier.clone(),
            result.outcome,
            result.error_code.clone(),
        ));
        true
    }
}

/// One run of the agent on a device; `again` is the next one, after a restart.
struct Device {
    dir: Arc<tempfile::TempDir>,
    machine: Arc<FakeMachine>,
    published: Arc<Mutex<Published>>,
    agent_restarts: Arc<Mutex<usize>>,
    worker: InstallWorker,
}

impl Device {
    fn new(machine: FakeMachine) -> Self {
        Self::run(
            Arc::new(tempfile::tempdir().unwrap()),
            machine,
            Arc::default(),
        )
    }

    fn again(self, machine: FakeMachine) -> Self {
        Self::run(self.dir, machine, self.published)
    }

    fn run(
        dir: Arc<tempfile::TempDir>,
        machine: FakeMachine,
        published: Arc<Mutex<Published>>,
    ) -> Self {
        let machine = Arc::new(machine);
        let client_update = ClientUpdatePendingFlag::default();
        let updater = OsUpdater::new(
            machine.clone(),
            OsUpdateActivity::default(),
            RestartSignals {
                client_update: client_update.view(),
                agent_restart: Latch::default().view(),
                windows_restart: WindowsRestart::default(),
                uninstall: Latch::default().view(),
            },
            AgentWork {
                busy_tools: ToolOps::default().busy_tools(),
                running_scripts: ExecutionService::new(&crate::models::FeatureFlags::default())
                    .running_scripts(),
                client_update: client_update.view(),
                package_upgrades: InProgress::default().view(),
            },
        );
        let clock = ServerClock::default();
        clock.set(Utc::now(), boot_clock::now());
        let agent_restarts = Arc::new(Mutex::new(0));
        let restarts = agent_restarts.clone();
        let worker = InstallWorker {
            queue: Arc::new(InstallQueue::load(dir.path().join("q.json"))),
            updater: Arc::new(updater),
            clock,
            results: Sink::Memory(published.clone()),
            restart_agent: Arc::new(move || *restarts.lock().unwrap() += 1),
            restart_grace: Duration::ZERO,
        };
        Self {
            dir,
            machine,
            published,
            agent_restarts,
            worker,
        }
    }

    /// Under a policy that lets the agent restart the device.
    fn accept(&self, request_id: &str, ids: &[&str], start_before: Option<DateTime<Utc>>) {
        self.accept_under(request_id, ids, start_before, Some(604_800));
    }

    fn accept_under(
        &self,
        request_id: &str,
        ids: &[&str],
        start_before: Option<DateTime<Utc>>,
        restart_deadline_seconds: Option<i64>,
    ) {
        let message = OsUpdateInstallMessage {
            request_id: request_id.into(),
            identifiers: ids.iter().map(|id| id.to_string()).collect(),
            start_before,
            restart_deadline_seconds,
        };
        self.worker.queue.accept("m", message, now_secs()).unwrap();
    }

    async fn step(&self) -> Then {
        self.worker.step().await
    }

    fn results(&self) -> Vec<(String, OsUpdateInstallOutcome, Option<String>)> {
        std::mem::take(&mut self.published.lock().unwrap().results)
    }

    fn installs(&self) -> usize {
        self.machine.session.world().installs.len()
    }

    fn restarts(&self) -> usize {
        self.machine.restart.lock().unwrap().len()
    }
}

fn world(world: World) -> FakeMachine {
    FakeMachine {
        session: FakeSession(Arc::new(Mutex::new(world))),
        ..FakeMachine::default()
    }
}

fn offers(ids: &[&str]) -> FakeMachine {
    world(World {
        updates: ids.iter().map(|id| offered(id)).collect(),
        ..World::default()
    })
}

/// The LCU installs and waits for a restart.
fn lcu_then_restart() -> World {
    let mut attempt = succeeded();
    attempt.reboot_required = true;
    World {
        updates: vec![offered(LCU)],
        results: [(id(LCU), attempt)].into(),
        ..World::default()
    }
}

/// Windows asks for a restart before it installs anything.
fn restart_first() -> World {
    let mut world = World {
        updates: vec![offered(LCU)],
        ..World::default()
    };
    world.gate.reboot_pending = RebootPending::Yes;
    world
}

fn in_an_hour() -> Option<DateTime<Utc>> {
    Some(Utc::now() + TimeDelta::hours(1))
}

fn not_started(id: &str, reason: &str) -> (String, OsUpdateInstallOutcome, Option<String>) {
    (id.into(), NotStarted, Some(reason.into()))
}

#[tokio::test]
async fn a_command_sends_one_result_per_update_and_is_then_done() {
    let device = Device::new(offers(&[LCU, NET]));
    device.accept("r-1", &[LCU, NET], in_an_hour());

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(
        device.results(),
        [(LCU.into(), Installed, None), (NET.into(), Installed, None)]
    );
    assert!(device.worker.queue.next().is_none());
    assert_eq!(device.step().await, Then::WaitForCommand);
    assert_eq!(device.restarts(), 0);
    assert_eq!(*device.agent_restarts.lock().unwrap(), 0);
}

#[tokio::test]
async fn a_result_that_cannot_be_kept_is_sent_again_before_the_command_is_done() {
    let device = Device::new(offers(&[LCU]));
    device.accept("r-1", &[LCU], in_an_hour());
    device.published.lock().unwrap().refused = 1;

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert!(device.worker.queue.next().is_some());

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.results(), [(LCU.into(), Installed, None)]);
    assert!(device.worker.queue.next().is_none());
    assert_eq!(device.installs(), 1);
}

#[tokio::test]
async fn nothing_starts_before_the_backends_time_is_known() {
    let mut device = Device::new(offers(&[LCU]));
    device.worker.clock = ServerClock::default();
    device.accept("r-1", &[LCU], in_an_hour());

    assert_eq!(device.step().await, Then::Wait(CLOCK_WAIT));
    assert_eq!(device.installs(), 0);
}

#[tokio::test]
async fn nothing_starts_past_the_window_or_on_a_wrong_clock() {
    let device = Device::new(offers(&[LCU]));
    device.accept("r-1", &[LCU], Some(Utc::now() - TimeDelta::minutes(1)));
    device.accept("r-2", &[LCU], in_an_hour());

    device.step().await;
    device
        .worker
        .clock
        .set(Utc::now() - TimeDelta::hours(2), boot_clock::now());
    device.step().await;

    assert_eq!(
        device.results(),
        [
            not_started(LCU, "WINDOW_PASSED"),
            not_started(LCU, "DEVICE_CLOCK_WRONG")
        ]
    );
    assert_eq!(device.installs(), 0);
}

#[tokio::test]
async fn the_window_stops_the_second_batch() {
    let device = Device::new(world(World {
        updates: vec![
            offered(LCU),
            with(offered(SSU), |f| f.update.requires_exclusive_install = true),
        ],
        ..World::default()
    }));
    let (release, hold) = std::sync::mpsc::channel();
    device.machine.session.world().install_hold = Some(hold);
    device.accept(
        "r-1",
        &[LCU, SSU],
        Some(Utc::now() + TimeDelta::milliseconds(700)),
    );
    let releases = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(1_200));
        release.send(()).unwrap();
    });

    device.step().await;

    releases.join().unwrap();
    assert_eq!(
        device.results(),
        [
            not_started(LCU, "WINDOW_PASSED"),
            (SSU.into(), Installed, None)
        ]
    );
    assert_eq!(device.installs(), 1);
}

#[tokio::test]
async fn a_busy_device_is_tried_again_until_the_window_ends() {
    let mut busy = World {
        updates: vec![offered(LCU)],
        ..World::default()
    };
    busy.gate.reboot_pending = RebootPending::Unknown;
    let device = Device::new(world(busy));
    device.accept(
        "r-1",
        &[LCU],
        Some(Utc::now() + TimeDelta::milliseconds(700)),
    );

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert!(device.results().is_empty());

    sleep(Duration::from_millis(800)).await;
    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.results(), [not_started(LCU, "WINDOW_PASSED")]);
}

#[tokio::test]
async fn what_windows_installed_of_a_command_that_ran_out_of_time_is_not_called_not_started() {
    let device = Device::new(world(World {
        updates: vec![with(offered(LCU), |f| f.is_installed = true), offered(NET)],
        ..World::default()
    }));
    device.accept("r-1", &[LCU, NET], Some(Utc::now() - TimeDelta::minutes(1)));
    device.worker.queue.mark_started("r-1").unwrap();

    device.step().await;

    assert_eq!(
        device.results(),
        [
            (LCU.into(), Installed, None),
            not_started(NET, "WINDOW_PASSED")
        ]
    );
}

#[tokio::test]
async fn an_update_that_waits_for_a_restart_gets_it_inside_the_window_once_nobody_is_signed_in() {
    let device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Active), Ok(Presence::Nobody)]),
        ..world(lcu_then_restart())
    });
    device.accept("r-1", &[LCU], in_an_hour());

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.results(), [(LCU.into(), RestartPending, None)]);
    assert_eq!(device.step().await, Then::Wait(RETRY), "someone works");
    assert_eq!(device.restarts(), 0);

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.restarts(), 1);

    let device = device.again(offers(&[]));
    assert_eq!(device.step().await, Then::WaitForCommand);
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn no_restart_is_made_when_the_policy_leaves_it_to_the_user_past_the_window_or_on_a_server() {
    let left_to_the_user = Device::new(world(lcu_then_restart()));
    left_to_the_user.accept_under("r-1", &[LCU], in_an_hour(), None);

    let left_to_the_user_first = Device::new(world(restart_first()));
    left_to_the_user_first.accept_under("r-1", &[LCU], in_an_hour(), None);

    let past_it = Device::new(world(lcu_then_restart()));
    past_it
        .worker
        .queue
        .set_restarts(Restarts {
            owed_until: Some(Utc::now() - TimeDelta::minutes(1)),
            last: None,
        })
        .unwrap();

    let server = Device::new(FakeMachine {
        server: Some(Ok(Some(true))),
        ..world(lcu_then_restart())
    });
    server.accept("r-1", &[LCU], in_an_hour());

    for device in [
        &left_to_the_user,
        &left_to_the_user_first,
        &past_it,
        &server,
    ] {
        assert_eq!(device.step().await, Then::Next);
        while device.step().await != Then::WaitForCommand {}
        assert_eq!(device.restarts(), 0);
    }
}

#[tokio::test]
async fn a_windows_that_never_stops_asking_for_a_restart_is_restarted_once_whatever_comes() {
    let device = Device::new(world(restart_first()));
    device.accept("r-1", &[LCU], in_an_hour());

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.restarts(), 1);
    assert!(device.results().is_empty(), "it goes on after the restart");

    let device = device.again(world(restart_first()));
    assert_eq!(device.step().await, Then::Next);
    device.accept("r-2", &[LCU], in_an_hour());
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(
        device.results(),
        [
            not_started(LCU, "RESTART_FIRST"),
            not_started(LCU, "RESTART_FIRST")
        ]
    );
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn a_restart_that_was_refused_is_not_counted() {
    let device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Away), Ok(Presence::Nobody)]),
        ..world(restart_first())
    });
    device.accept("r-1", &[LCU], in_an_hour());

    device.step().await;
    assert_eq!(device.restarts(), 0);
    device.step().await;
    assert_eq!(device.restarts(), 1);
}

#[tokio::test]
async fn a_device_its_user_restarted_is_not_restarted_again() {
    let device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Active)]),
        ..world(lcu_then_restart())
    });
    device.accept("r-1", &[LCU], in_an_hour());
    device.step().await;
    device.step().await;
    assert!(device.worker.queue.restarts().owed_until.is_some());

    let device = device.again(offers(&[]));
    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.step().await, Then::WaitForCommand);
    assert_eq!(device.restarts(), 0);
}
