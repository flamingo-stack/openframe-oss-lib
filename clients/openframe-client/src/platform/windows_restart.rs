use std::time::Duration;

use tracing::{error, warn};
use windows::core::{Error, PCWSTR};
use windows::Win32::Foundation::{
    BOOL, ERROR_ACCESS_DENIED, ERROR_NOT_READY, ERROR_SHUTDOWN_IN_PROGRESS,
    ERROR_SHUTDOWN_IS_SCHEDULED, ERROR_SUCCESS, WIN32_ERROR,
};
use windows::Win32::Security::SE_SHUTDOWN_NAME;
use windows::Win32::System::Shutdown::{
    AbortSystemShutdownW, InitiateShutdownW, InitiateSystemShutdownExW, SHTDN_REASON_FLAG_PLANNED,
    SHTDN_REASON_MAJOR_OPERATINGSYSTEM, SHTDN_REASON_MINOR_SECURITYFIX, SHUTDOWN_FORCE_OTHERS,
    SHUTDOWN_FORCE_SELF, SHUTDOWN_REASON, SHUTDOWN_RESTART,
};

use super::os_updates::windows::{RestartAnswer, RestartFailure};
use super::privilege;

const REASON: SHUTDOWN_REASON = SHUTDOWN_REASON(
    SHTDN_REASON_FLAG_PLANNED.0
        | SHTDN_REASON_MAJOR_OPERATINGSYSTEM.0
        | SHTDN_REASON_MINOR_SECURITYFIX.0,
);

/// Asks Windows to restart after `grace`. A shutdown someone else scheduled is cancelled first.
pub fn restart(grace: Duration) -> Result<RestartAnswer, RestartFailure> {
    match privilege::enable(SE_SHUTDOWN_NAME) {
        Ok(true) => {}
        Ok(false) => return Err(RestartFailure::Denied),
        Err(error) => return refused(&error),
    }
    let grace = u32::try_from(grace.as_secs()).unwrap_or(u32::MAX);
    match initiate(grace) {
        Err(RestartFailure::Failed { code }) if code == ERROR_SHUTDOWN_IS_SCHEDULED.0 => {
            warn!("A shutdown scheduled by someone else is cancelled for the update restart");
            if let Err(error) = unsafe { AbortSystemShutdownW(PCWSTR::null()) } {
                return refused(&error);
            }
            let answered = initiate(grace);
            if answered.is_err() {
                error!(
                    ?answered,
                    "The shutdown someone else scheduled was cancelled and Windows refused ours: none is scheduled now"
                );
            }
            answered
        }
        answered => answered,
    }
}

/// `InitiateShutdownW`, or the older call when Windows refuses it because nobody is logged on
/// while fast user switching is on.
fn initiate(grace: u32) -> Result<RestartAnswer, RestartFailure> {
    let code = unsafe {
        InitiateShutdownW(
            PCWSTR::null(),
            PCWSTR::null(),
            grace,
            SHUTDOWN_RESTART | SHUTDOWN_FORCE_SELF | SHUTDOWN_FORCE_OTHERS,
            REASON,
        )
    };
    if code != ERROR_NOT_READY.0 {
        return answer(code);
    }
    warn!("Windows refused the restart with nobody logged on; asking the older way");
    unsafe {
        InitiateSystemShutdownExW(
            PCWSTR::null(),
            PCWSTR::null(),
            grace,
            BOOL::from(true),
            BOOL::from(true),
            REASON,
        )
    }
    .map_or_else(|error| refused(&error), |()| Ok(RestartAnswer::Started))
}

/// A failed call, answered as `InitiateShutdownW` would answer its Win32 code.
fn refused(error: &Error) -> Result<RestartAnswer, RestartFailure> {
    answer(WIN32_ERROR::from_error(error).map_or(error.code().0 as u32, |code| code.0))
}

fn answer(code: u32) -> Result<RestartAnswer, RestartFailure> {
    match code {
        code if code == ERROR_SUCCESS.0 => Ok(RestartAnswer::Started),
        code if code == ERROR_SHUTDOWN_IN_PROGRESS.0 => Ok(RestartAnswer::AlreadyUnderway),
        code if code == ERROR_ACCESS_DENIED.0 => Err(RestartFailure::Denied),
        code => Err(RestartFailure::Failed { code }),
    }
}

#[cfg(test)]
#[path = "windows_restart_tests.rs"]
mod tests;
