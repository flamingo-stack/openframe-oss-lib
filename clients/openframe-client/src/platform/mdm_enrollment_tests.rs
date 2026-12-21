use super::{built_in, describe, has_fleet, ours, standing, MdmEnrollment, MdmStanding};

const OURS: &str = "https://acme.openframe.test/mdm/api/mdm/microsoft/discovery";
const CUSTOMERS_FLEET: &str = "https://fleet.customer.test/api/mdm/microsoft/discovery";
const OUR_SERVER: Option<&str> = Some("acme.openframe.test");

fn enrolled(provider_id: &str, enrollment_type: Option<u32>) -> MdmEnrollment {
    MdmEnrollment {
        provider_id: provider_id.into(),
        discovery_url: None,
        enrollment_type,
        enrollment_state: Some(1),
    }
}

fn windows_11_built_in() -> Vec<MdmEnrollment> {
    vec![
        enrolled("Local Authority", Some(28)),
        enrolled("Cloud Authority", Some(31)),
        enrolled("Deploy Authority", Some(30)),
        enrolled("WMI_Bridge_SCCM_Server", Some(12)),
    ]
}

fn fleet_at(discovery_url: Option<&str>) -> MdmEnrollment {
    MdmEnrollment {
        discovery_url: discovery_url.map(str::to_string),
        ..enrolled("Fleet", Some(0))
    }
}

fn intune() -> MdmEnrollment {
    MdmEnrollment {
        discovery_url: Some(
            "https://enrollment.manage.microsoft.com/enrollmentserver/discovery.svc".into(),
        ),
        ..enrolled("MS DM Server", Some(6))
    }
}

fn with_built_in(mut enrollments: Vec<MdmEnrollment>) -> Vec<MdmEnrollment> {
    enrollments.extend(windows_11_built_in());
    enrollments
}

#[test]
fn the_device_leaves_only_when_our_fleet_is_its_only_mdm() {
    use MdmStanding::*;
    let cases = [
        (vec![fleet_at(Some(OURS))], OUR_SERVER, OnlyOurs),
        (
            with_built_in(vec![fleet_at(Some(OURS))]),
            OUR_SERVER,
            OnlyOurs,
        ),
        (
            vec![fleet_at(Some(OURS)), intune()],
            OUR_SERVER,
            OursAndAnother,
        ),
        (
            vec![fleet_at(Some(OURS)), fleet_at(Some(CUSTOMERS_FLEET))],
            OUR_SERVER,
            OursAndAnother,
        ),
        (vec![intune()], OUR_SERVER, NotOurs),
        (vec![fleet_at(Some(CUSTOMERS_FLEET))], OUR_SERVER, NotOurs),
        (
            vec![fleet_at(Some(OURS))],
            Some("other.openframe.test"),
            NotOurs,
        ),
        (vec![fleet_at(Some(OURS))], None, NotOurs),
        (vec![fleet_at(None)], OUR_SERVER, NotOurs),
        (vec![fleet_at(None)], None, NotOurs),
        (windows_11_built_in(), OUR_SERVER, NoMdm),
        (vec![], OUR_SERVER, NoMdm),
        (vec![], None, NoMdm),
    ];
    for (enrollments, our_server, expected) in cases {
        assert_eq!(
            standing(&enrollments, our_server),
            expected,
            "{enrollments:?} {our_server:?}"
        );
    }
}

#[test]
fn our_fleet_is_matched_by_the_host_of_its_server() {
    let cases = [
        (Some(OURS), Some("acme.openframe.test"), true),
        (Some(OURS), Some("ACME.openframe.test:443"), true),
        (Some(OURS), Some("other.openframe.test"), false),
        (Some(OURS), None, false),
        (Some(CUSTOMERS_FLEET), Some("acme.openframe.test"), false),
        (Some("not a url"), Some("acme.openframe.test"), false),
        (None, Some("acme.openframe.test"), false),
        (None, None, false),
    ];
    for (discovery_url, our_server, expected) in cases {
        assert_eq!(
            ours(&fleet_at(discovery_url), our_server),
            expected,
            "{discovery_url:?} {our_server:?}"
        );
    }
    let mut not_fleet = intune();
    not_fleet.discovery_url = Some(OURS.into());
    assert!(!ours(&not_fleet, OUR_SERVER));
}

#[test]
fn a_built_in_enrollment_needs_both_its_name_and_its_type() {
    for enrollment in windows_11_built_in() {
        assert!(built_in(&enrollment), "{enrollment:?}");
    }
    for (provider_id, enrollment_type) in [
        ("Local Authority", Some(6)),
        ("Local Authority", None),
        ("local authority", Some(28)),
        ("MS DM Server", Some(12)),
    ] {
        assert!(
            !built_in(&enrolled(provider_id, enrollment_type)),
            "{provider_id} {enrollment_type:?}"
        );
    }
}

#[test]
fn the_enrollments_found_are_named_by_provider_and_server() {
    let enrollments = with_built_in(vec![fleet_at(Some(OURS)), fleet_at(None), intune()]);
    assert_eq!(
        describe(&enrollments),
        [
            "Fleet at acme.openframe.test",
            "Fleet at an unknown server",
            "MS DM Server at enrollment.manage.microsoft.com",
        ]
    );
}

#[test]
fn a_fleet_enrollment_is_found_whatever_its_server() {
    assert!(has_fleet(&[fleet_at(None)]));
    assert!(has_fleet(&with_built_in(vec![
        intune(),
        fleet_at(Some(CUSTOMERS_FLEET))
    ])));
    assert!(!has_fleet(&with_built_in(vec![intune()])));
    assert!(!has_fleet(&windows_11_built_in()));
    assert!(!has_fleet(&[]));
}
