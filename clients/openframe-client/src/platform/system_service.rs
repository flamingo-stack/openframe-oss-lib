//! System service management utilities (launchctl, systemctl, SCM).

use crate::config::service_stop::SERVICE_START_RETRY_DELAYS_SECS;
#[cfg(target_os = "windows")]
use crate::config::service_stop::{
    PROCESS_CHECK_INTERVAL_MS, SCM_QUERY_MAX_CONSECUTIVE_FAILURES, SCM_QUERY_TIMEOUT_SECS,
    SERVICE_FORCE_KILL_MAX_ATTEMPTS, SERVICE_START_CALL_TIMEOUT_SECS,
    SERVICE_STOP_CALL_TIMEOUT_SECS, SERVICE_STOP_MAX_ATTEMPTS,
};
#[cfg(target_os = "windows")]
use crate::utils::timed_permit_pool::PermitPoolError;
use anyhow::{Context, Result};
use std::time::Duration;
#[cfg(unix)]
use tokio::process::Command;
#[cfg(target_os = "windows")]
use tokio::time::sleep;
use tracing::{error, info, warn};

/// Shared pool bounding in-flight SCM calls; timed-out calls can park at most SCM_MAX_IN_FLIGHT threads.
#[cfg(target_os = "windows")]
fn scm_pool() -> &'static crate::utils::timed_permit_pool::TimedPermitPool {
    use crate::utils::timed_permit_pool::TimedPermitPool;
    static POOL: std::sync::OnceLock<TimedPermitPool> = std::sync::OnceLock::new();
    POOL.get_or_init(|| TimedPermitPool::new(crate::config::service_stop::SCM_MAX_IN_FLIGHT))
}

/// Run a blocking SCM call off-runtime with a timeout, so a wedged SCM can never hang an async task.
#[cfg(target_os = "windows")]
async fn scm_call_timed<T, F>(
    service_name: &str,
    what: &str,
    timeout_secs: u64,
    f: F,
) -> std::result::Result<T, PermitPoolError>
where
    F: FnOnce() -> T + Send + 'static,
    T: Send + 'static,
{
    scm_pool()
        .call(
            &format!("SCM {} for service {}", what, service_name),
            Duration::from_secs(timeout_secs),
            f,
        )
        .await
}

/// Display for `Error::Winapi` hides the io::Error ("IO error in winapi call"); surface it so logs carry the OS error code.
#[cfg(target_os = "windows")]
fn scm_error_detail(e: &windows_service::Error) -> String {
    match e {
        windows_service::Error::Winapi(io) => io.to_string(),
        other => other.to_string(),
    }
}

/// `query_service_status_windows` off-runtime with a timeout; the outer Err is an unresponsive SCM.
#[cfg(target_os = "windows")]
async fn query_service_status_timed(
    service_name: &str,
) -> Result<windows_service::Result<windows_service::service::ServiceStatus>> {
    let name = service_name.to_string();
    Ok(scm_call_timed(
        service_name,
        "status query",
        SCM_QUERY_TIMEOUT_SECS,
        move || query_service_status_windows(&name),
    )
    .await?)
}

/// Start a macOS or Linux service, trying once more after a short delay; Windows retries inside its own start_service.
#[cfg(any(target_os = "macos", target_os = "linux"))]
pub async fn start_service(service_name: &str) -> Result<()> {
    let Err(e) = start_service_once(service_name).await else {
        return Ok(());
    };
    warn!(
        "Starting service {} failed, retrying once: {:#}",
        service_name, e
    );
    tokio::time::sleep(Duration::from_secs(SERVICE_START_RETRY_DELAYS_SECS[0])).await;
    start_service_once(service_name).await
}

/// Start a macOS service via launchctl load
#[cfg(target_os = "macos")]
async fn start_service_once(service_name: &str) -> Result<()> {
    let plist_path = format!("/Library/LaunchDaemons/{}.plist", service_name);
    info!("Starting macOS service via launchctl load: {}", plist_path);

    if !std::path::Path::new(&plist_path).exists() {
        anyhow::bail!("Plist not found at {}", plist_path);
    }

    let output = Command::new("sudo")
        .args(["launchctl", "load", &plist_path])
        .output()
        .await
        .with_context(|| format!("Failed to execute launchctl load: {}", plist_path))?;

    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        anyhow::bail!("launchctl load failed: {}", stderr);
    }

    info!("Service started: {}", service_name);
    Ok(())
}

/// Delay before the attempt after `attempt` (1-based); None once the backoff schedule is exhausted.
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn service_start_retry_delay(attempt: usize) -> Option<Duration> {
    SERVICE_START_RETRY_DELAYS_SECS
        .get(attempt.checked_sub(1)?)
        .map(|secs| Duration::from_secs(*secs))
}

/// Codes no retry can fix: 2/3 image path missing, 1058 disabled, 1060 does not exist, 1072 marked for delete.
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn is_permanent_service_start_code(code: i32) -> bool {
    matches!(code, 2 | 3 | 1058 | 1060 | 1072)
}

/// Outcome of one failed start attempt; decides whether the loop backs off or bails.
#[cfg(target_os = "windows")]
enum ServiceStartFailure {
    /// Retry after the backoff delay.
    Transient(String),
    /// Bail: no retry can fix it.
    Permanent(String),
    /// Bail: the start call is still parked in SCM holding a permit; another would park one more.
    ScmUnresponsive(String),
}

#[cfg(target_os = "windows")]
impl ServiceStartFailure {
    fn from_scm(stage: &str, e: &windows_service::Error) -> Self {
        let message = format!("{}: {}", stage, scm_error_detail(e));
        match e {
            windows_service::Error::Winapi(io)
                if io
                    .raw_os_error()
                    .is_some_and(is_permanent_service_start_code) =>
            {
                Self::Permanent(message)
            }
            _ => Self::Transient(message),
        }
    }

    fn message(&self) -> &str {
        match self {
            Self::Transient(m) | Self::Permanent(m) | Self::ScmUnresponsive(m) => m,
        }
    }
}

/// A busy pool issued no call, so nothing is parked and a retry is free; a timed-out call left a thread in SCM.
#[cfg(target_os = "windows")]
fn classify_pool_failure(e: PermitPoolError) -> ServiceStartFailure {
    let message = e.to_string();
    if e.is_busy() {
        ServiceStartFailure::Transient(message)
    } else {
        ServiceStartFailure::ScmUnresponsive(message)
    }
}

/// Start a Windows service via the Service Control Manager, backing off on transient failures and failing fast otherwise.
#[cfg(target_os = "windows")]
pub async fn start_service(service_name: &str) -> Result<()> {
    start_service_with_args(service_name, &[]).await
}

