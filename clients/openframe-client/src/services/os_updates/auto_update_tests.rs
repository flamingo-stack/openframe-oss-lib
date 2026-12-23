use super::*;
use crate::platform::os_updates::windows::NotManageableReason;
use NotManageableReason::{GroupPolicy, Mdm, Unreadable, Wsus};

fn not_manageable(reasons: &[NotManageableReason]) -> Manageability {
    Manageability::NotManageable {
        reasons: reasons.to_vec(),
    }
}

#[test]
fn a_manageable_device_under_a_policy_is_taken_over() {
    assert_eq!(
        action(true, true, &Manageability::Manageable),
        Action::TakeOver
    );
}

#[test]
fn a_device_without_a_policy_gets_its_automatic_updates_back() {
    for manageability in [
        Manageability::Manageable,
        not_manageable(&[Wsus]),
        not_manageable(&[Unreadable]),
    ] {
        assert_eq!(action(true, false, &manageability), Action::GiveBack);
    }
}

#[test]
fn a_device_that_is_not_manageable_is_left_as_it_is() {
    for reasons in [&[GroupPolicy][..], &[Wsus], &[Unreadable]] {
        assert_eq!(action(true, true, &not_manageable(reasons)), Action::Leave);
    }
}

#[test]
fn a_device_whose_updates_an_mdm_manages_gets_its_automatic_updates_back() {
    for reasons in [&[Mdm][..], &[Unreadable, Mdm], &[GroupPolicy, Mdm]] {
        assert_eq!(
            action(true, true, &not_manageable(reasons)),
            Action::GiveBack
        );
    }
}

#[test]
fn an_agent_that_does_not_install_leaves_windows_its_updates() {
    for for_policy in [true, false] {
        for manageability in [
            Manageability::Manageable,
            not_manageable(&[Mdm]),
            not_manageable(&[Unreadable]),
        ] {
            assert_eq!(action(false, for_policy, &manageability), Action::GiveBack);
        }
    }
}
