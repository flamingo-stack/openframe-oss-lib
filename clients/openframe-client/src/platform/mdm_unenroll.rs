//! Takes the device out of OpenFrame's MDM when the agent is uninstalled. Windows does not do it
//! when fleetd goes, so a device would keep its MDM profiles and checks after the agent is gone.

use crate::platform::os_updates::windows::{enrolled_only_in_our_mdm, mdm_enrollments};
use tracing::{info, warn};
use windows::core::PCWSTR;
use windows::Win32::Management::MobileDeviceManagementRegistration::UnregisterDeviceWithManagement;

/// Runs once fleetd is uninstalled, so nothing enrolls the device again. Never touches another MDM.
pub fn leave_our_mdm(our_server: Option<&str>) {
    let enrollments = match mdm_enrollments() {
        Ok(enrollments) => enrollments,
        Err(error) => {
            warn!(
                ?error,
                "MDM enrollments could not be read; the device stays in MDM"
            );
            return;
        }
    };
    if !enrolled_only_in_our_mdm(&enrollments, our_server) {
        info!("The device is not in OpenFrame's MDM alone; its MDM is left as it is");
        return;
    }
    match unsafe { UnregisterDeviceWithManagement(PCWSTR::null()) } {
        Ok(()) => info!("The device left OpenFrame's MDM"),
        Err(error) => warn!(%error, "The device could not leave OpenFrame's MDM"),
    }
}
