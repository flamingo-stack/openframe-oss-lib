use super::Presence;
use crate::utils::windows_helpers::{build_command_line, to_wide, wcslen};
use anyhow::{Context, Result};
use std::path::{Path, PathBuf};
use tracing::{error, info, warn};
use windows::{
    core::{PCWSTR, PWSTR},
    Win32::Foundation::*,
    Win32::Security::*,
    Win32::System::Environment::{CreateEnvironmentBlock, DestroyEnvironmentBlock},
    Win32::System::RemoteDesktop::*,
    Win32::System::Threading::*,
    Win32::UI::WindowsAndMessaging::SW_SHOW,
};
use winreg::enums::HKEY_LOCAL_MACHINE;
use winreg::RegKey;

pub(crate) fn launch_in_user_session(command_path: &str, args: &[String]) -> Result<u32> {
    let session_id = get_active_user_session().context("No active user session found")?;
    let (pid, process_handle) =
        launch_process_in_target_session(command_path, args, session_id, None)?;
    unsafe {
        let _ = CloseHandle(process_handle);
    }
    Ok(pid)
}

/// Starts an app as its user would: their environment, the app's folder as working directory.
/// It goes to the session it ran in while `user` still owns it, else to the active session if that is `user`'s.
pub(crate) fn launch_app_in_session(
    image: &Path,
    session_id: Option<u32>,
    user: Option<&str>,
) -> Result<u32> {
    let owned = |id: &u32| user.is_none_or(|user| session_user_name(*id).as_deref() == Some(user));
    let session_id = session_id
        .filter(owned)
        .or_else(|| get_active_user_session().filter(owned))
        .context("No session of the app's user")?;
    let (pid, process_handle) = launch_process_in_target_session(
        &image.to_string_lossy(),
        &[],
        session_id,
        image.parent(),
    )?;
    unsafe {
        let _ = CloseHandle(process_handle);
    }
    Ok(pid)
}

/// The user logged on to the session a process ran in.
pub(crate) fn session_user(session: Option<u32>) -> Option<String> {
    session.and_then(session_user_name)
}

const PROFILE_LIST: &str = r"SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList";

/// Home folders of the local, domain (`S-1-5-21-*`) and Entra ID (`S-1-12-1-*`) user accounts in the registry profile list.
pub(crate) fn user_homes() -> Vec<PathBuf> {
    homes_in(&RegKey::predef(HKEY_LOCAL_MACHINE), PROFILE_LIST)
}

fn homes_in(root: &RegKey, key_path: &str) -> Vec<PathBuf> {
    let Ok(list) = root.open_subkey(key_path) else {
        return Vec::new();
    };
    list.enum_keys()
        .flatten()
        .filter(|sid| sid.starts_with("S-1-5-21-") || sid.starts_with("S-1-12-1-"))
        .filter_map(|sid| {
            let home: String = list
                .open_subkey(&sid)
                .ok()?
                .get_value("ProfileImagePath")
                .ok()?;
            Some(PathBuf::from(home))
        })
        .collect()
}

/// The user logged on to a session; `None` for session 0 or when it cannot be read.
fn session_user_name(session_id: u32) -> Option<String> {
    unsafe {
        let mut buffer = PWSTR::null();
        let mut bytes = 0u32;
        WTSQuerySessionInformationW(
            WTS_CURRENT_SERVER_HANDLE,
            session_id,
            WTSUserName,
            &mut buffer,
            &mut bytes,
        )
        .ok()?;
        let name = String::from_utf16_lossy(std::slice::from_raw_parts(buffer.0, wcslen(buffer.0)));
        WTSFreeMemory(buffer.0 as _);
        (!name.is_empty()).then_some(name)
    }
}

