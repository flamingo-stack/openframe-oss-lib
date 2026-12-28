use std::panic::AssertUnwindSafe;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant};

use anyhow::{anyhow, Result};
use futures::FutureExt;
use openframe_common::auth::shared_token;
use tokio::time::sleep;
use tracing::{debug, error, info, warn};

use crate::models::{Installation, InstalledTool, ToolRecordState};
use crate::platform::{system_service, DirectoryManager};
use crate::services::deactivation_service::DeactivationService;
use crate::services::tool_kill_service::ToolKillService;
use crate::services::tool_ops::ToolOps;
use crate::services::tool_restart_service::{RestartOutcome, ToolRestartService};
use crate::services::{
    AgentConfigurationService, InitialConfigurationService, InstalledToolsService,
    ToolCommandParamsResolver,
};

const MESH_TOOL_ID: &str = "meshcentral-agent";

/// Stable prefix shared by every control-channel failure line the agent emits ("Connection FAILED: ..." and "Connection FAILED (latest attempt): ...").
const FAILURE_MARKER: &str = "Connection FAILED";
/// Any of these proves a live, authenticated server session, so an agent build that renames or drops one line cannot turn every hourly reconnect into a heal.
const HEALTHY_MARKERS: [&str; 3] = [
    // Fork line at authState=3: the earliest proof of a session, present even when the server never acknowledges the core (the 2026-08-12 false positive).
    "Server fully authenticated",
    // Fork line agents <= 0.0.26 print on the server's CoreOk command.
    "Received CoreOk from server",
    // Upstream wording (unchanged since 2019) agents >= 0.0.27 print on that same command.
    "Server verified meshcore",
];

/// How often we scan the agent log.
const POLL_INTERVAL: Duration = Duration::from_secs(30);
/// How long an unresolved failure (no healthy connect logged since) may stand before we act.
const STUCK_DURATION: Duration = Duration::from_secs(10 * 60);
/// A live agent logs routine chatter far more often than hourly, so this much total silence means it is wedged or dead.
const SILENCE_DURATION: Duration = Duration::from_secs(90 * 60);
/// The agent reconnects hourly on token expiry and logs a healthy marker each time, but missing a single beat is normal and self-recovers (measured fleet-wide: median gap 55m, with a large cluster of healthy machines at ~110m), so allow two before assuming it holds no session.
const DISCONNECTED_DURATION: Duration = Duration::from_secs(3 * 60 * 60);
/// Base wait between heal attempts (restart, no-op, or failure), doubled per consecutive failed heal, so a server-side outage can't spin.
const ACTION_COOLDOWN: Duration = Duration::from_secs(60 * 60);
/// Cap on the exponential cooldown backoff, so heals that never restore health settle to a slow retry instead of hammering hourly forever.
const MAX_COOLDOWN_BACKOFF_SHIFT: u32 = 3;
/// After this many heals without a healthy marker, stop healing on the marker's absence alone: either the agent needs a reinstall or the marker itself has changed, and a rename must not turn into a fleet-wide restart loop.
const MAX_DISCONNECT_HEALS: u32 = 5;
/// How often the install itself is checked (binary present, service running); a process scan, so not every poll.
const INSTALL_CHECK_INTERVAL: Duration = Duration::from_secs(5 * 60);
/// Timeout for the /generate-msh fetch so an unresponsive server can't block the heal loop.
const HTTP_TIMEOUT: Duration = Duration::from_secs(30);
/// How far back to look for markers when seeding health state at startup.
const TAIL_BYTES: u64 = 64 * 1024;
/// Pause before respawning a watcher that exited or panicked.
const WATCHER_RESPAWN_DELAY: Duration = Duration::from_secs(60);
/// Tries, one poll apart, to align the mesh registration while an install or update that started first holds mesh.
const ALIGN_ATTEMPTS: u32 = 20;

