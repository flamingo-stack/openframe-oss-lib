use winreg::enums::HKEY_CURRENT_USER;

use super::*;
use crate::platform::os_updates::windows::RegValue;

const AU: &str = r"WindowsUpdate\AU";
const WU: &str = "WindowsUpdate";

/// A throwaway policy tree under HKCU, removed when dropped; HKLM is never touched.
struct Policies {
    path: String,
    root: RegKey,
}

impl Policies {
    fn new() -> Self {
        let path = format!(r"Software\OpenFrameTest\{}", uuid::Uuid::new_v4());
        let (root, _) = RegKey::predef(HKEY_CURRENT_USER)
            .create_subkey(&path)
            .unwrap();
        Self { path, root }
    }

    fn set(&self, path: &str, values: &[(&str, u32)]) {
        let (key, _) = self.root.create_subkey(path).unwrap();
        for (name, data) in values {
            key.set_value(name, data).unwrap();
        }
    }

    /// `None` when the key is gone.
    fn read(&self, path: &'static str) -> Option<Vec<(String, u64)>> {
        let key = self.root.open_subkey(path).ok()?;
        Some(
            values(&key, path)
                .unwrap()
                .into_iter()
                .map(|(name, value)| match value {
                    RegValue::Number(number) => (name, number),
                    other => panic!("{name} is {other:?}"),
                })
                .collect(),
        )
    }

    fn take_over(&self) {
        take_over_in(&self.root, AU).unwrap();
    }

    fn give_back(&self) -> bool {
        give_back_in(&self.root, AU, WU).unwrap()
    }

    fn taken_over(&self) -> bool {
        taken_over_in(&self.root, AU).unwrap()
    }
}

impl Drop for Policies {
    fn drop(&mut self) {
        let _ = RegKey::predef(HKEY_CURRENT_USER).delete_subkey_all(&self.path);
    }
}

fn sorted(values: &[(&str, u64)]) -> Option<Vec<(String, u64)>> {
    let mut values: Vec<(String, u64)> = values
        .iter()
        .map(|(name, data)| (name.to_string(), *data))
        .collect();
    values.sort();
    Some(values)
}

#[test]
fn taking_over_a_clean_device_and_giving_back_leaves_no_policy() {
    let policies = Policies::new();

    policies.take_over();
    assert_eq!(
        policies.read(AU),
        sorted(&[
            ("AUOptions", 3),
            ("NoAutoUpdate", 0),
            ("OpenFrameAutoUpdate", 1)
        ])
    );
    assert!(policies.taken_over());

    assert!(policies.give_back());
    assert_eq!(policies.read(AU), None);
    assert_eq!(policies.read(WU), None);
    assert!(!policies.taken_over());
}

#[test]
fn taking_over_twice_writes_the_same() {
    let policies = Policies::new();

    policies.take_over();
    policies.take_over();

    assert_eq!(
        policies.read(AU),
        sorted(&[
            ("AUOptions", 3),
            ("NoAutoUpdate", 0),
            ("OpenFrameAutoUpdate", 1)
        ])
    );
}

#[test]
fn over_windows_servers_stock_policy_giving_back_leaves_the_stock_value() {
    let policies = Policies::new();
    policies.set(AU, &[("AUOptions", 3)]);

    policies.take_over();
    assert_eq!(
        policies.read(AU),
        sorted(&[
            ("AUOptions", 3),
            ("NoAutoUpdate", 0),
            ("OpenFrameAutoUpdate", 2)
        ])
    );
    policies.take_over();
    assert_eq!(policies.read(AU).unwrap().len(), 3);

    assert!(policies.give_back());
    assert_eq!(policies.read(AU), sorted(&[("AUOptions", 3)]));
}

