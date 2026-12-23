use std::cell::Cell;
use std::time::{Duration, Instant};

use super::super::fake::{
    error, id, offered, succeeded, with, FakeSession, World, DISK_FULL, LCU, NET, SSU,
};
use super::super::Exclusion;
use super::*;
use crate::utils::in_progress::InProgress;

struct Run {
    session: FakeSession,
    installs: InProgress,
    take_over: bool,
    refuse_after: Option<usize>,
    deadline: Instant,
}

impl Run {
    fn new(world: World) -> Self {
        Self {
            session: FakeSession(std::sync::Arc::new(std::sync::Mutex::new(world))),
            installs: InProgress::default(),
            take_over: true,
            refuse_after: None,
            deadline: Instant::now() + Duration::from_secs(60 * 60),
        }
    }

    fn install(&self, ids: &[&str], accept_eula: bool) -> Result<InstallReport, UpdateError> {
        let begun = Cell::new(0);
        let begin = || {
            let installing = self.installs.begin();
            begun.set(begun.get() + 1);
            assert!(self.installs.view().is_active());
            match self.refuse_after {
                Some(allowed) if begun.get() > allowed => None,
                _ => Some(installing),
            }
        };
        let ids: Vec<UpdateId> = ids.iter().map(|text| id(text)).collect();
        let mut session = self.session.clone();
        let report = install(
            &mut session,
            &ids,
            accept_eula,
            &|| self.take_over,
            &begin,
            self.deadline,
        );
        assert!(
            !self.installs.view().is_active(),
            "the install mark outlived the step"
        );
        report
    }

    fn outcomes(&self, ids: &[&str]) -> Vec<InstallOutcome> {
        let report = self.install(ids, false).unwrap();
        report.results.into_iter().map(|r| r.outcome).collect()
    }

    fn outcomes_with_eula(&self, ids: &[&str]) -> Vec<InstallOutcome> {
        let report = self.install(ids, true).unwrap();
        report.results.into_iter().map(|r| r.outcome).collect()
    }

    fn world(&self) -> std::sync::MutexGuard<'_, World> {
        self.session.world()
    }
}

fn world(updates: Vec<Found>) -> World {
    World {
        updates,
        ..World::default()
    }
}

fn skipped(skip: Skip) -> InstallOutcome {
    InstallOutcome::Skipped(skip)
}

#[test]
fn offered_updates_install_in_one_batch_and_every_id_answers_in_order() {
    let run = Run::new(world(vec![offered(LCU), offered(NET)]));

    let report = run.install(&[NET, LCU], false).unwrap();

    assert_eq!(
        report,
        InstallReport {
            results: vec![
                InstallResult {
                    id: id(NET),
                    outcome: InstallOutcome::Installed
                },
                InstallResult {
                    id: id(LCU),
                    outcome: InstallOutcome::Installed
                },
            ],
            restart_required: false,
        }
    );
    assert_eq!(run.world().installs, vec![vec![id(NET), id(LCU)]]);
}

