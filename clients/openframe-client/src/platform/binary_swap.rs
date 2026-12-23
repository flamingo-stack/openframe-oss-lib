//! Replaces a binary by renames, so a running one is never overwritten and the last working one can be put back.

use anyhow::{bail, Context, Result};
use std::path::{Path, PathBuf};
use tracing::{info, warn};
use uuid::Uuid;

use super::binary_writer::write_executable;

/// Puts `new_exe` where no agent is registered.
pub(crate) async fn place_binary(new_exe: &Path, target: &Path) -> Result<()> {
    let mut swap = BinarySwap::stage(new_exe, target).await?;
    if let Err(e) = swap.apply() {
        if let Err(back) = swap.restore() {
            warn!("Failed to put the previous binary back: {:#}", back);
        }
        return Err(e);
    }
    swap.confirm();
    Ok(())
}

/// All files are in one folder, so each step is a rename.
/// Uninstall removes leftovers by the binary's name prefix.
pub(crate) struct BinarySwap {
    target: PathBuf,
    staged: PathBuf,
    /// The last binary that worked; it exists only until the new one passes its check.
    old: PathBuf,
    /// Set by `apply`: a `.replaced` left by an interrupted reinstall is not ours to put back.
    had_old: Option<bool>,
}

impl BinarySwap {
    pub(crate) async fn stage(new_exe: &Path, target: &Path) -> Result<Self> {
        let swap = Self {
            target: target.to_path_buf(),
            staged: beside(target, ".new"),
            old: beside(target, ".replaced"),
            had_old: None,
        };
        let bytes = std::fs::read(new_exe)
            .with_context(|| format!("Failed to read {}", new_exe.display()))?;
        // A new file, not `fs::copy`: on macOS that keeps the user who downloaded it as the owner of a root binary
        match std::fs::remove_file(&swap.staged) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => {
                return Err(e)
                    .with_context(|| format!("Failed to remove {}", swap.staged.display()));
            }
            _ => {}
        }
        write_executable(&bytes, &swap.staged).await?;
        Ok(swap)
    }

    pub(crate) fn apply(&mut self) -> Result<()> {
        info!("Installing OpenFrame binary to: {}", self.target.display());
        self.had_old = Some(self.target.exists() || self.old.exists());
        // Never overwrite a running binary: Windows refuses, macOS kills the new one at each start
        if self.target.exists() {
            if self.old.exists() {
                // An interrupted reinstall left the target unchecked
                discard(&self.target)?;
            } else {
                std::fs::rename(&self.target, &self.old)
                    .with_context(|| format!("Failed to move {} aside", self.target.display()))?;
            }
        }
        std::fs::rename(&self.staged, &self.target)
            .with_context(|| format!("Failed to move binary to {}", self.target.display()))
    }

    /// Also works after an `apply` that failed halfway.
    pub(crate) fn restore(&self) -> Result<()> {
        match self.had_old {
            None => return Ok(()),
            Some(false) => bail!("The old binary was already missing"),
            Some(true) => {}
        }
        if self.old.exists() {
            if self.target.exists() {
                discard(&self.target)?;
            }
            std::fs::rename(&self.old, &self.target)
                .with_context(|| format!("Failed to restore {}", self.target.display()))?;
        }
        Ok(())
    }

    /// The last working binary, kept until `confirm`.
    pub(crate) fn old(&self) -> &Path {
        &self.old
    }

    /// The new binary works, so the old one is not needed.
    pub(crate) fn confirm(&self) {
        if self.old.exists() {
            if let Err(e) = discard(&self.old) {
                warn!("Failed to remove the old binary: {:#}", e);
            }
        }
    }
}

/// Windows can rename a running binary but not delete it, so its name is freed first.
pub(crate) fn discard(binary: &Path) -> Result<()> {
    let unused = beside(binary, &format!(".{}.old", Uuid::new_v4()));
    std::fs::rename(binary, &unused)
        .with_context(|| format!("Failed to move {} aside", binary.display()))?;
    if let Err(e) = std::fs::remove_file(&unused) {
        warn!("Failed to remove {}: {}", unused.display(), e);
    }
    Ok(())
}

pub(crate) fn beside(binary: &Path, suffix: &str) -> PathBuf {
    let mut path = binary.as_os_str().to_os_string();
    path.push(suffix);
    path.into()
}

impl Drop for BinarySwap {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.staged);
    }
}

#[cfg(test)]
#[path = "binary_swap_tests.rs"]
mod tests;