#[test]
fn automatic_updates_that_were_off_are_off_again_after_giving_back() {
    for off in [
        &[("NoAutoUpdate", 1)][..],
        &[("NoAutoUpdate", 1), ("AUOptions", 0)],
        &[("NoAutoUpdate", 1), ("AUOptions", 1)],
        &[("NoAutoUpdate", 1), ("AUOptions", 2)],
        &[("NoAutoUpdate", 1), ("AUOptions", 4)],
    ] {
        let policies = Policies::new();
        policies.set(AU, off);

        policies.take_over();
        policies.take_over();
        assert_eq!(
            policies.read(AU),
            sorted(&[
                ("AUOptions", 3),
                ("NoAutoUpdate", 0),
                ("OpenFrameAutoUpdate", 3)
            ])
        );
        assert!(policies.taken_over());

        assert!(policies.give_back());
        assert_eq!(policies.read(AU), sorted(&[("NoAutoUpdate", 1)]), "{off:?}");
        assert!(!policies.taken_over());
    }
}

#[test]
fn a_take_over_of_automatic_updates_that_were_off_cut_short_is_finished_or_undone() {
    let cut_short = || {
        let policies = Policies::new();
        policies.set(AU, &[("OpenFrameAutoUpdate", 3), ("NoAutoUpdate", 1)]);
        policies
    };

    let finished = cut_short();
    finished.take_over();
    assert!(finished.taken_over());
    assert!(finished.give_back());
    assert_eq!(finished.read(AU), sorted(&[("NoAutoUpdate", 1)]));

    let undone = cut_short();
    assert!(undone.give_back());
    assert_eq!(undone.read(AU), sorted(&[("NoAutoUpdate", 1)]));
}

#[test]
fn over_automatic_updates_that_were_off_a_value_someone_changed_stays() {
    let policies = Policies::new();
    policies.set(AU, &[("NoAutoUpdate", 1)]);
    policies.take_over();
    policies.set(AU, &[("AUOptions", 4)]);

    assert!(policies.give_back());

    assert_eq!(
        policies.read(AU),
        sorted(&[("AUOptions", 4), ("NoAutoUpdate", 0)]),
        "automatic updates someone set since are not turned off"
    );
}

#[test]
fn a_servers_stock_value_beside_automatic_updates_that_were_off_comes_back() {
    let stock_off = sorted(&[("AUOptions", 3), ("NoAutoUpdate", 1)]);
    let policies = Policies::new();
    policies.set(AU, &[("NoAutoUpdate", 1), ("AUOptions", 3)]);

    policies.take_over();
    policies.take_over();
    assert_eq!(
        policies.read(AU),
        sorted(&[
            ("AUOptions", 3),
            ("NoAutoUpdate", 0),
            ("OpenFrameAutoUpdate", 4)
        ])
    );
    assert!(policies.taken_over());
    assert!(policies.give_back());
    assert_eq!(policies.read(AU), stock_off);

    let cut_short = Policies::new();
    cut_short.set(
        AU,
        &[
            ("OpenFrameAutoUpdate", 4),
            ("NoAutoUpdate", 1),
            ("AUOptions", 3),
        ],
    );
    assert!(cut_short.give_back());
    assert_eq!(cut_short.read(AU), stock_off);
}

#[test]
fn automatic_updates_turned_off_after_a_take_over_are_taken_over_again_and_left_off() {
    let nothing: &[(&str, u32)] = &[];
    let off: &[(&str, u64)] = &[("NoAutoUpdate", 1)];
    let stock_off: &[(&str, u64)] = &[("AUOptions", 3), ("NoAutoUpdate", 1)];
    for (before, given_back) in [
        (nothing, off),
        (&[("NoAutoUpdate", 1)], off),
        (&[("AUOptions", 3)], stock_off),
        (&[("NoAutoUpdate", 1), ("AUOptions", 3)], stock_off),
    ] {
        let policies = Policies::new();
        policies.set(AU, before);
        policies.take_over();
        policies.set(AU, &[("NoAutoUpdate", 1)]);
        assert!(!policies.taken_over(), "{before:?}");

        policies.take_over();
        assert!(policies.taken_over(), "{before:?}");

        assert!(policies.give_back());
        assert_eq!(policies.read(AU), sorted(given_back), "{before:?}");
    }
}

