use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use chrono::{DateTime, Utc};
use reqwest::StatusCode;
use tokio::sync::mpsc;
use tokio::sync::Mutex as AsyncMutex;
use tracing::{error, info, warn};

use crate::platform::DirectoryManager;
use crate::services::agent_work::WindowsRestart;
use crate::services::os_updates::update::WindowsInstallsView;
use crate::services::tool_run_manager::ToolRunManager;
use crate::utils::fs::atomic_write;
use crate::utils::in_progress::InProgressView;
use crate::utils::latch::Latch;

/// Reconnect delay of the NATS connections while suspended (gone or 403), instead of the 5s storm; reverts to 5s on recovery.
pub(crate) const SUSPENDED_RECONNECT_DELAY: Duration = Duration::from_secs(5 * 60);

/// Five `410 Gone`s, or five `403 Forbidden`s (each status counted on its own), with no 2xx between them before we stop tools and gate outbound calls.
const STOP_TOOLS_AFTER_CONSECUTIVE: u32 = 5;
/// First delay between probes once suspended.
const PROBE_BACKOFF_INITIAL: Duration = Duration::from_secs(60);
/// Cap on the exponential probe backoff.
const PROBE_BACKOFF_MAX: Duration = Duration::from_secs(10 * 60);
/// Total time the tenant must stay gone (since the first 410) before self-uninstall.
const UNINSTALL_AFTER: Duration = Duration::from_secs(2 * 60 * 60);
/// After any (re)start, require this much fresh confirmation before uninstalling, so a
/// reboot near the deadline can't let a single 410 wipe the device.
const POST_RESTART_GRACE: Duration = Duration::from_secs(60 * 60);
/// Persisted marker (in the secured dir) holding the first-410 timestamp across restarts.
const GONE_MARKER_FILE: &str = "tenant_gone_since";

/// Feature is macOS + Windows only (Linux client self-uninstall is unsupported).
const ENABLED: bool = cfg!(any(target_os = "macos", target_os = "windows"));

/// Self-uninstall is terminal — retry the detached spawn before giving up.
const UNINSTALL_SPAWN_ATTEMPTS: u32 = 3;
const UNINSTALL_SPAWN_RETRY_DELAY: Duration = Duration::from_secs(30);
const OS_UPDATE_INSTALL_POLL: Duration = Duration::from_secs(5);

/// Action the internal supervisor executes, kept off the detection path.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum DeactivationCommand {
    StopTools,
    RestartTools,
    Uninstall,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Phase {
    Healthy,
    Suspended,
}

struct State {
    phase: Phase,
    consecutive_gone: u32,
    consecutive_forbidden: u32,
    /// First 410 of the current gone episode (persisted, reset on recovery).
    gone_since: Option<DateTime<Utc>>,
    probe_backoff: Duration,
    uninstall_triggered: bool,
    /// Monotonic start of this run. The 24h deadline itself is wall-clock ([`State::gone_since`])
    /// because it must track real time across restarts; this monotonic grace floor bounds it so a
    /// wrong or fast-forwarded system clock can't shortcut the uninstall. `Instant` pauses during
    /// OS suspend on macOS/Linux (not Windows), which here can only ever delay uninstall.
    process_started: Instant,
}

/// Pauses on the token endpoint's repeated 410 (self-uninstall after [`UNINSTALL_AFTER`]) or 403 (pause only).
pub struct DeactivationService {
    suspended: AtomicBool,
    state: AsyncMutex<State>,
    commands_tx: mpsc::UnboundedSender<DeactivationCommand>,
    commands_rx: std::sync::Mutex<Option<mpsc::UnboundedReceiver<DeactivationCommand>>>,
    secured_dir: PathBuf,
}

