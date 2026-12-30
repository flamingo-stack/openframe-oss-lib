use std::io;
use std::sync::{Arc, Mutex};

use tokio::io::{AsyncRead, AsyncReadExt};
use tokio::task::JoinHandle;
use tokio::time::{timeout, Duration};

pub(crate) const MAX_OUTPUT_SIZE: usize = 10 * 1024 * 1024;

pub(crate) struct PipeCapture {
    task: JoinHandle<io::Result<()>>,
    bytes: Arc<Mutex<Vec<u8>>>,
}

impl PipeCapture {
    pub(crate) fn spawn<R>(reader: Option<R>) -> Self
    where
        R: AsyncRead + Unpin + Send + 'static,
    {
        let bytes = Arc::new(Mutex::new(Vec::new()));
        let task = tokio::spawn(read_capped(reader, Arc::clone(&bytes)));
        Self { task, bytes }
    }

    fn take_bytes(&self) -> Vec<u8> {
        std::mem::take(&mut *self.bytes.lock().unwrap())
    }
}

impl Drop for PipeCapture {
    fn drop(&mut self) {
        self.task.abort();
    }
}

pub(crate) async fn join_reads(
    stdout: PipeCapture,
    stderr: PipeCapture,
    grace: Duration,
    kill: impl FnOnce(),
) -> (Vec<u8>, Vec<u8>) {
    let (stdout, stderr, _) = join_reads_with_completion(stdout, stderr, grace, kill).await;
    (stdout, stderr)
}

pub(crate) async fn join_reads_with_completion(
    mut stdout: PipeCapture,
    mut stderr: PipeCapture,
    grace: Duration,
    kill: impl FnOnce(),
) -> (Vec<u8>, Vec<u8>, bool) {
    let completed = {
        let abort_stdout = stdout.task.abort_handle();
        let abort_stderr = stderr.task.abort_handle();
        let pair = async {
            let (stdout, stderr) = tokio::join!(&mut stdout.task, &mut stderr.task);
            matches!((stdout, stderr), (Ok(Ok(())), Ok(Ok(()))))
        };
        tokio::pin!(pair);

        match timeout(grace, &mut pair).await {
            Ok(completed) => completed,
            Err(_) => {
                tracing::warn!("script output streams still open");
                kill();
                if let Ok(completed) = timeout(grace, &mut pair).await {
                    completed
                } else {
                    abort_stdout.abort();
                    abort_stderr.abort();
                    pair.await
                }
            }
        }
    };

    (stdout.take_bytes(), stderr.take_bytes(), completed)
}

async fn read_capped<R>(reader: Option<R>, bytes: Arc<Mutex<Vec<u8>>>) -> io::Result<()>
where
    R: AsyncRead + Unpin,
{
    let Some(mut reader) = reader else {
        return Ok(());
    };

    let cap_reached = {
        let mut capped = (&mut reader).take(MAX_OUTPUT_SIZE as u64);
        let mut chunk = [0; 8192];
        loop {
            let read = capped.read(&mut chunk).await?;
            if read == 0 {
                break;
            }
            bytes.lock().unwrap().extend_from_slice(&chunk[..read]);
        }
        capped.limit() == 0
    };

    if cap_reached {
        tracing::warn!(
            cap = MAX_OUTPUT_SIZE,
            "command output hit cap, draining remainder"
        );
        let mut sink = tokio::io::sink();
        tokio::io::copy(&mut reader, &mut sink).await?;
    }
    Ok(())
}

pub(crate) fn clean_string(bytes: &[u8]) -> String {
    let bytes = if bytes.len() > MAX_OUTPUT_SIZE {
        let mut end = MAX_OUTPUT_SIZE;
        while end > 0 && (bytes[end] & 0xC0) == 0x80 {
            end -= 1;
        }
        &bytes[..end]
    } else {
        bytes
    };

    let cleaned: Vec<u8> = bytes.iter().copied().filter(|&b| b != 0).collect();

    let mut out = String::with_capacity(cleaned.len());
    let mut rest = &cleaned[..];
    loop {
        match std::str::from_utf8(rest) {
            Ok(valid) => {
                out.push_str(valid);
                break;
            }
            Err(error) => {
                out.push_str(std::str::from_utf8(&rest[..error.valid_up_to()]).unwrap());
                match error.error_len() {
                    Some(len) => rest = &rest[error.valid_up_to() + len..],
                    None => break,
                }
            }
        }
    }
    out
}

#[cfg(test)]
#[path = "output_tests.rs"]
mod tests;
