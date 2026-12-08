use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

use crate::services::execution_service::RunningScripts;
use crate::services::tool_ops::BusyTools;
use crate::services::tool_run_manager::ClientUpdatePending;
use crate::utils::in_progress::InProgressView;
use crate::utils::latch::LatchView;

/// How long past its grace a restart the agent asked Windows for still counts as coming.
const WINDOWS_RESTART_MARGIN: Duration = Duration::from_secs(10 * 60);

/// What must hold an install back: the agent or Windows is about to be replaced or restarted.
#[derive(Clone)]
pub struct RestartSignals {
    pub client_update: ClientUpdatePending,
    pub agent_restart: LatchView,
    pub windows_restart: WindowsRestart,
}

impl RestartSignals {
    pub(crate) fn pending(&self) -> bool {
        self.client_update.is_pending()
            || self.agent_restart.is_set()
            || self.windows_restart.is_pending()
    }
}

/// A Windows restart the agent asked for. It counts until its grace and a margin have passed,
/// so a restart someone cancelled stops holding work back.
#[derive(Clone, Default)]
pub struct WindowsRestart(Arc<Mutex<Option<Expected>>>);

#[derive(Clone, Copy)]
enum Expected {
    Until(Instant),
    /// The grace is too long for the clock.
    UntilWithdrawn,
}

impl WindowsRestart {
    pub fn is_pending(&self) -> bool {
        match *self.until() {
            Some(Expected::Until(until)) => Instant::now() < until,
            Some(Expected::UntilWithdrawn) => true,
            None => false,
        }
    }

    pub(crate) fn expect(&self, grace: Duration) {
        *self.until() = Some(
            grace
                .checked_add(WINDOWS_RESTART_MARGIN)
                .and_then(|wait| Instant::now().checked_add(wait))
                .map_or(Expected::UntilWithdrawn, Expected::Until),
        );
    }

    pub(crate) fn withdraw(&self) {
        *self.until() = None;
    }

    fn until(&self) -> std::sync::MutexGuard<'_, Option<Expected>> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

/// Work a restart of the agent or of Windows would cut off.
#[derive(Clone)]
pub struct AgentWork {
    pub busy_tools: BusyTools,
    pub running_scripts: RunningScripts,
    pub client_update: ClientUpdatePending,
    pub package_upgrades: InProgressView,
}

impl AgentWork {
    pub(crate) fn busy(&self) -> bool {
        self.busy_tools.any()
            || self.running_scripts.any()
            || self.package_upgrades.is_active()
            || self.client_update.is_pending()
    }
}

#[cfg(test)]
#[path = "agent_work_tests.rs"]
mod tests;