impl DeactivationService {
    pub fn new(directory_manager: &DirectoryManager) -> Arc<Self> {
        let (commands_tx, commands_rx) = mpsc::unbounded_channel();
        let secured_dir = directory_manager.secured_dir().to_path_buf();
        let gone_since = if ENABLED {
            load_marker(&secured_dir)
        } else {
            None
        };

        if let Some(ts) = gone_since {
            warn!(
                target: "deactivation",
                reason = "marker_loaded",
                gone_since = %ts,
                "Loaded persisted tenant-gone marker; five live 410s must re-confirm before any uninstall"
            );
        }

        Arc::new(Self {
            suspended: AtomicBool::new(false),
            state: AsyncMutex::new(State {
                phase: Phase::Healthy,
                consecutive_gone: 0,
                consecutive_forbidden: 0,
                gone_since,
                probe_backoff: PROBE_BACKOFF_INITIAL,
                uninstall_triggered: false,
                process_started: Instant::now(),
            }),
            commands_tx,
            commands_rx: std::sync::Mutex::new(Some(commands_rx)),
            secured_dir,
        })
    }

    /// True while outbound calls are gated. Always false when disabled.
    pub fn is_suspended(&self) -> bool {
        self.suspended.load(Ordering::Acquire)
    }

    /// Feed a token endpoint status: `410` and `403` count toward a pause, `2xx` ends it, the rest is transient.
    pub async fn on_gateway_status(&self, status: StatusCode) {
        if !ENABLED {
            return;
        }
        if status == StatusCode::GONE {
            self.record_gone().await;
        } else if status == StatusCode::FORBIDDEN {
            self.record_forbidden().await;
        } else if status.is_success() {
            self.record_healthy().await;
        }
    }

    /// Delay before the next suspension probe, doubling up to [`PROBE_BACKOFF_MAX`].
    pub async fn next_probe_delay(&self) -> Duration {
        let mut st = self.state.lock().await;
        let delay = st.probe_backoff;
        st.probe_backoff = (st.probe_backoff * 2).min(PROBE_BACKOFF_MAX);
        delay
    }

    /// The probe delay the next [`Self::next_probe_delay`] returns, or `None` while the state is locked.
    #[cfg(all(test, any(target_os = "macos", target_os = "windows")))]
    pub(crate) fn probe_backoff(&self) -> Option<Duration> {
        self.state.try_lock().ok().map(|st| st.probe_backoff)
    }

    /// Spawn the supervisor that executes deactivation decisions off the detection path: stop /
    /// restart the managed tools and launch the detached self-uninstall. Call once, after the
    /// tool run manager exists. No-op if already started.
    /// `uninstall_wanted` is set before the self-uninstall, so no Windows update or runtime install starts
    /// under it, and cleared again if the uninstaller cannot be launched; it is the agent's
    /// own, apart from an agent restart's. `launch_uninstall` is
    /// `platform::uninstall::spawn_detached_uninstall` outside tests.
    pub fn start(
        &self,
        tool_run_manager: ToolRunManager,
        os_update_installs: WindowsInstallsView,
        runtime_installs: InProgressView,
        uninstall_wanted: Latch,
        windows_restart: WindowsRestart,
        launch_uninstall: fn(&Path) -> anyhow::Result<()>,
    ) {
        let Some(mut commands) = self.commands_rx.lock().ok().and_then(|mut g| g.take()) else {
            return;
        };
        tokio::spawn(async move {
            while let Some(cmd) = commands.recv().await {
                match cmd {
                    DeactivationCommand::StopTools => {
                        if let Err(e) = tool_run_manager.stop_all().await {
                            error!(target: "deactivation", "failed to stop tools: {e:#}");
                        }
                    }
                    DeactivationCommand::RestartTools => {
                        if let Err(e) = tool_run_manager.restart_all().await {
                            error!(target: "deactivation", "failed to restart tools: {e:#}");
                        }
                    }
                    DeactivationCommand::Uninstall => {
                        uninstall_wanted.set();
                        if os_update_installs.is_active() {
                            info!(target: "deactivation", "self-uninstall waits for the Windows update install to finish");
                            while os_update_installs.is_active() {
                                tokio::time::sleep(OS_UPDATE_INSTALL_POLL).await;
                            }
                        }
                        if runtime_installs.is_active() {
                            info!(target: "deactivation", "self-uninstall waits for the runtime install to finish");
                            while runtime_installs.is_active() {
                                tokio::time::sleep(OS_UPDATE_INSTALL_POLL).await;
                            }
                        }
                        if windows_restart.is_pending() {
                            info!(target: "deactivation", "self-uninstall waits for the Windows restart the agent asked for");
                            while windows_restart.is_pending() {
                                tokio::time::sleep(OS_UPDATE_INSTALL_POLL).await;
                            }
                        }
                        if !Self::launch_self_uninstall(launch_uninstall).await {
                            uninstall_wanted.clear();
                        }
                    }
                }
            }
        });
    }

