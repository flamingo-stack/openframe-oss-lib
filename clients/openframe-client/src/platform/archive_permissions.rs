use anyhow::{Context, Result};
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::Path;

#[cfg(test)]
#[path = "archive_permissions_tests.rs"]
mod tests;

const EXECUTABLE_BITS: u32 = 0o111;
const EXECUTABLE_MODE: u32 = 0o755;
const FILE_MODE: u32 = 0o644;

/// Archive mode bits only say whether a file is executable; setuid, setgid, sticky and group/other write never reach disk.
pub fn normalized_mode(is_dir: bool, source_mode: u32) -> u32 {
    if is_dir || source_mode & EXECUTABLE_BITS != 0 {
        EXECUTABLE_MODE
    } else {
        FILE_MODE
    }
}

/// Applies `normalized_mode` to `root` and everything under it; symlinks are skipped, never followed.
pub fn normalize_tree(root: &Path) -> Result<()> {
    let metadata = fs::symlink_metadata(root)
        .with_context(|| format!("Failed to read metadata: {}", root.display()))?;
    if !metadata.is_dir() && !metadata.is_file() {
        return Ok(());
    }

    let mode = normalized_mode(metadata.is_dir(), metadata.permissions().mode());
    fs::set_permissions(root, fs::Permissions::from_mode(mode))
        .with_context(|| format!("Failed to set permissions: {}", root.display()))?;

    if metadata.is_dir() {
        for entry in fs::read_dir(root)
            .with_context(|| format!("Failed to read directory: {}", root.display()))?
        {
            let entry =
                entry.with_context(|| format!("Failed to read directory: {}", root.display()))?;
            normalize_tree(&entry.path())?;
        }
    }
    Ok(())
}
