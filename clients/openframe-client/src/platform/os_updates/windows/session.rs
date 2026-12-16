use std::time::Duration;

use super::model::{Manageability, Reading, RebootPending, UpdateId, WindowsUpdate};
pub use crate::platform::user_session::Presence;

/// Another install runs, by Windows itself or by someone else.
pub const WU_E_OPERATIONINPROGRESS: i32 = 0x8024_0009_u32 as i32;
pub const WU_E_INSTALL_NOT_ALLOWED: i32 = 0x8024_0016_u32 as i32;
/// The update must be downloaded again before it installs.
pub const WU_E_UH_NEEDANOTHERDOWNLOAD: i32 = 0x8024_200D_u32 as i32;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Source {
    Cache,
    Online,
}

/// One update as Windows Update describes it now, whatever its state.
#[derive(Debug, Clone)]
pub struct Found {
    pub id: UpdateId,
    pub update: WindowsUpdate,
    pub is_installed: bool,
    pub is_hidden: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OperationResult {
    NotStarted,
    InProgress,
    Succeeded,
    SucceededWithErrors,
    Failed,
    Aborted,
}

impl OperationResult {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            0 => Some(Self::NotStarted),
            1 => Some(Self::InProgress),
            2 => Some(Self::Succeeded),
            3 => Some(Self::SucceededWithErrors),
            4 => Some(Self::Failed),
            5 => Some(Self::Aborted),
            _ => None,
        }
    }
}

/// What Windows answered for one update of a download or an install.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Attempt {
    pub result: Option<OperationResult>,
    pub hresult: i32,
    pub reboot_required: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Installation {
    /// Windows wants a restart before it installs this batch.
    RestartFirst,
    Ran {
        updates: Vec<(UpdateId, Attempt)>,
        reboot_required: bool,
    },
}

#[derive(Debug, Clone)]
pub struct Gate {
    pub reboot_pending: RebootPending,
    pub manageability: Manageability,
}

/// One Windows Update session, used on the thread that opened it.
pub trait UpdateSession {
    fn gate(&mut self) -> Gate;
    /// Ends the pause a user set in Settings: it hides every update. `false` when there is none.
    /// Windows' own automatic updates are off then. The caller checks first that the device is
    /// manageable.
    fn lift_pause(&mut self) -> std::io::Result<bool>;
    /// Remembers what it found, so the calls below act on exactly those updates.
    fn find(&mut self, ids: &[UpdateId], source: Source) -> Reading<Vec<Found>>;
    fn accept_eula(&mut self, id: &UpdateId) -> Reading<()>;
    fn download(&mut self, ids: &[UpdateId]) -> Reading<Vec<(UpdateId, Attempt)>>;
    fn install(&mut self, ids: &[UpdateId]) -> Reading<Installation>;
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RestartAnswer {
    Started,
    AlreadyUnderway,
    /// A shutdown someone scheduled is left as it is: it may be a power-off, or come much
    /// later, so the agent does not count it as its restart.
    ShutdownScheduled,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RestartFailure {
    /// The agent may not shut Windows down.
    Denied,
    Failed {
        code: u32,
    },
}

/// What updating needs from the device.
pub trait Machine: Send + Sync {
    fn open_session(&self) -> Reading<Box<dyn UpdateSession>>;
    /// Asks Windows to restart after `grace`; a shutdown already scheduled is left as it is.
    fn restart(&self, grace: Duration) -> Result<RestartAnswer, RestartFailure>;
    fn presence(&self) -> Reading<Presence>;
    /// In how many sessions someone is signed in.
    fn signed_in(&self) -> Reading<usize>;
    /// `None`: a product type Windows does not write.
    fn is_server(&self) -> Reading<Option<bool>>;
}

#[cfg(target_os = "windows")]
fn sessions_unread(error: windows::core::Error) -> super::model::ReadError {
    super::model::ReadError {
        step: "WTSEnumerateSessionsW",
        hresult: Some(error.code().0),
        message: std::io::Error::from_raw_os_error(error.code().0).to_string(),
    }
}

#[cfg(not(target_os = "windows"))]
fn no_sessions() -> super::model::ReadError {
    super::model::ReadError {
        step: "WTS",
        hresult: None,
        message: "Windows sessions exist on Windows only".to_string(),
    }
}

/// The device the agent runs on.
pub struct System;

impl Machine for System {
    #[cfg(target_os = "windows")]
    fn open_session(&self) -> Reading<Box<dyn UpdateSession>> {
        super::wua_session::WuaSession::open()
            .map(|session| Box::new(session) as Box<dyn UpdateSession>)
    }

    #[cfg(not(target_os = "windows"))]
    fn open_session(&self) -> Reading<Box<dyn UpdateSession>> {
        Err(super::model::ReadError {
            step: "WUA",
            hresult: None,
            message: "Windows Update exists on Windows only".to_string(),
        })
    }

    #[cfg(target_os = "windows")]
    fn restart(&self, grace: Duration) -> Result<RestartAnswer, RestartFailure> {
        crate::platform::windows_restart::restart(grace)
    }

    #[cfg(not(target_os = "windows"))]
    fn restart(&self, _grace: Duration) -> Result<RestartAnswer, RestartFailure> {
        Err(RestartFailure::Denied)
    }

    #[cfg(target_os = "windows")]
    fn presence(&self) -> Reading<Presence> {
        crate::platform::user_session::presence().map_err(sessions_unread)
    }

    #[cfg(not(target_os = "windows"))]
    fn presence(&self) -> Reading<Presence> {
        Err(no_sessions())
    }

    #[cfg(target_os = "windows")]
    fn signed_in(&self) -> Reading<usize> {
        crate::platform::user_session::signed_in().map_err(sessions_unread)
    }

    #[cfg(not(target_os = "windows"))]
    fn signed_in(&self) -> Reading<usize> {
        Err(no_sessions())
    }

    #[cfg(target_os = "windows")]
    fn is_server(&self) -> Reading<Option<bool>> {
        super::machine::system_facts().map(|system| system.is_server())
    }

    #[cfg(not(target_os = "windows"))]
    fn is_server(&self) -> Reading<Option<bool>> {
        Err(super::model::ReadError {
            step: "ProductType",
            hresult: None,
            message: "the product type exists on Windows only".to_string(),
        })
    }
}

#[cfg(all(test, target_os = "windows"))]
#[path = "session_tests.rs"]
mod tests;