#[derive(Clone)]
pub struct MeshSelfHealService {
    directory_manager: DirectoryManager,
    installed_tools: InstalledToolsService,
    tool_kill: ToolKillService,
    tool_restart: ToolRestartService,
    initial_config: InitialConfigurationService,
    agent_config: AgentConfigurationService,
    tool_ops: ToolOps,
    deactivation: Arc<DeactivationService>,
    http: reqwest::Client,
    token_key_free: bool,
    /// When the last reinstall was queued and how many were: a healthy agent does not reset it, so a quarantining antivirus cannot loop reinstalls.
    reinstalls: Arc<std::sync::Mutex<(Option<Instant>, u32)>>,
}

impl MeshSelfHealService {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        directory_manager: DirectoryManager,
        installed_tools: InstalledToolsService,
        tool_kill: ToolKillService,
        tool_restart: ToolRestartService,
        initial_config: InitialConfigurationService,
        agent_config: AgentConfigurationService,
        tool_ops: ToolOps,
        deactivation: Arc<DeactivationService>,
        http: reqwest::Client,
        token_key_free: bool,
    ) -> Self {
        Self {
            directory_manager,
            installed_tools,
            tool_kill,
            tool_restart,
            initial_config,
            agent_config,
            tool_ops,
            deactivation,
            http,
            token_key_free,
            reinstalls: Arc::default(),
        }
    }

    pub async fn run(&self) -> Result<()> {
        let this = self.clone();
        tokio::spawn(async move {
            // Un-caught, a panic dies silently (spawn swallows it, stderr isn't shipped) — capture it into tracing and respawn.
            let watch = async {
                loop {
                    match AssertUnwindSafe(this.clone().watch()).catch_unwind().await {
                        Ok(()) => error!(
                            "mesh self-heal watcher exited unexpectedly — respawning in {}s",
                            WATCHER_RESPAWN_DELAY.as_secs()
                        ),
                        Err(panic) => error!(
                            "mesh self-heal watcher panicked: {} — respawning in {}s",
                            panic_message(&*panic),
                            WATCHER_RESPAWN_DELAY.as_secs()
                        ),
                    }
                    sleep(WATCHER_RESPAWN_DELAY).await;
                }
            };
            tokio::join!(this.align_token_key(POLL_INTERVAL), watch);
        });
        Ok(())
    }

    async fn watch(self) {
        let log_path = self
            .directory_manager
            .app_support_dir()
            .join(MESH_TOOL_ID)
            .join(format!("{MESH_TOOL_ID}.log"));

        info!(
            "mesh self-heal watcher started (log: {})",
            log_path.display()
        );

        // Start at EOF so stale history can't arm detection, but seed health from the tail to catch an already-wedged agent.
        let mut offset: u64 = tokio::fs::metadata(&log_path)
            .await
            .map(|m| m.len())
            .unwrap_or(0);
        let mut last_marker_healthy = last_marker_in_tail(&log_path).await.unwrap_or(true);
        let mut stuck_since: Option<Instant> = if last_marker_healthy {
            None
        } else {
            Some(Instant::now())
        };
        let mut last_action: Option<Instant> = None;
        let mut last_activity = seed_last_activity(&log_path).await;
        // The tail says whether the last marker was healthy, not when — so claim no positive proof yet and let the grace window below run before acting on it.
        let mut last_healthy: Option<Instant> = None;
        let mut watching_since = Instant::now();
        let mut failed_heals: u32 = 0;
        let mut was_suspended = false;
        let mut last_install_check = Instant::now();

        loop {
            let sleep_started = Instant::now();
            sleep(POLL_INTERVAL).await;

            // Suspended: agent is stopped and the gateway refuses /generate-msh — don't hammer it.
            if self.deactivation.is_suspended() {
                was_suspended = true;
                continue;
            }

            // Reactivation: every timer aged through the suspension, so restart them rather than heal an agent that is only now coming back.
            if std::mem::take(&mut was_suspended) {
                stuck_since = None;
                last_activity = Instant::now();
                last_healthy = None;
                watching_since = Instant::now();
            }

            // The sleep alone overran by far ⇒ the host was suspended (Instant counts suspend on Windows) — discard timers measured across it.
            if sleep_started.elapsed() > POLL_INTERVAL * 5 {
                stuck_since = None;
                last_activity = Instant::now();
                // Suspend time counts toward the disconnect window too, so restart its grace period rather than blaming the agent for the nap.
                last_healthy = None;
                watching_since = Instant::now();
            }

            match read_new_lines(&log_path, &mut offset).await {
                Ok(lines) => {
                    if !lines.is_empty() {
                        last_activity = Instant::now();
                    }
                    for line in &lines {
                        if is_healthy_line(line) {
                            stuck_since = None;
                            last_action = None;
                            last_marker_healthy = true;
                            last_healthy = Some(Instant::now());
                            failed_heals = 0;
                        } else if line.contains(FAILURE_MARKER) {
                            stuck_since.get_or_insert_with(Instant::now);
                            last_marker_healthy = false;
                        }
                    }
                }
                Err(e) => {
                    debug!("mesh self-heal: cannot read {}: {e}", log_path.display());
                }
            }

            // Agent is being replaced by an update or a queued reinstall — drop stale history so we don't restart it afterwards.
            if self.tool_ops.is_busy(MESH_TOOL_ID) || self.reinstall_queued().await {
                stuck_since = None;
                last_activity = Instant::now();
                last_healthy = None;
                watching_since = Instant::now();
                continue;
            }

            if let Some(t) = last_action {
                if t.elapsed() < cooldown_for(failed_heals) {
                    continue;
                }
            }

            let mut service_stopped = false;
            if last_install_check.elapsed() >= INSTALL_CHECK_INTERVAL {
                last_install_check = Instant::now();
                match self.install_fault().await {
                    Some(InstallFault::Broken(fault)) => {
                        last_action = Some(Instant::now());
                        self.queue_reinstall(&fault).await;
                        continue;
                    }
                    Some(InstallFault::ServiceStopped) => service_stopped = true,
                    None => {}
                }
            }

            let stuck = stuck_since.is_some_and(|t| t.elapsed() >= STUCK_DURATION);
            let silent = last_activity.elapsed() >= SILENCE_DURATION;
            let disconnected = failed_heals < MAX_DISCONNECT_HEALS
                && is_disconnected(last_healthy.map(|t| t.elapsed()), watching_since.elapsed());
            let msh_missing_serverid = self.current_msh_missing_serverid().await;

            let reason = if service_stopped {
                Some("the agent service is not running".to_string())
            } else if msh_missing_serverid {
                Some("current .msh is missing or has no ServerID (agent cannot authenticate the server)".to_string())
            } else if stuck {
                Some(format!(
                    "no successful connect within {}s",
                    STUCK_DURATION.as_secs()
                ))
            } else if silent {
                Some(format!(
                    "silent for {}s (last_marker_healthy={last_marker_healthy})",
                    last_activity.elapsed().as_secs()
                ))
            } else if disconnected {
                Some(format!(
                    "log is active but no healthy marker for {}s — agent holds no server session",
                    last_healthy
                        .map(|t| t.elapsed())
                        .unwrap_or_else(|| watching_since.elapsed())
                        .as_secs()
                ))
            } else {
                None
            };

            if let Some(reason) = reason {
                // Arm the cooldown before acting so no outcome (busy, error, no-op) can spin the loop.
                last_action = Some(Instant::now());
                self.heal(&reason).await;
                stuck_since = None;
                last_activity = Instant::now();
                // Deliberately not resetting last_healthy: the restart has to earn its success by producing a healthy marker, or the next pass escalates.
                failed_heals = failed_heals.saturating_add(1);
                if failed_heals == MAX_DISCONNECT_HEALS {
                    error!("mesh self-heal: {failed_heals} heals have not restored a server session — no longer healing on a missing healthy marker alone; the agent likely needs a reinstall");
                } else if failed_heals > 1 {
                    warn!(
                        "mesh self-heal: {failed_heals} consecutive heals have not restored a server session — backing off to {}s",
                        cooldown_for(failed_heals).as_secs()
                    );
                }
            }
        }
    }

    /// Single heal path for every unhealthy branch: refresh the .msh, then restart so the agent re-imports it; an agent that cannot be started is reinstalled.
    async fn heal(&self, reason: &str) {
        warn!("meshcentral-agent unhealthy: {reason} — refreshing .msh and restarting the agent");
        match self.try_refresh_msh().await {
            Ok(true) => info!("mesh self-heal: refreshed .msh (NodeID preserved)"),
            Ok(false) => debug!("mesh self-heal: .msh already current"),
            Err(e) => error!("mesh self-heal: .msh refresh failed (restarting anyway): {e:#}"),
        }
        // Before the restart: a disabled macOS job "starts" without error and never runs
        self.enable_disabled_service().await;
        let Err(e) = self.restart_agent().await else {
            return;
        };
        // A restart cut short by sleep or a slow boot needs no reinstall
        error!("mesh self-heal: agent restart failed, trying once more: {e:#}");
        let Err(e) = self.restart_agent().await else {
            return;
        };
        error!("mesh self-heal: agent restart failed again: {e:#}");
        self.queue_reinstall(&format!(
            "{reason}, and the agent could not be started: {e:#}"
        ))
        .await;
    }

    /// Restart through the shared guarded flow; a missing registry entry degrades to a process kill so the OS supervisor can relaunch.
    async fn restart_agent(&self) -> Result<()> {
        match self.tool_restart.restart_guarded(MESH_TOOL_ID).await? {
            RestartOutcome::Restarted => info!("mesh self-heal: agent restarted"),
            RestartOutcome::Busy => info!(
                "mesh self-heal: meshcentral-agent busy with another operation — skipping restart"
            ),
            RestartOutcome::NotInstalled => {
                warn!("mesh self-heal: meshcentral-agent not in registry — falling back to a process kill");
                if let Err(e) = self.tool_kill.stop_tool(MESH_TOOL_ID).await {
                    error!("mesh self-heal: fallback kill failed: {e:#}");
                }
            }
        }
        Ok(())
    }

    /// Retried while mesh is busy, as the install and update listeners start first.
    async fn align_token_key(&self, pause: Duration) {
        for _ in 0..ALIGN_ATTEMPTS {
            if self.try_align_token_key().await {
                return;
            }
            sleep(pause).await;
        }
        warn!("meshcentral-agent stayed busy, its service registration is left as is until the next start");
    }

    /// The mesh service registration carries the token key unless token-key-free is on; a change restarts mesh. False while mesh is busy.
    async fn try_align_token_key(&self) -> bool {
        let Some(tool) = self.mesh_record(ToolRecordState::Installed).await else {
            return true;
        };
        let Installation::Service { service_name, .. } = &tool.installation else {
            return true;
        };
        let changed = {
            let Ok(_lock) = self.tool_ops.try_lock(MESH_TOOL_ID) else {
                return false;
            };
            system_service::set_service_arg(
                service_name,
                &self.directory_manager.get_tool_folder(MESH_TOOL_ID),
                ToolCommandParamsResolver::OPENFRAME_SECRET_FLAG,
                shared_token::KEY,
                !self.token_key_free,
            )
        };
        match changed {
            Ok(true) => {
                info!(
                    "mesh service registration updated for token-key-free={}, restarting the agent",
                    self.token_key_free
                );
                if let Err(e) = self.restart_agent().await {
                    error!("mesh: restart after the registration change failed: {e:#}");
                }
            }
            Ok(false) => {}
            Err(e) => error!("mesh: cannot update the service registration: {e:#}"),
        }
        true
    }

    /// A broken install a restart cannot fix (binary gone, service running another copy) or that no log line reports (service stopped).
    async fn install_fault(&self) -> Option<InstallFault> {
        let tool = self.mesh_record(ToolRecordState::Installed).await?;
        let path = self
            .directory_manager
            .get_tool_executable_path(MESH_TOOL_ID, tool.installation.executable_path());
        if !self
            .directory_manager
            .tool_artifact_present(&path, tool.installation.is_gui_app())
            .await
        {
            return Some(InstallFault::Broken(format!(
                "executable missing at {}",
                path.display()
            )));
        }
        let Installation::Service { service_name, .. } = &tool.installation else {
            return None;
        };
        // A service pointed at another copy (e.g. MeshAgent.exe) never reads our .msh, so it has no ServerID
        if let Some(registered) = system_service::service_executable(service_name).await {
            // Canonical form, so an 8.3 name, `/` or a `\\?\` prefix is not read as another exe
            let same = match (
                tokio::fs::canonicalize(&registered).await,
                tokio::fs::canonicalize(&path).await,
            ) {
                (Ok(a), Ok(b)) => a == b,
                _ => registered
                    .to_string_lossy()
                    .eq_ignore_ascii_case(&path.to_string_lossy()),
            };
            if !same {
                return Some(InstallFault::Broken(format!(
                    "service {service_name} runs {}, not {}",
                    registered.display(),
                    path.display()
                )));
            }
        }
        if !self.tool_kill.is_installed_tool_running(&tool).await {
            return Some(InstallFault::ServiceStopped);
        }
        None
    }

    /// A service an admin or a tool set to Disabled can never start; only self-heal turns it back on.
    async fn enable_disabled_service(&self) {
        let Some(tool) = self.mesh_record(ToolRecordState::Installed).await else {
            return;
        };
        let Installation::Service { service_name, .. } = &tool.installation else {
            return;
        };
        match system_service::enable_if_disabled(service_name).await {
            Ok(true) => warn!("mesh self-heal: service {service_name} was disabled — set it back to automatic start"),
            Ok(false) => {}
            Err(e) => error!("mesh self-heal: cannot enable service {service_name}: {e:#}"),
        }
    }

    async fn reinstall_queued(&self) -> bool {
        self.mesh_record(ToolRecordState::Installing)
            .await
            .is_some_and(|t| t.pending_install.is_some())
    }

    /// The Mesh record when it is in `state`; a read error counts as no record.
    async fn mesh_record(&self, state: ToolRecordState) -> Option<InstalledTool> {
        let tool = self
            .installed_tools
            .get_by_tool_agent_id(MESH_TOOL_ID)
            .await;
        tool.ok().flatten().filter(|t| t.state == state)
    }

    /// Hands a reinstall to ToolInstallRetryService: the record goes Installing with its kept install message set to reinstall.
    async fn queue_reinstall(&self, fault: &str) {
        let Ok(_lock) = self.tool_ops.try_lock(MESH_TOOL_ID) else {
            info!("mesh self-heal: meshcentral-agent busy — reinstall not queued ({fault})");
            return;
        };
        let Some(tool) = self.mesh_record(ToolRecordState::Installed).await else {
            return;
        };
        let (last, count) = *self.reinstalls.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(wait) = last.and_then(|t| cooldown_for(count - 1).checked_sub(t.elapsed())) {
            warn!(
                "mesh self-heal: {fault} — reinstall {} backed off for {}s more",
                count + 1,
                wait.as_secs()
            );
            return;
        }
        let Some(install) = tool.pending_install else {
            error!("mesh self-heal: {fault}, but no install message is saved — the agent needs a reinstall from the server");
            return;
        };
        match self
            .installed_tools
            .mark_reinstall(MESH_TOOL_ID, install)
            .await
        {
            Ok(_) => {
                *self.reinstalls.lock().unwrap_or_else(|e| e.into_inner()) =
                    (Some(Instant::now()), count.saturating_add(1));
                warn!("mesh self-heal: {fault} — reinstall queued");
            }
            Err(e) => {
                error!("mesh self-heal: {fault}, and the reinstall could not be queued: {e:#}")
            }
        }
    }

    /// Refresh the .msh from /generate-msh; returns true when it was rewritten.
    async fn try_refresh_msh(&self) -> Result<bool> {
        // Resolve the target path first: it fails fast when the tool isn't installed, before any network call.
        let msh_path = self.mesh_msh_path().await?;

        let host = self.initial_config.get_server_url()?;
        let url = format!("https://{host}/tools/agent/meshcentral-server/generate-msh?host={host}");

        let token = self.agent_config.get_access_token().await?;
        let resp = self
            .http
            .get(&url)
            .timeout(HTTP_TIMEOUT)
            .header("Authorization", format!("Bearer {token}"))
            .send()
            .await?;
        if !resp.status().is_success() {
            return Err(anyhow!("/generate-msh returned HTTP {}", resp.status()));
        }
        let body = resp.text().await?;
        let new_mesh = parse_msh_field(&body, "MeshID");
        let new_server = parse_msh_field(&body, "ServerID");
        if new_mesh.is_none() && new_server.is_none() {
            return Err(anyhow!(
                "/generate-msh response has neither MeshID nor ServerID"
            ));
        }

        let current = tokio::fs::read_to_string(&msh_path).await.ok();
        let cur_mesh = current
            .as_deref()
            .and_then(|s| parse_msh_field(s, "MeshID"));
        let cur_server = current
            .as_deref()
            .and_then(|s| parse_msh_field(s, "ServerID"));

        let mesh_changed = new_mesh.is_some() && cur_mesh != new_mesh;
        let server_changed = new_server.is_some() && cur_server != new_server;
        if !mesh_changed && !server_changed {
            let server = current
                .as_deref()
                .and_then(|s| parse_msh_field(s, "MeshServer"))
                .unwrap_or_else(|| "<none>".to_string());
            info!("mesh self-heal: .msh already current (MeshServer={server})");
            return Ok(false);
        }

        info!(
            "mesh self-heal: rewriting {} (mesh_changed={}, serverid {} -> {})",
            msh_path.display(),
            mesh_changed,
            if cur_server.is_some() {
                "present"
            } else {
                "missing"
            },
            if new_server.is_some() {
                "present"
            } else {
                "missing"
            }
        );

        let tmp_path = msh_path.with_extension("msh.tmp");
        if let Some(parent) = msh_path.parent() {
            tokio::fs::create_dir_all(parent).await?;
        }
        tokio::fs::write(&tmp_path, body.as_bytes()).await?;
        tokio::fs::rename(&tmp_path, &msh_path).await?;
        Ok(true)
    }

    /// Unhealthy when the tool is fully installed but its .msh is absent, unreadable, or lacks a ServerID.
    async fn current_msh_missing_serverid(&self) -> bool {
        if self.mesh_record(ToolRecordState::Installed).await.is_none() {
            return false;
        }
        let msh_path = match self.find_existing_msh().await {
            Ok(Some(p)) => p,
            Ok(None) => {
                warn!("mesh self-heal: no .msh file found for {MESH_TOOL_ID}");
                return true;
            }
            // Transient scan error: stay passive rather than bounce a possibly healthy agent.
            Err(e) => {
                debug!("mesh self-heal: cannot scan for .msh: {e:#}");
                return false;
            }
        };
        match tokio::fs::read_to_string(&msh_path).await {
            Ok(s) => parse_msh_field(&s, "ServerID").is_none(),
            Err(e) => {
                warn!("mesh self-heal: cannot read {}: {e:#}", msh_path.display());
                true
            }
        }
    }

    /// Existing .msh, or the path the agent itself imports (`<exe>.msh`) so a missing file can be recreated.
    async fn mesh_msh_path(&self) -> Result<PathBuf> {
        if let Some(p) = self.find_existing_msh().await? {
            return Ok(p);
        }
        let tool = self
            .installed_tools
            .get_by_tool_agent_id(MESH_TOOL_ID)
            .await?
            .ok_or_else(|| anyhow!("{MESH_TOOL_ID} is not installed"))?;
        let exe = self
            .directory_manager
            .get_tool_executable_path(MESH_TOOL_ID, tool.installation.executable_path());
        Ok(exe.with_extension("msh"))
    }

    async fn find_existing_msh(&self) -> Result<Option<PathBuf>> {
        let dir = self.directory_manager.app_support_dir().join(MESH_TOOL_ID);
        let mut rd = match tokio::fs::read_dir(&dir).await {
            Ok(rd) => rd,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
            Err(e) => return Err(e.into()),
        };
        while let Some(entry) = rd.next_entry().await? {
            let p = entry.path();
            if p.extension().and_then(|e| e.to_str()) == Some("msh") {
                return Ok(Some(p));
            }
        }
        Ok(None)
    }
}

