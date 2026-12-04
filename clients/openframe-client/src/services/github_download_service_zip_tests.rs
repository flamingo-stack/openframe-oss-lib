use super::zip_entry_matches;

#[test]
fn exact_name_matches_ignoring_case() {
    assert!(zip_entry_matches(
        "openframe-client.exe",
        "openframe-client.exe"
    ));
    assert!(zip_entry_matches(
        "OpenFrame-Client.EXE",
        "openframe-client.exe"
    ));
}

#[test]
fn name_that_only_ends_with_the_target_is_rejected() {
    assert!(!zip_entry_matches(
        "evil-openframe-client.exe",
        "openframe-client.exe"
    ));
    assert!(!zip_entry_matches(
        "sub/openframe-client.exe",
        "openframe-client.exe"
    ));
    assert!(!zip_entry_matches(
        "sub\\openframe-client.exe",
        "openframe-client.exe"
    ));
}

#[test]
fn nested_target_matches_with_either_separator() {
    assert!(zip_entry_matches("bin/fleet.exe", "bin/fleet.exe"));
    assert!(zip_entry_matches("bin\\fleet.exe", "bin/fleet.exe"));
    assert!(zip_entry_matches("bin/fleet.exe", "bin\\fleet.exe"));
    assert!(!zip_entry_matches("fleet.exe", "bin/fleet.exe"));
}

#[test]
fn current_dir_prefix_is_ignored() {
    assert!(zip_entry_matches("./fleet.exe", "fleet.exe"));
    assert!(zip_entry_matches("fleet.exe", "./fleet.exe"));
}

#[test]
fn parent_and_absolute_entries_do_not_match_a_bare_target() {
    assert!(!zip_entry_matches("../fleet.exe", "fleet.exe"));
    assert!(!zip_entry_matches("C:\\fleet.exe", "fleet.exe"));
}

#[test]
fn empty_target_matches_nothing() {
    assert!(!zip_entry_matches("", ""));
    assert!(!zip_entry_matches("./", "."));
}
