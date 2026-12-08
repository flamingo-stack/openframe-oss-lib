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
