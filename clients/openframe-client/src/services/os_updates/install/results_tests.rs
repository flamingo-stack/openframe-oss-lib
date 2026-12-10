use super::*;
use crate::services::os_updates::update::InstallResult;

const LCU: &str = "2071c0f7-f5d7-42b2-a704-1dd0f4ff4582:200";
const NET: &str = "6fec4991-24a9-485d-8eb8-841996b5d53b:200";
/// 2026-12-09T22:30:00Z: the command is accepted inside a 22:00–02:00 window.
const ACCEPTED: i64 = 1_796_855_400;

fn at(offset_minutes: i64) -> DateTime<Utc> {
    DateTime::from_timestamp(ACCEPTED, 0).unwrap() + TimeDelta::minutes(offset_minutes)
}

/// The backend's time is `offset_minutes` after the command was accepted, the device clock right.
fn clock(offset_minutes: i64) -> ClockReading {
    drifted(offset_minutes, 0)
}

fn drifted(offset_minutes: i64, drift_minutes: i64) -> ClockReading {
    ClockReading {
        now: at(offset_minutes),
        drift: TimeDelta::minutes(drift_minutes),
    }
}

fn command(identifiers: &[&str]) -> InstallCommand {
    InstallCommand {
        machine_id: "m".into(),
        request_id: "r-1".into(),
        identifiers: identifiers.iter().map(|text| text.to_string()).collect(),
        accepted_at: ACCEPTED as u64,
        start_before: None,
        may_restart: false,
        started: false,
    }
}

/// The window ends 150 minutes after the command was accepted.
fn windowed(identifiers: &[&str]) -> InstallCommand {
    InstallCommand {
        start_before: Some(at(150)),
        ..command(identifiers)
    }
}

fn id(text: &str) -> UpdateId {
    UpdateId::from_str(text).unwrap()
}

fn report(outcomes: &[(&str, InstallOutcome)], restart_required: bool) -> InstallReport {
    InstallReport {
        results: outcomes
            .iter()
            .map(|(text, outcome)| InstallResult {
                id: id(text),
                outcome: *outcome,
            })
            .collect(),
        restart_required,
    }
}

fn published(next: Next) -> Vec<(String, OsUpdateInstallOutcome, Option<String>)> {
    match next {
        Next::Publish(results) => results
            .into_iter()
            .map(|result| (result.identifier, result.outcome, result.error_code))
            .collect(),
        other => panic!("expected results, got {other:?}"),
    }
}

#[test]
fn every_update_gets_its_outcome_and_a_restart_comes_from_its_own_state() {
    let next = conclude(
        &command(&[LCU, NET]),
        Answer {
            installed: Ok(report(
                &[
                    (LCU, InstallOutcome::Installed),
                    (
                        NET,
                        InstallOutcome::Failed {
                            hresult: 0x8007_0002_u32 as i32,
                        },
                    ),
                ],
                true,
            )),
            states: Some(vec![
                (id(LCU), UpdateState::AwaitingRestart),
                (id(NET), UpdateState::Offered),
            ]),
        },
        clock(1),
    );

    assert_eq!(
        published(next),
        [
            (LCU.into(), OsUpdateInstallOutcome::RestartPending, None),
            (
                NET.into(),
                OsUpdateInstallOutcome::Failed,
                Some("0x80070002".into())
            ),
        ]
    );
}

#[test]
fn without_states_the_batch_restart_flag_decides() {
    let answer = |restart_required| Answer {
        installed: Ok(report(
            &[(LCU, InstallOutcome::Installed)],
            restart_required,
        )),
        states: None,
    };

    assert_eq!(
        published(conclude(&command(&[LCU]), answer(true), clock(1)))[0].1,
        OsUpdateInstallOutcome::RestartPending
    );
    assert_eq!(
        published(conclude(&command(&[LCU]), answer(false), clock(1)))[0].1,
        OsUpdateInstallOutcome::Installed
    );
}

#[test]
fn skips_and_bad_identifiers_fail_with_a_reason() {
    let cases = [
        (InstallOutcome::Skipped(Skip::AlreadyInstalled), None),
        (InstallOutcome::InstalledWithErrors { hresult: 5 }, None),
        (
            InstallOutcome::Skipped(Skip::NoLongerOffered),
            Some("NOT_OFFERED"),
        ),
        (
            InstallOutcome::Skipped(Skip::Excluded(Exclusion::LicenseNotAccepted)),
            Some("EXCLUDED_LICENSE_NOT_ACCEPTED"),
        ),
        (InstallOutcome::NeedsDownload, Some("NOT_DOWNLOADED")),
        (InstallOutcome::Unknown { hresult: -1 }, Some("0xFFFFFFFF")),
    ];
    for (outcome, code) in cases {
        let next = conclude(
            &command(&[LCU]),
            Answer {
                installed: Ok(report(&[(LCU, outcome)], false)),
                states: Some(Vec::new()),
            },
            clock(1),
        );
        assert_eq!(published(next)[0].2.as_deref(), code, "{outcome:?}");
    }

    let next = conclude(
        &command(&["not-an-id"]),
        Answer {
            installed: Ok(report(&[], false)),
            states: Some(Vec::new()),
        },
        clock(1),
    );
    assert_eq!(
        published(next),
        [(
            "not-an-id".into(),
            OsUpdateInstallOutcome::Failed,
            Some("INVALID_IDENTIFIER".into())
        )]
    );
}