#[cfg(target_os = "windows")]
pub(crate) async fn start_service_with_args(
    service_name: &str,
    args: &'static [&'static str],
) -> Result<()> {
    info!("Starting Windows service via SCM: {}", service_name);

    let total_attempts = SERVICE_START_RETRY_DELAYS_SECS.len() + 1;
    let mut last_err = String::new();
    for attempt in 1..=total_attempts {
        let name = service_name.to_string();
        let start_result = scm_call_timed(
            service_name,
            "start call",
            SERVICE_START_CALL_TIMEOUT_SECS,
            move || try_start_service_windows(&name, args),
        )
        .await
        .unwrap_or_else(|e| Err(classify_pool_failure(e)));
        let failure = match start_result {
            Ok(()) => {
                let failure = match wait_for_service_running_windows(service_name).await {
                    Some(true) => {
                        info!("Service {} confirmed running", service_name);
                        return Ok(());
                    }
                    Some(false) => ServiceStartFailure::Transient(
                        "service did not reach RUNNING after start".to_string(),
                    ),
                    // The start call itself succeeded, so retry: re-issuing it costs one
                    // already-running no-op, while failing here reports a service that may well be up.
                    None => ServiceStartFailure::Transient(
                        "could not confirm RUNNING (SCM unresponsive)".to_string(),
                    ),
                };
                warn!(
                    "Start attempt {}/{} for service {}: {}",
                    attempt,
                    total_attempts,
                    service_name,
                    failure.message()
                );
                failure
            }
            Err(failure) => {
                warn!(
                    "Start attempt {}/{} for service {} failed: {}",
                    attempt,
                    total_attempts,
                    service_name,
                    failure.message()
                );
                failure
            }
        };
        last_err = match failure {
            ServiceStartFailure::Transient(message) => message,
            ServiceStartFailure::Permanent(message) => anyhow::bail!(
                "Failed to start service {} on attempt {}/{}, not retrying a permanent SCM error: {}",
                service_name,
                attempt,
                total_attempts,
                message
            ),
            ServiceStartFailure::ScmUnresponsive(message) => anyhow::bail!(
                "Failed to start service {} on attempt {}/{}, not retrying while SCM is unresponsive: {}",
                service_name,
                attempt,
                total_attempts,
                message
            ),
        };
        match service_start_retry_delay(attempt) {
            Some(delay) => {
                info!(
                    "Retrying start of service {} in {}s",
                    service_name,
                    delay.as_secs()
                );
                sleep(delay).await;
            }
            None => break,
        }
    }

    anyhow::bail!(
        "Failed to start service {} after {} attempts: {}",
        service_name,
        total_attempts,
        last_err
    )
}

/// Some(true) = RUNNING, Some(false) = polls exhausted without RUNNING, None = SCM unresponsive.
#[cfg(target_os = "windows")]
async fn wait_for_service_running_windows(service_name: &str) -> Option<bool> {
    use windows_service::service::ServiceState;
    let mut query_failures = 0u32;
    for _ in 1..=SERVICE_STOP_MAX_ATTEMPTS {
        sleep(Duration::from_millis(PROCESS_CHECK_INTERVAL_MS)).await;
        match query_service_status_timed(service_name).await {
            Ok(Ok(status)) if status.current_state == ServiceState::Running => return Some(true),
            Ok(_) => query_failures = 0,
            Err(e) => {
                query_failures += 1;
                warn!(
                    "Status query for service {} failed while awaiting RUNNING: {e:#}",
                    service_name
                );
                if query_failures >= SCM_QUERY_MAX_CONSECUTIVE_FAILURES {
                    return None;
                }
            }
        }
    }
    Some(false)
}

#[cfg(target_os = "windows")]
fn try_start_service_windows(
    service_name: &str,
    args: &[&str],
) -> std::result::Result<(), ServiceStartFailure> {
    use winapi::shared::winerror::ERROR_SERVICE_ALREADY_RUNNING;
    use windows_service::service::ServiceAccess;
    use windows_service::service_manager::{ServiceManager, ServiceManagerAccess};

    let manager = ServiceManager::local_computer(None::<&str>, ServiceManagerAccess::CONNECT)
        .map_err(|e| ServiceStartFailure::from_scm("connect to SCM", &e))?;
    let service = manager
        .open_service(
            service_name,
            ServiceAccess::START | ServiceAccess::QUERY_STATUS,
        )
        .map_err(|e| ServiceStartFailure::from_scm("open service", &e))?;

    match service.start(args) {
        Ok(()) => Ok(()),
        Err(windows_service::Error::Winapi(e))
            if e.raw_os_error() == Some(ERROR_SERVICE_ALREADY_RUNNING as i32) =>
        {
            Ok(())
        }
        Err(e) => Err(ServiceStartFailure::from_scm("start call", &e)),
    }
}

/// Start a Linux service via systemctl start
#[cfg(target_os = "linux")]
async fn start_service_once(service_name: &str) -> Result<()> {
    info!(
        "Starting Linux service via systemctl start: {}",
        service_name
    );

    let output = Command::new("sudo")
        .args(["systemctl", "start", service_name])
        .output()
        .await
        .with_context(|| format!("Failed to execute systemctl start: {}", service_name))?;

    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        anyhow::bail!("systemctl start failed: {}", stderr);
    }

    info!("Service started: {}", service_name);
    Ok(())
}

/// Stop an OS service via the platform service manager. `allow_delete` permits the last-resort
/// SCM delete of a wedged service; pass it only from install/reinstall/uninstall, which recreate
/// the service. The update/restore paths must pass false (they don't re-register, so a delete bricks the tool).
pub async fn stop_service(service_name: &str, allow_delete: bool) -> Result<()> {
    info!("Stopping service: {}", service_name);

    #[cfg(target_os = "windows")]
    {
        stop_service_windows(service_name, allow_delete).await
    }

    #[cfg(target_os = "macos")]
    {
        let _ = allow_delete;
        stop_service_macos(service_name).await
    }

    #[cfg(target_os = "linux")]
    {
        let _ = allow_delete;
        stop_service_linux(service_name).await
    }
}

/// A service's restart actions, taken off for a stop and put back by `restore` (Windows only).
pub struct RestartSuspension {
    #[cfg(target_os = "windows")]
    suspended: Option<SuspendedFailureActions>,
}

/// Take a service's restart actions off for a stop: SCM restarts one whose process ends without reporting STOPPED.
pub async fn suspend_restart(service_name: &str) -> RestartSuspension {
    #[cfg(target_os = "windows")]
    {
        RestartSuspension {
            suspended: suspend_failure_actions_windows(service_name).await,
        }
    }

    #[cfg(not(target_os = "windows"))]
    {
        let _ = service_name;
        RestartSuspension {}
    }
}

impl RestartSuspension {
    pub async fn restore(self) {
        #[cfg(target_os = "windows")]
        if let Some(mut suspended) = self.suspended {
            let service_name = suspended.service_name.clone();
            if let Err(e) = scm_call_timed(
                &service_name,
                "failure actions restore",
                SCM_QUERY_TIMEOUT_SECS,
                move || suspended.restore(),
            )
            .await
            {
                warn!("Restoring the failure actions of service {service_name} did not complete: {e:#}");
            }
        }
    }
}

/// Put back the restart actions a client that died mid-stop left cleared.
pub async fn restore_saved_failure_actions() {
    #[cfg(target_os = "windows")]
    if let Err(e) = scm_call_timed(
        "saved failure actions",
        "restore",
        SCM_QUERY_TIMEOUT_SECS,
        restore_saved_failure_actions_windows,
    )
    .await
    {
        warn!("Restoring saved failure actions did not complete: {e:#}");
    }
}

