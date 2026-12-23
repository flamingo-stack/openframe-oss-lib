use serde::{Deserialize, Serialize};

pub const OS_UPDATE_POLICY_STATE_KIND: &str = "os-update-policy-state";

/// The backend's state, not a command: the one with the highest sequence holds.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsUpdatePolicyStateMessage {
    /// An enabled policy updates the device: only then Windows' own automatic updates go off.
    pub auto_update_by_policy: bool,
}
