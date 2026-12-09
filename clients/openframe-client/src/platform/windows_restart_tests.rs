use super::*;

#[test]
fn windows_answers_become_restart_answers() {
    assert_eq!(answer(0), Ok(RestartAnswer::Started));
    assert_eq!(answer(1115), Ok(RestartAnswer::AlreadyUnderway));
    assert_eq!(answer(5), Err(RestartFailure::Denied));
    assert_eq!(answer(1190), Ok(RestartAnswer::ShutdownScheduled));
    assert_eq!(answer(87), Err(RestartFailure::Failed { code: 87 }));
}

#[test]
fn a_failed_call_is_answered_by_its_win32_code() {
    assert_eq!(
        refused(&Error::from(ERROR_SHUTDOWN_IS_SCHEDULED.to_hresult())),
        Ok(RestartAnswer::ShutdownScheduled),
        "a shutdown someone scheduled is left alone"
    );
    assert_eq!(
        refused(&Error::from(ERROR_ACCESS_DENIED.to_hresult())),
        Err(RestartFailure::Denied)
    );
    assert_eq!(
        refused(&Error::from(ERROR_SHUTDOWN_IN_PROGRESS.to_hresult())),
        Ok(RestartAnswer::AlreadyUnderway),
        "a shutdown that started while ours was asked for is the one we wanted"
    );
    assert_eq!(
        refused(&Error::from(windows::core::HRESULT(0x8024_0009_u32 as i32))),
        Err(RestartFailure::Failed { code: 0x8024_0009 })
    );
}

#[test]
fn the_reason_is_a_planned_security_fix_of_the_operating_system() {
    assert_eq!(REASON.0, 0x8000_0000 | 0x0002_0000 | 0x12);
}
