use super::*;
use crate::models::InstalledTool;
use crate::platform::DirectoryManager;
use crate::services::{
    AgentConfigurationService, InitialConfigurationService, NatsMessagePublisher,
    ToolCommandParamsResolver, ToolConnectionService, ToolKillService,
};
use crate::test_support::{connection_manager, status_outbox};
use std::path::Path;
use tempfile::TempDir;
use tokio::sync::{Mutex, MutexGuard};

/// Stopping the agent stops every process with its folder and file name, another test's too.
static ONE_AT_A_TIME: Mutex<()> = Mutex::const_new(());

struct Fixture {
    #[cfg(windows)]
    running_agent: std::process::Child,
    dir: TempDir,
    directories: DirectoryManager,
    installed_tools: InstalledToolsService,
    service: TacticalCleanupService,
    _alone: MutexGuard<'static, ()>,
}

impl Fixture {
    /// TacticalRMM, whose uninstall command records its run and exits with `exit_code`, next to another tool.
    async fn new(exit_code: i32) -> Self {
        let alone = ONE_AT_A_TIME.lock().await;
        let dir = tempfile::tempdir().unwrap();
        let directories = DirectoryManager::with_custom_dirs(
            dir.path().join("logs"),
            dir.path().join("app"),
            dir.path().join("secured"),
        );
        let config = AgentConfigurationService::new(directories.clone()).unwrap();
        let resolver = ToolCommandParamsResolver::new(
            directories.clone(),
            InitialConfigurationService::new(directories.clone()).unwrap(),
            config.clone(),
            false,
        );
        let installed_tools = InstalledToolsService::new(directories.clone()).unwrap();
        let tool_ops = ToolOps::default();
        let publisher = NatsMessagePublisher::new(connection_manager(
            "nats://127.0.0.1:9".into(),
            &directories,
            &config,
        ));
        let service = TacticalCleanupService::new(
            installed_tools.clone(),
            ToolUninstallService::new(
                installed_tools.clone(),
                resolver.clone(),
                ToolKillService::new(),
                directories.clone(),
                ToolConnectionService::new(directories.clone()).unwrap(),
            ),
            tool_ops.clone(),
            ToolRunManager::new(
                installed_tools.clone(),
                resolver,
                ToolKillService::new(),
                tool_ops,
            ),
            InstalledAgentMessagePublisher::new(status_outbox(publisher, &directories).0),
        );

        let agent = directories.get_agent_path(TACTICAL_TOOL_AGENT_ID);
        std::fs::create_dir_all(agent.parent().unwrap()).unwrap();
        let cleanup = fake_agent(&agent, &dir.path().join("ran"), exit_code);
        for tool_agent_id in [TACTICAL_TOOL_AGENT_ID, "other-tool"] {
            installed_tools
                .save(InstalledTool {
                    tool_agent_id: tool_agent_id.into(),
                    uninstallation_command_args: Some(cleanup.clone()),
                    ..Default::default()
                })
                .await
                .unwrap();
        }

        Self {
            // Waits for a command that never comes, so it runs until it is stopped
            #[cfg(windows)]
            running_agent: std::process::Command::new(&agent)
                .args(["/d", "/k"])
                .stdin(std::process::Stdio::piped())
                .stdout(std::process::Stdio::null())
                .stderr(std::process::Stdio::null())
                .spawn()
                .unwrap(),
            dir,
            directories,
            installed_tools,
            service,
            _alone: alone,
        }
    }

    /// A TacticalRMM folder and settings file outside ours, marked as the customer's when `customer_file` exists.
    fn install(&self, customer_file: &str) -> TacticalInstall {
        let folder = self.dir.path().join("TacticalAgent");
        let config = self.dir.path().join("tacticalagent.conf");
        std::fs::create_dir_all(folder.join("bin")).unwrap();
        std::fs::write(folder.join("bin/nu"), b"").unwrap();
        std::fs::write(&config, b"").unwrap();
        std::fs::write(self.dir.path().join("customer"), b"").unwrap();
        let name = format!(
            "OpenFrameTest{}",
            self.dir.path().file_name().unwrap().display()
        );
        TacticalInstall {
            customer_file: self.dir.path().join(customer_file),
            #[cfg(unix)]
            settings: TacticalSettings::of_this_device(),
            #[cfg(windows)]
            settings: windows_settings(&name),
            service: name,
            leftovers: vec![folder, config],
        }
    }

    #[cfg(windows)]
    fn agent_is_running(&mut self) -> bool {
        self.running_agent.try_wait().unwrap().is_none()
    }

