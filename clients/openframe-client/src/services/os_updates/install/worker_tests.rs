use std::sync::mpsc::{channel, Sender};
use std::sync::Mutex;

use super::*;
use crate::models::OsUpdateInstallMessage;
use crate::platform::os_updates::windows::{
    Manageability, NotManageableReason, Presence, RebootPending, RestartFailure,
};
use crate::services::agent_work::{AgentWork, RestartSignals, WindowsRestart};
use crate::services::execution_service::ExecutionService;
use crate::services::os_updates::update::fake::{
    error, id, offered, succeeded, with, FakeMachine, FakeSession, World, LCU, NET, SSU,
};
use crate::services::os_updates::update::{updater_over, OsUpdateActivity};
use crate::services::result_store::now_secs;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ClientUpdatePendingFlag;
use crate::utils::boot_clock;
use crate::utils::in_progress::InProgress;
use crate::utils::latch::Latch;
use tokio::time::timeout;
use OsUpdateInstallOutcome::{Installed, RestartPending};

const BOUND: Duration = Duration::from_secs(60);

#[derive(Default)]
pub(super) struct Published {
    results: Vec<(String, OsUpdateInstallOutcome, Option<String>)>,
    /// How many results are kept before the ones that cannot be.
    kept_first: usize,
    /// How many of the next results cannot be kept.
    refused: usize,
    /// What the backend got, through the outbox.
    prompts: Vec<OsUpdateRestartStatusMessage>,
    /// How many of the next prompts cannot be kept.
    prompts_refused: usize,
    /// What only a chat got.
    shown: Vec<OsUpdateRestartStatusMessage>,
    /// How many of the next messages for a chat do not leave.
    shown_refused: usize,
    /// No connection to the backend.
    pub(super) offline: bool,
}

