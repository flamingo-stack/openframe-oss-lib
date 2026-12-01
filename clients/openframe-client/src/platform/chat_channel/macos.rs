use std::fmt;
use std::fs;
use std::future::Future;
use std::io;
use std::os::fd::AsRawFd;
use std::os::unix::fs::{DirBuilderExt, MetadataExt, PermissionsExt};
use std::path::{Path, PathBuf};

use anyhow::{ensure, Context, Result};
use core_foundation::base::TCFType;
use core_foundation::data::CFData;
use security_framework::os::macos::code_signing::{
    Flags, GuestAttributes, SecCode, SecRequirement,
};
use tokio::io::AsyncWriteExt;
use tokio::net::{UnixListener, UnixStream};

// Developer ID markers too: the team OU alone also matches the team's Apple Development certificates.
const CHAT_REQUIREMENT: &str = r#"identifier "com.openframe.chat" and anchor apple generic and certificate 1[field.1.2.840.113635.100.6.2.6] and certificate leaf[field.1.2.840.113635.100.6.1.13] and certificate leaf[subject.OU] = "F7LDSU8JPJ""#;

/// `sessionHasGraphicAccess` of Security/AuthSession.h.
const SESSION_HAS_GRAPHIC_ACCESS: u32 = 0x10;

/// `audit_token_t` of mach/message.h.
#[repr(C)]
#[derive(Clone, Copy)]
struct AuditToken([u32; 8]);

#[link(name = "bsm")]
extern "C" {
    fn audit_token_to_pid(token: AuditToken) -> libc::pid_t;
    fn audit_token_to_asid(token: AuditToken) -> libc::c_int;
}

#[link(name = "Security", kind = "framework")]
extern "C" {
    fn SessionGetInfo(session: u32, session_id: *mut u32, attributes: *mut u32) -> i32;
}

pub struct Listener(UnixListener);

impl Listener {
    /// Binds the socket `endpoint`, replacing one left behind by an earlier agent process.
    pub fn bind(endpoint: &str) -> Result<Self> {
        let socket = Path::new(endpoint);
        let dir = socket
            .parent()
            .with_context(|| format!("{endpoint} has no directory"))?;
        prepare_directory(dir)?;

        match fs::remove_file(socket) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => {
                return Err(e).with_context(|| format!("cannot remove the old {endpoint}"));
            }
            _ => {}
        }
        let listener =
            UnixListener::bind(socket).with_context(|| format!("cannot bind {endpoint}"))?;
        // Connecting needs write permission on the socket.
        fs::set_permissions(socket, fs::Permissions::from_mode(0o666))
            .with_context(|| format!("cannot open {endpoint} to the users"))?;
        Ok(Self(listener))
    }

    pub async fn accept(&mut self) -> Result<Connection> {
        let (stream, _) = self
            .0
            .accept()
            .await
            .context("cannot accept a connection")?;
        Ok(Connection(stream))
    }
}

fn prepare_directory(dir: &Path) -> Result<()> {
    match fs::DirBuilder::new().mode(0o755).create(dir) {
        Err(e) if e.kind() != io::ErrorKind::AlreadyExists => {
            return Err(e).with_context(|| format!("cannot create {}", dir.display()));
        }
        _ => {}
    }
    let found = fs::symlink_metadata(dir)
        .with_context(|| format!("cannot read the owner of {}", dir.display()))?;
    // The agent runs as root, so its own uid is root's.
    ensure!(
        found.is_dir() && found.uid() == unsafe { libc::geteuid() },
        "{} is not a directory owned by the agent",
        dir.display()
    );
    fs::set_permissions(dir, fs::Permissions::from_mode(0o755))
        .with_context(|| format!("cannot set the mode of {}", dir.display()))
}

pub struct Connection(UnixStream);

impl Connection {
    pub fn caller(&self) -> Result<Caller> {
        let mut token = AuditToken([0; 8]);
        let mut len = std::mem::size_of::<AuditToken>() as libc::socklen_t;
        let status = unsafe {
            libc::getsockopt(
                self.0.as_raw_fd(),
                libc::SOL_LOCAL,
                libc::LOCAL_PEERTOKEN,
                (&mut token as *mut AuditToken).cast(),
                &mut len,
            )
        };
        if status != 0 {
            return Err(io::Error::last_os_error()).context("cannot read its audit token");
        }
        Ok(Caller { token })
    }

    pub async fn answer(mut self, payload: &[u8]) -> Result<()> {
        self.0
            .write_all(payload)
            .await
            .context("cannot write the answer")?;
        // Ends the answer even when a child process started meanwhile has inherited the socket.
        self.0.shutdown().await.context("cannot end the answer")
    }
}

pub struct Caller {
    token: AuditToken,
}

impl Caller {
    pub fn check_session(&self) -> Result<()> {
        let session = unsafe { audit_token_to_asid(self.token) } as u32;
        let (mut id, mut attributes) = (0, 0);
        let status = unsafe { SessionGetInfo(session, &mut id, &mut attributes) };
        ensure!(
            status == 0,
            "cannot read its audit session {session} (status {status})"
        );
        ensure!(
            has_graphic_access(attributes),
            "its audit session {session} has no graphic access"
        );
        Ok(())
    }

    /// The signature identifies the chat wherever it is installed, so `_installed_chat` is never read.
    pub async fn check_binary(
        &self,
        _installed_chat: impl Future<Output = Result<PathBuf>>,
    ) -> Result<()> {
        let token = self.token;
        tokio::task::spawn_blocking(move || check_signature(token, CHAT_REQUIREMENT))
            .await
            .context("its signature check did not finish")?
    }
}

impl fmt::Display for Caller {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "pid {}", unsafe { audit_token_to_pid(self.token) })
    }
}

fn has_graphic_access(attributes: u32) -> bool {
    attributes & SESSION_HAS_GRAPHIC_ACCESS != 0
}

fn check_signature(token: AuditToken, requirement: &str) -> Result<()> {
    let requirement: SecRequirement = requirement
        .parse()
        .context("the signature requirement is not valid")?;
    let token: Vec<u8> = token.0.iter().flat_map(|word| word.to_ne_bytes()).collect();
    let token = CFData::from_buffer(&token);
    let mut attributes = GuestAttributes::new();
    attributes.set_audit_token(token.as_concrete_TypeRef());
    SecCode::copy_guest_with_attribues(None, &attributes, Flags::NONE)
        .context("cannot read its code signature")?
        .check_validity(Flags::NONE, &requirement)
        .context("its code signature is not the chat's")
}

#[cfg(test)]
#[path = "macos_tests.rs"]
mod tests;
