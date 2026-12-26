use std::collections::HashSet;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use anyhow::{anyhow, Context, Result};
use windows::core::PWSTR;
use windows::Win32::Foundation::{
    CloseHandle, SetHandleInformation, HANDLE, HANDLE_FLAG_INHERIT, TRUE, WAIT_OBJECT_0,
    WAIT_TIMEOUT,
};
use windows::Win32::Security::{
    DuplicateTokenEx, GetTokenInformation, SecurityImpersonation, TokenElevation, TokenLinkedToken,
    TokenPrimary, TOKEN_ALL_ACCESS, TOKEN_ELEVATION, TOKEN_INFORMATION_CLASS, TOKEN_LINKED_TOKEN,
};
use windows::Win32::System::Environment::{CreateEnvironmentBlock, DestroyEnvironmentBlock};
use windows::Win32::System::RemoteDesktop::{
    WTSActive, WTSEnumerateSessionsW, WTSFreeMemory, WTSGetActiveConsoleSessionId,
    WTSQueryUserToken, WTS_CURRENT_SERVER_HANDLE, WTS_SESSION_INFOW,
};
use windows::Win32::System::Threading::{
    CreateProcessAsUserW, GetExitCodeProcess, ResumeThread, TerminateProcess, WaitForSingleObject,
    CREATE_NO_WINDOW, CREATE_SUSPENDED, CREATE_UNICODE_ENVIRONMENT, PROCESS_INFORMATION,
    STARTF_USESHOWWINDOW, STARTF_USESTDHANDLES, STARTUPINFOW,
};
use windows::Win32::UI::WindowsAndMessaging::SW_HIDE;

use super::job::JobHandle;
use super::Interpreter;
use crate::executor::env::split_env;
use crate::executor::output::{clean_string, MAX_OUTPUT_SIZE};
use crate::executor::tempfile::{temp_script_name, TempFileGuard};
use crate::executor::{ExecResult, ExecutionCancellation, NoInteractiveUser, ScriptParams};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Elevation {
    AsLoggedOn,
    Elevated,
}

pub(super) async fn run_as_interactive(
    interpreter: &Interpreter,
    tmp_file: &Path,
    params: &ScriptParams<'_>,
    elevation: Elevation,
    cancellation: ExecutionCancellation,
) -> ExecResult {
    let command_line = build_command_line(interpreter, tmp_file, params.args);
    let dir = match tmp_file.parent() {
        Some(dir) => dir.to_path_buf(),
        None => return ExecResult::not_launched(anyhow!("temp script has no parent directory")),
    };
    let out_path = dir.join(temp_script_name("out"));
    let err_path = dir.join(temp_script_name("err"));
    let timeout_secs = params.timeout_secs;
    let env_vars: Vec<String> = params.env_vars.to_vec();

    let result = tokio::task::spawn_blocking(move || {
        run_as_blocking(
            command_line,
            env_vars,
            out_path,
            err_path,
            timeout_secs,
            elevation,
            cancellation,
        )
    })
    .await;

    match result {
        Ok(Ok(exec)) => exec,
        Ok(Err(e)) => ExecResult::not_launched(e),
        Err(e) => ExecResult::not_launched(anyhow!("run-as task failed: {e}")),
    }
}

fn build_command_line(interpreter: &Interpreter, tmp_file: &Path, args: &[String]) -> String {
    let mut parts = vec![quote(&interpreter.exe)];
    for &flag in interpreter.flags {
        parts.push(flag.to_string());
    }
    parts.push(quote(&tmp_file.to_string_lossy()));
    for arg in args {
        parts.push(quote(arg));
    }
    parts.join(" ")
}

fn quote(arg: &str) -> String {
    if !arg.is_empty()
        && !arg
            .bytes()
            .any(|b| matches!(b, b' ' | b'\t' | b'"' | b'\\'))
    {
        return arg.to_string();
    }
    let mut out = String::from('"');
    let mut backslashes = 0usize;
    for c in arg.chars() {
        if c == '\\' {
            backslashes += 1;
        } else {
            if c == '"' {
                out.extend(std::iter::repeat_n('\\', backslashes * 2 + 1));
            } else {
                out.extend(std::iter::repeat_n('\\', backslashes));
            }
            backslashes = 0;
            out.push(c);
        }
    }
    out.extend(std::iter::repeat_n('\\', backslashes * 2));
    out.push('"');
    out
}

