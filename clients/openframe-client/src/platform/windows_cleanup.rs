use anyhow::{Context, Result};
use std::path::{Path, PathBuf};
use tracing::{info, warn};

use super::directories::get_update_staging_directory;
use super::{get_powershell_path, run_script_from_stdin};

/// PowerShell script that cleans up the OpenFrame binary after process exit
///
/// This script will:
/// 1. Wait for the current process to exit
/// 2. Force delete the binary file
/// 3. Remove empty install directories (bin and the update staging dir, then OpenFrame)
const BINARY_CLEANUP_SCRIPT: &str = r#"
# OpenFrame Binary Cleanup Script
# This script cleans up the OpenFrame binary after the main process exits

param(
    [int]$ProcessId,
    [string]$BinaryPath,
    [string]$BinDir,
    [string]$StagingDir
)

$ErrorActionPreference = "SilentlyContinue"

function Remove-EmptyDir([string]$Path) {
    if (($Path -eq "") -or -not (Test-Path -LiteralPath $Path)) {
        return $true
    }
    $items = Get-ChildItem -LiteralPath $Path -Force -ErrorAction SilentlyContinue
    if ($items.Count -ne 0) {
        return $false
    }
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            Remove-Item -LiteralPath $Path -Force -ErrorAction Stop
            return $true
        } catch {
            if ($attempt -lt 3) {
                Start-Sleep -Seconds 1
            }
        }
    }
    return $false
}

# Wait for main process to exit (max 30 seconds with verification)
$waited = 0
$maxWaitSeconds = 30

while ($waited -lt $maxWaitSeconds) {
    try {
        $process = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
        if ($null -eq $process) {
            break
        }
        Start-Sleep -Milliseconds 500
        $waited += 0.5
    } catch {
        break
    }
}

# Verify process is really gone
if ($waited -ge $maxWaitSeconds) {
    try {
        Stop-Process -Id $ProcessId -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    } catch {
        # Process likely already gone
    }
}

# Final verification
try {
    $process = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    if ($null -ne $process) {
        exit 1
    }
} catch {
    # Process is gone, which is what we want
}

# Force delete the binary with retry logic
if (Test-Path $BinaryPath) {
    $removed = $false
    $maxRetries = 5

    for ($attempt = 1; $attempt -le $maxRetries; $attempt++) {
        try {
            Remove-Item -Path $BinaryPath -Force -ErrorAction Stop
            $removed = $true
            break
        } catch {
            if ($attempt -lt $maxRetries) {
                $waitSeconds = [math]::Min([math]::Pow(2, $attempt - 1), 8)
                Start-Sleep -Seconds $waitSeconds
            }
        }
    }

    # If standard removal failed, try with takeown and icacls
    if (-not $removed -and (Test-Path $BinaryPath)) {
        try {
            takeown /F $BinaryPath /A 2>&1 | Out-Null
            icacls $BinaryPath /grant Everyone:F /T /C /Q 2>&1 | Out-Null
            Start-Sleep -Milliseconds 500
            Remove-Item -Path $BinaryPath -Force -ErrorAction Stop
            $removed = $true
        } catch {
            # Silent fail
        }
    }
}

$binRemoved = Remove-EmptyDir $BinDir
$stagingRemoved = Remove-EmptyDir $StagingDir
if (($BinDir -ne "") -and $binRemoved -and $stagingRemoved) {
    Remove-EmptyDir (Split-Path -Parent $BinDir) | Out-Null
}

exit 0
"#;

/// `-Command` argument that runs [`BINARY_CLEANUP_SCRIPT`] from stdin for this process and install.
fn binary_cleanup_command(
    install_path: &Path,
    current_pid: u32,
    bin_dir: Option<&PathBuf>,
    staging_dir: &Path,
) -> String {
    run_script_from_stdin(&[
        ("ProcessId", current_pid.to_string()),
        ("BinaryPath", install_path.display().to_string()),
        (
            "BinDir",
            bin_dir.map(|p| p.display().to_string()).unwrap_or_default(),
        ),
        ("StagingDir", staging_dir.display().to_string()),
    ])
}

/// Start the binary cleanup script in the background
///
/// PowerShell reads the script from stdin and runs it detached; it waits for the
/// current process to exit and then cleans up the binary.
pub fn execute_binary_cleanup_script(install_path: &Path, bin_dir: Option<&PathBuf>) -> Result<()> {
    use std::io::Write;
    use std::os::windows::process::CommandExt;
    use std::process::{Command, Stdio};

    const CREATE_NO_WINDOW: u32 = 0x08000000;
    const CREATE_BREAKAWAY_FROM_JOB: u32 = 0x01000000;
    const ERROR_ACCESS_DENIED: i32 = 5;

    let current_pid = std::process::id();
    info!("Starting binary cleanup script for PID: {}", current_pid);

    let command = binary_cleanup_command(
        install_path,
        current_pid,
        bin_dir,
        &get_update_staging_directory(),
    );

    let ps_path = get_powershell_path();
    info!("Using PowerShell: {}", ps_path);

    let spawn = |flags: u32| {
        Command::new(&ps_path)
            .args([
                "-NoProfile",
                "-WindowStyle",
                "Hidden",
                "-ExecutionPolicy",
                "Bypass",
                "-Command",
                &command,
            ])
            .stdin(Stdio::piped())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .creation_flags(flags)
            .spawn()
    };

    let mut child = match spawn(CREATE_NO_WINDOW | CREATE_BREAKAWAY_FROM_JOB) {
        Err(e) if e.raw_os_error() == Some(ERROR_ACCESS_DENIED) => {
            warn!("Job object does not allow breakaway, starting cleanup script inside it");
            spawn(CREATE_NO_WINDOW)
        }
        result => result,
    }
    .context("Failed to spawn binary cleanup script")?;

    let mut script_input = child.stdin.take().expect("stdin is piped");
    script_input
        .write_all(BINARY_CLEANUP_SCRIPT.as_bytes())
        .context("Failed to pass the binary cleanup script to PowerShell")?;
    drop(script_input);

    info!("Binary cleanup script started successfully");
    Ok(())
}

#[cfg(test)]
#[path = "windows_cleanup_tests.rs"]
mod tests;
