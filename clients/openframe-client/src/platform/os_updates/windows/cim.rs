use std::io::Read;
use std::process::Stdio;
use std::sync::{Mutex, PoisonError};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use chrono::{DateTime, Utc};
use serde::de::DeserializeOwned;

use super::model::{BitLockerFacts, ReadError, Reading, WriteFilterFacts, TIMED_OUT};
use crate::platform::powershell::get_powershell_path;
use crate::platform::process_command::std_command;

const BITLOCKER_TIMEOUT: Duration = Duration::from_secs(90);
const WRITE_FILTER_TIMEOUT: Duration = Duration::from_secs(30);
/// Two reads share the stability's limit with the event logs; one that hangs must not cost the rest.
const STABILITY_TIMEOUT: Duration = Duration::from_secs(15);
const POLL_INTERVAL: Duration = Duration::from_millis(100);
const BITLOCKER_SCRIPT: &str = concat!(
    "$ErrorActionPreference = 'Stop'; ",
    "try { $v = Get-CimInstance -Namespace root/CIMV2/Security/MicrosoftVolumeEncryption ",
    "-ClassName Win32_EncryptableVolume -Filter ('DriveLetter=''' + $env:SystemDrive + '''') } ",
    "catch { if ($_.Exception.NativeErrorCode -eq 'InvalidNamespace') { 'null'; exit 0 }; throw }; ",
    "if (-not $v) { 'null'; exit 0 }; ",
    "$s = (Invoke-CimMethod -InputObject $v -MethodName GetProtectionStatus).ProtectionStatus; ",
    "$ids = @((Invoke-CimMethod -InputObject $v -MethodName GetKeyProtectors ",
    "-Arguments @{ KeyProtectorType = [uint32]0 }).VolumeKeyProtectorID); ",
    "$t = @($ids | Where-Object { $_ } | ForEach-Object { [uint32](Invoke-CimMethod -InputObject $v ",
    "-MethodName GetKeyProtectorType -Arguments @{ VolumeKeyProtectorID = $_ }).KeyProtectorType }); ",
    "ConvertTo-Json -Compress -InputObject @{ mountPoint = [string]$v.DriveLetter; ",
    "protectionStatus = [uint32]$s; protectorTypes = $t }",
);
const WRITE_FILTER_SCRIPT: &str = concat!(
    "$ErrorActionPreference = 'Stop'; ",
    "$f = @(Get-CimInstance -Namespace root/standardcimv2/embedded -ClassName UWF_Filter) ",
    "| Select-Object -First 1; ",
    "if (-not $f) { throw 'UWF_Filter has no instance' }; ",
    "ConvertTo-Json -Compress -InputObject @{ currentEnabled = [bool]$f.CurrentEnabled; ",
    "nextEnabled = [bool]$f.NextEnabled }",
);
const RELIABILITY_SCRIPT: &str = concat!(
    "$ErrorActionPreference = 'Stop'; ",
    "$m = Get-CimInstance -ClassName Win32_ReliabilityStabilityMetrics ",
    "| Where-Object { $_.TimeGenerated -gt (Get-Date).AddHours(-48) } ",
    "| Sort-Object TimeGenerated -Descending | Select-Object -First 1; ",
    "if (-not $m) { 'null'; exit 0 }; ",
    "ConvertTo-Json -Compress -InputObject ([double]$m.SystemStabilityIndex)",
);

const LAST_BOOT_SCRIPT: &str = concat!(
    "$ErrorActionPreference = 'Stop'; ",
    "$b = (Get-CimInstance -ClassName Win32_OperatingSystem).LastBootUpTime; ",
    "ConvertTo-Json -Compress -InputObject $b.ToUniversalTime().ToString('o')",
);

pub(super) fn bitlocker() -> Reading<Option<BitLockerFacts>> {
    run("BitLocker", BITLOCKER_SCRIPT, BITLOCKER_TIMEOUT)
}

pub(super) fn write_filter() -> Reading<WriteFilterFacts> {
    run("UWF_Filter", WRITE_FILTER_SCRIPT, WRITE_FILTER_TIMEOUT)
}

/// Windows keeps it on workstations; a server has it only when a policy turns it on. `None` too when
/// Windows stopped rating: the last one says nothing of now.
pub(super) fn reliability_index() -> Reading<Option<f64>> {
    run("reliability index", RELIABILITY_SCRIPT, STABILITY_TIMEOUT)
}

/// A read that fails answers what the last one did: the agent does not outlive a boot, and one
/// failure must not look like a device that cannot tell.
pub(super) fn last_boot() -> Reading<DateTime<Utc>> {
    static KNOWN: Mutex<Option<DateTime<Utc>>> = Mutex::new(None);
    or_known(
        &KNOWN,
        run("last boot", LAST_BOOT_SCRIPT, STABILITY_TIMEOUT),
    )
}

fn or_known<T: Copy>(known: &Mutex<Option<T>>, read: Reading<T>) -> Reading<T> {
    let mut known = known.lock().unwrap_or_else(PoisonError::into_inner);
    match read {
        Ok(value) => Ok(*known.insert(value)),
        Err(error) => known.ok_or(error),
    }
}

fn run<T: DeserializeOwned>(step: &'static str, script: &str, limit: Duration) -> Reading<T> {
    let failure = |message: String| ReadError {
        step,
        hresult: None,
        message,
    };
    let mut child = std_command(get_powershell_path())
        .args(["-NoProfile", "-NonInteractive", "-Command", script])
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|error| ReadError::io(step, error))?;
    let stdout = child.stdout.take().map(drain);
    let stderr = child.stderr.take().map(drain);
    let started = Instant::now();
    let status = loop {
        match child.try_wait() {
            Ok(Some(status)) => break status,
            Ok(None) if started.elapsed() >= limit => {
                let _ = child.kill();
                return Err(ReadError {
                    hresult: Some(TIMED_OUT),
                    ..failure(format!("timed out after {limit:?}"))
                });
            }
            Ok(None) => thread::sleep(POLL_INTERVAL),
            Err(error) => {
                let _ = child.kill();
                return Err(ReadError::io(step, error));
            }
        }
    };
    let stdout = joined(stdout);
    let stderr = joined(stderr);
    if !status.success() {
        return Err(failure(format!("{status}: {}", stderr.trim())));
    }
    serde_json::from_str(stdout.trim())
        .map_err(|error| failure(format!("{error}: {}", stdout.trim())))
}

fn drain(mut pipe: impl Read + Send + 'static) -> JoinHandle<String> {
    thread::spawn(move || {
        let mut text = String::new();
        let _ = pipe.read_to_string(&mut text);
        text
    })
}

fn joined(reader: Option<JoinHandle<String>>) -> String {
    reader
        .and_then(|handle| handle.join().ok())
        .unwrap_or_default()
}

#[cfg(test)]
#[path = "cim_tests.rs"]
mod tests;
