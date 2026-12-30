use anyhow::Result;
use serde::{Deserialize, Serialize};
use std::marker::PhantomData;

#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum ScriptShell {
    Powershell,
    Cmd,
    Bash,
    Python,
    Nushell,
    Shell,
}

impl ScriptShell {
    pub fn as_param(self) -> &'static str {
        match self {
            ScriptShell::Powershell => "powershell",
            ScriptShell::Cmd => "cmd",
            ScriptShell::Bash => "bash",
            ScriptShell::Shell => "sh",
            ScriptShell::Python => "python",
            ScriptShell::Nushell => "nushell",
        }
    }
}

#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum PrivilegeLevel {
    User,
    Admin,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum PrivilegePolicy {
    #[default]
    AsRequested,
    InteractiveElevated,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScriptEnvVar {
    pub name: String,
    pub value: String,
    #[serde(default)]
    pub secret: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScriptSpec {
    pub code: String,
    pub shell: ScriptShell,
    #[serde(default)]
    pub privilege_level: Option<PrivilegeLevel>,
    #[serde(default)]
    pub args: Option<Vec<String>>,
    #[serde(default)]
    pub timeout_seconds: Option<u64>,
    #[serde(default)]
    pub env_vars: Option<Vec<ScriptEnvVar>>,
}

impl ScriptSpec {
    fn to_request<'a>(
        &'a self,
        execution_id: &'a str,
        script_id: Option<&'a str>,
        schedule_id: Option<&'a str>,
    ) -> ExecutionRequest<'a> {
        ExecutionRequest {
            execution_id,
            code: &self.code,
            shell: self.shell,
            privilege: self.privilege_level.unwrap_or(PrivilegeLevel::Admin),
            args: self.args.as_deref().unwrap_or(&[]),
            timeout_secs: self.timeout_seconds.unwrap_or_else(default_timeout),
            env_vars: self
                .env_vars
                .as_deref()
                .unwrap_or(&[])
                .iter()
                .map(|e| format!("{}={}", e.name, e.value))
                .collect(),
            script_id,
            schedule_id,
            privilege_policy: PrivilegePolicy::default(),
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScriptMessage {
    pub execution_id: String,
    #[serde(default)]
    pub machine_id: Option<String>,
    #[serde(default)]
    pub schedule_id: Option<String>,
    #[serde(default)]
    pub script_id: Option<String>,
    #[serde(flatten)]
    pub spec: ScriptSpec,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScriptScheduleExecutionItem {
    pub script_id: String,
    #[serde(flatten)]
    pub spec: ScriptSpec,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScriptScheduleExecutionMessage {
    pub execution_id: String,
    #[serde(default)]
    pub schedule_id: Option<String>,
    #[serde(default)]
    pub machine_id: Option<String>,
    #[serde(default)]
    pub initiated_by: Option<String>,
    #[serde(default)]
    pub scripts: Vec<ScriptScheduleExecutionItem>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommandMessage {
    pub execution_id: String,
    pub code: String,
    pub shell: ScriptShell,
    #[serde(default)]
    pub privilege_level: Option<PrivilegeLevel>,
    #[serde(default = "default_timeout")]
    pub timeout: u64,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct CancelExecutionMessage {
    pub execution_id: String,
}

pub(crate) const EXECUTION_CANCEL_KIND: &str = "command-cancel";

fn default_timeout() -> u64 {
    900
}

#[derive(Debug, Clone, Serialize)]
pub struct RmmResult {
    pub execution_id: String,
    pub machine_id: String,
    pub stdout: String,
    pub stderr: String,
    pub exit_code: i32,
    pub execution_time_ms: u64,
    pub timed_out: bool,
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub cancelled: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub failure_reason: Option<FailureReason>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub script_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub schedule_id: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum FailureReason {
    AgentTimedOut,
    NoUserSession,
    CouldNotLaunch,
    Interrupted,
}

impl FailureReason {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::AgentTimedOut => "AGENT_TIMED_OUT",
            Self::NoUserSession => "NO_USER_SESSION",
            Self::CouldNotLaunch => "COULD_NOT_LAUNCH",
            Self::Interrupted => "INTERRUPTED",
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExecutionAck {
    pub execution_id: String,
    pub machine_id: String,
    pub schedule_id: Option<String>,
    pub script_ids: Vec<String>,
}

pub const EXECUTION_ACK_KIND: &str = "execution.acknowledge";
pub const INSTALLED_AGENT_KIND: &str = "installed-agent";

pub fn requires_stream_ack(subject: &str) -> bool {
    subject.ends_with(EXECUTION_ACK_KIND)
        || subject.ends_with(super::DELIVERY_RESULT_KIND)
        || subject.ends_with(super::PACKAGE_UPDATE_STATUS_KIND)
        || subject.ends_with(super::PACKAGE_ADOPT_STATUS_KIND)
        || subject.ends_with(super::OS_UPDATE_INSTALL_RESULT_KIND)
        || subject.ends_with(super::OS_UPDATE_RESTART_STATUS_KIND)
        || subject.ends_with(INSTALLED_AGENT_KIND)
        || subject.ends_with(super::HOSTNAME_KIND)
        || subject.ends_with(super::OS_INFO_KIND)
}

pub struct ExecutionRequest<'a> {
    pub execution_id: &'a str,
    pub code: &'a str,
    pub shell: ScriptShell,
    pub privilege: PrivilegeLevel,
    pub args: &'a [String],
    pub timeout_secs: u64,
    pub env_vars: Vec<String>,
    pub script_id: Option<&'a str>,
    pub schedule_id: Option<&'a str>,
    pub privilege_policy: PrivilegePolicy,
}

pub trait ExecutionMessage: Sized + Send {
    const KIND: &'static str;
    const RESULT_KIND: &'static str = Self::KIND;
    const PRIVILEGE_POLICY: PrivilegePolicy = PrivilegePolicy::AsRequested;
    const CANCELLABLE: bool = false;

    fn from_payload(payload: &str) -> Result<Self>;
    fn execution_id(&self) -> &str;
    fn to_requests(&self) -> Vec<ExecutionRequest<'_>>;

    fn schedule_id(&self) -> Option<&str> {
        None
    }
}

impl ExecutionMessage for CommandMessage {
    const KIND: &'static str = "command-execution";
    const CANCELLABLE: bool = true;

    fn from_payload(payload: &str) -> Result<Self> {
        Ok(serde_json::from_str(payload)?)
    }

    fn execution_id(&self) -> &str {
        &self.execution_id
    }

    fn to_requests(&self) -> Vec<ExecutionRequest<'_>> {
        vec![ExecutionRequest {
            execution_id: &self.execution_id,
            code: &self.code,
            shell: self.shell,
            privilege: self.privilege_level.unwrap_or(PrivilegeLevel::Admin),
            args: &[],
            timeout_secs: self.timeout,
            env_vars: Vec::new(),
            script_id: None,
            schedule_id: None,
            privilege_policy: PrivilegePolicy::default(),
        }]
    }
}

impl ExecutionMessage for ScriptMessage {
    const KIND: &'static str = "script-execution";
    const CANCELLABLE: bool = true;

    fn from_payload(payload: &str) -> Result<Self> {
        Ok(serde_json::from_str(payload)?)
    }

    fn execution_id(&self) -> &str {
        &self.execution_id
    }

    fn schedule_id(&self) -> Option<&str> {
        self.schedule_id.as_deref()
    }

    fn to_requests(&self) -> Vec<ExecutionRequest<'_>> {
        vec![self.spec.to_request(
            &self.execution_id,
            self.script_id.as_deref(),
            self.schedule_id.as_deref(),
        )]
    }
}

pub trait ScriptRoute {
    const KIND: &'static str;
    const PRIVILEGE_POLICY: PrivilegePolicy = PrivilegePolicy::AsRequested;
}

#[derive(Debug, Clone)]
pub struct RoutedScriptMessage<R: ScriptRoute> {
    pub message: ScriptMessage,
    _route: PhantomData<fn() -> R>,
}

impl<R: ScriptRoute + 'static> ExecutionMessage for RoutedScriptMessage<R> {
    const KIND: &'static str = R::KIND;
    const PRIVILEGE_POLICY: PrivilegePolicy = R::PRIVILEGE_POLICY;

    fn from_payload(payload: &str) -> Result<Self> {
        Ok(Self {
            message: serde_json::from_str(payload)?,
            _route: PhantomData,
        })
    }

    fn execution_id(&self) -> &str {
        self.message.execution_id()
    }

    fn schedule_id(&self) -> Option<&str> {
        self.message.schedule_id()
    }

    fn to_requests(&self) -> Vec<ExecutionRequest<'_>> {
        self.message.to_requests()
    }
}

#[derive(Debug, Clone, Copy)]
pub struct BootstrapRoute;

impl ScriptRoute for BootstrapRoute {
    const KIND: &'static str = "script-bootstrap-execution";
}

#[derive(Debug, Clone, Copy)]
pub struct SoftwareRoute;

impl ScriptRoute for SoftwareRoute {
    const KIND: &'static str = "software-execution";
    const PRIVILEGE_POLICY: PrivilegePolicy = PrivilegePolicy::InteractiveElevated;
}

pub type BootstrapScriptMessage = RoutedScriptMessage<BootstrapRoute>;
pub type SoftwareScriptMessage = RoutedScriptMessage<SoftwareRoute>;

impl ExecutionMessage for ScriptScheduleExecutionMessage {
    const KIND: &'static str = "script-schedule-execution";
    const RESULT_KIND: &'static str = ScriptMessage::KIND;

    fn from_payload(payload: &str) -> Result<Self> {
        Ok(serde_json::from_str(payload)?)
    }

    fn execution_id(&self) -> &str {
        &self.execution_id
    }

    fn schedule_id(&self) -> Option<&str> {
        self.schedule_id.as_deref()
    }

    fn to_requests(&self) -> Vec<ExecutionRequest<'_>> {
        self.scripts
            .iter()
            .map(|item| {
                item.spec.to_request(
                    &self.execution_id,
                    Some(&item.script_id),
                    self.schedule_id.as_deref(),
                )
            })
            .collect()
    }
}

#[cfg(test)]
#[path = "execution_tests.rs"]
mod tests;
