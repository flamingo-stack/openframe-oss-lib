use std::io;
use std::os::windows::io::{FromRawHandle, OwnedHandle};
use std::path::Path;
use std::process::Stdio;

use anyhow::{anyhow, Context, Result};
use tokio::time::{timeout, Duration};
use windows::Win32::Foundation::HANDLE;
use windows::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Thread32First, Thread32Next, TH32CS_SNAPTHREAD, THREADENTRY32,
};
use windows::Win32::System::Threading::{
    GetProcessIdOfThread, OpenThread, ResumeThread, CREATE_SUSPENDED,
    THREAD_QUERY_LIMITED_INFORMATION, THREAD_SUSPEND_RESUME,
};

use super::job::JobHandle;
use super::Interpreter;
use crate::executor::env::apply_env_vars;
use crate::executor::output::{clean_string, join_reads, PipeCapture};
use crate::executor::{ExecResult, ExecutionCancellation, ScriptParams};
use crate::platform::process_command::{tokio_command, windows_creation_flags};

const READ_GRACE: Duration = Duration::from_secs(5);

pub(super) async fn run_normal(
    interpreter: &Interpreter,
    tmp_file: &Path,
    params: &ScriptParams<'_>,
    mut cancellation: ExecutionCancellation,
) -> ExecResult {
    let mut cmd = tokio_command(&interpreter.exe);
    for &flag in interpreter.flags {
        cmd.arg(flag);
    }
    cmd.arg(tmp_file);
    cmd.args(params.args);
    apply_env_vars(&mut cmd, params.env_vars);
    cmd.stdout(Stdio::piped());
    cmd.stderr(Stdio::piped());

    if cancellation.is_cancelled() {
        return ExecResult::cancelled_before_start();
    }
    if cancellation.is_enabled() {
        cmd.creation_flags(windows_creation_flags() | CREATE_SUSPENDED.0);
    }

    let mut child = match cmd.spawn() {
        Ok(child) => child,
        Err(e) => return ExecResult::not_launched(e.into()),
    };

    let pid = child.id().unwrap_or(0);
    let job = if cancellation.is_enabled() {
        match contain_suspended_child(&child) {
            Ok(job) => job,
            Err(error) => {
                let _ = child.kill().await;
                return ExecResult::not_launched(error);
            }
        }
    } else {
        JobHandle::for_pid(pid)
    };
    if cancellation.is_enabled() {
        if cancellation.is_cancelled() {
            let terminated = terminate_for_cancellation(&job, &mut child);
            let exited = wait_for_exit(&mut child).await;
            return ExecResult::after_cancellation(
                String::new(),
                String::new(),
                terminated.and(exited),
            );
        }
        if let Err(error) =
            resume_initial_thread(pid).context("could not resume the suspended script")
        {
            job.terminate();
            let _ = child.kill().await;
            return ExecResult::not_launched(error);
        }
    }

    let stdout_task = PipeCapture::spawn(child.stdout.take());
    let stderr_task = PipeCapture::spawn(child.stderr.take());

    let waited = tokio::select! {
        biased;
        result = timeout(Duration::from_secs(params.timeout_secs as u64), child.wait()) => Some(result),
        _ = cancellation.cancelled() => None,
    };
    match waited {
        Some(Ok(Ok(status))) => {
            let (out, err) =
                join_reads(stdout_task, stderr_task, READ_GRACE, || job.terminate()).await;
            let retcode = status.code().unwrap_or(1);
            super::classify_exit(ExecResult {
                stdout: clean_string(&out),
                stderr: clean_string(&err),
                retcode,
                timed_out: false,
                cancelled: false,
                agent_failure: None,
            })
        }
        Some(Ok(Err(e))) => {
            let (out, err) =
                join_reads(stdout_task, stderr_task, READ_GRACE, || job.terminate()).await;
            ExecResult::lost_process(clean_string(&out), clean_string(&err), e)
        }
        Some(Err(_)) => {
            job.terminate();
            let _ = child.start_kill();
            let (out, err) =
                join_reads(stdout_task, stderr_task, READ_GRACE, || job.terminate()).await;
            let _ = child.wait().await;
            ExecResult::interrupted(
                clean_string(&out),
                clean_string(&err),
                params.timeout_secs,
                false,
            )
        }
        None => {
            let terminated = terminate_for_cancellation(&job, &mut child);
            let (out, err) =
                join_reads(stdout_task, stderr_task, READ_GRACE, || job.terminate()).await;
            let exited = wait_for_exit(&mut child).await;
            ExecResult::after_cancellation(
                clean_string(&out),
                clean_string(&err),
                terminated.and(exited),
            )
        }
    }
}

fn terminate_for_cancellation(job: &JobHandle, child: &mut tokio::process::Child) -> Result<()> {
    let terminated = job.try_terminate();
    if terminated.is_err() {
        let _ = child.start_kill();
    }
    terminated
}

async fn wait_for_exit(child: &mut tokio::process::Child) -> Result<()> {
    timeout(READ_GRACE, child.wait())
        .await
        .context("timed out waiting for the process to exit")?
        .context("could not wait for the process")?;
    Ok(())
}

fn contain_suspended_child(child: &tokio::process::Child) -> Result<JobHandle> {
    let handle = child
        .raw_handle()
        .context("missing suspended process handle")?;
    JobHandle::attach(HANDLE(handle as isize))
        .context("could not contain the suspended script in a Windows job")
}

fn resume_initial_thread(pid: u32) -> Result<()> {
    unsafe {
        let snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPTHREAD, 0)?;
        let _owned_snapshot = OwnedHandle::from_raw_handle(snapshot.0 as _);
        let mut entry = THREADENTRY32 {
            dwSize: std::mem::size_of::<THREADENTRY32>() as u32,
            ..Default::default()
        };
        Thread32First(snapshot, &mut entry)?;
        loop {
            if entry.th32OwnerProcessID == pid {
                let thread = OpenThread(
                    THREAD_QUERY_LIMITED_INFORMATION | THREAD_SUSPEND_RESUME,
                    false,
                    entry.th32ThreadID,
                )?;
                let _owned_thread = OwnedHandle::from_raw_handle(thread.0 as _);
                if GetProcessIdOfThread(thread) != pid {
                    return Err(anyhow!("the suspended script's initial thread exited"));
                }
                if ResumeThread(thread) == u32::MAX {
                    return Err(io::Error::last_os_error().into());
                }
                return Ok(());
            }
            Thread32Next(snapshot, &mut entry)?;
        }
    }
}
