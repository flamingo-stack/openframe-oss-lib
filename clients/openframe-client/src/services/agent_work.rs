use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

use crate::services::execution_service::RunningScripts;
use crate::services::tool_ops::BusyTools;
use crate::services::tool_run_manager::ClientUpdatePending;
use crate::utils::in_progress::InProgressView;
use crate::utils::latch::LatchView;

/// How long past its grace a restart the agent asked Windows for still counts as coming.
const WINDOWS_RESTART_MARGIN: Duration = Duration::from_secs(10 * 60);
/// The longest grace a restart holds work back for: a restart someone cancelled, or one asked
/// for days ahead, must not keep the self-update out that long.
const WINDOWS_RESTART_HOLD: Duration = Duration::from_secs(60 * 60);

/// What must hold an install back: the agent or Windows is about to be replaced or restarted,
/// or the agent is about to uninstall itself.
#[derive(Clone)]
pub struct RestartSignals {
    pub client_update: ClientUpdatePending,
    pub agent_restart: LatchView,
    pub windows_restart: WindowsRestart,
    pub uninstall: LatchView,
}

impl RestartSignals {
    pub(crate) fn pending(&self) -> bool {
        self.client_update.is_pending()
            || self.agent_restart.is_set()
            || self.windows_restart.is_pending()
            || self.uninstall.is_set()
    }
}

/// A Windows restart the agent asked for. It counts until its grace (at most
/// `WINDOWS_RESTART_HOLD`) and a margin have passed, so a restart someone cancelled stops
/// holding work back.
#[derive(Clone, Default)]
pub struct WindowsRestart(Arc<Mutex<Option<Instant>>>);

impl WindowsRestart {
    pub fn is_pending(&self) -> bool {
        matches!(*self.until(), Some(until) if Instant::now() < until)
    }

    pub(crate) fn expect(&self, grace: Duration) {
        *self.until() =
            Some(Instant::now() + grace.min(WINDOWS_RESTART_HOLD) + WINDOWS_RESTART_MARGIN);
    }

    pub(crate) fn withdraw(&self) {
        *self.until() = None;
    }

    fn until(&self) -> std::sync::MutexGuard<'_, Option<Instant>> {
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
