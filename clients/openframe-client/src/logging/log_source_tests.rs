use super::*;
use std::fs::File;
use std::io::Write;
use tempfile::TempDir;

#[test]
fn test_file_log_source_reads_and_commits() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    let offset_path = tmp.path().join("offset");

    let mut file = File::create(&log_path).unwrap();
    writeln!(
        file,
        "2026-04-06T14:15:10.488Z INFO openframe::test: message 1"
    )
    .unwrap();
    writeln!(
        file,
        "2026-04-06T14:15:11.488Z WARN openframe::test: message 2"
    )
    .unwrap();

    let mut source = FileLogSource::new(LogSourceKind::Openframe, log_path, offset_path.clone());
    let entries = source.read(10).unwrap();

    assert_eq!(entries.len(), 2);
    source.commit();
    assert!(offset_path.exists());
}

#[test]
fn test_file_log_source_returns_error_on_missing_file() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("nonexistent.log");
    let offset_path = tmp.path().join("offset");

    let mut source = FileLogSource::new(LogSourceKind::Meshcentral, log_path, offset_path);
    assert!(source.read(10).is_err());
}

#[test]
fn test_file_log_source_rollback() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    let offset_path = tmp.path().join("offset");

    let mut file = File::create(&log_path).unwrap();
    writeln!(file, "2026-04-06T14:15:10.488Z INFO openframe::test: msg").unwrap();

    let mut source = FileLogSource::new(LogSourceKind::Openframe, log_path, offset_path);

    let entries1 = source.read(10).unwrap();
    source.rollback();
    let entries2 = source.read(10).unwrap();

    assert_eq!(entries1[0].msg, entries2[0].msg);
}

#[test]
fn test_registry_distributes_reads_across_sources() {
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    struct MockLogSource {
        name: String,
        logs_available: Arc<AtomicUsize>,
    }

    impl MockLogSource {
        fn new(name: &str, available: usize) -> Self {
            Self {
                name: name.to_string(),
                logs_available: Arc::new(AtomicUsize::new(available)),
            }
        }
    }

    impl LogSource for MockLogSource {
        fn name(&self) -> &str {
            &self.name
        }
        fn read(&mut self, max_count: usize) -> Result<Vec<LogEntry>> {
            let available = self.logs_available.load(Ordering::SeqCst);
            let to_read = max_count.min(available);
            self.logs_available.fetch_sub(to_read, Ordering::SeqCst);

            Ok((0..to_read)
                .map(|i| LogEntry {
                    ts: format!("2026-04-06T14:15:{:02}.000Z", i),
                    level: "INFO".to_string(),
                    msg: format!("{}::log_{}", self.name, i),
                    count: None,
                })
                .collect())
        }
        fn commit(&mut self) {}
        fn rollback(&mut self) {}
    }

    let mut registry = LogSourceRegistry::new();
    registry.register(Box::new(MockLogSource::new("source1", 100)));
    registry.register(Box::new(MockLogSource::new("source2", 100)));

    let logs = registry.read_all(50);
    assert!(logs.len() <= 50);
}

#[test]
fn a_chat_source_reads_chat_lines_as_chat_entries() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("openframe-chat.log");
    std::fs::write(
        &log_path,
        "[2026-11-25][01:00:00][INFO][app_lib] first\n[2026-11-25][01:00:01][ERROR][app_lib] second\n",
    )
    .unwrap();

    let mut source = FileLogSource::new(
        LogSourceKind::OpenframeChat,
        log_path,
        tmp.path().join("chat_offset"),
    );

    let entries = source.read(10).unwrap();
    assert_eq!(entries.len(), 2);
    assert_eq!(entries[1].msg, "[chat] app_lib: second");
    assert_eq!(entries[1].level, "ERROR");
}

