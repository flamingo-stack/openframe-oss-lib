use super::*;
use reqwest::StatusCode;
use tempfile::TempDir;

const MACHINE: &str = "machine-1";
const OTHER: &str = "machine-2";

struct Device {
    dir: TempDir,
    config: AgentConfigurationService,
}

impl Device {
    async fn registered() -> Self {
        let dir = tempfile::tempdir().unwrap();
        let config = AgentConfigurationService::new(directories(&dir)).unwrap();
        let device = Self { dir, config };
        device.register(MACHINE).await;
        device
    }

    async fn register(&self, machine_id: &str) {
        self.config
            .save_registration_data(machine_id.into(), "client".into(), "secret".into())
            .await
            .unwrap();
    }

    fn start(&self) -> OsUpdatePolicyService {
        self.start_with(DeactivationService::new(&directories(&self.dir)))
    }

    fn start_with(&self, deactivation: Arc<DeactivationService>) -> OsUpdatePolicyService {
        OsUpdatePolicyService::load(&directories(&self.dir), self.config.clone(), deactivation)
    }

    fn file(&self) -> PathBuf {
        directories(&self.dir)
            .secured_dir()
            .join("os_update_policy.json")
    }
}

fn directories(dir: &TempDir) -> DirectoryManager {
    DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().join("app"),
        dir.path().join("secured"),
    )
}

#[tokio::test]
async fn no_policy_updates_the_device_until_the_backend_says_it() {
    let device = Device::registered().await;

    assert!(!device.start().auto_update_by_policy());
}

#[tokio::test]
async fn what_the_backend_said_last_holds_at_once_and_over_a_restart() {
    let device = Device::registered().await;
    let policy = device.start();

    for by_policy in [true, false] {
        assert!(policy.apply(MACHINE, by_policy).unwrap());
        assert!(!policy.apply(MACHINE, by_policy).unwrap(), "said twice");
        assert_eq!(policy.auto_update_by_policy(), by_policy);
        assert_eq!(device.start().auto_update_by_policy(), by_policy);
    }
}

#[tokio::test]
async fn what_was_said_of_another_registration_does_not_count() {
    let device = Device::registered().await;
    let policy = device.start();
    policy.apply(MACHINE, true).unwrap();

    device.register(OTHER).await;

    assert!(!policy.auto_update_by_policy());
    assert!(policy.apply(OTHER, true).unwrap());
    assert!(policy.auto_update_by_policy());
}

#[tokio::test]
async fn a_damaged_file_reads_as_no_policy() {
    let device = Device::registered().await;
    std::fs::write(device.file(), b"{\"machineId\":").unwrap();

    assert!(!device.start().auto_update_by_policy());
}

#[tokio::test]
async fn a_suspended_agent_leaves_windows_its_updates_and_still_reports_the_policy() {
    let device = Device::registered().await;
    let deactivation = DeactivationService::new(&directories(&device.dir));
    let policy = device.start_with(deactivation.clone());
    assert!(!policy.takes_over());
    policy.apply(MACHINE, true).unwrap();
    assert!(policy.takes_over());

    for _ in 0..5 {
        deactivation.on_gateway_status(StatusCode::FORBIDDEN).await;
    }

    assert!(!policy.takes_over());
    assert!(policy.auto_update_by_policy());

    deactivation.on_gateway_status(StatusCode::OK).await;
    assert!(policy.takes_over());
}

#[tokio::test]
async fn a_configuration_that_cannot_be_read_does_not_end_the_policy() {
    let device = Device::registered().await;
    let policy = device.start();
    policy.apply(MACHINE, true).unwrap();
    let config = directories(&device.dir)
        .secured_dir()
        .join("agent_config.json");
    std::fs::write(&config, b"{").unwrap();

    assert!(device.config.get_machine_id().is_err());
    assert!(policy.auto_update_by_policy());
}
