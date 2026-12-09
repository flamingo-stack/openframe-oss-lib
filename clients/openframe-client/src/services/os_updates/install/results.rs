use std::str::FromStr;

use chrono::{DateTime, TimeDelta, Utc};

use super::queue::InstallCommand;
use crate::models::{OsUpdateInstallOutcome, OsUpdateInstallResultMessage};
use crate::platform::os_updates::windows::UpdateId;
use crate::services::os_updates::update::{
    Exclusion, InstallOutcome, InstallReport, Skip, UpdateError, UpdateState,
};
use crate::utils::server_clock::ClockReading;

/// How long after accepting a command the agent may still start it: the backend closes an
/// unanswered install after this anyway (`install.answer-timeout`).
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

/// Why nothing of the command may start: the device clock is wrong, the window ended, or the
/// backend has given up on it. The window is held against the backend's time, so a smaller drift
/// neither stretches nor shortens it.
pub(super) fn start_refused(command: &InstallCommand, clock: ClockReading) -> Option<&'static str> {
    if clock.drift.abs() > DRIFT_LIMIT {
        return Some("DEVICE_CLOCK_WRONG");
    }
    if command.start_before.is_some_and(|bound| clock.now >= bound) {
        return Some("WINDOW_PASSED");
    }
    if clock.now >= accepted(command) + ANSWER_WINDOW {
        return Some(ANSWER_TIMEOUT);
    }
    None
}

/// The last moment a batch of the command may start: the window's bound or the answer timeout,
/// whichever comes first.
pub(super) fn start_bound(command: &InstallCommand) -> DateTime<Utc> {
    let answered_by = accepted(command) + ANSWER_WINDOW;
    command
        .start_before
        .map_or(answered_by, |bound| bound.min(answered_by))
}

/// One result per identifier of the command, in its order.
pub(super) fn conclude(command: &InstallCommand, answer: Answer, clock: ClockReading) -> Next {
    let report = match answer.installed {
        Ok(report) => report,
        Err(UpdateError::NotManageable(_)) => {
            return Next::Publish(every_update(
                command,
                OsUpdateInstallOutcome::Failed,
                "NOT_MANAGEABLE",
            ))
        }
        Err(UpdateError::RestartPending) => return Next::RestartFirst,
        Err(_) => {
            return match start_refused(command, clock) {
                Some(reason) => Next::Publish(every_update(
                    command,
                    OsUpdateInstallOutcome::NotStarted,
                    reason,
                )),
                None => Next::RetryLater,
            }
        }
    };
    let awaits_restart = |id: &UpdateId| match &answer.states {
        Some(states) => states
            .iter()
            .any(|(known, state)| known == id && *state == UpdateState::AwaitingRestart),
        None => report.restart_required,
    };
    Next::Publish(
        command
            .identifiers
            .iter()
            .map(|text| {
                let Ok(id) = UpdateId::from_str(text) else {
                    return failed(command, text, "INVALID_IDENTIFIER");
                };
                let outcome = report
                    .results
                    .iter()
                    .find(|result| result.id == id)
                    .map(|result| result.outcome)
                    .unwrap_or(InstallOutcome::Skipped(Skip::NotAttempted));
                if outcome == InstallOutcome::Skipped(Skip::StartBoundPassed) {
                    let reason = start_refused(command, clock).unwrap_or(ANSWER_TIMEOUT);
                    return result(
                        command,
                        text,
                        OsUpdateInstallOutcome::NotStarted,
                        Some(reason.to_string()),
                    );
                }
                match error_code(outcome) {
                    Some(code) => failed(command, text, &code),
                    None if awaits_restart(&id) => {
                        result(command, text, OsUpdateInstallOutcome::RestartPending, None)
                    }
                    None => result(command, text, OsUpdateInstallOutcome::Installed, None),
                }
            })
            .collect(),
    )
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
        InstallOutcome::Skipped(Skip::RestartFirst) => Some("RESTART_FIRST".into()),
        InstallOutcome::Skipped(Skip::NotAttempted | Skip::StartBoundPassed) => {
            Some("NOT_ATTEMPTED".into())
        }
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

fn failed(command: &InstallCommand, identifier: &str, code: &str) -> OsUpdateInstallResultMessage {
    result(
        command,
        identifier,
        OsUpdateInstallOutcome::Failed,
        Some(code.to_string()),
    )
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