impl Published {
    pub(super) fn take(&mut self, result: &OsUpdateInstallResultMessage) -> bool {
        if self.kept_first > 0 {
            self.kept_first -= 1;
        } else if self.refused > 0 {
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

    pub(super) fn take_asked(&mut self, asked: &OsUpdateRestartStatusMessage) -> bool {
        if self.prompts_refused > 0 {
            self.prompts_refused -= 1;
            return false;
        }
        self.prompts.push(asked.clone());
        true
    }

    pub(super) fn take_shown(&mut self, asked: &OsUpdateRestartStatusMessage) -> bool {
        if self.shown_refused > 0 {
            self.shown_refused -= 1;
            return false;
        }
        self.shown.push(asked.clone());
        true
    }
}

/// One run of the agent on a device; `again` is the next one, after a restart.
struct Device {
    dir: Arc<tempfile::TempDir>,
    machine: Arc<FakeMachine>,
    published: Arc<Mutex<Published>>,
    agent_restarts: Arc<Mutex<usize>>,
    chats_started: Arc<Mutex<usize>>,
    worker: InstallWorker,
}

impl Device {
    fn new(machine: FakeMachine) -> Self {
        Self::run(
            Arc::new(tempfile::tempdir().unwrap()),
            machine,
            Arc::default(),
            BOUND,
        )
    }

    /// Its Windows does not answer until the sender speaks.
    fn hung(dir: Arc<tempfile::TempDir>, machine: FakeMachine) -> (Self, Sender<()>) {
        let (release, hold) = channel();
        let machine = FakeMachine {
            hold: Mutex::new(Some(hold)),
            ..machine
        };
        (
            Self::run(dir, machine, Arc::default(), Duration::from_millis(50)),
            release,
        )
    }

    fn again(self, machine: FakeMachine) -> Self {
        Self::run(self.dir, machine, self.published, BOUND)
    }

    fn run(
        dir: Arc<tempfile::TempDir>,
        machine: FakeMachine,
        published: Arc<Mutex<Published>>,
        step_limit: Duration,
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
        let agent_restarts = Arc::new(Mutex::new(0));
        let restarts = agent_restarts.clone();
        let queue = Arc::new(InstallQueue::load(dir.path().join("q.json")));
        let updater = updater
            .with_limit(step_limit)
            .on_hung(on_hung(queue.clone(), move || {
                *restarts.lock().unwrap() += 1
            }));
        let clock = ServerClock::default();
        clock.set(Utc::now(), boot_clock::now());
        let chats_started = Arc::new(Mutex::new(0));
        let chats = chats_started.clone();
        let worker = InstallWorker {
            queue,
            updater: Arc::new(updater),
            clock,
            results: Sink::Memory(published.clone()),
            unsent: Arc::default(),
            unread: Arc::default(),
            prompt_checked: Arc::default(),
            prompt_confirmed: Arc::default(),
            report: Arc::default(),
            restart_grace: Duration::ZERO,
            uptime: || 30 * 24 * 60 * 60,
            wake_chat: Arc::new(move || *chats.lock().unwrap() += 1),
            chat_start: Duration::ZERO,
        };
        Self {
            dir,
            machine,
            published,
            agent_restarts,
            chats_started,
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

/// A window that ends within the test, and only after a slow machine made its first step.
fn soon() -> DateTime<Utc> {
    Utc::now() + TimeDelta::seconds(3)
}

/// How long until `bound` has passed for every clock the worker reads.
fn past(bound: DateTime<Utc>) -> Duration {
    (bound - Utc::now()).to_std().unwrap_or_default() + Duration::from_millis(200)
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
    assert_eq!(device.step().await, Then::Wait(HANG_CHECK));
    assert_eq!(device.restarts(), 0);
    assert_eq!(*device.agent_restarts.lock().unwrap(), 0);
}

#[tokio::test]
async fn the_report_goes_out_once_an_update_is_in_and_only_then() {
    for (machine, woken) in [
        (world(lcu_then_restart()), true),
        (offers(&[LCU]), true),
        (offers(&[]), false),
    ] {
        let device = Device::new(machine);
        device.accept_under("r-1", &[LCU], in_an_hour(), None);

        assert_eq!(device.step().await, Then::Next);

        let report = timeout(Duration::from_millis(50), device.worker.report.notified()).await;
        assert_eq!(report.is_ok(), woken, "{:?}", device.results());
    }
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
    let bound = soon();
    device.accept("r-1", &[LCU, SSU], Some(bound));
    let releases = std::thread::spawn(move || {
        std::thread::sleep(past(bound));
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
    let bound = Utc::now() + TimeDelta::minutes(10);
    device.accept("r-1", &[LCU], Some(bound));

    assert_eq!(
        device.step().await,
        Then::Wait(UNREAD_RETRY),
        "busy for a moment"
    );
    assert_eq!(device.step().await, Then::Wait(RETRY), "busy for longer");
    assert!(device.results().is_empty());

    device
        .worker
        .clock
        .set(bound + TimeDelta::seconds(1), boot_clock::now());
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
    let device = Device::new(someone_at(world(lcu_then_restart())));
    device.accept("r-1", &[LCU], in_an_hour());

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.results(), [(LCU.into(), RestartPending, None)]);
    assert_eq!(
        device.step().await,
        Then::Next,
        "someone works: asked instead"
    );
    assert_eq!(device.restarts(), 0);

    device.at_device(Presence::Nobody);
    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.restarts(), 1);

    let device = device.again(offers(&[]));
    assert_eq!(
        device.step().await,
        Then::Next,
        "the prompt is owed no more"
    );
    assert_eq!(device.step().await, Then::Wait(HANG_CHECK));
    assert_eq!(device.restarts(), 0);
    assert!(device.worker.queue.prompt().is_none());
}

#[tokio::test]
async fn no_restart_is_made_when_the_policy_leaves_it_to_the_user_past_the_window_or_on_a_server() {
    let left_to_the_user = Device::new(world(lcu_then_restart()));
    left_to_the_user.accept_under("r-1", &[LCU], in_an_hour(), None);

    let left_to_the_user_first = Device::new(world(restart_first()));
    left_to_the_user_first.accept_under("r-1", &[LCU], in_an_hour(), None);

    let past_it = Device::new(world(restart_first()));
    past_it
        .worker
        .queue
        .set_restarts(Restarts {
            owed_until: Some(Utc::now() - TimeDelta::minutes(1)),
            last: None,
            ..Restarts::default()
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
        while device.step().await == Then::Next {}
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

/// A day after the agent's `made` restarts in a row.
fn after_restarts(made: u32) -> Restarts {
    Restarts {
        owed_until: None,
        last: Some(Utc::now() - TimeDelta::hours(25)),
        in_a_row: made,
    }
}

#[tokio::test]
async fn a_windows_that_asks_for_a_restart_after_three_is_left_to_its_user() {
    let mut device = Device::new(world(restart_first()));
    for made in 0..3 {
        let queue = &device.worker.queue;
        queue.set_restarts(after_restarts(made)).unwrap();
        device.accept(&format!("r-{made}"), &[LCU], in_an_hour());
        assert_eq!(device.step().await, Then::Wait(RETRY));
        assert_eq!(device.restarts(), 1);
        assert_eq!(device.worker.queue.restarts().in_a_row, made + 1);
        device = device.again(world(restart_first()));
        while device.step().await == Then::Next {}
        device.results();
    }

    let queue = &device.worker.queue;
    queue.set_restarts(after_restarts(3)).unwrap();
    device.accept("r-4", &[LCU], in_an_hour());
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.results(), [not_started(LCU, "RESTART_FIRST")]);
    assert_eq!(device.restarts(), 0);
    let left = device.worker.queue.restarts();
    assert_eq!((left.owed_until, left.in_a_row), (None, 3));
    assert!(device.worker.queue.prompt().is_some(), "its user is asked");
}

#[tokio::test]
async fn an_install_windows_begins_starts_the_count_of_restarts_again() {
    let device = Device::new(world(lcu_then_restart()));
    device.worker.queue.set_restarts(after_restarts(3)).unwrap();
    device.accept("r-1", &[LCU], in_an_hour());

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.worker.queue.restarts().in_a_row, 0);

    while device.step().await == Then::Next {}
    assert_eq!(device.restarts(), 1);
    assert_eq!(device.worker.queue.restarts().in_a_row, 1);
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
    assert_eq!(
        device.step().await,
        Then::Next,
        "the prompt is owed no more"
    );
    assert_eq!(device.step().await, Then::Wait(HANG_CHECK));
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn a_command_windows_may_have_started_is_marked_as_one() {
    let mut busy = World {
        updates: vec![offered(LCU)],
        ..World::default()
    };
    busy.gate.reboot_pending = RebootPending::Unknown;
    let device = Device::new(world(busy));
    device.accept("r-1", &[LCU], in_an_hour());

    device.step().await;

    let device = device.again(offers(&[]));
    assert!(device.worker.queue.next().unwrap().started);
}

#[tokio::test]
async fn a_result_that_could_not_be_kept_is_sent_again_without_asking_windows() {
    let device = Device::new(offers(&[LCU]));
    device.accept("r-1", &[LCU], in_an_hour());
    device.published.lock().unwrap().refused = 1;
    assert_eq!(device.step().await, Then::Wait(RETRY));
    let searches = device.machine.session.world().searches.len();

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.results(), [(LCU.into(), Installed, None)]);
    assert_eq!(device.machine.session.world().searches.len(), searches);
}

#[tokio::test]
async fn an_update_installed_before_someone_else_took_the_device_is_not_called_failed() {
    let mut managed = World {
        updates: vec![with(offered(LCU), |f| f.is_installed = true), offered(NET)],
        ..World::default()
    };
    managed.gate.manageability = Manageability::NotManageable {
        reasons: vec![NotManageableReason::Mdm],
    };
    let device = Device::new(world(managed));
    device.accept("r-1", &[LCU, NET], in_an_hour());
    device.worker.queue.mark_started("r-1").unwrap();

    device.step().await;

    assert_eq!(
        device.results(),
        [
            (LCU.into(), Installed, None),
            (
                NET.into(),
                OsUpdateInstallOutcome::Failed,
                Some("NOT_MANAGEABLE".into())
            )
        ]
    );
}

#[tokio::test]
async fn a_restart_owed_only_until_soon_after_another_is_dropped() {
    let device = Device::new(world(lcu_then_restart()));
    device
        .worker
        .queue
        .set_restarts(Restarts {
            owed_until: in_an_hour(),
            last: Some(Utc::now() - TimeDelta::hours(23)),
            ..Restarts::default()
        })
        .unwrap();

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.step().await, Then::Wait(HANG_CHECK));
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn a_sign_in_during_the_grace_leaves_the_restart_owed() {
    let mut device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Nobody), Ok(Presence::Active)]),
        ..world(restart_first())
    });
    device.worker.restart_grace = Duration::from_millis(400);
    let until = in_an_hour();
    device
        .worker
        .queue
        .set_restarts(Restarts {
            owed_until: until,
            last: None,
            ..Restarts::default()
        })
        .unwrap();

    let during_the_grace = async {
        sleep(Duration::from_millis(200)).await;
        device.worker.queue.restarts().last
    };
    let (then, last) = tokio::join!(device.step(), during_the_grace);
    assert_eq!(then, Then::Wait(RETRY));
    assert_eq!(
        last, None,
        "written down only right before Windows is asked"
    );

    assert_eq!(device.restarts(), 0);
    let left = device.worker.queue.restarts();
    assert_eq!((left.owed_until, left.last), (until, None));
}

#[tokio::test]
async fn a_device_that_waits_for_a_restart_and_cannot_have_one_now_is_answered_at_once() {
    let device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Active)]),
        ..world(restart_first())
    });
    device.accept("r-1", &[LCU], in_an_hour());

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.results(), [not_started(LCU, "RESTART_FIRST")]);

    let reads = device.machine.session.world().gate_reads.len();
    assert_eq!(device.step().await, Then::Next, "the user is asked instead");
    assert_eq!(
        device.machine.session.world().gate_reads.len(),
        reads + 1,
        "who is signed in is read first: only the prompt reads Windows"
    );
    assert_eq!(device.asked().len(), 1);
}

