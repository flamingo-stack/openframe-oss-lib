use crate::services::os_updates::update::WindowsInstalls;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use futures::StreamExt;
use serde_json::json;
use tempfile::TempDir;
use tokio::sync::Notify;
use tokio::time::{timeout, Duration};

use super::{
    Begin, ClientUpdateHandler, CommandContext, CommandHandler, CommandListener,
    FeatureFlagsHandler, Outcome, PackageAdoptHandler, PackageUpdateHandler, RestartGate,
    ToolInstallationHandler, ToolUninstallHandler, ToolUpdateHandler,
};
use crate::clients::ToolApiClient;
use crate::config::update_config::DEV_CLIENT_VERSION;
use crate::models::{
    DeliveryRef, DeliveryResult, DeliveryResultMessage, FailReason, Feature, FeatureFlagsState,
    Installation, InstalledAsset, InstalledTool, OpenFrameClientUpdateMessage, PackageRef,
    PackageUpdateStatusMessage, ToolConnection, ToolRecordState, UpdateStatus,
};
use crate::platform::{DirectoryManager, DmgExtractor};
use crate::services::agent_work::{AgentWork, RestartSignals};
use crate::services::delivery_results::DeliveryResults;
use crate::services::execution_service::ExecutionService;
use crate::services::feature_flags_service::FeatureFlagsService;
use crate::services::installed_agent_message_publisher::InstalledAgentMessagePublisher;
use crate::services::last_known_good_service::LastKnownGoodService;
use crate::services::nats_connection_manager::NatsConnectionManager;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::openframe_client_info_service::OpenFrameClientInfoService;
use crate::services::openframe_client_update_service::OpenFrameClientUpdateService;
use crate::services::package_manager::adopt::PackageAdoptRunner;
use crate::services::package_manager::brew::BrewLock;
use crate::services::package_manager::package_update::{OrderStore, StatusReporter};
use crate::services::package_manager::{is_supported, ManagerId};
use crate::services::result_outbox_run_manager::ResultOutboxRunManager;
use crate::services::result_store::{LedgerState, ResultStore};
use crate::services::status_outbox::StatusOutbox;
use crate::services::tool_agent_update_service::ToolAgentUpdateService;
use crate::services::tool_run_manager::ToolRunManager;
use crate::services::update_cleanup_service::UpdateCleanupService;
use crate::services::update_handler_service::UpdateHandlerService;
use crate::services::update_state_service::UpdateStateService;
use crate::services::{
    AgentConfigurationService, GithubDownloadService, InitialConfigurationService,
    InstalledToolsService, ToolCommandParamsResolver, ToolConnectionMessagePublisher,
    ToolConnectionProcessingManager, ToolConnectionService, ToolInstallationService,
    ToolKillService, ToolOps, ToolUninstallService, ToolUrlParamsResolver,
};
use crate::test_support::{agent_bytes, connection_manager, release_archive, NatsServer};
use crate::utils::in_progress::InProgress;
use crate::utils::latch::Latch;
use openframe_common::protocol::InstalledAgentMessage;

const MACHINE: &str = "it-machine";
const BOUND: Duration = Duration::from_secs(10);
const QUIET: Duration = Duration::from_millis(500);
const REINSTALL_BOUND: Duration = Duration::from_secs(30);
const VERSION: &str = "1.5.1";

struct Agent {
    _server: NatsServer,
    dir: TempDir,
    directories: DirectoryManager,
    tester: async_nats::Client,
    results: async_nats::Subscriber,
    unclaimed: Vec<DeliveryResultMessage>,
    manager: NatsConnectionManager,
    config: AgentConfigurationService,
    tool_ops: ToolOps,
    tool_run_manager: ToolRunManager,
    publisher: NatsMessagePublisher,
    store: Arc<ResultStore>,
    flush: Arc<Notify>,
    flags_path: PathBuf,
    version: String,
}

impl Agent {
    async fn start() -> Option<(Self, RestartGate)> {
        Self::start_as(VERSION).await
    }

    async fn start_as(version: &str) -> Option<(Self, RestartGate)> {
        let server = NatsServer::start()?;
        let dir = tempfile::tempdir().unwrap();
        let directories = DirectoryManager::with_custom_dirs(
            dir.path().join("logs"),
            dir.path().join("app"),
            dir.path().join("secured"),
        );
        let config = AgentConfigurationService::new(directories.clone()).unwrap();
        config
            .save_registration_data(MACHINE.into(), "client".into(), "secret".into())
            .await
            .unwrap();
        let initial = InitialConfigurationService::new(directories.clone()).unwrap();
        let tool_ops = ToolOps::default();
        let tool_run_manager = ToolRunManager::new(
            InstalledToolsService::new(directories.clone()).unwrap(),
            ToolCommandParamsResolver::new(
                directories.clone(),
                initial.clone(),
                config.clone(),
                false,
            ),
            ToolKillService::new(),
            tool_ops.clone(),
        );
        let manager = connection_manager(server.url(), &directories, &config);
        manager.use_client_for_tests(async_nats::connect(server.url()).await.unwrap());

        let tester = async_nats::connect(server.url()).await.unwrap();
        async_nats::jetstream::new(tester.clone())
            .create_stream(async_nats::jetstream::stream::Config {
                name: "DELIVERY_RESULT".into(),
                subjects: vec!["machine.*.delivery.result".into()],
                ..Default::default()
            })
            .await
            .unwrap();
        let results = tester
            .subscribe(format!("machine.{MACHINE}.delivery.result"))
            .await
            .unwrap();
        tester.flush().await.unwrap();

        let publisher = NatsMessagePublisher::new(manager.clone());
        let store = Arc::new(ResultStore::open_or_degrade(
            directories.secured_dir().join("scheduled_outbox.redb"),
        ));
        let flush = Arc::new(Notify::new());
        ResultOutboxRunManager::new(store.clone(), Arc::new(publisher.clone()), flush.clone())
            .start();

        let mut agent = Self {
            _server: server,
            flags_path: directories.secured_dir().join("feature_flags.json"),
            version: version.to_string(),
            dir,
            directories,
            tester,
            results,
            unclaimed: Vec::new(),
            manager,
            config,
            tool_ops,
            tool_run_manager,
            publisher,
            store,
            flush,
        };
        let (gate, _service) = agent.launch().await;
        Some((agent, gate))
    }

    fn context(&self) -> (RestartGate, CommandContext) {
        let gate = RestartGate::new(
            AgentWork {
                busy_tools: ToolOps::default().busy_tools(),
                running_scripts: ExecutionService::new(&crate::models::FeatureFlags::default())
                    .running_scripts(),
                client_update: self.tool_run_manager.client_update_pending(),
                package_upgrades: InProgress::default().view(),
            },
            WindowsInstalls::default().view(),
            Latch::default(),
        );
        let context = CommandContext::new(
            self.manager.clone(),
            self.config.clone(),
            gate.clone(),
            DeliveryResults::new(
                self.publisher.clone(),
                self.store.clone(),
                self.flush.clone(),
            ),
            self.store.clone(),
            self.flush.clone(),
        );
        (gate, context)
    }

    async fn launch(&mut self) -> (RestartGate, Arc<FeatureFlagsService>) {
        let (gate, context) = self.context();
        let service = Arc::new(FeatureFlagsService::load(
            self.flags_path.clone(),
            self.version.clone(),
        ));
        CommandListener::new(FeatureFlagsHandler::new(service.clone()), context)
            .start()
            .await
            .unwrap();
        self.until_listening::<FeatureFlagsHandler>().await;
        (gate, service)
    }

    async fn launch_as(&mut self, version: &str) -> (RestartGate, Arc<FeatureFlagsService>) {
        self.version = version.to_string();
        self.launch().await
    }

    // The server handles one connection's messages in order, so the echo arrives first only when the
    // listener is subscribed. The probe has no delivery block: the listener drops it and stores nothing.
    async fn until_listening<H: CommandHandler>(&self) {
        let inbox = self.tester.new_inbox();
        let mut replies = self.tester.subscribe(inbox.clone()).await.unwrap();
        timeout(BOUND, async {
            loop {
                self.tester
                    .publish_with_reply(H::subject(MACHINE), inbox.clone(), "{}".into())
                    .await
                    .unwrap();
                self.tester
                    .publish(inbox.clone(), "echo".into())
                    .await
                    .unwrap();
                let first = replies.next().await.expect("probe subscription ended");
                if first.status != Some(async_nats::StatusCode::NO_RESPONDERS) {
                    return;
                }
                replies.next().await.expect("probe subscription ended");
                tokio::time::sleep(Duration::from_millis(20)).await;
            }
        })
        .await
        .unwrap_or_else(|_| panic!("the {} listener never subscribed", H::KIND));
    }

    async fn launch_fake(&mut self) -> FakeHandler {
        self.launch_command(FakeHandler::default()).await
    }

    async fn launch_command<H: CommandHandler>(&mut self, handler: H) -> H {
        self.launch_command_gated(handler).await.0
    }

    async fn launch_command_gated<H: CommandHandler>(&mut self, handler: H) -> (H, RestartGate) {
        let (gate, context) = self.context();
        CommandListener::new(handler.clone(), context)
            .start()
            .await
            .unwrap();
        self.until_listening::<H>().await;
        (handler, gate)
    }

    async fn send(&self, payload: serde_json::Value) {
        self.send_to(format!("machine.{MACHINE}.feature-flags"), payload)
            .await;
    }

    async fn send_fake(&self, payload: serde_json::Value) {
        self.send_to(FakeHandler::subject(MACHINE), payload).await;
    }

    async fn send_to(&self, subject: String, payload: serde_json::Value) {
        self.tester
            .publish(subject, serde_json::to_vec(&payload).unwrap().into())
            .await
            .unwrap();
        self.tester.flush().await.unwrap();
    }

    async fn next_result(&mut self, dispatch_id: &str) -> DeliveryResultMessage {
        if let Some(index) = self
            .unclaimed
            .iter()
            .position(|result| result.delivery.dispatch_id == dispatch_id)
        {
            return self.unclaimed.remove(index);
        }
        loop {
            let message = self
                .results
                .next()
                .await
                .expect("result subscription ended");
            let result: DeliveryResultMessage = serde_json::from_slice(&message.payload).unwrap();
            if result.delivery.dispatch_id == dispatch_id {
                return result;
            }
            self.unclaimed.push(result);
        }
    }

    async fn expect(
        &mut self,
        dispatch_id: &str,
        expected: DeliveryResult,
    ) -> DeliveryResultMessage {
        self.expect_within(BOUND, dispatch_id, expected).await
    }

    async fn expect_within(
        &mut self,
        bound: Duration,
        dispatch_id: &str,
        expected: DeliveryResult,
    ) -> DeliveryResultMessage {
        let result = timeout(bound, self.next_result(dispatch_id))
            .await
            .unwrap_or_else(|_| panic!("no {expected:?} for {dispatch_id}"));
        assert_eq!(result.result, expected, "{dispatch_id}: {result:?}");
        result
    }

    async fn expect_silence(&mut self, dispatch_id: &str) {
        let heard = timeout(QUIET, self.next_result(dispatch_id)).await;
        assert!(
            heard.is_err(),
            "unexpected result for {dispatch_id}: {heard:?}"
        );
    }

    async fn until_flushed(&self) {
        timeout(BOUND, async {
            while self.store.len().await.unwrap() > 0 {
                tokio::time::sleep(Duration::from_millis(20)).await;
            }
        })
        .await
        .expect("the outbox never drained");
    }

    fn installed_agent_publisher(&self) -> InstalledAgentMessagePublisher {
        InstalledAgentMessagePublisher::new(StatusOutbox::new(
            self.publisher.clone(),
            self.store.clone(),
            self.flush.clone(),
        ))
    }

    fn client_update_service(&self) -> OpenFrameClientUpdateService {
        let update_state = UpdateStateService::new(self.directories.clone()).unwrap();
        let client_info = OpenFrameClientInfoService::new(self.directories.clone()).unwrap();
        let last_known_good = LastKnownGoodService::new(self.directories.clone()).unwrap();
        let update_handler = UpdateHandlerService::new(
            update_state.clone(),
            client_info.clone(),
            UpdateCleanupService::for_binary(
                self.dir.path().join("openframe-client"),
                vec![self.dir.path().to_path_buf()],
            ),
            last_known_good.clone(),
            self.installed_agent_publisher(),
            self.config.clone(),
            self.store.clone(),
        );
        OpenFrameClientUpdateService::new(
            client_info,
            GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
            update_state,
            last_known_good,
            self.tool_run_manager.clone(),
            self.tool_ops.clone(),
            InProgress::default().view(),
            WindowsInstalls::default().view(),
            crate::services::agent_work::WindowsRestart::default(),
            update_handler,
        )
    }

