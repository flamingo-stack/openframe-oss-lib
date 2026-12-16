use super::*;

#[test]
fn a_session_is_named_by_its_logged_on_user() {
    let mut session = 0;
    unsafe { ProcessIdToSessionId(std::process::id(), &mut session) }.unwrap();

    let name = session_user_name(session);

    if session == 0 {
        assert_eq!(name, None);
    } else {
        let user = std::env::var("USERNAME").unwrap();
        assert!(
            name.as_deref()
                .is_some_and(|name| name.eq_ignore_ascii_case(&user)),
            "session {session}: {name:?}, expected {user}"
        );
    }
}

#[test]
fn an_unknown_session_has_no_user() {
    assert_eq!(session_user_name(u32::MAX - 1), None);
}

#[test]
fn homes_are_the_user_accounts_with_a_profile_path() {
    let hkcu = RegKey::predef(winreg::enums::HKEY_CURRENT_USER);
    let key_path = format!(
        "Software\\OpenFrameTest-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    );
    let (list, _) = hkcu.create_subkey(&key_path).unwrap();
    let (alice, _) = list.create_subkey("S-1-5-21-1-2-3-1001").unwrap();
    alice
        .set_value("ProfileImagePath", &r"C:\Users\alice")
        .unwrap();
    let (system, _) = list.create_subkey("S-1-5-18").unwrap();
    system
        .set_value(
            "ProfileImagePath",
            &r"C:\Windows\system32\config\systemprofile",
        )
        .unwrap();
    list.create_subkey("S-1-5-21-1-2-3-1002").unwrap();
    let (bob, _) = list.create_subkey("S-1-12-1-1-2-3-4").unwrap();
    bob.set_value("ProfileImagePath", &r"C:\Users\bob").unwrap();

    let mut homes = homes_in(&hkcu, &key_path);
    hkcu.delete_subkey_all(&key_path).unwrap();
    homes.sort();

    assert_eq!(
        homes,
        [
            PathBuf::from(r"C:\Users\alice"),
            PathBuf::from(r"C:\Users\bob")
        ]
    );
    assert!(homes_in(&hkcu, &key_path).is_empty());
}

#[test]
fn a_locked_session_is_signed_in_and_an_empty_one_is_not() {
    use Presence::{Active, Away, Nobody};
    assert_eq!(count_signed_in([Nobody, Active, Away]), 2);
    assert_eq!(count_signed_in([Nobody]), 0);
}

#[test]
fn a_session_that_ended_does_not_count() {
    let mut own = 0;
    unsafe { ProcessIdToSessionId(std::process::id(), &mut own) }.unwrap();
    assert!(!session_ended(own));

    for ended in [4242, 65_535] {
        assert!(session_ended(ended), "{ended}");
        assert_eq!(presence_in(ended), Presence::Nobody, "{ended}");
    }
}

#[test]
fn a_session_counts_by_its_user_its_state_and_its_lock() {
    let user: Vec<u16> = "denys\0".encode_utf16().collect();
    let none = [0u16; 21];
    let unknown = -1;
    let locked = WTS_SESSIONSTATE_LOCK as i32;
    let unlocked = WTS_SESSIONSTATE_UNLOCK as i32;
    let cases = [
        (WTSActive, unlocked, &user[..], Presence::Active, "working"),
        (WTSActive, locked, &user[..], Presence::Away, "locked"),
        (
            WTSActive,
            unknown,
            &user[..],
            Presence::Active,
            "lock unknown",
        ),
        (
            WTSDisconnected,
            unlocked,
            &user[..],
            Presence::Away,
            "disconnected",
        ),
        (WTSShadow, unlocked, &user[..], Presence::Active, "shadowed"),
        (
            WTSConnected,
            unknown,
            &none[..],
            Presence::Nobody,
            "the logon screen",
        ),
        (
            WTSListen,
            unknown,
            &[][..],
            Presence::Nobody,
            "an RDP listener",
        ),
        (
            WTSDisconnected,
            unknown,
            &none[..],
            Presence::Nobody,
            "services",
        ),
    ];
    for (state, flags, user, expected, case) in cases {
        assert_eq!(session_presence(state, flags, user), expected, "{case}");
    }
}

#[test]
fn the_device_is_as_present_as_its_most_present_session() {
    let user: Vec<u16> = "denys\0".encode_utf16().collect();
    let none = [0u16; 21];
    let unknown = -1;
    let locked = WTS_SESSIONSTATE_LOCK as i32;
    let unlocked = WTS_SESSIONSTATE_UNLOCK as i32;
    let logon_screen = session_presence(WTSConnected, unknown, &none);
    let services = session_presence(WTSDisconnected, unknown, &none);
    let disconnected_admin = session_presence(WTSDisconnected, unlocked, &user);
    let locked_user = session_presence(WTSActive, locked, &user);
    let working_user = session_presence(WTSActive, unlocked, &user);

    assert_eq!(most_present([]), Presence::Nobody);
    assert_eq!(most_present([services, logon_screen]), Presence::Nobody);
    assert_eq!(
        most_present([logon_screen, disconnected_admin, services]),
        Presence::Away
    );
    assert_eq!(most_present([locked_user, working_user]), Presence::Active);
    assert_eq!(most_present([working_user, locked_user]), Presence::Active);
}

#[test]
#[ignore = "live: reads this machine's sessions"]
fn presence_reads_this_machine() {
    println!("{:?}", presence());
}
