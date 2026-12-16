use std::path::PathBuf;
use std::process::Stdio;

use anyhow::{anyhow, bail, Context, Result};
use tokio::time::{timeout, Duration};

use crate::platform::process_command::tokio_command;

const REFRESH_LIMIT: Duration = Duration::from_secs(600);

/// Asks Defender to download and install its latest definitions now.
pub async fn refresh_definitions() -> Result<()> {
    let program_files = std::env::var_os("ProgramFiles").context("ProgramFiles is not set")?;
    let mpcmdrun = PathBuf::from(program_files).join(r"Windows Defender\MpCmdRun.exe");
    let status = timeout(
        REFRESH_LIMIT,
        tokio_command(&mpcmdrun)
            .arg("-SignatureUpdate")
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .kill_on_drop(true)
            .status(),
    )
    .await
    .map_err(|_| {
        anyhow!(
            "{} gave no answer within {REFRESH_LIMIT:?}",
            mpcmdrun.display()
        )
    })?
    .with_context(|| format!("run {}", mpcmdrun.display()))?;
    if !status.success() {
        bail!(
            "{} -SignatureUpdate ended with {status}",
            mpcmdrun.display()
        );
    }
    Ok(())
}
