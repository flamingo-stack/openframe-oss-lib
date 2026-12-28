use std::path::Path;

use super::*;
use crate::doctor::Code;
use crate::logging::log_parser::parse_log_line;

fn finding(status: Status) -> Finding {
    match status {
        Status::Pass => Finding::pass(Code::Admin, "Admin privileges"),
        Status::Info => Finding::info(Code::Config, "Awaiting authentication", "Run auth."),
        Status::Warn => Finding::warn(Code::Tcp, "TCP acme:443", "Check the firewall."),
        Status::Fail => Finding::fail(Code::DiskSpace, "Disk: 12 MB free", "Free some space."),
    }
}

fn report(command: &'static str, statuses: &[Status]) -> DoctorReport {
    DoctorReport::new(command, statuses.iter().copied().map(finding).collect())
}

#[test]
fn only_a_failed_check_makes_the_command_exit_1() {
    let cases: [(&[Status], i32); 4] = [
        (&[], 0),
        (&[Status::Pass, Status::Info], 0),
        (&[Status::Warn, Status::Pass], 0),
        (&[Status::Fail, Status::Warn, Status::Pass], 1),
    ];
    for (statuses, code) in cases {
        assert_eq!(report("doctor", statuses).exit_code(), code, "{statuses:?}");
    }
}

#[test]
fn a_repaired_finding_is_replaced_and_a_check_that_did_not_run_is_not_added() {
    let mut report = report("auth", &[Status::Pass, Status::Warn]);
    report.update(vec![
        Finding::pass(Code::Tcp, "TCP acme:443"),
        Finding::warn(Code::DotnetFramework, "Not checked by auth", "x"),
    ]);
    let codes: Vec<_> = report.findings.iter().map(|f| (f.code, f.status)).collect();
    assert_eq!(
        codes,
        [(Code::Admin, Status::Pass), (Code::Tcp, Status::Pass)]
    );
    assert_eq!(report.status, Status::Pass);
}

#[test]
fn the_text_shows_each_finding_with_its_advice_on_the_next_line() {
    let text = report(
        "install",
        &[Status::Pass, Status::Info, Status::Warn, Status::Fail],
    )
    .to_string();
    assert_eq!(
        text,
        "
OpenFrame Doctor \u{2014} openframe-client install

  [+] Admin privileges
  [i] Awaiting authentication (config)
      Run auth.
  [!] TCP acme:443 (tcp)
      Check the firewall.
  [x] Disk: 12 MB free (disk_space)
      Free some space.

Summary: 1 pass, 1 info, 1 warn, 1 fail
Next step: Fix the failed checks above, then run 'openframe-client install' again."
    );
}

#[test]
fn the_next_step_fits_the_command_and_the_worst_status() {
    let cases: [(&str, &[Status], &str); 9] = [
        ("auth", &[Status::Fail], "Nothing was saved."),
        (
            "doctor",
            &[Status::Fail],
            "Fix the failed checks above, then run 'openframe-client doctor' again.",
        ),
        (
            "doctor",
            &[Status::Warn],
            "Follow the advice above. No check",
        ),
        ("doctor", &[Status::Info], "Run auth."),
        ("doctor", &[Status::Warn, Status::Info], "Run auth."),
        ("doctor", &[Status::Pass], "None, all checks passed."),
        (
            "install",
            &[Status::Warn],
            "Follow the advice above: the warnings",
        ),
        (
            "install",
            &[Status::Warn, Status::Info],
            "Follow the advice above: the warnings",
        ),
        ("auth", &[Status::Info], "None, auth continues."),
    ];
    for (command, statuses, start) in cases {
        let next_step = report(command, statuses).next_step();
        assert!(
            next_step.starts_with(start),
            "{command} {statuses:?}: {next_step}"
        );
    }
}

#[test]
fn the_json_holds_the_run_and_each_finding() {
    let mut report = report("doctor", &[Status::Pass, Status::Warn]);
    report.created_at = "2026-12-23T10:00:00Z".parse().unwrap();
    report.findings[1].remediation = Some(crate::doctor::Remediation::InstallWebview2);

    let json: serde_json::Value = serde_json::from_str(&report.to_json()).unwrap();
    assert_eq!(
        json,
        serde_json::json!({
            "command": "doctor",
            "status": "warn",
            "client_version": env!("OPENFRAME_VERSION"),
            "created_at": "2026-12-23T10:00:00Z",
            "findings": [
                {"code": "admin", "status": "pass", "title": "Admin privileges"},
                {
                    "code": "tcp",
                    "status": "warn",
                    "title": "TCP acme:443",
                    "advice": "Check the firewall."
                }
            ]
        })
    );
}

/// The folders as a device has them: the logs and the secured folder lie in the data folder.
fn data_folder(root: &Path) -> DirectoryManager {
    DirectoryManager::with_custom_dirs(root.join("logs"), root.into(), root.join("secured"))
}

#[cfg(windows)]
#[test]
fn recording_removes_a_link_a_user_planted_and_writes_nothing_behind_it() {
    let dir = tempfile::tempdir().unwrap();
    let (root, outside) = (dir.path().join("root"), dir.path().join("outside"));
    std::fs::create_dir(&root).unwrap();
    std::fs::create_dir(&outside).unwrap();
    let logs = root.join("logs");
    let planted = std::process::Command::new("cmd")
        .args(["/c", "mklink", "/J"])
        .args([&logs, &outside])
        .status()
        .unwrap();
    assert!(planted.success());

    let doctor = report("doctor", &[Status::Warn]);
    doctor.record_in(&data_folder(&root), true).unwrap();

    assert_eq!(std::fs::read_dir(&outside).unwrap().count(), 0);
    let log = std::fs::read_to_string(logs.join("openframe.log")).unwrap();
    assert!(log.contains("code=tcp"), "{log}");
}

#[test]
fn recording_saves_the_report_and_logs_every_problem() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path();
    let directories = data_folder(root);
    let report = report(
        "auth",
        &[Status::Pass, Status::Info, Status::Warn, Status::Fail],
    );
    report.record_in(&directories, false).unwrap();
    assert_eq!(
        std::fs::read_dir(root).unwrap().count(),
        0,
        "nothing without admin rights"
    );

    report.record_in(&directories, true).unwrap();
    // A reinstall deletes the folders between two runs.
    std::fs::remove_dir_all(root.join("logs")).unwrap();
    report.record_in(&directories, true).unwrap();

    let saved = std::fs::read_to_string(root.join("secured").join(REPORT_FILE)).unwrap();
    assert_eq!(saved, report.to_json());

    let log = std::fs::read_to_string(root.join("logs/openframe.log")).unwrap();
    let logged: Vec<_> = log
        .lines()
        .map(|line| parse_log_line(line).expect("a line the log shipping can parse"))
        .map(|entry| (entry.level, entry.msg))
        .collect();
    let line = |level: &str, rest: &str| {
        (
            level.to_string(),
            format!("openframe::doctor::report: Doctor: {rest}"),
        )
    };
    assert_eq!(
        logged,
        [
            line(
                "INFO",
                r#"Awaiting authentication command="auth" code=config advice="Run auth.""#
            ),
            line(
                "WARN",
                r#"TCP acme:443 command="auth" code=tcp advice="Check the firewall.""#
            ),
            line(
                "ERROR",
                r#"Disk: 12 MB free command="auth" code=disk_space advice="Free some space.""#
            ),
        ]
    );
}
