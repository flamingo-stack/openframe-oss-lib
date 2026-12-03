use super::*;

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
