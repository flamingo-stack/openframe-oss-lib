#[cfg(target_os = "macos")]
use anyhow::{Context, Result};
#[cfg(target_os = "macos")]
use std::process::Command;

#[cfg(target_os = "macos")]
use crate::platform::user_session::get_console_user;

#[cfg(target_os = "macos")]
pub fn write<'a>(
    bundle_id: &str,
    prefs: impl IntoIterator<Item = (&'a str, &'a str)>,
) -> Result<()> {
    let user = get_console_user().context("No console user found")?;
    let prefs: Vec<_> = prefs.into_iter().collect();

    if prefs.is_empty() {
        return Ok(());
    }

    for (key, value) in &prefs {
        let status = Command::new("launchctl")
            .args([
                "asuser",
                &user.uid.to_string(),
                "sudo",
                "-u",
                &user.username,
                "defaults",
                "write",
                bundle_id,
                key,
                value,
            ])
            .status()
            .with_context(|| format!("Failed to write preference '{}'", key))?;

        if status.success() {
            continue;
        }

        let fallback = Command::new("sudo")
            .args([
                "-u",
                &user.username,
                "defaults",
                "write",
                bundle_id,
                key,
                value,
            ])
            .status()
            .with_context(|| format!("Failed to write preference '{}'", key))?;

        if !fallback.success() {
            anyhow::bail!("defaults write failed for '{}': {}", key, fallback);
        }
    }

    Ok(())
}

/// Deletes `key` from `bundle_id` in every user's defaults, the way `write` reaches the console user.
#[cfg(target_os = "macos")]
pub fn delete_for_all_users(bundle_id: &str, key: &str) {
    use std::os::unix::fs::MetadataExt;

    for home in crate::platform::user_session::user_homes() {
        let (Some(user), Ok(meta)) = (
            home.file_name().and_then(|name| name.to_str()),
            std::fs::metadata(&home),
        ) else {
            continue;
        };
        let defaults = ["-u", user, "defaults", "delete", bundle_id, key];
        // `defaults` also exits 1 for a key that is not there, so only a failure to run is reported.
        let deleted = Command::new("launchctl")
            .args(["asuser", &meta.uid().to_string(), "sudo"])
            .args(defaults)
            .status()
            .and_then(|status| {
                if status.success() {
                    Ok(status)
                } else {
                    Command::new("sudo").args(defaults).status()
                }
            });
        if let Err(e) = deleted {
            tracing::warn!("Cannot delete preference '{}' for {}: {}", key, user, e);
        }
    }
}

#[cfg(not(target_os = "macos"))]
pub fn write<'a>(
    _bundle_id: &str,
    _prefs: impl IntoIterator<Item = (&'a str, &'a str)>,
) -> anyhow::Result<()> {
    Ok(())
}

/// Converts CLI-style args to key-value pairs.
/// `["--serverUrl", "https://...", "--devMode"]` -> `[("serverUrl", "https://..."), ("devMode", "1")]`
pub fn args_to_pairs(args: &[String]) -> Vec<(&str, &str)> {
    let mut result = Vec::new();
    let mut i = 0;

    while i < args.len() {
        if let Some(key) = args[i].strip_prefix("--") {
            match args.get(i + 1).filter(|v| !v.starts_with("--")) {
                Some(value) => {
                    result.push((key, value.as_str()));
                    i += 2;
                }
                None => {
                    result.push((key, "1"));
                    i += 1;
                }
            }
        } else {
            i += 1;
        }
    }

    result
}
