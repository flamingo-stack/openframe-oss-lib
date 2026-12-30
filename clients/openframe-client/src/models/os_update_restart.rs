use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};

pub const OS_UPDATE_RESTART_KIND: &str = "os-update-restart";
pub const OS_UPDATE_RESTART_STATUS_KIND: &str = "os-update.restart-status";

pub fn os_update_restart_status_subject(machine_id: &str) -> String {
    format!("machine.{}.{}", machine_id, OS_UPDATE_RESTART_STATUS_KIND)
}

/// The restart prompt as it stands: the agent asks, the chat answers on the same subject.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsUpdateRestartStatusMessage {
    pub event_id: String,
    /// The install or restart command the prompt is for.
    pub request_id: String,
    pub machine_id: String,
    pub at: String,
    pub state: OsUpdateRestartState,
    /// With `Asked`: whether the user may restart from the prompt; not on a server, nor while
    /// someone else is signed in too.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub restart_now: Option<bool>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum OsUpdateRestartState {
    Asked,
    Postponed,
    RestartNow,
    /// A forced restart the agent kept for its work was not made in time and is given up.
    Dropped,
}

/// The backend's command to restart Windows for its installed updates; its `DeliveryRef` rides
/// the same envelope.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsUpdateRestartMessage {
    pub request_id: String,
    /// Absent: `Force`, from a backend older than the modes.
    #[serde(default)]
    pub mode: OsUpdateRestartMode,
    /// With `Force`: how long before the restart its user is warned.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub countdown_seconds: Option<u32>,
    /// With `Force`: not made from then on, so a device that was offline at its deadline does not
    /// restart once it is back. Absent: no limit, from a backend older than the field.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub valid_until: Option<DateTime<Utc>>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum OsUpdateRestartMode {
    /// The user is asked and may put it off.
    Ask,
    #[default]
    Force,
    /// A mode newer than this agent.
    #[serde(other)]
    Unknown,
}

#[cfg(test)]
#[path = "os_update_restart_tests.rs"]
mod tests;