    fn commands_run(&self) -> String {
        std::fs::read_to_string(self.dir.path().join("ran"))
            .unwrap_or_default()
            .replace("\r\n", "\n")
    }

    async fn left(&self) -> (bool, Vec<String>) {
        let records = self.installed_tools.get_all().await.unwrap();
        (
            self.directories
                .get_tool_folder(TACTICAL_TOOL_AGENT_ID)
                .exists(),
            records.into_iter().map(|t| t.tool_agent_id).collect(),
        )
    }
}

#[cfg(windows)]
impl Drop for Fixture {
    fn drop(&mut self) {
        let name = self.dir.path().file_name().unwrap().display();
        let hkcu = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER);
        let _ = hkcu.delete_subkey_all(format!(r"Software\OpenFrameTest{name}"));
        let _ = self.running_agent.kill();
        let _ = self.running_agent.wait();
    }
}

/// Writes an agent that records its uninstall command, and returns that command.
#[cfg(unix)]
fn fake_agent(agent: &Path, ran: &Path, exit_code: i32) -> Vec<String> {
    use std::os::unix::fs::PermissionsExt;
    let script = format!(
        "#!/bin/sh\necho \"$@\" >> '{}'\nexit {exit_code}\n",
        ran.display()
    );
    std::fs::write(agent, script).unwrap();
    std::fs::set_permissions(agent, std::fs::Permissions::from_mode(0o755)).unwrap();
    vec!["-m".into(), "cleanup".into()]
}

#[cfg(windows)]
fn fake_agent(agent: &Path, ran: &Path, exit_code: i32) -> Vec<String> {
    let system = std::env::var("SystemRoot").unwrap();
    std::fs::copy(format!(r"{system}\System32\cmd.exe"), agent).unwrap();
    let command = format!("echo -m cleanup>>{}&exit {exit_code}", ran.display());
    vec!["/c".into(), command]
}

#[cfg(windows)]
const UPDATE_POLICY: &str = r"SOFTWARE\Policies\Microsoft\Windows\WindowsUpdate\AU";

/// The settings TacticalRMM leaves in Windows, in a key of this test under HKCU.
#[cfg(windows)]
fn windows_settings(name: &str) -> TacticalSettings {
    let hkcu = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER);
    let (machine, _) = hkcu.create_subkey(format!(r"Software\{name}")).unwrap();
    machine.create_subkey(r"SOFTWARE\TacticalRMM\sub").unwrap();
    let (policy, _) = machine.create_subkey(UPDATE_POLICY).unwrap();
    policy.set_value("AUOptions", &1u32).unwrap();
    policy.set_value("NoAutoUpdate", &0u32).unwrap();
    TacticalSettings {
        machine,
        task_prefix: format!("{name}_"),
    }
}

#[cfg(windows)]
fn run(program: &str, args: &str) -> bool {
    let output = std::process::Command::new(program)
        .args(args.split(' '))
        .output();
    output.unwrap().status.success()
}

/// Only on CI: they need an administrator and stay behind when the test fails.
#[cfg(windows)]
fn create_service_and_task(install: &TacticalInstall) {
    let name = &install.service;
    if std::env::var_os("CI").is_some() {
        assert!(run(
            "sc.exe",
            &format!(r"create {name} binPath= C:\missing.exe")
        ));
        let task = format!("/create /tn {name}_1 /tr x /sc once /st 00:00");
        assert!(run("schtasks.exe", &task));
    }
}

#[cfg(windows)]
fn assert_windows(install: &TacticalInstall, kept: bool, case: &str) {
    let machine = &install.settings.machine;
    let policy = machine.open_subkey(UPDATE_POLICY).unwrap();
    let key = machine.open_subkey(r"SOFTWARE\TacticalRMM");
    let updates_off = policy.get_value::<u32, _>("AUOptions");
    assert_eq!((key.is_ok(), updates_off.is_ok()), (kept, kept), "{case}");
    assert_eq!(policy.get_value::<u32, _>("NoAutoUpdate").unwrap(), 0);

    if std::env::var_os("CI").is_some() {
        let name = &install.service;
        let service = run("sc.exe", &format!("query {name}"));
        let task = run("schtasks.exe", &format!("/query /tn {name}_1"));
        run("sc.exe", &format!("delete {name}"));
        run("schtasks.exe", &format!("/delete /tn {name}_1 /f"));
        assert_eq!((service, task), (kept, kept), "{case}");
    }
}

