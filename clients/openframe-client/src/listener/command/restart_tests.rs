use super::*;
use crate::config::update_config::{SELF_RESTART_IDLE_POLL_SECS, SELF_RESTART_IDLE_WAIT_SECS};
use crate::services::execution_service::ExecutionService;
use crate::services::os_updates::update::WindowsInstalls;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_run_manager::ClientUpdatePendingFlag;
use crate::utils::in_progress::InProgress;
use crate::utils::latch::Latch;
use tokio::time::timeout;

const BOUND: Duration = Duration::from_secs(10);

#[derive(Default)]
struct Work {
    tool_ops: ToolOps,
    scripts: ExecutionService,
    client_update: ClientUpdatePendingFlag,
    package_upgrades: InProgress,
    os_update_installs: WindowsInstalls,
    wanted: Latch,
}

impl Work {
    fn gate(&self) -> RestartGate {
        RestartGate::new(
            AgentWork {
                busy_tools: self.tool_ops.busy_tools(),
                running_scripts: self.scripts.running_scripts(),
                client_update: self.client_update.view(),
                package_upgrades: self.package_upgrades.view(),
            },
            self.os_update_installs.view(),
            self.wanted.clone(),
        )
    }
}

async fn until_closed(gate: &RestartGate) {
    timeout(BOUND, async {
        while gate.admit().is_some() {
            tokio::task::yield_now().await;
        }
    })
    .await
    .expect("the gate never closed");
}

fn start_drain(gate: &RestartGate) -> tokio::task::JoinHandle<()> {
    let gate = gate.clone();
    tokio::spawn(async move { gate.drain_and_request().await })
}

async fn until_requested(gate: &RestartGate) {
    timeout(BOUND, gate.requested())
        .await
        .expect("restart was never requested");
}

async fn drain_waits_until_released(gate: &RestartGate, release: impl FnOnce()) {
    let draining = start_drain(gate);
    until_closed(gate).await;
    assert!(!draining.is_finished());

    release();
    until_requested(gate).await;
}

async fn drain_holds_until_released(gate: &RestartGate, release: impl FnOnce()) {
    let draining = start_drain(gate);
    until_closed(gate).await;
    sleep(Duration::from_secs(SELF_RESTART_IDLE_POLL_SECS * 2)).await;
    assert!(
        !draining.is_finished(),
        "the drain ended while the work was still running"
    );

    release();
    until_requested(gate).await;
}

#[tokio::test]
async fn admits_concurrent_commands_while_no_restart_is_pending() {
    let gate = Work::default().gate();

    let first = gate.admit();
    let second = gate.admit();

    assert!(first.is_some());
    assert!(second.is_some());
}

#[tokio::test]
async fn drain_refuses_new_commands_and_waits_for_the_admitted_one() {
    let gate = Work::default().gate();
    let running = gate.admit().expect("admitted before the restart");

    drain_waits_until_released(&gate, || drop(running)).await;

    assert!(gate.admit().is_none());
}

#[tokio::test(start_paused = true)]
async fn drain_waits_for_a_busy_tool() {
    let work = Work::default();
    let gate = work.gate();
    let op = work
        .tool_ops
        .try_lock("fleetmdm-agent")
        .unwrap()
        .mark_busy();

    drain_holds_until_released(&gate, || drop(op)).await;
}

#[tokio::test(start_paused = true)]
async fn drain_waits_for_a_running_script() {
    let work = Work::default();
    let gate = work.gate();
    let script = work.scripts.running_for_tests();

    drain_holds_until_released(&gate, || drop(script)).await;
}

#[tokio::test(start_paused = true)]
async fn drain_waits_for_a_running_package_upgrade() {
    let work = Work::default();
    let gate = work.gate();
    let upgrade = work.package_upgrades.begin();

    drain_holds_until_released(&gate, || drop(upgrade)).await;
}

#[tokio::test]
async fn draining_sets_the_shared_restart_latch() {
    let work = Work::default();
    let gate = work.gate();
    assert!(!work.wanted.is_set());

    let _draining = start_drain(&gate);
    until_closed(&gate).await;

    assert!(work.wanted.is_set());
}

#[tokio::test(start_paused = true)]
async fn a_windows_update_install_holds_the_restart_without_a_limit_and_commands_still_come_in() {
    let work = Work::default();
    let gate = work.gate();
    let install = work.os_update_installs.begin(None);

    let draining = start_drain(&gate);
    sleep(Duration::from_secs(SELF_RESTART_IDLE_WAIT_SECS * 10)).await;

    assert!(work.wanted.is_set());
    assert!(gate.admit().is_some());
    assert!(!draining.is_finished());

    drop(install);
    until_requested(&gate).await;
    assert!(gate.admit().is_none());
}

#[tokio::test]
async fn without_a_windows_update_install_the_gate_closes_at_once() {
    let gate = Work::default().gate();

    let _draining = start_drain(&gate);

    until_closed(&gate).await;
}

#[tokio::test(start_paused = true)]
async fn drain_waits_for_a_pending_client_update() {
    let work = Work::default();
    let gate = work.gate();
    work.client_update.mark();

    drain_holds_until_released(&gate, || work.client_update.clear()).await;
}

#[tokio::test]
async fn the_gate_stays_closed_after_the_restart_is_requested() {
    let gate = Work::default().gate();

    start_drain(&gate);
    until_requested(&gate).await;

    assert!(gate.admit().is_none());
}

#[tokio::test(start_paused = true)]
async fn a_running_client_update_holds_the_restart_past_the_deadline() {
    let work = Work::default();
    let gate = work.gate();
    work.client_update.mark();

    let draining = start_drain(&gate);
    sleep(Duration::from_secs(SELF_RESTART_IDLE_WAIT_SECS * 2)).await;
    assert!(!draining.is_finished());

    work.client_update.clear();
    until_requested(&gate).await;
}

#[tokio::test(start_paused = true)]
async fn a_client_update_deferred_by_a_busy_tool_does_not_hold_the_restart() {
    let work = Work::default();
    let gate = work.gate();
    work.client_update.mark();
    let _op = work
        .tool_ops
        .try_lock("fleetmdm-agent")
        .unwrap()
        .mark_busy();

    let draining = start_drain(&gate);
    timeout(
        Duration::from_secs(SELF_RESTART_IDLE_WAIT_SECS * 2),
        gate.requested(),
    )
    .await
    .expect("restart was never requested");

    assert!(work.client_update.view().is_pending());
    draining.await.unwrap();
}

#[tokio::test]
async fn two_restarts_asked_at_once_both_end_and_the_restart_is_requested() {
    let work = Work::default();
    let gate = work.gate();
    let install = work.os_update_installs.begin(None);

    let first = start_drain(&gate);
    let second = start_drain(&gate);
    drop(install);

    until_requested(&gate).await;
    timeout(BOUND, first).await.unwrap().unwrap();
    timeout(BOUND, second).await.unwrap().unwrap();
    assert!(gate.admit().is_none());
}
