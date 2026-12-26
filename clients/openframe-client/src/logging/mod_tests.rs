use super::*;
use std::io::Read;
use tempfile::tempdir;
use tracing::{debug, error, info, trace, warn};

#[test]
fn test_structured_logging() -> std::io::Result<()> {
    let temp_dir = tempdir()?;
    let log_file = temp_dir.path().join("test.log");

    let json_layer = JsonLayer::new(log_file.clone())?;
    let subscriber = Registry::default().with(json_layer);

    tracing::subscriber::set_global_default(subscriber).expect("Failed to set subscriber");

    // Log messages with different levels and context
    error!(error = "test error", "Error message");
    warn!(user = "test_user", "Warning message");
    info!(request_id = 123, "Info message");
    debug!(status = "pending", "Debug message");
    trace!(correlation_id = "abc", "Trace message");

    // Read and verify log file contents
    let mut file = std::fs::File::open(log_file)?;
    let mut contents = String::new();
    file.read_to_string(&mut contents)?;

    // Verify each log level appears in the file
    assert!(contents.contains(r#""level":"ERROR"#));
    assert!(contents.contains(r#""level":"WARN"#));
    assert!(contents.contains(r#""level":"INFO"#));
    assert!(contents.contains(r#""level":"DEBUG"#));
    assert!(contents.contains(r#""level":"TRACE"#));

    // Verify custom fields are included
    assert!(contents.contains(r#""error":"test error"#));
    assert!(contents.contains(r#""user":"test_user"#));
    assert!(contents.contains(r#""request_id":"123"#));
    assert!(contents.contains(r#""status":"pending"#));
    assert!(contents.contains(r#""correlation_id":"abc"#));

    Ok(())
}

#[cfg(windows)]
#[test]
fn setup_writes_nothing_through_a_link_planted_in_the_data_folder() {
    use std::os::windows::fs::OpenOptionsExt;
    use windows::Win32::Storage::FileSystem::{
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_SHARE_READ, FILE_SHARE_WRITE,
    };

    // A held link, opened without delete sharing, cannot be removed.
    for (planted, held) in [
        ("OpenFrame", false),
        (r"OpenFrame\logs", false),
        ("OpenFrame", true),
        (r"OpenFrame\logs", true),
        (r"OpenFrame\secured", true),
    ] {
        let dir = tempdir().unwrap();
        let program_data = dir.path().join("ProgramData");
        let outside = dir.path().join("outside");
        let link = program_data.join(planted);
        std::fs::create_dir_all(link.parent().unwrap()).unwrap();
        std::fs::create_dir_all(&outside).unwrap();
        let made = std::process::Command::new("cmd")
            .args(["/c", "mklink", "/J"])
            .arg(&link)
            .arg(&outside)
            .status()
            .unwrap();
        assert!(made.success(), "{planted}");
        let _held = held.then(|| {
            std::fs::OpenOptions::new()
                .read(true)
                .share_mode((FILE_SHARE_READ | FILE_SHARE_WRITE).0)
                .custom_flags((FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT).0)
                .open(&link)
                .unwrap()
        });

        // Logging is set up once per process, so it runs in a fresh one.
        let output = std::process::Command::new(std::env::current_exe().unwrap())
            .args(["--ignored", "--exact", "logging::tests::set_up_logging"])
            .env("ProgramData", &program_data)
            .env_remove("OPENFRAME_DEV_MODE")
            .env_remove("OPENFRAME_LOG_DIR")
            .output()
            .unwrap();

        assert!(output.status.success(), "{planted}: {output:?}");
        let written: Vec<_> = std::fs::read_dir(&outside).unwrap().collect();
        assert!(written.is_empty(), "{planted}: {written:?}");
        let kind = std::fs::symlink_metadata(&link).unwrap().file_type();
        assert_eq!(kind.is_symlink(), held, "{planted}");
        assert_eq!(
            program_data.join(r"OpenFrame\logs\openframe.log").is_file(),
            !held,
            "{planted}"
        );
    }
}

#[cfg(windows)]
#[test]
#[ignore = "run in its own process by the test above"]
fn set_up_logging() {
    init(None, None).unwrap();
}