/// Confirm a freshly (re)installed service actually reached RUNNING, starting it if the
/// installer left it stopped; errors if it cannot be confirmed RUNNING. On non-Windows this is
/// a no-op — the `StopPending` wedge that motivates it is Windows-specific, and blindly
/// re-issuing a start on launchd/systemd risks failing an already-loaded unit.
pub async fn verify_service_running(service_name: &str) -> Result<()> {
    #[cfg(target_os = "windows")]
    {
        use windows_service::service::ServiceState;
        if let Ok(Ok(status)) = query_service_status_timed(service_name).await {
            if status.current_state == ServiceState::Running {
                return Ok(());
            }
        }
        start_service(service_name).await.with_context(|| {
            format!(
                "service {} did not reach RUNNING after install",
                service_name
            )
        })
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = service_name;
        Ok(())
    }
}

/// True if the service is absent or Stopped — i.e. safe to (re)install over. On non-Windows
/// always true. Used to abort a reinstall rather than overwrite/register on top of a service
/// we could not stop or clear (e.g. a wedged `StopPending` or a still-live old agent).
pub async fn service_clear_for_install(service_name: &str) -> bool {
    #[cfg(target_os = "windows")]
    {
        match query_service_status_timed(service_name).await {
            Ok(status) => service_stopped_or_missing(&status),
            Err(e) => {
                warn!(
                    "Status query for service {} failed during install check: {e:#}",
                    service_name
                );
                false
            }
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = service_name;
        true
    }
}

/// Sets a disabled service back to automatic start (Windows start type, macOS launchd override); true when it was disabled. No-op on Linux.
pub async fn enable_if_disabled(service_name: &str) -> Result<bool> {
    #[cfg(target_os = "windows")]
    {
        use windows_service::service::{ServiceAccess, ServiceStartType};
        let name = service_name.to_string();
        let config = scm_call_timed(
            service_name,
            "config query",
            SCM_QUERY_TIMEOUT_SECS,
            move || open_service_windows(&name, ServiceAccess::QUERY_CONFIG)?.query_config(),
        )
        .await?
        .map_err(|e| {
            anyhow::anyhow!(
                "Failed to query config of service {}: {}",
                service_name,
                scm_error_detail(&e)
            )
        })?;
        if config.start_type != ServiceStartType::Disabled {
            return Ok(false);
        }
        let output = tokio::time::timeout(
            Duration::from_secs(SCM_QUERY_TIMEOUT_SECS),
            crate::platform::process_command::tokio_command("sc.exe")
                .args(["config", service_name, "start=", "auto"])
                .kill_on_drop(true)
                .output(),
        )
        .await
        .context("sc.exe config timed out")?
        .context("Failed to run sc.exe")?;
        if !output.status.success() {
            anyhow::bail!(
                "sc.exe config {} start= auto failed: {}",
                service_name,
                String::from_utf8_lossy(&output.stdout).trim()
            );
        }
        Ok(true)
    }
    #[cfg(target_os = "macos")]
    {
        // A disabled job loads "successfully" but never runs
        let output = Command::new("launchctl")
            .args(["print-disabled", "system"])
            .output()
            .await
            .context("Failed to run launchctl print-disabled")?;
        if !launchd_job_disabled(&String::from_utf8_lossy(&output.stdout), service_name) {
            return Ok(false);
        }
        let target = format!("system/{service_name}");
        let output = Command::new("launchctl")
            .args(["enable", &target])
            .output()
            .await
            .context("Failed to run launchctl enable")?;
        if !output.status.success() {
            anyhow::bail!(
                "launchctl enable {target} failed: {}",
                String::from_utf8_lossy(&output.stderr).trim()
            );
        }
        Ok(true)
    }
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        let _ = service_name;
        Ok(false)
    }
}

/// `launchctl print-disabled` lists overrides as `"label" => disabled` (older macOS: `=> true`).
#[cfg(target_os = "macos")]
fn launchd_job_disabled(print_disabled: &str, label: &str) -> bool {
    let key = format!("\"{label}\" =>");
    print_disabled.lines().any(|line| {
        line.trim()
            .strip_prefix(&key)
            .is_some_and(|v| matches!(v.trim(), "disabled" | "true"))
    })
}

/// Waits until the service keeps one PID for 3 s: a start can succeed even when the agent stops right after it.
#[cfg(any(target_os = "windows", target_os = "macos"))]
pub(crate) async fn verify_keeps_running(service_name: &str) -> Result<()> {
    keeps_running(service_name, || running_pid(service_name)).await
}

#[cfg(any(target_os = "windows", target_os = "macos"))]
async fn keeps_running<F, P>(service_name: &str, mut running_pid: F) -> Result<()>
where
    F: FnMut() -> P,
    P: std::future::Future<Output = Result<Option<u32>>>,
{
    // The client may restart itself once, and the system waits 10 s between starts
    let deadline = tokio::time::Instant::now() + Duration::from_secs(30);
    let mut last = None;
    let mut seen = 0;
    loop {
        let pid = running_pid().await.unwrap_or_else(|e| {
            warn!("Failed to check service {}: {:#}", service_name, e);
            None
        });
        seen = if pid.is_some() && pid == last {
            seen + 1
        } else {
            0
        };
        if seen == 3 {
            return Ok(());
        }
        last = pid;
        if tokio::time::Instant::now() >= deadline {
            anyhow::bail!("The service {service_name} does not stay running");
        }
        tokio::time::sleep(Duration::from_secs(1)).await;
    }
}

/// None when the service has no process.
#[cfg(target_os = "windows")]
async fn running_pid(service_name: &str) -> Result<Option<u32>> {
    use windows_service::service::ServiceState;
    let status = query_service_status_timed(service_name).await??;
    Ok(status
        .process_id
        .filter(|_| status.current_state == ServiceState::Running))
}

/// None when the job has no process.
#[cfg(target_os = "macos")]
pub(crate) async fn running_pid(label: &str) -> Result<Option<u32>> {
    let output = Command::new("launchctl")
        .args(["list", label])
        .output()
        .await
        .context("Failed to run launchctl list")?;
    Ok(launchd_pid(&String::from_utf8_lossy(&output.stdout)))
}

/// Reads `"PID" = 123;` from `launchctl list <label>`; a stopped job has no such line.
#[cfg(target_os = "macos")]
fn launchd_pid(list: &str) -> Option<u32> {
    list.lines()
        .find_map(|line| line.trim().strip_prefix("\"PID\" = ")?.strip_suffix(';'))?
        .parse()
        .ok()
}

/// The executable a service is registered to run; None when it cannot be read, and on macOS and Linux.
pub async fn service_executable(service_name: &str) -> Option<std::path::PathBuf> {
    #[cfg(target_os = "windows")]
    {
        let name = service_name.to_string();
        scm_call_timed(
            service_name,
            "config query",
            SCM_QUERY_TIMEOUT_SECS,
            move || service_image_exe_path_windows(&name),
        )
        .await
        .ok()
        .flatten()
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = service_name;
        None
    }
}

