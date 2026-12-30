use super::*;
use crate::executor::AgentFailure;
use windows::Win32::Foundation::WAIT_OBJECT_0;
use windows::Win32::Security::TOKEN_DUPLICATE;
use windows::Win32::System::JobObjects::{
    JobObjectBasicLimitInformation, SetInformationJobObject, JOBOBJECT_BASIC_LIMIT_INFORMATION,
    JOB_OBJECT_LIMIT_ACTIVE_PROCESS,
};
use windows::Win32::System::Threading::{GetCurrentProcess, OpenProcessToken};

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

#[test]
fn a_process_lives_and_dies_with_its_job() {
    const BOUND_MS: u32 = 10_000;
    const STILL_RUNNING_MS: u32 = 500;
    const UNKNOWN_ATTRIBUTE: u32 = 0x0002_FFFF;
    let mut own = HANDLE::default();
    unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_DUPLICATE, &mut own) }.unwrap();
    let token = InteractiveToken::to_primary(own).unwrap();
    let env_block = build_env_block(&token, &[]);
    let nul_file = std::fs::File::options()
        .read(true)
        .write(true)
        .open("NUL")
        .unwrap();
    let nul = HANDLE(nul_file.as_raw_handle() as isize);
    unsafe { make_inheritable(nul) }.unwrap();
    let start = |job: &JobHandle, command: &str, attribute: u32| {
        start_in_job(&token, job, command, &env_block, [nul; 3], attribute, true)
    };
    let ping = "ping.exe -n 60 127.0.0.1";

    for (case, attribute) in [
        ("inside the job", PROC_THREAD_ATTRIBUTE_JOB_LIST),
        ("attribute refused, as before Windows 10", UNKNOWN_ATTRIBUTE),
    ] {
        let job = JobHandle::empty().unwrap();
        let process = start(&job, "cmd.exe /c exit 7", attribute).expect(case);
        let mut code = 0;
        unsafe {
            WaitForSingleObject(process.hProcess, BOUND_MS);
            GetExitCodeProcess(process.hProcess, &mut code).unwrap();
        }
        assert_eq!(code, 7, "{case}: the process never ran to its end");
        close(process.hThread);
        close(process.hProcess);

        let process = start(&job, ping, attribute).expect(case);
        assert_eq!(
            unsafe { WaitForSingleObject(process.hProcess, STILL_RUNNING_MS) },
            WAIT_TIMEOUT,
            "{case}: the process ended by itself"
        );
        drop(job);
        assert_eq!(
            unsafe { WaitForSingleObject(process.hProcess, BOUND_MS) },
            WAIT_OBJECT_0,
            "{case}: the process outlived its job"
        );
        close(process.hThread);
        close(process.hProcess);
    }

    let full = JobHandle::empty().unwrap();
    let no_room = JOBOBJECT_BASIC_LIMIT_INFORMATION {
        LimitFlags: JOB_OBJECT_LIMIT_ACTIVE_PROCESS,
        ..Default::default()
    };
    unsafe {
        SetInformationJobObject(
            full.raw(),
            JobObjectBasicLimitInformation,
            core::ptr::from_ref(&no_room).cast(),
            core::mem::size_of_val(&no_room) as u32,
        )
    }
    .unwrap();
    assert!(
        start(&full, ping, PROC_THREAD_ATTRIBUTE_JOB_LIST).is_err(),
        "a process the job has no room for was started outside it"
    );
    assert!(
        start(&full, ping, UNKNOWN_ATTRIBUTE).is_err(),
        "a process that could not join its job was left to run"
    );
}