#[test]
fn a_chat_source_does_not_pass_client_or_tool_lines_through() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("openframe-chat.log");
    std::fs::write(
        &log_path,
        format!(
            "{}time=\"2026-11-26T10:00:00Z\" level=error msg=\"faked\"\n[2026-11-25][01:00:00][INFO][app_lib] real\n",
            line(1)
        ),
    )
    .unwrap();

    let mut source = FileLogSource::new(
        LogSourceKind::OpenframeChat,
        log_path,
        tmp.path().join("chat_offset"),
    );

    let entries = source.read(10).unwrap();
    assert_eq!(entries.len(), 1);
    assert_eq!(entries[0].msg, "[chat] app_lib: real");
}

#[test]
fn a_source_from_the_end_skips_the_old_lines_and_keeps_its_start() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("openframe-chat.log");
    let offset_path = tmp.path().join("chat_offset");
    std::fs::write(&log_path, "[2026-11-25][01:00:00][INFO][app_lib] old\n").unwrap();

    let mut source = FileLogSource::new_at_end(
        LogSourceKind::OpenframeChat,
        log_path.clone(),
        offset_path.clone(),
    );
    assert!(source.read(10).unwrap().is_empty());

    let mut file = std::fs::OpenOptions::new()
        .append(true)
        .open(&log_path)
        .unwrap();
    file.write_all(b"[2026-11-25][01:00:01][INFO][app_lib] new\n")
        .unwrap();

    // A restart before anything is committed starts where the first run did, not at the new end.
    let mut restarted =
        FileLogSource::new_at_end(LogSourceKind::OpenframeChat, log_path, offset_path);
    let entries = restarted.read(10).unwrap();
    assert_eq!(entries.len(), 1);
    assert_eq!(entries[0].msg, "[chat] app_lib: new");
}

#[test]
fn with_more_sources_than_budget_every_source_gets_a_turn() {
    let tmp = TempDir::new().unwrap();
    let mut registry = LogSourceRegistry::new();
    for n in 0..4 {
        let log_path = tmp.path().join(format!("{n}.log"));
        std::fs::write(&log_path, line(n).repeat(5)).unwrap();
        registry.register(Box::new(FileLogSource::new(
            LogSourceKind::Openframe,
            log_path,
            tmp.path().join(format!("{n}.offset")),
        )));
    }

    let mut seen = Vec::new();
    for _ in 0..3 {
        let entries = registry.read_all(2);
        registry.commit_all();
        assert_eq!(entries[0].msg, "openframe::test: message 0");
        seen.push(entries[1].msg.clone());
    }

    assert_eq!(
        seen,
        [
            "openframe::test: message 1",
            "openframe::test: message 2",
            "openframe::test: message 3"
        ]
    );
}

fn line(n: u32) -> String {
    format!("2026-04-06T14:15:1{n}.488Z INFO openframe::test: message {n}\n")
}

fn source_for(tmp: &TempDir, log_path: PathBuf) -> FileLogSource {
    FileLogSource::new(
        LogSourceKind::Openframe,
        log_path,
        tmp.path().join("offset"),
    )
}

#[test]
fn a_batch_cut_short_continues_at_the_first_unread_line() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    std::fs::write(&log_path, format!("{}{}{}", line(1), line(2), line(3))).unwrap();
    let mut source = source_for(&tmp, log_path);

    let first = source.read(1).unwrap();
    let rest = source.read(10).unwrap();

    assert_eq!(first[0].msg, "openframe::test: message 1");
    let rest: Vec<_> = rest.iter().map(|e| e.msg.as_str()).collect();
    assert_eq!(
        rest,
        ["openframe::test: message 2", "openframe::test: message 3"]
    );
}

#[test]
fn a_half_written_last_line_waits_for_its_end() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    std::fs::write(
        &log_path,
        format!("{}2026-04-06T14:15:12.488Z INFO", line(1)),
    )
    .unwrap();
    let mut source = source_for(&tmp, log_path.clone());

    assert_eq!(source.read(10).unwrap().len(), 1);

    let mut file = std::fs::OpenOptions::new()
        .append(true)
        .open(&log_path)
        .unwrap();
    file.write_all(b" openframe::test: message 2\n").unwrap();

    let entries = source.read(10).unwrap();
    assert_eq!(entries.len(), 1);
    assert_eq!(entries[0].msg, "openframe::test: message 2");
}

