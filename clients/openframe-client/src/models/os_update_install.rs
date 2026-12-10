use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};

pub const OS_UPDATE_INSTALL_KIND: &str = "os-update-install";
pub const OS_UPDATE_INSTALL_RESULT_KIND: &str = "os-update.install-result";

/// The backend's command to install OS updates; its `DeliveryRef` rides the same envelope.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsUpdateInstallMessage {
    pub request_id: String,
    /// `updateId:revision` of every update to install.
    #[serde(default)]
    pub identifiers: Vec<String>,
    /// No batch starts at or after it: the end of the maintenance window the backend sent the
    /// command for. Absent: install now.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub start_before: Option<DateTime<Utc>>,
    /// The policy's restart deadline, as yet only whether there is one: without it the device
    /// restarts when its user does.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub restart_deadline_seconds: Option<i64>,
}

/// One per update of a command, not one per command.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsUpdateInstallResultMessage {
    pub request_id: String,
    pub identifier: String,
    pub outcome: OsUpdateInstallOutcome,
    /// With `Failed`: an HRESULT as `0x80070002`, or a symbolic reason. With `NotStarted`: why.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error_code: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum OsUpdateInstallOutcome {
    Installed,
    RestartPending,
    Failed,
    /// Nothing was installed and nothing changed; the backend sends it again later.
    NotStarted,
}

pub fn os_update_install_result_subject(machine_id: &str) -> String {
    format!("machine.{}.{}", machine_id, OS_UPDATE_INSTALL_RESULT_KIND)
}

#[cfg(test)]
#[path = "os_update_install_tests.rs"]
mod tests;