/// Adds `flag value` to, or removes it from, the registration of a service whose program is under `tool_dir`; true when it changed.
pub fn set_service_arg(
    service_name: &str,
    tool_dir: &std::path::Path,
    flag: &str,
    value: &str,
    present: bool,
) -> Result<bool> {
    #[cfg(target_os = "windows")]
    {
        set_image_path_arg(service_name, tool_dir, flag, value, present)
    }
    #[cfg(target_os = "macos")]
    {
        let plist =
            std::path::PathBuf::from(format!("/Library/LaunchDaemons/{service_name}.plist"));
        set_plist_arg(&plist, tool_dir, flag, value, present)
    }
    #[cfg(target_os = "linux")]
    {
        let _ = (service_name, tool_dir, flag, value, present);
        Ok(false)
    }
}

/// Edits `ImagePath` in place, as meshagent writes it; the SCM reads it at the next start.
#[cfg(target_os = "windows")]
fn set_image_path_arg(
    service_name: &str,
    tool_dir: &std::path::Path,
    flag: &str,
    value: &str,
    present: bool,
) -> Result<bool> {
    use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_QUERY_VALUE, KEY_SET_VALUE};
    use winreg::types::{FromRegValue, ToRegValue};

    let key = winreg::RegKey::predef(HKEY_LOCAL_MACHINE).open_subkey_with_flags(
        format!(r"SYSTEM\CurrentControlSet\Services\{service_name}"),
        KEY_QUERY_VALUE | KEY_SET_VALUE,
    )?;
    let raw = key.get_raw_value("ImagePath")?;
    let image = String::from_reg_value(&raw)?;
    let lowercase =
        |path: &std::path::Path| std::path::PathBuf::from(path.to_string_lossy().to_lowercase());
    let ours = parse_exe_from_image_path(&image)
        .is_some_and(|exe| lowercase(&exe).starts_with(lowercase(tool_dir)));
    let Some(updated) = image_path_with_arg(&image, flag, value, present).filter(|_| ours) else {
        return Ok(false);
    };
    let mut updated = updated.to_reg_value();
    updated.vtype = raw.vtype;
    key.set_raw_value("ImagePath", &updated)?;
    Ok(true)
}

/// Appends ` flag "value"` when `present` and the flag is missing; removes exactly that pair otherwise.
#[cfg(any(target_os = "windows", test))]
fn image_path_with_arg(image: &str, flag: &str, value: &str, present: bool) -> Option<String> {
    let pair = format!(" {flag} \"{value}\"");
    match present {
        true if !image.contains(flag) => Some(format!("{image}{pair}")),
        false if image.contains(&pair) => Some(image.replace(&pair, "")),
        _ => None,
    }
}

/// `ProgramArguments` takes the change; launchd reads it at the next `load`.
#[cfg(target_os = "macos")]
fn set_plist_arg(
    plist_path: &std::path::Path,
    tool_dir: &std::path::Path,
    flag: &str,
    value: &str,
    present: bool,
) -> Result<bool> {
    use std::os::unix::fs::PermissionsExt;

    let mut plist = plist::Value::from_file(plist_path)?;
    let args = plist
        .as_dictionary_mut()
        .and_then(|dict| dict.get_mut("ProgramArguments"))
        .and_then(plist::Value::as_array_mut)
        .context("no ProgramArguments")?;
    if !args
        .first()
        .and_then(plist::Value::as_string)
        .is_some_and(|program| std::path::Path::new(program).starts_with(tool_dir))
    {
        return Ok(false);
    }
    let at = args.iter().position(|arg| arg.as_string() == Some(flag));
    match (present, at) {
        (true, None) => args.extend([flag.into(), value.into()]),
        (false, Some(i)) if args.get(i + 1).and_then(plist::Value::as_string) == Some(value) => {
            args.drain(i..=i + 1);
        }
        _ => return Ok(false),
    }
    let mut xml = Vec::new();
    plist.to_writer_xml(&mut xml)?;
    crate::utils::fs::atomic_write(plist_path, xml)?;
    std::fs::set_permissions(plist_path, std::fs::Permissions::from_mode(0o644))?;
    Ok(true)
}

/// True only when the OS reports the service does not exist (Windows); false on macOS and Linux.
pub async fn service_missing(service_name: &str) -> bool {
    #[cfg(target_os = "windows")]
    {
        let name = service_name.to_string();
        scm_call_timed(
            service_name,
            "status query",
            SCM_QUERY_TIMEOUT_SECS,
            move || service_missing_windows(&name),
        )
        .await
        .unwrap_or(false)
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = service_name;
        false
    }
}

pub async fn remove_service(service_name: &str) -> Result<()> {
    #[cfg(target_os = "windows")]
    {
        remove_service_windows(service_name).await
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = service_name;
        Ok(())
    }
}

/// Where the original failure actions are kept while a stop has them cleared, one value per service.
#[cfg(target_os = "windows")]
// Outside SOFTWARE\OpenFrame: older agents read a key there without MachineInfo as a corrupt machine record.
const SAVED_FAILURE_ACTIONS_KEY: &str = r"SOFTWARE\OpenFrameSavedFailureActions";

/// Failure actions in a form the registry can hold: the raw reset period and (raw type, delay in ms) per action.
#[cfg(target_os = "windows")]
#[derive(Debug, PartialEq, serde::Serialize, serde::Deserialize)]
struct SavedFailureActions {
    reset_period: u32,
    actions: Vec<(i32, u64)>,
}

#[cfg(target_os = "windows")]
impl SavedFailureActions {
    fn of(actions: &windows_service::service::ServiceFailureActions) -> Self {
        Self {
            reset_period: actions.reset_period.to_raw(),
            actions: actions
                .actions
                .iter()
                .flatten()
                .map(|action| {
                    (
                        action.action_type.to_raw(),
                        u64::try_from(action.delay.as_millis()).unwrap_or(u64::MAX),
                    )
                })
                .collect(),
        }
    }

    /// None when a saved action type is unknown.
    fn to_actions(&self) -> Option<windows_service::service::ServiceFailureActions> {
        use windows_service::service::{
            ServiceAction, ServiceActionType, ServiceFailureActions, ServiceFailureResetPeriod,
        };
        let actions = self
            .actions
            .iter()
            .map(|&(action_type, delay_ms)| {
                Some(ServiceAction {
                    action_type: ServiceActionType::from_raw(action_type).ok()?,
                    delay: Duration::from_millis(delay_ms),
                })
            })
            .collect::<Option<Vec<_>>>()?;
        Some(ServiceFailureActions {
            reset_period: ServiceFailureResetPeriod::from_raw(self.reset_period),
            reboot_msg: None,
            command: None,
            actions: Some(actions),
        })
    }
}

/// The saved-actions key under `parent`, or None when there is none.
#[cfg(target_os = "windows")]
fn open_failure_actions_store(
    parent: &winreg::RegKey,
    path: &str,
) -> std::io::Result<Option<winreg::RegKey>> {
    match parent.open_subkey_with_flags(path, winreg::enums::KEY_ALL_ACCESS) {
        Ok(key) => Ok(Some(key)),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e),
    }
}

