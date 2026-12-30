use std::io;
use std::os::unix::process::ExitStatusExt;
use std::process::Stdio;

use anyhow::{ensure, Context};
use tokio::process::Command;
use tokio::time::{timeout, Duration};

use crate::executor::output::{clean_string, join_reads, join_reads_with_completion, PipeCapture};
use crate::executor::{ExecResult, ExecutionCancellation};

use super::process_tree;

const READ_GRACE: Duration = Duration::from_secs(5);

pub(crate) async fn execute_with_timeout(
    cmd: Command,
    timeout_secs: u32,
    cancellation: ExecutionCancellation,
) -> ExecResult {
    execute_with_grace(cmd, timeout_secs, cancellation, READ_GRACE).await
}

async fn execute_with_grace(
    mut cmd: Command,
    timeout_secs: u32,
    mut cancellation: ExecutionCancellation,
    grace: Duration,
) -> ExecResult {
    cmd.stdout(Stdio::piped());
    cmd.stderr(Stdio::piped());

    let spawned = tokio::select! {
        biased;
        _ = cancellation.cancelled() => return ExecResult::cancelled_before_start(),
        spawned = spawn_with_retry(&mut cmd, 5) => spawned,
    };
    let mut child = match spawned {
        Ok(child) => child,
        Err(e) => return ExecResult::not_launched(e.into()),
    };

    let pid = child.id().unwrap_or(0);
    let stdout_task = PipeCapture::spawn(child.stdout.take());
    let stderr_task = PipeCapture::spawn(child.stderr.take());

    let waited = tokio::select! {
        biased;
        result = timeout(Duration::from_secs(timeout_secs as u64), child.wait()) => Some(result),
        _ = cancellation.cancelled() => None,
    };
    match waited {
        Some(Ok(Ok(status))) => {
            let (out, err) =
                join_reads(stdout_task, stderr_task, grace, || kill_process_tree(pid)).await;
            let retcode = status
                .code()
                .unwrap_or_else(|| status.signal().map(|s| 128 + s).unwrap_or(1));
            ExecResult {
                stdout: clean_string(&out),
                stderr: clean_string(&err),
                retcode,
                timed_out: false,
                cancelled: false,
                agent_failure: None,
            }
        }
        Some(Ok(Err(e))) => {
            let (out, err) =
                join_reads(stdout_task, stderr_task, grace, || kill_process_tree(pid)).await;
            ExecResult::lost_process(clean_string(&out), clean_string(&err), e)
        }
        Some(Err(_)) => {
            kill_process_tree(pid);
            let (out, err) =
                join_reads(stdout_task, stderr_task, grace, || kill_process_tree(pid)).await;
            let _ = timeout(grace, child.wait()).await;
            ExecResult::interrupted(clean_string(&out), clean_string(&err), timeout_secs, false)
        }
        None => {
            // Keep the child unreaped until process-group cleanup and verification finish.
            let stopped = tokio::task::spawn_blocking(move || process_tree::terminate(pid, grace))
                .await
                .context("could not run process tree cleanup")
                .and_then(|result| result);
            if stopped.is_err() {
                let _ = child.start_kill();
            }
            let (exited, (out, err, output_closed)) = tokio::join!(
                timeout(grace, child.wait()),
                join_reads_with_completion(stdout_task, stderr_task, grace, || {})
            );
            let exited = exited
                .context("timed out waiting for the process to exit")
                .and_then(|result| result.context("could not wait for the process"))
                .map(drop);
            let confirmed = stopped.and(exited).and_then(|()| {
                ensure!(output_closed, "script output streams did not close");
                Ok(())
            });
            ExecResult::after_cancellation(clean_string(&out), clean_string(&err), confirmed)
        }
    }
}

async fn spawn_with_retry(
    cmd: &mut Command,
    max_retries: u32,
) -> std::io::Result<tokio::process::Child> {
    let mut last_err = None;
    for attempt in 0..=max_retries {
        match cmd.spawn() {
            Ok(child) => return Ok(child),
            Err(e) => {
                if e.raw_os_error() == Some(libc::ETXTBSY) && attempt < max_retries {
                    tracing::warn!(
                        attempt = attempt + 1,
                        max_retries,
                        "ETXTBSY (text file busy), retrying in 500ms"
                    );
                    tokio::time::sleep(Duration::from_millis(500)).await;
                    last_err = Some(e);
                    continue;
                }
                return Err(e);
            }
        }
    }
    Err(last_err.unwrap())
}

fn kill_process_tree(pid: u32) {
    if let Err(error) = signal_process_group(pid, libc::SIGKILL) {
        tracing::warn!(pid, %error, "Could not signal the script process group");
    }
}

pub(super) fn signal_process_group(pid: u32, signal: libc::c_int) -> io::Result<()> {
    let group = i32::try_from(pid)
        .ok()
        .filter(|group| *group > 1)
        .ok_or_else(|| {
            io::Error::new(io::ErrorKind::InvalidInput, "invalid script process group")
        })?;
    if unsafe { libc::kill(-group, signal) } == 0 {
        return Ok(());
    }
    let error = io::Error::last_os_error();
    if error.raw_os_error() == Some(libc::ESRCH) {
        return Ok(());
    }
    Err(error)
}

#[cfg(test)]
#[path = "process_tests.rs"]
mod tests;