fn run_as_blocking(
    command_line: String,
    env_vars: Vec<String>,
    out_path: PathBuf,
    err_path: PathBuf,
    timeout_secs: u32,
    elevation: Elevation,
    cancellation: ExecutionCancellation,
) -> Result<ExecResult> {
    let token = InteractiveToken::acquire(elevation)?;

    let in_file = std::fs::File::open("NUL").map_err(|e| anyhow!("failed to open NUL: {e}"))?;
    let out_file = std::fs::File::create(&out_path)
        .map_err(|e| anyhow!("failed to create stdout file: {e}"))?;
    let err_file = std::fs::File::create(&err_path)
        .map_err(|e| anyhow!("failed to create stderr file: {e}"))?;
    let _out_guard = TempFileGuard {
        path: out_path.clone(),
    };
    let _err_guard = TempFileGuard {
        path: err_path.clone(),
    };

    let in_handle = HANDLE(in_file.as_raw_handle() as isize);
    let out_handle = HANDLE(out_file.as_raw_handle() as isize);
    let err_handle = HANDLE(err_file.as_raw_handle() as isize);
    unsafe {
        make_inheritable(in_handle)?;
        make_inheritable(out_handle)?;
        make_inheritable(err_handle)?;
    }

    let mut env_block = build_env_block(&token, &env_vars);

    let startup = STARTUPINFOW {
        cb: core::mem::size_of::<STARTUPINFOW>() as u32,
        dwFlags: STARTF_USESTDHANDLES | STARTF_USESHOWWINDOW,
        wShowWindow: SW_HIDE.0 as u16,
        hStdInput: in_handle,
        hStdOutput: out_handle,
        hStdError: err_handle,
        ..Default::default()
    };

    let mut wide: Vec<u16> = command_line
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    let mut process_info = PROCESS_INFORMATION::default();

    if cancellation.is_cancelled() {
        return Ok(ExecResult::cancelled_before_start());
    }

    let spawn = unsafe {
        CreateProcessAsUserW(
            token.0,
            None,
            PWSTR(wide.as_mut_ptr()),
            None,
            None,
            TRUE,
            CREATE_SUSPENDED | CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT,
            Some(env_block.as_mut_ptr() as *const core::ffi::c_void),
            None,
            &startup,
            &mut process_info,
        )
    };
    spawn.map_err(|e| anyhow!("CreateProcessAsUserW failed: {e}"))?;

    let process = process_info.hProcess;
    let thread = process_info.hThread;
    let _owned_process = unsafe { OwnedHandle::from_raw_handle(process.0 as _) };
    let _owned_thread = unsafe { OwnedHandle::from_raw_handle(thread.0 as _) };
    let job = if cancellation.is_enabled() {
        match JobHandle::attach(process)
            .context("could not contain the interactive script in a Windows job")
        {
            Ok(job) => job,
            Err(error) => {
                unsafe {
                    let _ = TerminateProcess(process, 1);
                }
                return Err(error);
            }
        }
    } else {
        JobHandle::for_handle(process)
    };

    let outcome = if cancellation.is_cancelled() {
        WaitOutcome::Cancelled
    } else {
        if unsafe { ResumeThread(thread) } == u32::MAX {
            let error = std::io::Error::last_os_error();
            unsafe {
                let _ = TerminateProcess(process, 1);
            }
            return Err(error).context("could not resume the interactive script");
        }
        wait_for_execution(process, timeout_secs, &cancellation)
    };
    let termination = match &outcome {
        WaitOutcome::Cancelled => terminate_for_cancellation(&job, process),
        WaitOutcome::TimedOut | WaitOutcome::Lost(_) => {
            job.terminate();
            Ok(())
        }
        WaitOutcome::Exited => Ok(()),
    };
    drop(in_file);
    drop(out_file);
    drop(err_file);

    let stdout = read_capped_file(&out_path);
    let stderr = read_capped_file(&err_path);
    match outcome {
        WaitOutcome::Exited => {
            let mut exit_code = 1;
            unsafe {
                let _ = GetExitCodeProcess(process, &mut exit_code);
            }
            Ok(super::classify_exit(ExecResult {
                stdout,
                stderr,
                retcode: exit_code as i32,
                timed_out: false,
                cancelled: false,
                agent_failure: None,
            }))
        }
        WaitOutcome::TimedOut => Ok(ExecResult::interrupted(stdout, stderr, timeout_secs, false)),
        WaitOutcome::Cancelled => Ok(ExecResult::after_cancellation(stdout, stderr, termination)),
        WaitOutcome::Lost(error) => Ok(ExecResult::lost_process(stdout, stderr, error)),
    }
}

