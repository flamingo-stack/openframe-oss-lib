use super::*;

#[test]
fn the_thread_keeps_windows_awake_until_the_guard_is_dropped() {
    let awake = KeepAwake::begin();
    let held = unsafe { SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED) };
    assert_eq!(held, ES_CONTINUOUS | ES_SYSTEM_REQUIRED);

    drop(awake);

    let released = unsafe { SetThreadExecutionState(ES_CONTINUOUS) };
    assert_eq!(released, ES_CONTINUOUS);
}