#[cfg(target_os = "windows")]
fn local_machine() -> winreg::RegKey {
    winreg::RegKey::predef(winreg::enums::HKEY_LOCAL_MACHINE)
}

#[cfg(target_os = "windows")]
fn save_failure_actions(
    store: &winreg::RegKey,
    service_name: &str,
    saved: &SavedFailureActions,
) -> std::io::Result<()> {
    store.set_value(service_name, &serde_json::to_string(saved)?)
}

#[cfg(target_os = "windows")]
fn saved_failure_actions(
    store: &winreg::RegKey,
    service_name: &str,
) -> std::io::Result<Option<SavedFailureActions>> {
    match store.get_value::<String, _>(service_name) {
        Ok(raw) => Ok(Some(serde_json::from_str(&raw)?)),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e),
    }
}

#[cfg(target_os = "windows")]
fn all_saved_failure_actions(store: &winreg::RegKey) -> Vec<(String, SavedFailureActions)> {
    store
        .enum_values()
        .filter_map(|value| {
            let (service_name, _) = value.ok()?;
            let saved = saved_failure_actions(store, &service_name).ok()??;
            Some((service_name, saved))
        })
        .collect()
}

/// Drops a service's saved copy, and the key with it once no copy is left.
#[cfg(target_os = "windows")]
fn forget_failure_actions(
    parent: &winreg::RegKey,
    path: &str,
    service_name: &str,
) -> std::io::Result<()> {
    let Some(store) = open_failure_actions_store(parent, path)? else {
        return Ok(());
    };
    match store.delete_value(service_name) {
        Err(e) if e.kind() != std::io::ErrorKind::NotFound => return Err(e),
        _ => {}
    }
    if store.enum_values().next().is_none() {
        match parent.delete_subkey(path) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
    }
    Ok(())
}

/// Failure actions taken off a service for a stop, kept in the registry until `restore` (or drop) puts them back.
#[cfg(target_os = "windows")]
struct SuspendedFailureActions {
    service_name: String,
    original: Option<SavedFailureActions>,
}

#[cfg(target_os = "windows")]
impl SuspendedFailureActions {
    fn apply(service_name: String) -> windows_service::Result<Option<Self>> {
        use windows_service::service::{
            ServiceAccess, ServiceFailureActions, ServiceFailureResetPeriod,
        };

        let service = open_service_windows(
            &service_name,
            ServiceAccess::QUERY_CONFIG | ServiceAccess::CHANGE_CONFIG,
        )?;
        let current = service.get_failure_actions()?;
        let original = if current.actions.as_ref().is_some_and(|a| !a.is_empty()) {
            SavedFailureActions::of(&current)
        } else {
            // Empty now: an earlier stop may have cleared them and died before putting them back
            let saved =
                match open_failure_actions_store(&local_machine(), SAVED_FAILURE_ACTIONS_KEY)
                    .map_err(windows_service::Error::Winapi)?
                {
                    Some(store) => saved_failure_actions(&store, &service_name)
                        .map_err(windows_service::Error::Winapi)?,
                    None => None,
                };
            match saved {
                Some(saved) => saved,
                None => return Ok(None),
            }
        };
        local_machine()
            .create_subkey(SAVED_FAILURE_ACTIONS_KEY)
            .and_then(|(store, _)| save_failure_actions(&store, &service_name, &original))
            .map_err(windows_service::Error::Winapi)?;
        service.update_failure_actions(ServiceFailureActions {
            reset_period: ServiceFailureResetPeriod::from_raw(original.reset_period),
            reboot_msg: None,
            command: None,
            actions: Some(Vec::new()),
        })?;
        Ok(Some(Self {
            service_name,
            original: Some(original),
        }))
    }

    fn restore(&mut self) {
        use winapi::shared::winerror::{
            ERROR_SERVICE_DOES_NOT_EXIST, ERROR_SERVICE_MARKED_FOR_DELETE,
        };
        use windows_service::service::ServiceAccess;

        let Some(original) = self.original.take() else {
            return;
        };
        let Some(actions) = original.to_actions() else {
            warn!(
                "Saved failure actions of service {} hold an unknown action type, not restored",
                self.service_name
            );
            return;
        };
        // A restart action can only be set with START access
        let result = open_service_windows(
            &self.service_name,
            ServiceAccess::CHANGE_CONFIG | ServiceAccess::START,
        )
        .and_then(|service| service.update_failure_actions(actions));
        match result {
            Ok(()) => {}
            Err(windows_service::Error::Winapi(e))
                if e.raw_os_error() == Some(ERROR_SERVICE_DOES_NOT_EXIST as i32)
                    || e.raw_os_error() == Some(ERROR_SERVICE_MARKED_FOR_DELETE as i32) =>
            {
                info!(
                    "Service {} was removed during the stop, no failure actions to restore",
                    self.service_name
                );
            }
            Err(e) => {
                warn!(
                    "Failed to restore the failure actions of service {}, kept for the next client start: {}",
                    self.service_name,
                    scm_error_detail(&e)
                );
                return;
            }
        }
        if let Err(e) = forget_failure_actions(
            &local_machine(),
            SAVED_FAILURE_ACTIONS_KEY,
            &self.service_name,
        ) {
            warn!(
                "Failed to remove the saved failure actions of service {}: {e}",
                self.service_name
            );
        }
    }
}

#[cfg(target_os = "windows")]
fn restore_saved_failure_actions_windows() {
    let store = match open_failure_actions_store(&local_machine(), SAVED_FAILURE_ACTIONS_KEY) {
        Ok(Some(store)) => store,
        Ok(None) => return,
        Err(e) => {
            warn!("Cannot open the saved failure actions: {e}");
            return;
        }
    };
    for (service_name, original) in all_saved_failure_actions(&store) {
        info!("Restoring the failure actions of service {service_name} an interrupted stop left cleared");
        SuspendedFailureActions {
            service_name,
            original: Some(original),
        }
        .restore();
    }
}

#[cfg(target_os = "windows")]
impl Drop for SuspendedFailureActions {
    fn drop(&mut self) {
        if self.original.is_some() {
            let mut pending = Self {
                service_name: self.service_name.clone(),
                original: self.original.take(),
            };
            // Own thread: an SCM call can block, and a cancelled stop drops this on the async runtime
            std::thread::spawn(move || pending.restore());
        }
    }
}

#[cfg(target_os = "windows")]
async fn suspend_failure_actions_windows(service_name: &str) -> Option<SuspendedFailureActions> {
    use winapi::shared::winerror::ERROR_SERVICE_DOES_NOT_EXIST;

    let name = service_name.to_string();
    // Built inside the call, so a call that times out and completes later still restores on drop
    match scm_call_timed(
        service_name,
        "failure actions suspend",
        SCM_QUERY_TIMEOUT_SECS,
        move || SuspendedFailureActions::apply(name),
    )
    .await
    {
        Ok(Ok(suspended)) => suspended,
        Ok(Err(windows_service::Error::Winapi(e)))
            if e.raw_os_error() == Some(ERROR_SERVICE_DOES_NOT_EXIST as i32) =>
        {
            None
        }
        Ok(Err(e)) => {
            warn!(
                "Could not suspend the failure actions of service {}, Windows may restart it after the stop: {}",
                service_name,
                scm_error_detail(&e)
            );
            None
        }
        Err(e) => {
            warn!("Could not suspend the failure actions of service {service_name}, Windows may restart it after the stop: {e:#}");
            None
        }
    }
}