    fn persisted(&self) -> FeatureFlagsState {
        serde_json::from_slice(&std::fs::read(&self.flags_path).unwrap()).unwrap()
    }

    fn tool_update_service(&self) -> ToolAgentUpdateService {
        let initial = InitialConfigurationService::new(self.directories.clone()).unwrap();
        ToolAgentUpdateService::new(
            GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
            InstalledToolsService::new(self.directories.clone()).unwrap(),
            ToolKillService::new(),
            self.tool_run_manager.clone(),
            self.directories.clone(),
            self.config.clone(),
            self.installed_agent_publisher(),
            ToolCommandParamsResolver::new(
                self.directories.clone(),
                initial,
                self.config.clone(),
                false,
            ),
        )
    }

    fn tool_installation_service(&self) -> ToolInstallationService {
        let initial = InitialConfigurationService::new(self.directories.clone()).unwrap();
        let resolver = ToolCommandParamsResolver::new(
            self.directories.clone(),
            initial.clone(),
            self.config.clone(),
            false,
        );
        let installed_tools = InstalledToolsService::new(self.directories.clone()).unwrap();
        let connections = ToolConnectionService::new(self.directories.clone()).unwrap();
        ToolInstallationService::new(
            GithubDownloadService::new(reqwest::Client::new(), DmgExtractor::new()),
            ToolApiClient::new(
                reqwest::Client::new(),
                "http://127.0.0.1:9".into(),
                self.config.clone(),
            ),
            resolver.clone(),
            ToolUrlParamsResolver::new(initial),
            installed_tools.clone(),
            self.directories.clone(),
            self.tool_run_manager.clone(),
            ToolConnectionProcessingManager::new(
                installed_tools,
                resolver,
                ToolConnectionMessagePublisher::new(self.publisher.clone()),
                self.config.clone(),
                connections.clone(),
                self.tool_ops.clone(),
            ),
            self.config.clone(),
            self.installed_agent_publisher(),
            connections,
        )
        .without_settle_for_tests()
    }

    fn tool_uninstall_handler(&self) -> ToolUninstallHandler {
        let initial = InitialConfigurationService::new(self.directories.clone()).unwrap();
        ToolUninstallHandler::new(
            ToolUninstallService::new(
                InstalledToolsService::new(self.directories.clone()).unwrap(),
                ToolCommandParamsResolver::new(
                    self.directories.clone(),
                    initial,
                    self.config.clone(),
                    false,
                ),
                ToolKillService::new(),
                self.directories.clone(),
                ToolConnectionService::new(self.directories.clone()).unwrap(),
            ),
            self.tool_run_manager.clone(),
            self.tool_ops.clone(),
            self.installed_agent_publisher(),
        )
    }

    async fn install_tool(&self, tool: InstalledTool) {
        let binary = self
            .directories
            .get_tool_executable_path(&tool.tool_agent_id, None);
        std::fs::create_dir_all(binary.parent().unwrap()).unwrap();
        std::fs::write(&binary, b"agent").unwrap();
        InstalledToolsService::new(self.directories.clone())
            .unwrap()
            .save(tool)
            .await
            .unwrap();
    }

    async fn installed_agents(&self) -> async_nats::Subscriber {
        async_nats::jetstream::new(self.tester.clone())
            .create_stream(async_nats::jetstream::stream::Config {
                name: "INSTALLED_AGENTS".into(),
                subjects: vec!["machine.*.installed-agent".into()],
                ..Default::default()
            })
            .await
            .unwrap();
        let reports = self
            .tester
            .subscribe(format!("machine.{MACHINE}.installed-agent"))
            .await
            .unwrap();
        self.tester.flush().await.unwrap();
        reports
    }
}

fn entry(value: bool, min_version: &str) -> serde_json::Value {
    json!({ "enabled": value, "minVersion": min_version })
}

async fn expect_no_restart(gate: &RestartGate) {
    let requested = timeout(QUIET, gate.requested()).await;
    assert!(requested.is_err(), "a restart was requested");
}

fn command(
    dispatch_id: &str,
    sequence: Option<i64>,
    flags: serde_json::Value,
) -> serde_json::Value {
    let mut delivery = json!({
        "type": "CLIENT_FEATURE_FLAGS",
        "targetId": "tenant",
        "dispatchId": dispatch_id,
    });
    if let Some(sequence) = sequence {
        delivery["sequence"] = json!(sequence);
    }
    json!({ "delivery": delivery, "flags": flags })
}

#[tokio::test]
async fn unchanged_flags_are_acked_done_and_persisted() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };

    agent
        .send(command(
            "d1",
            Some(1),
            json!({ "delivery-tool-installation": entry(false, "1.0.0") }),
        ))
        .await;

    agent.expect("d1", DeliveryResult::Acked).await;
    agent.expect("d1", DeliveryResult::Done).await;
    let persisted = agent.persisted();
    assert_eq!(persisted.sequence, 1);
    assert_eq!(persisted.awaiting_restart, None);
}

#[tokio::test]
async fn changed_flags_restart_and_the_next_process_reports_done() {
    let Some((mut agent, gate)) = Agent::start().await else {
        return;
    };

    agent
        .send(command(
            "d2",
            Some(2),
            json!({ "delivery-tool-installation": entry(true, "1.0.0") }),
        ))
        .await;

    agent.expect("d2", DeliveryResult::Acked).await;
    timeout(BOUND, gate.requested())
        .await
        .expect("restart was never requested");
    agent.expect_silence("d2").await;
    assert_eq!(
        agent
            .persisted()
            .awaiting_restart
            .map(|delivery| delivery.dispatch_id),
        Some("d2".to_string())
    );

    agent.launch().await;

    agent.expect("d2", DeliveryResult::Done).await;
    timeout(BOUND, async {
        while agent.persisted().awaiting_restart.is_some() {
            tokio::task::yield_now().await;
        }
    })
    .await
    .expect("the restart marker was never cleared");
}

#[tokio::test]
async fn commands_after_a_requested_restart_are_left_to_the_backend_retry() {
    let Some((mut agent, gate)) = Agent::start().await else {
        return;
    };
    agent
        .send(command(
            "d3",
            Some(3),
            json!({ "delivery-tool-installation": entry(true, "1.0.0") }),
        ))
        .await;
    timeout(BOUND, gate.requested())
        .await
        .expect("restart was never requested");

    agent
        .send(command(
            "d4",
            Some(4),
            json!({ "delivery-tool-installation": entry(false, "1.0.0") }),
        ))
        .await;

    agent.expect_silence("d4").await;
    assert_eq!(agent.persisted().sequence, 3);
}

#[tokio::test]
async fn stale_sequence_is_done_without_applying() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent.send(command("d5", Some(5), json!({}))).await;
    agent.expect("d5", DeliveryResult::Acked).await;
    agent.expect("d5", DeliveryResult::Done).await;

    agent
        .send(command(
            "d6",
            Some(4),
            json!({ "delivery-tool-installation": entry(false, "1.0.0") }),
        ))
        .await;

    agent.expect("d6", DeliveryResult::Acked).await;
    agent.expect("d6", DeliveryResult::Done).await;
    assert_eq!(agent.persisted().sequence, 5);
}

#[tokio::test]
async fn malformed_flags_fail_with_a_reason() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };

    for (dispatch_id, payload) in [
        ("d7", command("d7", Some(7), json!("not-a-map"))),
        ("d7-null", command("d7-null", Some(7), json!(null))),
        (
            "d7-missing",
            json!({ "delivery": { "type": "CLIENT_FEATURE_FLAGS", "targetId": "tenant", "dispatchId": "d7-missing", "sequence": 7 } }),
        ),
    ] {
        agent.send(payload).await;

        let failed = agent.expect(dispatch_id, DeliveryResult::Failed).await;
        assert!(
            failed.error.unwrap().contains("malformed payload"),
            "{dispatch_id}"
        );
    }
    assert!(!agent.flags_path.exists());
}

#[tokio::test]
async fn a_message_without_delivery_gets_no_answer() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };

    agent
        .send(json!({ "flags": { "delivery-tool-installation": entry(true, "1.0.0") } }))
        .await;
    agent
        .send(command(
            "d8",
            Some(8),
            json!({ "delivery-tool-installation": entry(false, "1.0.0") }),
        ))
        .await;

    let first = timeout(BOUND, async {
        let message = agent.results.next().await.unwrap();
        serde_json::from_slice::<DeliveryResultMessage>(&message.payload).unwrap()
    })
    .await
    .unwrap();
    assert_eq!(first.delivery.dispatch_id, "d8");
    assert_eq!(agent.persisted().sequence, 8);
}

#[tokio::test]
async fn flags_without_a_sequence_fail() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };

    agent
        .send(command(
            "d9",
            None,
            json!({ "delivery-tool-installation": entry(true, "1.0.0") }),
        ))
        .await;

    agent.expect("d9", DeliveryResult::Acked).await;
    let failed = agent.expect("d9", DeliveryResult::Failed).await;
    assert!(failed.error.unwrap().contains("sequence"));
}

#[tokio::test]
async fn a_flag_for_a_newer_client_is_stored_without_a_restart_and_turns_on_after_the_update() {
    let Some((mut agent, gate)) = Agent::start_as("1.5.9").await else {
        return;
    };

    agent
        .send(command(
            "d20",
            Some(20),
            json!({ "delivery-tool-installation": entry(true, "1.6.0") }),
        ))
        .await;

    agent.expect("d20", DeliveryResult::Acked).await;
    agent.expect("d20", DeliveryResult::Done).await;
    expect_no_restart(&gate).await;
    assert!(agent
        .persisted()
        .flags
        .contains_key("delivery-tool-installation"));

    let (_updated, service) = agent.launch_as("1.6.0").await;

    assert!(service
        .flags()
        .is_enabled(Feature::DeliveryToolInstallation));
    agent.expect_silence("d20").await;
}

#[tokio::test]
async fn a_rollback_below_the_min_version_runs_with_the_flag_off() {
    let Some((mut agent, gate)) = Agent::start().await else {
        return;
    };
    agent
        .send(command(
            "d21",
            Some(21),
            json!({ "delivery-tool-installation": entry(true, "1.5.0") }),
        ))
        .await;
    timeout(BOUND, gate.requested())
        .await
        .expect("restart was never requested");

    let (_rolled_back, service) = agent.launch_as("1.4.0").await;

    assert!(!service
        .flags()
        .is_enabled(Feature::DeliveryToolInstallation));
}

#[tokio::test]
async fn a_dev_build_applies_a_true_flag_whatever_its_min_version() {
    let Some((mut agent, gate)) = Agent::start_as(DEV_CLIENT_VERSION).await else {
        return;
    };

    agent
        .send(command(
            "d22",
            Some(22),
            json!({ "delivery-tool-installation": entry(true, "99.0.0") }),
        ))
        .await;

    agent.expect("d22", DeliveryResult::Acked).await;
    timeout(BOUND, gate.requested())
        .await
        .expect("restart was never requested");
}

#[tokio::test]
async fn invalid_flag_entries_are_done_without_a_restart() {
    let Some((mut agent, gate)) = Agent::start().await else {
        return;
    };

    agent
        .send(command(
            "d23",
            Some(23),
            json!({
                "delivery-tool-installation": true,
                "delivery-client-uninstall": { "enabled": true },
                "delivery-client-update": { "enabled": true, "minVersion": "latest" }
            }),
        ))
        .await;

    agent.expect("d23", DeliveryResult::Acked).await;
    agent.expect("d23", DeliveryResult::Done).await;
    expect_no_restart(&gate).await;
    assert!(agent.persisted().flags.is_empty());
}

#[derive(Clone, Default)]
struct FakeHandler {
    busy: Arc<AtomicBool>,
    floor: Arc<AtomicI64>,
    runs: Arc<Mutex<Vec<String>>>,
    release: Arc<Notify>,
}

#[derive(serde::Deserialize)]
struct FakeCommand {
    action: String,
}

impl FakeHandler {
    fn runs(&self) -> Vec<String> {
        self.runs.lock().unwrap().clone()
    }
}

impl CommandHandler for FakeHandler {
    type Command = FakeCommand;
    type Guard = ();

