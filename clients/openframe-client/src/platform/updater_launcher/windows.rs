use anyhow::{bail, Context, Result};
use std::future::Future;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use tokio::io::AsyncWriteExt;
use tokio::process::Child;
use tokio::sync::oneshot;
use tokio::time::{timeout, Duration};
use tracing::{info, warn};

use super::{EarlyExit, EarlyExitCause, ExitWatch, LaunchedUpdater, UpdaterParams};
use crate::config::update_config::{
    BOOT_MARKER_WAIT_SECS, UPDATER_SCRIPT_HANDOVER_TIMEOUT_SECS, UPDATER_SERVICE_STOP_TIMEOUT_SECS,
};
use crate::platform::process_command::tokio_command;
use crate::platform::update_scripts::UPDATE_SCRIPT_WINDOWS;
use crate::platform::windows_cleanup::{stop_scripts, StoppedScripts};
use crate::platform::{get_powershell_path, run_script_from_stdin};

const EARLY_EXIT_OUTPUT_CHARS: usize = 1000;

/// Stops a running client update of `target_exe`; true when there was one.
pub(crate) async fn stop_updater(target_exe: &Path) -> Result<bool> {
    let target_exe = target_exe.display().to_string().to_lowercase();
    match stop_scripts(move |command| {
        command.contains("-targetexe") && command.contains(&target_exe)
    })
    .await
    {
        StoppedScripts::None => Ok(false),
        StoppedScripts::All => Ok(true),
        StoppedScripts::StillRunning => {
            bail!("A client update is running and could not be stopped")
        }
    }
}

/// Launch PowerShell updater script on Windows with the already-extracted binary
/// Uses CREATE_NO_WINDOW flag to run detached from console
pub async fn launch_updater(params: UpdaterParams) -> Result<LaunchedUpdater> {
    let (child, output_path) = start(&params, script_invocation(&params)).await?;
    Ok(watch(
        child,
        output_path,
        params.stop_claim_path,
        Duration::from_secs(UPDATER_SERVICE_STOP_TIMEOUT_SECS),
    ))
}

async fn start(params: &UpdaterParams, invocation: String) -> Result<(Child, PathBuf)> {
    info!("Launching Windows PowerShell updater");

    let ps_path = get_powershell_path();
    info!("Using PowerShell: {}", ps_path);

    if let Some(claim_dir) = params.stop_claim_path.parent() {
        std::fs::create_dir_all(claim_dir).context("Failed to create the stop claim folder")?;
    }

    // Catches parse errors and anything printed before Start-Transcript; pruned with the transcripts.
    let output_path = params.transcript_path.with_extension("out.log");
    let stdout =
        std::fs::File::create(&output_path).context("Failed to create updater output file")?;
    let stderr = stdout
        .try_clone()
        .context("Failed to clone updater output handle")?;

    let mut command = tokio_command(&ps_path);
    command.stdin(Stdio::piped()).stdout(stdout).stderr(stderr);
    command
        .arg("-ExecutionPolicy")
        .arg("Bypass")
        .arg("-NoProfile")
        .arg("-NonInteractive")
        .arg("-Command")
        .arg(invocation);
    let mut child = command
        .spawn()
        .context("Failed to spawn PowerShell updater")?;

    info!(
        "PowerShell updater launched (PID: {})",
        child.id().unwrap_or_default()
    );

    let mut script_input = child.stdin.take().expect("stdin is piped");
    let passed = timeout(
        Duration::from_secs(UPDATER_SCRIPT_HANDOVER_TIMEOUT_SECS),
        async {
            script_input
                .write_all(UPDATE_SCRIPT_WINDOWS.as_bytes())
                .await?;
            script_input.flush().await
        },
    )
    .await
    .unwrap_or_else(|_| {
        Err(std::io::Error::new(
            std::io::ErrorKind::TimedOut,
            format!("PowerShell did not read the script within {UPDATER_SCRIPT_HANDOVER_TIMEOUT_SECS} s"),
        ))
    });
    drop(script_input);
    if let Err(e) = passed {
        if let Err(kill) = child.kill().await {
            warn!("Failed to stop the PowerShell updater: {:#}", kill);
        }
        return Err(e).context("Failed to pass the updater script to PowerShell");
    }

    Ok((child, output_path))
}

