use chrono::TimeDelta;

use crate::platform::os_updates::windows::{ours_au, WindowsInventory};

/// Microsoft publishes definitions several times a day: two days without one means Defender
/// stopped getting them.
pub const STALE_AFTER: TimeDelta = TimeDelta::days(2);

/// Windows' automatic updates are the agent's, Defender is the active antivirus (not passive,
/// its service on, its real-time protection on) and its definitions are older than
/// `STALE_AFTER`: the agent took over what used to bring them.
pub fn definitions_stale(inventory: &WindowsInventory) -> bool {
    let taken_over =
        matches!(&inventory.management.wu_au_policy, Ok(Some(values)) if ours_au(values));
    let Ok(Some(defender)) = &inventory.defender else {
        return false;
    };
    let active = defender.passive_mode != Some(1)
        && defender.service_start.is_some_and(|start| start != 4)
        && defender.realtime_monitoring_disabled != Some(1);
    taken_over
        && active
        && defender
            .signatures_published_at
            .is_some_and(|published| inventory.read_at - published > STALE_AFTER)
}

#[cfg(test)]
#[path = "defender_tests.rs"]
pub(super) mod tests;
