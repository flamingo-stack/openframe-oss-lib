use crate::config::update_config::{
    DOWNLOAD_ATTEMPT_MAX_SECS, DOWNLOAD_PROGRESS_LOG_SECS, DOWNLOAD_RETRY_BUDGET_SECS,
    DOWNLOAD_RETRY_INITIAL_DELAY_SECS, DOWNLOAD_RETRY_MAX_DELAY_SECS, DOWNLOAD_STALL_TIMEOUT_SECS,
    MIN_BINARY_SIZE_BYTES,
};
use crate::models::download_configuration::DownloadConfiguration;
use crate::platform::binary_writer;
use anyhow::{anyhow, Context, Result};
use bytes::Bytes;
use reqwest::Client;
use std::io::Cursor;
use std::path::Path;
#[cfg(target_os = "macos")]
use std::path::{Component, PathBuf};
use tokio::time::{Duration, Instant};
use tracing::{info, warn};

/// `Path::join` with an absolute entry replaces the base, and `..` is resolved by the OS.
#[cfg(target_os = "macos")]
fn safe_join(target_dir: &Path, entry_path: &Path) -> Result<PathBuf> {
    for component in entry_path.components() {
        match component {
            Component::Normal(_) | Component::CurDir => {}
            _ => {
                return Err(anyhow!(
                    "Refusing archive entry with an unsafe path: {}",
                    entry_path.display()
                ))
            }
        }
    }
    Ok(target_dir.join(entry_path))
}

#[cfg(target_os = "windows")]
const MAX_LISTED_ZIP_ENTRIES: usize = 10;
#[cfg(target_os = "windows")]
const MAX_LISTED_ZIP_NAME_CHARS: usize = 64;

/// Exact path match: case-insensitive, `/` and `\` are the same separator, `.` and empty parts are ignored.
#[cfg(any(target_os = "windows", test))]
fn zip_entry_matches(entry_name: &str, target: &str) -> bool {
    fn parts(path: &str) -> Vec<String> {
        path.split(['/', '\\'])
            .filter(|part| !part.is_empty() && *part != ".")
            .map(str::to_lowercase)
            .collect()
    }
    let target_parts = parts(target);
    !target_parts.is_empty() && parts(entry_name) == target_parts
}

#[cfg(all(test, target_os = "macos"))]
#[path = "github_download_service_tests.rs"]
mod tests;

#[cfg(test)]
#[path = "github_download_service_zip_tests.rs"]
mod zip_tests;

#[cfg(test)]
#[path = "github_download_service_retry_tests.rs"]
mod retry_tests;

/// The bytes start with the magic of the archive format the file name declares.
/// shortcut: a .dmg (or unknown format) is not checked, as hdiutil also takes raw images; check the UDIF "koly" trailer if one ever fails mid-install.
fn matches_declared_format(file_name: &str, bytes: &[u8]) -> bool {
    if file_name.ends_with(".zip") {
        bytes.starts_with(b"PK")
    } else if file_name.ends_with(".tar.gz") || file_name.ends_with(".tgz") {
        bytes.starts_with(&[0x1f, 0x8b])
    } else {
        true
    }
}

#[derive(Clone, Copy)]
struct DownloadTimings {
    retry_budget: Duration,
    first_retry_delay: Duration,
    max_retry_delay: Duration,
    stall: Duration,
}

impl Default for DownloadTimings {
    fn default() -> Self {
        Self {
            retry_budget: Duration::from_secs(DOWNLOAD_RETRY_BUDGET_SECS),
            first_retry_delay: Duration::from_secs(DOWNLOAD_RETRY_INITIAL_DELAY_SECS),
            max_retry_delay: Duration::from_secs(DOWNLOAD_RETRY_MAX_DELAY_SECS),
            stall: Duration::from_secs(DOWNLOAD_STALL_TIMEOUT_SECS),
        }
    }
}

#[derive(Clone)]
pub struct GithubDownloadService {
    http_client: Client,
    #[allow(dead_code)] // read only by macos-only dmg extraction path
    dmg_extractor: crate::platform::DmgExtractor,
    timings: DownloadTimings,
}

impl GithubDownloadService {
    pub fn new(http_client: Client, dmg_extractor: crate::platform::DmgExtractor) -> Self {
        Self {
            http_client,
            dmg_extractor,
            timings: DownloadTimings::default(),
        }
    }