fn watch(
    child: Child,
    output_path: PathBuf,
    stop_claim_path: PathBuf,
    limit: Duration,
) -> LaunchedUpdater {
    let (report_left_running, left_running) = oneshot::channel();
    let exit = tokio::spawn(watch_exit(
        child,
        output_path,
        stop_claim_path,
        limit,
        report_left_running,
    ));
    LaunchedUpdater {
        exit_watch: Some(ExitWatch { exit, left_running }),
    }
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
        (
            "StopClaimPath",
            params.stop_claim_path.display().to_string(),
        ),
        ("BootMarkerWaitSecs", BOOT_MARKER_WAIT_SECS.to_string()),
    ];
    let mut invocation = format!(
        "if ($ExecutionContext.SessionState.LanguageMode -eq 'FullLanguage') {{ [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false }}; {}",
        run_script_from_stdin(&arguments)
    );
    if params.rollback_only {
        invocation.push_str(" -RollbackOnly");
    }
    invocation
}

/// `timeout` in one-second waits, so time the machine spends asleep costs at most one of them.
async fn timeout_awake<F: Future>(limit: Duration, future: F) -> Option<F::Output> {
    tokio::pin!(future);
    for _ in 0..limit.as_secs() {
        if let Ok(output) = timeout(Duration::from_secs(1), &mut future).await {
            return Some(output);
        }
    }
    None
}

async fn end_unless_stopping(child: &mut Child, stop_claim_path: &Path) -> Result<()> {
    tokio::fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(stop_claim_path)
        .await
        .context("it may be stopping the service")?;
    child.start_kill().context("it cannot be ended")
}

/// Resolves only while this process is still alive, i.e. before the updater stopped the service: on its exit, or once it is ended at `limit`.
/// An updater that claimed the service stop is never ended: the stop may still go through, and only the updater starts the service again.
async fn watch_exit(
    mut child: Child,
    output_path: PathBuf,
    stop_claim_path: PathBuf,
    limit: Duration,
    report_left_running: oneshot::Sender<()>,
) -> Option<EarlyExit> {
    let waited = match timeout_awake(limit, child.wait()).await {
        Some(waited) => waited.map(EarlyExitCause::Exited),
        None => match end_unless_stopping(&mut child, &stop_claim_path).await {
            Ok(()) => {
                warn!(
                    "PowerShell updater did not begin to stop the service within {} s, ended it",
                    limit.as_secs()
                );
                Ok(EarlyExitCause::Hung(limit))
            }
            Err(e) => {
                warn!(
                    "PowerShell updater is still running after {} s, leaving it running: {:#}",
                    limit.as_secs(),
                    e
                );
                let _ = report_left_running.send(());
                child.wait().await.map(EarlyExitCause::Exited)
            }
        },
    };
    let cause = match waited {
        Ok(cause) => cause,
        Err(e) => {
            warn!("Lost track of the PowerShell updater process: {:#}", e);
            return None;
        }
    };
    let data = tokio::fs::read(&output_path).await.unwrap_or_else(|e| {
        warn!(
            "Failed to read the PowerShell updater output {}: {:#}",
            output_path.display(),
            e
        );
        format!("output unreadable: {e}").into_bytes()
    });
    let tail = String::from_utf8_lossy(&data[data.len().saturating_sub(2048)..]);
    warn!(
        "PowerShell updater {} while this process is still alive; output: {}",
        cause,
        tail.trim()
    );
    let output = tail.split_whitespace().collect::<Vec<_>>().join(" ");
    let skip = output
        .chars()
        .count()
        .saturating_sub(EARLY_EXIT_OUTPUT_CHARS);
    let output = output.chars().skip(skip).collect();
    Some(EarlyExit { cause, output })
}

#[cfg(test)]
#[path = "windows_tests.rs"]
pub(super) mod tests;
