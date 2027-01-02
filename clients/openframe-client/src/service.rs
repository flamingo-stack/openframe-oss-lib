use anyhow::{Context, Result};
use std::path::PathBuf;
use tokio::runtime::Runtime;
use tracing::{debug, error, info, warn};

use crate::installation_initial_config_service::{
    InstallConfigParams, InstallationInitialConfigService,
};
use crate::platform::machine_info_persistence::{self, PersistedMachineInfo};
use crate::platform::permissions::{Capability, PermissionUtils};
use crate::platform::system_service;
use crate::service_adapter::{CrossPlatformServiceManager, RecoveryConfig, ServiceConfig};
use crate::services::{
    AgentConfigurationService, AgentRegistrationService, DeregistrationService,
    InitialConfigurationService, MachineIdService,
};
use crate::utils::fs::CorruptJson;
use crate::{platform::DirectoryManager, Client};

#[cfg(windows)]
use std::sync::Arc;

#[cfg(windows)]
use windows_service::{
    define_windows_service,
    service::{
        ServiceControl, ServiceControlAccept, ServiceExitCode, ServiceState, ServiceStatus,
        ServiceType,
    },
    service_control_handler::{self, ServiceControlHandlerResult, ServiceStatusHandle},
    service_dispatcher,
};

const SERVICE_NAME: &str = "client";
const DISPLAY_NAME: &str = "OpenFrame Client Service";
const DESCRIPTION: &str = "OpenFrame client service for remote management and monitoring";

// Windows SCM recovery policy: restart on every failure after a 5-minute delay,
// reset the failure counter after a full day of clean operation.
const FIRST_RESTART_SERVICE_SECS: u64 = 10;
const SECOND_RESTART_SERVICE_SECS: u64 = 60;
const SUBSEQUENT_RESTART_SERVICE_SECS: u64 = 300;
const RECOVERY_RESET_PERIOD_DAYS: u32 = 1;

// Full service identifier used by all platforms
// Format: "com.openframe.{SERVICE_NAME}" -> "com.openframe.client"
pub const FULL_SERVICE_NAME: &str = "com.openframe.client";

/// Makes the service only idle; a reinstall uses it to check the new binary.
#[cfg(target_os = "windows")]
pub(crate) const TRIAL_START_ARG: &str = "--trial-start";

/// Older installers set it on the uninstall they launch, so a reinstall keeps the machine registered.
pub const REINSTALL_ENV: &str = "OPENFRAME_REINSTALL";

const DIRECTORY_ATTEMPTS: u32 = 5;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct UninstallPlan {
    pub deregister: bool,
    #[cfg_attr(not(target_os = "windows"), allow(dead_code))]
    pub leave_mdm: bool,
}

impl UninstallPlan {
    pub(crate) fn for_reinstall_flag(flag: Option<&str>) -> Self {
        let removal = flag != Some("1");
        Self {
            deregister: removal,
            leave_mdm: removal,
        }
    }
}

// Define the Windows service entry point
#[cfg(windows)]
define_windows_service!(ffi_service_main, windows_service_main);

