use super::choco::{self, ChocoReport};
use super::state::{state_of, ManagerState};
use super::{Dependency, ManagerId, Presence};
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use anyhow::Result;
use serde::Serialize;
use std::collections::BTreeMap;
use tracing::info;

const PACKAGE_MANAGERS_SUBJECT: &str = "package-managers";

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct PackageManagerReport {
    package_managers: BTreeMap<ManagerId, ManagerState>,
    dependencies: Vec<DependencyReport>,
    #[serde(skip_serializing_if = "Option::is_none")]
    chocolatey: Option<ChocoReport>,
}

#[derive(Debug, Serialize)]
struct DependencyReport {
    manager: ManagerId,
    name: Dependency,
    state: ManagerState,
}

#[derive(Clone)]
pub struct PackageManagerReportPublisher {
    nats_publisher: NatsMessagePublisher,
    config_service: AgentConfigurationService,
    report_dependencies: bool,
}

impl PackageManagerReportPublisher {
    pub fn new(
        nats_publisher: NatsMessagePublisher,
        config_service: AgentConfigurationService,
        report_dependencies: bool,
    ) -> Self {
        Self {
            nats_publisher,
            config_service,
            report_dependencies,
        }
    }

    pub async fn publish(&self) -> Result<()> {
        let machine_id = self.config_service.get_machine_id()?;

        let console_user_present = crate::executor::console_user_present().await;
        let mut package_managers = BTreeMap::new();

        for id in ManagerId::ALL {
            package_managers.insert(*id, state_of(*id, console_user_present).await);
        }

        let dependencies: Vec<DependencyReport> = Dependency::ALL
            .iter()
            .filter(|dependency| {
                self.report_dependencies
                    && package_managers.get(&dependency.manager()) == Some(&ManagerState::Present)
            })
            .map(|dependency| DependencyReport {
                manager: dependency.manager(),
                name: *dependency,
                state: match dependency.presence() {
                    Presence::Present => ManagerState::Present,
                    Presence::Absent => ManagerState::Missing,
                    Presence::Unknown => ManagerState::Unknown,
                },
            })
            .collect();

        let chocolatey = if super::chocolatey_enabled()
            && package_managers.get(&ManagerId::Choco) == Some(&ManagerState::Present)
        {
            choco::report().await
        } else {
            None
        };

        info!(
            report = ?package_managers,
            ?dependencies,
            ?chocolatey,
            console_user_present,
            "Reporting package manager state"
        );
        self.send(
            &machine_id,
            PackageManagerReport {
                package_managers,
                dependencies,
                chocolatey,
            },
        )
        .await
    }

    async fn send(&self, machine_id: &str, report: PackageManagerReport) -> Result<()> {
        let subject = format!("machine.{}.{}", machine_id, PACKAGE_MANAGERS_SUBJECT);
        self.nats_publisher.publish(&subject, report).await
    }
}

#[cfg(test)]
#[path = "report_publisher_tests.rs"]
mod tests;