impl Device {
    /// What the backend got.
    fn asked(&self) -> Vec<OsUpdateRestartStatusMessage> {
        std::mem::take(&mut self.published.lock().unwrap().prompts)
    }

    /// What only a chat got.
    fn shown(&self) -> Vec<OsUpdateRestartStatusMessage> {
        std::mem::take(&mut self.published.lock().unwrap().shown)
    }

    fn chats_started(&self) -> usize {
        *self.chats_started.lock().unwrap()
    }

    /// Who is at the device from now on.
    fn at_device(&self, presence: Presence) {
        *self.machine.presence.lock().unwrap() = vec![Ok(presence)];
    }
}

fn someone_at(machine: FakeMachine) -> FakeMachine {
    FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Active)]),
        ..machine
    }
}

fn owed(request_id: &str) -> Prompt {
    Prompt {
        machine_id: "m".into(),
        request_id: request_id.into(),
        event_id: None,
        sent: false,
        seen_at: None,
    }
}

#[tokio::test]
async fn a_user_at_work_is_asked_once_and_the_chat_is_started() {
    let device = Device::new(someone_at(world(lcu_then_restart())));
    device.accept_under("r-1", &[LCU], in_an_hour(), None);

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.step().await, Then::Next);

    let asked = device.asked();
    assert_eq!(asked.len(), 1, "the backend gets one ASKED");
    assert_eq!(
        (
            asked[0].request_id.as_str(),
            asked[0].state,
            asked[0].restart_now
        ),
        ("r-1", OsUpdateRestartState::Asked, Some(true))
    );
    assert!(
        device.shown().is_empty(),
        "sent once the chat started: no copy in the stream"
    );
    assert_eq!(device.chats_started(), 1);
    assert_eq!(
        device.step().await,
        Then::Wait(RETRY),
        "asking again is the backend's"
    );
    assert!(device.asked().is_empty());
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn a_user_at_work_offline_is_asked_once_after_the_connection_is_back() {
    let sent = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        ..owed("r-1")
    };
    for (prompt, asked, shown) in [(owed("r-1"), 1, 0), (sent, 0, 1)] {
        let device = Device::new(someone_at(world(restart_first())));
        device.worker.queue.set_prompt(Some(prompt)).unwrap();
        device.published.lock().unwrap().offline = true;

        for _ in 0..3 {
            assert_eq!(device.step().await, Then::Wait(RETRY));
        }
        assert_eq!(device.chats_started(), 0);

        device.published.lock().unwrap().offline = false;
        assert_eq!(device.step().await, Then::Next);
        assert_eq!(device.step().await, Then::Wait(RETRY));
        assert_eq!(device.asked().len(), asked);
        assert_eq!(device.shown().len(), shown);
        assert_eq!(device.chats_started(), 1);
    }
}

#[tokio::test]
async fn offline_with_nobody_at_work_the_ask_is_kept_so_that_the_deadline_starts() {
    let device = Device::new(world(restart_first()));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    device.published.lock().unwrap().offline = true;

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.asked().len(), 1);
    assert!(device.worker.queue.prompt().unwrap().seen_at.is_none());
}

#[tokio::test]
async fn a_connection_lost_while_the_chat_starts_leaves_the_prompt_to_be_shown() {
    let mut device = Device::new(someone_at(world(restart_first())));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    let published = device.published.clone();
    device.worker.wake_chat = Arc::new(move || published.lock().unwrap().offline = true);

    assert_eq!(device.step().await, Then::Wait(RETRY));

    let prompt = device.worker.queue.prompt().unwrap();
    assert!(!prompt.sent && prompt.seen_at.is_none());
    assert!(device.asked().is_empty());
}

#[tokio::test]
async fn a_prompt_for_a_restart_already_made_does_not_stand_for_the_next_one() {
    let over = Prompt {
        event_id: Some("e-0".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-0")
    };
    let device = Device::new(someone_at(world(lcu_then_restart())));
    device.worker.queue.set_prompt(Some(over)).unwrap();
    device.machine.session.world().gate.reboot_pending = RebootPending::Unknown;
    assert_eq!(device.step().await, Then::Wait(RETRY), "just started");
    assert!(device.worker.queue.prompt().is_some());
    device.machine.session.world().gate.reboot_pending = RebootPending::No;
    device.accept_under("r-1", &[LCU], in_an_hour(), None);
    device.published.lock().unwrap().refused = 1;
    assert_eq!(
        device.step().await,
        Then::Wait(RETRY),
        "installed, not answered"
    );

    let mut installed = lcu_then_restart();
    installed.gate.reboot_pending = RebootPending::Yes;
    installed.updates = vec![with(offered(LCU), |f| f.update.reboot_required = true)];
    let device = device.again(someone_at(world(installed)));
    while device.worker.queue.next().is_some() {
        device.step().await;
    }
    assert_eq!(device.worker.queue.prompt(), Some(owed("r-1")));
    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.asked()[0].request_id, "r-1");
}

