mod plan;
mod steps;

use std::collections::HashSet;
use std::sync::Arc;
use std::thread;
use std::time::Duration;

use tokio::sync::{oneshot, Mutex};
use tokio::time::timeout;
use tracing::warn;

pub use crate::platform::os_updates::windows::RestartAnswer;
use crate::platform::os_updates::windows::{
    Machine, NotManageableReason, Presence, ReadError, RestartFailure, UpdateId, UpdateSession,
};
use crate::services::agent_work::{AgentWork, RestartSignals};
use crate::utils::in_progress::InProgress;

const LIMITS: Limits = Limits {
    states: Duration::from_secs(10 * 60),
    install: Duration::from_secs(10 * 60 * 60),
};

#[derive(Debug, Clone, Copy)]
struct Limits {
    states: Duration,
    install: Duration,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct InstallReport {
    /// One per requested id, in the requested order, duplicates merged.
    pub results: Vec<InstallResult>,
    pub restart_required: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct InstallResult {
    pub id: UpdateId,
    pub outcome: InstallOutcome,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum InstallOutcome {
    Installed,
    InstalledWithErrors {
        hresult: i32,
    },
    Failed {
        hresult: i32,
    },
    Aborted {
        hresult: i32,
    },
    /// Not downloaded, or Windows asks for another download.
    NeedsDownload,
    Skipped(Skip),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Skip {
    AlreadyInstalled,
    /// Superseded, expired or never offered: Windows does not tell them apart.
    NoLongerOffered,
    Hidden,
    RestartFirst,
    NotAttempted,
    Excluded(Exclusion),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Exclusion {
    Driver,
    Definition,
    Upgrade,
    Optional,
    NeedsUserInput,
    LicenseNotAccepted,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UpdateState {
    Installed,
    AwaitingRestart,
    Offered,
    Hidden,
    Absent,
}

#[derive(Debug, Clone)]
pub enum UpdateError {
    /// Another step runs, or the agent or Windows is about to restart.
    Busy,
    /// Windows answered that another install runs; ask again later.
    WindowsBusy,
    NotManageable(Vec<NotManageableReason>),
    /// The device could not be read; ask again later.
    Unreadable,
    RestartPending,
    Windows(ReadError),
    /// The limit passed and Windows still works; `states` tells later what happened.
    StillRunning,
    Internal,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RestartError {
    Busy,
    /// Someone is signed in, even locked or disconnected, or the agent cannot tell: an
    /// unattended restart waits.
    UserSignedIn,
    Windows(RestartFailure),
}

/// What the rest of the agent sees of the updater.
#[derive(Clone, Default)]
pub struct OsUpdateActivity {
    /// Windows installs: the agent restart, its self-update and its uninstall wait for it.
    pub installs: InProgress,
    /// The install reads the gate: the hourly report, which reads the same, waits for it.
    pub gate_reads: InProgress,
}

/// Updates Windows on request, one step at a time. Windows is asked every time; nothing is kept.
pub struct OsUpdater {
    machine: Arc<dyn Machine>,
    turn: Arc<Mutex<()>>,
    activity: OsUpdateActivity,
    signals: RestartSignals,
    busy: AgentWork,
    limits: Limits,
}

impl OsUpdater {
    /// `signals.windows_restart` is set here when Windows accepts a restart; everything that
    /// reads the same signals holds back until it comes.
    pub fn new(
        machine: Arc<dyn Machine>,
        activity: OsUpdateActivity,
        signals: RestartSignals,
        busy: AgentWork,
    ) -> Self {
        Self {
            machine,
            turn: Arc::new(Mutex::new(())),
            activity,
            signals,
            busy,
            limits: LIMITS,
        }
    }

    /// Downloads what is missing, then installs. Restarts nothing.
    pub async fn install(
        &self,
        ids: Vec<UpdateId>,
        accept_eula: bool,
    ) -> Result<InstallReport, UpdateError> {
        if self.signals.pending() {
            return Err(UpdateError::Busy);
        }
        let ids = unique(ids);
        let installs = self.activity.installs.clone();
        let gate_reads = self.activity.gate_reads.clone();
        let signals = self.signals.clone();
        self.run("install", self.limits.install, move |session| {
            let begin = || {
                let installing = installs.begin();
                (!signals.pending()).then_some(installing)
            };
            let read_gate = || gate_reads.begin();
            steps::install(session, &ids, accept_eula, &begin, &read_gate)
        })
        .await
    }

    /// Asks Windows Update, so it holds after a restart too. Reads only; it may run at any time.
    pub async fn states(
        &self,
        ids: Vec<UpdateId>,
    ) -> Result<Vec<(UpdateId, UpdateState)>, UpdateError> {
        let ids = unique(ids);
        self.run("states", self.limits.states, move |session| {
            steps::states(session, &ids)
        })
        .await
    }

    /// Asks Windows to restart after `grace`, unless the agent is busy with work a restart cuts
    /// off. Until it comes, installs, package updates and the self-update hold back.
    pub async fn restart(&self, grace: Duration) -> Result<RestartAnswer, RestartError> {
        let Ok(_turn) = self.turn.clone().try_lock_owned() else {
            return Err(RestartError::Busy);
        };
        let windows_restart = &self.signals.windows_restart;
        if windows_restart.is_pending() {
            return Ok(RestartAnswer::AlreadyUnderway);
        }
        windows_restart.expect(grace);
        if self.busy.busy() {
            windows_restart.withdraw();
            return Err(RestartError::Busy);
        }
        self.machine.restart(grace).map_err(|failure| {
            windows_restart.withdraw();
            RestartError::Windows(failure)
        })
    }

    /// Restarts Windows only while nobody is signed in: a locked or disconnected session may
    /// hold open work.
    pub async fn restart_unattended(&self, grace: Duration) -> Result<RestartAnswer, RestartError> {
        if self.signals.windows_restart.is_pending() {
            return Ok(RestartAnswer::AlreadyUnderway);
        }
        match self.machine.presence() {
            Ok(Presence::Nobody) => self.restart(grace).await,
            Ok(Presence::Away | Presence::Active) => Err(RestartError::UserSignedIn),
            Err(error) => {
                warn!(?error, "Cannot tell whether someone is signed in");
                Err(RestartError::UserSignedIn)
            }
        }
    }

    async fn run<T: Send + 'static>(
        &self,
        name: &str,
        limit: Duration,
        step: impl FnOnce(&mut dyn UpdateSession) -> Result<T, UpdateError> + Send + 'static,
    ) -> Result<T, UpdateError> {
        let Ok(turn) = self.turn.clone().try_lock_owned() else {
            return Err(UpdateError::Busy);
        };
        let machine = self.machine.clone();
        let (sender, receiver) = oneshot::channel();
        thread::Builder::new()
            .name(format!("os-update-{name}"))
            .spawn(move || {
                let result = match machine.open_session() {
                    Ok(mut session) => step(session.as_mut()),
                    Err(error) => Err(UpdateError::Windows(error)),
                };
                drop(turn);
                let _ = sender.send(result);
            })
            .map_err(|_| UpdateError::Internal)?;
        match timeout(limit, receiver).await {
            Ok(Ok(result)) => result,
            Ok(Err(_)) => Err(UpdateError::Internal),
            Err(_) => Err(UpdateError::StillRunning),
        }
    }
}

fn unique(mut ids: Vec<UpdateId>) -> Vec<UpdateId> {
    let mut seen = HashSet::new();
    ids.retain(|id| seen.insert(id.clone()));
    ids
}

#[cfg(test)]
mod fake;

#[cfg(test)]
#[path = "mod_tests.rs"]
mod tests;
