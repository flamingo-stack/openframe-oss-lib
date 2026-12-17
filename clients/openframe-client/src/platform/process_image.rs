use std::ffi::OsString;
use std::os::windows::ffi::OsStringExt;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle, RawHandle};
use std::path::PathBuf;

use anyhow::{Context, Result};
use windows::core::PWSTR;
use windows::Win32::Foundation::HANDLE;
use windows::Win32::System::Threading::{
    OpenProcess, QueryFullProcessImageNameW, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
};

/// The longest path Windows can return, in UTF-16 units.
const MAX_IMAGE_PATH: usize = 32768;

/// The file `pid` runs from, under its current name: a binary renamed while it runs reports the new one.
pub(crate) fn image_path(pid: u32) -> Result<PathBuf> {
    let mut buffer = vec![0u16; MAX_IMAGE_PATH];
    let mut len = buffer.len() as u32;
    unsafe {
        let process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid)
            .with_context(|| format!("cannot open its process {pid}"))?;
        let process = OwnedHandle::from_raw_handle(process.0 as RawHandle);
        QueryFullProcessImageNameW(
            HANDLE(process.as_raw_handle() as isize),
            PROCESS_NAME_WIN32,
            PWSTR(buffer.as_mut_ptr()),
            &mut len,
        )
        .with_context(|| format!("cannot read the image of {pid}"))?;
    }
    Ok(OsString::from_wide(&buffer[..len as usize]).into())
}
