use std::sync::Arc;

use anyhow::Result;
use serde::de::IgnoredAny;

use super::{Begin, CommandHandler, Outcome};
use crate::models::{
    DeliveryRef, FeatureFlagsMessage, OpenFrameClientUpdateMessage, ToolAgentUpdateMessage,
    ToolInstallationMessage, ToolUninstallMessage,
};
use crate::services::agent_work::WindowsRestart;
use crate::services::deactivation_service::DeactivationService;
use crate::services::feature_flags_service::{FeatureFlagsService, FlagsApplied};
use crate::services::installed_agent_message_publisher::InstalledAgentMessagePublisher;
use crate::services::openframe_client_update_service::{
    OpenFrameClientUpdateService, UpdateGuard, UpdateLaunch,
};
use crate::services::os_updates::update::WindowsInstallsView;
use crate::services::tool_agent_update_service::ToolAgentUpdateService;
use crate::services::tool_installation_service::ToolInstallationService;
use crate::services::tool_ops::{ToolOpGuard, ToolOps};
use crate::services::tool_run_manager::{ClientUpdatePending, ToolRunManager};
use crate::services::ToolUninstallService;

const OS_UPDATE_INSTALLING: &str = "Windows update install in progress";
const WINDOWS_RESTARTING: &str = "Windows restart in progress";

#[derive(Clone)]
pub struct FeatureFlagsHandler {
    service: Arc<FeatureFlagsService>,
}

impl FeatureFlagsHandler {
    pub fn new(service: Arc<FeatureFlagsService>) -> Self {
        Self { service }
    }
}

impl CommandHandler for FeatureFlagsHandler {
    type Command = FeatureFlagsMessage;
    type Guard = ();

    const KIND: &'static str = "feature-flags";
    const SEQUENCED: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.feature-flags", machine_id)
    }

    fn begin(&self, _command: &Self::Command) -> Begin<()> {
        Begin::Accepted(())
    }

    async fn run(
        &self,
        machine_id: &str,
        delivery: &DeliveryRef,
        command: Self::Command,
        _guard: (),
    ) -> Outcome {
        let Some(sequence) = delivery.sequence else {
            return Outcome::Failed("feature flags without a sequence".to_string());
        };
        match self.service.apply(machine_id, delivery, sequence, command) {
            Ok(FlagsApplied::Unchanged) => Outcome::Done,
            Ok(FlagsApplied::RestartRequired) => Outcome::RestartRequired,
            Err(e) => Outcome::Failed(format!("{e:#}")),
        }
    }

    fn applied_sequence(&self, machine_id: &str) -> i64 {
        self.service.applied_sequence(machine_id)
    }

    fn awaiting_restart(&self) -> Option<DeliveryRef> {
        self.service.awaiting_restart()
    }

    fn restart_reported(&self) -> Result<()> {
        self.service.restart_reported()
    }
}

#[derive(Clone)]
pub struct ToolInstallationHandler {
    service: ToolInstallationService,
    tool_ops: ToolOps,
    client_update: ClientUpdatePending,
}

impl ToolInstallationHandler {
    pub fn new(
        service: ToolInstallationService,
        tool_ops: ToolOps,
        client_update: ClientUpdatePending,
    ) -> Self {
        Self {
            service,
            tool_ops,
            client_update,
        }
    }
}

impl CommandHandler for ToolInstallationHandler {
    type Command = ToolInstallationMessage;
    type Guard = ToolOpGuard;

    const KIND: &'static str = "tool-installation";

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.tool-installation.v2", machine_id)
    }

    fn begin(&self, command: &Self::Command) -> Begin<ToolOpGuard> {
        reserve_tool(&self.tool_ops, &self.client_update, &command.tool_agent_id)
    }

    async fn run(
        &self,
        _machine_id: &str,
        _delivery: &DeliveryRef,
        command: Self::Command,
        op: ToolOpGuard,
    ) -> Outcome {
        self.service.install_reserved(command, op).await.into()
    }
}

#[derive(Clone)]
pub struct ToolUpdateHandler {
    service: ToolAgentUpdateService,
    tool_ops: ToolOps,
    client_update: ClientUpdatePending,
}

impl ToolUpdateHandler {
    pub fn new(
        service: ToolAgentUpdateService,
        tool_ops: ToolOps,
        client_update: ClientUpdatePending,
    ) -> Self {
        Self {
            service,
            tool_ops,
            client_update,
        }
    }
}

impl CommandHandler for ToolUpdateHandler {
    type Command = ToolAgentUpdateMessage;
    type Guard = ToolOpGuard;

    const KIND: &'static str = "tool-update";
    const SEQUENCED: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.tool-update.v2", machine_id)
    }

    fn begin(&self, command: &Self::Command) -> Begin<ToolOpGuard> {
        reserve_tool(&self.tool_ops, &self.client_update, &command.tool_agent_id)
    }

    async fn run(
        &self,
        _machine_id: &str,
        _delivery: &DeliveryRef,
        command: Self::Command,
        op: ToolOpGuard,
    ) -> Outcome {
        self.service.process_update_locked(command, op).await.into()
    }
}

