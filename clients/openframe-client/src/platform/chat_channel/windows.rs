use std::fmt;
use std::future::Future;
use std::os::windows::io::AsRawHandle;
use std::path::{Path, PathBuf};

use anyhow::{ensure, Context, Result};
use tokio::io::AsyncWriteExt;
use tokio::net::windows::named_pipe::{NamedPipeServer, ServerOptions};
use windows::Win32::Foundation::HANDLE;
use windows::Win32::Security::SECURITY_ATTRIBUTES;
use windows::Win32::System::Pipes::{GetNamedPipeClientProcessId, GetNamedPipeClientSessionId};

use crate::platform::process_image::image_path;
use crate::utils::windows_helpers::SecurityDescriptor;

/// Owned by SYSTEM, which alone may create instances; an interactive user may only read.
const PIPE_SDDL: &str = "O:SYG:SYD:P(A;;GA;;;SY)(A;;GR;;;IU)";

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
        let pipe = HANDLE(self.0.as_raw_handle() as isize);
        let (mut pid, mut session) = (0, 0);
        unsafe {
            GetNamedPipeClientProcessId(pipe, &mut pid).context("cannot read its pid")?;
            // From the pipe itself, so a reused pid cannot lend another session.
            GetNamedPipeClientSessionId(pipe, &mut session).context("cannot read its session")?;
        }
        let image = image_path(pid)?.with_context(|| format!("process {pid} is gone"))?;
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
