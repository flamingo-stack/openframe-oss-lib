use super::*;
use crate::platform::os_updates::windows::fixtures::{at, manageable, unreadable, values};
use crate::platform::os_updates::windows::DefenderFacts;

/// Windows' automatic updates taken over, Defender active, definitions three days old.
pub(crate) fn stale() -> WindowsInventory {
    let mut inventory = manageable();
    inventory.read_at = at("2026-12-03T12:00:00Z");
    inventory.management.wu_au_policy = values(&[
        ("OpenFrameAutoUpdate", 1),
        ("NoAutoUpdate", 0),
        ("AUOptions", 3),
    ]);
    inventory.defender = Ok(Some(DefenderFacts {
        signature_version: Some("1.437.1.0".into()),
        engine_version: Some("1.1.25070.4".into()),
        signatures_updated_at: None,
        signatures_published_at: Some(at("2026-11-30T12:00:00Z")),
        passive_mode: Some(0),
        service_start: Some(2),
        realtime_monitoring_disabled: None,
    }));
    inventory
}

fn defender(inventory: &mut WindowsInventory) -> &mut DefenderFacts {
    inventory
        .defender
        .as_mut()
        .unwrap()
        .as_mut()
        .expect("Defender facts")
}

#[test]
fn definitions_older_than_two_days_under_our_takeover_are_stale() {
    assert!(definitions_stale(&stale()));
}

#[test]
fn a_value_that_manages_nothing_beside_our_takeover_does_not_hide_it() {
    let mut inventory = stale();
    inventory.management.wu_au_policy = values(&[
        ("OpenFrameAutoUpdate", 1),
        ("NoAutoUpdate", 0),
        ("AUOptions", 3),
        ("NoAutoRebootWithLoggedOnUsers", 1),
    ]);
    assert!(definitions_stale(&inventory));
}

#[test]
fn definitions_are_stale_only_past_two_days() {
    let mut inventory = stale();
    defender(&mut inventory).signatures_published_at = Some(at("2026-12-01T12:00:00Z"));
    assert!(!definitions_stale(&inventory), "exactly two days");

    defender(&mut inventory).signatures_published_at = Some(at("2026-12-01T11:59:59Z"));
    assert!(definitions_stale(&inventory), "a second past two days");
}

#[test]
fn old_definitions_are_left_alone_when_they_are_not_ours_to_fix() {
    type Change = fn(&mut WindowsInventory);
    let cases: [(&str, Change); 10] = [
        ("Windows' own automatic updates", |inventory| {
            inventory.management.wu_au_policy = Ok(None)
        }),
        ("a foreign AU policy", |inventory| {
            inventory.management.wu_au_policy = values(&[("AUOptions", 3)])
        }),
        ("an unreadable AU policy", |inventory| {
            inventory.management.wu_au_policy = unreadable()
        }),
        ("no Defender", |inventory| inventory.defender = Ok(None)),
        ("unreadable Defender", |inventory| {
            inventory.defender = unreadable()
        }),
        ("Defender in passive mode", |inventory| {
            defender(inventory).passive_mode = Some(1)
        }),
        ("Defender's service disabled", |inventory| {
            defender(inventory).service_start = Some(4)
        }),
        (
            "another antivirus took over: Defender's real-time protection off",
            |inventory| defender(inventory).realtime_monitoring_disabled = Some(1),
        ),
        ("Defender's service removed, its keys left", |inventory| {
            defender(inventory).service_start = None
        }),
        ("no definitions date", |inventory| {
            defender(inventory).signatures_published_at = None
        }),
    ];
    for (case, change) in cases {
        let mut inventory = stale();
        change(&mut inventory);
        assert!(!definitions_stale(&inventory), "{case}");
    }
}
