use super::*;
use crate::doctor::Code;

fn warn_with_remediation(name: &str) -> Finding {
    Finding::warn(Code::Webview2, name, "hint").with_remediation(Remediation::InstallWebview2)
}

#[test]
fn pending_collects_flagged_remediations() {
    let results = vec![
        Finding::pass(Code::Admin, "admin"),
        warn_with_remediation("webview2"),
    ];

    assert_eq!(pending(&results), vec![Remediation::InstallWebview2]);
}

#[test]
fn pending_deduplicates() {
    let results = vec![warn_with_remediation("a"), warn_with_remediation("b")];

    assert_eq!(pending(&results), vec![Remediation::InstallWebview2]);
}

#[test]
fn pending_is_empty_without_flags() {
    let results = vec![
        Finding::pass(Code::Admin, "admin"),
        Finding::warn(Code::Tcp, "tcp", "hint"),
        Finding::fail(Code::DiskSpace, "disk", "hint"),
    ];

    assert!(pending(&results).is_empty());
}

#[test]
fn constructors_leave_remediation_unset() {
    assert_eq!(Finding::pass(Code::Admin, "x").remediation, None);
    assert_eq!(Finding::info(Code::Proxy, "x", "hint").remediation, None);
    assert_eq!(
        warn_with_remediation("x").remediation,
        Some(Remediation::InstallWebview2)
    );
}