/// Windows service main function - called by SCM
#[cfg(windows)]
fn windows_service_main(args: Vec<std::ffi::OsString>) {
    let trial = args.iter().any(|arg| arg == TRIAL_START_ARG);

    // Create shutdown signal channel
    let (shutdown_tx, shutdown_rx) = std::sync::mpsc::channel::<()>();
    let shutdown_tx = Arc::new(std::sync::Mutex::new(Some(shutdown_tx)));

    // Register service control handler with PROPER stop handling
    let status_handle = match service_control_handler::register(FULL_SERVICE_NAME, {
        let shutdown_tx = Arc::clone(&shutdown_tx);
        move |control_event| {
            match control_event {
                ServiceControl::Stop | ServiceControl::Shutdown => {
                    info!("Received stop/shutdown signal from Windows SCM");

                    // Send shutdown signal
                    if let Some(tx) = shutdown_tx.lock().unwrap().take() {
                        let _ = tx.send(());
                    }

                    ServiceControlHandlerResult::NoError
                }
                ServiceControl::Interrogate => ServiceControlHandlerResult::NoError,
                _ => ServiceControlHandlerResult::NotImplemented,
            }
        }
    }) {
        Ok(handle) => handle,
        Err(e) => {
            eprintln!("Failed to register service control handler: {:?}", e);
            return;
        }
    };

    // Report that the service is running
    let _ = set_service_status(
        &status_handle,
        ServiceState::Running,
        ServiceExitCode::Win32(0),
    );

    // Create a Tokio runtime and run the service core
    let rt = match Runtime::new() {
        Ok(runtime) => runtime,
        Err(e) => {
            eprintln!("Failed to create Tokio runtime: {:?}", e);
            let _ = set_service_status(
                &status_handle,
                ServiceState::Stopped,
                ServiceExitCode::ServiceSpecific(1),
            );
            return;
        }
    };

    // Run service with shutdown signal
    let result = rt.block_on(async {
        // Spawn service core
        let service_handle = tokio::spawn(async move {
            if trial {
                info!("Trial start of a reinstall, idling until stopped");
                std::future::pending::<()>().await;
            }
            Service::run().await
        });

        // Wait for either service completion or shutdown signal
        tokio::select! {
            result = service_handle => {
                info!("Service core completed");
                result.unwrap_or_else(|e| Err(anyhow::anyhow!("Service panicked: {}", e)))
            }
            _ = tokio::task::spawn_blocking(move || shutdown_rx.recv()) => {
                info!("Shutdown signal received, stopping service...");
                Ok(())
            }
        }
    });

    if let Err(e) = result {
        error!("Service core failed: {:#}", e);
        let _ = set_service_status(
            &status_handle,
            ServiceState::Stopped,
            ServiceExitCode::ServiceSpecific(1),
        );
    } else {
        info!("Service stopped gracefully");
        let _ = set_service_status(
            &status_handle,
            ServiceState::Stopped,
            ServiceExitCode::Win32(0),
        );
    }
}

/// Helper function to set service status
#[cfg(windows)]
fn set_service_status(
    status_handle: &ServiceStatusHandle,
    state: ServiceState,
    exit_code: ServiceExitCode,
) -> Result<()> {
    let status = ServiceStatus {
        service_type: ServiceType::OWN_PROCESS,
        current_state: state,
        controls_accepted: if state == ServiceState::Running {
            ServiceControlAccept::STOP | ServiceControlAccept::SHUTDOWN
        } else {
            ServiceControlAccept::empty()
        },
        exit_code,
        checkpoint: 0,
        wait_hint: std::time::Duration::from_secs(5),
        process_id: None,
    };

    status_handle
        .set_service_status(status)
        .context("Failed to set service status")
}

pub struct Service;

impl Default for Service {
    fn default() -> Self {
        Self::new()
    }
}

impl Service {
    pub fn new() -> Self {
        Self
    }

    /// Check if the service is already installed on the system
    pub fn is_installed() -> bool {
        #[cfg(target_os = "windows")]
        {
            crate::platform::system_service::service_exists(FULL_SERVICE_NAME)
        }

        #[cfg(target_os = "macos")]
        {
            // Check if launchd plist exists
            // Service manager creates plist as: /Library/LaunchDaemons/{service_label}.plist
            let plist_path = std::path::PathBuf::from(format!(
                "/Library/LaunchDaemons/{}.plist",
                FULL_SERVICE_NAME
            ));
            plist_path.exists()
        }

        #[cfg(target_os = "linux")]
        {
            // Check if systemd service exists
            // Service manager creates unit as: /etc/systemd/system/{service_label}.service
            let service_path = std::path::PathBuf::from(format!(
                "/etc/systemd/system/{}.service",
                FULL_SERVICE_NAME
            ));
            service_path.exists()
        }
    }

