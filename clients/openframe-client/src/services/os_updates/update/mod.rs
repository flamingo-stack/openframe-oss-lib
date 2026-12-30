mod plan;
mod steps;

use std::collections::HashSet;
use std::sync::{Arc, PoisonError};
use std::thread;
use std::time::{Duration, Instant};

use tokio::sync::{oneshot, Mutex, OwnedMutexGuard};
use tokio::time::timeout;
use tracing::{error, info, warn};

pub use crate::platform::os_updates::windows::RestartAnswer;
use crate::platform::os_updates::windows::{
    Machine, NotManageableReason, Presence, ReadError, RestartFailure, UpdateId, UpdateSession,
};
use crate::services::agent_work::{AgentWork, RestartSignals};
use crate::utils::in_progress::{InProgress, InProgressGuard, InProgressView};

const LIMITS: Limits = Limits {
    states: Duration::from_secs(15 * 60),
    install: Duration::from_secs(10 * 60 * 60),
    install_hold: Duration::from_secs(10 * 60 * 60 + 30 * 60),
};

/// The longest grace `InitiateShutdownW` takes (MAX_SHUTDOWN_TIMEOUT, ten years).
const MAX_RESTART_GRACE: Duration = Duration::from_secs(10 * 365 * 24 * 60 * 60);

