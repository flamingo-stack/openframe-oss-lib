use std::path::PathBuf;
use std::sync::{Mutex, MutexGuard, PoisonError};

use anyhow::{Context, Result};
use chrono::{DateTime, TimeDelta, Utc};
use serde::{Deserialize, Serialize};
use tokio::sync::Notify;
use tracing::{error, info, warn};

use crate::models::OsUpdateInstallMessage;
use crate::utils::fs::{atomic_write, read_json_or_quarantine};
use crate::utils::server_clock::ClockReading;

/// A Windows that hangs again this soon after an agent restart is not helped by another.
const HANG_RESTART_EVERY: TimeDelta = TimeDelta::hours(24);
/// A forced restart that could not be made for this long is dropped: one that comes hours later
/// would surprise the user.
const FORCED_FOR: TimeDelta = TimeDelta::hours(2);
const CLOCKS_AGREE: TimeDelta = TimeDelta::minutes(5);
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
    /// The policy lets the agent restart the device for it.
    #[serde(default)]
    pub may_restart: bool,
    /// Windows may have been asked to install it: what happened is read from Windows.
    #[serde(default)]
    pub started: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct Saved {
    #[serde(default)]
    pending: Vec<InstallCommand>,
    #[serde(default)]
    finished: Vec<String>,
    #[serde(default)]
    restarts: Restarts,
    #[serde(default)]
    prompt: Option<Prompt>,
    #[serde(default)]
    forced: Option<ForcedRestart>,
    /// When the agent last restarted because Windows hung.
    #[serde(default)]
    hang_restart: Option<DateTime<Utc>>,
}

/// A user of the device is owed the restart prompt.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Prompt {
    pub machine_id: String,
    /// The command it is for.
    pub request_id: String,
    /// The ASKED the backend gets for it; one per prompt, so that a chat shows it once.
    #[serde(default)]
    pub event_id: Option<String>,
    /// The backend has the ASKED: the policy's deadline runs.
    #[serde(default)]
    pub sent: bool,
    /// When it was shown while someone worked at the device. Asking again is the backend's ASK,
    /// after the user's Later; the agent shows it again only long after.
    #[serde(default)]
    pub seen_at: Option<DateTime<Utc>>,
}

/// The prompt a finished command leaves to be asked.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Asks {
    /// An update of it waits for a restart: asked in place of any prompt owed before.
    Anew(Prompt),
    /// Windows waited for a restart before it, as it may for every command until then: a prompt
    /// owed already asks for that one.
    Still(Prompt),
}

/// A restart the backend ordered whoever is signed in, which waits for work it would cut off.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ForcedRestart {
    pub request_id: String,
    pub countdown_seconds: u64,
    pub ordered_at: DateTime<Utc>,
    /// How long Windows had run then, in seconds.
    pub ordered_at_uptime: u64,
    /// The backend's limit: not made from then on.
    #[serde(default)]
    pub valid_until: Option<DateTime<Utc>>,
    /// `None`: written by an agent older than the field; its drop is not told.
    #[serde(default)]
    pub machine_id: Option<String>,
}

impl ForcedRestart {
    /// Not past `FORCED_FOR` nor the backend's limit, and Windows has not started again since: the
    /// restart it was for is made then, and one Windows waits for now has a prompt and a deadline of
    /// its own. After a start, or a clock set by much, the two clocks disagree on how long ago it was.
    /// The backend's limit is read on the backend's clock, on `now` until it is known.
    pub fn holds(&self, now: DateTime<Utc>, backend: Option<ClockReading>, uptime: u64) -> bool {
        let backend_now = backend.map_or(now, |clock| clock.now);
        let by_uptime = TimeDelta::seconds(uptime as i64 - self.ordered_at_uptime as i64);
        !self.restarted_since(now, uptime)
            && by_uptime < FORCED_FOR
            && self.valid_until.is_none_or(|until| backend_now < until)
    }