#[test]
fn what_may_not_be_installed_is_skipped_with_its_reason_and_never_reaches_windows() {
    let ids = [
        "a0000000-0000-0000-0000-000000000000:1",
        "b0000000-0000-0000-0000-000000000000:1",
        "c0000000-0000-0000-0000-000000000000:1",
        "d0000000-0000-0000-0000-000000000000:1",
        "e0000000-0000-0000-0000-000000000000:1",
        "f0000000-0000-0000-0000-000000000000:1",
        "a1000000-0000-0000-0000-000000000000:1",
        "a2000000-0000-0000-0000-000000000000:1",
        "a3000000-0000-0000-0000-000000000000:1",
        "a4000000-0000-0000-0000-000000000000:1",
    ];
    use crate::platform::os_updates::windows::UpdateType;
    let run = Run::new(world(vec![
        with(offered(ids[0]), |f| f.is_installed = true),
        with(offered(ids[1]), |f| f.update.reboot_required = true),
        with(offered(ids[2]), |f| f.is_hidden = true),
        with(offered(ids[3]), |f| {
            f.update.update_type = Some(UpdateType::Driver)
        }),
        with(offered(ids[4]), |f| {
            f.update.kb_article_ids = vec!["2267602".into()]
        }),
        with(offered(ids[5]), |f| {
            f.update.categories = vec![crate::platform::os_updates::windows::fixtures::category(
                "3689bdc8-b205-4af4-8d4a-a63924c5e9d5",
            )]
        }),
        with(offered(ids[6]), |f| f.update.browse_only = true),
        with(offered(ids[7]), |f| f.update.can_request_user_input = true),
        with(offered(ids[8]), |f| f.update.eula_accepted = false),
    ]));

    let outcomes = run.outcomes(&ids);

    assert_eq!(
        outcomes,
        vec![
            skipped(Skip::AlreadyInstalled),
            skipped(Skip::RestartFirst),
            skipped(Skip::Hidden),
            skipped(Skip::Excluded(Exclusion::Driver)),
            skipped(Skip::Excluded(Exclusion::Definition)),
            skipped(Skip::Excluded(Exclusion::Upgrade)),
            skipped(Skip::Excluded(Exclusion::Optional)),
            skipped(Skip::Excluded(Exclusion::NeedsUserInput)),
            skipped(Skip::Excluded(Exclusion::LicenseNotAccepted)),
            skipped(Skip::NoLongerOffered),
        ]
    );
    assert!(run.world().installs.is_empty());
    assert!(run.world().downloads.is_empty());
}

#[test]
fn a_licence_is_accepted_only_when_the_order_says_so() {
    let run = Run::new(world(vec![with(offered(LCU), |f| {
        f.update.eula_accepted = false
    })]));

    let report = run.install(&[LCU], true).unwrap();

    assert_eq!(report.results[0].outcome, InstallOutcome::Installed);
    assert_eq!(run.world().accepted, vec![id(LCU)]);
}

#[test]
fn a_licence_windows_refuses_to_accept_fails_that_update_only() {
    let run = Run::new(World {
        eula_error: Some(error(0x8024_0001_u32 as i32)),
        ..world(vec![
            with(offered(LCU), |f| f.update.eula_accepted = false),
            offered(NET),
        ])
    });

    let outcomes: Vec<_> = run
        .install(&[LCU, NET], true)
        .unwrap()
        .results
        .into_iter()
        .map(|r| r.outcome)
        .collect();

    assert_eq!(
        outcomes,
        vec![
            InstallOutcome::Failed {
                hresult: 0x8024_0001_u32 as i32
            },
            InstallOutcome::Installed
        ]
    );
    assert_eq!(run.world().installs, vec![vec![id(NET)]]);
}

#[test]
fn what_is_not_downloaded_is_downloaded_online_first() {
    let run = Run::new(world(vec![
        with(offered(LCU), |f| f.update.is_downloaded = false),
        offered(NET),
    ]));

    let outcomes = run.outcomes(&[LCU, NET]);

    assert_eq!(outcomes, vec![InstallOutcome::Installed; 2]);
    let world = run.world();
    assert_eq!(world.downloads, vec![vec![id(LCU)]]);
    assert!(world.searches.contains(&(vec![id(LCU)], Source::Online)));
    assert_eq!(world.installs, vec![vec![id(LCU), id(NET)]]);
}

#[test]
fn an_update_that_did_not_download_stays_out_of_the_batch_and_says_why() {
    let run = Run::new(World {
        download_fails: vec![id(LCU)],
        ..world(vec![
            with(offered(LCU), |f| f.update.is_downloaded = false),
            offered(NET),
        ])
    });

    let outcomes = run.outcomes(&[LCU, NET]);

    assert_eq!(
        outcomes,
        vec![
            InstallOutcome::Failed { hresult: DISK_FULL },
            InstallOutcome::Installed
        ]
    );
    assert_eq!(run.world().installs, vec![vec![id(NET)]]);
}

