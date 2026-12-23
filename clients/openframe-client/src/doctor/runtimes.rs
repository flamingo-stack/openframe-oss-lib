use std::fs::{File, OpenOptions, TryLockError};
use std::future::Future;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use tracing::{info, warn};

use super::healing::{self, HealOutcome, HealResult};
use super::{CheckCategory, CheckResult, Remediation};
use crate::models::Feature;
use crate::platform::DirectoryManager;
use crate::services::agent_work::RestartSignals;
use crate::services::feature_flags_service::FeatureFlagsService;
use crate::services::result_store::now_secs;
use crate::utils::fs::{atomic_write, read_json_or_quarantine, JsonFile};
use crate::utils::in_progress::{InProgress, InProgressGuard};

const RECORD_FILE: &str = "runtime_installs.json";
const FAILURES_BEFORE_DAILY: u32 = 3;
const DAILY_SECS: u64 = 24 * 60 * 60;
const CHECK_SECS: u64 = 60 * 60;
const MAX_START_DELAY_SECS: u64 = 15 * 60;
// The boot time is read off the clock, so it moves a little between reads.
const BOOT_DRIFT_SECS: u64 = 60;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
struct Failures {
    count: u32,
    last_at: u64,
}

/// Why a missing runtime is not installed again yet.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
enum Hold {
    Failed(Failures),
    AwaitingRestart { booted_at: u64 },
    Unsupported { build: String },
}

#[derive(Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
struct Record {
    #[serde(default)]
    webview2: Option<Hold>,
    #[serde(default)]
    dotnet48: Option<Hold>,
}

impl Record {
    fn slot(&mut self, remediation: Remediation) -> &mut Option<Hold> {
        match remediation {
            Remediation::InstallWebview2 => &mut self.webview2,
            Remediation::InstallDotnet48 => &mut self.dotnet48,
        }
    }
}

/// What changes only when Windows restarts; a hold taken under it stands until then.
struct WindowsBoot {
    at: u64,
    build: String,
}

impl WindowsBoot {
    fn current() -> Self {
        Self {
            at: sysinfo::System::boot_time(),
            build: crate::platform::os_version::current().build.clone(),
        }
    }
}

/// What an install by the running agent yields to, and what it holds so that nothing cuts it off.
#[derive(Clone)]
pub(crate) struct AgentGates {
    pub signals: RestartSignals,
    pub package_upgrades: InProgress,
    pub installs: InProgress,
    pub suspended: Arc<dyn Fn() -> bool + Send + Sync>,
}

impl AgentGates {
    fn admit(&self) -> Option<(InProgressGuard, InProgressGuard)> {
        let running = (self.package_upgrades.begin(), self.installs.begin());
        (!self.signals.pending() && !(self.suspended)()).then_some(running)
    }
}

#[derive(Clone, Copy)]
enum Caller<'a> {
    Command,
    Agent(&'a AgentGates),
}

pub(crate) fn checks() -> Vec<CheckResult> {
    checks_for(saved_chocolatey_flag())
}

pub(crate) async fn heal(results: &[CheckResult]) -> Vec<HealResult> {
    if !saved_chocolatey_flag() {
        return healing::heal(results).await;
    }
    heal_recorded(
        DirectoryManager::new().secured_dir(),
        &healing::pending(results),
        Caller::Command,
        healing::heal_one,
    )
    .await
}

pub(crate) async fn heal_on_start(secured: PathBuf, chocolatey_enabled: bool, gates: AgentGates) {
    let (secured, gates) = (secured.as_path(), &gates);
    on_start(
        chocolatey_enabled,
        start_delay(),
        || remove_leftovers_unless_installing(secured),
        || healing::pending(&checks_for(true)),
        |remediations| async move {
            heal_recorded(
                secured,
                &remediations,
                Caller::Agent(gates),
                healing::heal_one,
            )
            .await;
        },
    )
    .await;
}

/// Leftovers go whatever the flag says; with it on, a missing runtime is tried every hour.
async fn on_start<H: Future<Output = ()>>(
    enabled: bool,
    delay: Duration,
    remove_leftovers: impl FnOnce(),
    missing: impl Fn() -> Vec<Remediation>,
    heal: impl Fn(Vec<Remediation>) -> H,
) {
    remove_leftovers();
    if !enabled || missing().is_empty() {
        return;
    }
    info!(
        delay_secs = delay.as_secs(),
        "Runtimes missing, installing them after a random delay"
    );
    tokio::time::sleep(delay).await;
    loop {
        let remediations = missing();
        if remediations.is_empty() {
            return;
        }
        heal(remediations).await;
        tokio::time::sleep(Duration::from_secs(CHECK_SECS)).await;
    }
}

