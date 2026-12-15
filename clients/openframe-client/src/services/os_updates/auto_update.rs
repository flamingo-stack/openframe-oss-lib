use std::io;

use tracing::{info, warn};

use crate::platform::os_updates;
use crate::platform::os_updates::windows::Manageability;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Action {
    TakeOver,
    GiveBack,
    Leave,
}

/// Where the agent manages OS updates, Windows' own automatic updates are off and a user's pause is
/// lifted. A device it does not manage is left as it is; an agent that does not install gives the
/// automatic updates back. `true`: what was read of the updates may no longer hold. Blocking.
pub(super) fn settle(install_enabled: bool, manageability: &Manageability) -> bool {
    match action(install_enabled, manageability) {
        Action::TakeOver => {
            // Without it Windows would install what is resumed on its own schedule.
            take_over() && lift_pause()
        }
        Action::GiveBack => {
            give_back();
            false
        }
        Action::Leave => false,
    }
}

/// Windows has its own automatic updates back, if the agent had taken them. Blocking.
pub fn give_back() {
    match os_updates::give_back_auto_update() {
        Ok(true) => info!("Windows' own automatic updates are on again"),
        Ok(false) => {}
        Err(e) => warn!("Windows' own automatic updates could not be turned on again: {e}"),
    }
}

fn lift_pause() -> bool {
    match os_updates::lift_update_pause() {
        Ok(lifted) => {
            if lifted {
                info!("Updates paused on this device are resumed");
            }
            lifted
        }
        Err(e) => {
            warn!("Paused updates could not be resumed: {e}");
            false
        }
    }
}

/// `true`: they are off.
fn take_over() -> bool {
    let taken = || -> io::Result<bool> {
        if os_updates::auto_update_taken_over()? {
            return Ok(false);
        }
        os_updates::take_over_auto_update()?;
        Ok(true)
    };
    match taken() {
        Ok(true) => info!("Windows' own automatic updates are off: OpenFrame installs them"),
        Ok(false) => {}
        Err(e) => {
            warn!("Windows' own automatic updates could not be turned off: {e}");
            return false;
        }
    }
    true
}

fn action(install_enabled: bool, manageability: &Manageability) -> Action {
    match manageability {
        _ if !install_enabled => Action::GiveBack,
        Manageability::Manageable => Action::TakeOver,
        Manageability::NotManageable { .. } => Action::Leave,
    }
}

#[cfg(test)]
#[path = "auto_update_tests.rs"]
mod tests;