#[test]
fn a_batch_the_window_stopped_is_not_started_and_says_why() {
    let next = conclude(
        &windowed(&[LCU, NET]),
        Answer {
            installed: Ok(report(
                &[
                    (LCU, InstallOutcome::Installed),
                    (NET, InstallOutcome::Skipped(Skip::StartBoundPassed)),
                ],
                false,
            )),
            states: Some(Vec::new()),
        },
        clock(151),
    );

    assert_eq!(
        published(next),
        [
            (LCU.into(), OsUpdateInstallOutcome::Installed, None),
            (
                NET.into(),
                OsUpdateInstallOutcome::NotStarted,
                Some("WINDOW_PASSED".into())
            ),
        ]
    );
}

#[test]
fn a_device_that_cannot_install_is_refused_or_tried_again() {
    let refused = |command: &InstallCommand, error, now| {
        conclude(
            command,
            Answer {
                installed: Err(error),
                states: None,
            },
            now,
        )
    };
    let codes = |next| {
        published(next)
            .into_iter()
            .map(|(_, outcome, code)| (outcome, code.unwrap()))
            .collect::<Vec<_>>()
    };

    assert_eq!(
        codes(refused(
            &command(&[LCU]),
            UpdateError::NotManageable(Vec::new()),
            clock(1)
        )),
        [(OsUpdateInstallOutcome::Failed, "NOT_MANAGEABLE".into())]
    );
    assert_eq!(
        refused(&command(&[LCU]), UpdateError::RestartPending, clock(1)),
        Next::RestartFirst
    );
    for error in [
        UpdateError::Busy,
        UpdateError::WindowsBusy,
        UpdateError::Unreadable,
        UpdateError::StillRunning,
        UpdateError::Internal,
    ] {
        assert_eq!(
            refused(&windowed(&[LCU]), error, clock(150)),
            Next::RetryLater,
            "what the command ends with is asked from Windows first"
        );
    }
}

#[test]
fn an_update_windows_was_never_asked_to_install_is_not_started() {
    for (skip, reason) in [
        (Skip::RestartFirst, "RESTART_FIRST"),
        (Skip::NotAttempted, "NOT_ATTEMPTED"),
    ] {
        let next = conclude(
            &command(&[LCU]),
            Answer {
                installed: Ok(report(&[(LCU, InstallOutcome::Skipped(skip))], false)),
                states: Some(Vec::new()),
            },
            clock(1),
        );
        assert_eq!(
            published(next),
            [(
                LCU.into(),
                OsUpdateInstallOutcome::NotStarted,
                Some(reason.into())
            )]
        );
    }
}

#[test]
fn an_install_windows_could_not_explain_is_what_its_state_says() {
    for (state, outcome) in [
        (UpdateState::Installed, OsUpdateInstallOutcome::Installed),
        (
            UpdateState::AwaitingRestart,
            OsUpdateInstallOutcome::RestartPending,
        ),
        (UpdateState::Offered, OsUpdateInstallOutcome::Failed),
    ] {
        let next = conclude(
            &command(&[LCU]),
            Answer {
                installed: Ok(report(
                    &[(LCU, InstallOutcome::Unknown { hresult: -1 })],
                    true,
                )),
                states: Some(vec![(id(LCU), state)]),
            },
            clock(1),
        );
        assert_eq!(published(next)[0].1, outcome);
    }
}

#[test]
fn a_command_starts_only_inside_its_window_by_the_backends_time() {
    let windowed = windowed(&[LCU]);

    assert_eq!(start_refused(&windowed, clock(1)), None);
    assert_eq!(start_refused(&windowed, clock(149)), None);
    assert_eq!(start_refused(&windowed, clock(150)), Some("WINDOW_PASSED"));
    assert_eq!(
        start_refused(&windowed, clock(7 * 24 * 60 - 60)),
        Some("WINDOW_PASSED"),
        "a week later, an hour before the same time of day"
    );

    let now_command = command(&[LCU]);
    assert_eq!(start_refused(&now_command, clock(179)), None);
    assert_eq!(
        start_refused(&now_command, clock(180)),
        Some("ANSWER_TIMEOUT")
    );
}

#[test]
fn a_drift_up_to_an_hour_matters_only_at_the_end_of_the_window_where_the_backends_time_decides() {
    let windowed = windowed(&[LCU]);
    for drift in [-60, -40, 40, 60] {
        assert_eq!(
            start_refused(&windowed, drifted(149, drift)),
            None,
            "{drift}"
        );
        assert_eq!(
            start_refused(&windowed, drifted(150, drift)),
            Some("WINDOW_PASSED"),
            "{drift}"
        );
    }
}

#[test]
fn a_drift_over_an_hour_either_way_starts_nothing_even_inside_the_window() {
    for drift in [-61, 61, 10 * 24 * 60] {
        for command in [windowed(&[LCU]), command(&[LCU])] {
            assert_eq!(
                start_refused(&command, drifted(1, drift)),
                Some("DEVICE_CLOCK_WRONG"),
                "{drift}"
            );
        }
    }
}

#[test]
fn the_start_bound_is_the_window_or_without_one_the_answer_timeout() {
    assert_eq!(start_bound(&windowed(&[LCU])), at(150));
    assert_eq!(start_bound(&command(&[LCU])), at(180));
    let long_window = InstallCommand {
        start_before: Some(at(600)),
        ..command(&[LCU])
    };
    assert_eq!(start_bound(&long_window), at(600));
}

#[test]
fn only_parsable_identifiers_are_asked_about() {
    assert_eq!(parsed(&command(&[LCU, "bad", NET])), [id(LCU), id(NET)]);
}
