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
        (Code::Websocket, "websocket"),
        (Code::Proxy, "proxy"),
    ] {
        assert_eq!(code.to_string(), name);
        assert_eq!(serde_json::to_value(code).unwrap(), name);
    }
}
