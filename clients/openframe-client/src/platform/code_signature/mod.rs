use std::path::Path;

use anyhow::Result;

#[cfg(target_os = "macos")]
mod macos;
#[cfg(windows)]
mod windows;

#[cfg(target_os = "macos")]
pub(crate) use macos::FLAMINGO_DEVELOPER_ID;

/// A path inside a `.app` is checked as its bundle; `identifier` narrows the check on macOS only.
pub fn verify_flamingo_signed(path: &Path, identifier: Option<&str>) -> Result<()> {
    #[cfg(target_os = "macos")]
    return macos::verify(path, identifier);
    #[cfg(windows)]
    {
        let _ = identifier;
        windows::verify(path)
    }
    #[cfg(not(any(target_os = "macos", windows)))]
    {
        let _ = (path, identifier);
        Ok(())
    }
}