    /// Downloads and extracts agent binary from the given download configuration
    /// Returns the binary bytes ready to be written to disk
    pub async fn download_and_extract(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        let archive_bytes = self.download_archive(config).await?;
        self.extract_binary(archive_bytes, config)
    }

    /// Extracts the agent binary from an already downloaded archive.
    pub fn extract_binary(
        &self,
        archive_bytes: Bytes,
        config: &DownloadConfiguration,
    ) -> Result<Bytes> {
        // Extract based on file extension
        info!(
            "Archive file_name: '{}', target_file_name: '{}'",
            config.file_name, config.target_file_name
        );

        let binary_bytes = if config.file_name.ends_with(".zip") {
            info!("Detected ZIP format, extracting...");
            self.extract_from_zip(archive_bytes, &config.target_file_name)
                .with_context(|| "Failed to extract from ZIP archive")?
        } else if config.file_name.ends_with(".tar.gz") || config.file_name.ends_with(".tgz") {
            info!("Detected tar.gz format, extracting...");
            self.extract_from_tar_gz(archive_bytes, &config.target_file_name)
                .with_context(|| "Failed to extract from tar.gz archive")?
        } else {
            return Err(anyhow!("Unsupported archive format: {}", config.file_name));
        };

        // Validate extracted binary size
        if binary_bytes.len() < MIN_BINARY_SIZE_BYTES as usize {
            return Err(anyhow!(
                "Extracted binary too small ({} bytes), minimum expected: {} bytes",
                binary_bytes.len(),
                MIN_BINARY_SIZE_BYTES
            ));
        }

        info!(
            "Extracted binary: {} ({} bytes)",
            config.target_file_name,
            binary_bytes.len()
        );

        Ok(binary_bytes)
    }

    /// Downloads the archive with retry and rejects one too small to hold a tool.
    pub async fn download_archive(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        info!("Downloading from: {}", config.link);

        let archive_bytes = self
            .download_with_retry(&config.link)
            .await
            .with_context(|| format!("Failed to download from: {}", config.link))?;

        info!("Downloaded {} bytes", archive_bytes.len());

        if archive_bytes.len() < MIN_BINARY_SIZE_BYTES as usize {
            return Err(anyhow!(
                "Downloaded file too small ({} bytes), minimum expected: {} bytes",
                archive_bytes.len(),
                MIN_BINARY_SIZE_BYTES
            ));
        }
        // A web filter can answer 200 with a block page: reject it here, before an install removes the old tool
        if !matches_declared_format(&config.file_name, &archive_bytes) {
            return Err(anyhow!(
                "Downloaded file is not a {} archive",
                config.file_name
            ));
        }

        Ok(archive_bytes)
    }

    /// Download with a growing pause between attempts until the retry budget runs out.
    /// The budget only stops new attempts: a running one ends when it stalls or finishes.
    /// No status, 5xx, 403, 408 and 429 are retried; any other status fails at once.
    async fn download_with_retry(&self, url: &str) -> Result<Bytes> {
        let deadline = Instant::now() + self.timings.retry_budget;
        let mut delay = self.timings.first_retry_delay;
        let mut attempt = 0;

        loop {
            attempt += 1;
            info!("Download attempt {} for: {}", attempt, url);

            let error = match self.download(url).await {
                Ok(bytes) => {
                    info!("Download successful on attempt {}", attempt);
                    return Ok(bytes);
                }
                Err(e) => e,
            };

            let status = error
                .downcast_ref::<reqwest::Error>()
                .and_then(|e| e.status());
            if status.is_some_and(|s| !(s.is_server_error() || s == 403 || s == 408 || s == 429)) {
                return Err(error);
            }
            if Instant::now() + delay >= deadline {
                return Err(error.context(format!("Download failed after {} attempts", attempt)));
            }

            warn!(
                "Download attempt {} failed, retrying in {} seconds: {:#}",
                attempt,
                delay.as_secs(),
                error
            );
            tokio::time::sleep(delay).await;
            delay = (delay * 2).min(self.timings.max_retry_delay);
        }
    }