#[cfg(target_os = "windows")]
async fn stop_service_windows(service_name: &str, allow_delete: bool) -> Result<()> {
    use winapi::shared::winerror::{
        ERROR_SERVICE_CANNOT_ACCEPT_CTRL, ERROR_SERVICE_DOES_NOT_EXIST, ERROR_SERVICE_NOT_ACTIVE,
    };
    use windows_service::service::ServiceAccess;

    info!("Stopping Windows service via SCM: {}", service_name);

    let svc = service_name.to_string();
    let stop_result = match scm_call_timed(
        service_name,
        "stop call",
        SERVICE_STOP_CALL_TIMEOUT_SECS,
        move || {
            let service =
                open_service_windows(&svc, ServiceAccess::QUERY_STATUS | ServiceAccess::STOP)?;
            service.stop()
        },
    )
    .await
    {
        Err(e) => {
            warn!(
                "service.stop() for {} did not complete ({e:#}); force-killing service process",
                service_name
            );
            return force_stop_service_windows(service_name, allow_delete).await;
        }
        Ok(result) => result,
    };

    match stop_result {
        Ok(_) => {
            info!("Service {} stop initiated", service_name);
            if wait_for_service_stop_windows(service_name).await? {
                return Ok(());
            }
            warn!(
                "Service {} did not reach STOPPED after stop request; force-killing",
                service_name
            );
            force_stop_service_windows(service_name, allow_delete).await
        }
        Err(windows_service::Error::Winapi(e))
            if e.raw_os_error() == Some(ERROR_SERVICE_DOES_NOT_EXIST as i32) =>
        {
            warn!(
                "Service {} does not exist (error {})",
                service_name, ERROR_SERVICE_DOES_NOT_EXIST
            );
            Ok(())
        }
        Err(windows_service::Error::Winapi(e))
            if e.raw_os_error() == Some(ERROR_SERVICE_NOT_ACTIVE as i32) =>
        {
            info!(
                "Service {} is not running (error {})",
                service_name, ERROR_SERVICE_NOT_ACTIVE
            );
            Ok(())
        }
        Err(windows_service::Error::Winapi(e))
            if e.raw_os_error() == Some(ERROR_SERVICE_CANNOT_ACCEPT_CTRL as i32) =>
        {
            warn!(
                "Service {} cannot accept stop control (error {}); force-killing service process",
                service_name, ERROR_SERVICE_CANNOT_ACCEPT_CTRL
            );
            force_stop_service_windows(service_name, allow_delete).await
        }
        Err(e) => {
            error!(
                "Failed to stop service {} via SCM: {}; force-killing service process",
                service_name,
                scm_error_detail(&e)
            );
            force_stop_service_windows(service_name, allow_delete).await
        }
    }
}

#[cfg(target_os = "windows")]
async fn force_stop_service_windows(service_name: &str, allow_delete: bool) -> Result<()> {
    for attempt in 1..=SERVICE_FORCE_KILL_MAX_ATTEMPTS {
        let status = match query_service_status_timed(service_name).await {
            Ok(status) => Some(status),
            Err(e) => {
                warn!(
                    "Status query for service {} failed during force-stop (attempt {}/{}): {e:#}",
                    service_name, attempt, SERVICE_FORCE_KILL_MAX_ATTEMPTS
                );
                None
            }
        };
        if status.as_ref().is_some_and(service_stopped_or_missing) {
            info!(
                "Service {} is no longer running (force-stop attempt {})",
                service_name, attempt
            );
            return Ok(());
        }

        match status
            .as_ref()
            .and_then(|s| s.as_ref().ok())
            .and_then(|s| s.process_id)
        {
            Some(pid) => {
                info!(
                    "Force-killing service {} process tree (pid {}, attempt {}/{})",
                    service_name, pid, attempt, SERVICE_FORCE_KILL_MAX_ATTEMPTS
                );

                if let Err(e) = kill_service_tree(pid).await {
                    warn!(
                        "Force-kill of service {} (pid {}) failed: {}",
                        service_name, pid, e
                    );
                }
            }
            None => {
                // SCM only reports a PID while the service is Running; in StopPending (and
                // other transitional states) the PID is hidden, so the SCM-PID path can never
                // act on a wedged service. Fall back to the service's configured image path
                // and kill any live process running from it directly.
                let name = service_name.to_string();
                let image_path = scm_call_timed(
                    service_name,
                    "config query",
                    SCM_QUERY_TIMEOUT_SECS,
                    move || service_image_exe_path_windows(&name),
                )
                .await
                .unwrap_or_else(|e| {
                    warn!(
                        "Config query for service {} failed during force-stop: {e:#}",
                        service_name
                    );
                    None
                });
                match image_path {
                    Some(exe) => {
                        let (matched, killed) = kill_processes_by_exe_path_windows(&exe).await;
                        if matched == 0 {
                            info!("Service {} has no reportable PID and no live process at {} (attempt {}/{}); waiting for SCM to settle",
                                  service_name, exe.display(), attempt, SERVICE_FORCE_KILL_MAX_ATTEMPTS);
                        } else {
                            info!("Force-killed {} of {} process(es) for service {} by image path {} (attempt {}/{})",
                                  killed, matched, service_name, exe.display(), attempt, SERVICE_FORCE_KILL_MAX_ATTEMPTS);
                        }
                    }
                    None => {
                        let state = service_state_label(status.as_ref());
                        info!("Service {} has no reportable PID and no resolvable image path (state {}, attempt {}/{}); waiting",
                              service_name, state, attempt, SERVICE_FORCE_KILL_MAX_ATTEMPTS);
                    }
                }
            }
        }

        sleep(Duration::from_millis(PROCESS_CHECK_INTERVAL_MS)).await;
    }

    let status = query_service_status_timed(service_name).await.ok();
    if status.as_ref().is_some_and(service_stopped_or_missing) {
        info!("Service {} force-stopped successfully", service_name);
        return Ok(());
    }

    let state = service_state_label(status.as_ref());

    // Only delete when the caller will recreate the service (install/reinstall/uninstall). The
    // update/restore paths pass allow_delete=false: deleting there would brick the tool because
    // nothing re-registers the service, so report failure and let the caller retry/repair.
    if !allow_delete {
        return Err(anyhow::anyhow!(
            "Failed to force-stop service {} (state {} after {} attempts)",
            service_name,
            state,
            SERVICE_FORCE_KILL_MAX_ATTEMPTS
        ));
    }

    // Last resort: the service is wedged (typically StopPending that SCM won't reap, with no
    // killable process). Mark it for deletion via the SCM so the follow-up reinstall recreates
    // it cleanly. This is what lets a reinstall recover the agent without a machine reboot.
    warn!("Service {} still not stopped (state {}) after {} force-kill attempts; deleting it via SCM to clear the wedged state",
          service_name, state, SERVICE_FORCE_KILL_MAX_ATTEMPTS);
    match delete_service_windows(service_name).await {
        Ok(()) => {
            info!(
                "Service {} deleted; a fresh install will recreate it",
                service_name
            );
            Ok(())
        }
        Err(e) => {
            error!(
                "Service {} could not be stopped or deleted: {:#}",
                service_name, e
            );
            Err(anyhow::anyhow!(
                "Failed to force-stop or delete service {} (state {} after {} attempts): {:#}",
                service_name,
                state,
                SERVICE_FORCE_KILL_MAX_ATTEMPTS,
                e
            ))
        }
    }
}

