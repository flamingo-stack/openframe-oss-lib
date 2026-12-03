use super::*;
use anyhow::anyhow;

fn unsigned() -> Result<()> {
    Err(anyhow!("no signature"))
}

#[test]
fn a_signed_file_passes_either_way() {
    let path = Path::new("/tmp/agent");
    assert!(settle_signature(Ok(()), true, path, "the tool").is_ok());
    assert!(settle_signature(Ok(()), false, path, "the tool").is_ok());
}

#[test]
fn an_unsigned_file_is_refused_only_when_enforced() {
    let path = Path::new("/tmp/agent");
    let refused = settle_signature(unsigned(), true, path, "the tool").unwrap_err();
    assert!(format!("{refused:#}").contains("the tool at /tmp/agent is not signed by Flamingo"));
    assert!(settle_signature(unsigned(), false, path, "the tool").is_ok());
}