fn terminate_for_cancellation(job: &JobHandle, process: HANDLE) -> Result<()> {
    let terminated = job.try_terminate();
    if terminated.is_err() {
        unsafe {
            let _ = TerminateProcess(process, 130);
        }
    }
    let exited = match unsafe { WaitForSingleObject(process, 5_000) } {
        WAIT_OBJECT_0 => Ok(()),
        WAIT_TIMEOUT => Err(anyhow!("timed out waiting for the process to exit")),
        _ => Err(std::io::Error::last_os_error()).context("could not wait for the process"),
    };
    terminated.and(exited)
}

enum WaitOutcome {
    Exited,
    TimedOut,
    Cancelled,
    Lost(std::io::Error),
}

fn wait_for_execution(
    process: HANDLE,
    timeout_secs: u32,
    cancellation: &ExecutionCancellation,
) -> WaitOutcome {
    let wait_ms = (u64::from(timeout_secs) * 1_000).min(u64::from(u32::MAX) - 1);
    if !cancellation.is_enabled() {
        return if unsafe { WaitForSingleObject(process, wait_ms as u32) } == WAIT_TIMEOUT {
            WaitOutcome::TimedOut
        } else {
            WaitOutcome::Exited
        };
    }
    let deadline = Instant::now() + Duration::from_millis(wait_ms);
    loop {
        let remaining = deadline.saturating_duration_since(Instant::now());
        let wait_ms = if cancellation.is_cancelled() {
            0
        } else {
            remaining.as_millis().min(100) as u32
        };
        match unsafe { WaitForSingleObject(process, wait_ms) } {
            WAIT_OBJECT_0 => return WaitOutcome::Exited,
            WAIT_TIMEOUT => {}
            _ => return WaitOutcome::Lost(std::io::Error::last_os_error()),
        }
        if cancellation.is_cancelled() {
            return WaitOutcome::Cancelled;
        }
        if remaining.is_zero() {
            return WaitOutcome::TimedOut;
        }
    }
}

unsafe fn make_inheritable(handle: HANDLE) -> Result<()> {
    SetHandleInformation(handle, HANDLE_FLAG_INHERIT.0, HANDLE_FLAG_INHERIT)
        .map_err(|e| anyhow!("SetHandleInformation failed: {e}"))
}

fn build_env_block(token: &InteractiveToken, extra: &[String]) -> Vec<u16> {
    let mut base = match user_environment(token) {
        Some(entries) => entries,
        None => std::env::vars().map(|(k, v)| format!("{k}={v}")).collect(),
    };

    let extra_keys: HashSet<String> = extra
        .iter()
        .filter_map(|var| split_env(var).map(|(key, _)| key.to_uppercase()))
        .collect();
    base.retain(|entry| {
        split_env(entry)
            .map(|(key, _)| !extra_keys.contains(&key.to_uppercase()))
            .unwrap_or(true)
    });
    for var in extra {
        if split_env(var).is_some() {
            base.push(var.clone());
        }
    }

    let mut block = Vec::new();
    for entry in &base {
        block.extend(entry.encode_utf16());
        block.push(0);
    }
    block.push(0);
    block
}

fn user_environment(token: &InteractiveToken) -> Option<Vec<String>> {
    let mut ptr: *mut core::ffi::c_void = core::ptr::null_mut();
    unsafe {
        if CreateEnvironmentBlock(&mut ptr, token.0, false).is_err() || ptr.is_null() {
            tracing::warn!("CreateEnvironmentBlock failed; falling back to agent environment");
            return None;
        }
        let entries = collect_block(ptr as *const u16);
        let _ = DestroyEnvironmentBlock(ptr);
        Some(entries)
    }
}

unsafe fn collect_block(mut ptr: *const u16) -> Vec<String> {
    let mut entries = Vec::new();
    loop {
        let mut len = 0;
        while *ptr.add(len) != 0 {
            len += 1;
        }
        if len == 0 {
            break;
        }
        let slice = std::slice::from_raw_parts(ptr, len);
        entries.push(String::from_utf16_lossy(slice));
        ptr = ptr.add(len + 1);
    }
    entries
}

fn read_capped_file(path: &Path) -> String {
    use std::io::Read;
    match std::fs::File::open(path) {
        Ok(file) => {
            let mut bytes = Vec::new();
            let _ = file.take(MAX_OUTPUT_SIZE as u64).read_to_end(&mut bytes);
            clean_string(&bytes)
        }
        Err(_) => String::new(),
    }
}

pub(crate) async fn console_user_present() -> bool {
    match InteractiveToken::token_for_active_session() {
        Some(token) => {
            close(token);
            true
        }
        None => false,
    }
}

