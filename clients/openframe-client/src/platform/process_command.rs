use std::ffi::OsStr;
use std::process::Command;

/// Without it every console child needs a window from session 0's desktop heap and dies with 0xc0000142 once that heap is full.
#[cfg(windows)]
pub(crate) const CREATE_NO_WINDOW: u32 = 0x0800_0000;

#[cfg(windows)]
pub(crate) fn windows_creation_flags() -> u32 {
    // A child of a terminal shares its console and needs no window; only a console-less parent (the service) makes it open one.
    if unsafe { winapi::um::wincon::GetConsoleWindow() }.is_null() {
        CREATE_NO_WINDOW
    } else {
        0
    }
}

#[cfg(windows)]
#[allow(clippy::disallowed_methods)]
pub fn std_command(program: impl AsRef<OsStr>) -> Command {
    use std::os::windows::process::CommandExt;

    let mut command = Command::new(program);
    command.creation_flags(windows_creation_flags());
    command
}

#[cfg(not(windows))]
pub fn std_command(program: impl AsRef<OsStr>) -> Command {
    Command::new(program)
}

pub(crate) fn tokio_command(program: impl AsRef<OsStr>) -> tokio::process::Command {
    std_command(program).into()
}