fn get_active_user_session() -> Option<u32> {
    unsafe {
        info!("=== Starting active user session detection ===");

        // 1. Try to get Session Id of current process
        let current_pid = GetCurrentProcessId();
        info!("Current process PID: {}", current_pid);

        let mut session_id = 0;
        if ProcessIdToSessionId(current_pid, &mut session_id).is_ok() {
            info!("Current process session ID: {}", session_id);
            if session_id != 0 {
                info!(
                    "Not running as service - using current process session ID: {}",
                    session_id
                );
                return Some(session_id);
            }
            info!("Session ID is 0 - running as service, need to find active user session");
        } else {
            warn!("Failed to get current process session ID");
        }

        // 2. If session_id == 0 (service), enumerate all sessions to find active user
        info!("Enumerating all Windows Terminal Services sessions...");
        let mut pp_session_info: *mut WTS_SESSION_INFOW = std::ptr::null_mut();
        let mut count: u32 = 0;

        if WTSEnumerateSessionsW(
            WTS_CURRENT_SERVER_HANDLE,
            0,
            1,
            &mut pp_session_info,
            &mut count,
        )
        .is_ok()
        {
            info!("Found {} total sessions", count);
            let sessions = std::slice::from_raw_parts(pp_session_info, count as usize);

            // First, log ALL sessions for visibility
            let mut active_sessions = Vec::new();

            for (idx, session) in sessions.iter().enumerate() {
                let session_name = if session.pWinStationName.is_null() {
                    String::from("(null)")
                } else {
                    String::from_utf16_lossy(std::slice::from_raw_parts(
                        session.pWinStationName.0,
                        wcslen(session.pWinStationName.0),
                    ))
                };

                info!(
                    "  Session {}: ID={}, Name='{}', State={:?}",
                    idx, session.SessionId, session_name, session.State
                );

                // Collect all active sessions (State == 0 = WTSActive)
                if session.State == WTSActive {
                    active_sessions.push((session.SessionId, session_name.clone()));
                    info!("    → Active session detected");
                }
            }

            // Choose the best active session
            if !active_sessions.is_empty() {
                info!("Found {} active session(s)", active_sessions.len());

                // Strategy: Prefer RDP sessions over Console, or use the highest session ID (most recent)
                let best_session = active_sessions
                    .iter()
                    .filter(|(id, name)| {
                        // Filter out session 0 (Services) and listen sessions
                        *id > 0 && !name.to_lowercase().contains("listen")
                    })
                    .max_by_key(|(id, name)| {
                        // Prefer RDP sessions (rdp-tcp) over Console, then by highest ID
                        let is_rdp = name.to_lowercase().contains("rdp-tcp");
                        let is_console = name.to_lowercase().contains("console");

                        // Priority: RDP > Console, then by session ID
                        if is_rdp && !name.to_lowercase().contains("listen") {
                            (2, *id) // Highest priority for active RDP sessions
                        } else if is_console {
                            (1, *id) // Medium priority for console
                        } else {
                            (0, *id) // Lowest priority for others
                        }
                    });

                if let Some((id, name)) = best_session {
                    info!("Selected active user session: ID={}, Name='{}'", id, name);
                    WTSFreeMemory(pp_session_info as _);
                    return Some(*id);
                } else {
                    warn!("Active sessions found but none suitable (filtered out session 0 and listen sessions)");
                }
            } else {
                warn!(
                    "No active (WTSActive) session found among {} sessions",
                    count
                );
            }

            WTSFreeMemory(pp_session_info as _);
        } else {
            error!("Failed to enumerate Windows Terminal Services sessions");
        }

        error!("=== Failed to find any active user session ===");
        None
    }
}

