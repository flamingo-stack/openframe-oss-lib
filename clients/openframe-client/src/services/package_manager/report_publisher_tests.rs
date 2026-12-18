use futures::StreamExt;
use serde_json::json;
use tempfile::TempDir;
use tokio::time::{timeout, Duration};

use super::*;
use crate::test_support::{connection_manager, directories, registered_agent, NatsServer};

const BOUND: Duration = Duration::from_secs(10);

#[test]
fn report_serialises_to_the_agreed_wire_shape() {
    let package_managers = BTreeMap::from([
        (ManagerId::Brew, ManagerState::Present),
        (ManagerId::Choco, ManagerState::Unsupported),
        (ManagerId::Winget, ManagerState::Missing),
    ]);

    let json = serde_json::to_string(&PackageManagerReport {
        package_managers,
        dependencies: vec![DependencyReport {
            manager: ManagerId::Winget,
            name: Dependency::WingetClientModule,
            state: ManagerState::Missing,
        }],
        chocolatey: None,
    })
    .unwrap();

    assert_eq!(
        json,
        r#"{"packageManagers":{"BREW":"PRESENT","CHOCO":"UNSUPPORTED","WINGET":"MISSING"},"dependencies":[{"manager":"WINGET","name":"WINGET_CLIENT_MODULE","state":"MISSING"}]}"#
    );
}

#[tokio::test]
async fn the_chocolatey_object_reaches_the_machine_subject() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let dir = TempDir::new().unwrap();
    let dm = directories(&dir);
    let config = registered_agent(&dm).await;
    let manager = connection_manager(server.url(), &dm, &config);
    let client = async_nats::connect(server.url()).await.unwrap();
    let mut reports = client
        .subscribe("machine.machine.package-managers")
        .await
        .unwrap();
    manager.use_client_for_tests(client);
    let publisher =
        PackageManagerReportPublisher::new(NatsMessagePublisher::new(manager), config, false);

    let cases = [
        (
            choco::tests::managed_report(),
            json!({
                "version": "2.7.4",
                "edition": "OPEN_SOURCE",
                "ours": false,
                "status": "MANAGED",
                "packages": [],
                "existingPackages": ["7zip", "GoogleChrome"],
            }),
        ),
        (
            choco::tests::weak_acl_report(),
            json!({
                "edition": "OPEN_SOURCE",
                "ours": false,
                "status": "ACTION_REQUIRED",
                "reason": "WEAK_ACL",
                "packages": [],
                "existingPackages": ["7zip", "GoogleChrome"],
            }),
        ),
    ];
    for (chocolatey, expected) in cases {
        publisher
            .send(
                "machine",
                PackageManagerReport {
                    package_managers: BTreeMap::from([(ManagerId::Choco, ManagerState::Present)]),
                    dependencies: Vec::new(),
                    chocolatey: Some(chocolatey),
                },
            )
            .await
            .unwrap();

        let report = timeout(BOUND, reports.next())
            .await
            .expect("a package-managers report on machine.machine.package-managers")
            .expect("the subscription stays open");
        let body: serde_json::Value = serde_json::from_slice(&report.payload).unwrap();
        assert_eq!(body["packageManagers"], json!({ "CHOCO": "PRESENT" }));
        assert_eq!(body["chocolatey"], expected);
    }
}

#[test]
fn the_subject_suffix_is_stable() {
    assert_eq!(PACKAGE_MANAGERS_SUBJECT, "package-managers");
}
