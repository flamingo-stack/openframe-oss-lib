use super::*;
use crate::doctor::Status;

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

#[test]
fn only_too_little_known_free_space_fails() {
    const MB: u64 = 1024 * 1024;
    let cases = [
        (None, Status::Warn),
        (Some(MIN_FREE_MB * MB - 1), Status::Fail),
        (Some(MIN_FREE_MB * MB), Status::Pass),
    ];
    for (available, status) in cases {
        let finding = disk_space_finding(Path::new("/openframe"), available);
        assert_eq!(finding.status, status, "{available:?}");
    }
}

fn params(server_url: Option<&str>) -> InstallConfigParams {
    InstallConfigParams {
        server_url: server_url.map(str::to_string),
        initial_key: Some("key".to_string()),
        org_id: Some("org".to_string()),
        ..Default::default()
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
fn the_config_check_gives_the_host_to_probe_and_what_the_device_needs_first() {
    const SAVED: Option<&str> = Some(r#"{"server_host":"https://acme.openframe.ai/"}"#);
    let host = Some("acme.openframe.ai");
    let auth = "Run 'openframe-client auth'";
    let install = "Install it with the command";
    let cases = [
        ("no file", None, true, Status::Info, auth, None),
        ("no client", None, false, Status::Info, install, None),
        ("a URL", SAVED, true, Status::Pass, "", host),
        (
            "auth ran without the client",
            SAVED,
            false,
            Status::Info,
            install,
            host,
        ),
        (
            "corrupt file",
            Some("{ nope"),
            true,
            Status::Fail,
            "Config file is corrupted",
            None,
        ),
        (
            "no host",
            Some(r#"{"server_host":" "}"#),
            true,
            Status::Fail,
            "'server_host' missing",
            None,
        ),
    ];
    for (name, contents, installed, status, advice, expected) in cases {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("initial_config.json");
        if let Some(contents) = contents {
            std::fs::write(&path, contents).unwrap();
        }
        let (finding, host) = check_config(&path, installed);
        assert_eq!(finding.status, status, "{name}");
        assert_eq!(host.as_deref(), expected, "{name}");
        let given = finding.advice.unwrap_or_default();
        assert!(given.starts_with(advice), "{name}: {given}");
    }

    let folder = tempfile::tempdir().unwrap();
    let (unreadable, _) = check_config(folder.path(), true);
    assert_eq!(
        unreadable.status,
        Status::Fail,
        "a file that cannot be read"
    );
}

#[test]
fn only_full_language_mode_passes() {
    let cases = [
        (Ok("FullLanguage"), Status::Pass, "FullLanguage"),
        (
            Ok("ConstrainedLanguage"),
            Status::Warn,
            "ConstrainedLanguage",
        ),
        (Ok("NoLanguage"), Status::Warn, "NoLanguage"),
        (Err(anyhow::anyhow!("timed out")), Status::Warn, "unknown"),
    ];
    for (answer, status, title_part) in cases {
        let finding = language_mode_finding(answer.map(str::to_string));
        assert_eq!(finding.status, status, "{title_part}");
        assert!(finding.title.contains(title_part), "{}", finding.title);
    }
}

#[test]
fn macos_12_and_older_get_a_warning_about_inventory() {
    let cases = [
        (Some("11.7.10"), Status::Warn),
        (Some("12.7.6"), Status::Warn),
        (Some("13.0"), Status::Pass),
        (Some("26.1"), Status::Pass),
        (None, Status::Warn),
    ];
    for (version, status) in cases {
        let parsed = version.map(|text| text.parse().unwrap());
        assert_eq!(
            macos_version_finding(parsed.as_ref()).status,
            status,
            "{version:?}"
        );
    }
}

#[tokio::test]
async fn the_platform_check_covers_what_only_this_os_has() {
    let expected: &[Code] = if cfg!(target_os = "windows") {
        &[Code::PowershellLanguageMode]
    } else if cfg!(target_os = "macos") {
        &[Code::MacosVersion]
    } else {
        &[]
    };
    let found: Vec<_> = check_platform().await.iter().map(|f| f.code).collect();
    assert_eq!(found, expected);
}
