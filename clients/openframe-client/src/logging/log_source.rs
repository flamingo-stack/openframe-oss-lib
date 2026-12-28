use std::fmt;
use std::fs;
use std::io::{BufRead, BufReader, Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};

use anyhow::{Context, Result};
use tracing::{debug, error, info};

use super::log_parser::{parse_chat_format, parse_log_line, LogDeduplicator, LogEntry};
use crate::utils::fs::{atomic_write, open_regular_file};

/// A longer line is skipped, so a line without a newline cannot fill memory.
const MAX_LINE_BYTES: u64 = 64 * 1024;
/// Lines that continue an entry stop being added at this size, so a batch of 50 entries stays under NATS's 1 MiB payload limit.
const MAX_CONTINUED_ENTRY_BYTES: u64 = 16 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogSourceKind {
    Openframe,
    Meshcentral,
    OpenframeChat,
}

impl fmt::Display for LogSourceKind {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            LogSourceKind::Openframe => write!(f, "openframe"),
            LogSourceKind::Meshcentral => write!(f, "meshcentral-agent"),
            LogSourceKind::OpenframeChat => write!(f, "openframe-chat"),
        }
    }
}

pub trait LogSource: Send + Sync {
    fn name(&self) -> &str;
    fn read(&mut self, max_count: usize) -> Result<Vec<LogEntry>>;
    fn commit(&mut self);
    fn rollback(&mut self);
}

pub struct FileLogSource {
    name: String,
    parse: fn(&str) -> Option<LogEntry>,
    log_path: PathBuf,
    offset_path: PathBuf,
    committed_offset: u64,
    pending_offset: u64,
}

impl FileLogSource {
    pub fn new(kind: LogSourceKind, log_path: PathBuf, offset_path: PathBuf) -> Self {
        let offset = load_offset(&offset_path);
        let parse = match kind {
            LogSourceKind::OpenframeChat => parse_chat_format,
            LogSourceKind::Openframe | LogSourceKind::Meshcentral => parse_log_line,
        };
        Self {
            name: kind.to_string(),
            parse,
            log_path,
            offset_path,
            committed_offset: offset,
            pending_offset: offset,
        }
    }

    /// Like `new`, but with no saved offset it starts at the current end of the file and saves that,
    /// so an old backlog is not sent and a restart does not skip what came after.
    pub fn new_at_end(kind: LogSourceKind, log_path: PathBuf, offset_path: PathBuf) -> Self {
        let mut source = Self::new(kind, log_path, offset_path);
        if !source.offset_path.exists() {
            let end = fs::metadata(&source.log_path).map_or(0, |m| m.len());
            source.committed_offset = end;
            source.pending_offset = end;
            save_offset(&source.offset_path, end);
        }
        source
    }
}

impl LogSource for FileLogSource {
    fn name(&self) -> &str {
        &self.name
    }

    fn read(&mut self, max_count: usize) -> Result<Vec<LogEntry>> {
        let (entries, new_offset) =
            read_log_file(&self.log_path, self.pending_offset, max_count, self.parse)?;
        self.pending_offset = new_offset;
        Ok(entries)
    }

    fn commit(&mut self) {
        self.committed_offset = self.pending_offset;
        save_offset(&self.offset_path, self.committed_offset);
    }

    fn rollback(&mut self) {
        self.pending_offset = self.committed_offset;
    }
}

