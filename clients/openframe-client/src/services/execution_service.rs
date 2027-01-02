use std::collections::{hash_map::Entry, HashMap};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Instant;

use tokio::sync::watch;

use crate::executor::ExecutionCancellation;
use crate::models::{ExecutionRequest, FailureReason, Feature, FeatureFlags, RmmResult};

#[cfg(windows)]
use crate::models::PrivilegePolicy;
#[cfg(any(unix, windows))]
use crate::{executor::Privilege, models::PrivilegeLevel};

#[derive(Clone, Default)]
pub struct ExecutionService {
    running: Arc<AtomicUsize>,
    cancellable: Arc<Mutex<HashMap<String, watch::Sender<bool>>>>,
    failure_reasons: bool,
}

pub(crate) struct InFlightExecution<'a> {
    registry: &'a Mutex<HashMap<String, watch::Sender<bool>>>,
    execution_id: &'a str,
    pub(crate) cancellation: ExecutionCancellation,
}

impl Drop for InFlightExecution<'_> {
    fn drop(&mut self) {
        self.registry.lock().unwrap().remove(self.execution_id);
    }
}

struct Running(Arc<AtomicUsize>);

#[derive(Clone)]
pub struct RunningScripts(Arc<AtomicUsize>);

impl RunningScripts {
    pub fn any(&self) -> bool {
        self.0.load(Ordering::Acquire) > 0
    }
}

impl Drop for Running {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::AcqRel);
    }
}

impl ExecutionService {
    pub fn new(flags: &FeatureFlags) -> Self {
        Self {
            running: Arc::default(),
            cancellable: Arc::default(),
            failure_reasons: flags.is_enabled(Feature::ScriptFailureReason),
        }
    }

    pub fn running_scripts(&self) -> RunningScripts {
        RunningScripts(self.running.clone())
    }

    pub(crate) fn register_cancellable<'a>(
        &'a self,
        execution_id: &'a str,
    ) -> Option<InFlightExecution<'a>> {
        let mut registry = self.cancellable.lock().unwrap();
        let Entry::Vacant(entry) = registry.entry(execution_id.to_owned()) else {
            return None;
        };
        let (sender, receiver) = watch::channel(false);
        entry.insert(sender);
        Some(InFlightExecution {
            registry: &self.cancellable,
            execution_id,
            cancellation: ExecutionCancellation::new(receiver),
        })
    }

    pub(crate) fn cancel(&self, execution_id: &str) -> bool {
        self.cancellable
            .lock()
            .unwrap()
            .get(execution_id)
            .is_some_and(|sender| !sender.send_replace(true))
    }

    fn track(&self) -> Running {
        self.running.fetch_add(1, Ordering::AcqRel);
        Running(self.running.clone())
    }

    #[cfg(test)]
    pub(crate) fn running_for_tests(&self) -> impl Drop {
        self.track()
    }

    pub async fn execute(&self, req: &ExecutionRequest<'_>, machine_id: &str) -> RmmResult {
        self.execute_cancellable(req, machine_id, ExecutionCancellation::default())
            .await
    }

    pub(crate) async fn execute_cancellable(
        &self,
        req: &ExecutionRequest<'_>,
        machine_id: &str,
        cancellation: ExecutionCancellation,
    ) -> RmmResult {
        let _running = self.track();
        let start = Instant::now();

        #[cfg(any(unix, windows))]
        {
            use crate::executor::{execute_cancellable_script, AgentFailure, ScriptParams};
            use tracing::{info, warn};

            let timeout_secs = match req.timeout_secs {
                0 => 900,
                t => t.min(u32::MAX as u64) as u32,
            };
            let privilege = resolve_privilege(req);

            info!(
                execution_id = req.execution_id,
                privilege = ?privilege,
                "Executing script"
            );

            let params = |privilege| ScriptParams {
                code: req.code,
                shell: req.shell.as_param(),
                args: req.args,
                timeout_secs,
                privilege,
                env_vars: &req.env_vars,
            };
            let (privilege, result) = run_with_fallback(req.execution_id, privilege, |privilege| {
                execute_cancellable_script(params(privilege), cancellation.clone())
            })
            .await;

            let failure_reason = failure_reason(&result);
            if let Some(failure) = result.agent_failure {
                let what = match failure {
                    AgentFailure::LostProcess => "Lost the script process",
                    AgentFailure::NoUserSession | AgentFailure::CouldNotLaunch => {
                        "Script did not start"
                    }
                };
                warn!(
                    execution_id = req.execution_id,
                    privilege = ?privilege,
                    failure_reason = failure_reason.map_or("-", FailureReason::as_str),
                    detail = %result.stderr,
                    "{what}"
                );
            }
            let (error, failure_reason) = if self.failure_reasons {
                (
                    result.agent_failure.map(|_| result.stderr.clone()),
                    failure_reason,
                )
            } else {
                ((result.retcode == 85).then(|| result.stderr.clone()), None)
            };

            RmmResult {
                execution_id: req.execution_id.to_string(),
                machine_id: machine_id.to_string(),
                stdout: result.stdout,
                stderr: result.stderr,
                exit_code: result.retcode,
                execution_time_ms: start.elapsed().as_millis() as u64,
                timed_out: result.timed_out,
                cancelled: result.cancelled,
                error,
                failure_reason,
                script_id: req.script_id.map(str::to_string),
                schedule_id: req.schedule_id.map(str::to_string),
            }
        }

        #[cfg(not(any(unix, windows)))]
        {
            RmmResult {
                execution_id: req.execution_id.to_string(),
                machine_id: machine_id.to_string(),
                stdout: String::new(),
                stderr: "execution is not supported on this platform".to_string(),
                exit_code: 85,
                execution_time_ms: start.elapsed().as_millis() as u64,
                timed_out: false,
                cancelled: cancellation.is_cancelled(),
                error: Some("unsupported platform".to_string()),
                failure_reason: Some(FailureReason::CouldNotLaunch),
                script_id: req.script_id.map(str::to_string),
                schedule_id: req.schedule_id.map(str::to_string),
            }
        }
    }
}

