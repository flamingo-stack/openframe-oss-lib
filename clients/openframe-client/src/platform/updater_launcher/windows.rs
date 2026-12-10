use anyhow::{Context, Result};
use std::path::PathBuf;
use std::process::Stdio;
use tokio::io::AsyncWriteExt;
use tokio::process::{Child, ChildStdin, Command};
use tracing::{info, warn};

use super::{EarlyExit, LaunchedUpdater, UpdaterParams};
use crate::config::update_config::BOOT_MARKER_WAIT_SECS;
use crate::platform::get_powershell_path;
use crate::platform::update_scripts::UPDATE_SCRIPT_WINDOWS;

/// Launch PowerShell updater script on Windows with the already-extracted binary
/// Uses CREATE_NO_WINDOW flag to run detached from console
pub async fn launch_updater(params: UpdaterParams) -> Result<LaunchedUpdater> {
    info!("Launching Windows PowerShell updater");

    let ps_path = get_powershell_path();
    info!("Using PowerShell: {}", ps_path);

    // Catches parse errors and anything printed before Start-Transcript; pruned with the transcripts.
    let output_path = params.transcript_path.with_extension("out.log");
    let stdout =
        std::fs::File::create(&output_path).context("Failed to create updater output file")?;
    let stderr = stdout
        .try_clone()
        .context("Failed to clone updater output handle")?;

    let mut command = Command::new(&ps_path);
    command.stdin(Stdio::piped()).stdout(stdout).stderr(stderr);
    command
        .arg("-ExecutionPolicy")
        .arg("Bypass")
        .arg("-NoProfile")
        .arg("-NonInteractive")
        .arg("-Command")
        .arg(script_invocation(&params))
        .creation_flags(0x08000000); // CREATE_NO_WINDOW
    let mut child = command
        .spawn()
        .context("Failed to spawn PowerShell updater")?;

    info!(
        "PowerShell updater launched (PID: {})",
        child.id().unwrap_or_default()
    );

    let script_input = child.stdin.take().expect("stdin is piped");
    // No deadline: a cold PowerShell start can take longer than any fixed watch window.
    let exit_watch = tokio::spawn(watch_exit(child, script_input, output_path));

    Ok(LaunchedUpdater {
        exit_watch: Some(exit_watch),
    })
}

/// Runs the script read from stdin with the updater's named parameters, each a single-quoted literal.
fn script_invocation(params: &UpdaterParams) -> String {
    let arguments = [
        ("NewExePath", params.binary_path.display().to_string()),
        ("ServiceName", params.service_name.clone()),
        ("TargetExe", params.target_exe.display().to_string()),
        ("UpdateStatePath", params.update_state_path.clone()),
        ("TargetVersion", params.target_version.clone()),
        (
            "BootMarkerPath",
            params.boot_marker_path.display().to_string(),
        ),
        ("LkgPath", params.lkg_path.display().to_string()),
        (
            "TranscriptPath",
            params.transcript_path.display().to_string(),
        ),
        ("BootMarkerWaitSecs", BOOT_MARKER_WAIT_SECS.to_string()),
    ];
    let mut invocation = String::from("& ([scriptblock]::Create([Console]::In.ReadToEnd()))");
    for (name, value) in arguments {
        invocation.push_str(&format!(" -{} '{}'", name, value.replace('\'', "''")));
    }
    if params.rollback_only {
        invocation.push_str(" -RollbackOnly");
    }
    invocation
}

/// Resolves only if the updater exits while this process is still alive, i.e. before it stopped the service.
async fn watch_exit(
    mut child: Child,
    mut script_input: ChildStdin,
    output_path: PathBuf,
) -> Option<EarlyExit> {
    if let Err(e) = script_input
        .write_all(UPDATE_SCRIPT_WINDOWS.as_bytes())
        .await
    {
        warn!("Failed to pass the updater script to PowerShell: {:#}", e);
    }
    drop(script_input);

    let status = match child.wait().await {
        Ok(status) => status,
        Err(e) => {
            warn!("Lost track of the PowerShell updater process: {:#}", e);
            return None;
        }
    };
    let data = tokio::fs::read(&output_path).await.unwrap_or_default();
    let tail = String::from_utf8_lossy(&data[data.len().saturating_sub(2048)..]);
    warn!(
        "PowerShell updater exited with {} while this process is still alive; output: {}",
        status,
        tail.trim()
    );
    Some(EarlyExit {
        status,
        output: tail.split_whitespace().collect::<Vec<_>>().join(" "),
    })
}

#[cfg(test)]
#[path = "windows_tests.rs"]
mod tests;
