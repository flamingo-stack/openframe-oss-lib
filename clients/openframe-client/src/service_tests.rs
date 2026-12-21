use super::UninstallPlan;

#[test]
fn a_reinstall_neither_deregisters_nor_leaves_mdm() {
    assert_eq!(
        UninstallPlan::for_reinstall_flag(Some("1")),
        UninstallPlan {
            deregister: false,
            leave_mdm: false
        }
    );
}

#[test]
fn an_uninstall_deregisters_and_leaves_mdm() {
    for flag in [None, Some("0"), Some(""), Some("true")] {
        assert_eq!(
            UninstallPlan::for_reinstall_flag(flag),
            UninstallPlan {
                deregister: true,
                leave_mdm: true
            },
            "{flag:?}"
        );
    }
}
