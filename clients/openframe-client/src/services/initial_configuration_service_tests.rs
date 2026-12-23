use super::*;
use tempfile::TempDir;

fn service_in(dir: &TempDir) -> InitialConfigurationService {
    let root = dir.path();
    InitialConfigurationService::new(DirectoryManager::with_custom_dirs(
        root.join("logs"),
        root.join("app_support"),
        root.join("secured"),
    ))
    .unwrap()
}

fn write_config(dir: &TempDir, contents: &str) {
    let secured = dir.path().join("secured");
    std::fs::create_dir_all(&secured).unwrap();
    std::fs::write(secured.join("initial_config.json"), contents).unwrap();
}

#[test]
fn not_configured_when_file_is_missing() {
    let dir = TempDir::new().unwrap();
    assert!(!service_in(&dir).is_configured());
}

#[test]
fn not_configured_when_file_is_corrupt() {
    let dir = TempDir::new().unwrap();
    write_config(&dir, "{ this is not json");
    assert!(!service_in(&dir).is_configured());
    assert!(dir.path().join("secured/initial_config.json").exists());
}

#[test]
fn not_configured_without_a_host() {
    for typed in ["  ", "https://"] {
        let dir = TempDir::new().unwrap();
        write_config(
            &dir,
            &format!(r#"{{"server_host":"{typed}","initial_key":"k","local_mode":false}}"#),
        );
        assert!(!service_in(&dir).is_configured(), "{typed:?}");
    }
}

#[test]
fn configured_when_server_host_is_present() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"acme.openframe.ai","initial_key":"k","local_mode":false,"org_id":"o"}"#,
    );
    assert!(service_in(&dir).is_configured());
}

#[test]
fn server_host_keeps_only_the_host_and_port() {
    let cases = [
        ("plain", "acme.openframe.ai", "acme.openframe.ai"),
        ("scheme", "https://acme.openframe.ai", "acme.openframe.ai"),
        (
            "other scheme",
            "HTTP://acme.openframe.ai",
            "acme.openframe.ai",
        ),
        (
            "trailing slash",
            "https://acme.openframe.ai/",
            "acme.openframe.ai",
        ),
        ("path", "acme.openframe.ai/devices/new", "acme.openframe.ai"),
        (
            "port and path",
            "https://localhost:8443/api",
            "localhost:8443",
        ),
        (
            "query",
            "https://acme.openframe.ai?a=b",
            "acme.openframe.ai",
        ),
        (
            "URL in the query",
            "acme.openframe.ai/?next=https://other.example",
            "acme.openframe.ai",
        ),
        ("fragment", "acme.openframe.ai#top", "acme.openframe.ai"),
        (
            "spaces",
            "  https://acme.openframe.ai/ ",
            "acme.openframe.ai",
        ),
        ("scheme only", "https://", ""),
        ("blank", "  ", ""),
    ];
    for (name, typed, host) in cases {
        assert_eq!(server_host(typed), host, "{name}");
    }
}

#[test]
fn a_saved_url_reads_back_as_the_host_the_agent_connects_to() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"https://acme.openframe.ai/","initial_key":"k","local_mode":false}"#,
    );
    assert_eq!(
        service_in(&dir).get_server_url().unwrap(),
        "acme.openframe.ai"
    );
}

#[test]
fn local_mode_in_the_config_counts_only_in_a_local_mode_build() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"acme.openframe.ai","initial_key":"k","local_mode":true}"#,
    );
    assert_eq!(
        service_in(&dir).is_local_mode().unwrap(),
        cfg!(feature = "local-mode")
    );
}

#[test]
fn a_config_written_before_log_keys_reads_as_empty() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"acme.openframe.ai","initial_key":"k","local_mode":false}"#,
    );
    assert_eq!(service_in(&dir).get_log_key().unwrap(), "");
}

#[test]
fn saving_the_log_key_keeps_the_initial_key_and_clearing_it_keeps_the_log_key() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"acme.openframe.ai","initial_key":"k","local_mode":false,"org_id":"org"}"#,
    );
    let service = service_in(&dir);

    service.save_log_key("log".into()).unwrap();
    assert_eq!(service.get_log_key().unwrap(), "log");
    assert_eq!(service.get_initial_key().unwrap(), "k");

    service.clear_initial_key().unwrap();
    service.clear_initial_key().unwrap();
    assert_eq!(service.get_initial_key().unwrap(), "");
    assert_eq!(service.get_log_key().unwrap(), "log");
    assert_eq!(service.get_org_id().unwrap(), "org");
}

#[test]
fn config_without_remote_access_mode_has_none_pending() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"acme.openframe.ai","initial_key":"k","local_mode":false}"#,
    );
    assert_eq!(service_in(&dir).get_remote_access_mode().unwrap(), None);
}

#[test]
fn clearing_the_remote_access_mode_keeps_the_rest_of_the_config() {
    let dir = TempDir::new().unwrap();
    write_config(
        &dir,
        r#"{"server_host":"acme.openframe.ai","initial_key":"k","local_mode":false,"org_id":"org","remote_access_mode":"SILENT_ACCESS"}"#,
    );
    let service = service_in(&dir);

    service.clear_remote_access_mode().unwrap();

    assert_eq!(service.get_remote_access_mode().unwrap(), None);
    assert_eq!(service.get_org_id().unwrap(), "org");
    assert_eq!(service.get_initial_key().unwrap(), "k");
    let raw = std::fs::read_to_string(dir.path().join("secured/initial_config.json")).unwrap();
    assert!(!raw.contains("remote_access_mode"));
}
