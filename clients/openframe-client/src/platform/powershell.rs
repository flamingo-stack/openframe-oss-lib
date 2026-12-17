use std::path::PathBuf;

/// Get the Windows PowerShell path the same way RMM scripts run it: the absolute
/// System32 binary, so a PATH entry can't shadow it and security tools that allow
/// PowerShell by path match it. Falls back to the bare name.
#[cfg(windows)]
pub fn get_powershell_path() -> String {
    resolve_system32_exe(
        r"System32\WindowsPowerShell\v1.0\powershell.exe",
        "powershell.exe",
    )
}

#[cfg(windows)]
const RUN_SCRIPT_FROM_STDIN: &str = "New-Item -Path function:Invoke-OpenFrameScript -Value ($input | Out-String) | Out-Null; Invoke-OpenFrameScript";

/// `-Command` argument that runs the script PowerShell reads from stdin with named parameters, each a single-quoted literal.
#[cfg(windows)]
pub(crate) fn run_script_from_stdin(arguments: &[(&str, String)]) -> String {
    let mut command = RUN_SCRIPT_FROM_STDIN.to_string();
    for (name, value) in arguments {
        command.push_str(&format!(" -{} '{}'", name, escape_single_quoted(value)));
    }
    command
}

/// Escapes a value for a PowerShell single-quoted string literal, the way PowerShell's own
/// `CodeGeneration.EscapeSingleQuotedStringContent` does. PowerShell's tokenizer also ends a
/// single-quoted string at the curly quotes U+2018, U+2019, U+201A and U+201B, so doubling only
/// `'` would let a value holding one of them break out of the literal and run as code. Only for
/// text PowerShell parses: other shells treat these characters as ordinary text.
#[cfg(windows)]
fn escape_single_quoted(value: &str) -> String {
    let mut escaped = String::with_capacity(value.len());
    for c in value.chars() {
        escaped.push(c);
        if matches!(c, '\'' | '\u{2018}' | '\u{2019}' | '\u{201A}' | '\u{201B}') {
            escaped.push(c);
        }
    }
    escaped
}

/// Absolute path of a System32 executable under %WINDIR%, or `bare` when it is missing.
#[cfg(windows)]
pub fn resolve_system32_exe(system32_rel: &str, bare: &str) -> String {
    let windir = std::env::var_os("WINDIR")
        .or_else(|| std::env::var_os("SystemRoot"))
        .map(PathBuf::from);
    if let Some(windir) = windir {
        let abs = windir.join(system32_rel);
        if abs.is_file() {
            return abs.to_string_lossy().into_owned();
        }
    }
    bare.to_string()
}

#[cfg(all(test, windows))]
#[path = "powershell_tests.rs"]
mod tests;
