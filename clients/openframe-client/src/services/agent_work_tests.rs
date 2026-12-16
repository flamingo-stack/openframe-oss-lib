use super::*;

#[test]
fn a_windows_restart_counts_from_the_ask_until_it_is_withdrawn() {
    let restart = WindowsRestart::default();
    assert!(!restart.is_pending());

    restart.expect(Duration::ZERO);
    assert!(
        restart.is_pending(),
        "the margin covers a restart without grace"
    );

    restart.set(None);
    assert!(!restart.is_pending());
}

#[test]
fn a_windows_restart_that_never_came_stops_counting() {
    let restart = WindowsRestart::default();
    let Some(past) = Instant::now().checked_sub(WINDOWS_RESTART_MARGIN) else {
        return;
    };
    restart.set(Some(past));

    assert!(!restart.is_pending());
}

#[test]
fn a_restart_far_ahead_holds_work_back_only_in_the_hour_before_it() {
    let restart = WindowsRestart::default();

    restart.expect(Duration::from_secs(4 * 60 * 60));
    assert!(!restart.is_pending());
    assert!(restart.expected().is_some());

    restart.expect(Duration::from_secs(5 * 60));
    assert!(restart.is_pending());
}

#[test]
fn each_signal_holds_an_install_back_by_itself() {
    use crate::services::tool_run_manager::ClientUpdatePendingFlag;
    use crate::utils::latch::Latch;

    let client_update = ClientUpdatePendingFlag::default();
    let (agent_restart, uninstall) = (Latch::default(), Latch::default());
    let windows_restart = WindowsRestart::default();
    let signals = RestartSignals {
        client_update: client_update.view(),
        agent_restart: agent_restart.view(),
        windows_restart: windows_restart.clone(),
        uninstall: uninstall.view(),
    };
    assert!(!signals.pending());

    agent_restart.set();
    assert!(signals.pending());
    agent_restart.clear();

    uninstall.set();
    assert!(signals.pending());
    uninstall.clear();

    windows_restart.expect(Duration::ZERO);
    assert!(signals.pending());
    windows_restart.set(None);

    assert!(!signals.pending());
    client_update.mark();
    assert!(signals.pending());
}
