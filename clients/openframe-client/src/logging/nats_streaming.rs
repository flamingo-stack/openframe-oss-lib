use anyhow::{Context, Result};
use async_nats::jetstream;
use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tokio::sync::mpsc;
use tokio::time::{interval, timeout, Duration, MissedTickBehavior};
use tracing::{debug, error, info};

use crate::platform::directories::get_chat_logs_directory;
use crate::platform::user_session::user_homes;
use crate::platform::DirectoryManager;
use crate::services::deactivation_service::SUSPENDED_RECONNECT_DELAY;
use crate::services::device_data_fetcher::DeviceDataFetcher;
use crate::services::{
    AgentConfigurationService, DeactivationService, InitialConfigurationService,
    InstalledToolsService, LogKeyService, MachineIdService, MACHINE_ID_HEADER,
};

use super::log_parser::LogBatchMessage;
use super::log_rotation::LogRotationManager;
use super::log_source::{FileLogSource, LogSource, LogSourceKind, LogSourceRegistry};

const BATCH_INTERVAL_SECS: u64 = 60;
const MAX_LOGS_PER_BATCH: usize = 50;
const MAX_BATCHES_PER_TICK: usize = 10;
/// Next tick after one that hit MAX_BATCHES_PER_TICK: 3000 lines a minute per device while a backlog lasts.
const BACKLOG_INTERVAL_SECS: u64 = 10;
/// Fast ticks in a row (about 5 minutes, 15 000 lines) before a device that is still behind falls back to the
/// regular pace, so a source that logs over 500 lines a minute all the time cannot keep the fast pace forever.
const MAX_BACKLOG_TICKS: u32 = 30;
const PUBLISH_TIMEOUT_SECS: u64 = 30;
/// Failed publishes in a row after which the logs client is replaced instead of retried forever.
const MAX_PUBLISH_FAILURES: u32 = 3;
const RECONNECT_DELAY_SECS: u64 = 5;
/// About 3 minutes of retries (3 hours while paused); a dropped client stops instead of reconnecting forever, a live one is rebuilt.
const MAX_RECONNECTS: usize = 36;
const KEY_CHECK_INTERVAL_SECS: u64 = 10;
const SOURCE_DISCOVERY_INTERVAL_SECS: u64 = 30;
const NATS_SUBJECT: &str = "agents.logs";

/// Credential handed to the logs gateway: the log key, or the enrollment key until the device holds one.
#[derive(Debug, PartialEq)]
pub enum LogStreamKey {
    Log(String),
    Initial(String),
}

impl LogStreamKey {
    fn header(&self) -> (&'static str, &str) {
        match self {
            Self::Log(key) => ("x-log-key", key),
            Self::Initial(key) => ("x-initial-key", key),
        }
    }

    fn kind(&self) -> &'static str {
        match self {
            Self::Log(_) => "log key",
            Self::Initial(_) => "initial key",
        }
    }
}

pub struct NatsLogConnection {
    jetstream: Option<jetstream::Context>,
    url: String,
    tenant_domain: String,
    key: LogStreamKey,
    machine_id: String,
    log_key_service: Arc<LogKeyService>,
    deactivation: Arc<DeactivationService>,
    /// Set once the client is replaced: a dropped client keeps the short delay while paused, so it runs out.
    replaced: Arc<AtomicBool>,
    reconnect_delay: Duration,
}

impl NatsLogConnection {
    pub fn new(
        url: String,
        tenant_domain: String,
        key: LogStreamKey,
        machine_id: String,
        log_key_service: Arc<LogKeyService>,
        deactivation: Arc<DeactivationService>,
    ) -> Self {
        Self {
            jetstream: None,
            url,
            tenant_domain,
            key,
            machine_id,
            log_key_service,
            deactivation,
            replaced: Arc::new(AtomicBool::new(false)),
            reconnect_delay: Duration::from_secs(RECONNECT_DELAY_SECS),
        }
    }

    #[cfg(test)]
    pub(crate) fn with_reconnect_delay(mut self, delay: Duration) -> Self {
        self.reconnect_delay = delay;
        self
    }

