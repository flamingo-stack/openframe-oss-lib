use std::collections::HashMap;
use std::sync::mpsc::Receiver;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use crate::platform::os_updates::windows::fixtures::update;
use crate::platform::os_updates::windows::{
    Attempt, Found, Gate, Installation, Machine, Manageability, OperationResult, Presence,
    ReadError, Reading, RebootPending, RestartAnswer, RestartFailure, Source, UpdateId,
    UpdateSession, WindowsUpdate,
};

pub(super) const LCU: &str = "11111111-2222-3333-4444-555555555555:200";
pub(super) const SSU: &str = "22222222-2222-3333-4444-555555555555:7";
pub(super) const NET: &str = "33333333-2222-3333-4444-555555555555:3";
/// What Windows answers for a download the disk has no room for.
pub(super) const DISK_FULL: i32 = 0x8007_0070_u32 as i32;

pub(super) fn id(text: &str) -> UpdateId {
    text.parse().unwrap()
}

/// A downloaded, offered update.
pub(super) fn offered(text: &str) -> Found {
    let id = id(text);
    Found {
        update: WindowsUpdate {
            update_id: id.update_id().to_string(),
            revision: id.revision(),
            is_downloaded: true,
            ..update()
        },
        id,
        is_installed: false,
        is_hidden: false,
    }
}

pub(super) fn with(mut found: Found, change: impl FnOnce(&mut Found)) -> Found {
    change(&mut found);
    found
}

pub(super) fn succeeded() -> Attempt {
    Attempt {
        result: Some(OperationResult::Succeeded),
        hresult: 0,
        reboot_required: false,
    }
}

pub(super) fn error(hresult: i32) -> ReadError {
    ReadError {
        step: "Install",
        hresult: Some(hresult),
        message: "scripted".to_string(),
    }
}

/// What the fake Windows Update knows and how it answers; every call is recorded.
pub(super) struct World {
    pub(super) gate: Gate,
    pub(super) updates: Vec<Found>,
    pub(super) online_fails: bool,
    /// Revisions an online search no longer returns.
    pub(super) online_missing: Vec<UpdateId>,
    /// What the last search returned; the other calls act only on those, as the real session.
    pub(super) last_found: Vec<UpdateId>,
    pub(super) download_fails: Vec<UpdateId>,
    pub(super) results: HashMap<UpdateId, Attempt>,
    pub(super) batch_reboot: bool,
    pub(super) install_error: Option<ReadError>,
    /// The install call fails after Windows did the work, as when reading its result fails.
    pub(super) install_error_after: Option<ReadError>,
    pub(super) restart_first: bool,
    pub(super) eula_error: Option<ReadError>,
    pub(super) find_errors: Vec<Option<ReadError>>,
    pub(super) searches: Vec<(Vec<UpdateId>, Source)>,
    pub(super) downloads: Vec<Vec<UpdateId>>,
    pub(super) installs: Vec<Vec<UpdateId>>,
    pub(super) accepted: Vec<UpdateId>,
    /// The install call waits for this before Windows answers.
    pub(super) install_hold: Option<Receiver<()>>,
    /// How many searches came before each gate read.
    pub(super) gate_reads: Vec<usize>,
}

impl Default for World {
    fn default() -> Self {
        Self {
            gate: Gate {
                reboot_pending: RebootPending::No,
                manageability: Manageability::Manageable,
            },
            updates: Vec::new(),
            online_fails: false,
            online_missing: Vec::new(),
            last_found: Vec::new(),
            download_fails: Vec::new(),
            results: HashMap::new(),
            batch_reboot: false,
            install_error: None,
            install_error_after: None,
            restart_first: false,
            eula_error: None,
            find_errors: Vec::new(),
            searches: Vec::new(),
            downloads: Vec::new(),
            installs: Vec::new(),
            accepted: Vec::new(),
            install_hold: None,
            gate_reads: Vec::new(),
        }
    }
}

impl World {
    fn found(&self, ids: &[UpdateId]) -> Reading<()> {
        match ids.iter().find(|id| !self.last_found.contains(id)) {
            Some(id) => Err(ReadError {
                step: "WUA",
                hresult: None,
                message: format!("{id} was not found in this session"),
            }),
            None => Ok(()),
        }
    }
}

#[derive(Clone, Default)]
pub(super) struct FakeSession(pub(super) Arc<Mutex<World>>);

impl FakeSession {
    pub(super) fn world(&self) -> std::sync::MutexGuard<'_, World> {
        self.0.lock().unwrap()
    }
}

impl UpdateSession for FakeSession {
    fn gate(&mut self) -> Gate {
        let mut world = self.world();
        let searches = world.searches.len();
        world.gate_reads.push(searches);
        world.gate.clone()
    }