    /// Locks the whole data folder, logs what the lock found and says whether it succeeded; on Windows logging setup locks only its top folders.
    pub(crate) async fn lock_data_folder(dir_manager: &DirectoryManager) -> bool {
        let locked = crate::platform::secured_lock::apply(dir_manager).await;
        crate::platform::secured_lock::log(&locked);
        locked.1.is_ok()
    }

    /// The data folder before initial_config.json lands in secured: locked and, on Windows, `secured` emptied.
    async fn prepare_data_folder(dir_manager: &DirectoryManager) -> Result<()> {
        Self::lock_data_folder(dir_manager).await;
        // Users could write there before the lock, and agent state they planted would run as SYSTEM.
        #[cfg(windows)]
        for entry in std::fs::read_dir(dir_manager.secured_dir())
            .with_context(|| format!("Failed to empty {}", dir_manager.secured_dir().display()))?
        {
            let entry = entry?;
            let path = entry.path();
            let file_type = entry.file_type()?;
            // A tool process the old install left running may still hold the files the agent writes for tools, never its state.
            let tool_input = entry.file_name() == openframe_common::auth::shared_token::FILE_NAME
                || path.extension()
                    == Some(
                        crate::services::ToolCommandParamsResolver::ENROLL_SECRET_EXTENSION
                            .as_ref(),
                    );
            // A runtime install the doctor started before the install can still be running.
            let runtime_install =
                crate::doctor::healing::is_runtime_install_file(dir_manager.secured_dir(), &path);
            let may_stay = file_type.is_file() && (tool_input || runtime_install);
            let mut attempt = 1;
            let removed = loop {
                let removed = if file_type.is_dir() {
                    std::fs::remove_dir_all(&path)
                } else {
                    std::fs::remove_file(&path)
                };
                match removed {
                    Err(e) if e.kind() == std::io::ErrorKind::NotFound => break Ok(()),
                    // Antivirus can briefly hold what the old agent left, as in recreate_directories.
                    Err(e) if !may_stay && attempt < DIRECTORY_ATTEMPTS => {
                        warn!(
                            "Failed to remove {} (attempt {attempt}): {:#}",
                            path.display(),
                            e
                        );
                        attempt += 1;
                        tokio::time::sleep(std::time::Duration::from_secs(1)).await;
                    }
                    removed => break removed,
                }
            };
            match removed {
                Err(e) if may_stay => warn!("Leaving {}, still in use: {:#}", path.display(), e),
                removed => {
                    removed.with_context(|| format!("Failed to empty {}", path.display()))?
                }
            }
        }
        Ok(())
    }

