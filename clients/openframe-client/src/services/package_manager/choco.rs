use semver::Version;
use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

use crate::utils::version_comparator::{parse_version, precedence};

#[cfg(target_os = "windows")]
pub(super) const SCRIPT_PRELUDE: &str = r#"$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$root = $args[0]
$choco = Join-Path $root 'choco.exe'

function Invoke-Choco {
    $ErrorActionPreference = 'Continue'
    $global:LASTEXITCODE = 1
    $output = @(& $choco @args 2>$null)
    @{ exit = $LASTEXITCODE; output = $output }
}

"#;

#[cfg(target_os = "windows")]
const FACTS_SCRIPT: &str = r#"$trusted = 'SY', 'BA', 'CO', 'S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464'
$writeRights = 0x500C0006
function Test-WeakAcl($path) {
    if (-not (Test-Path -LiteralPath $path)) { return $false }
    $sddl = (Get-Acl -LiteralPath $path).Sddl
    if (($sddl -notmatch '^O:(.+?)(G:|D:|S:)') -or ($trusted -notcontains $Matches[1])) { return $true }
    if ($sddl -notmatch 'D:[^(]*\(') { return $true }
    foreach ($ace in ($sddl -split '\(')) {
        $type, $flags, $rights, $object, $inherited, $sid = $ace -split ';'
        if (($type -notin 'A', 'XA') -or ($trusted -contains ($sid -split '\)')[0])) { continue }
        if ($rights -match '^0x') {
            if (([int64]$rights -band $writeRights) -ne 0) { return $true }
        } elseif ($rights -match '^(..)*(DC|LC|WD|WO|GA|GW|FA|FW)') { return $true }
    }
    return $false
}
$paths = @($root, $choco, (Join-Path $root 'bin\choco.exe')) + @('bin', 'config', 'extensions', 'helpers', 'hooks', 'lib', 'tools' | ForEach-Object { Join-Path $root $_ })
$weakAcl = @($paths | Where-Object { Test-WeakAcl $_ }).Count -gt 0

$signed = $true
if (Test-Path -LiteralPath $choco) {
    $signature = Get-AuthenticodeSignature -LiteralPath $choco
    if ($signature.Status -notin 'Valid', 'NotSigned', 'HashMismatch', 'NotTrusted') { exit 4 }
    $signed = ($signature.Status -eq 'Valid') -and $signature.SignerCertificate -and ($signature.SignerCertificate.Subject -like '*Chocolatey Software*')
}

$versionExit = -1
$version = ''
$pinned = $false
if ((-not $weakAcl) -and $signed) {
    $run = Invoke-Choco --version
    $versionExit = $run.exit
    if ($run.output.Count -gt 0) { $version = ([string]$run.output[-1]).Trim() }
    if ($versionExit -eq 0) {
        $run = Invoke-Choco pin list --limit-output
        if ($run.exit -notin 0, 2) { exit 3 }
        $pinned = @($run.output | Where-Object { ([string]$_ -split '\|')[0] -eq 'chocolatey' }).Count -gt 0
    }
}