fn launch_process_in_target_session(
    command_path: &str,
    args: &[String],
    session_id: u32,
    app_dir: Option<&Path>,
) -> Result<(u32, HANDLE)> {
    unsafe {
        info!("Step 1: Querying user token for session {}", session_id);
        let mut user_token = HANDLE(0);
        if let Err(e) = WTSQueryUserToken(session_id, &mut user_token) {
            error!(
                "Failed to get user token for session {}: {:?}",
                session_id, e
            );
            anyhow::bail!(
                "Failed to get user token for session {}: {:?}",
                session_id,
                e
            );
        }

        info!(
            "Successfully obtained user token for session {} (handle: {:?})",
            session_id, user_token
        );

        // Duplicate token to get primary token (required for CreateProcessAsUserW)
        info!("Step 2: Duplicating token to get primary token (required for CreateProcessAsUserW)");
        let mut primary_token = HANDLE(0);
        if let Err(e) = DuplicateTokenEx(
            user_token,
            TOKEN_ALL_ACCESS,
            None,
            SECURITY_IMPERSONATION_LEVEL(2), // SecurityImpersonation
            TokenPrimary,
            &mut primary_token,
        ) {
            error!("Failed to duplicate token: {:?}", e);
            let _ = CloseHandle(user_token);
            anyhow::bail!(
                "Failed to duplicate token for session {}: {:?}",
                session_id,
                e
            );
        }

        let _ = CloseHandle(user_token);
        info!(
            "Successfully duplicated token to primary token (handle: {:?})",
            primary_token
        );

        // Build command line with full path in quotes + arguments
        info!("Step 3: Building command line");
        let cmdline = build_command_line(command_path, args);
        info!("Command: {}", command_path);

        info!("Step 4: Setting up STARTUPINFOW structure");
        // For GUI applications, set the desktop to winsta0\default
        let desktop = to_wide("winsta0\\default");
        let mut si = STARTUPINFOW {
            cb: std::mem::size_of::<STARTUPINFOW>() as u32,
            lpDesktop: PWSTR(desktop.as_ptr() as *mut u16),
            dwFlags: windows::Win32::System::Threading::STARTF_USESHOWWINDOW,
            wShowWindow: SW_SHOW.0 as u16,
            ..Default::default()
        };
        info!("  Desktop: winsta0\\default");
        info!("  Show window: SW_SHOW");
        info!("  STARTUPINFOW size: {} bytes", si.cb);

        let mut pi = PROCESS_INFORMATION::default();

        let mut cmdline_wide = to_wide(&cmdline);

        let mut env_block: *mut core::ffi::c_void = std::ptr::null_mut();
        let environment = if app_dir.is_some() {
            match CreateEnvironmentBlock(&mut env_block, primary_token, false) {
                Ok(()) => Some(env_block as *const core::ffi::c_void),
                Err(e) => {
                    warn!(
                        "CreateEnvironmentBlock failed, using the agent environment: {:?}",
                        e
                    );
                    None
                }
            }
        } else {
            None
        };
        let flags = if environment.is_some() {
            CREATE_NEW_PROCESS_GROUP | CREATE_UNICODE_ENVIRONMENT
        } else {
            CREATE_NEW_PROCESS_GROUP
        };
        let working_dir = app_dir.map(|dir| to_wide(&dir.to_string_lossy()));
        let working_dir = working_dir
            .as_ref()
            .map_or(PCWSTR::null(), |dir| PCWSTR(dir.as_ptr()));

        info!("Step 5: Calling CreateProcessAsUserW");
        info!("  lpApplicationName: NULL (using command line parsing)");
        info!("  Creation flags: {:?}", flags);

        // Try with lpApplicationName = NULL and full command line
        let result = match CreateProcessAsUserW(
            primary_token,
            PCWSTR::null(), // lpApplicationName = NULL
            PWSTR(cmdline_wide.as_mut_ptr()),
            None,
            None,
            false,
            flags,
            environment,
            working_dir,
            &si,
            &mut pi,
        ) {
            Ok(()) => {
                info!("CreateProcessAsUserW succeeded on first attempt");
                Ok(())
            }
            Err(e) => {
                // Fallback: try without desktop specification
                error!(
                    "✗ CreateProcessAsUserW failed with desktop specification: {:?}",
                    e
                );
                warn!("Attempting fallback: retrying without desktop specification");

                info!("Step 6: Fallback attempt - removing desktop specification");
                si.lpDesktop = PWSTR::null();
                info!("  Desktop: NULL (removed)");
                let mut cmdline_wide_retry = to_wide(&cmdline);

                let retry = CreateProcessAsUserW(
                    primary_token,
                    PCWSTR::null(),
                    PWSTR(cmdline_wide_retry.as_mut_ptr()),
                    None,
                    None,
                    false,
                    flags,
                    environment,
                    working_dir,
                    &si,
                    &mut pi,
                );
                if retry.is_ok() {
                    info!("Fallback successful - process launched without desktop specification");
                }
                retry
            }
        };

        let _ = CloseHandle(primary_token);
        if !env_block.is_null() {
            let _ = DestroyEnvironmentBlock(env_block);
        }

        if let Err(e2) = result {
            error!(
                "✗ CreateProcessAsUserW failed again without desktop specification: {:?}",
                e2
            );
            error!("Both attempts to launch process failed");
            anyhow::bail!("Failed to launch process in user session: {:?}", e2);
        }

        let pid = pi.dwProcessId;
        let process_handle = pi.hProcess;

        info!("Step 7: Process created successfully");
        info!("  Process ID (PID): {}", pid);
        info!("  Process handle: {:?}", process_handle);
        info!("  Thread ID: {}", pi.dwThreadId);
        info!("  Thread handle: {:?}", pi.hThread);

        // Close thread handle as we don't need it
        let _ = CloseHandle(pi.hThread);
        info!("  Closed thread handle (not needed for monitoring)");

        info!(
            "=== Process launched successfully in user session {} with PID {} ===",
            session_id, pid
        );
        Ok((pid, process_handle))
    }
}