    const KIND: &'static str = "fake";
    const SEQUENCED: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{machine_id}.fake.v2")
    }

    fn begin(&self, _command: &FakeCommand) -> Begin<()> {
        if self.busy.load(Ordering::Acquire) {
            return Begin::Busy("busy".to_string());
        }
        Begin::Accepted(())
    }

    fn applied_sequence(&self, _machine_id: &str) -> i64 {
        self.floor.load(Ordering::Acquire)
    }

    async fn run(
        &self,
        _machine_id: &str,
        delivery: &DeliveryRef,
        command: FakeCommand,
        _guard: (),
    ) -> Outcome {
        self.runs.lock().unwrap().push(delivery.dispatch_id.clone());
        match command.action.as_str() {
            "fail" => Outcome::Failed("boom".to_string()),
            "hold" => {
                self.release.notified().await;
                Outcome::Done
            }
            _ => Outcome::Done,
        }
    }
}

fn fake(dispatch_id: &str, sequence: Option<i64>, action: &str) -> serde_json::Value {
    let mut delivery = json!({
        "type": "FAKE",
        "targetId": "target",
        "dispatchId": dispatch_id,
    });
    if let Some(sequence) = sequence {
        delivery["sequence"] = json!(sequence);
    }
    json!({ "delivery": delivery, "action": action })
}

#[tokio::test]
async fn a_busy_command_gets_no_ack_and_runs_on_the_backend_retry() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_fake().await;
    handler.busy.store(true, Ordering::Release);

    agent.send_fake(fake("f1", Some(1), "done")).await;
    agent.expect_silence("f1").await;

    handler.busy.store(false, Ordering::Release);
    agent.send_fake(fake("f1", Some(1), "done")).await;
    agent.expect("f1", DeliveryResult::Acked).await;
    agent.expect("f1", DeliveryResult::Done).await;
    assert_eq!(handler.runs(), vec!["f1"]);
}

#[tokio::test]
async fn a_repeated_dispatch_re_sends_the_result_without_running_again() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_fake().await;
    agent.send_fake(fake("f2", Some(2), "fail")).await;
    agent.expect("f2", DeliveryResult::Acked).await;
    agent.expect("f2", DeliveryResult::Failed).await;
    agent.until_flushed().await;

    agent.send_fake(fake("f2", Some(2), "fail")).await;

    let repeated = agent.expect("f2", DeliveryResult::Failed).await;
    assert_eq!(repeated.error.as_deref(), Some("boom"));
    assert_eq!(handler.runs(), vec!["f2"]);
}

#[tokio::test]
async fn a_repeat_queued_behind_its_own_run_gets_the_result_without_running_again() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_fake().await;
    agent.send_fake(fake("f3", Some(3), "hold")).await;
    agent.expect("f3", DeliveryResult::Acked).await;

    agent.send_fake(fake("f3", Some(3), "hold")).await;
    handler.release.notify_one();

    agent.expect("f3", DeliveryResult::Done).await;
    while let Ok(repeat) = timeout(QUIET, agent.next_result("f3")).await {
        assert_eq!(repeat.result, DeliveryResult::Done);
    }
    assert_eq!(handler.runs(), vec!["f3"]);
}

#[tokio::test]
async fn a_stale_sequence_is_acked_and_done_without_running() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_fake().await;
    agent.send_fake(fake("f4", Some(4), "done")).await;
    agent.expect("f4", DeliveryResult::Acked).await;
    agent.expect("f4", DeliveryResult::Done).await;

    for (dispatch_id, sequence) in [("f5", 4), ("f6", 3)] {
        agent
            .send_fake(fake(dispatch_id, Some(sequence), "fail"))
            .await;

        agent.expect(dispatch_id, DeliveryResult::Acked).await;
        agent.expect(dispatch_id, DeliveryResult::Done).await;
    }
    assert_eq!(handler.runs(), vec!["f4"]);
}

#[tokio::test]
async fn a_failed_run_does_not_move_the_applied_sequence() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_fake().await;
    agent.send_fake(fake("f7", Some(7), "fail")).await;
    agent.expect("f7", DeliveryResult::Acked).await;
    agent.expect("f7", DeliveryResult::Failed).await;

    agent.send_fake(fake("f8", Some(7), "done")).await;

    agent.expect("f8", DeliveryResult::Acked).await;
    agent.expect("f8", DeliveryResult::Done).await;
    assert_eq!(handler.runs(), vec!["f7", "f8"]);
}

#[tokio::test]
async fn a_sequence_at_or_below_the_handler_floor_is_done_without_running() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_fake().await;
    handler.floor.store(10, Ordering::Release);

    agent.send_fake(fake("f9", Some(10), "done")).await;
    agent.expect("f9", DeliveryResult::Acked).await;
    agent.expect("f9", DeliveryResult::Done).await;
    agent.send_fake(fake("f10", Some(11), "done")).await;
    agent.expect("f10", DeliveryResult::Acked).await;
    agent.expect("f10", DeliveryResult::Done).await;

    assert_eq!(handler.runs(), vec!["f10"]);
}

#[derive(Clone, Default)]
struct LeavingHandler {
    events: Arc<Mutex<Vec<String>>>,
}

impl LeavingHandler {
    fn events_of(&self, dispatch_id: &str) -> Vec<String> {
        self.events
            .lock()
            .unwrap()
            .iter()
            .filter(|event| event.ends_with(&format!(":{dispatch_id}")))
            .cloned()
            .collect()
    }
}

impl CommandHandler for LeavingHandler {
    type Command = FakeCommand;
    type Guard = ();

    const KIND: &'static str = "leaving";
    const REMOVES_AGENT: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{machine_id}.leaving.v2")
    }

    fn begin(&self, _command: &FakeCommand) -> Begin<()> {
        Begin::Accepted(())
    }

    async fn run(
        &self,
        _machine_id: &str,
        delivery: &DeliveryRef,
        command: FakeCommand,
        _guard: (),
    ) -> Outcome {
        self.events
            .lock()
            .unwrap()
            .push(format!("run:{}", delivery.dispatch_id));
        match command.action.as_str() {
            "fail" => Outcome::Failed("unsupported".to_string()),
            _ => Outcome::Done,
        }
    }

    async fn remove_agent(&self) {
        let mut events = self.events.lock().unwrap();
        let last = events.last().cloned().unwrap_or_default();
        events.push(last.replacen("run:", "removed:", 1));
    }
}

#[tokio::test]
async fn the_agent_is_removed_only_after_done_is_published() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = agent.launch_command(LeavingHandler::default()).await;
    let subject = LeavingHandler::subject(MACHINE);

    agent
        .send_to(subject.clone(), fake("u1", None, "done"))
        .await;
    agent.expect("u1", DeliveryResult::Acked).await;
    agent.expect("u1", DeliveryResult::Done).await;
    timeout(BOUND, async {
        while handler.events_of("u1") != ["run:u1", "removed:u1"] {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("the agent was never removed");

    agent.send_to(subject, fake("u2", None, "fail")).await;
    agent.expect("u2", DeliveryResult::Acked).await;
    agent.expect("u2", DeliveryResult::Failed).await;
    agent.expect_silence("u2").await;
    assert_eq!(handler.events_of("u2"), ["run:u2"]);
}

#[tokio::test]
async fn a_command_cut_short_by_the_last_stop_is_failed_before_a_listener_subscribes() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let subject = format!("machine.{MACHINE}.delivery.result");
    let cut = DeliveryRef {
        delivery_type: "FAKE".to_string(),
        target_id: "target".to_string(),
        dispatch_id: "cut".to_string(),
        sequence: None,
    };
    agent
        .store
        .delivery_accept(subject, cut, LedgerState::InFlight)
        .await
        .unwrap();

    let handler = agent.launch_fake().await;

    let failed = agent.expect("cut", DeliveryResult::Failed).await;
    assert_eq!(
        failed.error.as_deref(),
        Some("interrupted by agent restart")
    );
    assert_eq!(
        agent.store.delivery_state("cut".to_string()).await.unwrap(),
        Some(LedgerState::Settled(failed))
    );
    assert!(handler.runs().is_empty());
}

fn client_update(dispatch_id: &str, version: &str) -> serde_json::Value {
    json!({
        "delivery": {
            "type": "CLIENT_UPDATE",
            "targetId": "openframe-client",
            "dispatchId": dispatch_id,
            "sequence": 1,
        },
        "version": version,
        "downloadConfigurations": [],
    })
}

#[tokio::test]
async fn a_failed_client_update_is_reported_and_stops_holding_tool_operations() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let handler = ClientUpdateHandler::new(
        agent.client_update_service(),
        agent.tool_run_manager.clone(),
    );
    agent.launch_command(handler).await;

    agent
        .send_to(
            ClientUpdateHandler::subject(MACHINE),
            client_update("u1", "latest"),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(
        failed.error.as_deref().unwrap().contains("Invalid version"),
        "{failed:?}"
    );
    assert!(!agent.tool_run_manager.is_client_update_pending());
}

#[tokio::test]
async fn a_client_update_waits_for_a_busy_tool_or_a_running_update_without_an_ack() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let service = agent.client_update_service();
    agent
        .launch_command(ClientUpdateHandler::new(
            service.clone(),
            agent.tool_run_manager.clone(),
        ))
        .await;

    let busy = agent
        .tool_ops
        .try_lock("mesh")
        .expect("free tool")
        .mark_busy();
    agent
        .send_to(
            ClientUpdateHandler::subject(MACHINE),
            client_update("u1", "9.9.9"),
        )
        .await;
    agent.expect_silence("u1").await;
    assert!(agent.tool_run_manager.is_client_update_pending());
    drop(busy);

    let running: OpenFrameClientUpdateMessage =
        serde_json::from_value(client_update("running", "9.9.8")).unwrap();
    let _running = service.reserve(&running).unwrap();
    // as after an early updater exit, which clears pending while its watcher still holds the slot
    agent.tool_run_manager.clear_client_update_pending();
    agent
        .send_to(
            ClientUpdateHandler::subject(MACHINE),
            client_update("u2", "9.9.9"),
        )
        .await;
    agent.expect_silence("u2").await;
    assert!(!agent.tool_run_manager.is_client_update_pending());
}

/// A package-update listener on the agent, with the backend's status stream subscribed first.
async fn launch_package_update(agent: &mut Agent) -> (Arc<OrderStore>, async_nats::Subscriber) {
    async_nats::jetstream::new(agent.tester.clone())
        .create_stream(async_nats::jetstream::stream::Config {
            name: "PACKAGE_UPDATE_STATUS".into(),
            subjects: vec!["machine.*.package-update.status".into()],
            ..Default::default()
        })
        .await
        .unwrap();
    let statuses = agent
        .tester
        .subscribe(format!("machine.{MACHINE}.package-update.status"))
        .await
        .unwrap();
    agent.tester.flush().await.unwrap();
    let orders = Arc::new(OrderStore::load(
        agent.directories.secured_dir().join("package_updates.json"),
    ));
    let status = StatusReporter::new(
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
    );
    let results = DeliveryResults::new(
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
    );
    agent
        .launch_command(PackageUpdateHandler::new(orders.clone(), status, results))
        .await;
    (orders, statuses)
}

fn package_order(
    dispatch_id: &str,
    request_id: &str,
    package: serde_json::Value,
) -> serde_json::Value {
    json!({
        "delivery": {
            "type": "PACKAGE_UPDATE",
            "targetId": "target",
            "dispatchId": dispatch_id,
            "sequence": 1,
        },
        "requestId": request_id,
        "source": {"kind": "MANUAL", "origin": "ADMIN"},
        "package": package,
        "mode": "WAIT",
    })
}