fn read_log_file(
    path: &Path,
    position: u64,
    max_count: usize,
    parse: fn(&str) -> Option<LogEntry>,
) -> Result<(Vec<LogEntry>, u64)> {
    let mut file = open_regular_file(path).context("Failed to open log file")?;
    let metadata = file.metadata()?;
    let mut position = if metadata.len() < position {
        0
    } else {
        position
    };

    file.seek(SeekFrom::Start(position))?;

    let mut reader = BufReader::new(file);
    let mut entries: Vec<LogEntry> = Vec::new();
    let mut line = Vec::new();

    loop {
        line.clear();
        let read = (&mut reader)
            .take(MAX_LINE_BYTES)
            .read_until(b'\n', &mut line)?;
        if read == 0 {
            break;
        }
        if !line.ends_with(b"\n") {
            if (read as u64) < MAX_LINE_BYTES {
                break;
            }
            position += read as u64 + reader.skip_until(b'\n')? as u64;
            continue;
        }
        let Ok(text) = std::str::from_utf8(&line) else {
            position += read as u64;
            continue;
        };
        let text = text.trim_end_matches(['\r', '\n']);
        match parse(text) {
            Some(_) if entries.len() == max_count => break,
            Some(entry) => entries.push(entry),
            // A line without a timestamp continues the entry above it (an event with newlines in its message).
            None => {
                if let Some(last) = entries
                    .last_mut()
                    .filter(|last| last.msg.len() as u64 + read as u64 <= MAX_CONTINUED_ENTRY_BYTES)
                {
                    last.msg.push('\n');
                    last.msg.push_str(text);
                }
            }
        }
        position += read as u64;
    }

    Ok((entries, position))
}

fn load_offset(path: &Path) -> u64 {
    fs::read_to_string(path)
        .ok()
        .and_then(|s| s.trim().parse().ok())
        .unwrap_or(0)
}

fn save_offset(path: &Path, offset: u64) {
    if let Err(e) = atomic_write(path, offset.to_string()) {
        error!("Failed to save log offset to {:?}: {:#}", path, e);
    }
}

pub struct LogSourceRegistry {
    sources: Vec<Box<dyn LogSource>>,
    /// Which of the sources after the first one is read first, moved by one on every `read_all`.
    next_start: usize,
}

impl LogSourceRegistry {
    pub fn new() -> Self {
        Self {
            sources: Vec::new(),
            next_start: 0,
        }
    }

    pub fn register(&mut self, source: Box<dyn LogSource>) {
        info!("Registered log source: {}", source.name());
        self.sources.push(source);
    }

    pub fn read_all(&mut self, max_total: usize) -> Vec<LogEntry> {
        let mut all_logs = Vec::new();
        let mut remaining = max_total;
        let mut active: Vec<bool> = vec![true; self.sources.len()];
        // The first source (the client log) is always read first; the rest take turns at going next,
        // so with more sources than budget the ones registered last still get read.
        let others = self.sources.len().saturating_sub(1);
        let order: Vec<usize> = (0..self.sources.len().min(1))
            .chain((0..others).map(|k| 1 + (self.next_start + k) % others))
            .collect();
        self.next_start = (self.next_start + 1) % others.max(1);

        while remaining > 0 && active.iter().any(|&a| a) {
            let active_count = active.iter().filter(|&&a| a).count();
            let quota_per_source = remaining / active_count;

            // Minimum 1 log per source to make progress
            let quota = quota_per_source.max(1);

            for &i in &order {
                if !active[i] || remaining == 0 {
                    continue;
                }
                let source = &mut self.sources[i];

                let to_read = quota.min(remaining);

                match source.read(to_read) {
                    Ok(entries) => {
                        let count = entries.len();
                        if count == 0 {
                            active[i] = false;
                        } else {
                            debug!("Read {} logs from '{}'", count, source.name());
                            remaining = remaining.saturating_sub(count);
                            all_logs.extend(entries);

                            if count < to_read {
                                active[i] = false;
                            }
                        }
                    }
                    Err(e) => {
                        error!("Failed to read from '{}': {:#}", source.name(), e);
                        active[i] = false;
                    }
                }
            }
        }

        all_logs.deduplicate()
    }

    pub fn commit_all(&mut self) {
        for source in &mut self.sources {
            source.commit();
        }
    }

    pub fn rollback_all(&mut self) {
        for source in &mut self.sources {
            source.rollback();
        }
    }
}

impl Default for LogSourceRegistry {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
#[path = "log_source_tests.rs"]
mod tests;