#[tokio::test]
async fn a_server_is_asked_without_restart_now_and_so_is_a_device_of_unknown_kind() {
    for server in [Ok(Some(true)), Ok(None), Err(error(-1))] {
        let device = Device::new(FakeMachine {
            server: Some(server),
            ..someone_at(world(restart_first()))
        });
        device.accept("r-1", &[LCU], in_an_hour());

        assert_eq!(device.step().await, Then::Next);
        assert_eq!(device.step().await, Then::Next);

        assert_eq!(device.asked()[0].restart_now, Some(false));
    }
}

#[tokio::test]
async fn a_prompt_sent_while_nobody_works_is_shown_once_someone_does() {
    let device = Device::new(world(lcu_then_restart()));
    device.accept_under("r-1", &[LCU], in_an_hour(), None);
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.step().await, Then::Next);
    let asked = device.asked();
    assert_eq!(asked.len(), 1, "sent at once: the policy's deadline runs");
    assert_eq!(device.chats_started(), 0);
    assert_eq!(device.step().await, Then::Wait(RETRY), "nobody yet");
    device.at_device(Presence::Away);
    assert_eq!(
        device.step().await,
        Then::Wait(RETRY),
        "locked: nobody sees it"
    );
    assert!(device.shown().is_empty());

    device.at_device(Presence::Active);
    assert_eq!(device.step().await, Then::Next);
    let shown: Vec<String> = device
        .shown()
        .into_iter()
        .map(|shown| shown.event_id)
        .collect();
    assert_eq!(shown, [asked[0].event_id.clone()], "one copy, for the chat");
    assert_eq!(device.chats_started(), 1);
    assert!(device.asked().is_empty(), "the backend has it");
}

#[tokio::test]
async fn while_a_restart_is_owed_it_is_tried_every_retry_after_the_user_was_asked() {
    let device = Device::new(someone_at(world(lcu_then_restart())));
    device.accept("r-1", &[LCU], in_an_hour());
    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.step().await, Then::Next, "asked");
    assert_eq!(device.chats_started(), 1);

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.restarts(), 0);
    device.at_device(Presence::Nobody);
    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(
        device.restarts(),
        1,
        "made once the user signed out, inside the window"
    );
}

#[tokio::test]
async fn an_ask_from_the_backend_while_the_agent_asks_is_kept() {
    let mut device = Device::new(someone_at(world(restart_first())));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    let queue = device.worker.queue.clone();
    let asked_once = std::sync::Once::new();
    device.worker.wake_chat = Arc::new(move || {
        asked_once.call_once(|| queue.set_prompt(Some(owed("r-ask"))).unwrap());
    });

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.worker.queue.prompt(), Some(owed("r-ask")));
    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.asked().last().unwrap().request_id, "r-ask");
}

#[tokio::test]
async fn a_prompt_that_cannot_be_sent_is_tried_again_after_retry_not_at_once() {
    let device = Device::new(someone_at(world(restart_first())));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    // The handler's write woke the worker; this step is that wake.
    timeout(Duration::from_secs(1), device.worker.queue.changed())
        .await
        .unwrap();
    device.published.lock().unwrap().prompts_refused = 1;

    assert_eq!(device.step().await, Then::Wait(RETRY));

    assert!(
        timeout(Duration::from_millis(100), device.worker.queue.changed())
            .await
            .is_err(),
        "the worker's own writes wake nothing"
    );
}

#[tokio::test]
async fn a_prompt_shown_long_ago_and_still_owed_is_asked_again() {
    let device = Device::new(someone_at(world(restart_first())));
    let long_ago = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        seen_at: Some(Utc::now() - TimeDelta::days(4)),
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(long_ago)).unwrap();

    assert_eq!(device.step().await, Then::Next);

    let asked = device.asked();
    assert_eq!(asked.len(), 1);
    assert_ne!(asked[0].event_id, "e-1");
    assert_eq!(device.chats_started(), 1);
}

#[tokio::test]
async fn a_prompt_from_before_windows_started_and_still_owed_is_asked_again() {
    let mut device = Device::new(someone_at(world(restart_first())));
    let shown = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        seen_at: Some(Utc::now() - TimeDelta::hours(1)),
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(shown)).unwrap();
    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert!(device.asked().is_empty(), "Windows has run all along");

    device.worker.uptime = || 10 * 60;
    assert_eq!(device.step().await, Then::Next);

    let asked = device.asked();
    assert_eq!(asked.len(), 1);
    assert_ne!(asked[0].event_id, "e-1");
}

#[tokio::test]
async fn a_prompt_nobody_saw_is_dropped_once_windows_needs_no_restart() {
    let device = Device::new(offers(&[]));
    let unseen = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(unseen)).unwrap();

    assert_eq!(device.step().await, Then::Next);
    assert!(device.worker.queue.prompt().is_none());
}

#[tokio::test]
async fn a_new_restart_prompt_takes_the_place_of_one_already_shown() {
    let device = Device::new(someone_at(world(lcu_then_restart())));
    let shown = Prompt {
        event_id: Some("e-old".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-0")
    };
    device.worker.queue.set_prompt(Some(shown)).unwrap();
    device.accept_under("r-1", &[LCU], in_an_hour(), None);

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.worker.queue.prompt(), Some(owed("r-1")));
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.asked()[0].request_id, "r-1");
}

#[tokio::test]
async fn the_backends_ask_has_the_user_asked_again_at_once() {
    let device = Device::new(someone_at(world(restart_first())));
    let shown = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(shown)).unwrap();
    assert_eq!(device.step().await, Then::Wait(RETRY));

    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    assert_eq!(device.step().await, Then::Next);

    let asked = device.asked();
    assert_eq!(asked.len(), 1);
    assert_ne!(
        asked[0].event_id, "e-1",
        "a new event, which the chat shows"
    );
}

#[tokio::test]
async fn a_prompt_shown_before_is_dropped_once_windows_needs_no_restart() {
    let device = Device::new(someone_at(offers(&[])));
    let shown = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(shown)).unwrap();

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.step().await, Then::Wait(HANG_CHECK));
    assert!(device.worker.queue.prompt().is_none());
}

