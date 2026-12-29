use std::collections::HashMap;
use std::time::Instant;

use tracing::{info, warn};

use super::plan::{next_batch, screen, Candidate, Screened};
use super::{InstallOutcome, InstallReport, InstallResult, Skip, UpdateError, UpdateState};
use crate::platform::os_updates::windows::{
    Attempt, Found, Installation, Manageability, NotManageableReason, OperationResult, ReadError,
    RebootPending, Source, UpdateId, UpdateSession, WU_E_INSTALL_NOT_ALLOWED,
    WU_E_OPERATIONINPROGRESS, WU_E_UH_NEEDANOTHERDOWNLOAD,
};
use crate::utils::in_progress::InProgressGuard;

/// Whether Windows waits for a restart, on a device the agent manages.
pub(super) fn restart_needed(session: &mut dyn UpdateSession) -> Result<bool, UpdateError> {
    let gate = session.gate();
    if let Manageability::NotManageable { reasons } = gate.manageability {
        return Err(if reasons == [NotManageableReason::Unreadable] {
            UpdateError::Unreadable
        } else {
            UpdateError::NotManageable(reasons)
        });
    }
    match gate.reboot_pending {
        RebootPending::No => Ok(false),
        RebootPending::Yes => Ok(true),
        RebootPending::Unknown => Err(UpdateError::Unreadable),
    }
}

/// Installs `ids` one batch at a time until each has a result or Windows wants a restart.
/// `take_over`: a policy updates the device, so Windows' own automatic updates go off and a user's
/// pause ends first; without one a pause that ended would have Windows install on its own schedule.
/// `begin` marks the install as running and says whether it may start now. No batch starts
/// past `deadline`: the caller has been told the limit passed.
pub(super) fn install(
    session: &mut dyn UpdateSession,
    ids: &[UpdateId],
    accept_eula: bool,
    take_over: &dyn Fn() -> bool,
    begin: &dyn Fn() -> Option<InProgressGuard>,
    deadline: Instant,
) -> Result<InstallReport, UpdateError> {
    if restart_needed(session)? {
        return Err(UpdateError::RestartPending);
    }
    if take_over() {
        match session.lift_pause() {
            Ok(true) => info!("Updates paused on this device are resumed for the install"),
            Ok(false) => {}
            Err(error) => warn!("Paused updates could not be resumed: {error}"),
        }
    }

    let mut outcomes = HashMap::new();
    let found = session
        .find(ids, Source::Cache)
        .map_err(UpdateError::Windows)?;
    let missing: Vec<UpdateId> = ids
        .iter()
        .filter_map(|id| match screen(id, of(&found, id), accept_eula) {
            Screened::Settled(outcome) => {
                outcomes.insert(id.clone(), outcome);
                None
            }
            Screened::Candidate(candidate) => (!candidate.downloaded).then_some(candidate.id),
        })
        .collect();
    let not_downloaded = if missing.is_empty() {
        HashMap::new()
    } else {
        download(session, &missing)
    };

    let mut installed = false;
    let mut restart_required = false;
    let mut bound_passed = false;
    loop {
        let remaining: Vec<UpdateId> = ids
            .iter()
            .filter(|id| !outcomes.contains_key(*id))
            .cloned()
            .collect();
        if remaining.is_empty() {
            break;
        }
        let found = match session.find(&remaining, Source::Cache) {
            Ok(found) => found,
            Err(error) if !installed => return Err(UpdateError::Windows(error)),
            Err(error) => {
                warn!(?error, "Windows Update could not be read between batches");
                break;
            }
        };
        let mut candidates = Vec::new();
        for id in &remaining {
            match screen(id, of(&found, id), accept_eula) {
                Screened::Settled(outcome) => {
                    outcomes.insert(id.clone(), outcome);
                }
                Screened::Candidate(candidate) if !candidate.downloaded => {
                    let why = not_downloaded.get(&candidate.id).copied();
                    outcomes.insert(candidate.id, why.unwrap_or(InstallOutcome::NeedsDownload));
                }
                Screened::Candidate(candidate) => candidates.push(candidate),
            }
        }
        let mut batch = Vec::new();
        for Candidate { id, needs_eula, .. } in next_batch(&candidates) {
            match needs_eula.then(|| session.accept_eula(&id)) {
                Some(Err(error)) => {
                    outcomes.insert(
                        id,
                        InstallOutcome::Failed {
                            hresult: error.hresult.unwrap_or_default(),
                        },
                    );
                }
                _ => batch.push(id),
            }
        }
        if batch.is_empty() {
            continue;
        }
        if Instant::now() >= deadline {
            warn!("The install bound passed; Windows is asked to install no more");
            bound_passed = true;
            break;
        }

        let Some(_installing) = begin() else {
            if installed {
                break;
            }
            return Err(UpdateError::Busy);
        };
        match session.install(&batch) {
            Err(error) if error.hresult.is_some_and(windows_busy) => {
                if installed {
                    break;
                }
                return Err(UpdateError::WindowsBusy);
            }
            Err(error) => {
                warn!(
                    ?error,
                    "The install call failed; Windows is asked what it did"
                );
                let after = session
                    .find(&batch, Source::Cache)
                    .or_else(|_| session.find(&batch, Source::Cache));
                let after = match after {
                    Ok(after) => after,
                    Err(read) => {
                        warn!(
                            ?read,
                            "Windows cannot say what the failed install did; a restart is assumed"
                        );
                        restart_required = true;
                        for id in batch {
                            let hresult = error.hresult.unwrap_or_default();
                            outcomes.insert(id, InstallOutcome::Unknown { hresult });
                        }
                        break;
                    }
                };
                for id in batch {
                    let outcome = match of(&after, &id) {
                        Some(found) if found.update.reboot_required => {
                            restart_required = true;
                            InstallOutcome::Installed
                        }
                        Some(found) if found.is_installed => InstallOutcome::Installed,
                        _ => InstallOutcome::Failed {
                            hresult: error.hresult.unwrap_or_default(),
                        },
                    };
                    outcomes.insert(id, outcome);
                }
                break;
            }
            Ok(Installation::RestartFirst) if !installed => {
                return Err(UpdateError::RestartPending);
            }
            Ok(Installation::RestartFirst) => {
                restart_required = true;
                break;
            }
            Ok(Installation::Ran { updates, .. })
                if !updates.is_empty()
                    && updates.iter().all(|(_, attempt)| {
                        attempt.result == Some(OperationResult::Failed)
                            && windows_busy(attempt.hresult)
                    }) =>
            {
                warn!(
                    hresult = format!("{:#010x}", updates[0].1.hresult),
                    ?updates,
                    "Windows installs something else; the install is tried again later"
                );
                if installed {
                    break;
                }
                return Err(UpdateError::WindowsBusy);
            }
            Ok(Installation::Ran {
                updates,
                reboot_required,
            }) => {
                installed = true;
                restart_required |= reboot_required;
                for (id, attempt) in updates {
                    restart_required |= attempt.reboot_required;
                    outcomes.insert(id, outcome(attempt));
                }
                if restart_required {
                    break;
                }
            }
        }
    }

    let unfinished = if restart_required {
        InstallOutcome::Skipped(Skip::RestartFirst)
    } else if bound_passed {
        InstallOutcome::Skipped(Skip::StartBoundPassed)
    } else {
        InstallOutcome::Skipped(Skip::NotAttempted)
    };
    Ok(InstallReport {
        results: ids
            .iter()
            .map(|id| InstallResult {
                id: id.clone(),
                outcome: outcomes.get(id).copied().unwrap_or(unfinished),
            })
            .collect(),
        restart_required,
    })
}

