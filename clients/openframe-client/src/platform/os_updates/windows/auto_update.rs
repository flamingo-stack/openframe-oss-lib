use std::io;

use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_READ, KEY_WRITE};
use winreg::RegKey;

use super::machine;
use super::model::{
    auto_update_off, ours_au, stock_server_au, stock_server_au_off, RegValues, AUTO_UPDATE_MARK,
    AUTO_UPDATE_OFF, MARKS, MARK_OVER_NOTHING, MARK_OVER_OFF, MARK_OVER_STOCK, MARK_OVER_STOCK_OFF,
    OUR_AU_VALUES, STOCK_SERVER_AU,
};

pub(super) const AU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU";
/// `take_over` creates it when missing; an empty one is removed with the AU key.
const WU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate";

/// Windows stops installing updates by itself; it keeps scanning and downloading.
/// The caller checks first that the device is manageable. Idempotent. Over Windows Server's stock
/// policy, or over automatic updates someone turned off, the mark says so for giving back.
/// Returns the mark.
pub fn take_over() -> io::Result<u32> {
    take_over_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY)
}

/// Removes what `take_over` wrote, each value whose data is still ours, the mark last; values
/// someone else wrote and Windows Server's stock value stay, and automatic updates that were off
/// are off again unless someone set the policy since. `Ok(false)` when there was nothing of ours.
pub fn give_back() -> io::Result<bool> {
    give_back_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY, WU_POLICY)
}

/// The AU policy holds the agent's mark and all of its own values, and nothing else that manages.
pub fn taken_over() -> io::Result<bool> {
    taken_over_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY)
}

fn take_over_in(root: &RegKey, au: &'static str) -> io::Result<u32> {
    let (key, _) = root.create_subkey(au)?;
    let found = values(&key, au)?;
    let off = auto_update_off(&found);
    let absent = key.get_raw_value(AUTO_UPDATE_OFF.0).is_err();
    let mark = match key.get_value::<u32, _>(AUTO_UPDATE_MARK) {
        // Turned off since the agent took over: giving back leaves them off.
        Ok(MARK_OVER_NOTHING) if off => MARK_OVER_OFF,
        Ok(MARK_OVER_STOCK) if off => MARK_OVER_STOCK_OFF,
        // Whoever had turned them off took that back; no write of ours cut short leaves this.
        Ok(MARK_OVER_OFF) if absent => MARK_OVER_NOTHING,
        Ok(MARK_OVER_STOCK_OFF) if absent => MARK_OVER_STOCK,
        Ok(data) if MARKS.contains(&data) => data,
        Ok(_) => MARK_OVER_NOTHING,
        Err(_) if stock_server_au(&found) => MARK_OVER_STOCK,
        Err(_) if stock_server_au_off(&found) => MARK_OVER_STOCK_OFF,
        Err(_) if off => MARK_OVER_OFF,
        Err(_) => MARK_OVER_NOTHING,
    };
    key.set_value(AUTO_UPDATE_MARK, &mark)?;
    for (name, data) in OUR_AU_VALUES {
        key.set_value(name, &data)?;
    }
    Ok(mark)
}

fn give_back_in(root: &RegKey, au: &'static str, wu: &'static str) -> io::Result<bool> {
    let key = match root.open_subkey_with_flags(au, KEY_READ | KEY_WRITE) {
        Ok(key) => key,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(false),
        Err(error) => return Err(error),
    };
    let mark = match key.get_value::<u32, _>(AUTO_UPDATE_MARK).ok() {
        Some(data) if MARKS.contains(&data) => data,
        _ => return Ok(false),
    };
    let untouched = ours_au(&values(&key, au)?);
    let (off_name, off_data) = AUTO_UPDATE_OFF;
    for (name, data) in OUR_AU_VALUES.iter().rev() {
        if key.get_value::<u32, _>(name).ok() != Some(*data) {
            continue;
        }
        match mark {
            MARK_OVER_STOCK | MARK_OVER_STOCK_OFF if (*name, *data) == STOCK_SERVER_AU => {}
            MARK_OVER_OFF | MARK_OVER_STOCK_OFF if *name == off_name => {
                if untouched {
                    key.set_value(name, &off_data)?;
                }
            }
            _ => key.delete_value(name)?,
        }
    }
    key.delete_value(AUTO_UPDATE_MARK)?;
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
        Ok(key) => Ok(ours_au(&values(&key, au)?)
            && OUR_AU_VALUES
                .iter()
                .all(|(name, data)| key.get_value::<u32, _>(name).ok() == Some(*data))),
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
