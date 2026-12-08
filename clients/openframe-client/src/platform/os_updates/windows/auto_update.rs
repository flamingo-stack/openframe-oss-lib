use std::io;

use tracing::warn;
use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_READ, KEY_WRITE};
use winreg::RegKey;

use super::machine;
use super::model::{
    ours_au, stock_server_au, RegValues, MARK_OVER_STOCK, OUR_AU_VALUES, STOCK_SERVER_AU,
};

pub(super) const AU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU";
/// `take_over` creates it when missing; an empty one is removed with the AU key.
const WU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate";

/// Windows stops downloading and installing updates by itself; it keeps scanning and notifying.
/// The caller checks first that the device is manageable. Idempotent. Over Windows Server's stock
/// policy the mark says so, and giving back leaves the stock value.
pub fn take_over() -> io::Result<()> {
    take_over_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY)
}

/// Removes what `take_over` wrote, as long as it is still ours, the mark last; Windows Server's
/// stock value stays. Next to a value someone else wrote only the mark goes: that policy may use
/// the same data. `Ok(false)` when there was nothing of ours.
pub fn give_back() -> io::Result<bool> {
    give_back_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY, WU_POLICY)
}

/// The AU policy holds the agent's mark and only its own values.
pub fn taken_over() -> io::Result<bool> {
    taken_over_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY)
}

fn take_over_in(root: &RegKey, au: &'static str) -> io::Result<()> {
    let (key, _) = root.create_subkey(au)?;
    let [(mark, mark_data), ours @ ..] = OUR_AU_VALUES;
    let over_stock = match key.get_value::<u32, _>(mark) {
        Ok(data) => data == MARK_OVER_STOCK,
        Err(_) => stock_server_au(&values(&key, au)?),
    };
    key.set_value(
        mark,
        &if over_stock {
            MARK_OVER_STOCK
        } else {
            mark_data
        },
    )?;
    for (name, data) in ours {
        key.set_value(name, &data)?;
    }
    Ok(())
}

fn give_back_in(root: &RegKey, au: &'static str, wu: &'static str) -> io::Result<bool> {
    let key = match root.open_subkey_with_flags(au, KEY_READ | KEY_WRITE) {
        Ok(key) => key,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(false),
        Err(error) => return Err(error),
    };
    let [(mark, mark_data), ours @ ..] = OUR_AU_VALUES;
    let over_stock = match key.get_value::<u32, _>(mark).ok() {
        Some(MARK_OVER_STOCK) => true,
        Some(data) if data == mark_data => false,
        _ => return Ok(false),
    };
    if ours_au(&values(&key, au)?) {
        for (name, data) in ours.iter().rev() {
            if over_stock && (*name, *data) == STOCK_SERVER_AU {
                continue;
            }
            if key.get_value::<u32, _>(name).ok() == Some(*data) {
                key.delete_value(name)?;
            }
        }
    } else {
        warn!("Someone else's Windows Update policy sits next to ours; only the agent's mark is removed");
    }
    key.delete_value(mark)?;
    drop(key);
    for path in [au, wu] {
        let empty = root
            .open_subkey(path)
            .map(|key| key.enum_values().next().is_none() && key.enum_keys().next().is_none())?;
        if !empty {
            break;
        }
        root.delete_subkey(path)?;
    }
    Ok(true)
}

fn taken_over_in(root: &RegKey, au: &'static str) -> io::Result<bool> {
    match root.open_subkey(au) {
        Ok(key) => Ok(ours_au(&values(&key, au)?)),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(false),
        Err(error) => Err(error),
    }
}

fn values(key: &RegKey, path: &'static str) -> io::Result<RegValues> {
    machine::key_values(key, path).map_err(|error| io::Error::other(format!("{error:?}")))
}

#[cfg(test)]
#[path = "auto_update_tests.rs"]
mod tests;
