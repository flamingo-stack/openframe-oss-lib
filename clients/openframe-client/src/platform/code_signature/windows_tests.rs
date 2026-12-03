use super::*;

#[test]
fn an_unsigned_file_is_refused() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("agent.exe");
    std::fs::write(&file, vec![0x5a; 4096]).unwrap();
    assert!(verify(&file).is_err());
}

#[test]
fn a_binary_of_another_publisher_is_refused() {
    let windows = std::env::var("SystemRoot").unwrap_or_else(|_| r"C:\Windows".to_string());
    assert!(verify(&Path::new(&windows).join(r"System32\notepad.exe")).is_err());
}