    /// Install the service on the current platform
    pub async fn install(params: InstallConfigParams) -> Result<()> {
        let reinstall = Self::is_installed();
        if reinstall {
            info!("Existing Installation Detected\n");
            info!("An existing OpenFrame installation was found\n");

            // Pre-1.0.0 clients never wrote the machine-info store; backfill it before uninstall wipes their agent config.
            info!("Checking if persisted machine info exists...");
            let persisted_machine_info = AgentRegistrationService::read_persisted_credentials()
                .await
                .unwrap_or_else(|e| {
                    warn!("Failed to read persisted machine info: {}", e);
                    None
                });
            if persisted_machine_info.is_none() {
                info!("No persisted machine info found, trying to read from agent config...");
                match AgentConfigurationService::new(DirectoryManager::new())
                    .and_then(|config_service| config_service.get_registration_credentials())
                {
                    Ok((machine_id, client_secret))
                        if !machine_id.trim().is_empty() && !client_secret.trim().is_empty() =>
                    {
                        let machine_info = PersistedMachineInfo {
                            machine_id,
                            client_secret,
                            user_id: None,
                            local_machine_id: None,
                        };
                        match machine_info_persistence::write(&machine_info) {
                            Ok(()) => info!("Machine info persisted successfully"),
                            Err(e) => error!("Failed to persist machine info: {}", e),
                        }
                    }
                    Ok(_) => {
                        info!("Agent config has no registration credentials, skipping backfill")
                    }
                    Err(e) => warn!("Failed to read machine info from agent config: {}", e),
                }
            } else {
                info!("Persisted machine info was found");
            }
            MachineIdService::new(&DirectoryManager::new()).keep_with_machine_info();
        }

        info!("Installing OpenFrame service");
        let dir_manager = DirectoryManager::new();
        dir_manager
            .perform_health_check()
            .map_err(|e| anyhow::anyhow!("Directory health check failed: {}", e))?;
        if !reinstall {
            Self::prepare_data_folder(&dir_manager).await?;
        }

        // Get the current executable path
        let current_exe_path =
            std::env::current_exe().context("Failed to get current executable path")?;

        // Determine the standard installation location for the binary
        let install_path = Self::get_install_location();
        let service = Self::service_manager(&dir_manager, install_path.clone());

        // Validate before the old agent is touched
        let config = Self::install_configuration(params, reinstall, &dir_manager)?;
        if let Some(config) = &config {
            crate::services::agent_registration_service::ensure_key_accepted(config, &dir_manager)
                .await?;
        }

        #[cfg(target_os = "linux")]
        let replaced = None::<()>;
        #[cfg(any(target_os = "windows", target_os = "macos"))]
        let replaced = if reinstall {
            crate::platform::reinstall::replace_agent(&service, &dir_manager, &current_exe_path)
                .await?
        } else {
            None
        };
        let installed: Result<()> = async {
            if reinstall {
                // Removed with the old agent; launchd needs the working directory
                Self::recreate_directories(&dir_manager).await?;
                // Only now: the old agent's removal reads its state there, and a failed takeover keeps it.
                Self::prepare_data_folder(&dir_manager).await?;
            }

            if let Some(config) = config {
                InitialConfigurationService::new(dir_manager.clone())
                    .and_then(|service| service.save(&config))
                    .context("Failed to save initial configuration")?;
            }

            if replaced.is_none() {
                #[cfg(target_os = "windows")]
                crate::platform::windows_cleanup::stop_binary_cleanup_scripts(&install_path).await;
                if current_exe_path != install_path {
                    // Left by an agent whose service is gone
                    #[cfg(target_os = "windows")]
                    crate::platform::process_kill::kill_processes_running_from(&install_path).await;
                    crate::platform::binary_swap::place_binary(&current_exe_path, &install_path)
                        .await?;
                    info!(
                        "Binary installed successfully. You can now use 'openframe-client' command from anywhere."
                    );
                } else {
                    info!(
                        "Binary is already in the standard location: {}",
                        install_path.display()
                    );
                }
            }

            #[cfg(target_os = "windows")]
            {
                if let Some(bin_dir) = install_path.parent() {
                    info!("Adding {} to system PATH", bin_dir.display());
                    match Self::add_to_windows_path(bin_dir) {
                        Ok(()) => {
                            info!("⚠️  Please restart your terminal to use 'openframe-client' command")
                        }
                        // The old agent is gone, so the new one must start anyway
                        Err(e) if reinstall => warn!("Failed to add to PATH: {:#}", e),
                        Err(e) => return Err(e).context("Failed to add to PATH"),
                    }
                }
            }

            if replaced.is_some() {
                // Something may have started it during the removal, and a running agent does not read the new settings
                if let Err(e) = system_service::stop_service(FULL_SERVICE_NAME, false).await {
                    warn!("Failed to stop the service before its start: {:#}", e);
                }
            }
            #[cfg(target_os = "windows")]
            if replaced.is_some() {
                system_service::start_service(FULL_SERVICE_NAME)
                    .await
                    .context("Failed to start the new agent")?;
            } else {
                service.install().context("Failed to install service")?;
            }
            #[cfg(target_os = "macos")]
            {
                if let Err(e) = system_service::enable_if_disabled(FULL_SERVICE_NAME).await {
                    warn!("Failed to check whether the service is disabled: {:#}", e);
                }
                service.install().context("Failed to install service")?;
            }
            #[cfg(target_os = "linux")]
            service.install().context("Failed to install service")?;

            #[cfg(target_os = "windows")]
            if let Err(e) = crate::platform::apps_entry::register(&Self::get_install_location()) {
                warn!("Failed to register Apps & Features entry: {:#}", e);
            }

            #[cfg(any(target_os = "windows", target_os = "macos"))]
            system_service::verify_keeps_running(FULL_SERVICE_NAME)
                .await
                .context("The new agent was installed but does not run")?;
            Ok(())
        }
        .await;
        #[cfg(any(target_os = "windows", target_os = "macos"))]
        let installed = match replaced {
            Some(replaced) => replaced.settle(&dir_manager, installed).await,
            None => installed,
        };
        installed?;

        info!("OpenFrame service installed successfully");
        Ok(())
    }