/// Kills a service's process tree, but a runtime installer staged in the secured dir runs on to its end.
#[cfg(target_os = "windows")]
async fn kill_service_tree(pid: u32) -> std::io::Result<()> {
    let secured = crate::platform::DirectoryManager::new()
        .secured_dir()
        .to_path_buf();
    crate::platform::process_kill::terminate_tree_sparing_async(pid, move |image| {
        staged_in(image, &secured)
    })
    .await
}

#[cfg(target_os = "windows")]
fn staged_in(image: &std::path::Path, secured: &std::path::Path) -> bool {
    image
        .parent()
        .is_some_and(|dir| dir.as_os_str().eq_ignore_ascii_case(secured.as_os_str()))
}

#[cfg(target_os = "windows")]
async fn wait_for_service_stop_windows(service_name: &str) -> Result<bool> {
    let mut query_failures = 0u32;
    for attempt in 1..=SERVICE_STOP_MAX_ATTEMPTS {
        sleep(Duration::from_millis(PROCESS_CHECK_INTERVAL_MS)).await;

        match query_service_status_timed(service_name).await {
            Ok(status) => {
                query_failures = 0;
                if service_stopped_or_missing(&status) {
                    info!(
                        "Service {} confirmed stopped after {} attempts",
                        service_name, attempt
                    );
                    return Ok(true);
                }
            }
            Err(e) => {
                query_failures += 1;
                warn!(
                    "Status query for service {} failed while awaiting stop: {e:#}",
                    service_name
                );
                if query_failures >= SCM_QUERY_MAX_CONSECUTIVE_FAILURES {
                    warn!(
                        "SCM unresponsive for service {}; escalating to force-stop",
                        service_name
                    );
                    return Ok(false);
                }
            }
        }
    }

    warn!(
        "Service {} did not confirm stopped after {} attempts",
        service_name, SERVICE_STOP_MAX_ATTEMPTS
    );
    Ok(false)
}

#[cfg(target_os = "macos")]
async fn stop_service_macos(service_name: &str) -> Result<()> {
    let plist_path = format!("/Library/LaunchDaemons/{}.plist", service_name);
    info!(
        "Stopping macOS service via sudo launchctl unload: {}",
        plist_path
    );

    // Check if plist exists
    if !std::path::Path::new(&plist_path).exists() {
        warn!(
            "Plist not found at {}, service may not be installed",
            plist_path
        );
        return Ok(());
    }

    let output = Command::new("sudo")
        .args(["launchctl", "unload", &plist_path])
        .output()
        .await
        .with_context(|| {
            format!(
                "Failed to execute sudo launchctl unload for: {}",
                plist_path
            )
        })?;

    let stderr = String::from_utf8_lossy(&output.stderr);

    if output.status.success() {
        info!("Service unloaded successfully: {}", plist_path);
        Ok(())
    } else if stderr.contains("Could not find specified service") {
        info!("Service not loaded (already stopped): {}", plist_path);
        Ok(())
    } else if stderr.contains("No such file or directory") {
        warn!("Plist not found: {}", plist_path);
        Ok(())
    } else {
        error!("Failed to unload service {}: {}", plist_path, stderr);
        Err(anyhow::anyhow!(
            "Failed to unload service {}: {}",
            plist_path,
            stderr
        ))
    }
}

#[cfg(target_os = "linux")]
async fn stop_service_linux(service_name: &str) -> Result<()> {
    info!(
        "Stopping Linux service via sudo systemctl stop: {}",
        service_name
    );

    let output = Command::new("sudo")
        .args(["systemctl", "stop", service_name])
        .output()
        .await
        .with_context(|| {
            format!(
                "Failed to execute sudo systemctl stop for service: {}",
                service_name
            )
        })?;

    let stderr = String::from_utf8_lossy(&output.stderr);

    if output.status.success() {
        info!("Service {} stopped successfully", service_name);
        Ok(())
    } else if stderr.contains("not loaded") || stderr.contains("not found") {
        warn!("Service {} not found or not loaded", service_name);
        Ok(())
    } else {
        error!("Failed to stop service {}: {}", service_name, stderr);
        Err(anyhow::anyhow!(
            "Failed to stop service {}: {}",
            service_name,
            stderr
        ))
    }
}

#[cfg(target_os = "windows")]
fn open_service_windows(
    service_name: &str,
    access: windows_service::service::ServiceAccess,
) -> windows_service::Result<windows_service::service::Service> {
    use windows_service::service_manager::{ServiceManager, ServiceManagerAccess};
    let manager = ServiceManager::local_computer(None::<&str>, ServiceManagerAccess::CONNECT)?;
    manager.open_service(service_name, access)
}

#[cfg(target_os = "windows")]
fn query_service_status_windows(
    service_name: &str,
) -> windows_service::Result<windows_service::service::ServiceStatus> {
    use windows_service::service::ServiceAccess;
    let service = open_service_windows(service_name, ServiceAccess::QUERY_STATUS)?;
    service.query_status()
}

#[cfg(target_os = "windows")]
fn service_stopped_or_missing(
    status: &windows_service::Result<windows_service::service::ServiceStatus>,
) -> bool {
    use winapi::shared::winerror::ERROR_SERVICE_DOES_NOT_EXIST;
    use windows_service::service::ServiceState;
    match status {
        Ok(s) => s.current_state == ServiceState::Stopped,
        Err(windows_service::Error::Winapi(e)) => {
            e.raw_os_error() == Some(ERROR_SERVICE_DOES_NOT_EXIST as i32)
        }
        Err(_) => false,
    }
}

/// Human-readable state for logs; None or an SCM-level error reads as "unqueryable".
#[cfg(target_os = "windows")]
fn service_state_label(
    status: Option<&windows_service::Result<windows_service::service::ServiceStatus>>,
) -> String {
    status
        .and_then(|s| s.as_ref().ok())
        .map(|s| format!("{:?}", s.current_state))
        .unwrap_or_else(|| "unqueryable".to_string())
}

// Sync SCM call on the caller's thread; not timeboxed (callers are off the restart path).
#[cfg(target_os = "windows")]
pub fn service_exists(service_name: &str) -> bool {
    query_service_status_windows(service_name).is_ok()
}

// Sync SCM call on the caller's thread; not timeboxed (callers are off the restart path).
#[cfg(target_os = "windows")]
pub fn service_not_stopped(service_name: &str) -> bool {
    use windows_service::service::ServiceState;
    match query_service_status_windows(service_name) {
        Ok(status) => status.current_state != ServiceState::Stopped,
        Err(_) => false,
    }
}

