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
    *restart.until() = Some(Expected::Until(Instant::now() - Duration::from_secs(1)));

    assert!(!restart.is_pending());
}

#[test]
fn a_grace_too_long_for_the_clock_counts_until_withdrawn() {
    let restart = WindowsRestart::default();

    restart.expect(Duration::MAX);
    assert!(restart.is_pending());

    restart.withdraw();
    assert!(!restart.is_pending());
}