    /// Windows started again since the order, or the clock was set by much: the two clocks
    /// disagree on how long ago it was.
    pub fn restarted_since(&self, now: DateTime<Utc>, uptime: u64) -> bool {
        let by_uptime = TimeDelta::seconds(uptime as i64 - self.ordered_at_uptime as i64);
        let by_clock = now - self.ordered_at;
        by_uptime < TimeDelta::zero() || (by_clock - by_uptime).abs() > CLOCKS_AGREE
    }
}

/// The device's unattended restarts, not any one command's: a Windows that never stops asking
/// for a restart must not be restarted by every command.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Restarts {
    /// An installed update waits for a restart; the agent may make it until then.
    #[serde(default)]
    pub owed_until: Option<DateTime<Utc>>,
    #[serde(default)]
    pub last: Option<DateTime<Utc>>,
}

struct State {
    saved: Saved,
    /// The file is there and could not be read: writing now would lose its commands.
    unread: bool,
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
    state: Mutex<State>,
    changed: Notify,
}

impl InstallQueue {
    pub fn load(path: PathBuf) -> Self {
        let queue = Self {
            path,
            state: Mutex::new(State {
                saved: Saved::default(),
                unread: true,
            }),
            changed: Notify::new(),
        };
        match queue.state() {
            Ok(state) => info!(
                pending = state.saved.pending.len(),
                "OS update install commands loaded"
            ),
            Err(e) => {
                warn!("Failed to read OS update install commands, trying again later: {e:#}")
            }
        }
        queue
    }

    /// Writes the command down; the delivery is answered only after this returns `Ok`.
    pub fn accept(
        &self,
        machine_id: &str,
        message: OsUpdateInstallMessage,
        now: u64,
    ) -> Result<Accepted> {
        let mut state = self.state()?;
        if state
            .saved
            .pending
            .iter()
            .any(|command| command.request_id == message.request_id)
        {
            return Ok(Accepted::AlreadyPending);
        }
        if state.saved.finished.contains(&message.request_id) {
            return Ok(Accepted::AlreadyFinished);
        }
        self.change(&mut state, |saved| {
            saved.pending.push(InstallCommand {
                machine_id: machine_id.to_string(),
                request_id: message.request_id,
                identifiers: message.identifiers,
                accepted_at: now,
                start_before: message.start_before,
                may_restart: message.restart_deadline_seconds.is_some(),
                started: false,
            });
        })?;
        drop(state);
        self.changed.notify_one();
        Ok(Accepted::New)
    }

    /// The file is there and cannot be read now.
    pub fn is_unread(&self) -> bool {
        self.state().is_err()
    }

    /// The oldest command still owed.
    pub fn next(&self) -> Option<InstallCommand> {
        self.state().ok()?.saved.pending.first().cloned()
    }

    /// Written before Windows is asked to install.
    pub fn mark_started(&self, request_id: &str) -> Result<()> {
        self.change(&mut *self.state()?, |saved| {
            for command in &mut saved.pending {
                command.started |= command.request_id == request_id;
            }
        })
    }

    /// Its results are in the outbox: the command is done. `restart_until`: an update of it waits
    /// for a restart the agent may make until then.
    pub fn finish(
        &self,
        request_id: &str,
        restart_until: Option<DateTime<Utc>>,
        asks: Option<Asks>,
    ) -> Result<()> {
        self.change(&mut *self.state()?, |saved| {
            saved
                .pending
                .retain(|command| command.request_id != request_id);
            saved.finished.retain(|finished| finished != request_id);
            saved.finished.push(request_id.to_string());
            let over = saved.finished.len().saturating_sub(FINISHED_MEMORY);
            saved.finished.drain(..over);
            saved.restarts.owed_until = restart_until.or(saved.restarts.owed_until);
            match asks {
                Some(Asks::Anew(prompt)) => saved.prompt = Some(prompt),
                Some(Asks::Still(prompt)) => {
                    saved.prompt.get_or_insert(prompt);
                }
                None => {}
            }
        })
    }

    pub fn prompt(&self) -> Option<Prompt> {
        self.state().ok()?.saved.prompt.clone()
    }