    pub async fn connect(&mut self) -> Result<()> {
        info!(
            "NATS logs: connecting to {} (tenant={}, auth={})",
            self.url,
            self.tenant_domain,
            self.key.kind()
        );

        let tenant_domain = self.tenant_domain.clone();
        let log_key_service = self.log_key_service.clone();
        let (key_header, key_value) = self.key.header();
        let deactivation = self.deactivation.clone();
        self.replaced.store(true, Ordering::Relaxed);
        self.replaced = Arc::new(AtomicBool::new(false));
        let replaced = self.replaced.clone();
        let reconnect_delay = self.reconnect_delay;
        let client = async_nats::ConnectOptions::new()
            .custom_header("x-tenant-domain", &self.tenant_domain)
            .custom_header(key_header, key_value)
            .custom_header(MACHINE_ID_HEADER, &self.machine_id)
            .retry_on_initial_connect()
            .max_reconnects(MAX_RECONNECTS)
            .reconnect_delay_callback(move |attempt| {
                if deactivation.is_suspended() && !replaced.load(Ordering::Relaxed) {
                    return SUSPENDED_RECONNECT_DELAY;
                }
                error!("NATS logs: reconnecting, attempt {}", attempt);
                reconnect_delay
            })
            .event_callback(move |event| {
                let tenant = tenant_domain.clone();
                let log_key_service = log_key_service.clone();
                async move {
                    match event {
                        async_nats::Event::Connected => {
                            info!("NATS logs: connected (tenant={})", tenant);
                        }
                        async_nats::Event::Disconnected => {
                            error!("NATS logs: disconnected (tenant={})", tenant);
                        }
                        async_nats::Event::ServerError(err) => {
                            error!("NATS logs: server error: {} (tenant={})", err, tenant);
                        }
                        async_nats::Event::ClientError(err) => {
                            error!("NATS logs: client error: {} (tenant={})", err, tenant);
                            log_key_service.connect_failed();
                        }
                        _ => {}
                    }
                }
            })
            .connect(&self.url)
            .await
            .context("Failed to connect to NATS logs endpoint")?;

        self.jetstream = Some(jetstream::new(client));
        info!("NATS logs: initial connection established");
        Ok(())
    }

    pub async fn publish(&self, payload: &LogBatchMessage) -> Result<()> {
        let js = self
            .jetstream
            .as_ref()
            .context("NATS log connection not initialized")?;

        let json = serde_json::to_vec(payload).context("Failed to serialize log batch")?;

        timeout(Duration::from_secs(PUBLISH_TIMEOUT_SECS), async {
            js.publish(NATS_SUBJECT, json.into())
                .await
                .context("Failed to publish log batch")?
                .await
                .context("Failed to receive publish acknowledgment")
        })
        .await
        .context("Timed out publishing log batch")??;

        debug!(
            "Published {} logs to NATS (ack received)",
            payload.logs.len()
        );
        Ok(())
    }
}

pub struct LogStreamingRunManager {
    server_host: String,
    tenant_domain: String,
    hostname: String,
    log_file_path: PathBuf,
    offset_file_path: PathBuf,
    initial_config_service: InitialConfigurationService,
    agent_config_service: AgentConfigurationService,
    installed_tools_service: InstalledToolsService,
    directory_manager: DirectoryManager,
    machine_id: String,
    log_key_service: Arc<LogKeyService>,
    deactivation: Arc<DeactivationService>,
}

impl LogStreamingRunManager {
    pub fn new(
        initial_config_service: &InitialConfigurationService,
        agent_config_service: &AgentConfigurationService,
        installed_tools_service: &InstalledToolsService,
        directory_manager: &DirectoryManager,
        log_key_service: &Arc<LogKeyService>,
        deactivation: &Arc<DeactivationService>,
    ) -> Result<Self> {
        let server_host = initial_config_service.get_server_url()?;
        let tenant_domain = extract_tenant_domain(&server_host);

        let device_data_fetcher = DeviceDataFetcher::new();
        let hostname = device_data_fetcher
            .get_hostname()
            .unwrap_or_else(|| "unknown".to_string());

        let log_file_path = directory_manager.logs_dir().join("openframe.log");
        let offset_file_path = directory_manager.secured_dir().join("log_stream_offset");
        let machine_id = MachineIdService::new(directory_manager).get_or_create()?;

        Ok(Self {
            server_host,
            tenant_domain,
            hostname,
            log_file_path,
            offset_file_path,
            initial_config_service: initial_config_service.clone(),
            agent_config_service: agent_config_service.clone(),
            installed_tools_service: installed_tools_service.clone(),
            directory_manager: directory_manager.clone(),
            machine_id,
            log_key_service: log_key_service.clone(),
            deactivation: deactivation.clone(),
        })
    }

