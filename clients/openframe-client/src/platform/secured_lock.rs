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
    use std::path::Path;
    use std::process::Stdio;
    use std::time::Duration;

    use anyhow::{ensure, Context, Result};
    use tokio::process::Command;

    use crate::platform::process_command::tokio_command;

    const COMMAND_TIMEOUT: Duration = Duration::from_secs(120);
    const SYSTEM_FULL: &str = "*S-1-5-18:(OI)(CI)F";
    const ADMINS_FULL: &str = "*S-1-5-32-544:(OI)(CI)F";
    const USERS_READ: &str = "*S-1-5-32-545:(OI)(CI)RX";
    const RESET: [&str; 4] = ["/reset", "/C", "/L", "/Q"];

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
            icacls(
                secured,
                &["/inheritance:r", "/grant:r", SYSTEM_FULL, ADMINS_FULL],
            )
            .await,
            take_ownership(root).await,
        ];
        // One folder per call and no `/T`: a recursive icacls pass walks into junctions, even with `/L`.
        let mut dirs = vec![root.to_path_buf()];
        while let Some(dir) = dirs.pop() {
            let entries: Vec<_> = match std::fs::read_dir(&dir) {
                Ok(entries) => entries.flatten().collect(),
                Err(e) => {
                    results.push(Err(e).with_context(|| format!("cannot list {}", dir.display())));
                    continue;
                }
            };
            // At the root each entry goes alone, so `secured` keeps the ACL set above.
            let targets = if dir == root {
                entries.iter().map(|entry| entry.path()).collect()
            } else if entries.is_empty() {
                vec![]
            } else {
                vec![dir.join("*")]
            };
            for target in targets {
                // Owner first, so whoever planted the file cannot re-grant itself access after the reset.
                results.push(take_ownership(&target).await);
                if target != secured {
                    results.push(icacls(&target, &RESET).await);
                }
            }
            // Junctions and symbolic links are not `is_dir`, so the walk never leaves the data folder.
            dirs.extend(
                entries
                    .iter()
                    .filter(|entry| entry.file_type().is_ok_and(|t| t.is_dir()))
                    .map(|entry| entry.path()),
            );
        }
        results.into_iter().collect()
    }

    async fn icacls(path: &Path, args: &[&str]) -> Result<()> {
        let mut command = tokio_command("icacls");
        command.arg(path).args(args);
        run(command, &format!("icacls {} {}", path.display(), args[0])).await
    }

    // Unlike icacls /setowner, takeown uses the take-ownership privilege, so an ACL that shuts SYSTEM out cannot stop it.
    async fn take_ownership(path: &Path) -> Result<()> {
        let mut command = tokio_command("takeown");
        command.arg("/F").arg(path).arg("/A");
        run(command, &format!("takeown {}", path.display())).await
    }

    async fn run(mut command: Command, what: &str) -> Result<()> {
        command
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .kill_on_drop(true);
        let status = tokio::time::timeout(COMMAND_TIMEOUT, command.status())
            .await
            .with_context(|| format!("{what} timed out"))??;
        ensure!(status.success(), "{what} exited with {status}");
        Ok(())
    }
}

#[cfg(test)]
#[path = "secured_lock_tests.rs"]
mod tests;
