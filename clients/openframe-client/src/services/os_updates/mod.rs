pub mod auto_update;
pub mod defender;
pub mod install;
pub mod message;
pub mod report;
pub mod report_publisher;
pub mod report_run_manager;
pub mod stability;
pub mod update;

use std::thread;

use anyhow::{anyhow, bail, Context, Result};
use tokio::sync::oneshot;
use tokio::time::{timeout, Duration};

use crate::utils::in_progress::InProgress;

/// Runs `source` on a thread named `name` within `limit`; a read still running is not started twice.
async fn read<T: Send + 'static>(
    reads: &InProgress,
    name: &str,
    source: impl Fn() -> Option<T> + Send + 'static,
    limit: Duration,
) -> Result<Option<T>> {
    if reads.view().is_active() {
        bail!("the previous read has not finished");
    }
    let reading = reads.begin();
    let (sender, receiver) = oneshot::channel();
    thread::Builder::new()
        .name(name.into())
        .spawn(move || {
            let read = source();
            drop(reading);
            let _ = sender.send(read);
        })
        .context("spawn the reader thread")?;
    timeout(limit, receiver)
        .await
        .map_err(|_| anyhow!("no answer within {limit:?}"))?
        .context("the reader thread ended early")
}