    /// Spawn the detached `openframe-client uninstall`, retrying since this is terminal. `false`
    /// when every attempt failed.
    async fn launch_self_uninstall(launch_uninstall: fn(&Path) -> anyhow::Result<()>) -> bool {
        let install_path = crate::service::Service::get_install_location();
        info!(target: "deactivation", "launching client self-uninstall");
        for attempt in 1..=UNINSTALL_SPAWN_ATTEMPTS {
            match launch_uninstall(&install_path) {
                Ok(()) => return true,
                Err(e) => {
                    error!(target: "deactivation", "self-uninstall launch attempt {attempt}/{UNINSTALL_SPAWN_ATTEMPTS} failed: {e:#}");
                    tokio::time::sleep(UNINSTALL_SPAWN_RETRY_DELAY).await;
                }
            }
        }
        error!(target: "deactivation", "self-uninstall could not be launched after {UNINSTALL_SPAWN_ATTEMPTS} attempts; package and OS updates go on");
        false
    }

    async fn record_gone(&self) {
        let now = Utc::now();
        let due = {
            let mut st = self.state.lock().await;
            if st.uninstall_triggered {
                return;
            }

            if st.gone_since.is_none() {
                st.gone_since = Some(now);
                save_marker(&self.secured_dir, now);
                warn!(
                    target: "deactivation",
                    reason = "backoff_started",
                    "First 410 Gone from gateway (tenant may be deleted); confirmed after {} consecutive",
                    STOP_TOOLS_AFTER_CONSECUTIVE
                );
            }
            st.consecutive_gone = st.consecutive_gone.saturating_add(1);

            if st.phase == Phase::Healthy && st.consecutive_gone >= STOP_TOOLS_AFTER_CONSECUTIVE {
                warn!(
                    target: "deactivation",
                    reason = "calls_stopped",
                    consecutive = st.consecutive_gone,
                    "Tenant gone confirmed; stopping all tools and gating outbound calls to a single backoff probe"
                );
                self.suspend(&mut st);
            } else if st.consecutive_gone == STOP_TOOLS_AFTER_CONSECUTIVE {
                warn!(
                    target: "deactivation",
                    reason = "calls_stopped",
                    consecutive = st.consecutive_gone,
                    "Tenant gone confirmed while calls were already paused"
                );
            }

            Self::uninstall_due(&st, now)
        };

        // Deadline reached — funnel through the shared entry point (after dropping the lock).
        if due {
            self.request_uninstall().await;
        }
    }

    async fn record_forbidden(&self) {
        let mut st = self.state.lock().await;
        if st.uninstall_triggered {
            return;
        }
        st.consecutive_forbidden = st.consecutive_forbidden.saturating_add(1);
        if st.phase == Phase::Healthy && st.consecutive_forbidden >= STOP_TOOLS_AFTER_CONSECUTIVE {
            warn!(
                target: "deactivation",
                reason = "forbidden_paused",
                consecutive = st.consecutive_forbidden,
                "Token endpoint keeps answering 403; stopping all tools and gating outbound calls to a single backoff probe"
            );
            self.suspend(&mut st);
        }
    }

