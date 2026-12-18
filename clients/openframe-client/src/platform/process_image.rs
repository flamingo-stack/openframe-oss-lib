use std::ffi::OsString;
use std::os::windows::ffi::OsStringExt;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle, RawHandle};
use std::path::PathBuf;

use anyhow::{Context, Result};
use windows::core::PWSTR;
use windows::Win32::Foundation::{ERROR_INVALID_PARAMETER, HANDLE, STILL_ACTIVE};
use windows::Win32::System::Threading::{
    GetExitCodeProcess, OpenProcess, QueryFullProcessImageNameW, PROCESS_NAME_WIN32,
    PROCESS_QUERY_LIMITED_INFORMATION,
};

/// The longest path Windows can return, in UTF-16 units.
const MAX_IMAGE_PATH: usize = 32768;

/// The file `pid` runs from, under its current name: a binary renamed while it runs reports the new one.
/// `None` when the process has exited, even while another handle still keeps its pid.
pub(crate) fn image_path(pid: u32) -> Result<Option<PathBuf>> {
    let mut buffer = vec![0u16; MAX_IMAGE_PATH];
    let mut len = buffer.len() as u32;
    unsafe {
        let process = match OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) {
            Ok(process) => process,
            Err(e) if e.code() == ERROR_INVALID_PARAMETER.to_hresult() => return Ok(None),
            Err(e) => return Err(e).with_context(|| format!("cannot open its process {pid}")),
        };
        let process = OwnedHandle::from_raw_handle(process.0 as RawHandle);
        let handle = HANDLE(process.as_raw_handle() as isize);
        let mut exit_code = 0;
        GetExitCodeProcess(handle, &mut exit_code)
            .with_context(|| format!("cannot read whether {pid} has exited"))?;
        if exit_code != STILL_ACTIVE.0 as u32 {
            return Ok(None);
        }
        QueryFullProcessImageNameW(
            handle,
            PROCESS_NAME_WIN32,
            PWSTR(buffer.as_mut_ptr()),
            &mut len,
        )
        .with_context(|| format!("cannot read the image of {pid}"))?;
    }
    Ok(Some(OsString::from_wide(&buffer[..len as usize]).into()))
}

#[cfg(test)]
#[path = "process_image_tests.rs"]
mod tests;