#[cfg(any(unix, windows))]
fn failure_reason(result: &crate::executor::ExecResult) -> Option<FailureReason> {
    use crate::executor::AgentFailure;

    if result.timed_out {
        return Some(FailureReason::AgentTimedOut);
    }
    result.agent_failure.map(|failure| match failure {
        AgentFailure::NoUserSession => FailureReason::NoUserSession,
        AgentFailure::CouldNotLaunch | AgentFailure::LostProcess => FailureReason::CouldNotLaunch,
    })
}

#[cfg(any(unix, windows))]
fn base_privilege(level: PrivilegeLevel) -> Privilege {
    match level {
        PrivilegeLevel::Admin => Privilege::Agent,
        PrivilegeLevel::User => Privilege::User,
    }
}

#[cfg(windows)]
fn resolve_privilege(req: &ExecutionRequest<'_>) -> Privilege {
    match req.privilege_policy {
        PrivilegePolicy::InteractiveElevated => Privilege::ElevatedUser,
        PrivilegePolicy::AsRequested => base_privilege(req.privilege),
    }
}

#[cfg(unix)]
fn resolve_privilege(req: &ExecutionRequest<'_>) -> Privilege {
    base_privilege(req.privilege)
}

#[cfg(any(unix, windows))]
async fn run_with_fallback<F, Fut>(
    execution_id: &str,
    privilege: Privilege,
    run: F,
) -> (Privilege, crate::executor::ExecResult)
where
    F: Fn(Privilege) -> Fut,
    Fut: std::future::Future<Output = crate::executor::ExecResult>,
{
    let first = run(privilege).await;
    let Some(fallback) = fallback_privilege(privilege, &first) else {
        return (privilege, first);
    };
    tracing::info!(
        execution_id,
        retcode = first.retcode,
        stderr = %first.stderr.trim(),
        "winget refused the elevated run for a user-scope package, running the script again as the console user"
    );
    let mut result = run(fallback).await;
    result.stderr = format!(
        "winget refused the elevated run (exit 0x{:08X}), ran it again as the console user\n{}",
        first.retcode as u32, result.stderr
    );
    (fallback, result)
}

#[cfg(windows)]
fn fallback_privilege(
    privilege: Privilege,
    result: &crate::executor::ExecResult,
) -> Option<Privilege> {
    (privilege == Privilege::ElevatedUser && crate::executor::refused_from_admin_context(result))
        .then_some(Privilege::User)
}

#[cfg(unix)]
fn fallback_privilege(_: Privilege, _: &crate::executor::ExecResult) -> Option<Privilege> {
    None
}

#[cfg(all(test, unix))]
#[path = "execution_service_tests.rs"]
mod tests;

#[cfg(all(test, windows))]
#[path = "execution_service_windows_tests.rs"]
mod windows_tests;