#[test]
fn a_revision_the_online_search_no_longer_finds_does_not_stop_the_other_downloads() {
    let run = Run::new(World {
        online_missing: vec![id(LCU)],
        ..world(vec![
            with(offered(LCU), |f| f.update.is_downloaded = false),
            with(offered(NET), |f| f.update.is_downloaded = false),
        ])
    });

    let outcomes = run.outcomes(&[LCU, NET]);

    assert_eq!(
        outcomes,
        vec![
            InstallOutcome::Skipped(Skip::NoLongerOffered),
            InstallOutcome::Installed
        ]
    );
    assert_eq!(run.world().downloads, vec![vec![id(NET)]]);
}

#[test]
fn a_failed_online_search_leaves_the_update_to_download_later_and_installs_the_rest() {
    let run = Run::new(World {
        online_fails: true,
        ..world(vec![
            with(offered(LCU), |f| f.update.is_downloaded = false),
            offered(NET),
        ])
    });

    let outcomes = run.outcomes(&[LCU, NET]);

    assert_eq!(
        outcomes,
        vec![
            InstallOutcome::Failed { hresult: -1 },
            InstallOutcome::Installed
        ]
    );
    assert!(run.world().downloads.is_empty());
}

#[test]
fn an_exclusive_update_goes_first_and_alone_then_the_rest() {
    let run = Run::new(world(vec![
        offered(LCU),
        with(offered(SSU), |f| f.update.requires_exclusive_install = true),
        offered(NET),
    ]));

    let outcomes = run.outcomes(&[LCU, SSU, NET]);

    assert_eq!(outcomes, vec![InstallOutcome::Installed; 3]);
    let world = run.world();
    assert_eq!(world.installs, vec![vec![id(SSU)], vec![id(LCU), id(NET)]]);
    let cache_searches: Vec<_> = world
        .searches
        .iter()
        .filter(|(_, source)| *source == Source::Cache)
        .map(|(ids, _)| ids.clone())
        .collect();
    assert_eq!(
        cache_searches.last().unwrap(),
        &vec![id(LCU), id(NET)],
        "the batch after the exclusive one asks only for what is left"
    );
}

#[test]
fn a_restart_after_a_batch_stops_the_install_and_the_rest_waits_for_it() {
    let run = Run::new(World {
        results: [(
            id(SSU),
            Attempt {
                reboot_required: true,
                ..succeeded()
            },
        )]
        .into(),
        ..world(vec![
            offered(LCU),
            with(offered(SSU), |f| f.update.requires_exclusive_install = true),
        ])
    });

    let report = run.install(&[LCU, SSU], false).unwrap();

    assert!(report.restart_required);
    assert_eq!(
        report.results.iter().map(|r| r.outcome).collect::<Vec<_>>(),
        vec![skipped(Skip::RestartFirst), InstallOutcome::Installed]
    );
    assert_eq!(run.world().installs.len(), 1);
}

#[test]
fn a_restart_the_whole_batch_asks_for_is_reported() {
    let run = Run::new(World {
        batch_reboot: true,
        ..world(vec![offered(LCU)])
    });

    let report = run.install(&[LCU], false).unwrap();

    assert!(report.restart_required);
    assert_eq!(report.results[0].outcome, InstallOutcome::Installed);
}

#[test]
fn windows_wanting_a_restart_before_anything_installed_is_a_pending_restart_not_a_reason_to_restart(
) {
    let run = Run::new(World {
        restart_first: true,
        ..world(vec![offered(LCU), offered(NET)])
    });

    assert!(matches!(
        run.install(&[LCU, NET], false),
        Err(UpdateError::RestartPending)
    ));
}