#[derive(Debug)]
enum InstallFault {
    /// Only a reinstall repairs it: the executable is gone, or the service runs another one.
    Broken(String),
    ServiceStopped,
}

fn panic_message(payload: &(dyn std::any::Any + Send)) -> &str {
    payload
        .downcast_ref::<&str>()
        .copied()
        .or_else(|| payload.downcast_ref::<String>().map(String::as_str))
        .unwrap_or("<non-string panic payload>")
}

fn parse_msh_field(msh: &str, key: &str) -> Option<String> {
    let prefix = format!("{key}=");
    msh.lines()
        .find_map(|l| {
            l.trim()
                .strip_prefix(prefix.as_str())
                .map(|v| v.trim().to_string())
        })
        .filter(|v| !v.is_empty())
}

fn is_healthy_line(line: &str) -> bool {
    HEALTHY_MARKERS.iter().any(|m| line.contains(m))
}

/// Positive-health check: healthy means a recent healthy marker, not merely the absence of a failing one, so an agent whose log stays busy without ever connecting is still caught.
/// Before the first marker is ever seen, the watcher's own uptime supplies the grace window, so a fresh start can't fire immediately.
fn is_disconnected(since_last_healthy: Option<Duration>, watched_for: Duration) -> bool {
    since_last_healthy.unwrap_or(watched_for) >= DISCONNECTED_DURATION
}

