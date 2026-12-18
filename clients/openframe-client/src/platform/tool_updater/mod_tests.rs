use super::*;
use std::sync::Mutex;

#[derive(Default)]
struct RecordingUpdater {
    calls: Mutex<Vec<&'static str>>,
    fail_fetch: bool,
    fail_apply: bool,
    fail_finalize: bool,
}

impl RecordingUpdater {
    fn record(&self, call: &'static str) {
        self.calls.lock().unwrap().push(call);
    }

    fn calls(&self) -> Vec<&'static str> {
        self.calls.lock().unwrap().clone()
    }
}

#[async_trait]
impl ToolUpdater for RecordingUpdater {
    async fn fetch(&self, _tool: &InstalledTool, _config: &DownloadConfiguration) -> Result<Bytes> {
        self.record("fetch");
        if self.fail_fetch {
            anyhow::bail!("network down");
        }
        Ok(Bytes::from_static(b"new"))
    }

    async fn prepare(&self, _tool: &InstalledTool) -> Result<UpdateContext> {
        self.record("prepare");
        Ok(UpdateContext::default())
    }

    async fn apply(
        &self,
        _tool: &InstalledTool,
        _config: &DownloadConfiguration,
        _fetched: Bytes,
    ) -> Result<Option<Installation>> {
        self.record("apply");
        if self.fail_apply {
            anyhow::bail!("disk full");
        }
        Ok(None)
    }

    async fn finalize(&self, _tool: &InstalledTool, _ctx: &UpdateContext) -> Result<()> {
        self.record("finalize");
        if self.fail_finalize {
            anyhow::bail!("new binary does not start");
        }
        Ok(())
    }

    async fn rollback(&self, _tool: &InstalledTool, _ctx: &UpdateContext) -> Result<()> {
        self.record("rollback");
        Ok(())
    }
}

fn config() -> DownloadConfiguration {
    DownloadConfiguration {
        os: "any".to_string(),
        file_name: "agent.tar.gz".to_string(),
        target_file_name: "agent".to_string(),
        link: "https://example.invalid/agent.tar.gz".to_string(),
        installation_type: InstallationType::Standard,
        bundle_id: None,
        service_name: None,
        min_os_version: None,
    }
}

async fn run(updater: &RecordingUpdater) -> Result<Option<Installation>> {
    let tool = InstalledTool {
        tool_agent_id: "tool".to_string(),
        ..Default::default()
    };
    run_updater(updater, &tool, &config()).await
}

#[tokio::test]
async fn failed_download_never_stops_the_tool() {
    let updater = RecordingUpdater {
        fail_fetch: true,
        ..Default::default()
    };

    let err = run(&updater).await.unwrap_err();

    assert_eq!(updater.calls(), ["fetch"]);
    assert!(format!("{err:#}").contains("the running tool was not touched"));
}

#[tokio::test]
async fn failed_apply_rolls_back_after_the_stop() {
    let updater = RecordingUpdater {
        fail_apply: true,
        ..Default::default()
    };

    run(&updater).await.unwrap_err();

    assert_eq!(updater.calls(), ["fetch", "prepare", "apply", "rollback"]);
}

#[tokio::test]
async fn failed_finalize_rolls_back_to_the_old_binary() {
    let updater = RecordingUpdater {
        fail_finalize: true,
        ..Default::default()
    };

    run(&updater).await.unwrap_err();

    assert_eq!(
        updater.calls(),
        ["fetch", "prepare", "apply", "finalize", "rollback"]
    );
}

#[tokio::test]
async fn update_downloads_before_it_stops_the_tool() {
    let updater = RecordingUpdater::default();

    run(&updater).await.unwrap();

    assert_eq!(updater.calls(), ["fetch", "prepare", "apply", "finalize"]);
}

#[tokio::test]
async fn rollback_replaces_the_new_binary_with_the_backup() {
    let dir = tempfile::tempdir().unwrap();
    let agent = dir.path().join("agent");
    binary_writer::write_executable(b"old", &agent)
        .await
        .unwrap();
    let backup = backup_binary(&agent, "tool").await.unwrap();
    binary_writer::write_executable(b"broken", &agent)
        .await
        .unwrap();
    #[cfg(target_os = "macos")]
    let broken_ino = std::os::unix::fs::MetadataExt::ino(&std::fs::metadata(&agent).unwrap());

    restore_from_backup(backup.as_ref(), &agent, "tool")
        .await
        .unwrap();

    assert_eq!(std::fs::read(&agent).unwrap(), b"old");
    assert!(!backup.unwrap().exists());
    #[cfg(target_os = "macos")]
    {
        use std::os::unix::fs::{MetadataExt, PermissionsExt};
        let meta = std::fs::metadata(&agent).unwrap();
        assert_ne!(meta.ino(), broken_ino);
        assert_eq!(meta.permissions().mode() & 0o777, 0o755);
    }
}