    /// None: the configuration comes later, from `openframe-client auth`.
    fn install_configuration(
        params: InstallConfigParams,
        reinstall: bool,
        dir_manager: &DirectoryManager,
    ) -> Result<Option<crate::models::InitialConfiguration>> {
        if !params.is_parameterless() {
            return InstallationInitialConfigService::build(params)
                .map(Some)
                .context("Failed to process initial configuration during service installation");
        }
        // Without a key the new agent could not register, and the device would go offline
        anyhow::ensure!(
            !(reinstall && InitialConfigurationService::new(dir_manager.clone())?.is_configured()),
            "This device already has a connected agent. To reinstall it, run the install command from Add device"
        );
        info!("Parameterless install — configuration deferred to 'openframe-client auth'");
        Ok(None)
    }

    /// Antivirus can briefly hold a folder the uninstall just removed.
    async fn recreate_directories(dir_manager: &DirectoryManager) -> Result<()> {
        let mut attempt = 1;
        loop {
            match dir_manager.ensure_directories() {
                Err(e) if attempt < DIRECTORY_ATTEMPTS => {
                    warn!(
                        "Failed to create the agent directories (attempt {attempt}): {:#}",
                        e
                    );
                    attempt += 1;
                    tokio::time::sleep(std::time::Duration::from_secs(1)).await;
                }
                created => return created.map_err(Into::into),
            }
        }
    }

    fn service_manager(
        dir_manager: &DirectoryManager,
        exec_path: PathBuf,
    ) -> CrossPlatformServiceManager {
        // Determine platform-specific user and group values
        let (user_name, group_name) = match std::env::consts::OS {
            "windows" => (Some("LocalSystem".to_string()), None),
            "macos" => (Some("root".to_string()), Some("wheel".to_string())),
            "linux" => (Some("root".to_string()), Some("root".to_string())),
            _ => (None, None),
        };

        // Create a full configuration for the service with all enhanced options
        CrossPlatformServiceManager::with_config(ServiceConfig {
            name: SERVICE_NAME.to_string(),
            display_name: DISPLAY_NAME.to_string(),
            description: DESCRIPTION.to_string(),
            exec_path,
            run_at_load: true,
            keep_alive: true,
            restart_on_crash: true,
            restart_throttle_seconds: 10,
            working_directory: Some(dir_manager.app_support_dir().to_path_buf()),
            stdout_path: Some(dir_manager.logs_dir().join("daemon_output.log")),
            stderr_path: Some(dir_manager.logs_dir().join("daemon_error.log")),
            user_name,
            group_name,
            file_limit: Some(4096),
            exit_timeout_seconds: Some(10),
            is_interactive: true,
            recovery: Some(RecoveryConfig {
                first_restart_secs: FIRST_RESTART_SERVICE_SECS,
                second_restart_secs: SECOND_RESTART_SERVICE_SECS,
                subsequent_restart_secs: SUBSEQUENT_RESTART_SERVICE_SECS,
                reset_period_days: RECOVERY_RESET_PERIOD_DAYS,
                enable_on_non_crash_failures: true,
            }),
            ..ServiceConfig::default()
        })
    }

