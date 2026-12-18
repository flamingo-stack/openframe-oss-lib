//! Takes the device out of OpenFrame's MDM when the agent is uninstalled. Windows does not do it
//! when fleetd goes, so a device would keep its MDM profiles and checks after the agent is gone.

use crate::platform::mdm_enrollment::{self, MdmStanding};
use tracing::{info, warn};
use windows::core::PCWSTR;
use windows::Win32::Management::MobileDeviceManagementRegistration::UnregisterDeviceWithManagement;

/// Runs once fleetd is uninstalled, so nothing enrolls the device again. Never touches another MDM.
pub fn leave_our_mdm(our_server: Option<&str>) {
    let enrollments = match mdm_enrollment::read() {
        Ok(enrollments) => enrollments,
        Err(error) => {
            warn!(%error, "MDM enrollments could not be read; the device stays in MDM");
            return;
        }
    };
    let server = mdm_enrollment::server_host(our_server);
    let found = mdm_enrollment::describe(&enrollments);
    match mdm_enrollment::standing(&enrollments, our_server) {
        MdmStanding::NoMdm => info!("The device is in no MDM; there is nothing to leave"),
        MdmStanding::OursAndAnother => info!(
            ?server,
            ?found,
            "The device is in OpenFrame's MDM and in another MDM; it stays in both"
        ),
        MdmStanding::NotOurs if server.is_none() && mdm_enrollment::has_fleet(&enrollments) => warn!(
            ?found,
            "OpenFrame's server address is unknown, so its MDM enrollment cannot be told apart; the device stays in MDM"
        ),
        MdmStanding::NotOurs => info!(
            ?server,
            ?found,
            "None of the device's MDM enrollments is at OpenFrame's server; its MDM is left as it is"
        ),
        MdmStanding::OnlyOurs => match unsafe { UnregisterDeviceWithManagement(PCWSTR::null()) } {
            Ok(()) => info!(?server, "The device left OpenFrame's MDM"),
            Err(error) => warn!(%error, ?server, "The device could not leave OpenFrame's MDM"),
        },
    }
}
