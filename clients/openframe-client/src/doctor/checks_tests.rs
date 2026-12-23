use super::*;

#[test]
fn free_space_is_read_from_the_disk_that_holds_the_path() {
    let cases = [
        (
            "the deepest mount point wins",
            "/data/openframe/logs",
            vec![("/", 1), ("/data/openframe", 3), ("/data", 2)],
            Some(3),
        ),
        (
            "a mount point that only shares the first letters does not count",
            "/database/openframe",
            vec![("/", 1), ("/data", 2)],
            Some(1),
        ),
        ("no disk holds it", "/openframe", vec![("/data", 2)], None),
        #[cfg(windows)]
        (
            "the drive letter case differs",
            r"c:\ProgramData\OpenFrame",
            vec![(r"C:\", 1), (r"D:\", 2)],
            Some(1),
        ),
    ];
    for (name, path, disks, expected) in cases {
        let disks = disks.iter().map(|&(mount, free)| (Path::new(mount), free));
        assert_eq!(available_at(Path::new(path), disks), expected, "{name}");
    }
}

fn params(server_url: Option<&str>) -> InstallConfigParams {
    InstallConfigParams {
        server_url: server_url.map(str::to_string),
        initial_key: Some("key".to_string()),
        log_key: None,
        org_id: Some("org".to_string()),
        user_id: None,
        local_mode: false,
        tags: Vec::new(),
        remote_access_mode: None,
    }
}

#[test]
fn a_server_url_without_a_host_is_a_missing_argument_of_the_command_that_ran() {
    for typed in [None, Some(" "), Some("https://")] {
        let finding = check_required_args(&params(typed), "auth");
        assert_eq!(finding.status, Status::Fail, "{typed:?}");
        let advice = finding.advice.unwrap();
        assert!(
            advice.starts_with("Missing: --serverUrl. Usage: openframe-client auth "),
            "{advice}"
        );
    }
    let complete = check_required_args(&params(Some("https://acme.openframe.ai/")), "auth");
    assert_eq!(complete.status, Status::Pass);
}

#[test]
fn the_saved_config_gives_the_host_to_probe() {
    let cases = [
        ("missing file", None, Status::Info, None),
        ("corrupt file", Some("{ nope"), Status::Fail, None),
        (
            "no host",
            Some(r#"{"server_host":" "}"#),
            Status::Fail,
            None,
        ),
        (
            "a URL",
            Some(r#"{"server_host":"https://acme.openframe.ai/"}"#),
            Status::Pass,
            Some("acme.openframe.ai"),
        ),
    ];
    for (name, contents, status, expected) in cases {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("initial_config.json");
        if let Some(contents) = contents {
            std::fs::write(&path, contents).unwrap();
        }
        let (finding, host) = check_config(&path);
        assert_eq!(finding.status, status, "{name}");
        assert_eq!(host.as_deref(), expected, "{name}");
    }
}
