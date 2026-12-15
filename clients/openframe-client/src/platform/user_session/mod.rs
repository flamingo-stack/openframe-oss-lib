#[cfg(target_os = "macos")]
mod macos;
#[cfg(windows)]
mod windows;

#[cfg(target_os = "macos")]
pub use macos::{get_console_user, is_gui_session_ready, is_process_running, launch_as_user};
#[cfg(target_os = "macos")]
pub(crate) use macos::{is_login_user, session_user, user_homes};

#[cfg(windows)]
pub(crate) use self::windows::{
    launch_app_in_session, launch_in_user_session, presence, session_user, signed_in, user_homes,
};

/// Who is at the device, from the least to the most present.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Presence {
    /// No user is signed in.
    Nobody,
    /// Someone is signed in, but every such session is locked or disconnected.
    Away,
    /// Someone works in an unlocked session, or the agent cannot tell.
    Active,
}

/// The user a process's session belongs to; unknown off macOS and Windows.
#[cfg(not(any(target_os = "macos", windows)))]
pub(crate) fn session_user(_session: Option<u32>) -> Option<String> {
    None
}

/// No user home folders are looked up off macOS and Windows.
#[cfg(not(any(target_os = "macos", windows)))]
pub(crate) fn user_homes() -> Vec<std::path::PathBuf> {
    Vec::new()
}