#[tokio::test]
async fn a_package_update_order_is_acked_stored_and_answered_only_when_it_ends() {
    let package = if cfg!(windows) {
        json!({"manager": "WINGET", "id": "Vendor.App"})
    } else {
        json!({"manager": "BREW", "kind": "CASK", "name": "vendor-app"})
    };
    let parsed: PackageRef = serde_json::from_value(package.clone()).unwrap();
    if !is_supported(ManagerId::of(&parsed)) {
        return;
    }
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let (orders, _statuses) = launch_package_update(&mut agent).await;
    let subject = format!("machine.{MACHINE}.package-update");

    agent
        .send_to(
            subject.clone(),
            package_order("p1", "req-1", package.clone()),
        )
        .await;

    let acked = agent.expect("p1", DeliveryResult::Acked).await;
    agent.expect_silence("p1").await;
    assert_eq!(
        agent.store.delivery_state("p1".to_string()).await.unwrap(),
        Some(LedgerState::Deferred)
    );
    let stored = OrderStore::load(agent.directories.secured_dir().join("package_updates.json"));
    let order = stored.get("req-1").unwrap();
    assert_eq!(order.package, parsed);
    assert_eq!(order.deliveries, vec![acked.delivery]);

    agent
        .send_to(subject, package_order("p1", "req-1", package))
        .await;
    agent.expect("p1", DeliveryResult::Acked).await;
    agent.expect_silence("p1").await;
    assert_eq!(orders.get("req-1").unwrap().deliveries.len(), 1);

    let handler = agent.launch_fake().await;
    agent.send_fake(fake("other", Some(1), "done")).await;
    agent.expect("other", DeliveryResult::Acked).await;
    agent.expect("other", DeliveryResult::Done).await;
    assert_eq!(handler.runs(), ["other"]);
    agent.expect_silence("p1").await;
    assert_eq!(
        agent.store.delivery_state("p1".to_string()).await.unwrap(),
        Some(LedgerState::Deferred),
        "the next listener's restart recovery leaves it waiting"
    );
}

#[tokio::test]
async fn an_unsupported_package_update_is_refused_on_the_status_stream() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let (orders, mut statuses) = launch_package_update(&mut agent).await;

    agent
        .send_to(
            format!("machine.{MACHINE}.package-update"),
            package_order("p2", "req-2", json!({"manager": "CHOCO", "id": "git"})),
        )
        .await;

    agent.expect("p2", DeliveryResult::Acked).await;
    agent.expect("p2", DeliveryResult::Done).await;
    let message = timeout(BOUND, statuses.next())
        .await
        .expect("no event on the status stream")
        .expect("status subscription ended");
    let event: PackageUpdateStatusMessage = serde_json::from_slice(&message.payload).unwrap();
    assert_eq!(event.request_id, "req-2");
    assert_eq!(event.machine_id, MACHINE);
    assert_eq!(event.state, UpdateStatus::Failed);
    assert_eq!(
        event.failed.map(|failed| failed.reason),
        Some(FailReason::NotSupported)
    );
    assert!(orders.get("req-2").is_none());
}

#[tokio::test]
async fn a_waiting_package_order_holds_neither_a_restart_nor_the_next_order() {
    let package = if cfg!(windows) {
        json!({"manager": "WINGET", "id": "Vendor.App"})
    } else {
        json!({"manager": "BREW", "kind": "CASK", "name": "vendor-app"})
    };
    let parsed: PackageRef = serde_json::from_value(package.clone()).unwrap();
    if !is_supported(ManagerId::of(&parsed)) {
        return;
    }
    let Some((mut agent, _flags_gate)) = Agent::start().await else {
        return;
    };
    let orders = Arc::new(OrderStore::load(
        agent.directories.secured_dir().join("package_updates.json"),
    ));
    let status = StatusReporter::new(
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
    );
    let results = DeliveryResults::new(
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
    );
    let (_, gate) = agent
        .launch_command_gated(PackageUpdateHandler::new(orders.clone(), status, results))
        .await;
    let subject = format!("machine.{MACHINE}.package-update");

    for (i, name) in ["one", "two", "three"].iter().enumerate() {
        let mut other = package.clone();
        if cfg!(windows) {
            other["id"] = json!(format!("Vendor.{name}"));
        } else {
            other["name"] = json!(format!("vendor-{name}"));
        }
        let dispatch = format!("p-{name}");
        agent
            .send_to(
                subject.clone(),
                package_order(&dispatch, &format!("req-{i}"), other),
            )
            .await;
        agent.expect(&dispatch, DeliveryResult::Acked).await;
    }
    assert_eq!(orders.pending(MACHINE).len(), 3);

    timeout(Duration::from_secs(5), gate.drain_and_request())
        .await
        .expect("a waiting package order held the restart");
    for name in ["one", "two", "three"] {
        agent.expect_silence(&format!("p-{name}")).await;
        assert_eq!(
            agent
                .store
                .delivery_state(format!("p-{name}"))
                .await
                .unwrap(),
            Some(LedgerState::Deferred)
        );
    }
}

/// A package-adopt listener with its worker running, and the backend's status stream subscribed first.
async fn launch_package_adopt(agent: &mut Agent) -> async_nats::Subscriber {
    async_nats::jetstream::new(agent.tester.clone())
        .create_stream(async_nats::jetstream::stream::Config {
            name: "PACKAGE_ADOPT_STATUS".into(),
            subjects: vec!["machine.*.package-adopt.status".into()],
            ..Default::default()
        })
        .await
        .unwrap();
    let statuses = agent
        .tester
        .subscribe(format!("machine.{MACHINE}.package-adopt.status"))
        .await
        .unwrap();
    agent.tester.flush().await.unwrap();
    let runner = Arc::new(PackageAdoptRunner::new(
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
        RestartSignals {
            client_update: agent.tool_run_manager.client_update_pending(),
            agent_restart: Latch::default().view(),
            windows_restart: crate::services::agent_work::WindowsRestart::default(),
            uninstall: crate::utils::latch::Latch::default().view(),
        },
        InProgress::default(),
        BrewLock::default(),
    ));
    runner.start();
    agent.launch_command(PackageAdoptHandler::new(runner)).await;
    statuses
}

fn adopt_order(dispatch_id: &str, request_id: &str) -> serde_json::Value {
    json!({
        "delivery": {
            "type": "PACKAGE_ADOPT",
            "targetId": request_id,
            "dispatchId": dispatch_id,
            "sequence": 1,
        },
        "requestId": request_id,
        "package": {"manager": "BREW", "kind": "FORMULA", "name": "wget"},
        "bundleId": "org.gnu.wget",
    })
}

#[tokio::test]
async fn an_adopt_order_is_acked_then_answered_with_its_status_only() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let mut statuses = launch_package_adopt(&mut agent).await;
    let subject = format!("machine.{MACHINE}.package-adopt");

    agent
        .send_to(subject.clone(), adopt_order("a1", "req-1"))
        .await;

    agent.expect("a1", DeliveryResult::Acked).await;
    let message = timeout(BOUND, statuses.next())
        .await
        .expect("no event on the adopt status stream")
        .expect("status subscription ended");
    let status: serde_json::Value = serde_json::from_slice(&message.payload).unwrap();
    assert_eq!(status["requestId"], "req-1");
    assert_eq!(status["machineId"], MACHINE);
    assert_eq!(status["state"], "FAILED");
    assert_eq!(status["reason"], "NOT_SUPPORTED");
    agent.until_flushed().await;
    agent.expect_silence("a1").await;
    assert!(
        matches!(
            agent.store.delivery_state("a1".to_string()).await.unwrap(),
            Some(LedgerState::Settled(ref kept)) if kept.result == DeliveryResult::Done
        ),
        "the handled order is kept for repeats"
    );

    agent.send_to(subject, adopt_order("a1", "req-1")).await;
    agent.expect("a1", DeliveryResult::Done).await;
    let again = timeout(QUIET, statuses.next()).await;
    assert!(again.is_err(), "a repeated dispatch ran again: {again:?}");
}

#[tokio::test]
async fn an_adopt_order_lost_to_the_last_stop_is_failed_before_the_listener_subscribes() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let lost = DeliveryRef {
        delivery_type: "PACKAGE_ADOPT".to_string(),
        target_id: "req-9".to_string(),
        dispatch_id: "lost".to_string(),
        sequence: Some(1),
    };
    agent
        .store
        .delivery_accept(
            format!("machine.{MACHINE}.delivery.result"),
            lost,
            LedgerState::Deferred,
        )
        .await
        .unwrap();

    let _statuses = launch_package_adopt(&mut agent).await;

    let failed = agent.expect("lost", DeliveryResult::Failed).await;
    assert_eq!(
        failed.error.as_deref(),
        Some("the agent lost the work it took on")
    );
}

fn installed_tool(
    tool_agent_id: &str,
    version: &str,
    state: ToolRecordState,
    assets: Vec<InstalledAsset>,
) -> InstalledTool {
    InstalledTool {
        tool_agent_id: tool_agent_id.into(),
        version: version.into(),
        assets,
        state,
        ..Default::default()
    }
}

fn tool_update(
    dispatch_id: &str,
    sequence: i64,
    tool_agent_id: &str,
    version: &str,
) -> serde_json::Value {
    json!({
        "delivery": {
            "type": "TOOL_UPDATE",
            "targetId": tool_agent_id,
            "dispatchId": dispatch_id,
            "sequence": sequence,
        },
        "toolAgentId": tool_agent_id,
        "version": version,
        "downloadConfigurations": [],
        "assets": null,
    })
}

async fn next_report(reports: &mut async_nats::Subscriber) -> (String, String) {
    let message = timeout(BOUND, reports.next())
        .await
        .expect("no installed-agent report")
        .expect("installed-agent subscription ended");
    let report: InstalledAgentMessage = serde_json::from_slice(&message.payload).unwrap();
    (report.agent_type, report.version)
}

#[tokio::test]
async fn every_installed_tool_and_asset_version_is_published() {
    let Some((agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            "fleetmdm-agent",
            "0.4.18",
            ToolRecordState::Installed,
            vec![InstalledAsset {
                id: "osqueryd".into(),
                version: "0.0.11".into(),
                executable: true,
            }],
        ))
        .await;
    agent
        .install_tool(installed_tool(
            "meshcentral-agent",
            "0.0.32",
            ToolRecordState::Installing,
            Vec::new(),
        ))
        .await;
    let mut reports = agent.installed_agents().await;

    agent
        .tool_update_service()
        .publish_installed_versions()
        .await;

    let mut heard = vec![
        next_report(&mut reports).await,
        next_report(&mut reports).await,
    ];
    heard.sort();
    assert_eq!(
        heard,
        [
            ("fleetmdm-agent".to_string(), "0.4.18".to_string()),
            ("osqueryd".to_string(), "0.0.11".to_string()),
        ]
    );
    let more = timeout(QUIET, reports.next()).await;
    assert!(
        more.is_err(),
        "a tool still being installed was reported: {more:?}"
    );
}

#[tokio::test]
async fn an_update_to_the_installed_version_reports_it_again() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            "openframe-chat",
            "1.6.10",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let mut reports = agent.installed_agents().await;
    let handler = ToolUpdateHandler::new(
        agent.tool_update_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;

    agent
        .send_to(
            ToolUpdateHandler::subject(MACHINE),
            tool_update("t1", 1, "openframe-chat", "1.6.10"),
        )
        .await;

    agent.expect("t1", DeliveryResult::Acked).await;
    agent.expect("t1", DeliveryResult::Done).await;
    assert_eq!(
        next_report(&mut reports).await,
        ("openframe-chat".to_string(), "1.6.10".to_string())
    );
}