/// Keeps a file in `folder` from being deleted until `unlock` runs.
#[cfg(unix)]
fn lock(folder: &Path) -> impl FnOnce() {
    use std::os::unix::fs::PermissionsExt;
    let bin = folder.join("bin");
    let set_mode =
        move |mode| std::fs::set_permissions(&bin, std::fs::Permissions::from_mode(mode)).unwrap();
    set_mode(0o500);
    move || set_mode(0o700)
}

#[cfg(windows)]
fn lock(folder: &Path) -> impl FnOnce() {
    use std::os::windows::fs::OpenOptionsExt;
    let open = std::fs::OpenOptions::new()
        .read(true)
        .share_mode(0)
        .open(folder.join("bin/nu"))
        .unwrap();
    move || drop(open)
}

#[tokio::test]
async fn our_agent_is_removed_and_the_customers_own_is_kept() {
    for (case, customer_file, exit_code, commands_run, customer_kept) in [
        ("only ours", "missing", 0, "-m cleanup\n", false),
        ("the customer has one too", "customer", 0, "", true),
        // A file as the parent folder makes the check itself fail, on Windows it only means not found
        #[cfg(unix)]
        ("cannot tell", "customer/file", 0, "", true),
        ("the command fails", "missing", 1, "-m cleanup\n", false),
    ] {
        #[cfg_attr(unix, allow(unused_mut))]
        let mut f = Fixture::new(exit_code).await;
        let install = f.install(customer_file);
        #[cfg(windows)]
        {
            create_service_and_task(&install);
            assert!(f.agent_is_running(), "{case}");
        }

        f.service.remove(&install).await.expect(case);
        f.service.remove(&install).await.expect(case);

        #[cfg(windows)]
        {
            assert!(!f.agent_is_running(), "{case}");
            assert_windows(&install, customer_kept, case);
        }

        // With the customer's own left, a later release has to be able to find the device
        let mut records = vec!["other-tool".to_string()];
        if customer_kept {
            records.push(TACTICAL_TOOL_AGENT_ID.into());
        }
        assert_eq!(f.commands_run(), commands_run, "{case}");
        assert_eq!(f.left().await, (false, records), "{case}");
        for path in &install.leftovers {
            assert_eq!(path.exists(), customer_kept, "{case}: {}", path.display());
        }
    }
}

#[tokio::test]
async fn a_leftover_that_cannot_be_removed_is_tried_again_on_the_next_start() {
    let f = Fixture::new(0).await;
    let install = f.install("missing");
    let [folder, config] = &install.leftovers[..] else {
        panic!("a folder and a file");
    };
    f.installed_tools
        .mark_installing(TACTICAL_TOOL_AGENT_ID, Some(serde_json::json!({})))
        .await
        .unwrap();

    let unlock = lock(folder);
    let error = f.service.remove(&install).await.unwrap_err().to_string();
    unlock();

    assert!(error.contains(&folder.display().to_string()), "{error}");
    assert!(!error.contains(&config.display().to_string()), "{error}");
    assert!(folder.exists());
    assert!(!config.exists());
    assert!(!f.left().await.0, "the agent goes on the first start");
    let record = f
        .installed_tools
        .get_by_tool_agent_id(TACTICAL_TOOL_AGENT_ID)
        .await
        .unwrap()
        .unwrap();
    assert_eq!(
        (record.state, record.pending_install),
        (ToolRecordState::Installed, None),
        "nothing may reinstall it"
    );

    f.service.remove(&install).await.unwrap();

    assert!(!folder.exists());
    assert_eq!(f.commands_run(), "-m cleanup\n");
    assert_eq!(f.left().await, (false, vec!["other-tool".into()]));
}

#[tokio::test]
async fn a_pending_client_update_puts_the_removal_off_and_does_not_matter_without_the_agent() {
    #[cfg_attr(unix, allow(unused_mut))]
    let mut f = Fixture::new(0).await;
    let install = f.install("missing");
    f.service.tool_run_manager.mark_client_update_pending();

    f.service.remove(&install).await.unwrap_err();
    #[cfg(windows)]
    assert!(f.agent_is_running());
    assert_eq!(f.commands_run(), "");
    assert_eq!(
        f.left().await,
        (
            true,
            vec![TACTICAL_TOOL_AGENT_ID.into(), "other-tool".into()]
        )
    );

    f.installed_tools
        .delete_by_tool_agent_id(TACTICAL_TOOL_AGENT_ID)
        .await
        .unwrap();
    f.service.remove(&install).await.unwrap();
}
