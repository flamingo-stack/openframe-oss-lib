use std::str::FromStr;

use chrono::{DateTime, TimeDelta, Utc};

use super::queue::InstallCommand;
use crate::models::{OsUpdateInstallOutcome, OsUpdateInstallResultMessage};
use crate::platform::os_updates::windows::UpdateId;
use crate::services::os_updates::update::{
    Exclusion, InstallOutcome, InstallReport, Skip, UpdateError, UpdateState,
};
use crate::utils::server_clock::ClockReading;

/// How long after accepting a command without a window the agent may still start it: the backend
/// closes an unanswered install after this anyway (`install.answer-timeout`).
pub(super) const ANSWER_WINDOW: TimeDelta = TimeDelta::hours(3);
/// A device clock further from the backend's than this, either way, installs nothing: an admin
/// has to set it right.
const DRIFT_LIMIT: TimeDelta = TimeDelta::hours(1);

const ANSWER_TIMEOUT: &str = "ANSWER_TIMEOUT";

/// What the updater answered for a command.
pub(super) struct Answer {
    pub(super) installed: Result<InstallReport, UpdateError>,
    /// Read after the install; `None` when Windows could not say.
    pub(super) states: Option<Vec<(UpdateId, UpdateState)>>,
}

#[derive(Debug, PartialEq, Eq)]
pub(super) enum Next {
    Publish(Vec<OsUpdateInstallResultMessage>),
    /// Nothing more of the command is installed.
    Settle(OsUpdateInstallOutcome, &'static str),
    /// The device is busy or could not be read; the command waits.
    RetryLater,
    /// Windows waits for a restart before it installs anything.
    RestartFirst,
}

/// The identifiers of a command Windows can be asked about; the rest fail on their own.
pub(super) fn parsed(command: &InstallCommand) -> Vec<UpdateId> {
    command
        .identifiers
        .iter()
        .filter_map(|text| UpdateId::from_str(text).ok())
        .collect()
}

pub(super) fn clock_wrong(clock: ClockReading) -> bool {
    clock.drift.abs() > DRIFT_LIMIT
}

/// Why nothing of the command may start: the device clock is wrong, the window ended, or the
/// backend has given up on it. The window is held against the backend's time, so a smaller drift
/// neither stretches nor shortens it.
pub(super) fn start_refused(command: &InstallCommand, clock: ClockReading) -> Option<&'static str> {
    if clock_wrong(clock) {
        return Some("DEVICE_CLOCK_WRONG");
    }
    if clock.now < start_bound(command) {
        return None;
    }
    Some(match command.start_before {
        Some(_) => "WINDOW_PASSED",
        None => ANSWER_TIMEOUT,
    })
}

/// When a batch of the command may start no more.
pub(super) fn start_bound(command: &InstallCommand) -> DateTime<Utc> {
    command
        .start_before
        .unwrap_or_else(|| accepted(command) + ANSWER_WINDOW)
}

/// One result per identifier of the command, in its order.
pub(super) fn conclude(command: &InstallCommand, answer: Answer, clock: ClockReading) -> Next {
    let report = match answer.installed {
        Ok(report) => report,
        Err(UpdateError::NotManageable(_)) => {
            return Next::Settle(OsUpdateInstallOutcome::Failed, "NOT_MANAGEABLE")
        }
        Err(UpdateError::RestartPending) => return Next::RestartFirst,
        Err(
            UpdateError::Busy
            | UpdateError::WindowsBusy
            | UpdateError::Unreadable
            | UpdateError::Windows(_)
            | UpdateError::StillRunning
            | UpdateError::Internal,
        ) => return Next::RetryLater,
    };
    let state = |id: &UpdateId| {
        let states = answer.states.as_ref()?;
        let (_, state) = states.iter().find(|(known, _)| known == id)?;
        Some(*state)
    };
    Next::Publish(per_update(command, |id| {
        let outcome = report
            .results
            .iter()
            .find(|result| result.id == *id)
            .map(|result| result.outcome)
            .unwrap_or(InstallOutcome::Skipped(Skip::NotAttempted));
        let installed = matches!(outcome, InstallOutcome::Unknown { .. })
            && matches!(
                state(id),
                Some(UpdateState::Installed | UpdateState::AwaitingRestart)
            );
        if let Some(reason) = not_started_reason(outcome) {
            let reason = match reason {
                NotStarted::Bound => start_refused(command, clock).unwrap_or(ANSWER_TIMEOUT),
                NotStarted::Because(reason) => reason,
            };
            return (OsUpdateInstallOutcome::NotStarted, Some(reason.to_string()));
        }
        match error_code(outcome).filter(|_| !installed) {
            Some(code) => (OsUpdateInstallOutcome::Failed, Some(code)),
            None if state(id).map_or(report.restart_required, |state| {
                state == UpdateState::AwaitingRestart
            }) =>
            {
                (OsUpdateInstallOutcome::RestartPending, None)
            }
            None => (OsUpdateInstallOutcome::Installed, None),
        }
    }))
}

