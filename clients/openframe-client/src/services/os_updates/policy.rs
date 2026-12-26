use std::path::PathBuf;
use std::sync::{Arc, Mutex, PoisonError};

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use tracing::{info, warn};

use crate::platform::DirectoryManager;
use crate::services::deactivation_service::DeactivationService;
use crate::services::AgentConfigurationService;
use crate::utils::fs::{atomic_write, read_json_or_quarantine};

/// Whether an enabled OpenFrame policy updates the device, as the backend last said. Kept over a
/// restart: the agent settles whose the updates are before the backend can be asked again.
pub struct OsUpdatePolicyService {
    path: PathBuf,
    config_service: AgentConfigurationService,
    deactivation: Arc<DeactivationService>,
    said: Mutex<Option<Said>>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Said {
    machine_id: String,
    auto_update_by_policy: bool,
}

impl OsUpdatePolicyService {
    pub fn load(
        directory_manager: &DirectoryManager,
        config_service: AgentConfigurationService,
        deactivation: Arc<DeactivationService>,
    ) -> Self {
        let path = directory_manager
            .secured_dir()
            .join("os_update_policy.json");
        let said = match read_json_or_quarantine::<Said>(&path) {
            Ok(file) => file.parsed(),
            Err(e) => {
                warn!(path = %path.display(), "Failed to read whether a policy updates the device: {:#}", e);
                None
            }
        };
        info!(?said, "OS update policy state loaded");
        Self {
            path,
            config_service,
            deactivation,
            said: Mutex::new(said),
        }
    }

    /// `false` until the backend says otherwise for this registration: every report carries it, and
    /// the backend answers one that is wrong with the right state and stays silent on the rest.
    pub fn auto_update_by_policy(&self) -> bool {
        let said = self.said.lock().unwrap_or_else(PoisonError::into_inner);
        said.as_ref().is_some_and(|said| {
            let of_another = self
                .config_service
                .get_machine_id()
                .is_ok_and(|machine_id| machine_id != said.machine_id);
            said.auto_update_by_policy && !of_another
        })
    }

    /// Whether Windows' own automatic updates are to be off: a policy updates the device and the
    /// agent is not suspended, which installs nothing.
    pub fn takes_over(&self) -> bool {
        self.auto_update_by_policy() && !self.deactivation.is_suspended()
    }

    /// `true`: it changed, and the OS updates report is to be woken to act on it at once.
    pub fn apply(&self, machine_id: &str, auto_update_by_policy: bool) -> Result<bool> {
        let new = Said {
            machine_id: machine_id.to_string(),
            auto_update_by_policy,
        };
        let mut said = self.said.lock().unwrap_or_else(PoisonError::into_inner);
        if said.as_ref() == Some(&new) {
            return Ok(false);
        }
        atomic_write(&self.path, serde_json::to_vec_pretty(&new)?).with_context(|| {
            format!(
                "failed to persist the OS update policy state to {}",
                self.path.display()
            )
        })?;
        info!(auto_update_by_policy, "OS update policy state changed");
        *said = Some(new);
        Ok(true)
    }
}

#[cfg(test)]
#[path = "policy_tests.rs"]
mod tests;