$otherInstall = @(
    (Join-Path $env:ProgramData 'chocolatey'), "$env:SystemDrive\Chocolatey" |
        Where-Object { ($_.TrimEnd('\') -ne $root) -and (Test-Path -LiteralPath (Join-Path $_ 'bin\choco.exe')) }
).Count -gt 0

$licensed = Test-Path -LiteralPath (Join-Path $root 'lib\chocolatey.extension')

$installed = @(Get-ChildItem -LiteralPath (Join-Path $root 'lib') -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.Name })

$key = 'HKLM:\SOFTWARE\OpenFrame\Chocolatey'
$marker = ''
$upgradeBlocked = ''
$recorded = @()
if (Test-Path -LiteralPath $key) {
    $values = Get-ItemProperty -LiteralPath $key
    if ($values.InstallPath) { $marker = [string]$values.InstallPath }
    if ($values.UpgradeBlocked) { $upgradeBlocked = [string]$values.UpgradeBlocked }
    if (Test-Path -LiteralPath "$key\Packages") {
        $recorded = @((Get-Item -LiteralPath "$key\Packages").Property | Where-Object { $_ })
    }
}

$json = ConvertTo-Json -Compress -InputObject @{
    root = $root
    versionExit = $versionExit
    version = $version
    pinned = $pinned
    weakAcl = $weakAcl
    signed = [bool]$signed
    otherInstall = $otherInstall
    licensed = $licensed
    installed = $installed
    marker = $marker
    upgradeBlocked = $upgradeBlocked
    recorded = $recorded
}
-join ($json.ToCharArray() | ForEach-Object { if ([int]$_ -gt 127) { '\u{0:x4}' -f [int]$_ } else { $_ } })
"#;

const MANAGED_FROM: Version = Version::new(2, 4, 1);
const CHOCOLATEY: &str = "chocolatey";

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
struct Facts {
    root: String,
    version_exit: i32,
    version: String,
    pinned: bool,
    weak_acl: bool,
    signed: bool,
    other_install: bool,
    licensed: bool,
    installed: Vec<String>,
    marker: String,
    upgrade_blocked: String,
    recorded: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct ChocoReport {
    #[serde(skip_serializing_if = "Option::is_none")]
    version: Option<String>,
    edition: Edition,
    ours: bool,
    status: Status,
    #[serde(skip_serializing_if = "Option::is_none")]
    reason: Option<Reason>,
    packages: Vec<String>,
    existing_packages: Vec<String>,
    #[serde(skip)]
    verdict: Verdict,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum Edition {
    OpenSource,
    Licensed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum Status {
    Managed,
    UpgradeRequired,
    ActionRequired,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum Reason {
    UpgradeBlocked,
    Pinned,
    Licensed,
    Broken,
    Unsigned,
    WeakAcl,
    SeveralInstalls,
}

impl ChocoReport {
    #[cfg_attr(not(target_os = "windows"), allow(dead_code))]
    pub(super) fn refusal(&self) -> Option<String> {
        match self.verdict {
            Verdict::Managed => None,
            Verdict::UpgradeRequired => {
                Some("Chocolatey on this device must be upgraded first".to_string())
            }
            Verdict::ActionRequired(reason) => Some(format!(
                "Chocolatey on this device needs action: {}",
                serde_json::to_value(reason)
                    .ok()
                    .and_then(|value| value.as_str().map(str::to_owned))
                    .expect("a unit variant serializes to a string")
            )),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Verdict {
    Managed,
    UpgradeRequired,
    ActionRequired(Reason),
}

#[cfg(target_os = "windows")]
pub(super) fn root() -> String {
    use winreg::enums::HKEY_LOCAL_MACHINE;
    use winreg::RegKey;

    const ENVIRONMENT: &str = r"SYSTEM\CurrentControlSet\Control\Session Manager\Environment";

    let root = RegKey::predef(HKEY_LOCAL_MACHINE)
        .open_subkey(ENVIRONMENT)
        .ok()
        .and_then(|key| key.get_value::<String, _>("ChocolateyInstall").ok())
        .filter(|value| !value.trim().is_empty())
        .unwrap_or_else(|| {
            let program_data =
                std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".to_string());
            format!(r"{}\chocolatey", program_data)
        });
    root.trim().trim_end_matches('\\').to_string()
}

#[cfg(target_os = "windows")]
pub(super) async fn report() -> Option<ChocoReport> {
    use crate::executor::{execute_script, Privilege, ScriptParams};
    use tracing::warn;

    let result = execute_script(ScriptParams {
        code: &format!("{SCRIPT_PRELUDE}{FACTS_SCRIPT}"),
        shell: "powershell",
        args: &[root()],
        timeout_secs: super::PRESENCE_PROBE_TIMEOUT_SECS,
        privilege: Privilege::Agent,
        env_vars: &[],
    })
    .await;

    if result.timed_out || result.retcode != 0 {
        warn!(
            retcode = result.retcode,
            timed_out = result.timed_out,
            stderr = %result.stderr.trim(),
            "Could not read the Chocolatey install"
        );
        return None;
    }

    match serde_json::from_str::<Facts>(result.stdout.trim()) {
        Ok(facts) => Some(assess(&facts)),
        Err(e) => {
            warn!(error = %e, "Unparseable Chocolatey install facts");
            None
        }
    }
}

#[cfg(not(target_os = "windows"))]
pub(super) async fn report() -> Option<ChocoReport> {
    None
}

#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn assess(facts: &Facts) -> ChocoReport {
    let version = if facts.version_exit == 0 {
        parse_version(&facts.version)
    } else {
        None
    };
    let ours = same_dir(&facts.marker, &facts.root);
    let verdict = verdict(facts, version.as_ref());

    let (status, reason) = match verdict {
        Verdict::Managed => (Status::Managed, None),
        Verdict::UpgradeRequired => (Status::UpgradeRequired, None),
        Verdict::ActionRequired(reason) => (Status::ActionRequired, Some(reason)),
    };

    let (packages, existing_packages) = facts
        .installed
        .iter()
        .filter(|id| !id.eq_ignore_ascii_case(CHOCOLATEY))
        .cloned()
        .partition(|id| {
            ours || facts
                .recorded
                .iter()
                .any(|recorded| recorded.eq_ignore_ascii_case(id))
        });

    ChocoReport {
        version: version.map(|version| version.to_string()),
        edition: if facts.licensed {
            Edition::Licensed
        } else {
            Edition::OpenSource
        },
        ours,
        status,
        reason,
        packages,
        existing_packages,
        verdict,
    }
}

#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn verdict(facts: &Facts, version: Option<&Version>) -> Verdict {
    let reason = match version {
        _ if facts.other_install => Reason::SeveralInstalls,
        _ if facts.weak_acl => Reason::WeakAcl,
        _ if !facts.signed => Reason::Unsigned,
        None => Reason::Broken,
        Some(_) if facts.licensed => Reason::Licensed,
        Some(version) if precedence(version, &MANAGED_FROM) != Ordering::Less => {
            return Verdict::Managed
        }
        Some(_) if facts.pinned => Reason::Pinned,
        Some(version)
            if parse_version(&facts.upgrade_blocked)
                .is_some_and(|blocked| precedence(&blocked, version) == Ordering::Equal) =>
        {
            Reason::UpgradeBlocked
        }
        Some(_) => return Verdict::UpgradeRequired,
    };
    Verdict::ActionRequired(reason)
}

#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn same_dir(a: &str, b: &str) -> bool {
    let a = a.trim().trim_end_matches(['\\', '/']);
    !a.is_empty() && a.eq_ignore_ascii_case(b.trim().trim_end_matches(['\\', '/']))
}

#[cfg(test)]
#[path = "choco_tests.rs"]
pub(super) mod tests;