#[tokio::test]
async fn a_prompt_that_could_not_be_kept_is_asked_again_as_the_same_event() {
    let device = Device::new(someone_at(world(restart_first())));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    device.published.lock().unwrap().prompts_refused = 1;

    assert_eq!(device.step().await, Then::Wait(RETRY));
    let kept = device.worker.queue.prompt().unwrap();
    assert!(!kept.sent);
    assert!(kept.seen_at.is_none(), "shown again with the ASKED");

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(Some(device.asked()[0].event_id.clone()), kept.event_id);
}

#[tokio::test]
async fn nothing_is_asked_while_windows_cannot_say_whether_it_waits_for_a_restart() {
    let mut unreadable = World::default();
    unreadable.gate.reboot_pending = RebootPending::Unknown;
    let device = Device::new(someone_at(world(unreadable)));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert!(device.asked().is_empty());
    assert!(device.worker.queue.prompt().is_some());
}

#[tokio::test]
async fn an_unreadable_presence_shows_nothing_yet() {
    let device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Err(error(-1))]),
        ..world(restart_first())
    });
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.asked().len(), 1);
    assert!(device.shown().is_empty());
    assert_eq!(device.chats_started(), 0);
    assert_eq!(device.step().await, Then::Wait(RETRY));
}

#[tokio::test]
async fn nobody_is_asked_while_the_agent_restarts_or_once_windows_needs_no_restart() {
    let nobody = Device::new(world(lcu_then_restart()));
    nobody.accept("r-1", &[LCU], in_an_hour());
    assert_eq!(nobody.step().await, Then::Next);
    assert_eq!(nobody.step().await, Then::Wait(RETRY));
    assert_eq!(nobody.restarts(), 1);
    assert!(nobody.asked().is_empty());

    let restarted = nobody.again(someone_at(offers(&[])));
    assert_eq!(restarted.step().await, Then::Next);
    assert_eq!(restarted.step().await, Then::Wait(HANG_CHECK));
    assert!(restarted.asked().is_empty());
    assert!(restarted.worker.queue.prompt().is_none());
}

#[tokio::test]
async fn an_empty_device_the_agent_may_not_restart_is_asked_so_that_the_deadline_starts() {
    let device = Device::new(world(lcu_then_restart()));
    device.accept_under("r-1", &[LCU], in_an_hour(), None);

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.asked().len(), 1);
    assert!(device.shown().is_empty());
    assert_eq!(device.chats_started(), 0);
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn a_prompt_that_waits_reads_windows_about_once_an_hour() {
    let device = Device::new(world(restart_first()));
    let unseen = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(unseen)).unwrap();
    let reads = device.machine.session.world().gate_reads.len();

    assert_eq!(device.step().await, Then::Wait(RETRY));
    let read = device.machine.session.world().gate_reads.len();
    assert!(read > reads, "the first step looks");
    assert_eq!(device.step().await, Then::Wait(RETRY));

    assert_eq!(
        device.machine.session.world().gate_reads.len(),
        read,
        "not again within the hour"
    );
}

#[tokio::test]
async fn a_restart_owed_past_a_day_after_another_waits_for_it() {
    let until = Some(Utc::now() + TimeDelta::hours(5));
    let device = Device::new(world(lcu_then_restart()));
    device.machine.session.world().gate.reboot_pending = RebootPending::Yes;
    let owed = |last| Restarts {
        owed_until: until,
        last: Some(Utc::now() - last),
        ..Restarts::default()
    };
    device
        .worker
        .queue
        .set_restarts(owed(TimeDelta::hours(23)))
        .unwrap();

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.restarts(), 0);
    assert_eq!(device.worker.queue.restarts().owed_until, until);

    device
        .worker
        .queue
        .set_restarts(owed(TimeDelta::hours(25)))
        .unwrap();
    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.restarts(), 1);
}

#[tokio::test]
async fn a_command_that_waits_for_a_restart_soon_after_another_leaves_one_owed() {
    let device = Device::new(world(restart_first()));
    let last = Some(Utc::now() - TimeDelta::hours(23));
    device
        .worker
        .queue
        .set_restarts(Restarts {
            owed_until: None,
            last,
            ..Restarts::default()
        })
        .unwrap();
    let until = Some(Utc::now() + TimeDelta::hours(5));
    device.accept("r-1", &[LCU], until);

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.results(), [not_started(LCU, "RESTART_FIRST")]);
    assert_eq!(device.restarts(), 0);
    let left = device.worker.queue.restarts();
    assert_eq!((left.owed_until, left.last), (until, last));
}

#[tokio::test]
async fn a_restart_already_coming_stays_owed_until_it_came() {
    let device = Device::new(FakeMachine {
        restart_answer: Some(Ok(RestartAnswer::AlreadyUnderway)),
        ..world(restart_first())
    });
    let owed = Restarts {
        owed_until: in_an_hour(),
        last: None,
        ..Restarts::default()
    };
    device.worker.queue.set_restarts(owed).unwrap();

    assert_eq!(device.step().await, Then::Wait(RETRY));

    assert_eq!(device.worker.queue.restarts(), owed);
}

#[tokio::test]
async fn the_agent_restarts_once_for_a_windows_that_hangs_and_then_gives_up() {
    let dir = Arc::new(tempfile::tempdir().unwrap());
    let owed = Restarts {
        owed_until: in_an_hour(),
        last: None,
        ..Restarts::default()
    };

    let (first, _first_held) = Device::hung(dir.clone(), world(restart_first()));
    first.worker.queue.set_restarts(owed).unwrap();
    assert_eq!(first.step().await, Then::Wait(RETRY));
    first.accept("r-1", &[LCU], in_an_hour());
    assert_eq!(first.step().await, Then::WaitForRestart);
    assert_eq!(*first.agent_restarts.lock().unwrap(), 1);
    assert!(first.results().is_empty(), "the next agent tries it");

    let (second, _held) = Device::hung(dir, offers(&[LCU]));
    assert_eq!(second.step().await, Then::Wait(RETRY));
    assert_eq!(*second.agent_restarts.lock().unwrap(), 0);
    assert_eq!(second.step().await, Then::Next);
    let given_up = (
        LCU.to_string(),
        OsUpdateInstallOutcome::Failed,
        Some("WINDOWS_UPDATE_HUNG".to_string()),
    );
    assert_eq!(second.results(), std::slice::from_ref(&given_up));
    assert_eq!(second.worker.queue.restarts().owed_until, None);
    assert_eq!(second.step().await, Then::Wait(HANG_CHECK));

    second.accept("r-2", &[LCU], in_an_hour());
    assert_eq!(second.step().await, Then::Next);
    assert_eq!(second.results(), [given_up], "answered, not left to wait");

    assert_eq!(second.step().await, Then::Wait(HANG_CHECK));
    second
        .worker
        .queue
        .set_hang_restart(Utc::now() - TimeDelta::hours(25));
    assert_eq!(second.step().await, Then::WaitForRestart, "a day later");
    assert_eq!(second.step().await, Then::WaitForRestart);
    assert_eq!(*second.agent_restarts.lock().unwrap(), 1);
}