    /// Writes `next` only while `current` is the prompt on disk: an ASK command that came meanwhile
    /// stays. `Ok(false)` then. Wakes nobody: the worker's own writes.
    pub fn replace_prompt(&self, current: &Prompt, next: Option<Prompt>) -> Result<bool> {
        let mut state = self.state()?;
        if state.saved.prompt.as_ref() != Some(current) {
            return Ok(false);
        }
        self.change(&mut state, |saved| saved.prompt = next)?;
        Ok(true)
    }

    pub fn set_prompt(&self, prompt: Option<Prompt>) -> Result<()> {
        self.change(&mut *self.state()?, |saved| saved.prompt = prompt)?;
        self.changed.notify_one();
        Ok(())
    }

    /// The prompt owed, if any, is asked anew once no restart is coming: the chat took it down for one
    /// that was refused, or that someone may still cancel. It is dropped when the restart came.
    pub fn ask_again(&self) -> Result<()> {
        let mut state = self.state()?;
        if state.saved.prompt.is_none() {
            return Ok(());
        }
        self.change(&mut state, |saved| {
            if let Some(prompt) = &mut saved.prompt {
                prompt.event_id = None;
                prompt.sent = false;
                prompt.seen_at = None;
            }
        })?;
        drop(state);
        self.changed.notify_one();
        Ok(())
    }

    pub fn forced(&self) -> Option<ForcedRestart> {
        self.state().ok()?.saved.forced.clone()
    }

    /// In place of one that waits: the newest order counts.
    pub fn force(&self, restart: ForcedRestart) -> Result<()> {
        self.change(&mut *self.state()?, |saved| saved.forced = Some(restart))?;
        self.changed.notify_one();
        Ok(())
    }

    /// `restart` is made or not wanted any more; one ordered meanwhile stays.
    pub fn drop_forced(&self, restart: &ForcedRestart) -> Result<()> {
        let mut state = self.state()?;
        if state.saved.forced.as_ref() != Some(restart) {
            return Ok(());
        }
        self.change(&mut state, |saved| saved.forced = None)
    }

    pub fn restarts(&self) -> Restarts {
        self.state()
            .map(|state| state.saved.restarts)
            .unwrap_or_default()
    }

    pub fn set_restarts(&self, restarts: Restarts) -> Result<()> {
        self.change(&mut *self.state()?, |saved| saved.restarts = restarts)
    }

    /// Whether the agent may restart itself now for a Windows that hangs; written down as made.
    pub fn take_hang_restart(&self, now: DateTime<Utc>) -> bool {
        let taken = || -> Result<bool> {
            let mut state = self.state()?;
            let lately = state
                .saved
                .hang_restart
                .is_some_and(|last| (now - last).abs() < HANG_RESTART_EVERY);
            if !lately {
                self.change(&mut state, |saved| saved.hang_restart = Some(now))?;
            }
            Ok(!lately)
        };
        taken().unwrap_or_else(|e| {
            error!("Cannot write down an agent restart for a hung Windows Update: {e:#}");
            false
        })
    }

    #[cfg(test)]
    pub(super) fn set_hang_restart(&self, at: DateTime<Utc>) {
        self.change(&mut self.state().unwrap(), |saved| {
            saved.hang_restart = Some(at)
        })
        .unwrap();
    }

    /// Returns once a command was accepted since the last call.
    pub async fn changed(&self) {
        self.changed.notified().await;
    }

    /// Saved before it counts, so a write that fails changes nothing.
    fn change(&self, state: &mut State, change: impl FnOnce(&mut Saved)) -> Result<()> {
        let mut next = state.saved.clone();
        change(&mut next);
        atomic_write(&self.path, serde_json::to_vec_pretty(&next)?)
            .with_context(|| format!("writing {}", self.path.display()))?;
        state.saved = next;
        Ok(())
    }

    fn state(&self) -> Result<MutexGuard<'_, State>> {
        let mut state = self.state.lock().unwrap_or_else(PoisonError::into_inner);
        if state.unread {
            state.saved = read_json_or_quarantine::<Saved>(&self.path)
                .with_context(|| format!("reading {}", self.path.display()))?
                .parsed()
                .unwrap_or_default();
            state.unread = false;
        }
        Ok(state)
    }
}

#[cfg(test)]
#[path = "queue_tests.rs"]
mod tests;
