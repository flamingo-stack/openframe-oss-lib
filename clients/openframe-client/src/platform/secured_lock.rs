use anyhow::Result;

use super::DirectoryManager;

/// Leaves `secured` to root, SYSTEM and Administrators; on Windows also stops users writing anywhere in the data folder.
pub async fn apply(directories: &DirectoryManager) -> Result<()> {
    // Dev mode keeps everything in the developer's own folder, which a lock would take from them.
    if directories.is_development_mode() {
        return Ok(());
    }
    #[cfg(target_os = "macos")]
    {
        macos::apply(directories.secured_dir())
    }
    #[cfg(windows)]
    {
        windows::apply(directories.app_support_dir(), directories.secured_dir()).await
    }
    #[cfg(target_os = "linux")]
    {
        let _ = directories;
        Ok(())
    }
}

#[cfg(target_os = "macos")]
mod macos {
    use std::fs::{self, Permissions};
    use std::io::ErrorKind;
    use std::os::unix::fs::PermissionsExt;
    use std::path::Path;

    use anyhow::Result;

    // The folder is root-owned (the directory health check refuses anything else), so its mode is the lock.
    pub(super) fn apply(secured: &Path) -> Result<()> {
        fs::set_permissions(secured, Permissions::from_mode(0o700))?;
        for entry in fs::read_dir(secured)?.flatten() {
            if entry.file_type().is_ok_and(|t| t.is_symlink()) {
                continue;
            }
            match fs::set_permissions(entry.path(), Permissions::from_mode(0o600)) {
                Err(e) if e.kind() != ErrorKind::NotFound => return Err(e.into()),
                _ => {}
            }
        }
        Ok(())
    }
}

#[cfg(windows)]
mod windows {
    use std::os::windows::fs::FileTypeExt;
    use std::path::Path;
    use std::process::Stdio;
    use std::time::Duration;

    use anyhow::{ensure, Context, Result};

    use crate::platform::process_command::tokio_command;

    const ICACLS_TIMEOUT: Duration = Duration::from_secs(120);
    const SYSTEM_FULL: &str = "*S-1-5-18:(OI)(CI)F";
    const ADMINS_FULL: &str = "*S-1-5-32-544:(OI)(CI)F";
    const USERS_READ: &str = "*S-1-5-32-545:(OI)(CI)RX";

    pub(super) async fn apply(root: &Path, secured: &Path) -> Result<()> {
        let mut results = vec![
            icacls(
                root,
                &[
                    "/inheritance:r",
                    "/grant:r",
                    SYSTEM_FULL,
                    ADMINS_FULL,
                    USERS_READ,
                ],
            )
            .await,
        ];
        // `icacls /T` walks into junctions, even with `/L`, so the recursive passes run only once none is left.
        match remove_links(root) {
            Ok(()) => {
                // Drops ACEs a user added to a file they created; `secured` is never reset, so it is never readable mid-pass.
                match std::fs::read_dir(root) {
                    Ok(entries) => {
                        for entry in entries.flatten().filter(|entry| entry.path() != secured) {
                            results
                                .push(icacls(&entry.path(), &["/reset", "/T", "/C", "/Q"]).await);
                        }
                    }
                    Err(e) => results.push(Err(e.into())),
                }
                // A user who created a file here keeps no owner's right to change its ACL.
                results.push(icacls(root, &["/setowner", "*S-1-5-32-544", "/T", "/C", "/Q"]).await);
            }
            Err(e) => results.push(Err(e.context("cannot remove links under the data folder"))),
        }
        results.push(
            icacls(
                secured,
                &["/inheritance:r", "/grant:r", SYSTEM_FULL, ADMINS_FULL],
            )
            .await,
        );
        results.into_iter().collect()
    }

    /// Deletes every junction and symbolic link under `dir`, never what it points at.
    fn remove_links(dir: &Path) -> Result<()> {
        for entry in std::fs::read_dir(dir)? {
            let entry = entry?;
            let kind = entry.file_type()?;
            if kind.is_symlink_dir() {
                std::fs::remove_dir(entry.path())?;
            } else if kind.is_symlink_file() {
                std::fs::remove_file(entry.path())?;
            } else if kind.is_dir() {
                remove_links(&entry.path())?;
            }
        }
        Ok(())
    }

    async fn icacls(path: &Path, args: &[&str]) -> Result<()> {
        let mut command = tokio_command("icacls");
        command
            .arg(path)
            .args(args)
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .kill_on_drop(true);
        let status = tokio::time::timeout(ICACLS_TIMEOUT, command.status())
            .await
            .with_context(|| format!("icacls {} {} timed out", path.display(), args[0]))??;
        ensure!(
            status.success(),
            "icacls {} {} exited with {}",
            path.display(),
            args[0],
            status
        );
        Ok(())
    }
}

#[cfg(test)]
#[path = "secured_lock_tests.rs"]
mod tests;