    fn suspend(&self, st: &mut State) {
        st.phase = Phase::Suspended;
        st.probe_backoff = PROBE_BACKOFF_INITIAL;
        self.suspended.store(true, Ordering::Release);
        let _ = self.commands_tx.send(DeactivationCommand::StopTools);
    }

    async fn record_healthy(&self) {
        let mut st = self.state.lock().await;
        if st.uninstall_triggered {
            return;
        }

        let was_suspended = st.phase == Phase::Suspended;
        let had_marker = st.gone_since.is_some();

        st.consecutive_gone = 0;
        st.consecutive_forbidden = 0;
        st.gone_since = None;
        st.probe_backoff = PROBE_BACKOFF_INITIAL;
        if had_marker {
            remove_marker(&self.secured_dir);
        }

        if was_suspended {
            st.phase = Phase::Healthy;
            self.suspended.store(false, Ordering::Release);
            warn!(
                target: "deactivation",
                reason = "recovered",
                "Gateway healthy again; resuming outbound calls and restarting tools"
            );
            let _ = self.commands_tx.send(DeactivationCommand::RestartTools);
        } else if had_marker {
            info!(
                target: "deactivation",
                reason = "recovered",
                "Gateway healthy; cleared tenant-gone marker before tools were stopped"
            );
        }
    }

    /// Whether five 410s confirmed the tenant gone past [`UNINSTALL_AFTER`] and the post-restart grace; checked only on a fresh 410.
    fn uninstall_due(st: &State, now: DateTime<Utc>) -> bool {
        if st.consecutive_gone < STOP_TOOLS_AFTER_CONSECUTIVE {
            return false;
        }
        let Some(gone_since) = st.gone_since else {
            return false;
        };
        if now.signed_duration_since(gone_since)
            < chrono::Duration::seconds(UNINSTALL_AFTER.as_secs() as i64)
        {
            return false;
        }
        if st.process_started.elapsed() < POST_RESTART_GRACE {
            info!(
                target: "deactivation",
                reason = "grace_deferred",
                "Uninstall deadline reached but within post-restart grace; deferring self-uninstall"
            );
            return false;
        }
        true
    }

    /// Trigger the detached self-uninstall (idempotent). Public so every path funnels through the
    /// same supervisor: the 410 deadline above, or a future backend "decommission" message.
    pub async fn request_uninstall(&self) {
        {
            let mut st = self.state.lock().await;
            if st.uninstall_triggered {
                return;
            }
            st.uninstall_triggered = true;
        }
        error!(
            target: "deactivation",
            reason = "self_destroy_triggered",
            "Triggering client self-uninstall"
        );
        let _ = self.commands_tx.send(DeactivationCommand::Uninstall);
    }
}

fn marker_path(secured_dir: &Path) -> PathBuf {
    secured_dir.join(GONE_MARKER_FILE)
}

fn load_marker(secured_dir: &Path) -> Option<DateTime<Utc>> {
    let raw = std::fs::read_to_string(marker_path(secured_dir)).ok()?;
    match DateTime::parse_from_rfc3339(raw.trim()) {
        Ok(dt) => Some(dt.with_timezone(&Utc)),
        Err(e) => {
            // A corrupt marker silently resets the 24h clock — leave a trail.
            warn!(target: "deactivation", "Failed to parse tenant-gone marker '{}': {e:#}", raw.trim());
            None
        }
    }
}

fn save_marker(secured_dir: &Path, ts: DateTime<Utc>) {
    if let Err(e) = atomic_write(&marker_path(secured_dir), ts.to_rfc3339()) {
        warn!(target: "deactivation", "Failed to persist tenant-gone marker: {e:#}");
    }
}

fn remove_marker(secured_dir: &Path) {
    let path = marker_path(secured_dir);
    if path.exists() {
        if let Err(e) = std::fs::remove_file(&path) {
            warn!(target: "deactivation", "Failed to remove tenant-gone marker: {e:#}");
        }
    }
}

#[cfg(test)]
#[path = "deactivation_service_tests.rs"]
mod tests;