#[tokio::test]
async fn a_windows_that_answers_after_all_is_not_restarted_for() {
    let dir = Arc::new(tempfile::tempdir().unwrap());
    let (device, release) = Device::hung(dir, offers(&[LCU]));
    device.worker.queue.set_hang_restart(Utc::now());
    device.accept("r-1", &[LCU], in_an_hour());
    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert!(device.worker.updater.hang().is_some());

    release.send(()).unwrap();
    while device.worker.updater.hang().is_some() {
        sleep(Duration::from_millis(5)).await;
    }
    assert_eq!(*device.agent_restarts.lock().unwrap(), 0);
}

#[tokio::test]
async fn a_hang_past_the_answer_window_publishes_nothing_before_the_agent_restarts() {
    let dir = Arc::new(tempfile::tempdir().unwrap());
    let (device, _held) = Device::hung(dir, offers(&[LCU]));
    device.accept(
        "r-1",
        &[LCU],
        Some(Utc::now() - ANSWER_WINDOW - TimeDelta::hours(1)),
    );
    device.worker.queue.mark_started("r-1").unwrap();

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.step().await, Then::WaitForRestart);
    assert!(device.results().is_empty());
    assert!(device.worker.queue.next().is_some());
}

fn forced(ordered_at: DateTime<Utc>) -> ForcedRestart {
    ForcedRestart {
        request_id: "r-force".into(),
        countdown_seconds: 300,
        ordered_at,
        ordered_at_uptime: System::uptime()
            .saturating_sub((Utc::now() - ordered_at).num_seconds() as u64),
        valid_until: None,
        machine_id: Some("m-1".into()),
    }
}

#[tokio::test]
async fn a_forced_restart_outlives_the_agent_and_comes_once_its_work_ends() {
    let before = Device::new(world(restart_first()));
    before.worker.queue.force(forced(Utc::now())).unwrap();
    let mut device = before.again(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Active)]),
        ..world(restart_first())
    });
    let upgrades = InProgress::default();
    let upgrade = upgrades.begin();
    device.worker.updater = Arc::new(updater_over(device.machine.clone(), upgrades.view()));

    assert_eq!(device.step().await, Then::Wait(FORCED_RETRY));
    assert_eq!(device.restarts(), 0);
    device.accept("r-1", &[LCU], in_an_hour());
    assert_ne!(device.step().await, Then::Wait(FORCED_RETRY));
    assert_eq!(
        device.results(),
        [not_started(LCU, "RESTART_FIRST")],
        "commands are answered meanwhile"
    );

    drop(upgrade);
    device.step().await;
    assert_eq!(
        *device.machine.restart.lock().unwrap(),
        [Duration::from_secs(300)],
        "with its warning, whoever is signed in"
    );
    assert_eq!(device.worker.queue.forced(), None, "once");
}

#[tokio::test]
async fn a_forced_restart_windows_needs_no_more_or_ordered_long_ago_is_dropped() {
    for (machine, ordered_at) in [
        (offers(&[]), Utc::now()),
        (world(restart_first()), Utc::now() - TimeDelta::hours(3)),
    ] {
        let device = Device::new(machine);
        device.worker.queue.force(forced(ordered_at)).unwrap();

        assert_eq!(device.step().await, Then::Wait(HANG_CHECK));

        assert_eq!(device.worker.queue.forced(), None);
        assert_eq!(device.restarts(), 0);
    }
}

#[test]
fn a_forced_restart_holds_for_two_hours_of_the_same_windows_start() {
    let at = Utc::now();
    let ordered = ForcedRestart {
        ordered_at: at,
        ordered_at_uptime: 1_000,
        ..forced(at)
    };
    let after = |by_clock: i64, uptime: u64| {
        let now = at + TimeDelta::seconds(by_clock);
        ordered.holds(now, None, uptime)
    };

    assert!(after(0, 1_000) && after(7_100, 8_100));
    assert!(!after(7_200, 8_200), "too long ago");
    assert!(!after(600, 300), "Windows started since");
    assert!(!after(4_000, 2_000), "started since, and runs longer again");

    let limited = ForcedRestart {
        valid_until: Some(at + TimeDelta::seconds(600)),
        ..ordered.clone()
    };
    let limited_after = |by_clock: i64, behind: i64| {
        let now = at + TimeDelta::seconds(by_clock);
        let backend = ClockReading {
            now: now + TimeDelta::seconds(behind),
            drift: TimeDelta::seconds(-behind),
        };
        limited.holds(now, Some(backend), 1_000 + by_clock as u64)
    };
    assert!(limited_after(599, 0));
    assert!(!limited_after(600, 0), "past the backend's limit");
    assert!(
        !limited_after(0, 3_600),
        "past the backend's limit, with the device clock an hour behind"
    );
}

#[tokio::test]
async fn a_forced_restart_windows_refuses_is_tried_again() {
    for refused in [
        Ok(RestartAnswer::ShutdownScheduled),
        Err(RestartFailure::Denied),
    ] {
        let device = Device::new(FakeMachine {
            restart_answer: Some(refused),
            ..world(restart_first())
        });
        device.worker.queue.force(forced(Utc::now())).unwrap();

        assert_eq!(device.step().await, Then::Wait(RETRY));

        assert!(device.worker.queue.forced().is_some());
    }
}