#[derive(Debug, Clone, Copy)]
struct Limits {
    states: Duration,
    install: Duration,
    /// How long a running install holds the rest of the agent back.
    install_hold: Duration,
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
    /// The install call failed and Windows could not say afterwards what it did; `states`
    /// tells later.
    Unknown {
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
    /// Its batch would have started past the bound the caller gave or the install limit.
    StartBoundPassed,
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
    /// A server, or a device the agent cannot tell is not one: its services run with nobody
    /// signed in, so it restarts only when someone asks for it explicitly.
    Server,
    /// Windows waits for no restart: the user restarted it already.
    NotNeeded,
    /// Someone else manages the device's updates.
    NotManageable,
    /// The device could not be read; ask again later.
    Unreadable,
    Windows(RestartFailure),
}

/// What the rest of the agent sees of the updater.
#[derive(Clone, Default)]
pub struct OsUpdateActivity {
    /// Windows installs: the agent restart, its self-update and its uninstall wait for it.
    pub installs: WindowsInstalls,
    /// The whole install, its search and download too, up to the install limit: Windows may not
    /// answer the report meanwhile.
    pub installing: InProgress,
}

/// Windows installs the agent started. One holds the rest of the agent back only until its hold
/// ends: Windows may never answer, and the self-update must still get through.
#[derive(Clone, Default)]
pub struct WindowsInstalls {
    running: InProgress,
    hold: Arc<std::sync::Mutex<Hold>>,
}

#[derive(Default)]
struct Hold {
    until: Option<Instant>,
    /// That it passed is already logged.
    warned: bool,
}

impl WindowsInstalls {
    /// `held_until` is one for all the batches of an install; `None` holds until it ends.
    pub fn begin(&self, held_until: Option<Instant>) -> InProgressGuard {
        *self.lock() = Hold {
            until: held_until,
            warned: false,
        };
        self.running.begin()
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Hold> {
        self.hold.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn view(&self) -> WindowsInstallsView {
        WindowsInstallsView {
            running: self.running.view(),
            hold: self.hold.clone(),
        }
    }
}

#[derive(Clone)]
pub struct WindowsInstallsView {
    running: InProgressView,
    hold: Arc<std::sync::Mutex<Hold>>,
}

impl WindowsInstallsView {
    /// An install runs and still holds the agent back.
    pub fn is_active(&self) -> bool {
        if !self.running.is_active() {
            return false;
        }
        let mut hold = self.hold.lock().unwrap_or_else(PoisonError::into_inner);
        let holds = hold.until.is_none_or(|until| Instant::now() < until);
        if !holds && !hold.warned {
            hold.warned = true;
            warn!(
                "A Windows install has not answered within its limit; the agent goes on without it"
            );
        }
        holds
    }
}

/// Updates Windows on request, one step at a time. Windows is asked every time; nothing is kept.
pub struct OsUpdater {
    machine: Arc<dyn Machine>,
    turn: Arc<Mutex<()>>,
    activity: OsUpdateActivity,
    signals: RestartSignals,
    busy: AgentWork,
    limits: Limits,
    hang: Arc<std::sync::Mutex<Option<Hang>>>,
    on_hung: OnHung,
    suspended: Arc<dyn Fn() -> bool + Send + Sync>,
    take_over: Arc<dyn Fn() -> bool + Send + Sync>,
}

/// A step ran past its limit and keeps its turn until Windows answers, which may be never.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Hang {
    /// The agent restarts to be free of it.
    AgentRestarts,
    /// The agent restarted for one lately, and Windows hangs again.
    Stays,
}

/// Called each time a step runs past its limit; `true`: the agent restarts for it.
pub type OnHung = Arc<dyn Fn() -> bool + Send + Sync>;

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
            hang: Arc::default(),
            on_hung: Arc::new(|| false),
            suspended: Arc::new(|| false),
            take_over: Arc::new(|| false),
        }
    }

    /// While `suspended` says so the backend refuses the agent, as for a deleted device: no batch
    /// starts and no unattended restart is made.
    pub fn held_while(mut self, suspended: impl Fn() -> bool + Send + Sync + 'static) -> Self {
        self.suspended = Arc::new(suspended);
        self
    }

    /// While `take_over` says so an install also turns Windows' own automatic updates off and ends a
    /// user's pause.
    pub fn taking_over_while(
        mut self,
        take_over: impl Fn() -> bool + Send + Sync + 'static,
    ) -> Self {
        self.take_over = Arc::new(take_over);
        self
    }

    pub fn suspended(&self) -> bool {
        (self.suspended)()
    }

    pub fn on_hung(mut self, on_hung: OnHung) -> Self {
        self.on_hung = on_hung;
        self
    }

    pub fn hang(&self) -> Option<Hang> {
        let hang = *self.lock_hang();
        if hang != Some(Hang::Stays) || self.take_turn().is_some() {
            return *self.lock_hang();
        }
        // No step gets its turn to run past a limit again, so the restart is asked for here.
        if (self.on_hung)() {
            *self.lock_hang() = Some(Hang::AgentRestarts);
        }
        *self.lock_hang()
    }

    fn lock_hang(&self) -> std::sync::MutexGuard<'_, Option<Hang>> {
        self.hang.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// `None` while a step runs. A turn that is free again says the step that hung has ended.
    fn take_turn(&self) -> Option<OwnedMutexGuard<()>> {
        let turn = self.turn.clone().try_lock_owned().ok()?;
        let mut hang = self.lock_hang();
        if *hang == Some(Hang::Stays) {
            info!("Windows answered after all: OS updates go on");
            *hang = None;
        }
        Some(turn)
    }

    #[cfg(test)]
    pub(crate) fn with_limit(mut self, limit: Duration) -> Self {
        self.limits.states = limit;
        self.limits.install = limit;
        self
    }

    /// Downloads what is missing, then installs. Restarts nothing. No batch starts past
    /// `start_before` or the install limit.
    pub async fn install(
        &self,
        ids: Vec<UpdateId>,
        accept_eula: bool,
        start_before: Option<Instant>,
    ) -> Result<InstallReport, UpdateError> {
        if self.signals.pending() {
            return Err(UpdateError::Busy);
        }
        let _installing = self.activity.installing.begin();
        let ids = unique(ids);
        let installs = self.activity.installs.clone();
        let signals = self.signals.clone();
        let suspended = self.suspended.clone();
        let take_over = self.take_over.clone();
        let held_until = Instant::now().checked_add(self.limits.install_hold);
        let limit = Instant::now() + self.limits.install;
        let deadline = start_before.map_or(limit, |bound| bound.min(limit));
        self.run("install", self.limits.install, move |session| {
            let begin = || {
                let installing = installs.begin(held_until);
                (!signals.pending() && !suspended()).then_some(installing)
            };
            steps::install(session, &ids, accept_eula, &*take_over, &begin, deadline)
        })
        .await
    }

    /// Asks Windows Update, so it holds after a restart too. Reads only; nothing else in
    /// the agent waits for it, but it waits for no other step: `Busy` while one runs.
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
    /// off. In the hour before it, installs, package updates and the self-update hold back.
    pub async fn restart(&self, grace: Duration) -> Result<RestartAnswer, RestartError> {
        let grace = grace.min(MAX_RESTART_GRACE);
        let Some(_turn) = self.take_turn() else {
            return Err(RestartError::Busy);
        };
        let windows_restart = &self.signals.windows_restart;
        let earlier = windows_restart.expected();
        windows_restart.expect(grace);
        if self.busy.busy() {
            windows_restart.set(earlier);
            return Err(RestartError::Busy);
        }
        match self.machine.restart(grace) {
            Ok(RestartAnswer::ShutdownScheduled) => {
                windows_restart.set(earlier);
                Ok(match earlier {
                    Some(_) => RestartAnswer::AlreadyUnderway,
                    None => RestartAnswer::ShutdownScheduled,
                })
            }
            Ok(RestartAnswer::AlreadyUnderway) => {
                // Windows keeps the time it has: ours must not end the hold sooner.
                if earlier.is_some() {
                    windows_restart.set(earlier);
                }
                Ok(RestartAnswer::AlreadyUnderway)
            }
            Ok(RestartAnswer::Started) => Ok(RestartAnswer::Started),
            Err(failure) => {
                windows_restart.set(earlier);
                Err(RestartError::Windows(failure))
            }
        }
    }

    /// Restarts a workstation only while nobody is signed in, never a server: a locked or
    /// disconnected session may hold open work. The agent waits `grace` itself and asks Windows only if still nobody is
    /// there, so a sign-in during the grace keeps the session.
    /// `asking` is called right before Windows is asked, and may still refuse.
    pub async fn restart_unattended(
        &self,
        grace: Duration,
        asking: impl FnOnce() -> bool,
    ) -> Result<RestartAnswer, RestartError> {
        if !matches!(self.machine.is_server(), Ok(Some(false))) {
            return Err(RestartError::Server);
        }
        self.nobody_signed_in()?;
        self.restart_needed().await?;
        tokio::time::sleep(grace.min(MAX_RESTART_GRACE)).await;
        self.nobody_signed_in()?;
        if self.suspended() || !asking() {
            return Err(RestartError::Busy);
        }
        self.restart(Duration::ZERO).await
    }

    /// `restart`, only while Windows waits for one.
    pub async fn restart_if_needed(&self, grace: Duration) -> Result<RestartAnswer, RestartError> {
        if self.busy.busy() {
            return Err(RestartError::Busy);
        }
        self.restart_needed().await?;
        self.restart(grace).await
    }

    /// `Err(NotNeeded)`: Windows waits for no restart.
    pub async fn restart_needed(&self) -> Result<(), RestartError> {
        let needed = self
            .run("restart-check", self.limits.states, |session| {
                steps::restart_needed(session)
            })
            .await;
        match needed {
            Ok(true) => Ok(()),
            Ok(false) => Err(RestartError::NotNeeded),
            Err(UpdateError::Busy) => Err(RestartError::Busy),
            Err(UpdateError::NotManageable(_)) => Err(RestartError::NotManageable),
            Err(error) => {
                warn!(?error, "Cannot tell whether Windows waits for a restart");
                Err(RestartError::Unreadable)
            }
        }
    }

    /// A restart the agent asked Windows for is due within the hour.
    pub fn restart_coming(&self) -> bool {
        self.signals.windows_restart.is_pending()
    }

    /// Someone works at the device now: not locked, not disconnected, and read.
    pub fn someone_at_work(&self) -> bool {
        matches!(self.machine.presence(), Ok(Presence::Active))
    }

    /// Whether the user at the device may restart it: never a server, and not under someone else,
    /// whose programs the restart would close. What the agent cannot tell counts against it.
    pub fn user_may_restart(&self) -> bool {
        matches!(self.machine.is_server(), Ok(Some(false)))
            && matches!(self.machine.signed_in(), Ok(0 | 1))
    }

    fn nobody_signed_in(&self) -> Result<(), RestartError> {
        match self.machine.presence() {
            Ok(Presence::Nobody) => Ok(()),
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
        let Some(turn) = self.take_turn() else {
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
            Err(_) => {
                error!("Windows has not answered the {name} of OS updates within {limit:?}");
                let restarts = (self.on_hung)();
                if !restarts {
                    error!("The agent restarted for a hung Windows lately and does not again yet");
                }
                let mut hang = self.lock_hang();
                if *hang != Some(Hang::AgentRestarts) {
                    *hang = Some(if restarts {
                        Hang::AgentRestarts
                    } else {
                        Hang::Stays
                    });
                }
                Err(UpdateError::StillRunning)
            }
        }
    }
}

fn unique(mut ids: Vec<UpdateId>) -> Vec<UpdateId> {
    let mut seen = HashSet::new();
    ids.retain(|id| seen.insert(id.clone()));
    ids
}

#[cfg(test)]
pub(crate) mod fake;

#[cfg(test)]
pub(crate) fn updater_over(machine: Arc<dyn Machine>, upgrades: InProgressView) -> OsUpdater {
    use crate::services::agent_work::WindowsRestart;
    use crate::services::execution_service::ExecutionService;
    use crate::services::tool_ops::ToolOps;
    use crate::services::tool_run_manager::ClientUpdatePendingFlag;
    use crate::utils::latch::Latch;

    let client_update = ClientUpdatePendingFlag::default();
    OsUpdater::new(
        machine,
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
            package_upgrades: upgrades,
        },
    )
}

#[cfg(test)]
#[path = "mod_tests.rs"]
mod tests;