#[derive(Clone)]
pub struct ToolUninstallHandler {
    service: ToolUninstallService,
    tool_run_manager: ToolRunManager,
    tool_ops: ToolOps,
    installed_agent_publisher: InstalledAgentMessagePublisher,
}

impl ToolUninstallHandler {
    pub fn new(
        service: ToolUninstallService,
        tool_run_manager: ToolRunManager,
        tool_ops: ToolOps,
        installed_agent_publisher: InstalledAgentMessagePublisher,
    ) -> Self {
        Self {
            service,
            tool_run_manager,
            tool_ops,
            installed_agent_publisher,
        }
    }
}

impl CommandHandler for ToolUninstallHandler {
    type Command = ToolUninstallMessage;
    type Guard = ToolOpGuard;

    const KIND: &'static str = "tool-uninstall";

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.tool-uninstall.v2", machine_id)
    }

    fn begin(&self, command: &Self::Command) -> Begin<ToolOpGuard> {
        reserve_tool(
            &self.tool_ops,
            &self.tool_run_manager.client_update_pending(),
            &command.tool_agent_id,
        )
    }

    async fn run(
        &self,
        _machine_id: &str,
        _delivery: &DeliveryRef,
        command: Self::Command,
        op: ToolOpGuard,
    ) -> Outcome {
        self.service
            .uninstall_reserved(
                &command.tool_agent_id,
                op,
                &self.tool_run_manager,
                &self.installed_agent_publisher,
            )
            .await
            .into()
    }
}

#[derive(Clone)]
pub struct ClientUpdateHandler {
    service: OpenFrameClientUpdateService,
    tool_run_manager: ToolRunManager,
}

impl ClientUpdateHandler {
    pub fn new(service: OpenFrameClientUpdateService, tool_run_manager: ToolRunManager) -> Self {
        Self {
            service,
            tool_run_manager,
        }
    }
}

impl CommandHandler for ClientUpdateHandler {
    type Command = OpenFrameClientUpdateMessage;
    type Guard = UpdateGuard;

    const KIND: &'static str = "client-update";
    const SEQUENCED: bool = true;
    const RESTARTS_AGENT: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.client-update.v2", machine_id)
    }

    fn begin(&self, command: &Self::Command) -> Begin<UpdateGuard> {
        match self.service.reserve(command) {
            Ok(guard) => Begin::Accepted(guard),
            Err(e) => Begin::Busy(format!("{e:#}")),
        }
    }

    async fn run(
        &self,
        _machine_id: &str,
        _delivery: &DeliveryRef,
        command: Self::Command,
        guard: UpdateGuard,
    ) -> Outcome {
        match self.service.apply(command, guard).await {
            Ok(UpdateLaunch::Launched) => Outcome::Restarting,
            Ok(UpdateLaunch::Skipped) => Outcome::Done,
            Err(e) => {
                // nothing re-sends a failed command, so tool operations stop waiting behind it
                self.tool_run_manager.clear_client_update_pending();
                Outcome::Failed(format!("{e:#}"))
            }
        }
    }
}

#[derive(Clone)]
pub struct ClientUninstallHandler {
    deactivation_service: Arc<DeactivationService>,
    os_update_installs: WindowsInstallsView,
    windows_restart: WindowsRestart,
}

impl ClientUninstallHandler {
    pub fn new(
        deactivation_service: Arc<DeactivationService>,
        os_update_installs: WindowsInstallsView,
        windows_restart: WindowsRestart,
    ) -> Self {
        Self {
            deactivation_service,
            os_update_installs,
            windows_restart,
        }
    }
}

impl CommandHandler for ClientUninstallHandler {
    type Command = IgnoredAny;
    type Guard = ();

    const KIND: &'static str = "client-uninstall";
    const REMOVES_AGENT: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.client-uninstall.v2", machine_id)
    }

    fn begin(&self, _command: &Self::Command) -> Begin<()> {
        if self.os_update_installs.is_active() {
            return Begin::Busy(OS_UPDATE_INSTALLING.to_string());
        }
        if self.windows_restart.is_pending() {
            return Begin::Busy(WINDOWS_RESTARTING.to_string());
        }
        Begin::Accepted(())
    }

    async fn run(
        &self,
        _machine_id: &str,
        _delivery: &DeliveryRef,
        _command: Self::Command,
        _guard: (),
    ) -> Outcome {
        if !cfg!(any(target_os = "macos", target_os = "windows")) {
            return Outcome::Failed(
                "client self-uninstall is not supported on this platform".to_string(),
            );
        }
        Outcome::Done
    }

    async fn remove_agent(&self) {
        self.deactivation_service.request_uninstall().await;
    }
}

// busy from here on, so a client update arriving before the run already sees the tool taken
fn reserve_tool(
    tool_ops: &ToolOps,
    client_update: &ClientUpdatePending,
    tool_agent_id: &str,
) -> Begin<ToolOpGuard> {
    match client_update.reserve_tool(tool_ops, tool_agent_id) {
        Ok(op) => Begin::Accepted(op),
        Err(reason) => Begin::Busy(reason.to_string()),
    }
}

#[cfg(test)]
#[path = "handlers_tests.rs"]
mod tests;
