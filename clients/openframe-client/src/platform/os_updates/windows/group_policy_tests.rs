use super::*;

const TEMPLATE: &str =
    "PReg[Software\\Policies\\Microsoft\\Windows\\WindowsUpdate\\AU\0;NoAutoUpdate\0;";
const PREFERENCES: &str = r#"<Registry name="NoAutoUpdate"><Properties action="U" hive="HKEY_LOCAL_MACHINE" key="SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU" name="NoAutoUpdate"/></Registry>"#;

fn utf16(text: &str) -> Vec<u8> {
    text.encode_utf16().flat_map(u16::to_le_bytes).collect()
}

fn write(program_data: &Path, record: &str, content: &[u8]) {
    let path = program_data.join(record);
    fs::create_dir_all(path.parent().unwrap()).unwrap();
    fs::write(path, content).unwrap();
}

#[test]
fn a_policy_that_sets_windows_update_is_found_in_either_record() {
    let of_machine =
        format!(r"{GROUP_POLICY}\{HISTORY}\{{2303DB70}}\Machine\{REGISTRY_PREFERENCES}");
    let of_user = format!(
        r"{GROUP_POLICY}\Users\S-1-5-21-1-1000\{HISTORY}\{{2303DB70}}\S-1-5-21-1-1000\{REGISTRY_PREFERENCES}"
    );
    let elsewhere = r"Software\Policies\Microsoft\Windows\DataCollection";
    for (record, content, expected) in [
        (APPLIED_TEMPLATES, utf16(TEMPLATE), true),
        (APPLIED_TEMPLATES, utf16(elsewhere), false),
        (&of_machine, PREFERENCES.into(), true),
        (&of_machine, elsewhere.into(), false),
        (&of_user, PREFERENCES.into(), true),
    ] {
        let program_data = tempfile::tempdir().unwrap();
        write(program_data.path(), record, &content);
        assert_eq!(
            sets_updates_in(program_data.path()).unwrap(),
            expected,
            "{record}"
        );
    }
}

#[test]
fn a_device_without_records_has_no_such_policy() {
    let program_data = tempfile::tempdir().unwrap();
    assert!(!sets_updates_in(program_data.path()).unwrap());

    let without_registry = format!(r"{GROUP_POLICY}\{HISTORY}\{{2303DB70}}\Machine\Services.xml");
    write(program_data.path(), &without_registry, b"");
    assert!(!sets_updates_in(program_data.path()).unwrap());
}

#[test]
fn a_record_that_cannot_be_read_is_an_error() {
    let program_data = tempfile::tempdir().unwrap();
    fs::create_dir(program_data.path().join(APPLIED_TEMPLATES)).unwrap();
    assert!(sets_updates_in(program_data.path()).is_err());
}
