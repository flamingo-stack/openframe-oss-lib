//! The device's MDM enrollments as Windows lists them, and which of them is OpenFrame's own Fleet.
//! The uninstall decides from these; the OS updates only log them.

use serde::Serialize;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MdmEnrollment {
    pub provider_id: String,
    /// The MDM server the device was enrolled at.
    pub discovery_url: Option<String>,
    pub enrollment_type: Option<u32>,
    pub enrollment_state: Option<u32>,
}

#[cfg(target_os = "windows")]
pub(crate) use read::{read, ENROLLMENTS};

#[cfg(target_os = "windows")]
pub(crate) use owner::server_host;
#[cfg(test)]
use owner::{built_in, ours};
#[cfg(any(target_os = "windows", test))]
pub(crate) use owner::{describe, has_fleet, standing, MdmStanding};

#[cfg(any(target_os = "windows", test))]
mod owner {
    use super::MdmEnrollment;

    const BUILT_IN_ENROLLMENTS: [(&str, u32); 4] = [
        ("WMI_Bridge_SCCM_Server", 12),
        ("Local Authority", 28),
        ("Deploy Authority", 30),
        ("Cloud Authority", 31),
    ];
    /// What OpenFrame's own Fleet enrolls a device as; so does anyone else's.
    const FLEET: &str = "Fleet";

    #[derive(Debug, Clone, Copy, PartialEq, Eq)]
    pub(crate) enum MdmStanding {
        NoMdm,
        OnlyOurs,
        OursAndAnother,
        NotOurs,
    }

    pub(crate) fn standing(enrollments: &[MdmEnrollment], our_server: Option<&str>) -> MdmStanding {
        let (ours_found, others): (Vec<&MdmEnrollment>, Vec<&MdmEnrollment>) = enrollments
            .iter()
            .filter(|enrollment| !built_in(enrollment))
            .partition(|enrollment| ours(enrollment, our_server));
        match (ours_found.is_empty(), others.is_empty()) {
            (true, true) => MdmStanding::NoMdm,
            (true, false) => MdmStanding::NotOurs,
            (false, true) => MdmStanding::OnlyOurs,
            (false, false) => MdmStanding::OursAndAnother,
        }
    }

    pub(crate) fn has_fleet(enrollments: &[MdmEnrollment]) -> bool {
        enrollments
            .iter()
            .any(|enrollment| enrollment.provider_id == FLEET)
    }

    pub(crate) fn built_in(enrollment: &MdmEnrollment) -> bool {
        BUILT_IN_ENROLLMENTS.iter().any(|(provider_id, kind)| {
            enrollment.provider_id == *provider_id && enrollment.enrollment_type == Some(*kind)
        })
    }

    pub(crate) fn ours(enrollment: &MdmEnrollment, our_server: Option<&str>) -> bool {
        let enrolled_at = enrollment.discovery_url.as_deref().and_then(host);
        enrollment.provider_id == FLEET
            && enrolled_at.is_some()
            && enrolled_at == server_host(our_server)
    }

    pub(crate) fn server_host(our_server: Option<&str>) -> Option<String> {
        our_server.and_then(|server| host(&format!("https://{server}")))
    }

    pub(crate) fn describe(enrollments: &[MdmEnrollment]) -> Vec<String> {
        enrollments
            .iter()
            .filter(|enrollment| !built_in(enrollment))
            .map(|enrollment| {
                let server = enrollment.discovery_url.as_deref().and_then(host);
                format!(
                    "{} at {}",
                    enrollment.provider_id,
                    server.as_deref().unwrap_or("an unknown server")
                )
            })
            .collect()
    }

    fn host(url: &str) -> Option<String> {
        reqwest::Url::parse(url)
            .ok()?
            .host_str()
            .map(str::to_string)
    }
}

#[cfg(target_os = "windows")]
mod read {
    use super::MdmEnrollment;
    use std::io;
    use winreg::enums::HKEY_LOCAL_MACHINE;
    use winreg::types::FromRegValue;
    use winreg::RegKey;

    pub(crate) const ENROLLMENTS: &str = r"SOFTWARE\Microsoft\Enrollments";

    pub(crate) fn read() -> io::Result<Vec<MdmEnrollment>> {
        match RegKey::predef(HKEY_LOCAL_MACHINE).open_subkey(ENROLLMENTS) {
            Ok(root) => enrollments_under(&root),
            Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(Vec::new()),
            Err(error) => Err(error),
        }
    }

    pub(super) fn enrollments_under(root: &RegKey) -> io::Result<Vec<MdmEnrollment>> {
        let mut enrollments = Vec::new();
        for name in root.enum_keys() {
            let name = name?;
            let key = match root.open_subkey(&name) {
                Ok(key) => key,
                Err(error) if error.kind() == io::ErrorKind::NotFound => continue,
                Err(error) => return Err(error),
            };
            let provider_id: String = match key.get_value("ProviderID") {
                Ok(provider_id) => provider_id,
                Err(error) if error.kind() == io::ErrorKind::NotFound => continue,
                Err(error) => return Err(error),
            };
            if provider_id.is_empty() {
                continue;
            }
            enrollments.push(MdmEnrollment {
                provider_id,
                discovery_url: optional(&key, "DiscoveryServiceFullURL"),
                enrollment_type: optional(&key, "EnrollmentType"),
                enrollment_state: optional(&key, "EnrollmentState"),
            });
        }
        Ok(enrollments)
    }

    fn optional<T: FromRegValue>(key: &RegKey, name: &str) -> Option<T> {
        key.get_value(name).ok()
    }
}

#[cfg(test)]
#[path = "mdm_enrollment_tests.rs"]
mod tests;

#[cfg(all(test, target_os = "windows"))]
#[path = "mdm_enrollment_read_tests.rs"]
mod read_tests;
