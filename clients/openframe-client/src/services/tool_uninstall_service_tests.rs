use super::*;
use crate::platform::DirectoryManager;
use crate::services::{AgentConfigurationService, InitialConfigurationService};
use std::fs;
use tempfile::TempDir;

fn service(dir: &TempDir) -> ToolUninstallService {
    let directories = DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().join("app"),
        dir.path().join("secured"),
    );
    ToolUninstallService::new(
        InstalledToolsService::new(directories.clone()).unwrap(),
        ToolCommandParamsResolver::new(
            directories.clone(),
            InitialConfigurationService::new(directories.clone()).unwrap(),
            AgentConfigurationService::new(directories.clone()).unwrap(),
            false,
        ),
        ToolKillService::new(),
        directories.clone(),
        ToolConnectionService::new(directories).unwrap(),
    )
}

#[tokio::test]
async fn only_the_chats_removal_deletes_its_notification_helpers() {
    let dir = tempfile::tempdir().unwrap();
    let home = dir.path().join("alice");
    let helpers = home.join("Library/Application Support/com.openframe.chat/notifier.noindex");
    fs::create_dir_all(helpers.join("Acme Assist.app")).unwrap();
    let service = service(&dir).with_user_homes_for_tests(vec![home]);
    let gui_app = |tool_agent_id: &str| InstalledTool {
        tool_agent_id: tool_agent_id.into(),
        installation: Installation::GuiApp {
            executable_path: dir
                .path()
                .join(format!(
                    "{tool_agent_id}.app/Contents/MacOS/{tool_agent_id}"
                ))
                .display()
                .to_string(),
            bundle_id: None,
        },
        ..Default::default()
    };

    service
        .cleanup_gui_app_bundle(&gui_app("other-gui-app"))
        .await;
    assert!(
        helpers.exists(),
        "another app's removal keeps the chat's helpers"
    );

    // A full uninstall removes them again from `remove_agent_directories`.
    for run in 0..2 {
        service
            .cleanup_gui_app_bundle(&gui_app(CHAT_TOOL_AGENT_ID))
            .await;
        assert!(!helpers.exists(), "run {run}");
    }
}
