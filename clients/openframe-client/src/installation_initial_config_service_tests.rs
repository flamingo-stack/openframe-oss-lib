use super::*;

fn params() -> InstallConfigParams {
    InstallConfigParams {
        server_url: None,
        initial_key: None,
        log_key: None,
        org_id: None,
        user_id: None,
        local_mode: false,
        tags: Vec::new(),
        remote_access_mode: None,
    }
}

#[test]
fn no_arguments_is_parameterless() {
    assert!(params().is_parameterless());
}

#[test]
fn blank_arguments_are_parameterless() {
    let mut p = params();
    p.server_url = Some("  ".to_string());
    p.org_id = Some(String::new());
    assert!(p.is_parameterless());
}

#[test]
fn any_core_argument_is_parameterized() {
    let mut p = params();
    p.server_url = Some("acme.openframe.ai".to_string());
    assert!(!p.is_parameterless());

    let mut p = params();
    p.initial_key = Some("key".to_string());
    assert!(!p.is_parameterless());

    let mut p = params();
    p.org_id = Some("org".to_string());
    assert!(!p.is_parameterless());
}

#[test]
fn extra_arguments_alone_are_parameterized() {
    let mut p = params();
    p.user_id = Some("user".to_string());
    assert!(!p.is_parameterless());

    let mut p = params();
    p.local_mode = true;
    assert!(!p.is_parameterless());

    let mut p = params();
    p.tags = vec!["env=dev".to_string()];
    assert!(!p.is_parameterless());

    let mut p = params();
    p.remote_access_mode = Some(RemoteAccessMode::SilentAccess);
    assert!(!p.is_parameterless());

    let mut p = params();
    p.log_key = Some("log".to_string());
    assert!(!p.is_parameterless());
}

fn saved_config(remote_access_mode: Option<RemoteAccessMode>) -> InitialConfiguration {
    save(params(), remote_access_mode)
}

fn save(
    mut p: InstallConfigParams,
    remote_access_mode: Option<RemoteAccessMode>,
) -> InitialConfiguration {
    let dir = tempfile::tempdir().unwrap();
    let dm = crate::test_support::directories(&dir);
    p.server_url
        .get_or_insert_with(|| "acme.openframe.ai".to_string());
    p.initial_key = Some("key".to_string());
    p.org_id = Some("org".to_string());
    p.remote_access_mode = remote_access_mode;
    InstallationInitialConfigService::new(dm)
        .unwrap()
        .build_and_save(p)
        .unwrap();
    let raw = std::fs::read_to_string(dir.path().join("secured/initial_config.json")).unwrap();
    serde_json::from_str(&raw).unwrap()
}

#[test]
fn a_typed_url_is_saved_as_its_host() {
    let mut p = params();
    p.server_url = Some("https://acme.openframe.ai/devices/".to_string());
    assert_eq!(p.server_host(), Some("acme.openframe.ai"));
    assert_eq!(save(p, None).server_host, "acme.openframe.ai");
}

#[test]
fn remote_access_mode_is_persisted_by_its_backend_name() {
    let cfg = saved_config(Some(RemoteAccessMode::DenyAccess));
    assert_eq!(cfg.remote_access_mode.as_deref(), Some("DENY_ACCESS"));
}

#[test]
fn no_remote_access_mode_persists_nothing_pending() {
    assert_eq!(saved_config(None).remote_access_mode, None);
}

#[test]
fn the_log_key_from_the_command_is_stored_next_to_the_initial_key() {
    let mut p = params();
    p.log_key = Some("log".to_string());
    let cfg = save(p, None);
    assert_eq!(cfg.log_key, "log");
    assert_eq!(cfg.initial_key, "key");
}

#[test]
fn a_missing_or_blank_log_key_is_stored_empty() {
    assert_eq!(saved_config(None).log_key, "");

    let mut p = params();
    p.log_key = Some("  ".to_string());
    assert_eq!(save(p, None).log_key, "");
}
