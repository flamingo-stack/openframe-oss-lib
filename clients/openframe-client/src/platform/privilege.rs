use windows::core::{Result, PCWSTR};
use windows::Win32::Foundation::{CloseHandle, GetLastError, ERROR_NOT_ALL_ASSIGNED, HANDLE, LUID};
use windows::Win32::Security::{
    AdjustTokenPrivileges, LookupPrivilegeValueW, LUID_AND_ATTRIBUTES, SE_PRIVILEGE_ENABLED,
    TOKEN_ADJUST_PRIVILEGES, TOKEN_PRIVILEGES, TOKEN_QUERY,
};
use windows::Win32::System::Threading::{GetCurrentProcess, OpenProcessToken};

/// Enables a privilege in the agent's process token; `Ok(false)` when the token does not hold it.
pub fn enable(name: PCWSTR) -> Result<bool> {
    unsafe {
        let mut token = HANDLE::default();
        OpenProcessToken(
            GetCurrentProcess(),
            TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY,
            &mut token,
        )?;
        let mut luid = LUID::default();
        let adjusted = LookupPrivilegeValueW(PCWSTR::null(), name, &mut luid)
            .and_then(|()| {
                let privileges = TOKEN_PRIVILEGES {
                    PrivilegeCount: 1,
                    Privileges: [LUID_AND_ATTRIBUTES {
                        Luid: luid,
                        Attributes: SE_PRIVILEGE_ENABLED,
                    }],
                };
                AdjustTokenPrivileges(token, false, Some(&privileges), 0, None, None)
            })
            .map(|()| match GetLastError() {
                Err(error) => error.code() != ERROR_NOT_ALL_ASSIGNED.to_hresult(),
                Ok(()) => true,
            });
        let _ = CloseHandle(token);
        adjusted
    }
}

#[cfg(test)]
#[path = "privilege_tests.rs"]
mod tests;
