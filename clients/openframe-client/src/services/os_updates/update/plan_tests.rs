use super::super::fake::{id, offered, with, LCU, NET, SSU};
use super::*;

fn candidate(text: &str, exclusive: bool) -> Candidate {
    Candidate {
        id: id(text),
        downloaded: true,
        needs_eula: false,
        exclusive,
    }
}

#[test]
fn the_first_exclusive_update_goes_alone() {
    let candidates = [
        candidate(LCU, false),
        candidate(SSU, true),
        candidate(NET, true),
    ];

    assert_eq!(next_batch(&candidates), vec![candidate(SSU, true)]);
}

#[test]
fn without_an_exclusive_update_all_go_together() {
    let candidates = [candidate(LCU, false), candidate(NET, false)];

    assert_eq!(next_batch(&candidates), candidates.to_vec());
    assert!(next_batch(&[]).is_empty());
}

#[test]
fn the_state_of_an_update_comes_before_why_it_may_not_be_installed() {
    let installed_driver = with(offered(LCU), |f| {
        f.is_installed = true;
        f.update.update_type = Some(UpdateType::Driver);
    });

    assert_eq!(
        screen(&id(LCU), Some(&installed_driver), false),
        Screened::Settled(InstallOutcome::Skipped(Skip::AlreadyInstalled))
    );
}

#[test]
fn a_candidate_carries_what_the_install_must_do_first() {
    let found = with(offered(LCU), |f| {
        f.update.is_downloaded = false;
        f.update.eula_accepted = false;
        f.update.requires_exclusive_install = true;
    });

    assert_eq!(
        screen(&id(LCU), Some(&found), true),
        Screened::Candidate(Candidate {
            id: id(LCU),
            downloaded: false,
            needs_eula: true,
            exclusive: true,
        })
    );
}

#[test]
fn an_update_installed_but_waiting_for_its_restart_is_a_restart_first() {
    let waiting = with(offered(LCU), |f| {
        f.is_installed = true;
        f.update.reboot_required = true;
    });

    assert_eq!(
        screen(&id(LCU), Some(&waiting), false),
        Screened::Settled(InstallOutcome::Skipped(Skip::RestartFirst))
    );
}
