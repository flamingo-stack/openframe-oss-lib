use super::{get_powershell_path, run_script_from_stdin};
use std::io::Write;
use std::process::{Command, Stdio};

#[test]
fn every_powershell_quote_character_reaches_the_script_as_text() {
    const SCRIPT: &str = "param([string]$Value)\n([int[]][char[]]$Value) -join ','\n";
    let value = "a'b\u{2018}c\u{2019}d\u{201A}e\u{201B}f; exit 7 #";

    let mut powershell = Command::new(get_powershell_path())
        .args([
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
        ])
        .arg(run_script_from_stdin(&[("Value", value.to_string())]))
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .spawn()
        .unwrap();
    powershell
        .stdin
        .take()
        .unwrap()
        .write_all(SCRIPT.as_bytes())
        .unwrap();
    let output = powershell.wait_with_output().unwrap();

    let expected = value
        .chars()
        .map(|c| (c as u32).to_string())
        .collect::<Vec<_>>()
        .join(",");
    assert!(output.status.success(), "{:?}", output.status);
    assert_eq!(String::from_utf8_lossy(&output.stdout).trim(), expected);
}