/// What Windows did of a command that may not go on; the rest ends with `outcome`, for `reason`.
pub(super) fn settled(
    command: &InstallCommand,
    states: &[(UpdateId, UpdateState)],
    outcome: OsUpdateInstallOutcome,
    reason: &str,
) -> Vec<OsUpdateInstallResultMessage> {
    per_update(command, |id| {
        match states.iter().find(|(known, _)| known == id) {
            Some((_, UpdateState::Installed)) => (OsUpdateInstallOutcome::Installed, None),
            Some((_, UpdateState::AwaitingRestart)) => {
                (OsUpdateInstallOutcome::RestartPending, None)
            }
            _ => (outcome, Some(reason.to_string())),
        }
    })
}

fn per_update(
    command: &InstallCommand,
    outcome: impl Fn(&UpdateId) -> (OsUpdateInstallOutcome, Option<String>),
) -> Vec<OsUpdateInstallResultMessage> {
    command
        .identifiers
        .iter()
        .map(|text| {
            let (outcome, code) = match UpdateId::from_str(text) {
                Ok(id) => outcome(&id),
                Err(_) => (
                    OsUpdateInstallOutcome::Failed,
                    Some("INVALID_IDENTIFIER".to_string()),
                ),
            };
            result(command, text, outcome, code)
        })
        .collect()
}

enum NotStarted {
    /// The window or the answer timeout passed.
    Bound,
    Because(&'static str),
}

/// Windows was never asked to install it.
fn not_started_reason(outcome: InstallOutcome) -> Option<NotStarted> {
    match outcome {
        InstallOutcome::Skipped(Skip::StartBoundPassed) => Some(NotStarted::Bound),
        InstallOutcome::Skipped(Skip::RestartFirst) => Some(NotStarted::Because("RESTART_FIRST")),
        InstallOutcome::Skipped(Skip::NotAttempted) => Some(NotStarted::Because("NOT_ATTEMPTED")),
        _ => None,
    }
}

/// The same outcome and reason for every identifier of the command.
pub(super) fn every_update(
    command: &InstallCommand,
    outcome: OsUpdateInstallOutcome,
    reason: &str,
) -> Vec<OsUpdateInstallResultMessage> {
    command
        .identifiers
        .iter()
        .map(|text| result(command, text, outcome, Some(reason.to_string())))
        .collect()
}

/// `None`: the update is in.
fn error_code(outcome: InstallOutcome) -> Option<String> {
    let hresult = |code: i32| Some(format!("0x{:08X}", code as u32));
    match outcome {
        InstallOutcome::Installed
        | InstallOutcome::InstalledWithErrors { .. }
        | InstallOutcome::Skipped(Skip::AlreadyInstalled) => None,
        InstallOutcome::Failed { hresult: code }
        | InstallOutcome::Aborted { hresult: code }
        | InstallOutcome::Unknown { hresult: code } => hresult(code),
        InstallOutcome::NeedsDownload => Some("NOT_DOWNLOADED".into()),
        InstallOutcome::Skipped(Skip::NoLongerOffered) => Some("NOT_OFFERED".into()),
        InstallOutcome::Skipped(Skip::Hidden) => Some("HIDDEN".into()),
        InstallOutcome::Skipped(
            Skip::RestartFirst | Skip::NotAttempted | Skip::StartBoundPassed,
        ) => Some("NOT_ATTEMPTED".into()),
        InstallOutcome::Skipped(Skip::Excluded(exclusion)) => Some(
            match exclusion {
                Exclusion::Driver => "EXCLUDED_DRIVER",
                Exclusion::Definition => "EXCLUDED_DEFINITION",
                Exclusion::Upgrade => "EXCLUDED_UPGRADE",
                Exclusion::Optional => "EXCLUDED_OPTIONAL",
                Exclusion::NeedsUserInput => "EXCLUDED_NEEDS_USER_INPUT",
                Exclusion::LicenseNotAccepted => "EXCLUDED_LICENSE_NOT_ACCEPTED",
            }
            .into(),
        ),
    }
}

fn accepted(command: &InstallCommand) -> DateTime<Utc> {
    DateTime::from_timestamp(i64::try_from(command.accepted_at).unwrap_or(i64::MAX), 0)
        .unwrap_or_default()
}

fn result(
    command: &InstallCommand,
    identifier: &str,
    outcome: OsUpdateInstallOutcome,
    error_code: Option<String>,
) -> OsUpdateInstallResultMessage {
    OsUpdateInstallResultMessage {
        request_id: command.request_id.clone(),
        identifier: identifier.to_string(),
        outcome,
        error_code,
    }
}

#[cfg(test)]
#[path = "results_tests.rs"]
mod tests;
