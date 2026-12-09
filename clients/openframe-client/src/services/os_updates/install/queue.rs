use std::path::PathBuf;
use std::sync::{Mutex, MutexGuard, PoisonError};

use anyhow::{Context, Result};
use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use tokio::sync::Notify;
use tracing::{info, warn};

use crate::models::OsUpdateInstallMessage;
use crate::utils::fs::{atomic_write, read_json_or_quarantine};

/// Finished requests remembered, so a repeat of one is not installed again.
const FINISHED_MEMORY: usize = 100;

/// An accepted install command, as written down: the delivery answered DONE once it is on disk.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct InstallCommand {
    pub machine_id: String,
    pub request_id: String,
    pub identifiers: Vec<String>,
    /// Unix seconds.
    pub accepted_at: u64,
    #[serde(default)]
    pub start_before: Option<DateTime<Utc>>,
    /// Windows was asked to restart for it once already; it is not asked again.
    #[serde(default)]
    pub restart_asked: bool,
}

#[derive(Debug, Default, Serialize, Deserialize)]
struct Commands {
    #[serde(default)]
    pending: Vec<InstallCommand>,
    #[serde(default)]
    finished: Vec<String>,
}

#[derive(Debug, PartialEq, Eq)]
pub enum Accepted {
    New,
    /// The same request is already waiting; nothing new.
    AlreadyPending,
    /// The same request finished lately; it is not installed again.
    AlreadyFinished,
}

/// The install commands the agent owes results for, kept on disk so a restart or a self-update
/// in between loses none.
pub struct InstallQueue {
    path: PathBuf,
    state: Mutex<Commands>,
    changed: Notify,
}

impl InstallQueue {
    pub fn load(path: PathBuf) -> Self {
        let state = match read_json_or_quarantine::<Commands>(&path) {
            Ok(file) => file.parsed().unwrap_or_default(),
            Err(e) => {
                warn!(path = %path.display(), "Failed to read OS update install commands, starting empty: {:#}", e);
                Commands::default()
            }
        };
        info!(
            pending = state.pending.len(),
            "OS update install commands loaded"
        );
        Self {
            path,
            state: Mutex::new(state),
            changed: Notify::new(),
        }
    }

    /// Writes the command down; the delivery is answered only after this returns `Ok`.
    pub fn accept(
        &self,
        machine_id: &str,
        message: OsUpdateInstallMessage,
        now: u64,
    ) -> Result<Accepted> {
        let mut state = self.state();
        if state
            .pending
            .iter()
            .any(|command| command.request_id == message.request_id)
        {
            return Ok(Accepted::AlreadyPending);
        }
        if state.finished.contains(&message.request_id) {
            return Ok(Accepted::AlreadyFinished);
        }
        state.pending.push(InstallCommand {
            machine_id: machine_id.to_string(),
            request_id: message.request_id,
            identifiers: message.identifiers,
            accepted_at: now,
            start_before: message.start_before,
            restart_asked: false,
        });
        if let Err(e) = self.save(&state) {
            state.pending.pop();
            return Err(e);
        }
        drop(state);
        self.changed.notify_one();
        Ok(Accepted::New)
    }

    /// The oldest command still owed.
    pub fn next(&self) -> Option<InstallCommand> {
        self.state().pending.first().cloned()
    }

    /// Its results are in the outbox: the command is done.
    pub fn finish(&self, request_id: &str) -> Result<()> {
        let mut state = self.state();
        state
            .pending
            .retain(|command| command.request_id != request_id);
        state.finished.retain(|finished| finished != request_id);
        state.finished.push(request_id.to_string());
        let over = state.finished.len().saturating_sub(FINISHED_MEMORY);
        state.finished.drain(..over);
        self.save(&state)
    }

    /// Written before Windows is asked to restart, so a restart that does not clear Windows'
    /// wait is asked for only once.
    pub fn mark_restart_asked(&self, request_id: &str) -> Result<()> {
        let mut state = self.state();
        for command in &mut state.pending {
            if command.request_id == request_id {
                command.restart_asked = true;
            }
        }
        self.save(&state)
    }

    /// Returns once a command was accepted since the last call.
    pub async fn changed(&self) {
        self.changed.notified().await;
    }

    fn save(&self, state: &Commands) -> Result<()> {
        let bytes = serde_json::to_vec_pretty(state)?;
        atomic_write(&self.path, bytes).with_context(|| format!("writing {}", self.path.display()))
    }

    fn state(&self) -> MutexGuard<'_, Commands> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

#[cfg(test)]
#[path = "queue_tests.rs"]
mod tests;