#[test]
fn each_answer_of_windows_becomes_an_outcome() {
    let attempt = |result, hresult| Attempt {
        result,
        hresult,
        reboot_required: false,
    };
    let cases = [
        (
            attempt(Some(OperationResult::SucceededWithErrors), 7),
            InstallOutcome::InstalledWithErrors { hresult: 7 },
        ),
        (
            attempt(Some(OperationResult::Failed), 9),
            InstallOutcome::Failed { hresult: 9 },
        ),
        (
            attempt(Some(OperationResult::Failed), WU_E_UH_NEEDANOTHERDOWNLOAD),
            InstallOutcome::NeedsDownload,
        ),
        (
            attempt(Some(OperationResult::Aborted), 11),
            InstallOutcome::Aborted { hresult: 11 },
        ),
        (
            attempt(Some(OperationResult::NotStarted), 0),
            skipped(Skip::NotAttempted),
        ),
        (
            attempt(Some(OperationResult::InProgress), 0),
            skipped(Skip::NotAttempted),
        ),
        (attempt(None, 0), skipped(Skip::NotAttempted)),
    ];
    for (attempt, expected) in cases {
        let run = Run::new(World {
            results: [(id(LCU), attempt)].into(),
            ..world(vec![offered(LCU)])
        });

        assert_eq!(run.outcomes(&[LCU]), vec![expected], "{attempt:?}");
    }
}

#[test]
fn windows_installing_something_else_is_a_busy_answer_to_retry() {
    for hresult in [WU_E_OPERATIONINPROGRESS, WU_E_INSTALL_NOT_ALLOWED] {
        let refused_call = Run::new(World {
            install_error: Some(error(hresult)),
            ..world(vec![offered(LCU)])
        });
        let refused_update = Run::new(World {
            results: [(
                id(LCU),
                Attempt {
                    result: Some(OperationResult::Failed),
                    hresult,
                    reboot_required: false,
                },
            )]
            .into(),
            ..world(vec![offered(LCU)])
        });

        for run in [refused_call, refused_update] {
            assert!(matches!(
                run.install(&[LCU], false),
                Err(UpdateError::WindowsBusy)
            ));
        }
    }
}

#[test]
fn a_failed_install_call_fails_its_batch_and_leaves_the_rest_not_attempted() {
    let run = Run::new(World {
        install_error: Some(error(0x8024_2016_u32 as i32)),
        ..world(vec![
            offered(LCU),
            with(offered(SSU), |f| f.update.requires_exclusive_install = true),
        ])
    });

    let outcomes = run.outcomes(&[LCU, SSU]);

    assert_eq!(
        outcomes,
        vec![
            skipped(Skip::NotAttempted),
            InstallOutcome::Failed {
                hresult: 0x8024_2016_u32 as i32
            }
        ]
    );
}

#[test]
fn a_device_that_is_not_manageable_or_waits_for_a_restart_is_refused_before_any_search() {
    use crate::platform::os_updates::windows::NotManageableReason::{Mdm, Unreadable};
    let cases: [(Manageability, RebootPending, &str); 5] = [
        (
            Manageability::NotManageable {
                reasons: vec![Unreadable, Mdm],
            },
            RebootPending::No,
            "NotManageable([Unreadable, Mdm])",
        ),
        (
            Manageability::NotManageable {
                reasons: vec![Unreadable],
            },
            RebootPending::No,
            "Unreadable",
        ),
        (
            Manageability::Manageable,
            RebootPending::Yes,
            "RestartPending",
        ),
        (
            Manageability::Manageable,
            RebootPending::Unknown,
            "Unreadable",
        ),
        (
            Manageability::NotManageable { reasons: vec![Mdm] },
            RebootPending::Yes,
            "NotManageable([Mdm])",
        ),
    ];
    for (manageability, reboot_pending, expected) in cases {
        let mut world = world(vec![offered(LCU)]);
        world.gate.manageability = manageability;
        world.gate.reboot_pending = reboot_pending;
        let run = Run::new(world);

        let error = run.install(&[LCU], false).unwrap_err();

        assert_eq!(format!("{error:?}"), expected);
        assert!(run.world().searches.is_empty());
    }
}