/// Pooled, timeboxed running check; None = SCM busy/unresponsive or errored (e.g. service missing).
#[cfg(target_os = "windows")]
pub async fn service_running_state(service_name: &str) -> Option<bool> {
    use windows_service::service::ServiceState;
    match query_service_status_timed(service_name).await {
        Ok(Ok(status)) => Some(status.current_state != ServiceState::Stopped),
        _ => None,
    }
}

/// True only if SCM reports the service does not exist.
#[cfg(target_os = "windows")]
fn service_missing_windows(service_name: &str) -> bool {
    use winapi::shared::winerror::ERROR_SERVICE_DOES_NOT_EXIST;
    match query_service_status_windows(service_name) {
        Err(windows_service::Error::Winapi(e)) => {
            e.raw_os_error() == Some(ERROR_SERVICE_DOES_NOT_EXIST as i32)
        }
        _ => false,
    }
}

/// The on-disk executable path from the service's SCM image path (`lpBinaryPathName`),
/// stripped of surrounding quotes and any trailing arguments.
#[cfg(target_os = "windows")]
fn service_image_exe_path_windows(service_name: &str) -> Option<std::path::PathBuf> {
    use windows_service::service::ServiceAccess;
    let service = open_service_windows(service_name, ServiceAccess::QUERY_CONFIG).ok()?;
    let config = service.query_config().ok()?;
    parse_exe_from_image_path(&config.executable_path.to_string_lossy())
}

/// Extract the executable path from a raw SCM image-path string, e.g.
/// `"C:\\path\\agent.exe" -arg` or `C:\\path\\agent.exe -arg`.
#[cfg(target_os = "windows")]
fn parse_exe_from_image_path(image_path: &str) -> Option<std::path::PathBuf> {
    let trimmed = image_path.trim();
    if trimmed.is_empty() {
        return None;
    }
    // Quoted form: take the contents of the first quoted span.
    if let Some(rest) = trimmed.strip_prefix('"') {
        if let Some(end) = rest.find('"') {
            return Some(std::path::PathBuf::from(&rest[..end]));
        }
    }
    // Unquoted: cut after the first ".exe" (case-insensitive) to drop trailing args.
    let lower = trimmed.to_ascii_lowercase();
    if let Some(idx) = lower.find(".exe") {
        return Some(std::path::PathBuf::from(&trimmed[..idx + 4]));
    }
    Some(std::path::PathBuf::from(trimmed))
}

/// Force-kill every running process whose executable is exactly `exe_path`. Matching on the
/// full path (not the image name) avoids killing sibling tools that share an `agent.exe` name.
/// The calling process is skipped. Returns (processes matched, processes killed).
#[cfg(target_os = "windows")]
async fn kill_processes_by_exe_path_windows(exe_path: &std::path::Path) -> (usize, usize) {
    use sysinfo::System;
    let target = exe_path.to_string_lossy().to_lowercase();
    let own_pid = std::process::id();
    let mut sys = System::new_all();
    sys.refresh_all();

    let (mut matched, mut killed) = (0usize, 0usize);
    for (pid, process) in sys.processes() {
        if pid.as_u32() == own_pid {
            continue;
        }
        let proc_exe = process
            .exe()
            .map(|p| p.to_string_lossy().to_lowercase())
            .unwrap_or_default();
        if !proc_exe.is_empty() && proc_exe == target {
            matched += 1;
            match kill_service_tree(pid.as_u32()).await {
                Ok(()) => killed += 1,
                Err(e) => warn!("Force-kill of pid {} failed: {}", pid, e),
            }
        }
    }
    (matched, killed)
}

#[cfg(target_os = "windows")]
async fn remove_service_windows(service_name: &str) -> Result<()> {
    if service_missing_timed(service_name).await? {
        return Ok(());
    }
    warn!("Removing existing service {}", service_name);
    if let Err(e) = stop_service_windows(service_name, false).await {
        warn!(
            "Failed to stop service {} before delete: {e:#}",
            service_name
        );
    }
    delete_service_windows(service_name).await
}

/// Mark a service for deletion via the SCM and wait for it to disappear, so a follow-up
/// reinstall can recreate it under the same name without hitting `ERROR_SERVICE_MARKED_FOR_DELETE`.
#[cfg(target_os = "windows")]
async fn delete_service_windows(service_name: &str) -> Result<()> {
    use winapi::shared::winerror::{ERROR_SERVICE_DOES_NOT_EXIST, ERROR_SERVICE_MARKED_FOR_DELETE};
    use windows_service::service::ServiceAccess;

    if service_missing_timed(service_name)
        .await
        .unwrap_or_else(|e| {
            warn!(
                "Existence query for service {} failed before delete: {e:#}",
                service_name
            );
            false
        })
    {
        return Ok(());
    }

    // The handle is opened, used, and dropped inside the closure — SCM only finalizes removal
    // once the last open handle is released.
    let name = service_name.to_string();
    match scm_call_timed(
        service_name,
        "delete call",
        SCM_QUERY_TIMEOUT_SECS,
        move || open_service_windows(&name, ServiceAccess::DELETE)?.delete(),
    )
    .await?
    {
        Ok(()) => {}
        Err(windows_service::Error::Winapi(e))
            if e.raw_os_error() == Some(ERROR_SERVICE_DOES_NOT_EXIST as i32) =>
        {
            return Ok(());
        }
        Err(windows_service::Error::Winapi(e))
            if e.raw_os_error() == Some(ERROR_SERVICE_MARKED_FOR_DELETE as i32) =>
        {
            info!(
                "Service {} is already marked for deletion; waiting for it to go",
                service_name
            );
        }
        Err(e) => {
            return Err(e)
                .with_context(|| format!("open/DeleteService failed for {}", service_name))
        }
    }

    let mut query_failures = 0u32;
    for _ in 1..=SERVICE_STOP_MAX_ATTEMPTS {
        match service_missing_timed(service_name).await {
            Ok(true) => return Ok(()),
            Ok(false) => query_failures = 0,
            Err(e) => {
                query_failures += 1;
                warn!(
                    "Existence query for service {} failed while confirming deletion: {e:#}",
                    service_name
                );
                if query_failures >= SCM_QUERY_MAX_CONSECUTIVE_FAILURES {
                    return Err(anyhow::anyhow!(
                        "SCM unresponsive while confirming deletion of service {}",
                        service_name
                    ));
                }
            }
        }
        sleep(Duration::from_millis(PROCESS_CHECK_INTERVAL_MS)).await;
    }

    if service_missing_timed(service_name).await.unwrap_or(false) {
        Ok(())
    } else {
        Err(anyhow::anyhow!(
            "service {} still present after delete request",
            service_name
        ))
    }
}

/// `service_missing_windows` off-runtime with a timeout; the outer Err is an unresponsive SCM.
#[cfg(target_os = "windows")]
async fn service_missing_timed(service_name: &str) -> Result<bool> {
    let name = service_name.to_string();
    Ok(scm_call_timed(
        service_name,
        "existence query",
        SCM_QUERY_TIMEOUT_SECS,
        move || service_missing_windows(&name),
    )
    .await?)
}

#[cfg(test)]
#[path = "system_service_tests.rs"]
mod tests;
