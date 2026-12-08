use std::io;

use winreg::enums::{HKEY_LOCAL_MACHINE, KEY_READ, KEY_WRITE};
use winreg::RegKey;

use super::machine;
use super::model::{ours_au, stock_server_au, MARK_OVER_STOCK, OUR_AU_VALUES, STOCK_SERVER_AU};

pub(super) const AU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU";
/// `take_over` creates it when missing; an empty one is removed with the AU key.
const WU_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate";

/// Windows stops downloading and installing updates by itself; it keeps scanning and notifying.
/// The caller checks first that the device is manageable. Idempotent. Over Windows Server's stock
/// policy the mark says so, and giving back leaves the stock value.
pub fn take_over() -> io::Result<()> {
    let (key, _) = RegKey::predef(HKEY_LOCAL_MACHINE).create_subkey(AU_POLICY)?;
    let [(mark, mark_data), ours @ ..] = OUR_AU_VALUES;
    let over_stock = match key.get_value::<u32, _>(mark) {
        Ok(data) => data == MARK_OVER_STOCK,
        Err(_) => machine::values(AU_POLICY)
            .map_err(|error| io::Error::other(format!("{error:?}")))?
            .as_ref()
            .is_some_and(stock_server_au),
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

/// Removes what `take_over` wrote, as long as it is still ours, the mark last; Windows Server's
/// stock value stays. `Ok(false)` when there was nothing of ours.
pub fn give_back() -> io::Result<bool> {
    let hklm = RegKey::predef(HKEY_LOCAL_MACHINE);
    let key = match hklm.open_subkey_with_flags(AU_POLICY, KEY_READ | KEY_WRITE) {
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
    for (name, data) in ours.iter().rev() {
        if over_stock && (*name, *data) == STOCK_SERVER_AU {
            continue;
        }
        if key.get_value::<u32, _>(name).ok() == Some(*data) {
            key.delete_value(name)?;
        }
    }
    key.delete_value(mark)?;
    drop(key);
    for path in [AU_POLICY, WU_POLICY] {
        let empty = hklm
            .open_subkey(path)
            .map(|key| key.enum_values().next().is_none() && key.enum_keys().next().is_none())?;
        if !empty {
            break;
        }
        hklm.delete_subkey(path)?;
    }
    Ok(true)
}

/// The AU policy holds the agent's mark and only its own values.
pub fn taken_over() -> io::Result<bool> {
    match machine::values(AU_POLICY) {
        Ok(values) => Ok(values.as_ref().is_some_and(ours_au)),
        Err(error) => Err(io::Error::other(format!("{error:?}"))),
    }
}