#[test]
fn a_failed_first_search_is_a_windows_error() {
    let run = Run::new(World {
        find_errors: vec![Some(error(-5))],
        ..world(vec![offered(LCU)])
    });

    assert!(matches!(
        run.install(&[LCU], false),
        Err(UpdateError::Windows(_))
    ));
}

#[test]
fn a_search_that_fails_after_a_batch_keeps_what_was_installed() {
    let run = Run::new(World {
        find_errors: vec![None, None, Some(error(-5))],
        ..world(vec![
            offered(LCU),
            with(offered(SSU), |f| f.update.requires_exclusive_install = true),
        ])
    });

    let outcomes = run.outcomes(&[LCU, SSU]);

    assert_eq!(
        outcomes,
        vec![skipped(Skip::NotAttempted), InstallOutcome::Installed]
    );
}

#[test]
fn an_agent_restart_asked_before_the_first_install_makes_the_step_busy() {
    let mut run = Run::new(world(vec![offered(LCU)]));
    run.refuse_after = Some(0);

    assert!(matches!(run.install(&[LCU], false), Err(UpdateError::Busy)));
    assert!(run.world().installs.is_empty());
}

#[test]
fn an_agent_restart_asked_between_batches_stops_after_the_running_one() {
    let mut run = Run::new(world(vec![
        offered(LCU),
        with(offered(SSU), |f| f.update.requires_exclusive_install = true),
    ]));
    run.refuse_after = Some(1);

    let outcomes = run.outcomes(&[LCU, SSU]);

    assert_eq!(
        outcomes,
        vec![skipped(Skip::NotAttempted), InstallOutcome::Installed]
    );
    assert_eq!(run.world().installs.len(), 1);
}

#[test]
fn states_come_from_windows_by_id() {
    let gone = "99999999-2222-3333-4444-555555555555:1";
    let run = Run::new(world(vec![
        with(offered(LCU), |f| f.is_installed = true),
        with(offered(SSU), |f| {
            f.is_installed = true;
            f.update.reboot_required = true;
        }),
        with(offered(NET), |f| f.is_hidden = true),
        offered("44444444-2222-3333-4444-555555555555:1"),
    ]));
    let ids: Vec<UpdateId> = [
        LCU,
        SSU,
        NET,
        "44444444-2222-3333-4444-555555555555:1",
        gone,
    ]
    .iter()
    .map(|text| id(text))
    .collect();

    let states = states(&mut run.session.clone(), &ids).unwrap();

    assert_eq!(
        states
            .into_iter()
            .map(|(_, state)| state)
            .collect::<Vec<_>>(),
        vec![
            UpdateState::Installed,
            UpdateState::AwaitingRestart,
            UpdateState::Hidden,
            UpdateState::Offered,
            UpdateState::Absent,
        ]
    );
    assert_eq!(run.world().searches, vec![(ids, Source::Cache)]);
}

#[test]
fn no_ids_install_nothing() {
    let run = Run::new(world(vec![offered(LCU)]));

    let report = run.install(&[], false).unwrap();

    assert!(report.results.is_empty());
    assert!(!report.restart_required);
    assert!(run.world().installs.is_empty());
}

#[test]
fn when_no_licence_can_be_accepted_nothing_is_installed() {
    let run = Run::new(World {
        eula_error: Some(error(5)),
        ..world(vec![
            with(offered(LCU), |f| f.update.eula_accepted = false),
            with(offered(NET), |f| f.update.eula_accepted = false),
        ])
    });

    let outcomes = run.outcomes_with_eula(&[LCU, NET]);

    assert_eq!(outcomes, vec![InstallOutcome::Failed { hresult: 5 }; 2]);
    assert!(run.world().installs.is_empty());
}

