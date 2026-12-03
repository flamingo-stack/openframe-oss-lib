use super::*;
use std::path::PathBuf;

fn embedded_signed_binaries() -> Vec<PathBuf> {
    ["ProgramFiles(x86)", "ProgramFiles"]
        .iter()
        .filter_map(|var| std::env::var(var).ok())
        .flat_map(|root| {
            [
                Path::new(&root).join(r"Microsoft\Edge\Application\msedge.exe"),
                Path::new(&root).join(r"Git\git-bash.exe"),
            ]
        })
        .filter(|path| path.exists())
        .collect()
}

#[test]
fn an_unsigned_file_is_refused() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("agent.exe");
    std::fs::write(&file, vec![0x5a; 4096]).unwrap();
    let refused = verify(&file).unwrap_err();
    assert!(refused
        .to_string()
        .contains("no trusted Authenticode signature"));
}

#[test]
fn a_binary_signed_by_another_publisher_is_refused_by_the_signer_check() {
    let candidates = embedded_signed_binaries();
    let binary = candidates
        .first()
        .expect("no Edge or Git for Windows binary with an embedded signature on this machine");
    let refused = verify(binary).unwrap_err();
    assert!(
        format!("{refused:#}").contains(r#"not "Flamingo AI, Inc.""#),
        "{} was not refused by the signer check: {refused:#}",
        binary.display()
    );
}