fn remove_leftovers_unless_installing(secured: &Path) {
    if healing::leftover_installers(secured).is_empty() {
        return;
    }
    match lock(&secured.join(RECORD_FILE)) {
        Ok(Some(_lock)) => remove_leftover_installers(secured),
        Ok(None) => {}
        Err(e) => warn!("Cannot remove leftover runtime installers: {:#}", e),
    }
}

fn checks_for(chocolatey_enabled: bool) -> Vec<CheckResult> {
    let mut results: Vec<CheckResult> = check_webview2_runtime().into_iter().collect();
    if chocolatey_enabled {
        results.extend(check_dotnet_framework());
    }
    results
}

fn saved_chocolatey_flag() -> bool {
    // Neither runtime exists off Windows, so the flags file is not read there.
    cfg!(windows)
        && FeatureFlagsService::load_saved(&DirectoryManager::new())
            .flags()
            .is_enabled(Feature::Chocolatey)
}

async fn heal_recorded<F: Future<Output = HealResult>>(
    secured: &Path,
    remediations: &[Remediation],
    caller: Caller<'_>,
    install: impl Fn(Remediation) -> F,
) -> Vec<HealResult> {
    if remediations.is_empty() {
        return Vec::new();
    }
    let path = &secured.join(RECORD_FILE);
    let _lock = match lock(path) {
        Ok(Some(lock)) => lock,
        Ok(None) => {
            info!("Doctor healing: skipped, another OpenFrame process is installing");
            return each(remediations, || HealOutcome::StillRunning);
        }
        Err(e) => {
            warn!("Doctor healing: skipped: {:#}", e);
            return each(remediations, || HealOutcome::Failed(format!("{e:#}")));
        }
    };
    remove_leftover_installers(secured);
    let boot = WindowsBoot::current();

    let mut heals = Vec::new();
    for &remediation in remediations {
        let hold = match load(path) {
            Ok(mut record) => record.slot(remediation).take(),
            Err(e) => {
                warn!(?remediation, "Doctor healing: skipped: {:#}", e);
                heals.push(HealResult {
                    remediation,
                    outcome: HealOutcome::Failed(format!("{e:#}")),
                });
                continue;
            }
        };
        if let Some(outcome) = held(hold.as_ref(), &boot) {
            info!(
                ?remediation,
                ?hold,
                "Doctor healing: skipped, nothing changes before Windows restarts"
            );
            heals.push(HealResult {
                remediation,
                outcome,
            });
            continue;
        }
        if healing::installer_running(remediation, secured) {
            info!(
                ?remediation,
                "Doctor healing: skipped, its installer is still running"
            );
            heals.push(HealResult {
                remediation,
                outcome: HealOutcome::StillRunning,
            });
            continue;
        }
        let _running = match caller {
            Caller::Command => None,
            Caller::Agent(_) if resting(hold.as_ref(), now_secs()) => {
                info!(
                    ?remediation,
                    ?hold,
                    "Doctor healing: skipped, failed too often today"
                );
                continue;
            }
            Caller::Agent(gates) => match gates.admit() {
                Some(running) => Some(running),
                None => {
                    info!(
                        ?remediation,
                        "Doctor healing: skipped, the agent is suspended or about to restart, update or uninstall"
                    );
                    continue;
                }
            },
        };

        let heal = install(remediation).await;
        save(
            path,
            remediation,
            settled(hold, &heal.outcome, now_secs(), &boot),
        );
        heals.push(heal);
    }
    heals
}

fn each(remediations: &[Remediation], outcome: impl Fn() -> HealOutcome) -> Vec<HealResult> {
    remediations
        .iter()
        .map(|&remediation| HealResult {
            remediation,
            outcome: outcome(),
        })
        .collect()
}

fn lock(path: &Path) -> Result<Option<File>> {
    let lock_path = path.with_extension("lock");
    if let Some(parent) = lock_path.parent() {
        std::fs::create_dir_all(parent)
            .with_context(|| format!("cannot create {}", parent.display()))?;
    }
    let file = OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(&lock_path)
        .with_context(|| format!("cannot open {}", lock_path.display()))?;
    match file.try_lock() {
        Ok(()) => Ok(Some(file)),
        Err(TryLockError::WouldBlock) => Ok(None),
        Err(TryLockError::Error(e)) => {
            Err(e).with_context(|| format!("cannot lock {}", lock_path.display()))
        }
    }
}

fn remove_leftover_installers(secured: &Path) {
    for leftover in healing::leftover_installers(secured) {
        match std::fs::remove_file(&leftover) {
            Ok(()) => info!(path = %leftover.display(), "Removed a leftover runtime installer"),
            Err(e) => info!(path = %leftover.display(), "Leftover runtime installer kept: {}", e),
        }
    }
}

fn resting(hold: Option<&Hold>, now: u64) -> bool {
    matches!(hold, Some(Hold::Failed(failures))
        if failures.count >= FAILURES_BEFORE_DAILY
            && now
                .checked_sub(failures.last_at)
                .is_some_and(|age| age < DAILY_SECS))
}

