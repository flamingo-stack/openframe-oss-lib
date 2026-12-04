#[cfg(target_os = "macos")]
mod macos;
#[cfg(windows)]
mod windows;

#[cfg(windows)]
pub use self::windows::{Caller, Connection, Listener};
#[cfg(target_os = "macos")]
pub use macos::{Caller, Connection, Listener};
