use std::fmt;

use serde::{Deserialize, Serialize};

/// The fixed local name under which the agent answers the chat.
#[cfg(target_os = "macos")]
pub const ENDPOINT: &str = "/var/run/openframe/chat.sock";
#[cfg(windows)]
pub const ENDPOINT: &str = r"\\.\pipe\ProtectedPrefix\Administrators\OpenFrame\chat";

/// The agent's whole answer, as JSON up to the end of the connection; a refused caller gets no bytes.
#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatSettings {
    pub token: String,
    pub server_url: String,
    pub machine_id: String,
}

// Manual Debug so `{:?}` never leaks the device token.
impl fmt::Debug for ChatSettings {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ChatSettings")
            .field("token", &"<redacted>")
            .field("server_url", &self.server_url)
            .field("machine_id", &self.machine_id)
            .finish()
    }
}

#[cfg(test)]
#[path = "chat_channel_tests.rs"]
mod tests;