    /// Downloads file from URL and returns bytes; fails once no data arrives for the stall timeout.
    async fn download(&self, url: &str) -> Result<Bytes> {
        let stall = self.timings.stall;
        let request = self
            .http_client
            .get(url)
            .timeout(Duration::from_secs(DOWNLOAD_ATTEMPT_MAX_SECS))
            .send();
        let mut response = tokio::time::timeout(stall, request)
            .await
            .map_err(|_| anyhow!("No response for {:?}", stall))?
            .context("Failed to send download request")?
            .error_for_status()?;

        let expected = response
            .content_length()
            .map_or_else(|| "?".to_string(), |len| len.to_string());
        let started = Instant::now();
        let mut logged = started;
        let mut body = Vec::new();
        while let Some(chunk) = tokio::time::timeout(stall, response.chunk())
            .await
            .map_err(|_| {
                anyhow!(
                    "No data received for {:?} after {} of {} bytes",
                    stall,
                    body.len(),
                    expected
                )
            })?
            .context("Failed to read response bytes")?
        {
            body.extend_from_slice(&chunk);
            if logged.elapsed() >= Duration::from_secs(DOWNLOAD_PROGRESS_LOG_SECS) {
                logged = Instant::now();
                info!(
                    "Downloaded {} of {} bytes in {:?}",
                    body.len(),
                    expected,
                    started.elapsed()
                );
            }
        }

        Ok(body.into())
    }

    /// Extracts a file from ZIP archive
    #[cfg(target_os = "windows")]
    fn extract_from_zip(&self, archive_bytes: Bytes, target_filename: &str) -> Result<Bytes> {
        use zip::ZipArchive;

        let cursor = Cursor::new(archive_bytes);
        let mut archive = ZipArchive::new(cursor).context("Failed to read ZIP archive")?;

        let mut found = None;
        let mut seen = Vec::new();
        for i in 0..archive.len() {
            let file = archive
                .by_index_raw(i)
                .context("Failed to read ZIP entry")?;

            let file_name = file
                .name()
                .context("Failed to read ZIP entry name")?
                .to_string();

            if !file.is_dir() && zip_entry_matches(&file_name, target_filename) {
                if found.is_some() {
                    return Err(anyhow!(
                        "File '{}' matches more than one ZIP entry",
                        target_filename
                    ));
                }
                found = Some((i, file_name));
            } else if seen.len() < MAX_LISTED_ZIP_ENTRIES {
                let name: String = file_name.chars().take(MAX_LISTED_ZIP_NAME_CHARS).collect();
                seen.push(format!("{:?}", name));
            }
        }

        let Some((index, file_name)) = found else {
            return Err(anyhow!(
                "File '{}' not found in ZIP archive (entries: {})",
                target_filename,
                seen.join(", ")
            ));
        };
        info!("Found target file: {}", file_name);

        let mut file = archive
            .by_index(index)
            .context("Failed to read ZIP entry")?;
        let mut buffer = Vec::new();
        std::io::copy(&mut file, &mut buffer).context("Failed to read file from ZIP")?;

        Ok(Bytes::from(buffer))
    }

    /// Placeholder for non-Windows platforms
    #[cfg(not(target_os = "windows"))]
    fn extract_from_zip(&self, _archive_bytes: Bytes, target_filename: &str) -> Result<Bytes> {
        Err(anyhow!(
            "ZIP extraction not supported on this platform. Expected tar.gz for {}",
            target_filename
        ))
    }

    /// Extracts a file from tar.gz archive
    #[cfg(not(target_os = "windows"))]
    fn extract_from_tar_gz(&self, archive_bytes: Bytes, target_filename: &str) -> Result<Bytes> {
        use flate2::read::GzDecoder;
        use tar::Archive;

        info!(
            "Extracting {} from tar.gz archive ({} bytes)",
            target_filename,
            archive_bytes.len()
        );

        let cursor = Cursor::new(archive_bytes);
        let decoder = GzDecoder::new(cursor);
        let mut archive = Archive::new(decoder);

        // Search for the target file in the archive
        for entry_result in archive.entries().context("Failed to read tar entries")? {
            let mut entry = entry_result.context("Failed to read tar entry")?;

            let path = entry.path().context("Failed to get entry path")?;
            let file_name = path.to_string_lossy().to_string();
            let entry_size = entry.size();
            info!("Found file in tar.gz: {} ({} bytes)", file_name, entry_size);

            let basename = path
                .file_name()
                .map(|n| n.to_string_lossy().to_string())
                .unwrap_or_default();

            if basename.eq_ignore_ascii_case(target_filename) && !basename.starts_with("._") {
                info!("Matched target file: {} ({} bytes)", file_name, entry_size);

                let mut buffer = Vec::new();
                std::io::copy(&mut entry, &mut buffer)
                    .context("Failed to read file from tar.gz")?;

                info!("Read {} bytes from entry", buffer.len());
                return Ok(Bytes::from(buffer));
            }
        }

        Err(anyhow!(
            "File '{}' not found in tar.gz archive",
            target_filename
        ))
    }