    /// Uninstall the service on the current platform
    pub async fn uninstall() -> Result<()> {
        // Check if we have admin privileges
        if !PermissionUtils::is_admin() {
            error!("Service uninstallation requires admin/root privileges");
            return Err(anyhow::anyhow!(
                "Admin/root privileges required for service uninstallation"
            ));
        }

        info!("Uninstalling OpenFrame service");

        let dir_manager = DirectoryManager::new();
        let install_path = Self::get_install_location();

        let plan = UninstallPlan::for_reinstall_flag(std::env::var(REINSTALL_ENV).ok().as_deref());

        // Deregistration runs inside the platform flow, after the stopped service can no longer heartbeat.
        let deregistration_service = if !plan.deregister {
            info!("Reinstall in progress, skipping platform deregistration and leaving MDM");
            None
        } else {
            DeregistrationService::new(&dir_manager)
                .map_err(|e| {
                    warn!(
                        "Failed to initialize deregistration service, skipping: {:#}",
                        e
                    )
                })
                .ok()
        };

        crate::platform::uninstall::remove_legacy_alias(&install_path);

        // Call platform-specific uninstall implementation
        #[cfg(target_os = "windows")]
        {
            crate::platform::uninstall::uninstall_windows(
                &dir_manager,
                &install_path,
                deregistration_service,
                plan.leave_mdm,
            )
            .await
        }

        #[cfg(target_os = "macos")]
        {
            crate::platform::uninstall::uninstall_macos(
                &dir_manager,
                &install_path,
                deregistration_service,
            )
            .await
        }
    }

    /// Run the service core logic.
    pub async fn run() -> Result<()> {
        // Common code for all platforms
        info!("Starting OpenFrame service core");

        // Initialize directory manager based on environment
        let dir_manager = if std::env::var("OPENFRAME_DEV_MODE").is_ok() {
            info!("Service running in development mode, using user directories");
            DirectoryManager::for_development()
        } else {
            DirectoryManager::new()
        };

        // Check if we have capability to access required resources
        let _can_read_logs = PermissionUtils::has_capability(Capability::ReadSystemLogs);
        let can_write_logs = PermissionUtils::has_capability(Capability::WriteSystemLogs);

        if !can_write_logs {
            warn!("Process doesn't have privileges to write to system logs");
        }

        // Perform health check before starting
        if let Err(e) = dir_manager.perform_health_check() {
            error!("Directory health check failed: {:#}", e);
            return Err(e.into());
        }
        // Before registration and the awaiting-auth gate, so no secret is ever readable by users.
        let data_folder_locked = Self::lock_data_folder(&dir_manager).await;

        // Repair PATH registry type if corrupted by a previous version
        #[cfg(target_os = "windows")]
        crate::platform::windows_path_migration::run();

        #[cfg(target_os = "windows")]
        crate::platform::apps_entry::refresh(&Self::get_install_location());

        crate::platform::uninstall::remove_legacy_alias(&Self::get_install_location());

        // Awaiting-auth gate: after a parameterless install there is no initial
        // configuration yet, and constructing the client without one would fail and
        // crash-loop the service. Idle here until `openframe-client auth` writes it.
        let initial_config_service =
            crate::services::InitialConfigurationService::new(dir_manager.clone())
                .context("Failed to initialize initial configuration service")?;
        if !initial_config_service.is_configured() {
            match initial_config_service.get_server_url() {
                Err(e) if e.is::<CorruptJson>() => error!(
                    "{:#}; replace it by running 'openframe-client auth' with your tenant parameters",
                    e
                ),
                _ => {}
            }
            info!(
                "Not authenticated yet — waiting for configuration (run 'openframe-client auth' with your tenant parameters)"
            );
            loop {
                tokio::time::sleep(std::time::Duration::from_secs(
                    crate::config::update_config::AWAITING_AUTH_POLL_SECS,
                ))
                .await;
                if initial_config_service.is_configured() {
                    info!("Configuration detected — starting the client");
                    break;
                }
            }
        }

        // Initialize the client
        let client = Client::new()?;

        // Start the client
        client.start(data_folder_locked).await
    }

