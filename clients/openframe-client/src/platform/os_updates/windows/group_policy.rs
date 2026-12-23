use std::fs;
use std::io;
use std::path::{Path, PathBuf};

use super::machine;
use super::model::{ReadError, Reading};

const UPDATE_POLICY_KEY: &str = r"\policies\microsoft\windows\windowsupdate";
/// The policies of administrative templates in force on this machine.
const APPLIED_TEMPLATES: &str = "ntuser.pol";
/// Holds a history of the Preferences in force, which write the registry past `ntuser.pol`: the
/// machine's in `History`, each user's in `Users\{SID}\History`.
const GROUP_POLICY: &str = r"Microsoft\Group Policy";
const HISTORY: &str = "History";
const REGISTRY_PREFERENCES: &str = r"Preferences\Registry\Registry.xml";

/// The device is in a domain and a group policy in force there sets Windows Update. What a tool or
/// a policy gone since left in the registry has no such record.
pub(super) fn domain_sets_updates() -> Reading<bool> {
    if !machine::domain_joined()? {
        return Ok(false);
    }
    let program_data = std::env::var_os("ProgramData")
        .map_or_else(|| PathBuf::from(r"C:\ProgramData"), PathBuf::from);
    sets_updates_in(&program_data).map_err(|error| ReadError::io("group policy records", error))
}

fn sets_updates_in(program_data: &Path) -> io::Result<bool> {
    let mut records = vec![program_data.join(APPLIED_TEMPLATES)];
    let group_policy = program_data.join(GROUP_POLICY);
    let mut owners = folders(&group_policy.join("Users"))?;
    owners.push(group_policy);
    for owner in owners {
        for policy in folders(&owner.join(HISTORY))? {
            for target in folders(&policy)? {
                records.push(target.join(REGISTRY_PREFERENCES));
            }
        }
    }
    for record in records {
        match fs::read(&record) {
            Ok(content) if names_update_policy(&content) => return Ok(true),
            Ok(_) => {}
            Err(error) if error.kind() == io::ErrorKind::NotFound => {}
            Err(error) => return Err(error),
        }
    }
    Ok(false)
}

/// None where `path` is not there.
fn folders(path: &Path) -> io::Result<Vec<PathBuf>> {
    let entries = match fs::read_dir(path) {
        Ok(entries) => entries,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(error) => return Err(error),
    };
    let mut folders = Vec::new();
    for entry in entries {
        let entry = entry?;
        if entry.file_type()?.is_dir() {
            folders.push(entry.path());
        }
    }
    Ok(folders)
}

/// `ntuser.pol` is UTF-16, the Preferences are UTF-8.
fn names_update_policy(content: &[u8]) -> bool {
    let content = content.to_ascii_lowercase();
    let utf16: Vec<u8> = UPDATE_POLICY_KEY
        .encode_utf16()
        .flat_map(u16::to_le_bytes)
        .collect();
    [UPDATE_POLICY_KEY.as_bytes(), &utf16]
        .iter()
        .any(|key| content.windows(key.len()).any(|part| part == *key))
}

#[cfg(test)]
#[path = "group_policy_tests.rs"]
mod tests;