/// Exponential backoff on heals that keep failing to restore a session, capped so the retry stays regular instead of drifting to never.
fn cooldown_for(failed_heals: u32) -> Duration {
    ACTION_COOLDOWN * 2u32.pow(failed_heals.min(MAX_COOLDOWN_BACKOFF_SHIFT))
}

/// Seed the silence timer from the log's mtime so an already-silent agent isn't granted a fresh window on client restart; a recent boot (Instant underflow) falls back to now.
/// Staleness credit is capped below SILENCE_DURATION so at least STUCK_DURATION of live, monotonically-measured silence is observed before the branch can fire (also bounds wall-clock/NTP skew in mtime).
async fn seed_last_activity(path: &Path) -> Instant {
    let now = Instant::now();
    let max_credit = SILENCE_DURATION.saturating_sub(STUCK_DURATION);
    tokio::fs::metadata(path)
        .await
        .ok()
        .and_then(|m| m.modified().ok())
        .and_then(|mtime| mtime.elapsed().ok())
        .and_then(|stale_for| now.checked_sub(stale_for.min(max_credit)))
        .unwrap_or(now)
}

/// Health of the last marker within the log tail: Some(true)=healthy, Some(false)=failing, None=no marker found.
async fn last_marker_in_tail(path: &Path) -> Option<bool> {
    use tokio::io::{AsyncReadExt, AsyncSeekExt, SeekFrom};

    let mut file = tokio::fs::File::open(path).await.ok()?;
    let len = file.metadata().await.ok()?.len();
    file.seek(SeekFrom::Start(len.saturating_sub(TAIL_BYTES)))
        .await
        .ok()?;
    let mut buf = Vec::new();
    file.read_to_end(&mut buf).await.ok()?;

    let mut last = None;
    for line in String::from_utf8_lossy(&buf).lines() {
        if is_healthy_line(line) {
            last = Some(true);
        } else if line.contains(FAILURE_MARKER) {
            last = Some(false);
        }
    }
    last
}

async fn read_new_lines(path: &Path, offset: &mut u64) -> Result<Vec<String>> {
    use tokio::io::{AsyncReadExt, AsyncSeekExt, SeekFrom};

    let mut file = tokio::fs::File::open(path).await?;
    let len = file.metadata().await?.len();
    if len < *offset {
        *offset = 0;
    }
    if len == *offset {
        return Ok(Vec::new());
    }

    file.seek(SeekFrom::Start(*offset)).await?;
    let mut buf = Vec::new();
    file.read_to_end(&mut buf).await?;

    let consume = match buf.iter().rposition(|&b| b == b'\n') {
        Some(i) => i + 1,
        None => return Ok(Vec::new()),
    };
    *offset += consume as u64;

    Ok(String::from_utf8_lossy(&buf[..consume])
        .lines()
        .map(|s| s.to_string())
        .collect())
}

#[cfg(test)]
#[path = "mesh_self_heal_service_tests.rs"]
mod tests;
