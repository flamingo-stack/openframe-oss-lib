pub(crate) mod job;
mod process;
mod run_as_user;

pub(crate) use run_as_user::{cannot_elevate, console_user_present};

use std::path::{Path, PathBuf};
use std::time::Duration;

use anyhow::{anyhow, Result};

use crate::executor::tempfile::{temp_script_name, write_temp_script, TempFileGuard};
use crate::executor::{AgentFailure, ExecResult, ExecutionCancellation, ScriptParams};
use crate::platform::directories::get_app_support_directory;
use crate::platform::powershell::{get_powershell_path, resolve_system32_exe};

const WINGET_ADMIN_CONTEXT_ACTION_PROHIBITED: u32 = 0x8A15_007D;

pub(crate) fn refused_from_admin_context(result: &ExecResult) -> bool {
    !result.timed_out && result.retcode as u32 == WINGET_ADMIN_CONTEXT_ACTION_PROHIBITED
}

pub(crate) struct Interpreter {
    pub exe: String,
    pub flags: &'static [&'static str],
    pub ext: &'static str,
}

pub async fn execute_script(params: ScriptParams<'_>) -> ExecResult {
    execute_cancellable_script(params, ExecutionCancellation::default()).await
}

pub(crate) async fn execute_cancellable_script(
    params: ScriptParams<'_>,
    cancellation: ExecutionCancellation,
) -> ExecResult {
    if cancellation.is_cancelled() {
        return ExecResult::cancelled_before_start();
    }

    let interpreter = match resolve_interpreter(params.shell) {
        Some(interpreter) => interpreter,
        None => {
            return ExecResult::not_launched(anyhow!(
                "unsupported shell '{}' (expected powershell or cmd)",
                params.shell
            ))
        }
    };

    let elevation = match params.privilege {
        crate::executor::Privilege::Agent => None,
        crate::executor::Privilege::User => Some(run_as_user::Elevation::AsLoggedOn),
        crate::executor::Privilege::ElevatedUser => Some(run_as_user::Elevation::Elevated),
    };

    let tmp_file = match create_temp_script(params.code, interpreter.ext) {
        Ok(path) => path,
        Err(e) => return ExecResult::not_launched(e),
    };
    let _cleanup = TempFileGuard {
        path: tmp_file.clone(),
    };

    launch(&interpreter, &tmp_file, &params, elevation, cancellation).await
}

async fn launch(
    interpreter: &Interpreter,
    tmp_file: &Path,
    params: &ScriptParams<'_>,
    elevation: Option<run_as_user::Elevation>,
    cancellation: ExecutionCancellation,
) -> ExecResult {
    if let Err(e) = wait_until_readable(tmp_file).await {
        return ExecResult::not_launched(anyhow!("Script file not readable before launch: {e}"));
    }

    match elevation {
        Some(elevation) => {
            run_as_user::run_as_interactive(interpreter, tmp_file, params, elevation, cancellation)
                .await
        }
        None => process::run_normal(interpreter, tmp_file, params, cancellation).await,
    }
}

const SCRIPT_READY_RETRIES: u32 = 5;
const SCRIPT_READY_FIRST_DELAY_MS: u64 = 200;

async fn wait_until_readable(path: &Path) -> std::io::Result<()> {
    let mut attempt = 0;
    loop {
        attempt += 1;
        match std::fs::File::open(path) {
            Ok(_) => return Ok(()),
            Err(e) => {
                let transient = matches!(e.raw_os_error(), Some(5) | Some(32) | Some(33));
                if transient && attempt < SCRIPT_READY_RETRIES {
                    tracing::warn!(
                        attempt,
                        error = %e,
                        path = %path.display(),
                        "script file not yet readable (antivirus scan lock?), waiting before launch"
                    );
                    let delay = SCRIPT_READY_FIRST_DELAY_MS << (attempt - 1);
                    tokio::time::sleep(Duration::from_millis(delay)).await;
                    continue;
                }
                return Err(e);
            }
        }
    }
}

const LOADER_FAILURES: [u32; 3] = [0xC000_0135, 0xC000_0142, 0xC000_007B];

pub(super) fn classify_exit(mut result: ExecResult) -> ExecResult {
    let code = result.retcode as u32;
    if !LOADER_FAILURES.contains(&code) {
        return result;
    }
    if !result.stderr.is_empty() && !result.stderr.ends_with('\n') {
        result.stderr.push('\n');
    }
    result.stderr.push_str(&format!(
        "A required DLL failed to load ({code:#010X}): the interpreter or a program the script ran"
    ));
    result.agent_failure = Some(AgentFailure::CouldNotLaunch);
    result
}

fn resolve_interpreter(shell: &str) -> Option<Interpreter> {
    match shell {
        "powershell" => Some(Interpreter {
            exe: get_powershell_path(),
            flags: &[
                "-NonInteractive",
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
            ],
            ext: "ps1",
        }),
        "cmd" => Some(Interpreter {
            exe: resolve_system32_exe(r"System32\cmd.exe", "cmd.exe"),
            flags: &["/C"],
            ext: "bat",
        }),
        _ => None,
    }
}

fn win_tmp_dir() -> Result<PathBuf> {
    let dir = get_app_support_directory();
    std::fs::create_dir_all(&dir).map_err(|e| anyhow!("failed to create temp dir: {e}"))?;
    Ok(dir)
}

fn create_temp_script(code: &str, ext: &str) -> Result<PathBuf> {
    let dir = win_tmp_dir()?;
    let path = dir.join(temp_script_name(ext));
    write_temp_script(&path, code, ext).map_err(|e| anyhow!("failed to write temp script: {e}"))?;
    Ok(path)
}

#[cfg(test)]
#[path = "mod_tests.rs"]
mod tests;
