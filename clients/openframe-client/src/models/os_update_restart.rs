use serde::{Deserialize, Serialize};

pub const OS_UPDATE_RESTART_KIND: &str = "os-update-restart";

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