#[tokio::test]
async fn an_install_does_not_pass_its_restart_to_an_order_already_over() {
    let mut device = Device::new(world(lcu_then_restart()));
    let upgrades = InProgress::default();
    let _upgrade = upgrades.begin();
    device.worker.updater = Arc::new(updater_over(device.machine.clone(), upgrades.view()));
    device.worker.queue.force(forced(Utc::now())).unwrap();
    device.accept_under("r-2", &[LCU], in_an_hour(), None);

    device.step().await;

    assert_eq!(device.results(), [(LCU.into(), RestartPending, None)]);
    assert_eq!(device.worker.queue.forced(), None);
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn an_order_that_comes_during_an_install_does_not_restart_for_it() {
    let device = Device::new(world(lcu_then_restart()));
    let (release, hold) = channel();
    device.machine.session.world().install_hold = Some(hold);
    device.accept_under("r-2", &[LCU], in_an_hour(), None);

    let order = async {
        while device.machine.session.world().install_hold.is_some() {
            sleep(Duration::from_millis(5)).await;
        }
        device.worker.queue.force(forced(Utc::now())).unwrap();
        release.send(()).unwrap();
    };
    let (then, ()) = tokio::join!(device.step(), order);

    assert_eq!(then, Then::Next);
    assert_eq!(device.results(), [(LCU.into(), RestartPending, None)]);
    assert_eq!(device.worker.queue.forced(), None);
    device.step().await;
    assert_eq!(device.restarts(), 0);
}

#[tokio::test]
async fn an_agent_the_backend_refuses_neither_installs_nor_restarts() {
    let mut device = Device::new(world(restart_first()));
    device.accept("r-1", &[LCU], in_an_hour());
    device.worker.queue.force(forced(Utc::now())).unwrap();
    let refused = Arc::new(AtomicBool::new(true));
    let suspended = refused.clone();
    let updater = updater_over(device.machine.clone(), InProgress::default().view())
        .held_while(move || suspended.load(Ordering::Relaxed));
    device.worker.updater = Arc::new(updater);

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!((device.installs(), device.restarts()), (0, 0));

    refused.store(false, Ordering::Relaxed);
    device.step().await;
    assert_eq!(
        device.restarts(),
        1,
        "it goes on once the backend takes it back"
    );
}

#[tokio::test]
async fn a_user_is_asked_again_once_the_restart_they_chose_is_dropped() {
    let device = Device::new(someone_at(world(restart_first())));
    let answered = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-1")
    };
    device.worker.queue.set_prompt(Some(answered)).unwrap();
    let old = ForcedRestart {
        valid_until: Some(Utc::now() - TimeDelta::seconds(1)),
        ..forced(Utc::now() - TimeDelta::minutes(1))
    };
    device.worker.queue.force(old).unwrap();
    device.published.lock().unwrap().prompts_refused = 1;

    device.step().await;
    assert!(
        device.worker.queue.forced().is_some(),
        "kept until the backend can learn it is given up"
    );
    assert!(device.asked().is_empty());

    device.step().await;

    let asked = device.asked();
    assert_eq!(asked.len(), 2);
    assert_eq!(
        (asked[0].state, asked[0].request_id.as_str()),
        (OsUpdateRestartState::Dropped, "r-force"),
        "the backend learns the restart is given up"
    );
    assert_eq!(
        asked[0].event_id, "r-force-dropped",
        "sent again as the same event"
    );
    assert_eq!(asked[1].state, OsUpdateRestartState::Asked);
    assert_ne!(asked[1].event_id, "e-1");
}

#[tokio::test]
async fn a_forced_restart_dropped_after_the_clock_was_set_is_told() {
    let device = Device::new(offers(&[]));
    let clock_set_ahead = ForcedRestart {
        ordered_at_uptime: System::uptime().saturating_sub(60),
        ..forced(Utc::now() - TimeDelta::minutes(30))
    };
    device.worker.queue.force(clock_set_ahead).unwrap();

    device.step().await;

    assert_eq!(device.worker.queue.forced(), None);
    assert_eq!(
        device
            .asked()
            .iter()
            .map(|status| status.state)
            .collect::<Vec<_>>(),
        [OsUpdateRestartState::Dropped]
    );
}

#[tokio::test]
async fn a_forced_restart_windows_made_meanwhile_is_dropped_without_a_word() {
    let device = Device::new(offers(&[]));
    let before_the_start = ForcedRestart {
        ordered_at_uptime: System::uptime() + 3_600,
        ..forced(Utc::now() - TimeDelta::minutes(5))
    };
    device.worker.queue.force(before_the_start).unwrap();

    device.step().await;

    assert_eq!(device.worker.queue.forced(), None);
    assert!(device.asked().is_empty());
}

#[tokio::test]
async fn nobody_may_restart_under_another_signed_in_user() {
    for (signed_in, may) in [(Ok(1), true), (Ok(2), false), (Err(error(-1)), false)] {
        let device = Device::new(FakeMachine {
            signed_in: Some(signed_in),
            ..someone_at(world(restart_first()))
        });
        device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();

        device.step().await;

        assert_eq!(device.asked()[0].restart_now, Some(may));
    }
}

#[tokio::test]
async fn nothing_is_asked_before_the_chat_had_time_to_start() {
    let mut device = Device::new(someone_at(world(restart_first())));
    device.worker.queue.set_prompt(Some(owed("r-1"))).unwrap();
    device.worker.chat_start = Duration::from_millis(300);
    let woken = Arc::new(Mutex::new(None));
    let at = woken.clone();
    device.worker.wake_chat = Arc::new(move || *at.lock().unwrap() = Some(Instant::now()));

    let first_asked = async {
        while device.published.lock().unwrap().prompts.is_empty() {
            sleep(Duration::from_millis(5)).await;
        }
        Instant::now()
    };
    let (_, asked_at) = tokio::join!(device.step(), first_asked);

    assert!(asked_at - woken.lock().unwrap().unwrap() >= Duration::from_millis(300));
}

#[tokio::test]
async fn a_forced_restart_wakes_the_worker() {
    let device = Device::new(offers(&[]));
    device.worker.queue.force(forced(Utc::now())).unwrap();
    timeout(Duration::from_secs(1), device.worker.queue.changed())
        .await
        .expect("woken");
}

