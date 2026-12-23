use super::*;
use crate::doctor::Code;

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
fn only_a_failed_check_fails_the_report() {
    let cases: [(&[Status], bool); 4] = [
        (&[], false),
        (&[Status::Pass, Status::Info], false),
        (&[Status::Warn, Status::Pass], false),
        (&[Status::Fail, Status::Warn, Status::Pass], true),
    ];
    for (statuses, failed) in cases {
        assert_eq!(report("doctor", statuses).failed(), failed, "{statuses:?}");
    }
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
    let cases = [
        ("auth", Status::Fail, "Nothing was saved."),
        (
            "doctor",
            Status::Fail,
            "Fix the failed checks above, then run 'openframe-client doctor' again.",
        ),
        ("doctor", Status::Warn, "The agent can work"),
        ("doctor", Status::Info, "Run auth."),
        ("doctor", Status::Pass, "None, all checks passed."),
        ("install", Status::Warn, "None, install continues, but"),
        ("auth", Status::Info, "None, auth continues."),
    ];
    for (command, worst, start) in cases {
        let next_step = report(command, &[Status::Pass, worst]).next_step();
        assert!(
            next_step.starts_with(start),
            "{command} {worst:?}: {next_step}"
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
