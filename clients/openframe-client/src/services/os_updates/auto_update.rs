use tracing::{info, warn};

use crate::platform::os_updates;
use crate::platform::os_updates::windows::{Manageability, NotManageableReason};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Action {
    TakeOver,
    GiveBack,
    Leave,
}

/// Where the agent installs for a policy on a device it manages, Windows' own automatic updates are
/// off and a user's pause is lifted. Otherwise nobody else would install, so the agent gives
/// the automatic updates back, as does one that does not install or whose device's updates an MDM
/// manages: the agent's hold is a group policy, which wins over the MDM's. Any other device it does
/// not manage is left as it is. `true`: what was read of the updates may no longer hold. Blocking.
pub(super) fn settle(
    install_enabled: bool,
    for_policy: bool,
    manageability: &Manageability,
) -> bool {
    match action(install_enabled, for_policy, manageability) {
        Action::TakeOver => take_over(),
        Action::GiveBack => {
            give_back();
            false
        }
        Action::Leave => false,
    }
}

/// Removes the agent's hold on Windows' automatic updates, if there is one. Blocking.
pub fn give_back() {
    match os_updates::give_back_auto_update() {
        Ok(true) => info!("The agent's hold on Windows' automatic updates is removed"),
        Ok(false) => {}
        Err(e) => warn!("The agent's hold on Windows' automatic updates could not be removed: {e}"),
    }
}

/// `true`: a pause was lifted.
fn take_over() -> bool {
    match os_updates::take_over_and_resume() {
        Ok(lifted) => {
            if lifted {
                info!("Updates paused on this device are resumed");
            }
            lifted
        }
        Err(e) => {
            warn!("Windows' updates could not be taken over or resumed: {e}");
            false
        }
    }
}

fn action(install_enabled: bool, for_policy: bool, manageability: &Manageability) -> Action {
    match manageability {
        _ if !install_enabled || !for_policy => Action::GiveBack,
        Manageability::Manageable => Action::TakeOver,
        Manageability::NotManageable { reasons } if reasons.contains(&NotManageableReason::Mdm) => {
            Action::GiveBack
        }
        Manageability::NotManageable { .. } => Action::Leave,
    }
}

#[cfg(test)]
#[path = "auto_update_tests.rs"]
mod tests;
