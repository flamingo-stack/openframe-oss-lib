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
async fn our_agent_is_removed_even_when_its_command_must_not_run_or_fails() {
    for (case, customer_agent, exit_code, commands_run) in [
        ("only ours", "missing/tacticalrmm.exe", 0, "-m cleanup\n"),
        ("the customer has one too", "tacticalrmm.exe", 0, ""),
        // A file as the parent folder makes the check itself fail
        ("cannot tell", "tacticalrmm.exe/tacticalrmm.exe", 0, ""),
        (
            "the command fails",
            "missing/tacticalrmm.exe",
            1,
            "-m cleanup\n",
        ),
    ] {
        let f = Fixture::new(exit_code).await;
        std::fs::write(f.dir.path().join("tacticalrmm.exe"), b"customer").unwrap();
        let customer_agent = f.dir.path().join(customer_agent);

        f.service.remove(&customer_agent).await.expect(case);

        assert_eq!(f.commands_run(), commands_run, "{case}");
        assert_eq!(f.left().await, (false, vec!["other-tool".into()]), "{case}");
        f.service.remove(&customer_agent).await.expect(case);
    }
}
