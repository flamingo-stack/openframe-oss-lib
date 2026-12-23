use super::binary_writer::set_executable_permissions;
use super::process_command::tokio_command;
use crate::utils::version_comparator;
use anyhow::{bail, Result};
use semver::Version;
use std::path::Path;
use std::process::Stdio;
use std::time::Duration;
use tokio::time::timeout;
use tracing::warn;

/// The version in [`version_output`]; None also when that is no client version.
pub async fn reported_version(binary: &Path, limit: Duration) -> Result<Option<Version>> {
    let Some(output) = version_output(binary, limit).await? else {
        return Ok(None);
    };
    let version = parse_reported_version(&output);
    if version.is_none() {
        warn!(
            "{} --version printed no client version: {:?}",
            binary.display(),
            output.trim()
        );
    }
    Ok(version)
}

/// Runs `<binary> --version`; an error when it crashes or fails, None when it cannot start or hangs past `limit`.
pub(crate) async fn version_output(binary: &Path, limit: Duration) -> Result<Option<String>> {
    if let Err(e) = set_executable_permissions(binary).await {
        warn!("{} cannot be made executable: {:#}", binary.display(), e);
        return Ok(None);
    }

    // a scan still holding the freshly written exe would make the start fail
    #[cfg(windows)]
    super::binary_writer::wait_until_executable_unlocked(
        binary,
        Duration::from_secs(crate::config::service_stop::EXEC_UNLOCK_WAIT_SECS),
    )
    .await;

    let mut cmd = tokio_command(binary);
    cmd.arg("--version").stdin(Stdio::null()).kill_on_drop(true);

    let output = match timeout(limit, cmd.output()).await {
        Ok(Ok(output)) => output,
        Ok(Err(e)) => {
            warn!("Failed to run {} --version: {}", binary.display(), e);
            return Ok(None);
        }
        Err(_) => {
            warn!(
                "{} did not answer --version within {:?}",
                binary.display(),
                limit
            );
            return Ok(None);
        }
    };

    let stdout = String::from_utf8_lossy(&output.stdout);
    if !output.status.success() {
        bail!(
            "{} --version failed with {}: stdout {:?}, stderr {:?}",
            binary.display(),
            output.status,
            stdout.trim(),
            String::from_utf8_lossy(&output.stderr).trim()
        );
    }
    Ok(Some(stdout.into_owned()))
}

/// Reads the `openframe-client <version>` line clap prints for `--version`.
fn parse_reported_version(output: &str) -> Option<Version> {
    let line = output.lines().map(str::trim).find(|l| !l.is_empty())?;
    let (name, version) = line.split_once(char::is_whitespace)?;
    // lib builds before the explicit name printed `openframe-agent-lib 0.1.0`, which is no client version
    if name != "openframe-client" {
        return None;
    }
    version_comparator::parse_version(version.trim())
}

#[cfg(test)]
#[path = "binary_version_tests.rs"]
mod tests;