#[tokio::test]
async fn a_forced_restart_waits_while_windows_cannot_be_read_and_a_newer_order_stays() {
    let mut unreadable = World::default();
    unreadable.gate.reboot_pending = RebootPending::Unknown;
    let device = Device::new(world(unreadable));
    let older = forced(Utc::now() - TimeDelta::seconds(20));
    device.worker.queue.force(older.clone()).unwrap();

    assert_eq!(device.step().await, Then::Wait(UNREAD_RETRY));
    assert_eq!(device.worker.queue.forced().as_ref(), Some(&older));

    let newer = forced(Utc::now());
    device.worker.queue.force(newer.clone()).unwrap();
    device.worker.queue.drop_forced(&older).unwrap();
    assert_eq!(device.worker.queue.forced(), Some(newer));
}

#[tokio::test]
async fn commands_in_a_file_that_cannot_be_read_yet_are_installed_once_it_can() {
    let dir = Arc::new(tempfile::tempdir().unwrap());
    let path = dir.path().join("q.json");
    let before = Device::run(dir.clone(), offers(&[LCU]), Arc::default(), BOUND);
    before.accept("r-1", &[LCU], in_an_hour());
    let commands = std::fs::read(&path).unwrap();
    std::fs::remove_file(&path).unwrap();
    // Reading a directory fails with something other than "not found".
    std::fs::create_dir(&path).unwrap();

    let device = Device::run(dir, offers(&[LCU]), Arc::default(), BOUND);
    assert_eq!(device.step().await, Then::Wait(RETRY));

    std::fs::remove_dir(&path).unwrap();
    std::fs::write(&path, commands).unwrap();
    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.results(), [(LCU.into(), Installed, None)]);
}

#[tokio::test]
async fn a_result_already_kept_is_not_sent_again_with_one_that_was_not() {
    let device = Device::new(offers(&[LCU, NET]));
    device.accept("r-1", &[LCU, NET], in_an_hour());
    {
        let mut published = device.published.lock().unwrap();
        published.kept_first = 1;
        published.refused = 1;
    }

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(
        device.results(),
        [(LCU.into(), Installed, None), (NET.into(), Installed, None)]
    );
}

#[tokio::test]
async fn an_update_whose_result_was_kept_first_still_has_its_restart_owed() {
    let mut lcu_first = lcu_then_restart();
    lcu_first.updates.push(offered(NET));
    let device = Device::new(FakeMachine {
        presence: Mutex::new(vec![Ok(Presence::Active)]),
        ..world(lcu_first)
    });
    let until = in_an_hour();
    device.accept("r-1", &[LCU, NET], until);
    {
        let mut published = device.published.lock().unwrap();
        published.kept_first = 1;
        published.refused = 1;
    }

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.worker.queue.restarts().owed_until, until);
}

#[tokio::test]
async fn commands_windows_answers_restart_first_do_not_ask_the_user_again() {
    let device = Device::new(someone_at(world(restart_first())));
    let shown = Prompt {
        event_id: Some("e-0".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-0")
    };
    device.worker.queue.set_prompt(Some(shown.clone())).unwrap();

    for request_id in ["r-1", "r-2"] {
        device.accept_under(request_id, &[LCU], in_an_hour(), None);
        assert_eq!(device.step().await, Then::Next);
        assert_eq!(device.results(), [not_started(LCU, "RESTART_FIRST")]);
        assert_eq!(device.step().await, Then::Wait(RETRY));
    }

    assert_eq!(device.worker.queue.prompt(), Some(shown));
    assert!(device.asked().is_empty() && device.shown().is_empty());
    assert_eq!(device.chats_started(), 0);
}

#[tokio::test]
async fn a_prompt_that_did_not_leave_for_the_chat_is_not_counted_as_shown() {
    let device = Device::new(someone_at(world(restart_first())));
    let unseen = Prompt {
        event_id: Some("e-1".into()),
        sent: true,
        ..owed("r-1")
    };
    device
        .worker
        .queue
        .set_prompt(Some(unseen.clone()))
        .unwrap();
    device.published.lock().unwrap().shown_refused = 1;

    assert_eq!(device.step().await, Then::Wait(RETRY));
    assert_eq!(device.worker.queue.prompt(), Some(unseen));

    assert_eq!(device.step().await, Then::Next);
    assert_eq!(device.shown()[0].event_id, "e-1");
    assert!(device.worker.queue.prompt().unwrap().seen_at.is_some());
}

#[tokio::test]
async fn a_command_that_cannot_be_marked_done_is_neither_installed_nor_answered_twice() {
    let device = Device::new(offers(&[LCU]));
    device.accept("r-1", &[LCU], in_an_hour());
    let command = device.worker.queue.next().unwrap();
    let path = device.dir.path().join("q.json");
    let saved = std::fs::read(&path).unwrap();
    std::fs::remove_file(&path).unwrap();
    // A file cannot take the place of a directory.
    std::fs::create_dir(&path).unwrap();
    let result = OsUpdateInstallResultMessage {
        request_id: "r-1".into(),
        identifier: LCU.into(),
        outcome: Installed,
        error_code: None,
    };

    let then = device.worker.finish(&command, vec![result]).await;
    assert_eq!(then, Then::Wait(RETRY));
    assert_eq!(device.results().len(), 1);

    std::fs::remove_dir(&path).unwrap();
    std::fs::write(&path, saved).unwrap();
    assert_eq!(device.step().await, Then::Next);
    assert!(device.results().is_empty());
    assert_eq!(device.installs(), 0);
    assert!(device.worker.queue.next().is_none());
}

#[tokio::test]
async fn an_update_found_waiting_for_the_restart_already_asked_for_does_not_ask_again() {
    let mut waiting = restart_first();
    waiting.updates = vec![with(offered(LCU), |found| {
        found.update.reboot_required = true
    })];
    let device = Device::new(someone_at(world(waiting)));
    let shown = Prompt {
        event_id: Some("e-0".into()),
        sent: true,
        seen_at: Some(Utc::now()),
        ..owed("r-0")
    };
    device.worker.queue.set_prompt(Some(shown.clone())).unwrap();
    device.accept_under("r-1", &[LCU], in_an_hour(), None);
    device.worker.queue.mark_started("r-1").unwrap();

    assert_eq!(device.step().await, Then::Next);

    assert_eq!(device.results(), [(LCU.into(), RestartPending, None)]);
    assert_eq!(device.worker.queue.prompt(), Some(shown));
}
