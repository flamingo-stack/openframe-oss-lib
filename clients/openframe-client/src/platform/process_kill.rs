//! Kills processes by pid without `taskkill.exe`, which needs WMI and fails on a host whose WMI repository is broken.

use std::io;
use std::path::Path;

use sysinfo::{ProcessRefreshKind, System, UpdateKind};
use tracing::warn;

/// Kills one process at once: `TerminateProcess` on Windows, `SIGKILL` on Unix.
#[cfg(windows)]
pub(crate) fn terminate(pid: u32) -> io::Result<()> {
    use windows::Win32::Foundation::CloseHandle;
    use windows::Win32::System::Threading::{OpenProcess, TerminateProcess, PROCESS_TERMINATE};

    enable_debug_privilege();
    unsafe {
        let handle =
            OpenProcess(PROCESS_TERMINATE, false, pid).map_err(|_| io::Error::last_os_error())?;
        let terminated = TerminateProcess(handle, 1).map_err(|_| io::Error::last_os_error());
        let _ = CloseHandle(handle);
        terminated
    }
}

/// Turns `SeDebugPrivilege` on once, so an elevated admin's kills reach processes it doesn't own.
#[cfg(windows)]
fn enable_debug_privilege() {
    use windows::Win32::Security::SE_DEBUG_NAME;

    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        // A token that does not hold it is not an error: the agent kills what it may.
        if let Err(e) = super::privilege::enable(SE_DEBUG_NAME) {
            warn!(error = %e, "Could not enable SeDebugPrivilege");
        }
    });
}

/// Kills one process at once: `TerminateProcess` on Windows, `SIGKILL` on Unix.
#[cfg(unix)]
pub(crate) fn terminate(pid: u32) -> io::Result<()> {
    let pid = libc::pid_t::try_from(pid)
        .ok()
        .filter(|pid| *pid > 0)
        .ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
    if unsafe { libc::kill(pid, libc::SIGKILL) } == 0 {
        Ok(())
    } else {
        Err(io::Error::last_os_error())
    }
}

/// Kills `root` and every process descended from it, descendants first; the result is the root's.
pub(crate) fn terminate_tree(root: u32) -> io::Result<()> {
    terminate_tree_sparing(root, |_| false)
}

/// `terminate_tree`, but a descendant whose image `spared` names keeps running, with all under it.
pub(crate) fn terminate_tree_sparing(root: u32, spared: impl Fn(&Path) -> bool) -> io::Result<()> {
    if root == 0 {
        return Err(io::Error::from(io::ErrorKind::InvalidInput));
    }
    let mut sys = System::new();
    sys.refresh_processes_specifics(ProcessRefreshKind::new().with_exe(UpdateKind::Always));
    let spared: Vec<u32> = sys
        .processes()
        .iter()
        .filter(|(_, process)| process.exe().is_some_and(&spared))
        .map(|(pid, _)| pid.as_u32())
        .collect();
    let links: Vec<(u32, Option<u32>)> = sys
        .processes()
        .iter()
        .map(|(pid, process)| {
            let parent = process
                .parent()
                .and_then(|parent| sys.process(parent))
                .filter(|parent| parent.start_time() <= process.start_time())
                .map(|parent| parent.pid().as_u32());
            (pid.as_u32(), parent)
        })
        .collect();
    for pid in kill_targets(&links, root, std::process::id(), &spared) {
        if let Err(e) = terminate(pid) {
            warn!(pid, root, error = %e, "Failed to kill a descendant process");
        }
    }
    terminate(root)
}

/// `terminate_tree` on a blocking thread, for async callers; a failed task is an error like a failed kill.
#[cfg(windows)]
pub(crate) async fn terminate_tree_async(root: u32) -> io::Result<()> {
    tokio::task::spawn_blocking(move || terminate_tree(root))
        .await
        .unwrap_or_else(|e| Err(io::Error::other(e)))
}

/// `terminate_tree_sparing` on a blocking thread, for async callers; a failed task is an error like a failed kill.
#[cfg(windows)]
pub(crate) async fn terminate_tree_sparing_async(
    root: u32,
    spared: impl Fn(&Path) -> bool + Send + 'static,
) -> io::Result<()> {
    tokio::task::spawn_blocking(move || terminate_tree_sparing(root, spared))
        .await
        .unwrap_or_else(|e| Err(io::Error::other(e)))
}

/// The descendants of `root` to kill before it: not the calling process, nor a `spared` one or any under it.
fn kill_targets(links: &[(u32, Option<u32>)], root: u32, own_pid: u32, spared: &[u32]) -> Vec<u32> {
    let kept: Vec<_> = links
        .iter()
        .copied()
        .filter(|(pid, _)| !spared.contains(pid))
        .collect();
    descendants(&kept, root)
        .into_iter()
        .filter(|pid| *pid != own_pid)
        .collect()
}

/// All transitive descendants of `root` from (pid, parent) links, excluding `root` itself.
fn descendants(links: &[(u32, Option<u32>)], root: u32) -> Vec<u32> {
    let mut found = Vec::new();
    let mut frontier = vec![root];
    while let Some(parent) = frontier.pop() {
        for &(pid, pp) in links {
            if pp == Some(parent) && pid != root && !found.contains(&pid) {
                found.push(pid);
                frontier.push(pid);
            }
        }
    }
    found
}

/// Left by an agent whose service is gone, or stuck in a stop that never ends.
#[cfg(windows)]
pub(crate) async fn kill_processes_running_from(target: &std::path::Path) {
    use sysinfo::UpdateKind;
    use tracing::info;

    let target = target.to_string_lossy().to_lowercase();
    let own_pid = std::process::id();

    let killed = tokio::task::spawn_blocking(move || {
        let mut sys = System::new();
        sys.refresh_processes_specifics(ProcessRefreshKind::new().with_exe(UpdateKind::Always));

        let mut killed = 0usize;
        for (pid, process) in sys.processes() {
            if pid.as_u32() == own_pid {
                continue;
            }
            let exe = process
                .exe()
                .map(|p| p.to_string_lossy().to_lowercase())
                .unwrap_or_default();
            if exe != target {
                continue;
            }
            warn!(
                "Killing leftover process {} running from target binary",
                pid
            );
            match terminate(pid.as_u32()) {
                Ok(()) => killed += 1,
                Err(e) => warn!("Failed to kill leftover process {}: {}", pid, e),
            }
        }
        killed
    })
    .await
    .unwrap_or(0);

    if killed > 0 {
        tokio::time::sleep(std::time::Duration::from_secs(2)).await;
        info!(
            "Killed {} leftover process(es) holding the target binary",
            killed
        );
    } else {
        info!("No leftover processes found holding the target binary");
    }
}

#[cfg(test)]
#[path = "process_kill_tests.rs"]
mod tests;
