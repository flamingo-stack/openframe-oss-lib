use std::io;
use std::sync::{Mutex, PoisonError};

use chrono::{DateTime, Utc};
use tracing::info;
use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_READ, KEY_WRITE};
use winreg::RegKey;

use super::auto_update;

const UX_SETTINGS: &str = r"SOFTWARE\Microsoft\WindowsUpdate\UX\Settings";
/// What "Pause updates" in Settings writes; while they stand Windows offers nothing.
const PAUSE_VALUES: [&str; 6] = [
    "PauseUpdatesStartTime",
    "PauseUpdatesExpiryTime",
    "PauseFeatureUpdatesStartTime",
    "PauseFeatureUpdatesEndTime",
    "PauseQualityUpdatesStartTime",
    "PauseQualityUpdatesEndTime",
];

static LIFTED_AT: Mutex<Option<DateTime<Utc>>> = Mutex::new(None);

/// Windows' own automatic updates go off, then the pause ends; `Ok(false)` when there was none.
/// The caller checks first that the device is manageable.
pub fn take_over_and_resume() -> io::Result<bool> {
    resume_after(take_over, lift_pause)
}

/// A pause that ended with automatic updates on would have Windows install on its own schedule.
fn resume_after(
    take_over: impl FnOnce() -> io::Result<()>,
    lift: impl FnOnce() -> io::Result<bool>,
) -> io::Result<bool> {
    take_over().map_err(|error| {
        io::Error::new(
            error.kind(),
            format!("automatic updates could not be turned off: {error}"),
        )
    })?;
    lift()
}

fn take_over() -> io::Result<()> {
    if !auto_update::taken_over()? {
        let mark = auto_update::take_over()?;
        info!(
            mark,
            "Windows' own automatic updates are off: OpenFrame installs them"
        );
    }
    Ok(())
}

/// Ends the pause a user set in Settings; `Ok(false)` when there is none.
fn lift_pause() -> io::Result<bool> {
    let lifted = lift_pause_in(&RegKey::predef(HKEY_LOCAL_MACHINE), UX_SETTINGS)?;
    if lifted {
        *LIFTED_AT.lock().unwrap_or_else(PoisonError::into_inner) = Some(Utc::now());
    }
    Ok(lifted)
}

/// When the agent last ended a pause, since it started.
pub(super) fn lifted_at() -> Option<DateTime<Utc>> {
    *LIFTED_AT.lock().unwrap_or_else(PoisonError::into_inner)
}

fn lift_pause_in(root: &RegKey, path: &str) -> io::Result<bool> {
    let key = match root.open_subkey_with_flags(path, KEY_READ | KEY_WRITE) {
        Ok(key) => key,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(false),
        Err(error) => return Err(error),
    };
    let mut lifted = false;
    for name in PAUSE_VALUES {
        match key.delete_value(name) {
            Ok(()) => lifted = true,
            Err(error) if error.kind() == io::ErrorKind::NotFound => {}
            Err(error) => return Err(error),
        }
    }
    Ok(lifted)
}

#[cfg(test)]
#[path = "pause_tests.rs"]
mod tests;
