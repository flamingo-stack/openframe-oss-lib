use super::*;
use tokio::io::{duplex, AsyncWriteExt};

#[tokio::test]
async fn preserves_both_streams_and_releases_a_pipe_that_never_closes() {
    let (stdout, mut stdout_writer) = duplex(1);
    let (stderr, mut stderr_writer) = duplex(1);
    let stdout = PipeCapture::spawn(Some(stdout));
    let stderr = PipeCapture::spawn(Some(stderr));
    stdout_writer.write_all(b"partial stdout").await.unwrap();
    stderr_writer.write_all(b"finished stderr").await.unwrap();
    drop(stderr_writer);

    let mut cleanup_requested = false;
    let (out, err, completed) =
        join_reads_with_completion(stdout, stderr, Duration::from_millis(50), || {
            cleanup_requested = true;
        })
        .await;

    assert!(cleanup_requested);
    assert!(!completed);
    assert_eq!(out.as_slice(), b"partial stdout");
    assert_eq!(err.as_slice(), b"finished stderr");
    assert_eq!(
        stdout_writer.write(b"x").await.unwrap_err().kind(),
        std::io::ErrorKind::BrokenPipe
    );
}

#[test]
fn strips_nulls() {
    assert_eq!(clean_string(b"a\x00b\x00c"), "abc");
}

#[test]
fn drops_invalid_keeps_replacement_char() {
    let mut bytes = b"ok".to_vec();
    bytes.push(0xFF);
    bytes.extend_from_slice(b"end");
    assert_eq!(clean_string(&bytes), "okend");
    assert_eq!(clean_string("a\u{FFFD}b".as_bytes()), "a\u{FFFD}b");
}

#[test]
fn passes_valid_utf8_through() {
    assert_eq!(clean_string("héllo\nworld".as_bytes()), "héllo\nworld");
}