    /// Placeholder for Windows platform
    #[cfg(target_os = "windows")]
    fn extract_from_tar_gz(&self, _archive_bytes: Bytes, target_filename: &str) -> Result<Bytes> {
        Err(anyhow!(
            "tar.gz extraction not supported on Windows. Expected ZIP for {}",
            target_filename
        ))
    }

    /// Finds the appropriate download configuration for the current OS
    pub fn find_config_for_current_os<'a>(
        &self,
        configs: &'a [DownloadConfiguration],
    ) -> Result<&'a DownloadConfiguration> {
        configs
            .iter()
            .find(|c| c.matches_current_os())
            .ok_or_else(|| anyhow!("No download configuration found for current OS"))
    }

    /// Checks a downloaded archive holds the file the install needs, before an install removes the old tool.
    /// shortcut: a .dmg is checked only when hdiutil mounts it during the install; check it here if a bad DMG ever breaks a reinstall.
    pub fn check_archive(
        &self,
        archive_bytes: &Bytes,
        config: &DownloadConfiguration,
    ) -> Result<()> {
        if !config.is_folder_extraction() {
            return self
                .extract_binary(archive_bytes.clone(), config)
                .map(|_| ());
        }
        if !(config.file_name.ends_with(".tar.gz") || config.file_name.ends_with(".tgz")) {
            return Ok(());
        }
        let normal = |path: &Path| -> Vec<std::ffi::OsString> {
            path.components()
                .filter_map(|c| match c {
                    std::path::Component::Normal(part) => Some(part.to_os_string()),
                    _ => None,
                })
                .collect()
        };
        let target = normal(Path::new(&config.target_file_name));
        let mut archive = tar::Archive::new(flate2::read::GzDecoder::new(Cursor::new(
            archive_bytes.clone(),
        )));
        let mut found = false;
        for entry in archive.entries().context("Failed to read tar entries")? {
            let entry = entry.context("Failed to read tar entry")?;
            found |= normal(&entry.path().context("Failed to get entry path")?) == target;
        }
        // Read to the end so the gzip checksum of the whole archive is verified
        std::io::copy(&mut archive.into_inner(), &mut std::io::sink())
            .context("Corrupt tar.gz archive")?;
        if !found {
            return Err(anyhow!(
                "{} not found in {}",
                config.target_file_name,
                config.file_name
            ));
        }
        Ok(())
    }

    /// Saves an already downloaded tool archive. Returns executable path for folder extraction, None for single binary.
    pub async fn save_archive(
        &self,
        archive_bytes: Bytes,
        config: &DownloadConfiguration,
        tool_folder_path: &Path,
        default_agent_path: &Path,
    ) -> Result<Option<String>> {
        if config.is_folder_extraction() {
            let file_path = tool_folder_path.join(&config.target_file_name);
            self.extract_archive(archive_bytes, config, tool_folder_path)
                .await?;
            binary_writer::set_executable_permissions(&file_path).await?;
            if !file_path.exists() {
                warn!(
                    "Executable not found at {} after extraction",
                    file_path.display()
                );
            }
            Ok(Some(config.target_file_name.clone()))
        } else {
            let bytes = self.extract_binary(archive_bytes, config)?;
            binary_writer::replace_executable(&bytes, default_agent_path).await?;
            Ok(None)
        }
    }

    /// Downloads archive and extracts all contents to target path (macOS only).
    #[cfg(target_os = "macos")]
    pub async fn download_and_extract_all(
        &self,
        config: &DownloadConfiguration,
        target_dir: &Path,
    ) -> Result<()> {
        let archive_bytes = self.download_archive(config).await?;
        self.extract_archive(archive_bytes, config, target_dir)
            .await
    }

    /// Extracts all contents of a downloaded tar.gz or DMG archive to target path (macOS only).
    #[cfg(target_os = "macos")]
    pub async fn extract_archive(
        &self,
        archive_bytes: Bytes,
        config: &DownloadConfiguration,
        target_dir: &Path,
    ) -> Result<()> {
        if config.file_name.ends_with(".tar.gz") || config.file_name.ends_with(".tgz") {
            self.extract_all_from_tar_gz(archive_bytes, target_dir)
                .with_context(|| "Failed to extract tar.gz archive")?;
        } else if config.file_name.ends_with(".dmg") {
            let source_path = std::path::Path::new(&config.target_file_name)
                .components()
                .next()
                .map(|c| c.as_os_str().to_string_lossy().to_string());
            self.dmg_extractor
                .extract_all(archive_bytes, target_dir, source_path.as_deref())
                .await
                .with_context(|| "Failed to extract DMG")?;
        } else {
            return Err(anyhow!(
                "Unsupported archive format for macOS: {}. Expected .tar.gz or .dmg",
                config.file_name
            ));
        }

        info!("Archive extracted to {}", target_dir.display());
        Ok(())
    }

    #[cfg(not(target_os = "macos"))]
    pub async fn extract_archive(
        &self,
        _archive_bytes: Bytes,
        config: &DownloadConfiguration,
        _target_dir: &Path,
    ) -> Result<()> {
        Err(anyhow!(
            "Archive extraction is only supported on macOS. Config: {}",
            config.file_name
        ))
    }

    /// Extracts all contents from tar.gz archive to target path (macOS only)
    #[cfg(target_os = "macos")]
    fn extract_all_from_tar_gz(&self, archive_bytes: Bytes, target_dir: &Path) -> Result<()> {
        use crate::platform::archive_permissions;
        use flate2::read::GzDecoder;
        use std::fs;
        use std::os::unix::fs::PermissionsExt;
        use tar::Archive;

        let cursor = Cursor::new(archive_bytes);
        let decoder = GzDecoder::new(cursor);
        let mut archive = Archive::new(decoder);

        let mut extracted_count = 0;

        for entry_result in archive.entries().context("Failed to read tar entries")? {
            let mut entry = entry_result.context("Failed to read tar entry")?;
            let path = entry.path().context("Failed to get entry path")?;
            if !path
                .components()
                .any(|part| matches!(part, std::path::Component::Normal(_)))
            {
                continue;
            }
            let dest_path = safe_join(target_dir, &path)?;

            if entry.header().entry_type().is_dir() {
                fs::create_dir_all(&dest_path).with_context(|| {
                    format!("Failed to create directory: {}", dest_path.display())
                })?;
                let mode =
                    archive_permissions::normalized_mode(true, entry.header().mode().unwrap_or(0));
                fs::set_permissions(&dest_path, fs::Permissions::from_mode(mode)).with_context(
                    || format!("Failed to set permissions: {}", dest_path.display()),
                )?;
            } else {
                if let Some(parent) = dest_path.parent() {
                    fs::create_dir_all(parent).with_context(|| {
                        format!("Failed to create parent directory: {}", parent.display())
                    })?;
                }

                match fs::remove_file(&dest_path) {
                    Err(e) if e.kind() != std::io::ErrorKind::NotFound => {
                        return Err(e).with_context(|| {
                            format!("Failed to remove existing file: {}", dest_path.display())
                        });
                    }
                    _ => {}
                }
                let mut file = std::fs::File::create(&dest_path)
                    .with_context(|| format!("Failed to create file: {}", dest_path.display()))?;
                std::io::copy(&mut entry, &mut file)
                    .with_context(|| format!("Failed to write file: {}", dest_path.display()))?;

                let mode =
                    archive_permissions::normalized_mode(false, entry.header().mode().unwrap_or(0));
                fs::set_permissions(&dest_path, fs::Permissions::from_mode(mode)).with_context(
                    || format!("Failed to set permissions: {}", dest_path.display()),
                )?;
            }

            extracted_count += 1;
        }

        if extracted_count == 0 {
            return Err(anyhow!("Archive is empty"));
        }

        info!("Extracted {} entries", extracted_count);
        Ok(())
    }
}