struct InteractiveToken(HANDLE);

impl InteractiveToken {
    fn acquire(elevation: Elevation) -> Result<Self> {
        let token = session_token(Self::token_for_active_session())?;

        match elevation {
            Elevation::AsLoggedOn => Self::to_primary(token),
            Elevation::Elevated => match is_elevated(token) {
                Ok(true) => Self::to_primary(token),
                Ok(false) => {
                    let linked = linked_elevated_token(token);
                    close(token);
                    Self::to_primary(linked?)
                }
                Err(e) => {
                    close(token);
                    Err(e)
                }
            },
        }
    }

    fn token_for_active_session() -> Option<HANDLE> {
        unsafe {
            let console = WTSGetActiveConsoleSessionId();
            if console != 0xFFFF_FFFF {
                let mut token = HANDLE::default();
                if WTSQueryUserToken(console, &mut token).is_ok() {
                    return Some(token);
                }
            }
            first_active_session_token()
        }
    }

    fn to_primary(user_token: HANDLE) -> Result<Self> {
        unsafe {
            let mut primary = HANDLE::default();
            let dup = DuplicateTokenEx(
                user_token,
                TOKEN_ALL_ACCESS,
                None,
                SecurityImpersonation,
                TokenPrimary,
                &mut primary,
            );
            close(user_token);
            dup.map_err(|e| anyhow!("DuplicateTokenEx failed: {e}"))?;
            Ok(InteractiveToken(primary))
        }
    }
}

unsafe fn token_information<T: Default>(
    token: HANDLE,
    class: TOKEN_INFORMATION_CLASS,
) -> windows::core::Result<T> {
    let mut value = T::default();
    let mut returned: u32 = 0;
    GetTokenInformation(
        token,
        class,
        Some(&mut value as *mut T as *mut core::ffi::c_void),
        core::mem::size_of::<T>() as u32,
        &mut returned,
    )?;
    Ok(value)
}

const NO_LINKED_TOKEN: &str = "no linked token for the interactive user";
const NOT_ADMINISTRATOR: &str =
    "linked token is not elevated; interactive user is not a local administrator";

/// The elevated run failed because the console user is no administrator; a retry cannot change that.
pub(crate) fn cannot_elevate(stderr: &str) -> bool {
    stderr.contains(NO_LINKED_TOKEN) || stderr.contains(NOT_ADMINISTRATOR)
}

fn linked_elevated_token(token: HANDLE) -> Result<HANDLE> {
    let linked: TOKEN_LINKED_TOKEN = unsafe { token_information(token, TokenLinkedToken) }
        .map_err(|e| anyhow!("{NO_LINKED_TOKEN}: {e}"))?;

    match is_elevated(linked.LinkedToken) {
        Ok(true) => Ok(linked.LinkedToken),
        Ok(false) => {
            close(linked.LinkedToken);
            Err(anyhow!(NOT_ADMINISTRATOR))
        }
        Err(e) => {
            close(linked.LinkedToken);
            Err(e)
        }
    }
}

fn is_elevated(token: HANDLE) -> Result<bool> {
    let elevation: TOKEN_ELEVATION = unsafe { token_information(token, TokenElevation) }
        .map_err(|e| anyhow!("TokenElevation query failed: {e}"))?;
    Ok(elevation.TokenIsElevated != 0)
}

fn session_token(token: Option<HANDLE>) -> Result<HANDLE> {
    Ok(token.ok_or(NoInteractiveUser(
        "run_as_user requested but no active interactive session",
    ))?)
}

fn close(handle: HANDLE) {
    unsafe {
        let _ = CloseHandle(handle);
    }
}

unsafe fn first_active_session_token() -> Option<HANDLE> {
    let mut sessions: *mut WTS_SESSION_INFOW = core::ptr::null_mut();
    let mut count: u32 = 0;
    WTSEnumerateSessionsW(WTS_CURRENT_SERVER_HANDLE, 0, 1, &mut sessions, &mut count).ok()?;

    let mut result = None;
    let slice = core::slice::from_raw_parts(sessions, count as usize);
    for info in slice {
        if info.State == WTSActive {
            let mut token = HANDLE::default();
            if WTSQueryUserToken(info.SessionId, &mut token).is_ok() {
                result = Some(token);
                break;
            }
        }
    }
    WTSFreeMemory(sessions as *mut core::ffi::c_void);
    result
}

impl Drop for InteractiveToken {
    fn drop(&mut self) {
        close(self.0);
    }
}

#[cfg(test)]
#[path = "run_as_user_tests.rs"]
mod tests;
