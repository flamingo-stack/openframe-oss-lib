use super::*;
use crate::models::InstalledTool;
use crate::platform::DirectoryManager;
use crate::services::{
    AgentConfigurationService, InitialConfigurationService, NatsMessagePublisher,
    ToolCommandParamsResolver, ToolConnectionService, ToolKillService,
};
use crate::test_support::{connection_manager, status_outbox};
use std::os::unix::fs::PermissionsExt;
use tempfile::TempDir;

struct Fixture {
    dir: TempDir,
    directories: DirectoryManager,
    installed_tools: InstalledToolsService,
    service: TacticalCleanupService,
}

impl Fixture {
    /// TacticalRMM, whose uninstall command records its run and exits with `exit_code`, next to another tool.
    async fn new(exit_code: i32) -> Self {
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

        for tool_agent_id in [TACTICAL_TOOL_AGENT_ID, "other-tool"] {
            installed_tools
                .save(InstalledTool {
                    tool_agent_id: tool_agent_id.into(),
                    uninstallation_command_args: Some(vec!["-m".into(), "cleanup".into()]),
                    ..Default::default()
                })
                .await
                .unwrap();
        }
        let agent = directories.get_agent_path(TACTICAL_TOOL_AGENT_ID);
        std::fs::create_dir_all(agent.parent().unwrap()).unwrap();
        let ran = dir.path().join("ran");
        std::fs::write(
            &agent,
            format!(
                "#!/bin/sh\necho \"$@\" >> '{}'\nexit {exit_code}\n",
                ran.display()
            ),
        )
        .unwrap();
        std::fs::set_permissions(&agent, std::fs::Permissions::from_mode(0o755)).unwrap();

        Self {
            dir,
            directories,
            installed_tools,
            service,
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
        TacticalInstall {
            customer_file: self.dir.path().join(customer_file),
            leftovers: vec![folder, config],
        }
    }

    fn commands_run(&self) -> String {
        std::fs::read_to_string(self.dir.path().join("ran")).unwrap_or_default()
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

#[tokio::test]
async fn our_agent_is_removed_and_the_customers_own_is_kept() {
    for (case, customer_file, exit_code, commands_run, customer_kept) in [
        ("only ours", "missing", 0, "-m cleanup\n", false),
        ("the customer has one too", "customer", 0, "", true),
        // A file as the parent folder makes the check itself fail
        ("cannot tell", "customer/file", 0, "", true),
        ("the command fails", "missing", 1, "-m cleanup\n", false),
    ] {
        let f = Fixture::new(exit_code).await;
        let install = f.install(customer_file);

        f.service.remove(&install).await.expect(case);
        f.service.remove(&install).await.expect(case);

        assert_eq!(f.commands_run(), commands_run, "{case}");
        assert_eq!(f.left().await, (false, vec!["other-tool".into()]), "{case}");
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
    let set_mode = |mode| {
        std::fs::set_permissions(folder.join("bin"), std::fs::Permissions::from_mode(mode)).unwrap()
    };

    f.installed_tools
        .mark_installing(TACTICAL_TOOL_AGENT_ID, Some(serde_json::json!({})))
        .await
        .unwrap();

    set_mode(0o500);
    let error = f.service.remove(&install).await.unwrap_err().to_string();
    set_mode(0o700);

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
    let f = Fixture::new(0).await;
    let install = f.install("missing");
    f.service.tool_run_manager.mark_client_update_pending();

    f.service.remove(&install).await.unwrap_err();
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