pub(super) fn states(
    session: &mut dyn UpdateSession,
    ids: &[UpdateId],
) -> Result<Vec<(UpdateId, UpdateState)>, UpdateError> {
    let found = session
        .find(ids, Source::Cache)
        .map_err(UpdateError::Windows)?;
    Ok(ids
        .iter()
        .map(|id| {
            let state = match of(&found, id) {
                None => UpdateState::Absent,
                Some(found) if found.update.reboot_required => UpdateState::AwaitingRestart,
                Some(found) if found.is_installed => UpdateState::Installed,
                Some(found) if found.is_hidden => UpdateState::Hidden,
                Some(_) => UpdateState::Offered,
            };
            (id.clone(), state)
        })
        .collect())
}

fn of<'a>(found: &'a [Found], id: &UpdateId) -> Option<&'a Found> {
    found.iter().find(|found| &found.id == id)
}

/// Why each of `missing` that stays without a download has none, as far as Windows says.
fn download(
    session: &mut dyn UpdateSession,
    missing: &[UpdateId],
) -> HashMap<UpdateId, InstallOutcome> {
    let failed = |hresult: i32| InstallOutcome::Failed { hresult };
    let all_failed = |error: ReadError| -> HashMap<UpdateId, InstallOutcome> {
        warn!(?error, "Windows did not download the updates");
        let Some(hresult) = error.hresult else {
            return HashMap::new();
        };
        missing
            .iter()
            .map(|id| (id.clone(), failed(hresult)))
            .collect()
    };
    let online: Vec<UpdateId> = match session.find(missing, Source::Online) {
        Ok(online) => online.into_iter().map(|found| found.id).collect(),
        Err(error) => return all_failed(error),
    };
    let mut why: HashMap<UpdateId, InstallOutcome> = missing
        .iter()
        .filter(|id| !online.contains(id))
        .map(|id| (id.clone(), InstallOutcome::Skipped(Skip::NoLongerOffered)))
        .collect();
    if online.is_empty() {
        return why;
    }
    match session.download(&online) {
        Ok(attempts) => why.extend(
            attempts
                .into_iter()
                .filter(|(_, attempt)| attempt.hresult < 0)
                .map(|(id, attempt)| (id, failed(attempt.hresult))),
        ),
        Err(error) => {
            let gone = why;
            why = all_failed(error);
            why.extend(gone);
        }
    }
    why
}

/// Windows installs something else now: an answer to try again later, not a failure.
fn windows_busy(hresult: i32) -> bool {
    matches!(hresult, WU_E_OPERATIONINPROGRESS | WU_E_INSTALL_NOT_ALLOWED)
}

fn outcome(attempt: Attempt) -> InstallOutcome {
    let hresult = attempt.hresult;
    match attempt.result {
        Some(OperationResult::Succeeded) => InstallOutcome::Installed,
        Some(OperationResult::SucceededWithErrors) => {
            InstallOutcome::InstalledWithErrors { hresult }
        }
        Some(OperationResult::Failed) if hresult == WU_E_UH_NEEDANOTHERDOWNLOAD => {
            InstallOutcome::NeedsDownload
        }
        Some(OperationResult::Failed) => InstallOutcome::Failed { hresult },
        Some(OperationResult::Aborted) => InstallOutcome::Aborted { hresult },
        Some(OperationResult::NotStarted | OperationResult::InProgress) | None => {
            InstallOutcome::Skipped(Skip::NotAttempted)
        }
    }
}

#[cfg(test)]
#[path = "steps_tests.rs"]
mod tests;
