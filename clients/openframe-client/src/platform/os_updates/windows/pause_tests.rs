use winreg::enums::HKEY_CURRENT_USER;

use super::*;

#[test]
fn a_pause_stays_while_windows_cannot_be_kept_from_installing_by_itself() {
    let lifted = std::cell::Cell::new(false);
    let lift = || {
        lifted.set(true);
        Ok(true)
    };

    let refused = resume_after(|| Err(io::ErrorKind::PermissionDenied.into()), lift);
    assert_eq!(refused.unwrap_err().kind(), io::ErrorKind::PermissionDenied);
    assert!(!lifted.get());

    assert!(resume_after(|| Ok(()), lift).unwrap());
    assert!(lifted.get());
}

#[test]
fn a_pause_is_lifted_and_the_other_settings_stay() {
    let root = RegKey::predef(HKEY_CURRENT_USER);
    let path = format!(r"Software\OpenFrameTest\{}", uuid::Uuid::new_v4());
    assert!(!lift_pause_in(&root, &path).unwrap(), "no settings at all");
    let (key, _) = root.create_subkey(&path).unwrap();
    for name in PAUSE_VALUES {
        key.set_value(name, &"2027-01-07T12:52:57Z").unwrap();
    }
    key.set_value("ActiveHoursStart", &8u32).unwrap();

    let lifted = lift_pause_in(&root, &path);
    let again = lift_pause_in(&root, &path);
    let left: Vec<String> = key.enum_values().map(|value| value.unwrap().0).collect();
    drop(key);
    root.delete_subkey_all(&path).unwrap();

    assert!(lifted.unwrap());
    assert!(!again.unwrap());
    assert_eq!(left, ["ActiveHoursStart"]);
}
