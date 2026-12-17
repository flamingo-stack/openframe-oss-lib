use super::*;
use crate::executor::AgentFailure;

#[test]
fn no_active_session_is_no_user_session() {
    let Err(e) = session_token(None) else {
        panic!("a USER-privilege script must not run without an active session");
    };
    assert_eq!(
        ExecResult::not_launched(e).agent_failure,
        Some(AgentFailure::NoUserSession)
    );
}
