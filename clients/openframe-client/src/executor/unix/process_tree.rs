use std::collections::HashMap;
use std::io;
use std::time::{Duration, Instant};

use anyhow::{bail, Context, Result};

use super::process::signal_process_group;

const POLL_INTERVAL: Duration = Duration::from_millis(10);

/// Stops and verifies the process group and attached descendants, including processes
/// in another group. The caller must keep the group leader unreaped during cleanup.
pub(super) fn terminate(group: u32, grace: Duration) -> Result<()> {
    let mut owned = HashMap::new();
    let paused = pause_tree(group, &mut owned, Instant::now() + grace);
    let mut killed = signal_process_group(group, libc::SIGKILL).context("could not kill the group");
    if killed.is_err() {
        if let Err(error) = signal_process_group(group, libc::SIGCONT) {
            tracing::warn!(group, %error, "Could not resume the script process group");
        }
    }
    for process in owned.values() {
        if let Err(error) = process.signal(libc::SIGKILL) {
            if let Err(resume) = process.signal(libc::SIGCONT) {
                tracing::warn!(pid = process.pid, %resume, "Could not resume a script descendant");
            }
            killed = killed.and(Err(error).context("could not kill a script descendant"));
        }
    }

    paused.and(killed)?;
    let deadline = Instant::now() + grace;
    loop {
        if !owned_processes(group, &owned)?.iter().any(|p| !p.exited) {
            return Ok(());
        }
        if Instant::now() >= deadline {
            bail!("script processes remained alive after cancellation");
        }
        std::thread::sleep(POLL_INTERVAL);
    }
}

fn pause_tree(group: u32, owned: &mut HashMap<u32, Process>, deadline: Instant) -> Result<()> {
    signal_process_group(group, libc::SIGSTOP).context("could not pause the group")?;
    let mut paused_last_scan = false;
    loop {
        let mut paused = true;
        // Reading the process list and the individual process records is not atomic.
        // Scan again after all observed processes have stopped and can no longer fork.
        let current = owned_processes(group, owned)?;
        owned.extend(current.iter().map(|p| (p.pid, *p)));
        for process in current {
            if !process.exited && !process.stopped {
                paused = false;
                process
                    .signal(libc::SIGSTOP)
                    .context("could not pause a script descendant")?;
            }
        }
        if paused && paused_last_scan {
            return Ok(());
        }
        if Instant::now() >= deadline {
            bail!("could not pause all script processes to verify their descendants");
        }
        paused_last_scan = paused;
        std::thread::sleep(POLL_INTERVAL);
    }
}

#[cfg(not(target_os = "macos"))]
fn owned_processes(group: u32, known: &HashMap<u32, Process>) -> io::Result<Vec<Process>> {
    let mut system = sysinfo::System::new();
    system.refresh_processes_specifics(sysinfo::ProcessRefreshKind::new());
    let processes: HashMap<u32, Process> = system
        .processes()
        .values()
        .map(|p| (p.pid().as_u32(), p.into()))
        .collect();
    let mut pids = std::collections::HashSet::new();
    let mut pending = Vec::new();
    let mut children: HashMap<u32, Vec<u32>> = HashMap::new();
    for p in processes.values() {
        if p.pid <= 1 || p.pid == std::process::id() {
            continue;
        }
        if p.group == group
            || known
                .get(&p.pid)
                .is_some_and(|seen| p.started == seen.started)
        {
            pending.push(p.pid);
        }
        if let Some(parent) = processes
            .get(&p.parent)
            .filter(|parent| parent.started <= p.started)
        {
            children.entry(parent.pid).or_default().push(p.pid);
        }
    }
    while let Some(pid) = pending.pop() {
        if pids.insert(pid) {
            pending.extend(children.get(&pid).into_iter().flatten().copied());
        }
    }
    Ok(pids.into_iter().map(|pid| processes[&pid]).collect())
}

#[cfg(target_os = "macos")]
fn owned_processes(group: u32, known: &HashMap<u32, Process>) -> io::Result<Vec<Process>> {
    let mut pending = Vec::new();
    for pid in list_pids(libc::proc_listpgrppids, group)? {
        if let Some(process) = process(pid)?.filter(|p| p.group == group) {
            pending.push(process);
        }
    }
    for seen in known.values() {
        if let Some(process) = process(seen.pid)?.filter(|p| p.started == seen.started) {
            pending.push(process);
        }
    }

    let mut found = HashMap::new();
    while let Some(parent) = pending.pop() {
        if parent.pid == std::process::id() || found.insert(parent.pid, parent).is_some() {
            continue;
        }
        for pid in list_pids(libc::proc_listchildpids, parent.pid)? {
            let child =
                process(pid)?.filter(|p| p.parent == parent.pid && p.started >= parent.started);
            pending.extend(child);
        }
    }
    Ok(found.into_values().collect())
}

