use windows::Win32::Security::{SE_CHANGE_NOTIFY_NAME, SE_TCB_NAME};

use super::*;

#[test]
fn a_privilege_every_token_holds_is_enabled() {
    assert!(enable(SE_CHANGE_NOTIFY_NAME).unwrap());
}

#[test]
fn a_privilege_only_the_system_account_holds_is_reported_as_not_granted() {
    assert!(!enable(SE_TCB_NAME).unwrap());
}
