// The Command::new ban guards Windows service children only; other platforms and tests never open a console window.
#![cfg_attr(any(not(windows), test), allow(clippy::disallowed_methods))]

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::sync::Arc;
use tokio::sync::RwLock;
use tokio::time::Duration;
use tracing::{error, info, warn};

pub mod clients;
mod config;
pub mod listener;
mod metrics;
pub mod models;
pub mod platform;
pub mod services;

pub mod banner;
pub mod doctor;
pub mod installation_initial_config_service;
pub mod logging;
pub mod service;
/// Cross-platform service manager adapters
///
/// This module provides a unified interface to manage services across different
/// operating systems (Windows, macOS, Linux) using the `service-manager` crate.
/// It implements the adapter pattern to abstract platform-specific service
/// management details behind a common API.
pub mod service_adapter;
pub mod system;
pub mod utils;

#[cfg(test)]
mod test_support;

pub mod cli;
pub use cli::run;

#[cfg(any(unix, windows))]
pub mod executor;

use crate::clients::build_agent_http_client;
use crate::clients::{AuthClient, RegistrationClient, RemoteAccessClient, ToolApiClient};
use crate::config::update_config::{
    DOWNLOAD_CLIENT_TIMEOUT_SECS, HTTP_CLIENT_TIMEOUT_SECS, SELF_RESTART_EXIT_CODE,
    SELF_RESTART_HANDOFF_SECS,
};
use crate::listener::command::{
    ClientUninstallHandler, ClientUpdateHandler, CommandContext, CommandListener,
    FeatureFlagsHandler, OsUpdateInstallHandler, OsUpdatePolicyStateHandler,
    OsUpdateRestartHandler, OsUpdateScanHandler, PackageAdoptHandler, PackageUpdateHandler,
    RestartGate, ToolInstallationHandler, ToolUninstallHandler, ToolUpdateHandler,
};
use crate::listener::execution_listener::ExecutionListener;
use crate::listener::remote_access_message_listener::RemoteAccessMessageListener;
use crate::logging::nats_streaming::LogStreamingRunManager;
use crate::models::{
    BootstrapScriptMessage, CommandMessage, Feature, FeatureFlags, ScriptMessage,
    ScriptScheduleExecutionMessage, SoftwareScriptMessage,
};
use crate::platform::os_updates::windows as os_update_machine;
use crate::platform::DirectoryManager;
use crate::platform::DmgExtractor;
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::agent_work::{AgentWork, RestartSignals, WindowsRestart};
use crate::services::backend_call_retry::{retry_until_settled, RetryTiming};
#[cfg(any(target_os = "macos", windows))]
use crate::services::chat_channel_service::ChatChannelService;
use crate::services::deactivation_service::DeactivationService;
use crate::services::delivery_results::DeliveryResults;
use crate::services::device_data_fetcher::DeviceDataFetcher;
use crate::services::execution_service::ExecutionService;
use crate::services::feature_flags_service::FeatureFlagsService;
use crate::services::github_download_service::GithubDownloadService;
use crate::services::hostname_report_publisher::HostnameReportPublisher;
use crate::services::initial_authentication_processor::InitialAuthenticationProcessor;
use crate::services::installed_agent_message_publisher::InstalledAgentMessagePublisher;
use crate::services::local_tls_config_provider::LocalTlsConfigProvider;
use crate::services::machine_heartbeat_publisher::MachineHeartbeatPublisher;
use crate::services::machine_heartbeat_run_manager::MachineHeartbeatRunManager;
use crate::services::machine_timezone_publisher::MachineTimezonePublisher;
use crate::services::machine_timezone_run_manager::MachineTimezoneRunManager;
use crate::services::mesh_self_heal_service::MeshSelfHealService;
use crate::services::nats_connection_manager::NatsConnectionManager;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::openframe_client_info_service::OpenFrameClientInfoService;
use crate::services::openframe_client_update_service::OpenFrameClientUpdateService;
use crate::services::os_info_report_publisher::OsInfoReportPublisher;
use crate::services::os_updates::install::{on_hung, InstallQueue, InstallWorker};
use crate::services::os_updates::policy::OsUpdatePolicyService;
use crate::services::os_updates::report_publisher::OsUpdatesReportPublisher;
use crate::services::os_updates::report_run_manager::OsUpdatesReportRunManager;
use crate::services::os_updates::update::{OsUpdateActivity, OsUpdater};
use crate::services::package_manager::adopt::PackageAdoptRunner;
use crate::services::package_manager::brew::BrewLock;
use crate::services::package_manager::package_update::{
    OrderStore, PackageUpdateRunManager, StatusReporter,
};
use crate::services::package_manager::report_publisher::PackageManagerReportPublisher;
use crate::services::package_manager::report_run_manager::PackageManagerReportRunManager;
use crate::services::registration_processor::RegistrationProcessor;
use crate::services::remote_access_mode_service::RemoteAccessModeService;
use crate::services::result_outbox_run_manager::ResultOutboxRunManager;
use crate::services::result_store::ResultStore;
use crate::services::shared_token_service::SharedTokenService;
use crate::services::status_outbox::StatusOutbox;
use crate::services::token_refresh_run_manager::TokenRefreshRunManager;
use crate::services::tool_agent_update_service::ToolAgentUpdateService;
use crate::services::tool_connection_message_publisher::ToolConnectionMessagePublisher;
use crate::services::tool_connection_service::ToolConnectionService;
use crate::services::tool_install_retry_service::ToolInstallRetryService;
use crate::services::tool_installation_service::ToolInstallationService;
use crate::services::tool_restart_service::ToolRestartService;
use crate::services::InstalledToolsService;
use crate::services::MachineIdService;
use crate::services::{
    AgentAuthService, AgentRegistrationService, InitialConfigurationService,
    TacticalCleanupService, ToolCommandParamsResolver, ToolConnectionProcessingManager,
    ToolKillService, ToolOps, ToolRunManager, ToolUninstallService, ToolUrlParamsResolver,
};
use crate::services::{
    LastKnownGoodService, LogKeyService, UpdateCleanupService, UpdateHandlerService,
    UpdateStateService,
};
use crate::utils::in_progress::InProgress;
use crate::utils::latch::Latch;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ServerConfig {
    pub url: String,
    pub check_interval: u64,
    pub update_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ClientConfig {
    pub id: String,
    pub log_level: String,
    pub update_channel: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MetricsConfig {
    pub enabled: bool,
    pub collection_interval: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SecurityConfig {
    pub tls_verify: bool,
    pub certificate_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ClientConfiguration {
    pub server: ServerConfig,
    pub client: ClientConfig,
    pub metrics: MetricsConfig,
    pub security: SecurityConfig,
}

impl Default for ClientConfiguration {
    fn default() -> Self {
        Self {
            server: ServerConfig {
                url: "https://api.openframe.org".to_string(),
                check_interval: 3600,
                update_url: None,
            },
            client: ClientConfig {
                id: uuid::Uuid::new_v4().to_string(),
                log_level: "info".to_string(),
                update_channel: "stable".to_string(),
            },
            metrics: MetricsConfig {
                enabled: true,
                collection_interval: 60,
            },
            security: SecurityConfig {
                tls_verify: true,
                certificate_path: String::new(),
            },
        }
    }
}

struct PackageUpdate {
    listener: CommandListener<PackageUpdateHandler>,
    manager: PackageUpdateRunManager,
}

struct OsUpdateInstall {
    listener: CommandListener<OsUpdateInstallHandler>,
    restart_listener: CommandListener<OsUpdateRestartHandler>,
    worker: InstallWorker,
}

struct PackageAdopt {
    listener: CommandListener<PackageAdoptHandler>,
    runner: Arc<PackageAdoptRunner>,
}

pub struct Client {
    config: Arc<RwLock<ClientConfiguration>>,
    directory_manager: DirectoryManager,
    registration_processor: RegistrationProcessor,
    auth_service: AgentAuthService,
    auth_processor: InitialAuthenticationProcessor,
    nats_connection_manager: NatsConnectionManager,
    remote_access_message_listener: RemoteAccessMessageListener,
    feature_flags_listener: CommandListener<FeatureFlagsHandler>,
    tool_installation_listener: CommandListener<ToolInstallationHandler>,
    tool_update_listener: CommandListener<ToolUpdateHandler>,
    tool_uninstall_listener: CommandListener<ToolUninstallHandler>,
    tactical_cleanup_service: TacticalCleanupService,
    client_update_listener: CommandListener<ClientUpdateHandler>,
    client_uninstall_listener: CommandListener<ClientUninstallHandler>,
    package_update: Option<PackageUpdate>,
    os_update_install: Option<OsUpdateInstall>,
    package_adopt: PackageAdopt,
    restart_gate: RestartGate,
    command_execution_listener: ExecutionListener<CommandMessage>,
    script_execution_listener: ExecutionListener<ScriptMessage>,
    script_bootstrap_execution_listener: ExecutionListener<BootstrapScriptMessage>,
    software_execution_listener: ExecutionListener<SoftwareScriptMessage>,
    script_schedule_execution_listener: ExecutionListener<ScriptScheduleExecutionMessage>,
    tool_run_manager: ToolRunManager,
    token_refresh_run_manager: TokenRefreshRunManager,
    mesh_self_heal_service: MeshSelfHealService,
    tool_install_retry_service: ToolInstallRetryService,
    tool_connection_processing_manager: ToolConnectionProcessingManager,
    machine_heartbeat_run_manager: MachineHeartbeatRunManager,
    package_manager_report_run_manager: PackageManagerReportRunManager,
    os_updates_report_run_manager: Option<OsUpdatesReportRunManager>,
    os_update_scan_listener: Option<CommandListener<OsUpdateScanHandler>>,
    os_update_policy_state_listener: Option<CommandListener<OsUpdatePolicyStateHandler>>,
    os_update_activity: OsUpdateActivity,
    uninstall_wanted: Latch,
    windows_restart: WindowsRestart,
    runtime_gates: crate::doctor::runtimes::AgentGates,
    hostname_report_publisher: HostnameReportPublisher,
    os_info_report_publisher: OsInfoReportPublisher,
    machine_timezone_run_manager: MachineTimezoneRunManager,
    result_outbox_run_manager: ResultOutboxRunManager<NatsMessagePublisher>,
    result_store: Arc<ResultStore>,
    feature_flags: FeatureFlags,
    update_handler_service: UpdateHandlerService,
    tool_agent_update_service: ToolAgentUpdateService,
    openframe_client_info_service: OpenFrameClientInfoService,
    last_known_good_service: LastKnownGoodService,
    // Services needed for log streaming initialization
    initial_configuration_service: InitialConfigurationService,
    agent_configuration_service: AgentConfigurationService,
    installed_tools_service: InstalledToolsService,
    log_key_service: Arc<LogKeyService>,
    remote_access_mode_service: Arc<RemoteAccessModeService>,
    deactivation_service: Arc<DeactivationService>,
    #[cfg(any(target_os = "macos", windows))]
    chat_channel_service: ChatChannelService,
}

impl Client {
    pub fn new() -> Result<Self> {
        let config = Arc::new(RwLock::new(ClientConfiguration::default()));

        // Check if in development mode
        let dev_mode = std::env::var("OPENFRAME_DEV_MODE").is_ok();
        let directory_manager = if dev_mode {
            info!("Client running in development mode, using user directories");
            DirectoryManager::for_development()
        } else {
            DirectoryManager::new()
        };

        // Perform initial health check
        directory_manager.perform_health_check()?;

        // Pauses on the token endpoint's 410 (then self-uninstalls) or 403: backoff / stop / restart.
        let deactivation_service = DeactivationService::new(&directory_manager);

        // Initialize initial configuration service
        let initial_configuration_service =
            InitialConfigurationService::new(directory_manager.clone())
                .context("Failed to initialize initial configuration service")?;

        // Initialize configuration service
        let config_service = AgentConfigurationService::new(directory_manager.clone())
            .context("Failed to initialize device configuration service")?;

        let machine_id_service = MachineIdService::new(&directory_manager);
        let machine_id = machine_id_service
            .get_or_create()
            .context("Failed to get or create machine ID")?;

        let local_mode = initial_configuration_service.is_local_mode()?;

        let http_client = build_agent_http_client(
            &machine_id,
            Duration::from_secs(HTTP_CLIENT_TIMEOUT_SECS),
            local_mode,
        )
        .context("Failed to create HTTP client")?;

        let download_client = build_agent_http_client(
            &machine_id,
            Duration::from_secs(DOWNLOAD_CLIENT_TIMEOUT_SECS),
            local_mode,
        )
        .context("Failed to create download HTTP client")?;

        // Initialize http url
        let http_url = format!(
            "https://{}",
            initial_configuration_service.get_server_url()?
        );

        // Initialize registration client
        let registration_client = RegistrationClient::new(http_url.clone(), http_client.clone())
            .context("Failed to create registration client")?;

        // Initialize device data fetcher
        let device_data_fetcher = DeviceDataFetcher::new();

        // Initialize registration service
        let registration_service = AgentRegistrationService::new(
            registration_client,
            device_data_fetcher.clone(),
            config_service.clone(),
            initial_configuration_service.clone(),
            machine_id_service.clone(),
        );

        // Initialize registration processor
        let registration_processor =
            RegistrationProcessor::new(registration_service, config_service.clone());

        // Initialize authentication client
        let auth_client = AuthClient::new(
            http_url.clone(),
            http_client.clone(),
            deactivation_service.clone(),
        );

        let feature_flags_service = Arc::new(FeatureFlagsService::load_saved(&directory_manager));
        let token_key_free = feature_flags_service
            .flags()
            .is_enabled(Feature::TokenKeyFree);

        // Initialize shared token service
        let shared_token_service =
            SharedTokenService::new(directory_manager.clone(), token_key_free);

        // Initialize authentication service
        let auth_service = AgentAuthService::new(
            auth_client,
            config_service.clone(),
            shared_token_service.clone(),
        );

        // Initialize authentication processor
        let auth_processor = InitialAuthenticationProcessor::new(
            auth_service.clone(),
            config_service.clone(),
            shared_token_service.clone(),
        );

        // Initialize proactive token refresh run manager (keeps shared_token.enc valid
        // independent of NATS reconnects)
        let token_refresh_run_manager =
            TokenRefreshRunManager::new(auth_service.clone(), deactivation_service.clone());

        // Initialize NATS connection manager
        let ws_url = format!("wss://{}", initial_configuration_service.get_server_url()?);
        let tls_config_provider =
            LocalTlsConfigProvider::new(initial_configuration_service.clone());
        let nats_connection_manager = NatsConnectionManager::new(
            ws_url,
            config_service.clone(),
            initial_configuration_service.clone(),
            auth_service.clone(),
            tls_config_provider,
            deactivation_service.clone(),
            machine_id_service.clone(),
        );

        // Initialize tool API client
        let tool_api_client = ToolApiClient::new(
            download_client.clone(),
            http_url.clone(),
            config_service.clone(),
        );

        let log_key_service = Arc::new(LogKeyService::new(
            http_client.clone(),
            http_url.clone(),
            initial_configuration_service.clone(),
            config_service.clone(),
            deactivation_service.clone(),
        ));

        let remote_access_mode_service = Arc::new(RemoteAccessModeService::new(
            RemoteAccessClient::new(
                http_client.clone(),
                http_url.clone(),
                config_service.clone(),
            ),
            initial_configuration_service.clone(),
            deactivation_service.clone(),
        ));

        // Initialize installed tools service
        let installed_tools_service = InstalledToolsService::new(directory_manager.clone())
            .context("Failed to initialize installed tools service")?;

        #[cfg(any(target_os = "macos", windows))]
        let chat_channel_service = ChatChannelService::new(
            config_service.clone(),
            initial_configuration_service.clone(),
            installed_tools_service.clone(),
            directory_manager.clone(),
            dev_mode,
        );

        // Initialize NATS message publisher
        let nats_message_publisher = NatsMessagePublisher::new(nats_connection_manager.clone());

        let result_store = Arc::new(ResultStore::open_or_degrade(
            directory_manager
                .secured_dir()
                .join("scheduled_outbox.redb"),
        ));
        let flush_notify = Arc::new(tokio::sync::Notify::new());

        // Initialize installed agent message publisher
        let installed_agent_message_publisher =
            InstalledAgentMessagePublisher::new(StatusOutbox::new(
                nats_message_publisher.clone(),
                result_store.clone(),
                flush_notify.clone(),
            ));

        // Initialize tool connection message publisher
        let tool_connection_message_publisher =
            ToolConnectionMessagePublisher::new(nats_message_publisher.clone());

        // Initialize tool command params resolver
        let tool_command_params_resolver = ToolCommandParamsResolver::new(
            directory_manager.clone(),
            initial_configuration_service.clone(),
            config_service.clone(),
            token_key_free,
        );

        // Initialize tool URL params resolver
        let tool_url_params_resolver =
            ToolUrlParamsResolver::new(initial_configuration_service.clone());

        // Initialize tool kill service
        let tool_kill_service = ToolKillService::new();

        let tool_ops = ToolOps::default();
        let package_upgrades = InProgress::default();
        let agent_restart = Latch::default();
        let uninstall_wanted = Latch::default();
        let os_update_activity = OsUpdateActivity::default();
        let windows_restart = WindowsRestart::default();

        let package_auto_update_enabled = feature_flags_service
            .flags()
            .is_enabled(Feature::PackageAutoUpdate);
        let os_update_report_enabled = feature_flags_service
            .flags()
            .is_enabled(Feature::OsUpdateReport);
        // All of OS patching but the inventory; what it does follows from what the inventory says.
        let os_patching_enabled = os_update_report_enabled
            && feature_flags_service
                .flags()
                .is_enabled(Feature::OsUpdateInstall);

        let os_update_policy = Arc::new(OsUpdatePolicyService::load(
            &directory_manager,
            config_service.clone(),
            deactivation_service.clone(),
        ));

        // Initialize tool run manager
        let tool_run_manager = ToolRunManager::new(
            installed_tools_service.clone(),
            tool_command_params_resolver.clone(),
            tool_kill_service.clone(),
            tool_ops.clone(),
        );

        // Initialize tool restart service
        let tool_restart_service = ToolRestartService::new(
            installed_tools_service.clone(),
            tool_kill_service.clone(),
            tool_run_manager.clone(),
            tool_ops.clone(),
        );

        // Initialize mesh self-heal service
        let mesh_self_heal_service = MeshSelfHealService::new(
            directory_manager.clone(),
            installed_tools_service.clone(),
            tool_kill_service.clone(),
            tool_restart_service,
            initial_configuration_service.clone(),
            config_service.clone(),
            tool_ops.clone(),
            deactivation_service.clone(),
            http_client.clone(),
            token_key_free,
        );

        // Initialize tool connection service
        let tool_connection_service = ToolConnectionService::new(directory_manager.clone())
            .context("Failed to initialize tool connection service")?;

        // Initialize tool connection processing manager
        let tool_connection_processing_manager = ToolConnectionProcessingManager::new(
            installed_tools_service.clone(),
            tool_command_params_resolver.clone(),
            tool_connection_message_publisher.clone(),
            config_service.clone(),
            tool_connection_service.clone(),
            tool_ops.clone(),
        );

        // Initialize OpenFrame client info service
        let openframe_client_info_service =
            OpenFrameClientInfoService::new(directory_manager.clone())
                .context("Failed to initialize OpenFrame client info service")?;

        // Initialize GitHub download service (used by update and installation services)
        let github_download_service =
            GithubDownloadService::new(download_client.clone(), DmgExtractor::new());

        // Initialize update state and cleanup services (needed by update service)
        let update_state_service = UpdateStateService::new(directory_manager.clone())
            .context("Failed to initialize update state service")?;
        let update_cleanup_service =
            UpdateCleanupService::new().context("Failed to initialize update cleanup service")?;

        let last_known_good_service = LastKnownGoodService::new(directory_manager.clone())
            .context("Failed to initialize last-known-good service")?;

        // Initialize update handler service (boot-time and in-process failure handling)
        let update_handler_service = UpdateHandlerService::new(
            update_state_service.clone(),
            openframe_client_info_service.clone(),
            update_cleanup_service.clone(),
            last_known_good_service.clone(),
            installed_agent_message_publisher.clone(),
            config_service.clone(),
            result_store.clone(),
        );

        // Initialize tool installation service
        let tool_installation_service = ToolInstallationService::new(
            github_download_service.clone(),
            tool_api_client,
            tool_command_params_resolver.clone(),
            tool_url_params_resolver.clone(),
            installed_tools_service.clone(),
            directory_manager.clone(),
            tool_run_manager.clone(),
            tool_connection_processing_manager.clone(),
            config_service.clone(),
            installed_agent_message_publisher.clone(),
            tool_connection_service.clone(),
        );

        // Initialize OpenFrame client update service
        let openframe_client_update_service = OpenFrameClientUpdateService::new(
            openframe_client_info_service.clone(),
            github_download_service.clone(),
            update_state_service.clone(),
            last_known_good_service.clone(),
            tool_run_manager.clone(),
            tool_ops.clone(),
            package_upgrades.view(),
            os_update_activity.installs.view(),
            windows_restart.clone(),
            update_handler_service.clone(),
        );

        // Initialize tool agent update service
        let tool_agent_update_service = ToolAgentUpdateService::new(
            github_download_service.clone(),
            installed_tools_service.clone(),
            tool_kill_service.clone(),
            tool_run_manager.clone(),
            directory_manager.clone(),
            config_service.clone(),
            installed_agent_message_publisher.clone(),
            tool_command_params_resolver.clone(),
        );

        // Relaunches the chat app on remote-access traffic so sessions reach a device whose chat has exited
        let remote_access_message_listener = RemoteAccessMessageListener::new(
            nats_connection_manager.clone(),
            config_service.clone(),
            tool_run_manager.clone(),
        );

        let execution_service = ExecutionService::new(feature_flags_service.flags());
        let feature_flags = feature_flags_service.flags().clone();

        let result_outbox_run_manager = ResultOutboxRunManager::new(
            result_store.clone(),
            Arc::new(nats_message_publisher.clone()),
            flush_notify.clone(),
        );
        let result_store_for_recovery = result_store.clone();

        let restart_gate = RestartGate::new(
            AgentWork {
                busy_tools: tool_ops.busy_tools(),
                running_scripts: execution_service.running_scripts(),
                client_update: tool_run_manager.client_update_pending(),
                package_upgrades: package_upgrades.view(),
            },
            os_update_activity.installs.view(),
            agent_restart.clone(),
        );
        let delivery_results = DeliveryResults::new(
            nats_message_publisher.clone(),
            result_store.clone(),
            flush_notify.clone(),
        );
        let command_context = CommandContext::new(
            nats_connection_manager.clone(),
            config_service.clone(),
            restart_gate.clone(),
            delivery_results.clone(),
            result_store.clone(),
            flush_notify.clone(),
        );
        let brew_lock = BrewLock::default();
        let package_adopt_runner = Arc::new(PackageAdoptRunner::new(
            nats_message_publisher.clone(),
            result_store.clone(),
            flush_notify.clone(),
            RestartSignals {
                client_update: tool_run_manager.client_update_pending(),
                agent_restart: agent_restart.view(),
                windows_restart: windows_restart.clone(),
                uninstall: uninstall_wanted.view(),
            },
            package_upgrades.clone(),
            brew_lock.clone(),
        ));
        let runtime_deactivation = deactivation_service.clone();
        let runtime_gates = crate::doctor::runtimes::AgentGates {
            signals: RestartSignals {
                client_update: tool_run_manager.client_update_pending(),
                agent_restart: agent_restart.view(),
                windows_restart: windows_restart.clone(),
                uninstall: uninstall_wanted.view(),
            },
            package_upgrades: package_upgrades.clone(),
            installs: InProgress::default(),
            suspended: Arc::new(move || runtime_deactivation.is_suspended()),
        };
        let package_adopt = PackageAdopt {
            listener: CommandListener::new(
                PackageAdoptHandler::new(package_adopt_runner.clone()),
                command_context.clone(),
            ),
            runner: package_adopt_runner,
        };
        let package_update = package_auto_update_enabled.then(|| {
            let orders = Arc::new(OrderStore::load(
                directory_manager.secured_dir().join("package_updates.json"),
            ));
            let status = StatusReporter::new(
                nats_message_publisher.clone(),
                result_store.clone(),
                flush_notify.clone(),
            );
            let listener = CommandListener::new(
                PackageUpdateHandler::new(orders.clone(), status.clone(), delivery_results.clone()),
                command_context.clone(),
            );
            let manager = PackageUpdateRunManager::new(
                orders,
                status,
                delivery_results,
                config_service.clone(),
                RestartSignals {
                    client_update: tool_run_manager.client_update_pending(),
                    agent_restart: agent_restart.view(),
                    windows_restart: windows_restart.clone(),
                    uninstall: uninstall_wanted.view(),
                },
                package_upgrades.clone(),
                tool_run_manager.clone(),
                brew_lock,
            );
            PackageUpdate { listener, manager }
        });
        let agent_restart_gate = restart_gate.clone();
        let install_deactivation = deactivation_service.clone();
        let install_policy = os_update_policy.clone();
        let chat_tool_run_manager = tool_run_manager.clone();
        let mut os_update_install = os_patching_enabled.then(|| {
            let queue = Arc::new(InstallQueue::load(
                directory_manager
                    .secured_dir()
                    .join("os_update_installs.json"),
            ));
            let updater = Arc::new(
                OsUpdater::new(
                    Arc::new(os_update_machine::System),
                    os_update_activity.clone(),
                    RestartSignals {
                        client_update: tool_run_manager.client_update_pending(),
                        agent_restart: agent_restart.view(),
                        windows_restart: windows_restart.clone(),
                        uninstall: uninstall_wanted.view(),
                    },
                    AgentWork {
                        busy_tools: tool_ops.busy_tools(),
                        running_scripts: execution_service.running_scripts(),
                        client_update: tool_run_manager.client_update_pending(),
                        package_upgrades: package_upgrades.view(),
                    },
                )
                .held_while(move || install_deactivation.is_suspended())
                .taking_over_while(move || install_policy.takes_over())
                .on_hung(on_hung(queue.clone(), move || {
                    let restart = agent_restart_gate.clone();
                    tokio::spawn(async move { restart.drain_and_request().await });
                })),
            );
            OsUpdateInstall {
                listener: CommandListener::new(
                    OsUpdateInstallHandler::new(
                        queue.clone(),
                        token_refresh_run_manager.server_clock(),
                    ),
                    command_context.clone(),
                ),
                restart_listener: CommandListener::new(
                    OsUpdateRestartHandler::new(
                        updater.clone(),
                        queue.clone(),
                        token_refresh_run_manager.server_clock(),
                    ),
                    command_context.clone(),
                ),
                worker: InstallWorker::new(
                    queue,
                    updater,
                    token_refresh_run_manager.server_clock(),
                    nats_message_publisher.clone(),
                    result_store.clone(),
                    flush_notify.clone(),
                    Arc::new(move || {
                        let tool_run_manager = chat_tool_run_manager.clone();
                        tokio::spawn(async move {
                            if let Err(e) = tool_run_manager
                                .ensure_gui_app_running(crate::models::CHAT_TOOL_AGENT_ID)
                                .await
                            {
                                warn!("Failed to start the chat app for a restart prompt: {:#}", e);
                            }
                        });
                    }),
                ),
            }
        });
        let feature_flags_listener = CommandListener::new(
            FeatureFlagsHandler::new(feature_flags_service),
            command_context.clone(),
        );
        let tool_install_retry_service = ToolInstallRetryService::new(
            tool_installation_service.clone(),
            installed_tools_service.clone(),
            tool_ops.clone(),
            tool_run_manager.client_update_pending(),
            deactivation_service.clone(),
        );
        let tool_installation_listener = CommandListener::new(
            ToolInstallationHandler::new(
                tool_installation_service,
                tool_ops.clone(),
                tool_run_manager.client_update_pending(),
            ),
            command_context.clone(),
        );
        let tool_update_listener = CommandListener::new(
            ToolUpdateHandler::new(
                tool_agent_update_service.clone(),
                tool_ops.clone(),
                tool_run_manager.client_update_pending(),
            ),
            command_context.clone(),
        );
        let tool_uninstall_service = ToolUninstallService::new(
            installed_tools_service.clone(),
            tool_command_params_resolver.clone(),
            tool_kill_service.clone(),
            directory_manager.clone(),
            tool_connection_service.clone(),
        );
        let tactical_cleanup_service = TacticalCleanupService::new(
            installed_tools_service.clone(),
            tool_uninstall_service.clone(),
            tool_ops.clone(),
            tool_run_manager.clone(),
            installed_agent_message_publisher.clone(),
        );
        let tool_uninstall_listener = CommandListener::new(
            ToolUninstallHandler::new(
                tool_uninstall_service,
                tool_run_manager.clone(),
                tool_ops.clone(),
                installed_agent_message_publisher.clone(),
            ),
            command_context.clone(),
        );
        let client_update_listener = CommandListener::new(
            ClientUpdateHandler::new(openframe_client_update_service, tool_run_manager.clone()),
            command_context.clone(),
        );
        let client_uninstall_listener = CommandListener::new(
            ClientUninstallHandler::new(
                deactivation_service.clone(),
                os_update_activity.installs.view(),
                windows_restart.clone(),
            ),
            command_context.clone(),
        );

        let command_execution_listener = ExecutionListener::<CommandMessage>::new(
            nats_connection_manager.clone(),
            nats_message_publisher.clone(),
            execution_service.clone(),
            config_service.clone(),
            result_store.clone(),
            flush_notify.clone(),
        );
        let script_execution_listener = ExecutionListener::<ScriptMessage>::new(
            nats_connection_manager.clone(),
            nats_message_publisher.clone(),
            execution_service.clone(),
            config_service.clone(),
            result_store.clone(),
            flush_notify.clone(),
        );
        let package_manager_report_run_manager =
            PackageManagerReportRunManager::new(PackageManagerReportPublisher::new(
                nats_message_publisher.clone(),
                config_service.clone(),
                package_auto_update_enabled,
            ));
        let os_updates_report_run_manager = os_update_report_enabled.then(|| {
            OsUpdatesReportRunManager::new(
                OsUpdatesReportPublisher::new(
                    nats_message_publisher.clone(),
                    config_service.clone(),
                ),
                os_patching_enabled,
                os_update_policy.clone(),
                os_update_activity.installing.view(),
            )
        });
        if let (Some(install), Some(report)) =
            (&mut os_update_install, &os_updates_report_run_manager)
        {
            install.worker.report_to(report.wake_handle());
        }
        let os_update_scan_listener = os_updates_report_run_manager.as_ref().map(|report| {
            CommandListener::new(
                OsUpdateScanHandler::new(report.wake_handle(), os_patching_enabled),
                command_context.clone(),
            )
        });
        let os_update_policy_state_listener =
            os_updates_report_run_manager.as_ref().map(|report| {
                CommandListener::new(
                    OsUpdatePolicyStateHandler::new(
                        os_update_policy,
                        report.wake_handle(),
                        os_patching_enabled,
                    ),
                    command_context.clone(),
                )
            });

        let script_bootstrap_execution_listener = ExecutionListener::<BootstrapScriptMessage>::new(
            nats_connection_manager.clone(),
            nats_message_publisher.clone(),
            execution_service.clone(),
            config_service.clone(),
            result_store.clone(),
            flush_notify.clone(),
        )
        .on_message_handled(package_manager_report_run_manager.wake_handle());
        let software_execution_listener = ExecutionListener::<SoftwareScriptMessage>::new(
            nats_connection_manager.clone(),
            nats_message_publisher.clone(),
            execution_service.clone(),
            config_service.clone(),
            result_store.clone(),
            flush_notify.clone(),
        );
        let script_schedule_execution_listener =
            ExecutionListener::<ScriptScheduleExecutionMessage>::new(
                nats_connection_manager.clone(),
                nats_message_publisher.clone(),
                execution_service,
                config_service.clone(),
                result_store.clone(),
                flush_notify.clone(),
            );

        // Initialize machine heartbeat publisher and run manager
        let machine_heartbeat_publisher =
            MachineHeartbeatPublisher::new(nats_message_publisher.clone(), config_service.clone());
        let machine_heartbeat_run_manager =
            MachineHeartbeatRunManager::new(machine_heartbeat_publisher);

        let status_outbox = StatusOutbox::new(
            nats_message_publisher.clone(),
            result_store.clone(),
            flush_notify.clone(),
        );
        let hostname_report_publisher = HostnameReportPublisher::new(
            status_outbox.clone(),
            config_service.clone(),
            device_data_fetcher.clone(),
        );
        let os_info_report_publisher =
            OsInfoReportPublisher::new(status_outbox, config_service.clone());

        let machine_timezone_run_manager = MachineTimezoneRunManager::new(
            MachineTimezonePublisher::new(nats_message_publisher.clone(), config_service.clone()),
            device_data_fetcher.clone(),
            nats_connection_manager.clone(),
        );

        Ok(Self {
            config,
            directory_manager,
            registration_processor,
            auth_service,
            auth_processor,
            nats_connection_manager,
            remote_access_message_listener,
            feature_flags_listener,
            tool_installation_listener,
            tool_update_listener,
            tool_uninstall_listener,
            tactical_cleanup_service,
            client_update_listener,
            client_uninstall_listener,
            package_update,
            os_update_install,
            package_adopt,
            restart_gate,
            command_execution_listener,
            script_execution_listener,
            script_bootstrap_execution_listener,
            software_execution_listener,
            script_schedule_execution_listener,
            tool_run_manager,
            token_refresh_run_manager,
            mesh_self_heal_service,
            tool_install_retry_service,
            tool_connection_processing_manager,
            machine_heartbeat_run_manager,
            package_manager_report_run_manager,
            os_updates_report_run_manager,
            os_update_scan_listener,
            os_update_policy_state_listener,
            os_update_activity,
            uninstall_wanted,
            windows_restart,
            runtime_gates,
            hostname_report_publisher,
            os_info_report_publisher,
            machine_timezone_run_manager,
            result_outbox_run_manager,
            result_store: result_store_for_recovery,
            feature_flags,
            update_handler_service,
            tool_agent_update_service,
            openframe_client_info_service,
            last_known_good_service,
            initial_configuration_service,
            agent_configuration_service: config_service,
            installed_tools_service,
            log_key_service,
            remote_access_mode_service,
            deactivation_service,
            #[cfg(any(target_os = "macos", windows))]
            chat_channel_service,
        })
    }

    pub async fn start(&self, data_folder_locked: bool) -> Result<()> {
        info!("Starting OpenFrame Client");

        // Deactivation supervisor, started first so its commands drain even if the startup auth below blocks.
        self.deactivation_service.start(
            self.tool_run_manager.clone(),
            self.os_update_activity.installs.view(),
            self.runtime_gates.installs.view(),
            self.uninstall_wanted.clone(),
            self.windows_restart.clone(),
            crate::platform::uninstall::spawn_detached_uninstall,
        );

        #[cfg(any(target_os = "macos", windows))]
        self.chat_channel_service.start();
        crate::platform::system_service::restore_saved_failure_actions().await;

        if let Err(e) = self
            .openframe_client_info_service
            .reconcile_version(env!("OPENFRAME_VERSION"))
            .await
        {
            error!("Failed to reconcile client version at startup: {:#}", e);
        }

        if let Err(e) = self.last_known_good_service.write_boot_marker().await {
            error!("Failed to write boot marker: {:#}", e);
        }

        if let Err(e) = self.last_known_good_service.seed_if_missing().await {
            error!("Failed to seed last-known-good anchor: {:#}", e);
        }

        if let Err(e) = self.update_handler_service.record_boot_attempt().await {
            error!("Failed to record boot attempt: {:#}", e);
        }

        LogStreamingRunManager::new(
            &self.initial_configuration_service,
            &self.agent_configuration_service,
            &self.installed_tools_service,
            &self.directory_manager,
            &self.log_key_service,
            &self.deactivation_service,
        )?
        .start()
        .await?;
        info!("NATS log streaming initialized successfully");

        self.registration_processor.process().await?;
        self.auth_processor.process().await?;

        // Needs the agent token, so only after authentication.
        self.log_key_service
            .clone()
            .start(self.restart_gate.clone());

        self.token_refresh_run_manager.start();

        self.remote_access_mode_service.clone().start();

        // Connect to NATS
        self.nats_connection_manager.connect().await?;

        self.nats_connection_manager.start_connection_watchdog();
        self.result_outbox_run_manager.start();

        // Before the NATS wait below: Fleet and the chat app don't need NATS.
        if let Err(e) = self.tool_run_manager.run().await {
            error!("Failed to start tool run manager: {:#}", e);
        }

        // The flag may have changed either way since install or update wrote them.
        let tool_run_manager = self.tool_run_manager.clone();
        tokio::spawn(async move {
            if let Err(e) = tool_run_manager
                .align_chat_token_key(crate::models::CHAT_TOOL_AGENT_ID)
                .await
            {
                error!(
                    "Failed to align the chat's launch copies with token-key-free: {:#}",
                    e
                );
            }
        });

        self.update_handler_service.publish_running_version().await;
        self.tool_agent_update_service
            .publish_installed_versions()
            .await;
        self.tactical_cleanup_service.start();

        if let Err(e) = self
            .nats_connection_manager
            .get_client()
            .await?
            .flush()
            .await
        {
            warn!("Failed to wait for the NATS connection: {:#}", e);
        }

        // Handle any pending update from previous run (after NATS is connected)
        if let Err(e) = self.update_handler_service.handle_pending_update().await {
            error!("Failed to handle pending update: {:#}", e);
            // Continue startup even if update handling fails - don't block the client
        }

        // After the update is confirmed: an older version it rolled back to could not finish a replacement.
        if data_folder_locked {
            let auth_service = self.auth_service.clone();
            let deactivation = self.deactivation_service.clone();
            tokio::spawn(async move {
                retry_until_settled(
                    &deactivation,
                    RetryTiming {
                        initial: Duration::from_secs(30),
                        max: Duration::from_secs(30 * 60),
                    },
                    "replace the client secret",
                    || {
                        auth_service.replace_client_secret(
                            platform::machine_info_persistence::save_client_secret,
                        )
                    },
                )
                .await
            });
        }

        self.feature_flags_listener.start().await?;
        if let Some(package_update) = &self.package_update {
            package_update.listener.start().await?;
        }
        if let Some(os_update_scan) = &self.os_update_scan_listener {
            os_update_scan.start().await?;
        }
        if let Some(os_update_policy_state) = &self.os_update_policy_state_listener {
            os_update_policy_state.start().await?;
        }
        if let Some(os_update_install) = &self.os_update_install {
            os_update_install.listener.start().await?;
            os_update_install.restart_listener.start().await?;
        }
        self.package_adopt.listener.start().await?;
        let restart_gate = self.restart_gate.clone();
        tokio::spawn(async move {
            restart_gate.requested().await;
            match crate::platform::detached_process::spawn_detached(
                &crate::service::Service::get_install_location(),
                cli::RESTART_SERVICE_SUBCOMMAND,
            ) {
                Ok(mut child) => {
                    info!(
                        pid = child.id(),
                        "Service restart handed to a detached process"
                    );
                    let finished = tokio::time::timeout(
                        Duration::from_secs(SELF_RESTART_HANDOFF_SECS),
                        tokio::task::spawn_blocking(move || child.wait()),
                    )
                    .await;
                    match finished {
                        Ok(Ok(Ok(status))) => warn!(
                            %status,
                            "Detached restart finished but did not stop this process, exiting instead"
                        ),
                        Ok(Ok(Err(e))) => {
                            warn!(
                                "Cannot wait for the detached restart, exiting instead: {:#}",
                                e
                            )
                        }
                        Ok(Err(e)) => {
                            warn!(
                                "Cannot wait for the detached restart, exiting instead: {:#}",
                                e
                            )
                        }
                        Err(_) => warn!(
                            "Detached restart still running after {}s, exiting instead",
                            SELF_RESTART_HANDOFF_SECS
                        ),
                    }
                }
                Err(e) => warn!(
                    "Cannot hand the service restart off, exiting instead: {:#}",
                    e
                ),
            }
            info!(
                code = SELF_RESTART_EXIT_CODE,
                "Exiting so the service manager restarts the client"
            );
            std::process::exit(SELF_RESTART_EXIT_CODE);
        });

        // Start machine heartbeat run manager
        self.machine_heartbeat_run_manager.start();
        self.machine_timezone_run_manager.start();

        // One-shot hostname and OS reports: client startup covers both machine and client restarts.
        self.hostname_report_publisher.publish().await;
        self.os_info_report_publisher.publish().await;

        self.tool_installation_listener.start().await?;
        self.tool_update_listener.start().await?;
        self.tool_uninstall_listener.start().await?;
        self.client_update_listener.start().await?;
        self.client_uninstall_listener.start().await?;

        self.remote_access_message_listener.start().await?;

        // Recover interrupted runs strictly before any execution listener can accept new ones
        if let Err(e) = self.result_store.recover(&self.feature_flags).await {
            error!("Failed to recover interrupted runs: {:#}", e);
        }
        self.result_outbox_run_manager.wake();

        info!("Starting command execution listener...");
        self.command_execution_listener.start().await?;
        info!("Command execution listener started");
        info!("Starting script execution listener...");
        self.script_execution_listener.start().await?;
        info!("Script execution listener started");
        info!("Starting script bootstrap execution listener...");
        self.script_bootstrap_execution_listener.start().await?;
        info!("Script bootstrap execution listener started");
        info!("Starting software execution listener...");
        self.software_execution_listener.start().await?;
        info!("Software execution listener started");
        info!("Starting script schedule execution listener...");
        self.script_schedule_execution_listener.start().await?;
        info!("Script schedule execution listener started");

        self.package_manager_report_run_manager.start();
        if let Some(os_updates_report) = &self.os_updates_report_run_manager {
            os_updates_report.start();
        } else {
            tokio::task::spawn_blocking(services::os_updates::auto_update::give_back);
        }
        if let Some(package_update) = &self.package_update {
            package_update.manager.start();
        }
        if let Some(os_update_install) = &self.os_update_install {
            os_update_install.worker.start();
        }
        self.package_adopt.runner.start();
        tokio::spawn(crate::doctor::runtimes::heal_on_start(
            self.directory_manager.secured_dir().to_path_buf(),
            self.feature_flags.is_enabled(Feature::Chocolatey),
            self.runtime_gates.clone(),
        ));

        // Start mesh self-heal watcher (re-fetch .msh + bounce agent if held on a stale MeshID).
        self.mesh_self_heal_service.run().await?;

        // Replay installs that failed midway and left a tool without its agent
        self.tool_install_retry_service.start();

        // Start tool connection processing manager
        self.tool_connection_processing_manager.run().await?;

        // Initialize logging
        let config_guard = self.config.read().await;
        info!(
            "Initializing logging with level: {}",
            config_guard.client.log_level
        );
        drop(config_guard); // Release the lock

        // Initialize metrics collection
        metrics::init()?;

        // Start periodic health checks
        self.directory_manager.perform_health_check()?;

        // Keep the client running
        loop {
            tokio::time::sleep(tokio::time::Duration::from_secs(1)).await;
        }

        #[allow(unreachable_code)]
        Ok(())
    }
}
