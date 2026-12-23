use std::fmt;
use std::path::PathBuf;
use std::process::ExitStatus;
use std::time::Duration;
use tokio::sync::oneshot;
use tokio::task::JoinHandle;

/// Parameters needed to launch the updater
pub struct UpdaterParams {
    pub binary_path: PathBuf,
    pub target_exe: PathBuf,
    pub service_name: String,
    pub update_state_path: String,
    pub target_version: String,
    pub boot_marker_path: PathBuf,
    pub lkg_path: PathBuf,
    pub transcript_path: PathBuf,
    /// Created by whichever acts first: the updater before it stops the service, or the client before it ends the updater. Unique per launch.
    pub stop_claim_path: PathBuf,
    pub rollback_only: bool,
}

/// An updater that exited, or hung and was ended, while this process was still alive, i.e. before it stopped the service.
pub struct EarlyExit {
    pub cause: EarlyExitCause,
    /// The end of what the updater printed, on one line.
    pub output: String,
}

pub enum EarlyExitCause {
    Exited(ExitStatus),
    /// Ended by the client after this long.
    Hung(Duration),
}

impl fmt::Display for EarlyExitCause {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Exited(status) => write!(f, "exited with {status}"),
            Self::Hung(limit) => write!(f, "was ended after hanging for {} s", limit.as_secs()),
        }
    }
}

/// Handle to a launched updater
pub struct LaunchedUpdater {
    /// Absent where the updater cannot be watched.
    pub exit_watch: Option<ExitWatch>,
}

pub struct ExitWatch {
    /// Resolves if the updater exits or is ended while this process is alive (None: the wait failed).
    pub exit: JoinHandle<Option<EarlyExit>>,
    /// Sent once if the updater is past its limit and is left running.
    pub left_running: oneshot::Receiver<()>,
}

#[cfg(windows)]
mod windows;
#[cfg(windows)]
pub use windows::launch_updater;
#[cfg(windows)]
pub(crate) use windows::stop_updater;
#[cfg(all(test, windows))]
pub(crate) use windows::tests::launch_updater_blocked_in_stop;

#[cfg(target_os = "macos")]
mod macos;
#[cfg(target_os = "macos")]
pub use macos::launch_updater;
#[cfg(target_os = "macos")]
pub(crate) use macos::stop_updater;

#[cfg(target_os = "linux")]
mod linux;
#[cfg(target_os = "linux")]
pub use linux::launch_updater;
