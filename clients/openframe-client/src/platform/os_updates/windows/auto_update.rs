use std::io;

use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_READ, KEY_WRITE};
use winreg::RegKey;

use super::machine;
use super::model::{
    auto_update_off, ours_au, stock_server_au, RegValues, AUTO_UPDATE_OFF, MARK_OVER_OFF,
    MARK_OVER_STOCK, OUR_AU_VALUES, STOCK_SERVER_AU,
};

pub(super) const AU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU";
/// `take_over` creates it when missing; an empty one is removed with the AU key.
const WU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate";

/// Windows stops installing updates by itself; it keeps scanning and downloading.
/// The caller checks first that the device is manageable. Idempotent. Over Windows Server's stock
/// policy, or over automatic updates someone turned off, the mark says so for giving back.
pub fn take_over() -> io::Result<()> {
    take_over_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY)
}

/// Removes what `take_over` wrote, each value whose data is still ours, the mark last; values
/// someone else wrote and Windows Server's stock value stay, and automatic updates that were off
/// are off again. `Ok(false)` when there was nothing of ours.
pub fn give_back() -> io::Result<bool> {
    give_back_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY, WU_POLICY)
}

/// The AU policy holds the agent's mark and all of its own values, and no others.
pub fn taken_over() -> io::Result<bool> {
    taken_over_in(&RegKey::predef(HKEY_LOCAL_MACHINE), AU_POLICY)
}

fn take_over_in(root: &RegKey, au: &'static str) -> io::Result<()> {
    let (key, _) = root.create_subkey(au)?;
    let [(mark, mark_data), ours @ ..] = OUR_AU_VALUES;
    let mark_data = match key.get_value::<u32, _>(mark) {
        Ok(data @ (MARK_OVER_STOCK | MARK_OVER_OFF)) => data,
        Ok(_) => mark_data,
        Err(_) => match values(&key, au)? {
            found if stock_server_au(&found) => MARK_OVER_STOCK,
            found if auto_update_off(&found) => {
                if found.len() > 1 {
                    key.delete_value("AUOptions")?;
                }
                MARK_OVER_OFF
            }
            _ => mark_data,
        },
    };
    key.set_value(mark, &mark_data)?;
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
    let over = match key.get_value::<u32, _>(mark).ok() {
        Some(data) if [mark_data, MARK_OVER_STOCK, MARK_OVER_OFF].contains(&data) => data,
        _ => return Ok(false),
    };
    let (off_name, off_data) = AUTO_UPDATE_OFF;
    for (name, data) in ours.iter().rev() {
        if key.get_value::<u32, _>(name).ok() != Some(*data) {
            continue;
        }
        match over {
            MARK_OVER_STOCK if (*name, *data) == STOCK_SERVER_AU => {}
            MARK_OVER_OFF if *name == off_name => key.set_value(name, &off_data)?,
            _ => key.delete_value(name)?,
        }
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
        Ok(key) => Ok(ours_au(&values(&key, au)?)
            && OUR_AU_VALUES[1..]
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
