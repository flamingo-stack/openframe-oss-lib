use crate::config::update_config::{
    DOWNLOAD_RETRY_BUDGET_SECS, DOWNLOAD_RETRY_INITIAL_DELAY_SECS, DOWNLOAD_RETRY_MAX_DELAY_SECS,
    MIN_BINARY_SIZE_BYTES,
};
use crate::models::download_configuration::DownloadConfiguration;
use crate::platform::binary_writer;
use crate::platform::code_signature::verify_flamingo_signed;
use crate::platform::directories::get_signature_check_directory;
use anyhow::{anyhow, Context, Result};
use bytes::Bytes;
use reqwest::Client;
use std::future::Future;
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

async fn check_signature(path: &Path, identifier: Option<&str>) -> Result<()> {
    let (path, identifier) = (path.to_path_buf(), identifier.map(str::to_owned));
    tokio::task::spawn_blocking(move || verify_flamingo_signed(&path, identifier.as_deref()))
        .await
        .context("the code signature check did not finish")?
}

fn signature_staging_dir() -> Result<tempfile::TempDir> {
    let parent = get_signature_check_directory();
    std::fs::create_dir_all(&parent)
        .with_context(|| format!("Failed to create {}", parent.display()))?;
    tempfile::Builder::new()
        .prefix("openframe-update-verify-")
        .tempdir_in(&parent)
        .with_context(|| {
            format!(
                "Failed to create a signature check dir in {}",
                parent.display()
            )
        })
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

#[cfg(test)]
#[path = "github_download_service_signature_tests.rs"]
mod signature_tests;

#[derive(Clone)]
pub struct GithubDownloadService {
    http_client: Client,
    check_signatures: bool,
    #[allow(dead_code)] // read only by macos-only dmg extraction path
    dmg_extractor: crate::platform::DmgExtractor,
}

impl GithubDownloadService {
    pub fn new(http_client: Client, dmg_extractor: crate::platform::DmgExtractor) -> Self {
        Self {
            http_client,
            check_signatures: !cfg!(feature = "local-mode"),
            dmg_extractor,
        }
    }

    /// Tests serve unsigned stand-ins for tool binaries.
    #[cfg(test)]
    pub(crate) fn without_signature_check(mut self) -> Self {
        self.check_signatures = false;
        self
    }

    /// Refuses `what` unless `check` proves Flamingo signed it; local-mode builds skip it without running it.
    async fn require_signature(
        &self,
        what: &str,
        check: impl Future<Output = Result<()>>,
    ) -> Result<()> {
        if !self.check_signatures {
            return Ok(());
        }
        check
            .await
            .with_context(|| format!("{what} failed the Flamingo signature check"))?;
        info!("{what} is signed by Flamingo");
        Ok(())
    }

    /// Downloads and extracts a file without checking its signature: only for files that are not run (config assets),
    /// or the client update, which checks its staged file itself
    pub async fn download_unchecked(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        let archive_bytes = self.download_archive(config).await?;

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

    /// Downloads and extracts an executable, checked to be signed by Flamingo before anything runs or stores it.
    pub async fn download_binary(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        let bytes = self.download_unchecked(config).await?;
        self.verify_executable(
            &bytes,
            &config.target_file_name,
            config.bundle_id.as_deref(),
            &format!("downloaded {}", config.target_file_name),
        )
        .await?;
        Ok(bytes)
    }

    /// Checks the signature of an executable held in memory, through a private temporary copy.
    pub async fn verify_executable(
        &self,
        bytes: &[u8],
        file_name: &str,
        identifier: Option<&str>,
        what: &str,
    ) -> Result<()> {
        self.require_signature(what, async {
            let dir = signature_staging_dir()?;
            let name = Path::new(file_name)
                .file_name()
                .unwrap_or("download".as_ref());
            let copy = dir.path().join(name);
            tokio::fs::write(&copy, bytes).await.with_context(|| {
                format!("Failed to write {} for its signature check", copy.display())
            })?;
            check_signature(&copy, identifier).await
        })
        .await
    }

    /// Refuses `path` unless Flamingo signed it.
    pub async fn require_signed(
        &self,
        path: &Path,
        identifier: Option<&str>,
        what: &str,
    ) -> Result<()> {
        let what = format!("{what} at {}", path.display());
        self.require_signature(&what, check_signature(path, identifier))
            .await
    }

    /// Downloads an archive whose target is a bundle or folder, checked in a private extraction before it is returned.
    #[cfg(target_os = "macos")]
    pub async fn download_bundle(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        let archive_bytes = self.download_archive(config).await?;
        let what = format!("downloaded {}", config.target_file_name);
        let dir = signature_staging_dir()?;
        self.extract_archive(archive_bytes.clone(), config, dir.path())
            .await?;
        // Only the checked bundle may land: anything else in the archive would be extracted unchecked
        let bundle = Path::new(&config.target_file_name).components().next();
        for entry in
            std::fs::read_dir(dir.path()).context("Failed to list the extracted archive")?
        {
            let name = entry
                .context("Failed to list the extracted archive")?
                .file_name();
            if bundle.map(|c| c.as_os_str()) != Some(name.as_os_str()) {
                anyhow::bail!(
                    "{what} carries {} beside its target; refusing it",
                    name.to_string_lossy()
                );
            }
        }
        let target = safe_join(dir.path(), Path::new(&config.target_file_name))?;
        self.require_signature(&what, check_signature(&target, config.bundle_id.as_deref()))
            .await?;
        Ok(archive_bytes)
    }

    /// Downloads the archive with retry and rejects one too small to hold a tool.
    async fn download_archive(&self, config: &DownloadConfiguration) -> Result<Bytes> {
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

        Ok(archive_bytes)
    }

    /// Download with a growing pause between attempts until the retry budget runs out.
    /// No status, 5xx, 403, 408 and 429 are retried; any other status fails at once.
    async fn download_with_retry(&self, url: &str) -> Result<Bytes> {
        let deadline = Instant::now() + Duration::from_secs(DOWNLOAD_RETRY_BUDGET_SECS);
        let mut delay = Duration::from_secs(DOWNLOAD_RETRY_INITIAL_DELAY_SECS);
        let mut attempt = 0;

        loop {
            attempt += 1;
            info!("Download attempt {} for: {}", attempt, url);

            let error = match tokio::time::timeout_at(deadline, self.download(url)).await {
                Ok(Ok(bytes)) => {
                    info!("Download successful on attempt {}", attempt);
                    return Ok(bytes);
                }
                Ok(Err(e)) => e,
                Err(_) => anyhow!(
                    "Download timeout after {} seconds",
                    DOWNLOAD_RETRY_BUDGET_SECS
                ),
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
            delay = (delay * 2).min(Duration::from_secs(DOWNLOAD_RETRY_MAX_DELAY_SECS));
        }
    }

    /// Downloads file from URL and returns bytes
    async fn download(&self, url: &str) -> Result<Bytes> {
        let response = self
            .http_client
            .get(url)
            .send()
            .await
            .context("Failed to send download request")?
            .error_for_status()?;

        let bytes = response
            .bytes()
            .await
            .context("Failed to read response bytes")?;

        Ok(bytes)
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

    /// Downloads a tool's executable, or the archive of a folder install, checked before anything on disk changes.
    pub async fn download_tool(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        if config.is_folder_extraction() {
            self.download_bundle(config).await
        } else {
            self.download_binary(config).await
        }
    }

    /// Saves what `download_tool` returned. Returns executable path for folder extraction, None for single binary.
    pub async fn save_tool(
        &self,
        config: &DownloadConfiguration,
        downloaded: Bytes,
        tool_folder_path: &Path,
        default_agent_path: &Path,
    ) -> Result<Option<String>> {
        if !config.is_folder_extraction() {
            binary_writer::write_executable(&downloaded, default_agent_path).await?;
            return Ok(None);
        }
        let file_path = tool_folder_path.join(&config.target_file_name);
        self.extract_archive(downloaded, config, tool_folder_path)
            .await?;
        binary_writer::set_executable_permissions(&file_path).await?;
        if !file_path.exists() {
            warn!(
                "Executable not found at {} after extraction",
                file_path.display()
            );
        }
        Ok(Some(config.target_file_name.clone()))
    }

    /// Downloads archive and extracts all contents to target path (macOS only).
    #[cfg(target_os = "macos")]
    pub async fn download_and_extract_all(
        &self,
        config: &DownloadConfiguration,
        target_dir: &Path,
    ) -> Result<()> {
        let archive_bytes = self.download_bundle(config).await?;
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
    pub async fn download_bundle(&self, config: &DownloadConfiguration) -> Result<Bytes> {
        Err(anyhow!(
            "Archive extraction is only supported on macOS. Config: {}",
            config.file_name
        ))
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

    #[cfg(not(target_os = "macos"))]
    pub async fn download_and_extract_all(
        &self,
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
