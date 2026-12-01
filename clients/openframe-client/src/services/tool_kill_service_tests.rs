use std::io::{BufRead, BufReader};
use std::process::{Child, ChildStdout, Command, Stdio};
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};

use sysinfo::ProcessStatus;

use super::*;

const BOUND: Duration = Duration::from_secs(30);
const HELPER: &str = "services::tool_kill_service::tests::sleeping_helper";
const PARENT_HELPER: &str = "services::tool_kill_service::tests::parent_helper";
const CHILD_ENV: &str = "KILL_TEST_CHILD";
const CHILD_PID_LINE: &str = "child pid ";
const TOOL: &str = "kill-test-tool";

fn tools() -> PathBuf {
    PathBuf::from(if cfg!(windows) {
        r"c:\openframe"
    } else {
        "/openframe"
    })
}

#[test]
fn an_image_under_a_folder_target_runs_from_it() {
    let folder = tools().join("fleetmdm-agent");
    assert!(runs_from(&folder.join("agent"), &folder));
    assert!(runs_from(&folder.join("bin").join("osqueryd"), &folder));
}

#[test]
fn a_sibling_folder_sharing_the_prefix_does_not_run_from_the_target() {
    let folder = tools().join("fleetmdm-agent");
    assert!(!runs_from(
        &tools().join("fleetmdm-agent-backup").join("agent"),
        &folder
    ));
}

#[test]
fn an_exe_target_matches_itself_and_its_aside_copy_only() {
    let agent = tools().join("fleetmdm-agent").join("agent");
    assert!(runs_from(&agent, &agent));
    assert!(runs_from(&aside_path(&agent), &agent));
    assert!(!runs_from(
        &tools().join("fleetmdm-agent").join("agent.backup"),
        &agent
    ));
}

#[test]
fn a_relative_target_matches_the_last_path_components() {
    let target = ToolKillService::relative_agent_path("fleetmdm-agent");
    let agent = tools().join(&target);
    assert!(runs_from(&agent, &target));
    assert!(runs_from(&aside_path(&agent), &target));
    assert!(!runs_from(
        &tools()
            .join("old-fleetmdm-agent")
            .join(target.file_name().unwrap()),
        &target
    ));
}

#[test]
fn the_image_is_the_executable_and_falls_back_to_argv0_only() {
    let exe = tools().join("fleetmdm-agent").join("agent");
    assert_eq!(
        process_image(Some(&exe), Some("grep")),
        Some(normalize(&exe))
    );
    assert_eq!(
        process_image(None, Some(&exe.to_string_lossy())),
        Some(normalize(&exe))
    );
    assert_eq!(process_image(None, None), None);
}

#[cfg(windows)]
#[test]
fn windows_paths_match_across_case_separators_and_the_verbatim_prefix() {
    let image = process_image(
        Some(Path::new(
            r"\\?\C:\ProgramData\OpenFrame\FleetMDM-Agent\Agent.exe",
        )),
        None,
    )
    .unwrap();
    assert!(runs_from(
        &image,
        &normalize(Path::new(r"C:\programdata\openframe\fleetmdm-agent"))
    ));
    assert!(runs_from(
        &image,
        &normalize(Path::new("C:/ProgramData/OpenFrame/fleetmdm-agent"))
    ));
    assert!(runs_from(
        &image,
        &normalize(&ToolKillService::relative_agent_path("fleetmdm-agent"))
    ));
}

#[test]
fn this_process_is_never_a_match() {
    let own = Pid::from_u32(std::process::id());
    let matches = ToolKillService::collect_matching_processes(&[std::env::current_exe().unwrap()]);
    assert!(!matches.iter().any(|(pid, _)| *pid == own));
}

#[test]
#[ignore = "helper process spawned by stopping_a_tool_folder_spares_processes_that_only_name_it"]
fn sleeping_helper() {
    thread::sleep(Duration::from_secs(60));
}

#[test]
#[ignore = "helper process spawned by stopping_a_standard_tool_stops_what_its_agent_started"]
fn parent_helper() {
    let Some(child) = std::env::var_os(CHILD_ENV) else {
        return;
    };
    let mut child = Command::new(child)
        .args(["--ignored", "--exact", HELPER])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
        .expect("spawn the child helper");
    println!("{CHILD_PID_LINE}{}", child.id());
    let _ = child.wait();
    thread::sleep(Duration::from_secs(60));
}

struct Helper {
    pid: u32,
    exited: mpsc::Receiver<()>,
}

impl Helper {
    fn start(exe: &Path, extra_arg: Option<&Path>) -> Self {
        Self::watch(
            Command::new(exe)
                .args(["--ignored", "--exact", HELPER])
                .args(extra_arg)
                .stdout(Stdio::null())
                .stderr(Stdio::null())
                .spawn()
                .expect("spawn the helper"),
        )
    }