    /// Restart the service so a freshly written configuration is picked up now.
    /// Needed for more than speed: the configuration is read once, when the client is
    /// constructed, so re-running `auth` on an already-running client would otherwise
    /// have no effect until the next restart.
    ///
    /// Errors only when the service was stopped and could not be started again — nothing
    /// restarts an explicitly stopped service, so that case has to reach the operator.
    pub async fn nudge_restart() -> Result<()> {
        if !Self::is_installed() {
            return Ok(());
        }

        // Only start what we actually stopped: if the stop fails the service is still
        // running, and the awaiting-auth poll picks the configuration up on its own.
        if let Err(e) =
            crate::platform::system_service::stop_service(FULL_SERVICE_NAME, false).await
        {
            debug!(
                "Could not stop the service to apply configuration, leaving it running: {:#}",
                e
            );
            return Ok(());
        }

        crate::platform::system_service::start_service(FULL_SERVICE_NAME)
            .await
            .context("Failed to start the service after saving the configuration")
    }

    /// Get the standard installation location for the OpenFrame binary
    /// This is a location in the system PATH where the binary will be accessible globally
    pub fn get_install_location() -> PathBuf {
        #[cfg(target_os = "macos")]
        {
            PathBuf::from("/usr/local/bin/openframe-client")
        }

        #[cfg(target_os = "linux")]
        {
            PathBuf::from("/usr/local/bin/openframe-client")
        }

        #[cfg(target_os = "windows")]
        {
            crate::platform::directories::get_install_directory()
                .join("bin")
                .join("openframe-client.exe")
        }
    }

    /// Run as a service on the current platform
    pub fn run_as_service() -> Result<()> {
        // Check if we have necessary capabilities for running as a service
        if !PermissionUtils::has_capability(Capability::ManageServices)
            && !PermissionUtils::has_capability(Capability::WriteSystemDirectories)
        {
            // Log warning but continue - we might be running as a specialized service account
            warn!("Process doesn't have full administrative privileges");
        }

        // Log which platform we're running on
        let platform = match std::env::consts::OS {
            "windows" => "Windows Service",
            "macos" => "macOS LaunchDaemon",
            "linux" => "Linux systemd",
            _ => "Unknown platform",
        };

        info!("Running as {} service", platform);

        // Windows: use service dispatcher to properly initialize as a service
        #[cfg(windows)]
        {
            info!("Starting Windows service dispatcher");
            // This call blocks and never returns while the service is running
            // The actual service logic runs in windows_service_main()
            service_dispatcher::start(FULL_SERVICE_NAME, ffi_service_main)
                .context("Failed to start service dispatcher")?;
            Ok(())
        }

        // For Unix-like platforms (macOS, Linux), run directly with async runtime
        #[cfg(not(windows))]
        {
            let rt = Runtime::new().context("Failed to create Tokio runtime")?;
            rt.block_on(Self::run())
        }
    }

