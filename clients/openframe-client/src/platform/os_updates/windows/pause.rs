use std::io;

use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_READ, KEY_WRITE};
use winreg::RegKey;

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

/// Ends the pause a user set in Settings; `Ok(false)` when there is none.
pub fn lift_pause() -> io::Result<bool> {
    lift_pause_in(&RegKey::predef(HKEY_LOCAL_MACHINE), UX_SETTINGS)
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