#[test]
fn a_line_longer_than_the_limit_is_skipped() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    let long = format!(
        "2026-04-06T14:15:10.488Z INFO openframe::test: {}\n",
        "x".repeat(MAX_LINE_BYTES as usize)
    );
    std::fs::write(&log_path, format!("{long}{}", line(2))).unwrap();
    let mut source = source_for(&tmp, log_path);

    let entries = source.read(10).unwrap();

    assert_eq!(entries.len(), 1);
    assert_eq!(entries[0].msg, "openframe::test: message 2");
}

#[cfg(unix)]
#[test]
fn a_symlinked_log_is_refused() {
    let tmp = TempDir::new().unwrap();
    let target = tmp.path().join("target.log");
    std::fs::write(&target, line(1)).unwrap();
    let log_path = tmp.path().join("test.log");
    std::os::unix::fs::symlink(&target, &log_path).unwrap();

    assert!(source_for(&tmp, log_path).read(10).is_err());
}

#[cfg(unix)]
#[test]
fn a_hard_linked_log_is_refused() {
    let tmp = TempDir::new().unwrap();
    let target = tmp.path().join("target.log");
    std::fs::write(&target, line(1)).unwrap();
    let log_path = tmp.path().join("test.log");
    std::fs::hard_link(&target, &log_path).unwrap();

    assert!(source_for(&tmp, log_path).read(10).is_err());
}

#[cfg(unix)]
#[test]
fn a_fifo_in_place_of_the_log_is_refused_without_blocking() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    let c_path = std::ffi::CString::new(log_path.to_str().unwrap()).unwrap();
    assert_eq!(unsafe { libc::mkfifo(c_path.as_ptr(), 0o644) }, 0);
    let mut source = source_for(&tmp, log_path);

    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        let _ = tx.send(source.read(10).is_err());
    });

    let refused = rx
        .recv_timeout(std::time::Duration::from_secs(5))
        .expect("reading a FIFO blocked");
    assert!(refused);
}

#[test]
fn lines_without_a_timestamp_stay_with_their_entry_across_the_batch_cut() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    std::fs::write(
        &log_path,
        format!(
            "stdout: orphan\n{}stdout: one\nstderr: two\n{}",
            line(1),
            line(2)
        ),
    )
    .unwrap();
    let mut source = source_for(&tmp, log_path);

    let first = source.read(1).unwrap();
    let rest = source.read(10).unwrap();

    let first: Vec<_> = first.iter().map(|e| e.msg.as_str()).collect();
    assert_eq!(
        first,
        ["openframe::test: message 1\nstdout: one\nstderr: two"]
    );
    assert_eq!(rest.len(), 1);
    assert_eq!(rest[0].msg, "openframe::test: message 2");
}

#[test]
fn continuation_lines_past_the_entry_limit_are_dropped_but_consumed() {
    let tmp = TempDir::new().unwrap();
    let log_path = tmp.path().join("test.log");
    let chunk = "x".repeat(1000);
    let continuation = format!("{chunk}\n").repeat(100);
    std::fs::write(&log_path, format!("{}{continuation}{}", line(1), line(2))).unwrap();
    let mut source = source_for(&tmp, log_path);

    let entries = source.read(10).unwrap();

    assert_eq!(entries.len(), 2);
    assert!(entries[0].msg.len() as u64 <= MAX_CONTINUED_ENTRY_BYTES);
    assert!(entries[0].msg.len() as u64 > MAX_CONTINUED_ENTRY_BYTES - 1001);
    assert!(entries[0]
        .msg
        .starts_with("openframe::test: message 1\nxxx"));
    assert_eq!(entries[1].msg, "openframe::test: message 2");
}

#[cfg(unix)]
#[test]
fn a_saved_offset_is_owner_only() {
    use std::os::unix::fs::PermissionsExt;
    let tmp = TempDir::new().unwrap();
    let path = tmp.path().join("offset");

    save_offset(&path, 42);

    assert_eq!(load_offset(&path), 42);
    assert_eq!(
        fs::metadata(&path).unwrap().permissions().mode() & 0o777,
        0o600
    );
}
