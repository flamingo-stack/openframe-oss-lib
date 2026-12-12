use super::{get_powershell_path, run_script_from_stdin};
use std::io::Write;
use std::process::{Command, Output, Stdio};

const CONSTRAINED: &str = "$ExecutionContext.SessionState.LanguageMode = 'ConstrainedLanguage'; ";

fn run(command: &str, script: &str) -> Output {
    let mut powershell = Command::new(get_powershell_path())
        .args([
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
        ])
        .arg(command)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap();
    powershell
        .stdin
        .take()
        .unwrap()
        .write_all(script.as_bytes())
        .unwrap();
    powershell.wait_with_output().unwrap()
}

#[test]
fn every_powershell_quote_character_reaches_the_script_as_text() {
    const SCRIPT: &str = "param([string]$Value)\n([int[]][char[]]$Value) -join ','\n";
    let value = "a'b\u{2018}c\u{2019}d\u{201A}e\u{201B}f; exit 7 #";

    let output = run(
        &run_script_from_stdin(&[("Value", value.to_string())]),
        SCRIPT,
    );

    let expected = value
        .chars()
        .map(|c| (c as u32).to_string())
        .collect::<Vec<_>>()
        .join(",");
    assert!(output.status.success(), "{:?}", output.status);
    assert_eq!(String::from_utf8_lossy(&output.stdout).trim(), expected);
}

#[test]
fn the_script_runs_with_its_parameters_and_exit_code_in_constrained_language_mode() {
    const SCRIPT: &str = "param([string]$Value, [int]$Count, [switch]$Flag)\n\"$($ExecutionContext.SessionState.LanguageMode) $Value $Count $Flag\"\nexit 7\n";

    let command = format!(
        "{CONSTRAINED}{} -Flag",
        run_script_from_stdin(&[
            ("Value", "O'Brien".to_string()),
            ("Count", "90".to_string())
        ])
    );
    let output = run(&command, SCRIPT);

    assert_eq!(
        output.status.code(),
        Some(7),
        "{}",
        String::from_utf8_lossy(&output.stderr)
    );
    assert_eq!(
        String::from_utf8_lossy(&output.stdout).trim(),
        "ConstrainedLanguage O'Brien 90 True"
    );
}