#[cfg(target_os = "windows")]
#[tokio::test]
async fn an_update_whose_old_binary_is_only_held_open_is_done_and_records_the_new_version() {
    use std::io::Write;
    use std::os::windows::fs::OpenOptionsExt;

    const TOOL: &str = "it-locked-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "0.4.16",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let binary = agent.directories.get_tool_executable_path(TOOL, None);
    let aside = crate::platform::binary_writer::aside_path(&binary);
    std::fs::write(&aside, b"agent").unwrap();
    let _held = std::fs::OpenOptions::new()
        .read(true)
        .share_mode(0)
        .open(&aside)
        .unwrap();

    let new_agent = vec![7u8; 200 * 1024];
    let mut archive = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
    archive
        .start_file(
            "agent.exe",
            zip::write::SimpleFileOptions::default()
                .compression_method(zip::CompressionMethod::Stored),
        )
        .unwrap();
    archive.write_all(&new_agent).unwrap();
    let release =
        crate::test_support::mock_server_with_body(&[200], archive.finish().unwrap().into_inner())
            .await;

    let handler = ToolUpdateHandler::new(
        agent.tool_update_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    let mut update = tool_update("t1", 1, TOOL, "0.4.18");
    update["downloadConfigurations"] = json!([{
        "os": "windows",
        "fileName": "agent.zip",
        "agentFileName": "agent.exe",
        "link": format!("{}/agent.zip", release.url),
        "installationType": "STANDARD",
    }]);
    agent
        .send_to(ToolUpdateHandler::subject(MACHINE), update)
        .await;

    agent.expect("t1", DeliveryResult::Acked).await;
    agent.expect("t1", DeliveryResult::Done).await;
    assert_eq!(std::fs::read(&binary).unwrap(), new_agent);
    assert!(aside.exists());
    let recorded = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap()
        .expect("record kept");
    assert_eq!(recorded.version, "0.4.18");
}

#[cfg(target_os = "windows")]
#[tokio::test]
async fn a_service_update_whose_old_binary_is_only_held_open_goes_on_to_start_the_service() {
    use std::os::windows::fs::OpenOptionsExt;

    const TOOL: &str = "it-locked-service";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(InstalledTool {
            installation: Installation::Service {
                service_name: "it-no-such-service".into(),
                executable_path: None,
            },
            ..installed_tool(TOOL, "1.0.0", ToolRecordState::Installed, Vec::new())
        })
        .await;
    let binary = agent.directories.get_tool_executable_path(TOOL, None);
    let aside = crate::platform::binary_writer::aside_path(&binary);
    std::fs::write(&aside, b"agent").unwrap();
    let _held = std::fs::OpenOptions::new()
        .read(true)
        .share_mode(0)
        .open(&aside)
        .unwrap();
    let new_agent = agent_bytes();
    let (file_name, archive) = release_archive(&[(agent_file_name(), &new_agent)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_tool_update(
            TOOL,
            json!({
                "os": CURRENT_OS,
                "fileName": file_name,
                "agentFileName": agent_file_name(),
                "link": format!("{}/{file_name}", release.url),
                "installationType": "SERVICE",
                "serviceName": "it-no-such-service",
            }),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(
        failed
            .error
            .as_deref()
            .unwrap()
            .contains("Failed to start service: it-no-such-service"),
        "{failed:?}"
    );
    assert_eq!(agent.recorded_version(TOOL).await, "1.0.0");
}

/// Keeps a process running from `path`, starting it again whenever it exits, until dropped.
#[cfg(target_os = "windows")]
struct Respawning {
    stop: Arc<AtomicBool>,
    thread: Option<std::thread::JoinHandle<()>>,
}

#[cfg(target_os = "windows")]
impl Respawning {
    fn from(path: &std::path::Path) -> Self {
        let stop = Arc::new(AtomicBool::new(false));
        let (path, stopped) = (path.to_path_buf(), stop.clone());
        let thread = std::thread::spawn(move || {
            while !stopped.load(Ordering::SeqCst) {
                let mut child = std::process::Command::new(&path)
                    .args(["-n", "60", "127.0.0.1"])
                    .stdout(std::process::Stdio::null())
                    .spawn()
                    .unwrap();
                while child.try_wait().unwrap().is_none() {
                    if stopped.load(Ordering::SeqCst) {
                        let _ = child.kill();
                        let _ = child.wait();
                        return;
                    }
                    std::thread::sleep(Duration::from_millis(20));
                }
            }
        });
        Self {
            stop,
            thread: Some(thread),
        }
    }
}

#[cfg(target_os = "windows")]
impl Drop for Respawning {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::SeqCst);
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

#[cfg(target_os = "windows")]
#[tokio::test]
async fn an_update_whose_old_binary_still_runs_fails_and_keeps_the_old_version() {
    use std::os::windows::fs::OpenOptionsExt;

    const TOOL: &str = "it-old-still-running";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let binary = agent.directories.get_tool_executable_path(TOOL, None);
    let aside = crate::platform::binary_writer::aside_path(&binary);
    std::fs::copy(r"C:\Windows\System32\PING.EXE", &aside).unwrap();
    let _undeletable = std::fs::OpenOptions::new()
        .read(true)
        .share_mode(1)
        .open(&aside)
        .unwrap();
    let _old = Respawning::from(&aside);
    let new_agent = agent_bytes();
    let (file_name, archive) = release_archive(&[(agent_file_name(), &new_agent)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_tool_update(
            TOOL,
            json!({
                "os": CURRENT_OS,
                "fileName": file_name,
                "agentFileName": agent_file_name(),
                "link": format!("{}/{file_name}", release.url),
                "installationType": "STANDARD",
            }),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(
        failed
            .error
            .as_deref()
            .unwrap()
            .contains("A pre-update process still runs from the old copy"),
        "{failed:?}"
    );
    assert_eq!(std::fs::read(&binary).unwrap(), new_agent);
    assert_eq!(agent.recorded_version(TOOL).await, "1.0.0");
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
async fn an_install_of_a_present_tool_rewrites_its_command_asset(asset_left_empty: bool) {
    const TOOL: &str = "it-asset-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let run_args = vec![
        "--helper".to_string(),
        "${client.assetPath.helper}".to_string(),
    ];
    agent
        .install_tool(InstalledTool {
            run_command_args: run_args.clone(),
            ..installed_tool(TOOL, "1.0.0", ToolRecordState::Installed, Vec::new())
        })
        .await;
    let asset = agent.directories.get_asset_path(TOOL, "helper", true);
    if asset_left_empty {
        std::fs::write(&asset, b"").unwrap();
    }

    let helper = vec![9u8; 150 * 1024];
    let (file_name, archive) = release_archive(&[("agent", &agent_bytes()), ("helper", &helper)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let link = format!("{}/{}", release.url, file_name);
    let tool_config = |os: &str| json!({"os": os, "fileName": file_name, "agentFileName": "agent", "link": link, "installationType": "STANDARD"});
    let asset_config = |os: &str| json!({"os": os, "fileName": file_name, "assetFileName": "helper", "link": link});

    let _reports = agent.installed_agents().await;
    let handler = ToolInstallationHandler::new(
        agent.tool_installation_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    agent
        .send_to(
            ToolInstallationHandler::subject(MACHINE),
            json!({
                "delivery": {"type": "TOOL_INSTALLATION", "targetId": TOOL, "dispatchId": "i1", "sequence": 1},
                "toolAgentId": TOOL,
                "toolId": "it-asset-tool-server",
                "toolType": "",
                "version": "1.0.0",
                "reinstall": false,
                "downloadConfigurations": [tool_config("windows"), tool_config("macos")],
                "runCommandArgs": run_args,
                "assets": [{
                    "id": "helper",
                    "source": "GITHUB",
                    "executable": true,
                    "version": "1.0.0",
                    "localFilenameConfiguration": [{"os": "windows", "filename": "helper"}, {"os": "macos", "filename": "helper"}],
                    "downloadConfigurations": [asset_config("windows"), asset_config("macos")],
                }],
            }),
        )
        .await;

    agent.expect("i1", DeliveryResult::Acked).await;
    agent.expect("i1", DeliveryResult::Done).await;
    assert_eq!(std::fs::read(&asset).unwrap(), helper);
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn an_install_of_a_present_tool_downloads_its_missing_command_asset() {
    an_install_of_a_present_tool_rewrites_its_command_asset(false).await;
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn an_install_of_a_present_tool_rewrites_its_empty_command_asset() {
    an_install_of_a_present_tool_rewrites_its_command_asset(true).await;
}

fn below_any_os(link: &str) -> serde_json::Value {
    json!([{
        "os": std::env::consts::OS,
        "fileName": "agent.zip",
        "agentFileName": "agent",
        "link": link,
        "installationType": "STANDARD",
        "minOsVersion": "999.0",
    }])
}

fn assert_not_supported(result: &DeliveryResultMessage) {
    let error = result.error.as_deref().unwrap_or_default();
    assert!(
        error.starts_with("NOT_SUPPORTED: needs ")
            && error.contains(" 999.0 or later, this device runs "),
        "{result:?}"
    );
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn a_reinstall_whose_download_fails_keeps_the_old_agent() {
    const TOOL: &str = "it-download-fails-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let binary = agent.directories.get_tool_executable_path(TOOL, None);
    std::fs::write(&binary, b"old agent").unwrap();
    let release = crate::test_support::mock_server(&[404]).await;
    let config = json!({"os": std::env::consts::OS, "fileName": "agent.zip", "agentFileName": "agent", "link": format!("{}/agent.zip", release.url), "installationType": "STANDARD"});

    let handler = ToolInstallationHandler::new(
        agent.tool_installation_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    agent
        .send_to(
            ToolInstallationHandler::subject(MACHINE),
            json!({
                "delivery": {"type": "TOOL_INSTALLATION", "targetId": TOOL, "dispatchId": "i1", "sequence": 1},
                "toolAgentId": TOOL,
                "toolId": "it-download-fails-tool-server",
                "toolType": "",
                "version": "2.0.0",
                "reinstall": true,
                "downloadConfigurations": [config],
                "runCommandArgs": [],
            }),
        )
        .await;

    agent.expect("i1", DeliveryResult::Acked).await;
    agent.expect("i1", DeliveryResult::Failed).await;
    assert_eq!(release.requests().len(), 1, "one download attempt");
    assert_eq!(std::fs::read(&binary).unwrap(), b"old agent");
    let recorded = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap()
        .expect("record kept");
    assert_eq!(recorded.version, "1.0.0");
    assert_eq!(recorded.state, ToolRecordState::Installed);
    assert!(recorded.pending_install.is_none(), "nothing left to replay");
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn a_reinstall_that_fails_after_the_uninstall_keeps_its_install_for_a_retry() {
    const TOOL: &str = "it-fails-midway-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    std::fs::write(
        agent.directories.get_tool_executable_path(TOOL, None),
        b"old agent",
    )
    .unwrap();
    // The archive is valid but its agent cannot run, so the install command fails after the old agent is gone
    let (file_name, archive) = release_archive(&[(agent_file_name(), &agent_bytes())]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let config = json!({"os": std::env::consts::OS, "fileName": file_name, "agentFileName": agent_file_name(), "link": format!("{}/{}", release.url, file_name), "installationType": "STANDARD"});

    let handler = ToolInstallationHandler::new(
        agent.tool_installation_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    agent
        .send_to(
            ToolInstallationHandler::subject(MACHINE),
            json!({
                "delivery": {"type": "TOOL_INSTALLATION", "targetId": TOOL, "dispatchId": "i1", "sequence": 1},
                "toolAgentId": TOOL,
                "toolId": "it-fails-midway-tool-server",
                "toolType": "",
                "version": "2.0.0",
                "reinstall": true,
                "downloadConfigurations": [config],
                "runCommandArgs": [],
                "installationCommandArgs": ["install"],
            }),
        )
        .await;

    agent.expect("i1", DeliveryResult::Acked).await;
    agent
        .expect_within(REINSTALL_BOUND, "i1", DeliveryResult::Failed)
        .await;
    let recorded = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap()
        .expect("record kept");
    assert_eq!(recorded.state, ToolRecordState::Installing);
    let pending = recorded.pending_install.expect("install saved for a retry");
    assert_eq!(pending["toolAgentId"], TOOL);
    assert_eq!(pending["version"], "2.0.0");
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn a_reinstall_below_the_minimum_os_is_done_not_supported_and_keeps_the_tool() {
    const TOOL: &str = "it-min-os-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let binary = agent.directories.get_tool_executable_path(TOOL, None);
    std::fs::write(&binary, b"old agent").unwrap();
    let release = crate::test_support::mock_server(&[200]).await;

    let handler = ToolInstallationHandler::new(
        agent.tool_installation_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    agent
        .send_to(
            ToolInstallationHandler::subject(MACHINE),
            json!({
                "delivery": {"type": "TOOL_INSTALLATION", "targetId": TOOL, "dispatchId": "i1", "sequence": 1},
                "toolAgentId": TOOL,
                "toolId": "it-min-os-tool-server",
                "toolType": "",
                "version": "2.0.0",
                "reinstall": true,
                "downloadConfigurations": below_any_os(&format!("{}/agent.zip", release.url)),
                "runCommandArgs": [],
            }),
        )
        .await;

    agent.expect("i1", DeliveryResult::Acked).await;
    let done = agent.expect("i1", DeliveryResult::Done).await;
    assert_not_supported(&done);
    assert!(release.requests().is_empty(), "the tool was downloaded");
    assert_eq!(std::fs::read(&binary).unwrap(), b"old agent");
    let recorded = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap()
        .expect("record kept");
    assert_eq!(recorded.version, "1.0.0");
    assert_eq!(recorded.state, ToolRecordState::Installed);
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn an_update_below_the_minimum_os_is_done_not_supported_and_keeps_the_version() {
    const TOOL: &str = "it-min-os-update";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let release = crate::test_support::mock_server(&[200]).await;
    let handler = ToolUpdateHandler::new(
        agent.tool_update_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    let mut update = tool_update("t1", 1, TOOL, "2.0.0");
    update["downloadConfigurations"] = below_any_os(&format!("{}/agent.zip", release.url));
    agent
        .send_to(ToolUpdateHandler::subject(MACHINE), update)
        .await;

    agent.expect("t1", DeliveryResult::Acked).await;
    let done = agent.expect("t1", DeliveryResult::Done).await;
    assert_not_supported(&done);
    assert!(release.requests().is_empty(), "the update was downloaded");
    let recorded = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap()
        .expect("record kept");
    assert_eq!(recorded.version, "1.0.0");
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn an_update_at_or_above_the_minimum_os_runs_as_before() {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            "openframe-chat",
            "1.6.10",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let _reports = agent.installed_agents().await;
    let handler = ToolUpdateHandler::new(
        agent.tool_update_service(),
        ToolOps::default(),
        agent.tool_run_manager.client_update_pending(),
    );
    agent.launch_command(handler).await;
    let mut update = tool_update("t1", 1, "openframe-chat", "1.6.10");
    update["downloadConfigurations"] = json!([{
        "os": std::env::consts::OS,
        "fileName": "chat.zip",
        "agentFileName": "chat",
        "link": "http://127.0.0.1:9/chat.zip",
        "minOsVersion": "1.0",
    }]);
    agent
        .send_to(ToolUpdateHandler::subject(MACHINE), update)
        .await;

    agent.expect("t1", DeliveryResult::Acked).await;
    let done = agent.expect("t1", DeliveryResult::Done).await;
    assert_eq!(done.error, None, "{done:?}");
}

fn tool_uninstall(dispatch_id: &str, tool_agent_id: &str) -> serde_json::Value {
    json!({
        "delivery": {"type": "TOOL_UNINSTALL", "targetId": tool_agent_id, "dispatchId": dispatch_id},
        "toolAgentId": tool_agent_id,
        "toolType": "IT_TOOL",
    })
}

#[tokio::test]
async fn a_tool_uninstall_removes_its_folder_record_connection_and_enroll_secret_and_a_repeat_is_done(
) {
    const TOOL: &str = "it-uninstall-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let enroll_secret = agent
        .directories
        .secured_dir()
        .join(format!("{TOOL}.enroll_secret"));
    std::fs::create_dir_all(agent.directories.secured_dir()).unwrap();
    std::fs::write(&enroll_secret, "secret").unwrap();
    let connections = ToolConnectionService::new(agent.directories.clone()).unwrap();
    connections
        .save(ToolConnection {
            tool_agent_id: TOOL.into(),
            agent_tool_id: "node-1".into(),
            published: true,
        })
        .await
        .unwrap();
    agent.tool_run_manager.supervise(TOOL).await;
    let handler = agent.tool_uninstall_handler();
    agent.launch_command(handler).await;

    agent
        .send_to(
            ToolUninstallHandler::subject(MACHINE),
            tool_uninstall("u1", TOOL),
        )
        .await;
    agent.expect("u1", DeliveryResult::Acked).await;
    let done = agent.expect("u1", DeliveryResult::Done).await;
    assert_eq!(done.error, None, "{done:?}");

    assert!(!agent.directories.get_tool_folder(TOOL).exists());
    let record = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap();
    assert!(record.is_none(), "{record:?}");
    assert!(connections.get_all().await.unwrap().is_empty());
    assert!(!enroll_secret.exists());
    assert!(
        !agent.tool_run_manager.supervises(TOOL).await,
        "an uninstalled tool must not stay supervised"
    );

    agent
        .send_to(
            ToolUninstallHandler::subject(MACHINE),
            tool_uninstall("u2", TOOL),
        )
        .await;
    agent.expect("u2", DeliveryResult::Acked).await;
    let repeat = agent.expect("u2", DeliveryResult::Done).await;
    assert_eq!(repeat.error, None, "{repeat:?}");
}

#[tokio::test]
async fn a_tool_uninstall_withdraws_the_queued_reports_of_the_tool_and_its_assets() {
    const TOOL: &str = "it-uninstall-queued";
    const ASSET: &str = "it-uninstall-queued-asset";
    const OTHER: &str = "it-uninstall-other";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            vec![InstalledAsset {
                id: ASSET.into(),
                version: "1.0.0".into(),
                executable: true,
            }],
        ))
        .await;
    let reports = agent.installed_agent_publisher();
    for agent_type in [TOOL, ASSET, OTHER] {
        reports
            .publish(MACHINE.into(), agent_type.into(), "1.0.0".into())
            .await
            .unwrap();
    }
    agent.tool_run_manager.supervise(TOOL).await;
    let handler = agent.tool_uninstall_handler();
    agent.launch_command(handler).await;

    agent
        .send_to(
            ToolUninstallHandler::subject(MACHINE),
            tool_uninstall("u1", TOOL),
        )
        .await;
    agent.expect("u1", DeliveryResult::Acked).await;
    let done = agent.expect("u1", DeliveryResult::Done).await;
    assert_eq!(done.error, None, "{done:?}");

    let queued: Vec<String> = agent
        .store
        .pending_keys()
        .await
        .unwrap()
        .into_iter()
        .map(|(key, _)| key)
        .filter(|key| key.starts_with("installed-agent:"))
        .collect();
    assert_eq!(queued, vec![format!("installed-agent:{OTHER}")]);
}

#[tokio::test]
async fn a_tool_uninstall_that_fails_keeps_the_record_and_the_folder() {
    const TOOL: &str = "it-uninstall-broken";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(InstalledTool {
            uninstallation_command_args: Some(vec!["uninstall".into()]),
            ..installed_tool(TOOL, "1.0.0", ToolRecordState::Installed, Vec::new())
        })
        .await;
    agent.tool_run_manager.supervise(TOOL).await;
    let handler = agent.tool_uninstall_handler();
    agent.launch_command(handler).await;

    agent
        .send_to(
            ToolUninstallHandler::subject(MACHINE),
            tool_uninstall("u1", TOOL),
        )
        .await;
    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(failed.error.is_some(), "{failed:?}");

    assert!(agent.directories.get_tool_folder(TOOL).exists());
    let record = InstalledToolsService::new(agent.directories.clone())
        .unwrap()
        .get_by_tool_agent_id(TOOL)
        .await
        .unwrap();
    assert!(record.is_some());
    assert!(
        agent.tool_run_manager.supervises(TOOL).await,
        "a tool whose uninstall failed stays supervised"
    );
}

const CURRENT_OS: &str = if cfg!(target_os = "windows") {
    "windows"
} else if cfg!(target_os = "macos") {
    "macos"
} else {
    "linux"
};

type ToolExit = tokio::sync::oneshot::Receiver<String>;

/// Starts a long-running process from `path`; the receiver gets how it exited.
fn run_tool_process(path: &std::path::Path) -> ToolExit {
    std::fs::create_dir_all(path.parent().unwrap()).unwrap();
    let _ = std::fs::remove_file(path);
    #[cfg(windows)]
    let args = {
        std::fs::copy(r"C:\Windows\System32\PING.EXE", path).unwrap();
        ["-n", "300", "127.0.0.1"].as_slice()
    };
    #[cfg(unix)]
    let args = {
        std::fs::copy(std::env::current_exe().unwrap(), path).unwrap();
        [
            "--ignored",
            "--exact",
            "listener::command::integration_tests::tool_process_helper",
        ]
        .as_slice()
    };
    let mut child = tokio::process::Command::new(path)
        .args(args)
        .kill_on_drop(true)
        .spawn()
        .unwrap();
    let (exited, on_exit) = tokio::sync::oneshot::channel();
    tokio::spawn(async move {
        let _ = exited.send(format!("{:?}", child.wait().await));
    });
    on_exit
}

#[test]
#[ignore = "helper process started by run_tool_process"]
fn tool_process_helper() {
    std::thread::sleep(std::time::Duration::from_secs(300));
}

fn agent_file_name() -> &'static str {
    if cfg!(target_os = "windows") {
        "agent.exe"
    } else {
        "agent"
    }
}

impl Agent {
    async fn launch_tool_updates(&mut self) {
        let handler = ToolUpdateHandler::new(
            self.tool_update_service(),
            ToolOps::default(),
            self.tool_run_manager.client_update_pending(),
        );
        self.launch_command(handler).await;
    }

    async fn send_tool_update(
        &self,
        tool_agent_id: &str,
        download_configuration: serde_json::Value,
    ) {
        let mut update = tool_update("u1", 1, tool_agent_id, "2.0.0");
        update["downloadConfigurations"] = json!([download_configuration]);
        self.send_to(ToolUpdateHandler::subject(MACHINE), update)
            .await;
    }

    async fn recorded_tool(&self, tool_agent_id: &str) -> InstalledTool {
        InstalledToolsService::new(self.directories.clone())
            .unwrap()
            .get_by_tool_agent_id(tool_agent_id)
            .await
            .unwrap()
            .expect("record kept")
    }

    async fn recorded_version(&self, tool_agent_id: &str) -> String {
        self.recorded_tool(tool_agent_id).await.version
    }
}

async fn a_failed_download_leaves_the_running_tool_untouched(
    tool_agent_id: &str,
    installation: Installation,
    target_file_name: &str,
    release: crate::test_support::MockServer,
    file_name: &str,
) {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let executable = agent
        .directories
        .get_tool_executable_path(tool_agent_id, installation.executable_path());
    let installation_type = match installation {
        Installation::Service { .. } => "SERVICE",
        _ => "STANDARD",
    };
    agent
        .install_tool(InstalledTool {
            installation,
            ..installed_tool(
                tool_agent_id,
                "1.0.0",
                ToolRecordState::Installed,
                Vec::new(),
            )
        })
        .await;
    let mut exited = run_tool_process(&executable);
    let running_image = std::fs::read(&executable).unwrap();
    agent.launch_tool_updates().await;

    agent
        .send_tool_update(
            tool_agent_id,
            json!({
                "os": CURRENT_OS,
                "fileName": file_name,
                "agentFileName": target_file_name,
                "link": format!("{}/{file_name}", release.url),
                "installationType": installation_type,
                "serviceName": "it-no-such-service",
            }),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(
        failed
            .error
            .as_deref()
            .unwrap()
            .contains("the running tool was not touched"),
        "{failed:?}"
    );
    let exit = exited.try_recv();
    assert_eq!(
        exit,
        Err(tokio::sync::oneshot::error::TryRecvError::Empty),
        "the running tool exited: {exit:?}"
    );
    assert_eq!(std::fs::read(&executable).unwrap(), running_image);
    assert!(!executable.with_extension("backup").exists());
    assert_eq!(agent.recorded_version(tool_agent_id).await, "1.0.0");
}

#[tokio::test]
async fn an_unreachable_download_leaves_the_running_standard_tool_untouched() {
    let (file_name, _) = release_archive(&[(agent_file_name(), b"")]);
    a_failed_download_leaves_the_running_tool_untouched(
        "it-unreachable-standard",
        Installation::Standard {
            executable_path: None,
        },
        agent_file_name(),
        crate::test_support::mock_server(&[404]).await,
        file_name,
    )
    .await;
}

#[tokio::test]
async fn a_release_without_the_agent_leaves_the_running_standard_tool_untouched() {
    let (file_name, archive) = release_archive(&[("not-the-agent", &agent_bytes())]);
    a_failed_download_leaves_the_running_tool_untouched(
        "it-agentless-release",
        Installation::Standard {
            executable_path: None,
        },
        agent_file_name(),
        crate::test_support::mock_server_with_body(&[200], archive).await,
        file_name,
    )
    .await;
}

#[tokio::test]
async fn an_unreachable_download_leaves_the_running_service_tool_untouched() {
    let (file_name, _) = release_archive(&[(agent_file_name(), b"")]);
    a_failed_download_leaves_the_running_tool_untouched(
        "it-unreachable-service",
        Installation::Service {
            service_name: "it-no-such-service".into(),
            executable_path: None,
        },
        agent_file_name(),
        crate::test_support::mock_server(&[404]).await,
        file_name,
    )
    .await;
}

#[cfg(target_os = "macos")]
#[tokio::test]
async fn an_unreachable_app_bundle_download_leaves_the_running_bundle_untouched() {
    const BUNDLE_EXECUTABLE: &str = "Test.app/Contents/MacOS/test";
    a_failed_download_leaves_the_running_tool_untouched(
        "it-unreachable-bundle",
        Installation::Service {
            service_name: "it-no-such-service".into(),
            executable_path: Some(BUNDLE_EXECUTABLE.into()),
        },
        BUNDLE_EXECUTABLE,
        crate::test_support::mock_server(&[404]).await,
        "release.tar.gz",
    )
    .await;
}

#[tokio::test]
async fn an_update_stops_the_running_tool_and_replaces_its_binary() {
    const TOOL: &str = "it-replaced-tool";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool(installed_tool(
            TOOL,
            "1.0.0",
            ToolRecordState::Installed,
            Vec::new(),
        ))
        .await;
    let executable = agent.directories.get_tool_executable_path(TOOL, None);
    let exited = run_tool_process(&executable);
    let new_agent = agent_bytes();
    let (file_name, archive) = release_archive(&[(agent_file_name(), &new_agent)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_tool_update(
            TOOL,
            json!({
                "os": CURRENT_OS,
                "fileName": file_name,
                "agentFileName": agent_file_name(),
                "link": format!("{}/{file_name}", release.url),
                "installationType": "STANDARD",
            }),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    agent.expect("u1", DeliveryResult::Done).await;
    timeout(BOUND, exited)
        .await
        .expect("the running tool was never stopped")
        .unwrap();
    assert_eq!(std::fs::read(&executable).unwrap(), new_agent);
    assert!(!executable.with_extension("backup").exists());
    assert_eq!(agent.recorded_version(TOOL).await, "2.0.0");
    assert_eq!(release.requests().len(), 1);
}

const ASSET: &str = "it-asset";

impl Agent {
    async fn install_tool_with_asset(&self, tool_agent_id: &str, installation: Installation) {
        self.install_tool(InstalledTool {
            installation,
            ..installed_tool(
                tool_agent_id,
                "1.0.0",
                ToolRecordState::Installed,
                vec![InstalledAsset {
                    id: ASSET.into(),
                    version: "1.0.0".into(),
                    executable: true,
                }],
            )
        })
        .await;
        std::fs::write(self.asset_path(tool_agent_id), b"old asset").unwrap();
    }

    fn asset_path(&self, tool_agent_id: &str) -> PathBuf {
        self.directories.get_asset_path(tool_agent_id, ASSET, true)
    }

    /// Sends asset 2.0.0 from `link`; with `tool_link`, also tool 2.0.0 from there.
    async fn send_asset_update(
        &self,
        tool_agent_id: &str,
        tool_link: Option<String>,
        link: String,
    ) {
        let mut update = match tool_link {
            Some(tool_link) => {
                let mut update = tool_update("u1", 1, tool_agent_id, "2.0.0");
                update["downloadConfigurations"] = json!([{
                    "os": CURRENT_OS,
                    "fileName": tool_link.rsplit('/').next().unwrap(),
                    "agentFileName": agent_file_name(),
                    "link": tool_link,
                    "installationType": "STANDARD",
                }]);
                update
            }
            None => tool_update("u1", 1, tool_agent_id, "1.0.0"),
        };
        update["assets"] = json!([{
            "assetId": ASSET,
            "version": "2.0.0",
            "executable": true,
            "downloadConfigurations": [{
                "os": CURRENT_OS,
                "fileName": link.rsplit('/').next().unwrap(),
                "assetFileName": ASSET,
                "link": link,
            }],
        }]);
        self.send_to(ToolUpdateHandler::subject(MACHINE), update)
            .await;
    }

    async fn recorded_asset_version(&self, tool_agent_id: &str) -> String {
        self.recorded_tool(tool_agent_id)
            .await
            .assets
            .into_iter()
            .find(|asset| asset.id == ASSET)
            .expect("asset recorded")
            .version
    }
}

async fn a_failed_asset_download_leaves_the_running_tool_untouched(
    tool_agent_id: &str,
    installation: impl FnOnce(&std::path::Path) -> Installation,
    with_tool_update: bool,
) {
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let executable = agent
        .directories
        .get_tool_executable_path(tool_agent_id, None);
    agent
        .install_tool_with_asset(tool_agent_id, installation(&executable))
        .await;
    let mut exited = run_tool_process(&executable);
    let running_image = std::fs::read(&executable).unwrap();
    let (tool_file_name, tool_archive) = release_archive(&[(agent_file_name(), &agent_bytes())]);
    let tool_release = crate::test_support::mock_server_with_body(&[200], tool_archive).await;
    let (file_name, _) = release_archive(&[(ASSET, b"")]);
    let release = crate::test_support::mock_server(&[404]).await;
    agent.launch_tool_updates().await;

    agent
        .send_asset_update(
            tool_agent_id,
            with_tool_update.then(|| format!("{}/{tool_file_name}", tool_release.url)),
            format!("{}/{file_name}", release.url),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    let exit = exited.try_recv();
    assert_eq!(
        exit,
        Err(tokio::sync::oneshot::error::TryRecvError::Empty),
        "the running tool exited: {exit:?}"
    );
    assert!(
        failed
            .error
            .as_deref()
            .unwrap()
            .contains("the running tool was not touched"),
        "{failed:?}"
    );
    assert_eq!(
        std::fs::read(agent.asset_path(tool_agent_id)).unwrap(),
        b"old asset"
    );
    assert_eq!(agent.recorded_asset_version(tool_agent_id).await, "1.0.0");
    assert_eq!(std::fs::read(&executable).unwrap(), running_image);
    assert_eq!(agent.recorded_version(tool_agent_id).await, "1.0.0");
    assert!(tool_release.requests().is_empty());
}

#[tokio::test]
async fn an_unreachable_asset_download_leaves_the_running_standard_tool_untouched() {
    a_failed_asset_download_leaves_the_running_tool_untouched(
        "it-asset-unreachable-standard",
        |_| Installation::Standard {
            executable_path: None,
        },
        false,
    )
    .await;
}

#[tokio::test]
async fn an_unreachable_asset_download_leaves_the_running_service_tool_untouched() {
    a_failed_asset_download_leaves_the_running_tool_untouched(
        "it-asset-unreachable-service",
        |executable| Installation::Service {
            service_name: "it-no-such-service".into(),
            executable_path: Some(executable.display().to_string()),
        },
        false,
    )
    .await;
}

#[tokio::test]
async fn an_unreachable_asset_download_blocks_the_tool_update_and_leaves_the_tool_untouched() {
    a_failed_asset_download_leaves_the_running_tool_untouched(
        "it-asset-unreachable-combined",
        |_| Installation::Standard {
            executable_path: None,
        },
        true,
    )
    .await;
}

#[tokio::test]
async fn an_asset_only_update_stops_the_running_tool_and_replaces_the_asset() {
    const TOOL: &str = "it-asset-replaced";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool_with_asset(
            TOOL,
            Installation::Standard {
                executable_path: None,
            },
        )
        .await;
    let exited = run_tool_process(&agent.directories.get_tool_executable_path(TOOL, None));
    let new_asset = agent_bytes();
    let (file_name, archive) = release_archive(&[(ASSET, &new_asset)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_asset_update(TOOL, None, format!("{}/{file_name}", release.url))
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    agent.expect("u1", DeliveryResult::Done).await;
    timeout(BOUND, exited)
        .await
        .expect("the running tool was never stopped")
        .unwrap();
    let asset = agent.asset_path(TOOL);
    assert_eq!(std::fs::read(&asset).unwrap(), new_asset);
    #[cfg(target_os = "macos")]
    assert!(!asset.with_file_name(format!(".{ASSET}.new")).exists());
    assert_eq!(agent.recorded_asset_version(TOOL).await, "2.0.0");
    assert_eq!(agent.recorded_version(TOOL).await, "1.0.0");
    assert_eq!(release.requests().len(), 1);
}

#[tokio::test]
async fn a_combined_update_replaces_the_tool_and_the_asset() {
    const TOOL: &str = "it-asset-combined";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool_with_asset(
            TOOL,
            Installation::Standard {
                executable_path: None,
            },
        )
        .await;
    let executable = agent.directories.get_tool_executable_path(TOOL, None);
    let exited = run_tool_process(&executable);
    let new_agent = agent_bytes();
    let (tool_file_name, tool_archive) = release_archive(&[(agent_file_name(), &new_agent)]);
    let tool_release = crate::test_support::mock_server_with_body(&[200], tool_archive).await;
    let new_asset: Vec<u8> = agent_bytes().into_iter().rev().collect();
    let (file_name, archive) = release_archive(&[(ASSET, &new_asset)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_asset_update(
            TOOL,
            Some(format!("{}/{tool_file_name}", tool_release.url)),
            format!("{}/{file_name}", release.url),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    agent.expect("u1", DeliveryResult::Done).await;
    timeout(BOUND, exited)
        .await
        .expect("the running tool was never stopped")
        .unwrap();
    assert_eq!(std::fs::read(&executable).unwrap(), new_agent);
    assert_eq!(std::fs::read(agent.asset_path(TOOL)).unwrap(), new_asset);
    assert_eq!(agent.recorded_version(TOOL).await, "2.0.0");
    assert_eq!(agent.recorded_asset_version(TOOL).await, "2.0.0");
    assert_eq!(tool_release.requests().len(), 1);
    assert_eq!(release.requests().len(), 1);
}

#[tokio::test]
async fn a_service_that_does_not_start_after_an_asset_update_fails_it_and_stays_installing() {
    const TOOL: &str = "it-asset-service-down";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let executable = agent.directories.get_tool_executable_path(TOOL, None);
    agent
        .install_tool_with_asset(
            TOOL,
            Installation::Service {
                service_name: "it-no-such-service".into(),
                executable_path: Some(executable.display().to_string()),
            },
        )
        .await;
    let new_asset = agent_bytes();
    let (file_name, archive) = release_archive(&[(ASSET, &new_asset)]);
    let release = crate::test_support::mock_server_with_body(&[200], archive).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_asset_update(TOOL, None, format!("{}/{file_name}", release.url))
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(
        failed
            .error
            .as_deref()
            .unwrap()
            .contains("could not be restarted after asset updates"),
        "{failed:?}"
    );
    assert_eq!(std::fs::read(agent.asset_path(TOOL)).unwrap(), new_asset);
    assert_eq!(agent.recorded_asset_version(TOOL).await, "2.0.0");
    assert_eq!(
        agent.recorded_tool(TOOL).await.state,
        ToolRecordState::Installing
    );
}

#[tokio::test]
async fn an_unreachable_asset_download_does_not_block_the_repair_of_a_missing_tool() {
    const TOOL: &str = "it-asset-repair";
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    agent
        .install_tool_with_asset(
            TOOL,
            Installation::Standard {
                executable_path: None,
            },
        )
        .await;
    let executable = agent.directories.get_tool_executable_path(TOOL, None);
    std::fs::remove_file(&executable).unwrap();
    let new_agent = agent_bytes();
    let (tool_file_name, tool_archive) = release_archive(&[(agent_file_name(), &new_agent)]);
    let tool_release = crate::test_support::mock_server_with_body(&[200], tool_archive).await;
    let (file_name, _) = release_archive(&[(ASSET, b"")]);
    let release = crate::test_support::mock_server(&[404]).await;
    let _reports = agent.installed_agents().await;
    agent.launch_tool_updates().await;

    agent
        .send_asset_update(
            TOOL,
            Some(format!("{}/{tool_file_name}", tool_release.url)),
            format!("{}/{file_name}", release.url),
        )
        .await;

    agent.expect("u1", DeliveryResult::Acked).await;
    let failed = agent.expect("u1", DeliveryResult::Failed).await;
    assert!(
        failed
            .error
            .as_deref()
            .unwrap()
            .contains("the tool was repaired without its asset updates"),
        "{failed:?}"
    );
    assert_eq!(std::fs::read(&executable).unwrap(), new_agent);
    assert_eq!(std::fs::read(agent.asset_path(TOOL)).unwrap(), b"old asset");
    assert_eq!(agent.recorded_asset_version(TOOL).await, "1.0.0");
    assert_eq!(
        agent.recorded_tool(TOOL).await.state,
        ToolRecordState::Installed
    );
    assert_eq!(tool_release.requests().len(), 1);
}

/// The restart prompt across NATS: the agent asks, a chat answers on the same subject, a backend
/// answers that with ASK or FORCE. Windows is a fake: nothing restarts.
#[tokio::test]
async fn the_restart_prompt_goes_round_the_agent_the_chat_and_the_backend() {
    use crate::models::{
        os_update_restart_status_subject, OsUpdateRestartState, OsUpdateRestartStatusMessage,
    };
    use crate::platform::os_updates::windows::{Presence, RebootPending};
    use crate::services::os_updates::install::{InstallQueue, InstallWorker, Prompt};
    use crate::services::os_updates::update::fake::{FakeMachine, FakeSession, World};
    use crate::services::os_updates::update::updater_over;
    use crate::utils::{boot_clock, server_clock::ServerClock};

    if !cfg!(target_os = "windows") {
        return;
    }
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let jetstream = async_nats::jetstream::new(agent.tester.clone());
    jetstream
        .create_stream(async_nats::jetstream::stream::Config {
            name: "OS_UPDATE_RESTART_STATUS".into(),
            subjects: vec!["machine.*.os-update.restart-status".into()],
            ..Default::default()
        })
        .await
        .unwrap();
    let subject = os_update_restart_status_subject(MACHINE);
    let mut statuses = agent.tester.subscribe(subject.clone()).await.unwrap();
    agent.tester.flush().await.unwrap();

    let mut world = World::default();
    world.gate.reboot_pending = RebootPending::Yes;
    let machine = Arc::new(FakeMachine {
        session: FakeSession(Arc::new(std::sync::Mutex::new(world))),
        presence: std::sync::Mutex::new(vec![Ok(Presence::Active)]),
        ..FakeMachine::default()
    });
    let updater = Arc::new(updater_over(machine.clone(), InProgress::default().view()));
    let queue = Arc::new(InstallQueue::load(agent.dir.path().join("q.json")));
    let clock = ServerClock::default();
    clock.set(chrono::Utc::now(), boot_clock::now());
    agent
        .launch_command(super::OsUpdateRestartHandler::new(
            updater.clone(),
            queue.clone(),
            clock.clone(),
        ))
        .await;
    let chats = Arc::new(AtomicI64::new(0));
    let woken = chats.clone();
    InstallWorker::new(
        queue.clone(),
        updater,
        clock,
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
        Arc::new(move || {
            woken.fetch_add(1, Ordering::SeqCst);
        }),
    )
    .start();

    async fn next(statuses: &mut async_nats::Subscriber) -> OsUpdateRestartStatusMessage {
        let message = timeout(Duration::from_secs(40), statuses.next())
            .await
            .expect("a status within the bound")
            .unwrap();
        serde_json::from_slice(&message.payload).unwrap()
    }
    let answer = |state: OsUpdateRestartState| {
        let jetstream = jetstream.clone();
        let subject = subject.clone();
        async move {
            let answer = json!({
                "eventId": uuid::Uuid::new_v4().to_string(),
                "requestId": "r-1",
                "machineId": MACHINE,
                "at": "2026-12-14T10:00:00.000Z",
                "state": state,
            });
            jetstream
                .publish(subject, serde_json::to_vec(&answer).unwrap().into())
                .await
                .unwrap()
                .await
                .unwrap();
        }
    };
    let restart = |dispatch_id: &str, mode: &str| {
        json!({
            "delivery": {
                "type": "OS_UPDATE_RESTART",
                "targetId": "r-1",
                "dispatchId": dispatch_id,
            },
            "requestId": "r-1",
            "mode": mode,
            "countdownSeconds": 0,
        })
    };

    // An install left an update waiting for a restart.
    queue
        .set_prompt(Some(Prompt {
            machine_id: MACHINE.into(),
            request_id: "r-1".into(),
            event_id: None,
            sent: false,
            seen_at: None,
        }))
        .unwrap();
    let asked = next(&mut statuses).await;
    assert_eq!(
        (asked.state, asked.restart_now, asked.request_id.as_str()),
        (OsUpdateRestartState::Asked, Some(true), "r-1")
    );
    assert_eq!(chats.load(Ordering::SeqCst), 1, "started before the ASKED");

    // The chat: Later. The backend answers it a day later with ASK; the agent asks again at once.
    answer(OsUpdateRestartState::Postponed).await;
    assert_eq!(
        next(&mut statuses).await.state,
        OsUpdateRestartState::Postponed,
        "no copy of the ASKED after the answer"
    );
    agent
        .send_to(
            super::OsUpdateRestartHandler::subject(MACHINE),
            restart("ask-1", "ASK"),
        )
        .await;
    agent.expect("ask-1", DeliveryResult::Acked).await;
    agent.expect("ask-1", DeliveryResult::Done).await;
    let asked_again = next(&mut statuses).await;
    assert_eq!(asked_again.state, OsUpdateRestartState::Asked);
    assert_ne!(asked_again.event_id, asked.event_id);
    assert!(machine.restart.lock().unwrap().is_empty());

    // The chat: Restart now. The backend answers it with FORCE; Windows is asked, with the warning.
    answer(OsUpdateRestartState::RestartNow).await;
    agent
        .send_to(
            super::OsUpdateRestartHandler::subject(MACHINE),
            restart("force-1", "FORCE"),
        )
        .await;
    agent.expect("force-1", DeliveryResult::Acked).await;
    agent.expect("force-1", DeliveryResult::Done).await;
    assert_eq!(*machine.restart.lock().unwrap(), [Duration::from_secs(60)]);
}

/// An install command across NATS: taken in, answered, then one result per update through the
/// outbox. Windows is a fake: nothing is installed.
#[tokio::test]
async fn an_os_update_install_command_is_done_and_sends_one_result_per_update() {
    use crate::models::{
        os_update_install_result_subject, OsUpdateInstallOutcome, OsUpdateInstallResultMessage,
    };
    use crate::services::os_updates::install::{InstallQueue, InstallWorker};
    use crate::services::os_updates::update::fake::{
        offered, FakeMachine, FakeSession, World, LCU, NET,
    };
    use crate::services::os_updates::update::updater_over;
    use crate::utils::{boot_clock, server_clock::ServerClock};

    if !cfg!(target_os = "windows") {
        return;
    }
    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let subject = os_update_install_result_subject(MACHINE);
    async_nats::jetstream::new(agent.tester.clone())
        .create_stream(async_nats::jetstream::stream::Config {
            name: "OS_UPDATE_INSTALL_RESULT".into(),
            subjects: vec![subject.clone()],
            ..Default::default()
        })
        .await
        .unwrap();
    let mut results = agent.tester.subscribe(subject).await.unwrap();
    agent.tester.flush().await.unwrap();

    let machine = Arc::new(FakeMachine {
        session: FakeSession(Arc::new(Mutex::new(World {
            updates: vec![offered(LCU), offered(NET)],
            ..World::default()
        }))),
        ..FakeMachine::default()
    });
    let queue = Arc::new(InstallQueue::load(agent.dir.path().join("q.json")));
    let clock = ServerClock::default();
    clock.set(chrono::Utc::now(), boot_clock::now());
    agent
        .launch_command(super::OsUpdateInstallHandler::new(
            queue.clone(),
            clock.clone(),
        ))
        .await;
    InstallWorker::new(
        queue,
        Arc::new(updater_over(machine.clone(), InProgress::default().view())),
        clock,
        agent.publisher.clone(),
        agent.store.clone(),
        agent.flush.clone(),
        Arc::new(|| {}),
    )
    .start();

    let install = |dispatch_id: &str| {
        json!({
            "delivery": {
                "type": "OS_UPDATE_INSTALL",
                "targetId": "r-1",
                "dispatchId": dispatch_id,
            },
            "requestId": "r-1",
            "identifiers": [LCU, NET],
            "startBefore": (chrono::Utc::now() + chrono::TimeDelta::hours(1)).to_rfc3339(),
        })
    };
    let to = super::OsUpdateInstallHandler::subject(MACHINE);
    agent.send_to(to.clone(), install("install-1")).await;
    agent.expect("install-1", DeliveryResult::Acked).await;
    agent.expect("install-1", DeliveryResult::Done).await;

    let mut answered = Vec::new();
    for _ in 0..2 {
        let message = timeout(BOUND, results.next())
            .await
            .expect("a result per update")
            .unwrap();
        let result: OsUpdateInstallResultMessage =
            serde_json::from_slice(&message.payload).unwrap();
        assert_eq!(result.request_id, "r-1");
        assert_eq!(result.outcome, OsUpdateInstallOutcome::Installed);
        answered.push(result.identifier);
    }
    assert_eq!(answered, [LCU, NET]);

    agent.send_to(to, install("install-2")).await;
    agent.expect("install-2", DeliveryResult::Acked).await;
    agent.expect("install-2", DeliveryResult::Done).await;
    assert!(
        timeout(QUIET, results.next()).await.is_err(),
        "a repeat of a finished request installs and answers nothing"
    );
    assert_eq!(machine.session.world().installs.len(), 1);
}

#[tokio::test]
async fn an_os_update_scan_command_wakes_the_report_only_where_the_agent_patches() {
    if !cfg!(target_os = "windows") {
        return;
    }
    for patching in [true, false] {
        let Some((mut agent, _gate)) = Agent::start().await else {
            return;
        };
        let report = Arc::new(Notify::new());
        let (_gate, context) = agent.context();
        CommandListener::new(
            super::OsUpdateScanHandler::new(report.clone(), patching),
            context,
        )
        .start()
        .await
        .unwrap();
        agent.until_listening::<super::OsUpdateScanHandler>().await;
        let scan = json!({
            "delivery": {
                "type": "OS_UPDATE_SCAN",
                "targetId": "r-1",
                "dispatchId": "scan-1",
            },
            "requestId": "r-1",
        });
        agent
            .send_to(super::OsUpdateScanHandler::subject(MACHINE), scan)
            .await;
        agent.expect("scan-1", DeliveryResult::Acked).await;
        let done = agent.expect("scan-1", DeliveryResult::Done).await;
        assert_eq!(
            done.error
                .is_some_and(|error| error.starts_with("NOT_SUPPORTED")),
            !patching
        );

        assert_eq!(
            timeout(QUIET, report.notified()).await.is_ok(),
            patching,
            "the report answers a scan"
        );
    }
}

#[tokio::test]
async fn the_newest_os_update_policy_state_is_kept_and_wakes_the_report_when_it_changes() {
    use crate::services::deactivation_service::DeactivationService;
    use crate::services::os_updates::policy::OsUpdatePolicyService;

    let Some((mut agent, _gate)) = Agent::start().await else {
        return;
    };
    let load = |agent: &Agent| {
        Arc::new(OsUpdatePolicyService::load(
            &agent.directories,
            agent.config.clone(),
            DeactivationService::new(&agent.directories),
        ))
    };
    let policy = load(&agent);
    let report = Arc::new(Notify::new());
    let (_gate, context) = agent.context();
    CommandListener::new(
        super::OsUpdatePolicyStateHandler::new(policy.clone(), report.clone(), true),
        context,
    )
    .start()
    .await
    .unwrap();
    agent
        .until_listening::<super::OsUpdatePolicyStateHandler>()
        .await;

    for (sequence, says, holds, wakes) in [
        (5, true, true, true),
        (4, false, true, false),
        (6, true, true, false),
        (7, false, false, true),
    ] {
        let dispatch_id = format!("policy-{sequence}");
        let state = json!({
            "delivery": {
                "type": "OS_UPDATE_POLICY_STATE",
                "targetId": MACHINE,
                "dispatchId": dispatch_id,
                "sequence": sequence,
            },
            "autoUpdateByPolicy": says,
        });
        agent
            .send_to(format!("machine.{MACHINE}.os-update-policy-state"), state)
            .await;
        agent.expect(&dispatch_id, DeliveryResult::Acked).await;
        agent.expect(&dispatch_id, DeliveryResult::Done).await;

        assert_eq!(policy.auto_update_by_policy(), holds, "{sequence}");
        assert_eq!(load(&agent).auto_update_by_policy(), holds, "{sequence}");
        assert_eq!(
            timeout(QUIET, report.notified()).await.is_ok(),
            wakes,
            "{sequence}"
        );
    }

    let unordered = json!({
        "delivery": {
            "type": "OS_UPDATE_POLICY_STATE",
            "targetId": MACHINE,
            "dispatchId": "policy-unordered",
        },
        "autoUpdateByPolicy": true,
    });
    agent
        .send_to(
            format!("machine.{MACHINE}.os-update-policy-state"),
            unordered,
        )
        .await;
    agent
        .expect("policy-unordered", DeliveryResult::Acked)
        .await;
    agent
        .expect("policy-unordered", DeliveryResult::Failed)
        .await;
    assert!(!policy.auto_update_by_policy());
}