#[tokio::test]
async fn a_failed_restore_is_reported_and_keeps_the_backup() {
    let dir = tempfile::tempdir().unwrap();
    let backup = dir.path().join("agent.backup");
    std::fs::write(&backup, b"old").unwrap();
    let not_a_folder = dir.path().join("file");
    std::fs::write(&not_a_folder, b"").unwrap();

    restore_from_backup(Some(&backup), &not_a_folder.join("agent"), "tool")
        .await
        .unwrap_err();

    assert_eq!(std::fs::read(&backup).unwrap(), b"old");
}

#[cfg(windows)]
#[tokio::test]
async fn a_restore_succeeds_when_its_backup_cannot_be_removed() {
    use std::os::windows::fs::OpenOptionsExt;
    const FILE_SHARE_READ: u32 = 1;

    let dir = tempfile::tempdir().unwrap();
    let agent = dir.path().join("agent");
    let backup = dir.path().join("agent.backup");
    std::fs::write(&agent, b"broken").unwrap();
    std::fs::write(&backup, b"old").unwrap();
    let _holder = std::fs::OpenOptions::new()
        .read(true)
        .share_mode(FILE_SHARE_READ)
        .open(&backup)
        .unwrap();

    restore_from_backup(Some(&backup), &agent, "tool")
        .await
        .unwrap();

    assert_eq!(std::fs::read(&agent).unwrap(), b"old");
    assert!(backup.exists());
}

#[cfg(target_os = "macos")]
#[tokio::test]
async fn updating_a_tool_gives_its_binary_a_new_inode() {
    use crate::services::{AgentConfigurationService, InitialConfigurationService};
    use std::os::unix::fs::MetadataExt;

    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    let deps = ToolUpdaterDeps {
        github_download_service: GithubDownloadService::new(
            reqwest::Client::new(),
            crate::platform::DmgExtractor::new(),
        ),
        tool_kill_service: ToolKillService::new(),
        directory_manager: directories.clone(),
        command_params_resolver: ToolCommandParamsResolver::new(
            directories.clone(),
            InitialConfigurationService::new(directories.clone()).unwrap(),
            AgentConfigurationService::new(directories.clone()).unwrap(),
            false,
        ),
    };
    for (tool_agent_id, installation) in [
        (
            "standard",
            Installation::Standard {
                executable_path: None,
            },
        ),
        (
            "service",
            Installation::Service {
                service_name: "tool".to_string(),
                executable_path: None,
            },
        ),
    ] {
        let tool = InstalledTool {
            tool_agent_id: tool_agent_id.to_string(),
            installation,
            ..Default::default()
        };
        let agent = directories.get_agent_path(tool_agent_id);
        binary_writer::write_executable(b"old", &agent)
            .await
            .unwrap();
        let old_ino = std::fs::metadata(&agent).unwrap().ino();

        create_updater(&tool.installation, deps.clone())
            .apply(&tool, &config(), Bytes::from_static(b"new"))
            .await
            .unwrap();

        assert_eq!(std::fs::read(&agent).unwrap(), b"new");
        assert_ne!(
            std::fs::metadata(&agent).unwrap().ino(),
            old_ino,
            "{tool_agent_id}"
        );
    }
}

#[cfg(windows)]
mod old_binary {
    use std::os::windows::fs::OpenOptionsExt;
    use std::process::{Child, Command, Stdio};

    use super::*;

    const TOOL: &str = "old-binary-tool";

    struct Running(Child);

    impl Running {
        fn start(exe: &Path) -> Self {
            let ping = Path::new(&std::env::var("SystemRoot").unwrap()).join(r"System32\PING.EXE");
            std::fs::copy(&ping, exe).unwrap();
            Self(
                Command::new(exe)
                    .args(["-n", "60", "127.0.0.1"])
                    .stdout(Stdio::null())
                    .spawn()
                    .unwrap(),
            )
        }
    }

    impl Drop for Running {
        fn drop(&mut self) {
            let _ = self.0.kill();
            let _ = self.0.wait();
        }
    }

    #[tokio::test]
    async fn a_process_renamed_aside_counts_as_running() {
        let dir = tempfile::tempdir().unwrap();
        let exe = dir.path().join("agent.exe");
        let _old = Running::start(&exe);
        let image = crate::platform::process_image::image_path(_old.0.id()).unwrap();
        assert_eq!(image.unwrap().file_name(), exe.file_name());
        std::fs::rename(&exe, binary_writer::aside_path(&exe)).unwrap();
        let _new = Running::start(&exe);

        assert!(old_binary_running(&ToolKillService::new(), &exe, TOOL).await);
    }

    #[tokio::test]
    async fn a_file_handle_on_the_old_binary_does_not_count_even_with_the_new_one_running() {
        let dir = tempfile::tempdir().unwrap();
        let exe = dir.path().join("agent.exe");
        let aside = binary_writer::aside_path(&exe);
        std::fs::write(&aside, b"old").unwrap();
        let _held = std::fs::OpenOptions::new()
            .read(true)
            .share_mode(0)
            .open(&aside)
            .unwrap();
        let _new = Running::start(&exe);

        assert!(!old_binary_running(&ToolKillService::new(), &exe, TOOL).await);
        assert!(aside.exists());
    }
}
