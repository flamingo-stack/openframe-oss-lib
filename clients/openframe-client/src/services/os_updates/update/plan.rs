use super::{Exclusion, InstallOutcome, Skip};
use crate::platform::os_updates::windows::{Found, UpdateId, UpdateType};

#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) enum Screened {
    Settled(InstallOutcome),
    Candidate(Candidate),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) struct Candidate {
    pub(super) id: UpdateId,
    pub(super) downloaded: bool,
    pub(super) needs_eula: bool,
    pub(super) exclusive: bool,
}

/// Whether the agent may install this update now, as Windows describes it.
pub(super) fn screen(id: &UpdateId, found: Option<&Found>, accept_eula: bool) -> Screened {
    let Some(found) = found else {
        return skipped(Skip::NoLongerOffered);
    };
    let update = &found.update;
    if update.reboot_required {
        skipped(Skip::RestartFirst)
    } else if found.is_installed {
        skipped(Skip::AlreadyInstalled)
    } else if found.is_hidden {
        skipped(Skip::Hidden)
    } else if update.update_type == Some(UpdateType::Driver) {
        excluded(Exclusion::Driver)
    } else if update.is_definition() {
        excluded(Exclusion::Definition)
    } else if update.is_upgrade() {
        excluded(Exclusion::Upgrade)
    } else if update.browse_only {
        excluded(Exclusion::Optional)
    } else if update.can_request_user_input {
        excluded(Exclusion::NeedsUserInput)
    } else if !update.eula_accepted && !accept_eula {
        excluded(Exclusion::LicenseNotAccepted)
    } else {
        Screened::Candidate(Candidate {
            id: id.clone(),
            downloaded: update.is_downloaded,
            needs_eula: !update.eula_accepted,
            exclusive: update.requires_exclusive_install,
        })
    }
}

/// An update that needs exclusive handling goes alone and first; the others go together.
pub(super) fn next_batch(candidates: &[Candidate]) -> Vec<Candidate> {
    match candidates.iter().find(|candidate| candidate.exclusive) {
        Some(exclusive) => vec![exclusive.clone()],
        None => candidates.to_vec(),
    }
}

fn skipped(skip: Skip) -> Screened {
    Screened::Settled(InstallOutcome::Skipped(skip))
}

fn excluded(exclusion: Exclusion) -> Screened {
    skipped(Skip::Excluded(exclusion))
}

#[cfg(test)]
#[path = "plan_tests.rs"]
mod tests;