/// Who is at the device: the most present of its sessions.
pub(crate) fn presence() -> windows::core::Result<Presence> {
    Ok(most_present(sessions()?))
}

/// In how many sessions someone is signed in, the locked and disconnected ones included.
pub(crate) fn signed_in() -> windows::core::Result<usize> {
    Ok(count_signed_in(sessions()?))
}

fn count_signed_in(sessions: impl IntoIterator<Item = Presence>) -> usize {
    sessions
        .into_iter()
        .filter(|session| *session != Presence::Nobody)
        .count()
}

fn sessions() -> windows::core::Result<Vec<Presence>> {
    let ids: Vec<u32> = unsafe {
        let mut sessions: *mut WTS_SESSION_INFOW = std::ptr::null_mut();
        let mut count = 0u32;
        WTSEnumerateSessionsW(WTS_CURRENT_SERVER_HANDLE, 0, 1, &mut sessions, &mut count)?;
        let ids = std::slice::from_raw_parts(sessions, count as usize)
            .iter()
            .map(|session| session.SessionId)
            .collect();
        WTSFreeMemory(sessions as _);
        ids
    };
    Ok(ids.into_iter().map(presence_in).collect())
}

/// A session the agent cannot read counts as someone working; one that ended since it was listed
/// does not count.
fn presence_in(id: u32) -> Presence {
    let info = unsafe {
        let mut buffer = PWSTR::null();
        let mut bytes = 0u32;
        let read = WTSQuerySessionInformationW(
            WTS_CURRENT_SERVER_HANDLE,
            id,
            WTSSessionInfoEx,
            &mut buffer,
            &mut bytes,
        );
        match read {
            Ok(()) => {
                let info = (bytes as usize >= std::mem::size_of::<WTSINFOEXW>())
                    .then(|| *(buffer.0 as *const WTSINFOEXW));
                WTSFreeMemory(buffer.0 as _);
                info
            }
            Err(_) if session_ended(id) => return Presence::Nobody,
            Err(error) => {
                warn!("Session {id} cannot be read, it counts as someone working: {error}");
                None
            }
        }
    };
    match info {
        Some(info) if info.Level == 1 => {
            let session = unsafe { info.Data.WTSInfoExLevel1 };
            session_presence(
                session.SessionState,
                session.SessionFlags,
                &session.UserName,
            )
        }
        _ => Presence::Active,
    }
}

/// Asked by its state: `WTSSessionInfoEx` answers for a session that ended with an error that does
/// not say so.
fn session_ended(id: u32) -> bool {
    let mut buffer = PWSTR::null();
    let mut bytes = 0u32;
    let read = unsafe {
        WTSQuerySessionInformationW(
            WTS_CURRENT_SERVER_HANDLE,
            id,
            WTSConnectState,
            &mut buffer,
            &mut bytes,
        )
    };
    match read {
        Ok(()) => {
            unsafe { WTSFreeMemory(buffer.0 as _) };
            false
        }
        Err(error) => [ERROR_FILE_NOT_FOUND, ERROR_CTX_WINSTATION_NOT_FOUND]
            .iter()
            .any(|gone| error.code() == gone.to_hresult()),
    }
}

fn most_present(sessions: impl IntoIterator<Item = Presence>) -> Presence {
    sessions.into_iter().max().unwrap_or(Presence::Nobody)
}

/// A session without a user does not count; a locked or disconnected one is away; anything
/// else with a user, an unknown lock state included, is active.
fn session_presence(state: WTS_CONNECTSTATE_CLASS, flags: i32, user: &[u16]) -> Presence {
    if user.first().is_none_or(|first| *first == 0) {
        return Presence::Nobody;
    }
    let locked = state == WTSActive && flags == WTS_SESSIONSTATE_LOCK as i32;
    if locked || state == WTSDisconnected {
        Presence::Away
    } else {
        Presence::Active
    }
}

#[cfg(test)]
#[path = "windows_tests.rs"]
mod tests;
