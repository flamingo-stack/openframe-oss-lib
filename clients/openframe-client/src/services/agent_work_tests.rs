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

    restart.withdraw();
    assert!(!restart.is_pending());
}

#[test]
fn a_windows_restart_that_never_came_stops_counting() {
    let restart = WindowsRestart::default();
    *restart.until() = Some(Instant::now() - Duration::from_secs(1));

    assert!(!restart.is_pending());
}

#[test]
fn a_long_grace_holds_work_back_for_an_hour_and_the_margin_at_most() {
    let restart = WindowsRestart::default();

    restart.expect(Duration::MAX);

    assert!(restart.is_pending());
    let until = restart.until().expect("expected");
    assert!(until <= Instant::now() + WINDOWS_RESTART_HOLD + WINDOWS_RESTART_MARGIN);
}
