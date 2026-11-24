use std::ffi::OsString;
use std::fmt;
use std::future::Future;
use std::os::windows::ffi::OsStringExt;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle, RawHandle};
use std::path::{Path, PathBuf};

use anyhow::{ensure, Context, Result};
use tokio::io::AsyncWriteExt;
use tokio::net::windows::named_pipe::{NamedPipeServer, ServerOptions};
use windows::core::PWSTR;
use windows::Win32::Foundation::HANDLE;
use windows::Win32::Security::SECURITY_ATTRIBUTES;
use windows::Win32::System::Pipes::GetNamedPipeClientProcessId;
use windows::Win32::System::Threading::{
    OpenProcess, QueryFullProcessImageNameW, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
};

use crate::platform::process_snapshot::session_of;
use crate::utils::windows_helpers::SecurityDescriptor;

/// Owned by SYSTEM, which alone may create instances; an interactive user may only read.
const PIPE_SDDL: &str = "O:SYG:SYD:P(A;;GA;;;SY)(A;;GR;;;IU)";

/// The longest path Windows can return, in UTF-16 units.
const MAX_IMAGE_PATH: usize = 32768;

pub struct Listener {
    name: String,
    sddl: &'static str,
    next: NamedPipeServer,
}

impl Listener {
    /// Creates the pipe `endpoint`; fails while another process holds that name.
    pub fn bind(endpoint: &str) -> Result<Self> {
        Self::bind_with(endpoint, PIPE_SDDL)
    }

    fn bind_with(name: &str, sddl: &'static str) -> Result<Self> {
        Ok(Self {
            name: name.to_string(),
            sddl,
            next: create_instance(name, sddl, true)?,
        })
    }

    pub async fn accept(&mut self) -> Result<Connection> {
        self.next
            .connect()
            .await
            .context("cannot accept a connection")?;
        // Created before this caller is handled, so the name always has a free instance.
        let next = create_instance(&self.name, self.sddl, false)?;
        Ok(Connection(std::mem::replace(&mut self.next, next)))
    }
}

fn create_instance(name: &str, sddl: &str, first: bool) -> Result<NamedPipeServer> {
    let descriptor = SecurityDescriptor::from_sddl(sddl)?;
    let mut attributes = SECURITY_ATTRIBUTES {
        nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
        lpSecurityDescriptor: descriptor.get().0,
        bInheritHandle: false.into(),
    };
    let mut options = ServerOptions::new();
    options
        .access_inbound(false)
        .access_outbound(true)
        .first_pipe_instance(first)
        .reject_remote_clients(true);
    unsafe {
        options.create_with_security_attributes_raw(
            name,
            (&mut attributes as *mut SECURITY_ATTRIBUTES).cast(),
        )
    }
    .with_context(|| format!("cannot create {name}"))
}

pub struct Connection(NamedPipeServer);

impl Connection {
    pub fn caller(&self) -> Result<Caller> {
        let mut pid = 0;
        unsafe {
            GetNamedPipeClientProcessId(HANDLE(self.0.as_raw_handle() as isize), &mut pid)
                .context("cannot read its pid")?;
        }
        let process = unsafe {
            let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid)
                .with_context(|| format!("cannot open its process {pid}"))?;
            OwnedHandle::from_raw_handle(handle.0 as RawHandle)
        };
        let image =
            image_of(&process).with_context(|| format!("cannot read the image of {pid}"))?;
        // Read while the handle is open, so the pid still names that process.
        let session =
            session_of(pid).with_context(|| format!("cannot read the session of {pid}"))?;
        Ok(Caller {
            pid,
            image,
            session,
        })
    }

    /// Sends the whole answer and closes the pipe; what is written stays readable for the caller.
    pub async fn answer(mut self, payload: &[u8]) -> Result<()> {
        self.0
            .write_all(payload)
            .await
            .context("cannot write the answer")
    }
}

fn image_of(process: &OwnedHandle) -> Result<PathBuf> {
    let mut buffer = vec![0u16; MAX_IMAGE_PATH];
    let mut len = buffer.len() as u32;
    unsafe {
        QueryFullProcessImageNameW(
            HANDLE(process.as_raw_handle() as isize),
            PROCESS_NAME_WIN32,
            PWSTR(buffer.as_mut_ptr()),
            &mut len,
        )?;
    }
    Ok(OsString::from_wide(&buffer[..len as usize]).into())
}

/// The process at the other end of a connection.
pub struct Caller {
    pid: u32,
    image: PathBuf,
    session: u32,
}

impl Caller {
    pub fn check_session(&self) -> Result<()> {
        ensure!(self.session != 0, "it runs in session 0");
        Ok(())
    }

    /// Compares names, not file identity: a hard link to the chat elsewhere is not the installed chat.
    pub async fn check_binary(
        &self,
        installed_chat: impl Future<Output = Result<PathBuf>>,
    ) -> Result<()> {
        let installed = installed_chat.await?;
        // Only our own path is resolved: opening the caller's as SYSTEM could reach a server it chose.
        let installed = tokio::fs::canonicalize(&installed)
            .await
            .with_context(|| format!("cannot resolve the installed {}", installed.display()))?;
        ensure!(
            is_same_path(&self.image, &installed),
            "its image is not the installed {}",
            installed.display()
        );
        Ok(())
    }
}

impl fmt::Display for Caller {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "pid {}, image {}", self.pid, self.image.display())
    }
}

fn is_same_path(image: &Path, resolved: &Path) -> bool {
    fn plain(path: &Path) -> String {
        let path = path.to_string_lossy();
        path.strip_prefix(r"\\?\").unwrap_or(&path).to_string()
    }
    plain(image).eq_ignore_ascii_case(&plain(resolved))
}

#[cfg(test)]
#[path = "windows_tests.rs"]
mod tests;
