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

/// Where the agent manages OS updates, Windows' own automatic updates are off. A device it does not
/// manage is left as it is; an agent that does not install gives them back. Blocking.
pub(super) fn settle(install_enabled: bool, manageability: &Manageability) {
    match action(install_enabled, manageability) {
        Action::TakeOver => take_over(),
        Action::GiveBack => give_back(),
        Action::Leave => {}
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

fn take_over() {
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
        Err(e) => warn!("Windows' own automatic updates could not be turned off: {e}"),
    }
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
