use serde::{Deserialize, Serialize};

pub const OS_UPDATE_SCAN_KIND: &str = "os-update-scan";

/// The backend's command to look for OS updates now; the report is the answer.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsUpdateScanMessage {
    pub request_id: String,
}
