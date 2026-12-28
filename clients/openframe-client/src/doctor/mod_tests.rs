use super::*;

/// The steps that ran when `failing` finds a problem of the given status and every other step passes.
async fn steps_run(failing: Step, status: Status) -> Vec<Step> {
    let steps = [Step::Arguments, Step::Admin, Step::DiskSpace, Step::Config];
    let mut ran = Vec::new();
    let findings = run_steps(&steps, async |step| {
        ran.push(step);
        if step == failing {
            vec![Finding::advised(status, Code::Config, "x", "y")]
        } else {
            vec![Finding::pass(Code::Config, "x")]
        }
    })
    .await;
    assert_eq!(findings.len(), ran.len());
    ran
}

#[tokio::test]
async fn only_failed_arguments_or_admin_rights_end_the_run() {
    let all = [Step::Arguments, Step::Admin, Step::DiskSpace, Step::Config];
    let cases = [
        (Step::Arguments, Status::Fail, &all[..1]),
        (Step::Admin, Status::Fail, &all[..2]),
        (Step::Admin, Status::Warn, &all[..]),
        (Step::DiskSpace, Status::Fail, &all[..]),
    ];
    for (failing, status, expected) in cases {
        assert_eq!(
            steps_run(failing, status).await,
            expected,
            "{failing:?} {status:?}"
        );
    }
}

/// Runs itself again in a process of its own, because an HTTP client reads the proxy variables once per process.
#[test]
fn doctor_probes_the_saved_host_and_goes_past_a_proxy() {
    const CHILD: &str = "OPENFRAME_TEST_DEAD_PROXY";
    if std::env::var_os(CHILD).is_none() {
        let child = std::process::Command::new(std::env::current_exe().unwrap())
            .args([
                "--exact",
                "doctor::tests::doctor_probes_the_saved_host_and_goes_past_a_proxy",
            ])
            .envs([(CHILD, "1"), ("HTTPS_PROXY", "http://127.0.0.1:9")])
            .env_remove("NO_PROXY")
            .env_remove("no_proxy")
            .output()
            .unwrap();
        let output = String::from_utf8_lossy(&child.stdout);
        assert!(
            child.status.success() && output.contains("1 passed"),
            "{output}"
        );
        return;
    }

    let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let host = server.local_addr().unwrap();
    let (connected, connections) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        for _connection in server.incoming() {
            connected.send(()).unwrap();
        }
    });
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    std::fs::create_dir_all(directories.secured_dir()).unwrap();
    std::fs::write(
        directories.secured_dir().join("initial_config.json"),
        format!(r#"{{"server_host":"https://{host}/"}}"#),
    )
    .unwrap();

    let findings = tokio::runtime::Runtime::new().unwrap().block_on(run_checks(
        Mode::Doctor,
        &[Step::Config, Step::Network],
        &directories,
    ));

    let codes: Vec<_> = findings.iter().map(|finding| finding.code).collect();
    assert_eq!(
        codes,
        [
            Code::Config,
            Code::Dns,
            Code::Tcp,
            Code::Tls,
            Code::Nats,
            Code::Proxy
        ]
    );
    assert_eq!(
        findings[4].status,
        Status::Fail,
        "a blocked NATS connection ends install and auth"
    );
    assert_eq!(
        connections.try_iter().count(),
        3,
        "TCP, TLS and NATS reach the host itself"
    );
}

#[tokio::test]
async fn a_host_that_does_not_resolve_ends_the_network_checks() {
    let dir = tempfile::tempdir().unwrap();
    // The port is out of range, so this fails without a DNS query.
    let params = InstallConfigParams {
        server_url: Some("127.0.0.1:99999".to_string()),
        ..Default::default()
    };
    let findings = run_checks(
        Mode::Auth(&params),
        &[Step::Network],
        &crate::test_support::directories(&dir),
    )
    .await;
    let found: Vec<_> = findings.iter().map(|f| (f.code, f.status)).collect();
    assert_eq!(found, [(Code::Dns, Status::Fail)]);
}

#[test]
fn the_checks_follow_the_agents_local_mode_and_a_release_build_has_none() {
    for local_mode in [true, false] {
        let expected = local_mode && cfg!(feature = "local-mode");
        let params = InstallConfigParams {
            local_mode,
            ..Default::default()
        };
        let dir = tempfile::tempdir().unwrap();
        let directories = crate::test_support::directories(&dir);
        directories.ensure_directories().unwrap();
        std::fs::write(
            directories.secured_dir().join("initial_config.json"),
            format!(r#"{{"server_host":"localhost","initial_key":"","local_mode":{local_mode}}}"#),
        )
        .unwrap();
        for mode in [Mode::Install(&params), Mode::Auth(&params), Mode::Doctor] {
            let command = mode.command();
            assert_eq!(is_local_mode(mode, &directories), expected, "{command}");
        }
    }
}

#[tokio::test]
async fn the_nats_check_trusts_the_saved_certificate_authority_only_in_local_mode() {
    use crate::test_support::{tls_server, After, SERVER_CERTIFICATE, TEST_CA_PATH};
    let host = tls_server(SERVER_CERTIFICATE, After::Status(401)).await;
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    directories.ensure_directories().unwrap();
    let config = serde_json::json!({
        "server_host": host,
        "initial_key": "",
        "local_mode": true,
        "local_ca_cert_path": TEST_CA_PATH,
    });
    std::fs::write(
        directories.secured_dir().join("initial_config.json"),
        config.to_string(),
    )
    .unwrap();

    let findings = run_checks(Mode::Doctor, &[Step::Config, Step::Network], &directories).await;

    let nats = findings.iter().find(|f| f.code == Code::Nats).unwrap();
    let expected = if cfg!(feature = "local-mode") {
        Status::Pass
    } else {
        Status::Fail
    };
    assert_eq!(nats.status, expected, "{:?}", nats.advice);
}

#[test]
fn each_command_checks_what_it_needs() {
    use Step::*;
    let params = InstallConfigParams::default();
    let cases: [(&str, Mode, &[Step]); 4] = [
        (
            "install",
            Mode::Install(&params),
            &[
                Arguments,
                Admin,
                Runtimes,
                Platform,
                BinDirectory,
                DiskSpace,
                DataDirectories,
                Network,
            ],
        ),
        (
            "package install",
            Mode::PackageInstall,
            &[Admin, BinDirectory, DiskSpace, DataDirectories],
        ),
        (
            "auth",
            Mode::Auth(&params),
            &[Arguments, Admin, Webview2, Platform, DiskSpace, Network],
        ),
        (
            "doctor",
            Mode::Doctor,
            &[Admin, Runtimes, Platform, Config, Network],
        ),
    ];
    for (name, mode, steps) in cases {
        assert_eq!(mode.steps(), steps, "{name}");
    }
}

#[test]
fn the_names_of_the_codes_stay() {
    for (code, name) in [
        (Code::Arguments, "arguments"),
        (Code::Admin, "admin"),
        (Code::Webview2, "webview2"),
        (Code::DotnetFramework, "dotnet_framework"),
        (Code::DirectoryWritable, "directory_writable"),
        (Code::DiskSpace, "disk_space"),
        (Code::PowershellLanguageMode, "powershell_language_mode"),
        (Code::MacosVersion, "macos_version"),
        (Code::Config, "config"),
        (Code::Dns, "dns"),
        (Code::Tcp, "tcp"),
        (Code::Tls, "tls"),
        (Code::Nats, "nats"),
        (Code::Proxy, "proxy"),
    ] {
        assert_eq!(code.to_string(), name);
        assert_eq!(serde_json::to_value(code).unwrap(), name);
    }
}