    fn find(&mut self, ids: &[UpdateId], source: Source) -> Reading<Vec<Found>> {
        let mut world = self.world();
        world.searches.push((ids.to_vec(), source));
        if !world.find_errors.is_empty() {
            if let Some(error) = world.find_errors.remove(0) {
                return Err(error);
            }
        }
        if source == Source::Online && world.online_fails {
            return Err(error(-1));
        }
        let found: Vec<Found> = world
            .updates
            .iter()
            .filter(|found| ids.contains(&found.id))
            .filter(|found| source == Source::Cache || !world.online_missing.contains(&found.id))
            .cloned()
            .collect();
        world.last_found = found.iter().map(|found| found.id.clone()).collect();
        Ok(found)
    }

    fn accept_eula(&mut self, id: &UpdateId) -> Reading<()> {
        let mut world = self.world();
        world.found(std::slice::from_ref(id))?;
        if let Some(error) = world.eula_error.clone() {
            return Err(error);
        }
        world.accepted.push(id.clone());
        for found in world.updates.iter_mut().filter(|found| &found.id == id) {
            found.update.eula_accepted = true;
        }
        Ok(())
    }

    fn download(&mut self, ids: &[UpdateId]) -> Reading<Vec<(UpdateId, Attempt)>> {
        let mut world = self.world();
        world.found(ids)?;
        world.downloads.push(ids.to_vec());
        let fails = world.download_fails.clone();
        for found in world
            .updates
            .iter_mut()
            .filter(|found| ids.contains(&found.id))
        {
            found.update.is_downloaded = !fails.contains(&found.id);
        }
        Ok(ids
            .iter()
            .map(|id| {
                let attempt = if fails.contains(id) {
                    Attempt {
                        result: Some(OperationResult::Failed),
                        hresult: DISK_FULL,
                        reboot_required: false,
                    }
                } else {
                    succeeded()
                };
                (id.clone(), attempt)
            })
            .collect())
    }

    fn install(&mut self, ids: &[UpdateId]) -> Reading<Installation> {
        let hold = self.world().install_hold.take();
        if let Some(hold) = hold {
            let _ = hold.recv_timeout(Duration::from_secs(10));
        }
        let mut world = self.world();
        world.found(ids)?;
        world.installs.push(ids.to_vec());
        if let Some(error) = world.install_error.clone() {
            return Err(error);
        }
        if world.restart_first {
            return Ok(Installation::RestartFirst);
        }
        let attempts: Vec<(UpdateId, Attempt)> = ids
            .iter()
            .map(|id| {
                (
                    id.clone(),
                    world.results.get(id).copied().unwrap_or(succeeded()),
                )
            })
            .collect();
        for (id, attempt) in &attempts {
            for found in world.updates.iter_mut().filter(|found| &found.id == id) {
                if attempt.result == Some(OperationResult::Succeeded) {
                    found.is_installed = !attempt.reboot_required;
                    found.update.reboot_required = attempt.reboot_required;
                }
            }
        }
        if let Some(error) = world.install_error_after.clone() {
            return Err(error);
        }
        Ok(Installation::Ran {
            updates: attempts,
            reboot_required: world.batch_reboot,
        })
    }
}

/// A device whose sessions are `FakeSession`s over one world; opening may be held back.
#[derive(Default)]
pub(super) struct FakeMachine {
    pub(super) session: FakeSession,
    pub(super) hold: Mutex<Option<Receiver<()>>>,
    pub(super) restart: Mutex<Vec<Duration>>,
    pub(super) restart_answer: Option<Result<RestartAnswer, RestartFailure>>,
    pub(super) panics: bool,
    /// What each read of who is signed in answers, the last one from then on; empty: nobody.
    pub(super) presence: Mutex<Vec<Reading<Presence>>>,
}

impl Machine for FakeMachine {
    fn open_session(&self) -> Reading<Box<dyn UpdateSession>> {
        if let Some(hold) = self.hold.lock().unwrap().take() {
            let _ = hold.recv_timeout(Duration::from_secs(10));
        }
        if self.panics {
            panic!("the session broke");
        }
        Ok(Box::new(self.session.clone()))
    }

    fn restart(&self, grace: Duration) -> Result<RestartAnswer, RestartFailure> {
        self.restart.lock().unwrap().push(grace);
        self.restart_answer.unwrap_or(Ok(RestartAnswer::Started))
    }

    fn presence(&self) -> Reading<Presence> {
        let mut answers = self.presence.lock().unwrap();
        match answers.len() {
            0 => Ok(Presence::Nobody),
            1 => answers[0].clone(),
            _ => answers.remove(0),
        }
    }
}