    pub async fn start(self) -> Result<()> {
        tokio::spawn(async move {
            let key = self.wait_for_key().await;

            let mut connection = NatsLogConnection::new(
                format!("wss://{}/ws/nats-logs", self.server_host),
                self.tenant_domain.clone(),
                key,
                self.machine_id.clone(),
                self.log_key_service.clone(),
                self.deactivation.clone(),
            );

            loop {
                match connection.connect().await {
                    Ok(()) => break,
                    Err(e) => {
                        error!(
                            "Failed to connect to NATS logs: {:#}, retrying in {}s",
                            e, RECONNECT_DELAY_SECS
                        );
                        tokio::time::sleep(Duration::from_secs(RECONNECT_DELAY_SECS)).await;
                    }
                }
            }

            let registry = self.create_source_registry();

            let rotation_manager =
                LogRotationManager::new(self.log_file_path.clone(), self.offset_file_path.clone());

            let (source_tx, source_rx) = mpsc::channel::<Box<dyn LogSource>>(4);

            spawn_source_discovery(
                source_tx,
                self.installed_tools_service,
                self.directory_manager,
            );

            log_streaming_loop(
                registry,
                source_rx,
                rotation_manager,
                connection,
                Duration::from_secs(BATCH_INTERVAL_SECS),
                Duration::from_secs(BACKLOG_INTERVAL_SECS),
                self.hostname,
                self.tenant_domain,
                self.initial_config_service,
                self.agent_config_service,
            )
            .await;
        });

        Ok(())
    }

    fn create_source_registry(&self) -> LogSourceRegistry {
        let mut registry = LogSourceRegistry::new();

        let source = FileLogSource::new(
            LogSourceKind::Openframe,
            self.log_file_path.clone(),
            self.offset_file_path.clone(),
        );
        registry.register(Box::new(source));

        registry
    }

    fn stored_key(&self) -> Option<LogStreamKey> {
        choose_key(
            self.initial_config_service.get_log_key().ok(),
            self.initial_config_service.get_initial_key().ok(),
        )
    }

    async fn wait_for_key(&self) -> LogStreamKey {
        loop {
            if let Some(key) = self.stored_key() {
                info!("NATS log streaming: {} available, starting", key.kind());
                return key;
            }
            debug!("NATS log streaming: waiting for a key...");
            tokio::time::sleep(Duration::from_secs(KEY_CHECK_INTERVAL_SECS)).await;
        }
    }
}

fn spawn_source_discovery(
    tx: mpsc::Sender<Box<dyn LogSource>>,
    installed_tools_service: InstalledToolsService,
    directory_manager: DirectoryManager,
) {
    tokio::spawn(async move {
        let mut meshcentral_found = false;
        let mut chat_logs = HashSet::new();
        loop {
            tokio::time::sleep(Duration::from_secs(SOURCE_DISCOVERY_INTERVAL_SECS)).await;

            if !meshcentral_found {
                match create_meshcentral_source(&installed_tools_service, &directory_manager).await
                {
                    Some(source) => {
                        info!("Meshcentral log source discovered, registering");
                        if tx.send(source).await.is_err() {
                            return;
                        }
                        meshcentral_found = true;
                    }
                    None => {
                        debug!(
                            "Meshcentral not installed yet, will retry in {}s",
                            SOURCE_DISCOVERY_INTERVAL_SECS
                        );
                    }
                }
            }

            let homes = user_homes();
            for source in new_chat_sources(&mut chat_logs, &homes, directory_manager.secured_dir())
            {
                info!("openframe-chat log source discovered, registering");
                if tx.send(source).await.is_err() {
                    return;
                }
            }
        }
    });
}

/// One source per home folder whose chat log exists and is not streamed yet; `known` holds the streamed paths.
fn new_chat_sources(
    known: &mut HashSet<PathBuf>,
    homes: &[PathBuf],
    secured_dir: &Path,
) -> Vec<Box<dyn LogSource>> {
    let mut sources: Vec<Box<dyn LogSource>> = Vec::new();
    let chat_id = LogSourceKind::OpenframeChat.to_string();
    for home in homes {
        let log_path = get_chat_logs_directory(home).join(format!("{}.log", chat_id));
        if known.contains(&log_path) || !log_path.is_file() {
            continue;
        }
        let offset_path =
            secured_dir.join(format!("chat_log_offset_{:016x}", path_hash(&log_path)));
        known.insert(log_path.clone());
        sources.push(Box::new(FileLogSource::new_at_end(
            LogSourceKind::OpenframeChat,
            log_path,
            offset_path,
        )));
    }
    sources
}

/// FNV-1a of the path: an offset file name that stays the same across client builds.
fn path_hash(path: &Path) -> u64 {
    path.to_string_lossy()
        .bytes()
        .fold(0xcbf2_9ce4_8422_2325, |hash, byte| {
            (hash ^ u64::from(byte)).wrapping_mul(0x0100_0000_01b3)
        })
}