#[test]
fn a_batch_windows_refuses_only_in_part_keeps_what_installed() {
    let busy = Attempt {
        result: Some(OperationResult::Failed),
        hresult: WU_E_INSTALL_NOT_ALLOWED,
        reboot_required: false,
    };
    let run = Run::new(World {
        results: [(id(NET), busy)].into(),
        ..world(vec![offered(LCU), offered(NET)])
    });

    assert_eq!(
        run.outcomes(&[LCU, NET]),
        vec![
            InstallOutcome::Installed,
            InstallOutcome::Failed {
                hresult: WU_E_INSTALL_NOT_ALLOWED
            }
        ]
    );
}

#[test]
fn a_busy_answer_for_the_updates_of_the_second_batch_keeps_the_first() {
    let run = Run::new(world(vec![
        offered(LCU),
        with(offered(SSU), |f| f.update.requires_exclusive_install = true),
    ]));
    let session = run.session.clone();
    let begin = || {
        if session.world().installs.len() == 1 {
            session.world().results.insert(
                id(LCU),
                Attempt {
                    result: Some(OperationResult::Failed),
                    hresult: WU_E_INSTALL_NOT_ALLOWED,
                    reboot_required: false,
                },
            );
        }
        Some(run.installs.begin())
    };

    let report = install(
        &mut run.session.clone(),
        &[id(LCU), id(SSU)],
        false,
        &|| true,
        &begin,
        run.deadline,
    )
    .unwrap();

    assert_eq!(
        report.results.iter().map(|r| r.outcome).collect::<Vec<_>>(),
        vec![skipped(Skip::NotAttempted), InstallOutcome::Installed]
    );
}

#[test]
fn windows_busy_on_the_second_batch_keeps_the_first_and_leaves_the_rest() {
    let run = Run::new(world(vec![
        offered(LCU),
        with(offered(SSU), |f| f.update.requires_exclusive_install = true),
    ]));
    let session = run.session.clone();
    let begin = || {
        if session.world().installs.len() == 1 {
            session.world().install_error = Some(error(WU_E_INSTALL_NOT_ALLOWED));
        }
        Some(run.installs.begin())
    };

    let report = install(
        &mut run.session.clone(),
        &[id(LCU), id(SSU)],
        false,
        &|| true,
        &begin,
        run.deadline,
    )
    .unwrap();

    assert_eq!(
        report.results.iter().map(|r| r.outcome).collect::<Vec<_>>(),
        vec![skipped(Skip::NotAttempted), InstallOutcome::Installed]
    );
    assert!(!report.restart_required);
}

#[test]
fn windows_wanting_a_restart_before_the_second_batch_keeps_the_first() {
    let run = Run::new(world(vec![
        offered(LCU),
        with(offered(SSU), |f| f.update.requires_exclusive_install = true),
    ]));
    let session = run.session.clone();
    let begin = || {
        if session.world().installs.len() == 1 {
            session.world().restart_first = true;
        }
        Some(run.installs.begin())
    };

    let report = install(
        &mut run.session.clone(),
        &[id(LCU), id(SSU)],
        false,
        &|| true,
        &begin,
        run.deadline,
    )
    .unwrap();

    assert!(report.restart_required);
    assert_eq!(
        report.results.iter().map(|r| r.outcome).collect::<Vec<_>>(),
        vec![skipped(Skip::RestartFirst), InstallOutcome::Installed]
    );
}

#[test]
fn a_failed_install_call_asks_windows_what_it_did() {
    let run = Run::new(World {
        install_error_after: Some(error(-7)),
        results: [(
            id(LCU),
            Attempt {
                reboot_required: true,
                ..succeeded()
            },
        )]
        .into(),
        ..world(vec![offered(LCU), offered(NET)])
    });

    let report = run.install(&[LCU, NET], false).unwrap();

    assert!(report.restart_required);
    assert_eq!(
        report.results.iter().map(|r| r.outcome).collect::<Vec<_>>(),
        vec![InstallOutcome::Installed; 2]
    );
}