/// The outcome an earlier try still stands for.
fn held(hold: Option<&Hold>, boot: &WindowsBoot) -> Option<HealOutcome> {
    match hold? {
        Hold::AwaitingRestart { booted_at } if booted_at.abs_diff(boot.at) <= BOOT_DRIFT_SECS => {
            Some(HealOutcome::RestartRequired)
        }
        Hold::Unsupported { build } if *build == boot.build => Some(HealOutcome::Unsupported),
        _ => None,
    }
}

fn settled(
    hold: Option<Hold>,
    outcome: &HealOutcome,
    now: u64,
    boot: &WindowsBoot,
) -> Option<Hold> {
    match outcome {
        HealOutcome::Healed => None,
        HealOutcome::RestartRequired => Some(Hold::AwaitingRestart { booted_at: boot.at }),
        HealOutcome::Unsupported => Some(Hold::Unsupported {
            build: boot.build.clone(),
        }),
        HealOutcome::StillRunning => hold,
        HealOutcome::Failed(_) => {
            let count = match hold {
                Some(Hold::Failed(failures)) => failures.count,
                _ => 0,
            };
            Some(Hold::Failed(Failures {
                count: count.saturating_add(1),
                last_at: now,
            }))
        }
    }
}

fn load(path: &Path) -> Result<Record> {
    match read_json_or_quarantine(path).context("cannot read the runtime install record")? {
        JsonFile::Parsed(record) => Ok(record),
        JsonFile::Missing | JsonFile::Corrupt => Ok(Record::default()),
    }
}

fn save(path: &Path, remediation: Remediation, hold: Option<Hold>) {
    let saved = load(path).and_then(|mut record| {
        *record.slot(remediation) = hold;
        atomic_write(path, serde_json::to_vec_pretty(&record)?)
    });
    if let Err(e) = saved {
        warn!(path = %path.display(), ?remediation, "Failed to record the runtime install result: {:#}", e);
    }
}

fn start_delay() -> Duration {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |elapsed| u64::from(elapsed.subsec_nanos()));
    Duration::from_secs(nanos % (MAX_START_DELAY_SECS + 1))
}

// Detect the Edge WebView2 Runtime (required by the Tauri chat window) via its EdgeUpdate registry version.
#[cfg(windows)]
pub(crate) fn check_webview2_runtime() -> Option<CheckResult> {
    use crate::platform::webview2::webview2_version;
    use winreg::enums::{HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE};

    Some(match (webview2_version(HKEY_LOCAL_MACHINE), webview2_version(HKEY_CURRENT_USER)) {
        (Some(v), _) => CheckResult::pass(
            CheckCategory::Runtime,
            &format!("Runtime: WebView2 Runtime {} installed machine-wide", v),
        ),
        (None, Some(v)) => CheckResult::warn(
            CheckCategory::Runtime,
            &format!("Runtime: WebView2 Runtime {} installed per-user only", v),
            "A per-user WebView2 install is unavailable to other accounts on this machine and cannot be \
             verified by the OpenFrame agent, so the chat window may fail to launch. \
             A machine-wide install is required.",
        )
        .with_remediation(Remediation::InstallWebview2),
        (None, None) => CheckResult::warn(
            CheckCategory::Runtime,
            "Runtime: WebView2 Runtime not installed",
            "The OpenFrame chat window requires the Microsoft Edge WebView2 Runtime and will not launch without it. \
             Install the Evergreen WebView2 Runtime from \
             https://developer.microsoft.com/microsoft-edge/webview2/.",
        )
        .with_remediation(Remediation::InstallWebview2),
    })
}

#[cfg(not(windows))]
pub(crate) fn check_webview2_runtime() -> Option<CheckResult> {
    None
}

fn check_dotnet_framework() -> Option<CheckResult> {
    crate::platform::dotnet_framework::dotnet_release().map(dotnet_framework_result)
}

fn dotnet_framework_result(release: u32) -> CheckResult {
    use crate::platform::dotnet_framework::DOTNET_4_8_RELEASE;

    if release >= DOTNET_4_8_RELEASE {
        return CheckResult::pass(
            CheckCategory::Runtime,
            "Runtime: .NET Framework 4.8 or later installed",
        );
    }
    CheckResult::warn(
        CheckCategory::Runtime,
        &format!("Runtime: .NET Framework older than 4.8 (release {})", release),
        "Chocolatey, which OpenFrame uses to install and update apps on Windows, needs .NET Framework 4.8. \
         Install it from https://dotnet.microsoft.com/download/dotnet-framework/net48.",
    )
    .with_remediation(Remediation::InstallDotnet48)
}

#[cfg(test)]
#[path = "runtimes_tests.rs"]
mod tests;