#[test]
fn automatic_updates_no_longer_turned_off_by_anyone_are_not_off_after_giving_back() {
    let off: &[(&str, u32)] = &[("NoAutoUpdate", 1)];
    let stock_off: &[(&str, u32)] = &[("NoAutoUpdate", 1), ("AUOptions", 3)];
    for (before, given_back) in [(off, None), (stock_off, sorted(&[("AUOptions", 3)]))] {
        let policies = Policies::new();
        policies.set(AU, before);
        policies.take_over();
        let key = policies
            .root
            .open_subkey_with_flags(AU, KEY_READ | KEY_WRITE)
            .unwrap();
        key.delete_value("NoAutoUpdate").unwrap();

        policies.take_over();
        assert!(policies.taken_over());

        assert!(policies.give_back());
        assert_eq!(policies.read(AU), given_back, "{before:?}");
    }
}

#[test]
fn a_value_someone_changed_stays_and_ours_go() {
    let policies = Policies::new();
    policies.take_over();
    policies.set(AU, &[("AUOptions", 4)]);
    assert!(!policies.taken_over());

    assert!(policies.give_back());

    assert_eq!(policies.read(AU), sorted(&[("AUOptions", 4)]));
}

#[test]
fn next_to_a_foreign_value_ours_go_and_the_foreign_one_stays() {
    let policies = Policies::new();
    policies.take_over();
    policies.set(AU, &[("ScheduledInstallDay", 0)]);

    assert!(policies.give_back());

    assert_eq!(policies.read(AU), sorted(&[("ScheduledInstallDay", 0)]));
}

#[test]
fn a_value_that_manages_nothing_stays_through_a_take_over() {
    let kept = ("NoAutoRebootWithLoggedOnUsers", 1);
    for (before, given_back) in [
        (vec![kept], sorted(&[("NoAutoRebootWithLoggedOnUsers", 1)])),
        (
            vec![kept, ("NoAutoUpdate", 1), ("AUOptions", 2)],
            sorted(&[("NoAutoRebootWithLoggedOnUsers", 1), ("NoAutoUpdate", 1)]),
        ),
        (
            vec![kept, ("AUOptions", 3)],
            sorted(&[("NoAutoRebootWithLoggedOnUsers", 1), ("AUOptions", 3)]),
        ),
        (
            vec![kept, ("NoAutoUpdate", 1), ("AUOptions", 3)],
            sorted(&[
                ("NoAutoRebootWithLoggedOnUsers", 1),
                ("NoAutoUpdate", 1),
                ("AUOptions", 3),
            ]),
        ),
    ] {
        let policies = Policies::new();
        policies.set(AU, &before);

        policies.take_over();
        assert!(policies.taken_over(), "{before:?}");

        assert!(policies.give_back());
        assert_eq!(policies.read(AU), given_back, "{before:?}");
    }
}

#[test]
fn without_the_mark_nothing_is_ours_and_nothing_is_touched() {
    let policies = Policies::new();
    policies.set(AU, &[("AUOptions", 3), ("NoAutoUpdate", 0)]);

    assert!(!policies.give_back());

    assert_eq!(
        policies.read(AU),
        sorted(&[("AUOptions", 3), ("NoAutoUpdate", 0)])
    );
}

#[test]
fn a_parent_key_with_other_values_stays() {
    let policies = Policies::new();
    policies.set(WU, &[("ElevateNonAdmins", 1)]);
    policies.take_over();

    assert!(policies.give_back());

    assert_eq!(policies.read(AU), None);
    assert_eq!(policies.read(WU), sorted(&[("ElevateNonAdmins", 1)]));
}

#[test]
fn nothing_to_give_back_without_a_policy() {
    let policies = Policies::new();

    assert!(!policies.give_back());
    assert!(!policies.taken_over());
}

#[test]
fn a_take_over_cut_short_is_not_one() {
    let policies = Policies::new();
    policies.set(AU, &[(AUTO_UPDATE_MARK, MARK_OVER_NOTHING)]);

    assert!(!policies.taken_over());
    policies.take_over();
    assert!(policies.taken_over());
}
