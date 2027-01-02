mod env;
mod output;
mod tempfile;

use tokio::sync::watch;

#[cfg(unix)]
mod unix;
#[cfg(windows)]
pub(crate) mod windows;

#[cfg(unix)]
pub(crate) use unix::console_user_present;
#[cfg(unix)]
pub(crate) use unix::execute_cancellable_script;
#[cfg(unix)]
pub use unix::execute_script;
#[cfg(windows)]
pub(crate) use windows::execute_cancellable_script;
#[cfg(windows)]
pub use windows::execute_script;
#[cfg(windows)]
pub(crate) use windows::{cannot_elevate, console_user_present, refused_from_admin_context};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Privilege {
    Agent,
    User,
    #[cfg(windows)]
    ElevatedUser,
}

pub struct ScriptParams<'a> {
    pub code: &'a str,
    pub shell: &'a str,
    pub args: &'a [String],
    pub timeout_secs: u32,
    pub privilege: Privilege,
    pub env_vars: &'a [String],
}

pub struct ExecResult {
    pub stdout: String,
    pub stderr: String,
    pub retcode: i32,
    pub timed_out: bool,
    pub cancelled: bool,
    pub agent_failure: Option<AgentFailure>,
}

#[derive(Clone, Default)]
pub(crate) struct ExecutionCancellation(Option<watch::Receiver<bool>>);

impl ExecutionCancellation {
    pub(crate) fn new(signal: watch::Receiver<bool>) -> Self {
        Self(Some(signal))
    }

    pub(crate) fn is_cancelled(&self) -> bool {
        self.0.as_ref().is_some_and(|signal| *signal.borrow())
    }

    #[cfg(windows)]
    pub(crate) fn is_enabled(&self) -> bool {
        self.0.is_some()
    }

    pub(crate) async fn cancelled(&mut self) {
        if let Some(signal) = &mut self.0 {
            if signal.wait_for(|requested| *requested).await.is_ok() {
                return;
            }
        }
        std::future::pending::<()>().await;
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AgentFailure {
    NoUserSession,
    CouldNotLaunch,
    LostProcess,
}

#[derive(Debug, thiserror::Error)]
#[error("{0}")]
pub(crate) struct NoInteractiveUser(pub &'static str);

impl ExecResult {
    pub(crate) fn interrupted(
        stdout: String,
        mut stderr: String,
        timeout_secs: u32,
        cancelled: bool,
    ) -> Self {
        if !cancelled {
            stderr.push_str(&format!("\nScript timed out after {timeout_secs} seconds"));
        }
        Self {
            stdout,
            stderr,
            retcode: if cancelled { 130 } else { 98 },
            timed_out: !cancelled,
            cancelled,
            agent_failure: None,
        }
    }

    pub(crate) fn cancelled_before_start() -> Self {
        Self::interrupted(String::new(), String::new(), 0, true)
    }

    pub(crate) fn after_cancellation(
        stdout: String,
        stderr: String,
        termination: anyhow::Result<()>,
    ) -> Self {
        match termination {
            Ok(()) => Self::interrupted(stdout, stderr, 0, true),
            Err(error) => Self::lost_process(
                stdout,
                stderr,
                format!("Could not confirm cancellation: {error:#}"),
            ),
        }
    }

    pub(crate) fn lost_process(
        stdout: String,
        stderr: String,
        diagnostic: impl std::fmt::Display,
    ) -> Self {
        Self {
            stdout,
            stderr: format!("{stderr}\n{diagnostic}"),
            retcode: 1,
            timed_out: false,
            cancelled: false,
            agent_failure: Some(AgentFailure::LostProcess),
        }
    }

    pub(crate) fn not_launched(e: anyhow::Error) -> Self {
        let agent_failure = if e.is::<NoInteractiveUser>() {
            AgentFailure::NoUserSession
        } else {
            AgentFailure::CouldNotLaunch
        };
        Self {
            stdout: String::new(),
            stderr: e.to_string(),
            retcode: 85,
            timed_out: false,
            cancelled: false,
            agent_failure: Some(agent_failure),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unconfirmed_cancellation_keeps_output_and_reports_lost_process() {
        let result = ExecResult::after_cancellation(
            "partial stdout".into(),
            "partial stderr".into(),
            Err(anyhow::anyhow!("could not wait for the process")),
        );

        assert_eq!(result.stdout, "partial stdout");
        assert_eq!(
            result.stderr,
            "partial stderr\nCould not confirm cancellation: could not wait for the process"
        );
        assert_eq!(result.agent_failure, Some(AgentFailure::LostProcess));
        assert!(!result.cancelled);
        assert!(!result.timed_out);
    }
}