#[derive(Clone, Copy)]
struct Process {
    pid: u32,
    parent: u32,
    group: u32,
    started: (u64, u64),
    stopped: bool,
    exited: bool,
}

impl Process {
    fn signal(self, signal: libc::c_int) -> io::Result<()> {
        // Recheck identity as close as possible to the signal. Darwin kill(2) takes
        // a numeric PID, so this is not an atomic lookup-and-signal operation.
        if !process(self.pid)?
            .is_some_and(|current| current.started == self.started && !current.exited)
        {
            return Ok(());
        }
        if unsafe { libc::kill(self.pid as libc::pid_t, signal) } == 0 {
            return Ok(());
        }
        let error = io::Error::last_os_error();
        if error.raw_os_error() == Some(libc::ESRCH) {
            return Ok(());
        }
        Err(error)
    }
}

#[cfg(target_os = "macos")]
fn list_pids(
    list: unsafe extern "C" fn(libc::pid_t, *mut libc::c_void, libc::c_int) -> libc::c_int,
    id: u32,
) -> io::Result<Vec<u32>> {
    use std::mem::size_of_val;

    let mut pids = vec![0i32; 16];
    loop {
        let count = unsafe {
            // libproc returns zero both for an empty list and for a syscall error.
            *libc::__error() = 0;
            list(
                id as i32,
                pids.as_mut_ptr().cast(),
                size_of_val(pids.as_slice()) as i32,
            )
        };
        if count <= 0 {
            match io::Error::last_os_error().raw_os_error() {
                Some(0 | libc::ESRCH) => return Ok(Vec::new()),
                _ => return Err(io::Error::last_os_error()),
            }
        }
        if (count as usize) < pids.len() {
            pids.truncate(count as usize);
            return Ok(pids
                .into_iter()
                .filter(|&pid| pid > 1)
                .map(|pid| pid as u32)
                .collect());
        }
        pids.resize(pids.len() * 2, 0);
    }
}

#[cfg(target_os = "macos")]
fn process(pid: u32) -> io::Result<Option<Process>> {
    use std::mem::{size_of, MaybeUninit};

    let mut info = MaybeUninit::<libc::proc_bsdinfo>::uninit();
    let size = size_of::<libc::proc_bsdinfo>() as i32;
    let read = unsafe {
        libc::proc_pidinfo(
            pid as i32,
            libc::PROC_PIDTBSDINFO,
            0,
            info.as_mut_ptr().cast(),
            size,
        )
    };
    if read != size {
        let error = io::Error::last_os_error();
        if error.raw_os_error() == Some(libc::ESRCH) {
            return Ok(None);
        }
        return Err(error);
    }
    let info = unsafe { info.assume_init() };
    Ok(Some(Process {
        pid: info.pbi_pid,
        parent: info.pbi_ppid,
        group: info.pbi_pgid,
        started: (info.pbi_start_tvsec, info.pbi_start_tvusec),
        stopped: info.pbi_status == libc::SSTOP,
        exited: info.pbi_status == libc::SZOMB,
    }))
}

#[cfg(not(target_os = "macos"))]
fn process(pid: u32) -> io::Result<Option<Process>> {
    let mut system = sysinfo::System::new();
    let pid = sysinfo::Pid::from_u32(pid);
    system.refresh_process_specifics(pid, sysinfo::ProcessRefreshKind::new());
    Ok(system.process(pid).map(Process::from))
}

#[cfg(not(target_os = "macos"))]
impl From<&sysinfo::Process> for Process {
    fn from(process: &sysinfo::Process) -> Self {
        use sysinfo::ProcessStatus;

        let pid = process.pid().as_u32();
        let group = unsafe { libc::getpgid(pid as libc::pid_t) };
        Self {
            pid,
            parent: process.parent().map_or(0, |parent| parent.as_u32()),
            group: u32::try_from(group).unwrap_or(0),
            started: (process.start_time(), 0),
            stopped: process.status() == ProcessStatus::Stop,
            exited: matches!(
                process.status(),
                ProcessStatus::Zombie | ProcessStatus::Dead
            ),
        }
    }
}