#[test]
fn a_failed_install_windows_cannot_explain_is_unknown_and_assumes_a_restart() {
    let run = Run::new(World {
        install_error_after: Some(error(-7)),
        find_errors: vec![None, None, Some(error(-8)), Some(error(-9))],
        ..world(vec![offered(LCU), offered(NET)])
    });

    let report = run.install(&[LCU, NET], false).unwrap();

    assert!(report.restart_required);
    assert_eq!(
        report.results.iter().map(|r| r.outcome).collect::<Vec<_>>(),
        vec![InstallOutcome::Unknown { hresult: -7 }; 2]
    );
}

#[test]
fn a_failed_install_windows_explains_on_the_second_ask_is_read_from_it() {
    let run = Run::new(World {
        install_error_after: Some(error(-7)),
        find_errors: vec![None, None, Some(error(-8))],
        ..world(vec![offered(LCU)])
    });

    let report = run.install(&[LCU], false).unwrap();

    assert_eq!(report.results[0].outcome, InstallOutcome::Installed);
}

#[test]
fn a_failed_install_call_that_did_nothing_fails_its_batch() {
    let run = Run::new(World {
        install_error: Some(error(-7)),
        ..world(vec![offered(LCU)])
    });

    let report = run.install(&[LCU], false).unwrap();

    assert!(!report.restart_required);
    assert_eq!(
        report.results[0].outcome,
        InstallOutcome::Failed { hresult: -7 }
    );
}

#[test]
fn a_licence_accepted_before_the_agent_restart_is_asked_installs_nothing() {
    let mut run = Run::new(world(vec![with(offered(LCU), |f| {
        f.update.eula_accepted = false
    })]));
    run.refuse_after = Some(0);

    assert!(matches!(run.install(&[LCU], true), Err(UpdateError::Busy)));
    assert_eq!(run.world().accepted, vec![id(LCU)]);
    assert!(run.world().installs.is_empty());
}

#[test]
fn the_gate_is_read_first() {
    let run = Run::new(world(vec![offered(LCU)]));

    run.install(&[LCU], false).unwrap();

    assert_eq!(run.world().gate_reads, [0], "no search before the gate");
}

#[test]
fn no_batch_starts_once_the_install_limit_passed() {
    let mut run = Run::new(world(vec![
        offered(LCU),
        with(offered(SSU), |f| f.update.requires_exclusive_install = true),
    ]));
    run.deadline = Instant::now() + Duration::from_millis(50);
    let (release, hold) = std::sync::mpsc::channel();
    run.world().install_hold = Some(hold);
    let releases = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(200));
        release.send(()).unwrap();
    });

    let outcomes = run.outcomes(&[LCU, SSU]);

    releases.join().unwrap();
    assert_eq!(
        outcomes,
        vec![skipped(Skip::StartBoundPassed), InstallOutcome::Installed]
    );
    assert_eq!(run.world().installs.len(), 1);
}

#[test]
fn a_users_pause_does_not_hide_the_updates_from_an_install() {
    let mut paused = world(vec![offered(LCU)]);
    paused.paused = true;
    let run = Run::new(paused);

    assert_eq!(run.outcomes(&[LCU]), vec![InstallOutcome::Installed]);
}

#[test]
fn a_pause_on_a_device_without_a_policy_stays_and_the_rest_installs_as_offered() {
    let mut paused = world(vec![offered(LCU)]);
    paused.paused = true;
    let mut run = Run::new(paused);
    run.take_over = false;

    assert_eq!(run.outcomes(&[LCU]), vec![skipped(Skip::NoLongerOffered)]);
    assert!(run.world().paused);

    run.world().paused = false;
    assert_eq!(run.outcomes(&[LCU]), vec![InstallOutcome::Installed]);
}

#[test]
fn a_pause_on_a_device_someone_else_manages_stays() {
    let mut paused = world(vec![offered(LCU)]);
    paused.paused = true;
    paused.gate.manageability = Manageability::NotManageable {
        reasons: vec![NotManageableReason::Mdm],
    };
    let run = Run::new(paused);

    assert!(run.install(&[LCU], false).is_err());
    assert!(run.world().paused);
}
