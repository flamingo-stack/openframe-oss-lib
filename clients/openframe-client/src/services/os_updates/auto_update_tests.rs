use super::*;
use crate::platform::os_updates::windows::NotManageableReason;
use NotManageableReason::{Mdm, Unreadable, Wsus};

fn not_manageable(reasons: &[NotManageableReason]) -> Manageability {
    Manageability::NotManageable {
        reasons: reasons.to_vec(),
    }
}

#[test]
fn a_manageable_device_is_taken_over() {
    assert_eq!(action(true, &Manageability::Manageable), Action::TakeOver);
}

#[test]
fn a_device_that_is_not_manageable_is_left_as_it_is() {
    for reasons in [&[Mdm][..], &[Wsus], &[Unreadable], &[Unreadable, Mdm]] {
        assert_eq!(action(true, &not_manageable(reasons)), Action::Leave);
    }
}

#[test]
fn an_agent_that_does_not_install_leaves_windows_its_updates() {
    for manageability in [
        Manageability::Manageable,
        not_manageable(&[Mdm]),
        not_manageable(&[Unreadable]),
    ] {
        assert_eq!(action(false, &manageability), Action::GiveBack);
    }
}
