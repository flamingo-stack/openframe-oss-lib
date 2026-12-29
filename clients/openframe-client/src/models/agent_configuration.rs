use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
pub struct AgentConfiguration {
    pub machine_id: String,
    pub client_id: String,
    pub client_secret: String,
    pub access_token: String,
    pub refresh_token: String,
    /// The secret replacing `client_secret`, kept until the server is known to have taken it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub pending_client_secret: Option<String>,
    /// The secret and the reinstall record were both replaced after `secured` was locked.
    #[serde(default)]
    pub client_secret_replaced: bool,
}