    /// Reaps the child as soon as it exits, as the client's supervisor does.
    fn watch(mut child: Child) -> Self {
        let pid = child.id();
        let (tx, exited) = mpsc::channel();
        thread::spawn(move || {
            let _ = child.wait();
            let _ = tx.send(());
        });
        Self { pid, exited }
    }

    fn running(&self) -> bool {
        matches!(self.exited.try_recv(), Err(mpsc::TryRecvError::Empty))
    }

    fn stop(&self) {
        if self.running() {
            let _ = process_kill::terminate(self.pid);
            let _ = self.exited.recv_timeout(BOUND);
        }
    }
}

fn place_test_binary(dest: &Path) {
    std::fs::create_dir_all(dest.parent().unwrap()).unwrap();
    std::fs::copy(std::env::current_exe().unwrap(), dest).unwrap();
}

#[tokio::test]
async fn stopping_a_tool_folder_spares_processes_that_only_name_it() {
    let dir = tempfile::tempdir().unwrap();
    let agent = dir.path().join(ToolKillService::relative_agent_path(TOOL));
    let sibling = dir
        .path()
        .join(ToolKillService::relative_agent_path(&format!(
            "{TOOL}-backup"
        )));
    let tool_dir = agent.parent().unwrap().to_path_buf();
    place_test_binary(&agent);
    place_test_binary(&sibling);

    let tool = Helper::start(&agent, None);
    let neighbour = Helper::start(&sibling, None);
    let bystander = Helper::start(&std::env::current_exe().unwrap(), Some(&tool_dir));

    let stopped = ToolKillService::new()
        .stop_tool_by_path(&tool_dir.to_string_lossy())
        .await;
    let tool_exited = tool.exited.recv_timeout(BOUND).is_ok();
    let neighbour_running = neighbour.running();
    let bystander_running = bystander.running();
    for helper in [&tool, &neighbour, &bystander] {
        helper.stop();
    }

    stopped.expect("stop the processes under the tool folder");
    assert!(
        tool_exited,
        "the process running from the tool folder should be stopped"
    );
    assert!(
        neighbour_running,
        "a process running from a sibling folder was stopped"
    );
    assert!(
        bystander_running,
        "a process that only names the tool folder in its arguments was stopped"
    );
}

/// The pid of the process the parent helper started, read from its output.
fn started_child_pid(stdout: ChildStdout) -> u32 {
    let (tx, rx) = mpsc::channel();
    thread::spawn(move || {
        for line in BufReader::new(stdout)
            .lines()
            .map_while(std::result::Result::ok)
        {
            if let Some(pid) = line.strip_prefix(CHILD_PID_LINE) {
                let _ = tx.send(pid.trim().parse::<u32>());
            }
        }
    });
    rx.recv_timeout(BOUND)
        .expect("the parent helper reports the process it started")
        .expect("a pid")
}

/// Polls for the end of a process this test did not start; an unreaped zombie counts as ended.
fn ends_within(pid: u32, bound: Duration) -> bool {
    let deadline = Instant::now() + bound;
    loop {
        let mut sys = System::new();
        sys.refresh_processes_specifics(ProcessRefreshKind::new());
        if sys
            .process(Pid::from_u32(pid))
            .is_none_or(|process| process.status() == ProcessStatus::Zombie)
        {
            return true;
        }
        if Instant::now() >= deadline {
            return false;
        }
        thread::sleep(Duration::from_millis(100));
    }
}

#[tokio::test]
async fn stopping_a_standard_tool_stops_what_its_agent_started() {
    let tool_id = "kill-test-tree";
    let dir = tempfile::tempdir().unwrap();
    let agent = dir
        .path()
        .join(ToolKillService::relative_agent_path(tool_id));
    let started = dir
        .path()
        .join(ToolKillService::relative_asset_path("osqueryd", tool_id));
    place_test_binary(&agent);
    place_test_binary(&started);

    let mut parent = Command::new(&agent)
        .args(["--ignored", "--exact", "--nocapture", PARENT_HELPER])
        .env(CHILD_ENV, &started)
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .expect("spawn the agent helper");
    let stdout = parent.stdout.take().unwrap();
    let parent = Helper::watch(parent);
    let child_pid = started_child_pid(stdout);

    let tool = InstalledTool {
        tool_agent_id: tool_id.to_string(),
        installation: Installation::Standard {
            executable_path: Some(agent.to_string_lossy().into_owned()),
        },
        ..Default::default()
    };
    let stopped = ToolKillService::new()
        .stop_installed_tool(&tool, false)
        .await;
    let agent_exited = parent.exited.recv_timeout(BOUND).is_ok();
    let child_ended = ends_within(child_pid, BOUND);
    parent.stop();
    if !child_ended {
        let _ = process_kill::terminate(child_pid);
    }

    stopped.expect("stop the standard tool");
    assert!(agent_exited, "the agent process should be stopped");
    assert!(
        child_ended,
        "a process the agent started outlived the stop of the tool"
    );
}