async fn create_meshcentral_source(
    installed_tools_service: &InstalledToolsService,
    directory_manager: &DirectoryManager,
) -> Option<Box<dyn LogSource>> {
    let meshcentral_id = LogSourceKind::Meshcentral.to_string();

    let tools = installed_tools_service.get_all().await.ok()?;
    let tool = tools
        .into_iter()
        .find(|t| t.tool_agent_id == meshcentral_id)?;
    tool.installation.executable_path()?;

    let tool_dir = directory_manager.app_support_dir().join(&meshcentral_id);
    let log_path = tool_dir.join(format!("{}.log", meshcentral_id));
    let offset_path = directory_manager
        .secured_dir()
        .join("meshcentral_log_offset");

    let source = FileLogSource::new(LogSourceKind::Meshcentral, log_path, offset_path);
    Some(Box::new(source))
}

#[allow(clippy::too_many_arguments)]
async fn log_streaming_loop(
    mut registry: LogSourceRegistry,
    mut source_rx: mpsc::Receiver<Box<dyn LogSource>>,
    rotation_manager: LogRotationManager,
    mut connection: NatsLogConnection,
    batch_interval: Duration,
    backlog_interval: Duration,
    hostname: String,
    tenant_domain: String,
    initial_config_service: InitialConfigurationService,
    agent_config_service: AgentConfigurationService,
) {
    let mut ticker = interval(batch_interval);
    // Ticks missed during sleep would fire back to back, and each failed publish counts towards a replacement.
    ticker.set_missed_tick_behavior(MissedTickBehavior::Delay);
    let mut file_position: u64 = rotation_manager.load_offset();
    let mut failures: u32 = 0;
    // Fast ticks since a tick last emptied every source.
    let mut fast_ticks: u32 = 0;

    loop {
        ticker.tick().await;
        if connection.deactivation.is_suspended() {
            continue;
        }

        // Drain any newly discovered sources
        while let Ok(source) = source_rx.try_recv() {
            registry.register(source);
        }

        let mut sent = 0;
        let mut drained = false;
        for _ in 0..MAX_BATCHES_PER_TICK {
            let logs = registry.read_all(MAX_LOGS_PER_BATCH);

            if logs.is_empty() {
                rotation_manager.rotate_if_ready(&mut file_position);
                drained = true;
                break;
            }

            let machine_id = agent_config_service.get_machine_id().ok();
            let organization_id = initial_config_service
                .get_org_id()
                .ok()
                .filter(|id| !id.trim().is_empty());

            let batch = LogBatchMessage {
                machine_id,
                hostname: hostname.clone(),
                tenant_domain: tenant_domain.clone(),
                organization_id,
                logs,
            };

            if let Err(e) = connection.publish(&batch).await {
                error!("Failed to publish log batch: {:#} - will retry", e);
                registry.rollback_all();
                failures += 1;
                if failures >= MAX_PUBLISH_FAILURES {
                    error!(
                        "NATS logs: {} publishes failed in a row; replacing the client",
                        failures
                    );
                    failures = 0;
                    if let Err(e) = connection.connect().await {
                        error!("NATS logs: failed to replace the client: {:#}", e);
                    }
                }
                break;
            }
            failures = 0;
            sent += 1;
            registry.commit_all();
            file_position = rotation_manager.load_offset();
            rotation_manager.rotate_if_ready(&mut file_position);
        }
        if drained {
            if fast_ticks > 0 {
                info!("NATS logs: backlog drained after {} fast runs", fast_ticks);
            }
            fast_ticks = 0;
        } else if sent == MAX_BATCHES_PER_TICK && fast_ticks < MAX_BACKLOG_TICKS {
            if fast_ticks == 0 {
                info!(
                    "NATS logs: backlog, sending every {}s",
                    backlog_interval.as_secs()
                );
            }
            fast_ticks += 1;
            if fast_ticks == MAX_BACKLOG_TICKS {
                info!(
                    "NATS logs: still behind after {} fast runs, back to every {}s",
                    fast_ticks,
                    batch_interval.as_secs()
                );
            }
            ticker.reset_after(backlog_interval);
        }
    }
}

/// The log key once the device holds one, else the enrollment key still on disk.
fn choose_key(log_key: Option<String>, initial_key: Option<String>) -> Option<LogStreamKey> {
    if let Some(key) = log_key.filter(|key| !key.is_empty()) {
        return Some(LogStreamKey::Log(key));
    }
    initial_key
        .filter(|key| !key.is_empty())
        .map(LogStreamKey::Initial)
}

fn extract_tenant_domain(server_host: &str) -> String {
    server_host
        .strip_prefix("api.")
        .unwrap_or(server_host)
        .to_string()
}

#[cfg(test)]
#[path = "nats_streaming_tests.rs"]
mod tests;