    /// Add a directory to the Windows system PATH.
    /// Preserves the original registry value type (REG_EXPAND_SZ) so that
    /// %SystemRoot% and similar variables keep working.
    #[cfg(target_os = "windows")]
    fn add_to_windows_path(dir: &std::path::Path) -> Result<()> {
        use winreg::enums::*;
        use winreg::RegKey;

        let hklm = RegKey::predef(HKEY_LOCAL_MACHINE);
        let env = hklm
            .open_subkey_with_flags(
                "SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment",
                KEY_READ | KEY_WRITE,
            )
            .context("Failed to open registry key - admin rights required")?;

        let raw_value = env
            .get_raw_value("Path")
            .context("Failed to read PATH from registry")?;
        let current_path = Self::reg_value_to_string(&raw_value);

        let dir_str = dir.to_string_lossy();

        if current_path
            .split(';')
            .any(|p| p.trim().eq_ignore_ascii_case(dir_str.trim()))
        {
            info!("Directory already in PATH: {}", dir_str);
            return Ok(());
        }

        let new_path = if current_path.ends_with(';') {
            format!("{}{}", current_path, dir_str)
        } else {
            format!("{};{}", current_path, dir_str)
        };

        env.set_raw_value(
            "Path",
            &Self::string_to_reg_value(&new_path, raw_value.vtype),
        )
        .context("Failed to write PATH to registry")?;

        Self::broadcast_environment_change()?;

        info!("✓ Added {} to system PATH", dir_str);
        Ok(())
    }

    /// Remove a directory from the Windows system PATH.
    /// Preserves the original registry value type (REG_EXPAND_SZ).
    #[cfg(target_os = "windows")]
    pub(crate) fn remove_from_windows_path(dir: &std::path::Path) -> Result<()> {
        use winreg::enums::*;
        use winreg::RegKey;

        let hklm = RegKey::predef(HKEY_LOCAL_MACHINE);
        let env = hklm
            .open_subkey_with_flags(
                "SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment",
                KEY_READ | KEY_WRITE,
            )
            .context("Failed to open registry key - admin rights required")?;

        let raw_value = env
            .get_raw_value("Path")
            .context("Failed to read PATH from registry")?;
        let current_path = Self::reg_value_to_string(&raw_value);

        let dir_str = dir.to_string_lossy();

        let new_path: Vec<&str> = current_path
            .split(';')
            .filter(|p| !p.trim().eq_ignore_ascii_case(dir_str.trim()))
            .collect();

        let new_path = new_path.join(";");

        env.set_raw_value(
            "Path",
            &Self::string_to_reg_value(&new_path, raw_value.vtype),
        )
        .context("Failed to write PATH to registry")?;

        Self::broadcast_environment_change()?;

        info!("✓ Removed {} from system PATH", dir_str);
        Ok(())
    }

    /// Decode a raw registry value (UTF-16LE) into a Rust String.
    #[cfg(target_os = "windows")]
    fn reg_value_to_string(raw: &winreg::RegValue) -> String {
        String::from_utf16_lossy(
            &raw.bytes
                .as_chunks::<2>()
                .0
                .iter()
                .map(|c| u16::from_le_bytes(*c))
                .collect::<Vec<u16>>(),
        )
        .trim_end_matches('\0')
        .to_string()
    }

    /// Encode a Rust String into a raw registry value, preserving the given type.
    #[cfg(target_os = "windows")]
    fn string_to_reg_value(s: &str, vtype: winreg::enums::RegType) -> winreg::RegValue {
        let mut bytes: Vec<u8> = s.encode_utf16().flat_map(|c| c.to_le_bytes()).collect();
        bytes.push(0);
        bytes.push(0);
        winreg::RegValue { vtype, bytes }
    }

    /// Broadcast environment change notification to Windows
    #[cfg(target_os = "windows")]
    fn broadcast_environment_change() -> Result<()> {
        #[allow(unused_imports)]
        use windows::core::PCWSTR;
        use windows::Win32::Foundation::*;
        use windows::Win32::UI::WindowsAndMessaging::*;

        unsafe {
            let env_str: Vec<u16> = "Environment\0".encode_utf16().collect();
            SendMessageTimeoutW(
                HWND_BROADCAST,
                WM_SETTINGCHANGE,
                WPARAM(0),
                LPARAM(env_str.as_ptr() as isize),
                SMTO_ABORTIFHUNG,
                5000,
                None,
            );
        }

        Ok(())
    }
}

#[cfg(test)]
#[path = "service_tests.rs"]
mod tests;
