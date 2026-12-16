use std::sync::Arc;

use tokio::sync::{Notify, OwnedRwLockReadGuard, RwLock};
use tokio::time::{sleep, timeout_at, Duration, Instant};
use tracing::{info, warn};

use crate::config::update_config::{SELF_RESTART_IDLE_POLL_SECS, SELF_RESTART_IDLE_WAIT_SECS};
use crate::services::agent_work::AgentWork;
use crate::services::os_updates::update::WindowsInstallsView;
use crate::utils::latch::Latch;

#[derive(Clone)]
pub struct RestartGate {
    wanted: Latch,
    closing: Latch,
    work: Arc<RwLock<()>>,
    requested: Arc<Notify>,
    busy: AgentWork,
    os_update_installs: WindowsInstallsView,
}

impl RestartGate {
    /// `wanted` is set as soon as a restart is asked for; new installs wait on it.
    pub fn new(busy: AgentWork, os_update_installs: WindowsInstallsView, wanted: Latch) -> Self {
        Self {
            wanted,
            closing: Latch::default(),
            work: Arc::new(RwLock::new(())),
            requested: Arc::new(Notify::new()),
            busy,
            os_update_installs,
        }
    }

    pub(super) fn admit(&self) -> Option<OwnedRwLockReadGuard<()>> {
        let admitted = self.work.clone().try_read_owned().ok()?;
        if self.closing.is_set() {
            return None;
        }
        Some(admitted)
    }

    pub(crate) async fn drain_and_request(&self) {
        self.wanted.set();
        // Stopping the agent under a Windows install could leave Windows half updated, so this
        // waits for it, up to its hold (the install limit + 30 min); commands are still taken
        // meanwhile.
        if self.os_update_installs.is_active() {
            info!("Restart scheduled: waiting for the Windows update install to finish first");
            while self.os_update_installs.is_active() {
                sleep(Duration::from_secs(SELF_RESTART_IDLE_POLL_SECS)).await;
            }
        }

        self.closing.set();
        let deadline = Instant::now() + Duration::from_secs(SELF_RESTART_IDLE_WAIT_SECS);
        info!("Restart scheduled: no new commands are taken, waiting for running ones to finish");

        if timeout_at(deadline, self.work.write()).await.is_err() {
            warn!(
                "Commands still running after {}s, restarting anyway",
                SELF_RESTART_IDLE_WAIT_SECS
            );
        }
        while self.busy.busy() && Instant::now() < deadline {
            sleep(Duration::from_secs(SELF_RESTART_IDLE_POLL_SECS)).await;
        }
        if self.busy.busy() {
            warn!(
                "Tool operation, script, package upgrade or client update still running after {}s, restarting anyway",
                SELF_RESTART_IDLE_WAIT_SECS
            );
        }
        // A running client update restarts the client itself; stopping the service under it could
        // interrupt the binary swap. With a tool still busy the update is only deferred and keeps
        // re-marking the flag on redelivery, so it is not worth waiting for.
        while self.busy.client_update.is_pending() && !self.busy.busy_tools.any() {
            sleep(Duration::from_secs(SELF_RESTART_IDLE_POLL_SECS)).await;
        }
        self.requested.notify_one();
    }

    pub async fn requested(&self) {
        self.requested.notified().await;
    }
}

#[cfg(test)]
#[path = "restart_tests.rs"]
mod tests;
