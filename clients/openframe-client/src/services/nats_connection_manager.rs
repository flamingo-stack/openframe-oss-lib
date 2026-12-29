use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::deactivation_service::{DeactivationService, SUSPENDED_RECONNECT_DELAY};
use crate::services::local_tls_config_provider::LocalTlsConfigProvider;
use crate::services::{
    AgentAuthService, InitialConfigurationService, MachineIdService, MACHINE_ID_HEADER,
};
use anyhow::{Context, Result};
use async_nats::http::{header::AUTHORIZATION, HeaderMap, HeaderValue};
use async_nats::rustls::{self, CertificateError, ClientConfig};
use async_nats::{Client, ConnectError, ConnectErrorKind, ConnectOptions, Event};
use std::error::Error;
use std::io;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::{broadcast, watch};
use tokio::time::{interval, timeout, MissedTickBehavior};
use tracing::{error, info, warn};

const PROBE_INTERVAL: Duration = Duration::from_secs(15);
const MAX_PROBE_GAP: Duration = Duration::from_secs(45);
const MIN_STALL_WINDOW: Duration = Duration::from_secs(90);
const MAX_STALL_WINDOW: Duration = Duration::from_secs(30 * 60);

fn widen_stall_window(current: Duration) -> Duration {
    (current * 3).min(MAX_STALL_WINDOW)
}

fn note_activity(last_activity: &Mutex<Instant>) {
    *last_activity.lock().unwrap() = Instant::now();
}

fn since_activity(last_activity: &Mutex<Instant>) -> Duration {
    last_activity.lock().unwrap().elapsed()
}

/// Why [`NatsConnectionManager::probe`] could not connect.
#[derive(Debug, PartialEq)]
pub(crate) enum ProbeError {
    Timeout,
    /// Before TLS was done, for the reason given.
    Unreachable(String),
    Certificate(CertificateError),
    Tls(rustls::Error),
    /// The certificates this device trusts could not be read.
    RootCertificates(String),
    /// After TLS: the HTTP status that answered the WebSocket upgrade, or none when it was cut.
    Upgrade(Option<u16>),
}

#[derive(Clone)]
pub struct NatsConnectionManager {
    client: Arc<watch::Sender<Option<Arc<Client>>>>,
    last_activity: Arc<Mutex<Instant>>,
    reconnect_tx: broadcast::Sender<()>,
    nats_server_url: String,
    config_service: AgentConfigurationService,
    tls_config_provider: LocalTlsConfigProvider,
    initial_configuration_service: InitialConfigurationService,
    auth_service: AgentAuthService,
    deactivation: Arc<DeactivationService>,
    machine_id_service: MachineIdService,
    reconnect_delay: Duration,
}

impl NatsConnectionManager {
    const NATS_DEVICE_USER: &'static str = "machine";
    const NATS_DEVICE_PASSWORD: &'static str = "";

    pub fn new(
        nats_server_url: String,
        config_service: AgentConfigurationService,
        initial_configuration_service: InitialConfigurationService,
        auth_service: AgentAuthService,
        tls_config_provider: LocalTlsConfigProvider,
        deactivation: Arc<DeactivationService>,
        machine_id_service: MachineIdService,
    ) -> Self {
        let (reconnect_tx, _) = broadcast::channel(16);
        let (client, _) = watch::channel(None);
        Self {
            client: Arc::new(client),
            last_activity: Arc::new(Mutex::new(Instant::now())),
            reconnect_tx,
            nats_server_url: nats_server_url.to_string(),
            config_service,
            tls_config_provider,
            initial_configuration_service,
            auth_service,
            deactivation,
            machine_id_service,
            reconnect_delay: Duration::from_secs(5),
        }
    }

    #[cfg(test)]
    pub(crate) fn with_reconnect_delay(mut self, delay: Duration) -> Self {
        self.reconnect_delay = delay;
        self
    }

    pub fn subscribe_reconnect(&self) -> broadcast::Receiver<()> {
        self.reconnect_tx.subscribe()
    }

    pub fn on_client_replaced(&self) -> watch::Receiver<Option<Arc<Client>>> {
        self.client.subscribe()
    }

    pub async fn connect(&self) -> Result<()> {
        // Server-assigned machine_id names the NATS connection; the local one goes in the header
        let machine_id = self.config_service.get_machine_id()?;
        let local_machine_id = self.machine_id_service.get();

        info!(
            hostname = %self.nats_server_url,
            "Connecting to NATS server"
        );

        let connection_url = Self::connection_url(&self.nats_server_url);

        // Cloned dependencies for the auth and header callbacks
        let auth_service = self.auth_service.clone();
        let config_service = self.config_service.clone();
        let deactivation = self.deactivation.clone();
        let deactivation_for_delay = self.deactivation.clone();
        let reauth_url = connection_url.clone();
        let nats_server_url_for_reconnect = self.nats_server_url.clone();
        let reconnect_tx = self.reconnect_tx.clone();
        let last_activity = self.last_activity.clone();
        let connected_once = Arc::new(AtomicBool::new(false));
        let reconnect_delay = self.reconnect_delay;

        // Only add TLS config in development mode
        let dev_tls = if self.initial_configuration_service.is_local_mode()? {
            Some(
                self.tls_config_provider
                    .create_tls_config()
                    .context("Failed to create development TLS configuration")?,
            )
        } else {
            None
        };

        // TODO: token fallback and connection retry
        let client = Self::shared_options(&local_machine_id, dev_tls)
            .name(machine_id.clone())
            .retry_on_initial_connect()
            .max_reconnects(None)
            .reconnect_delay_callback(move |attempt| {
                note_activity(&last_activity);

                // Suspended: async-nats can't be stopped from here, but this per-attempt callback can back off hard.
                if deactivation_for_delay.is_suspended() {
                    return SUSPENDED_RECONNECT_DELAY;
                }
                warn!(
                    attempt = attempt,
                    hostname = %nats_server_url_for_reconnect,
                    "NATS reconnect attempt"
                );
                reconnect_delay
            })
            .ping_interval(Duration::from_secs(10))
            .event_callback(move |event| {
                let reconnect_tx = reconnect_tx.clone();
                let connected_once = connected_once.clone();
                async move {
                    info!("Nats event: {:?}", event);
                    if matches!(event, Event::Connected)
                        && connected_once.swap(true, Ordering::SeqCst)
                    {
                        let _ = reconnect_tx.send(());
                    }
                }
            })
            .auth_url_callback(move |()| {
                info!("Starting reauthentication");
                let auth_service = auth_service.clone();
                let deactivation = deactivation.clone();
                let reauth_url = reauth_url.clone();

                async move {
                    Self::reauthenticate_for_nats(auth_service, deactivation, reauth_url).await
                }
            })
            // No header rather than Err: an Err never reaches auth_url_callback, a gateway 401 can.
            .websocket_headers_callback(move || {
                let config_service = config_service.clone();
                async move { Ok(Self::nats_auth_headers(config_service).await) }
            })
            .connect(&connection_url)
            .await
            .context("Failed to connect to NATS server")?;

        self.client.send_replace(Some(Arc::new(client)));
        note_activity(&self.last_activity);

        Ok(())
    }

    /// Connects like [`Self::connect`] but without a token, so a server that only misses the token is reached.
    pub(crate) async fn probe(
        nats_server_url: &str,
        local_machine_id: &str,
        dev_tls: Option<ClientConfig>,
        limit: Duration,
    ) -> std::result::Result<(), ProbeError> {
        let attempt =
            || Self::probe_once(nats_server_url, local_machine_id, dev_tls.clone(), limit);
        match attempt().await {
            // The agent keeps trying, so one slow attempt does not mean that it cannot connect.
            Err(ProbeError::Timeout) => attempt().await,
            result => result,
        }
    }

    async fn probe_once(
        nats_server_url: &str,
        local_machine_id: &str,
        dev_tls: Option<ClientConfig>,
        limit: Duration,
    ) -> std::result::Result<(), ProbeError> {
        // shortcut: one flag for all addresses of the host, and ours have one each; probe each address when that changes.
        let tls_done = Arc::new(AtomicBool::new(false));
        let mark_tls_done = tls_done.clone();
        let connecting = Self::shared_options(local_machine_id, dev_tls)
            // async-nats asks for these headers after the TLS handshake and before the upgrade.
            .websocket_headers_callback(move || {
                mark_tls_done.store(true, Ordering::SeqCst);
                async { Ok(HeaderMap::new()) }
            })
            .connect(Self::connection_url(nats_server_url));
        match timeout(limit, connecting).await {
            Ok(Ok(_)) => Ok(()),
            Ok(Err(error)) => probe_result(&error, tls_done.load(Ordering::SeqCst)),
            Err(_) => Err(ProbeError::Timeout),
        }
    }

    fn connection_url(nats_server_url: &str) -> String {
        format!("{nats_server_url}/ws/nats")
    }

    /// What every connection of this device to the NATS server has in common.
    fn shared_options(local_machine_id: &str, dev_tls: Option<ClientConfig>) -> ConnectOptions {
        let options = ConnectOptions::new()
            .user_and_password(
                Self::NATS_DEVICE_USER.to_string(),
                Self::NATS_DEVICE_PASSWORD.to_string(),
            )
            .custom_header(MACHINE_ID_HEADER, local_machine_id);
        match dev_tls {
            Some(tls_config) => options.tls_client_config(tls_config),
            None => options,
        }
    }

    pub fn start_connection_watchdog(&self) {
        let this = self.clone();

        info!("Starting NATS connection watchdog");

        tokio::spawn(async move {
            let mut probe = interval(PROBE_INTERVAL);
            probe.set_missed_tick_behavior(MissedTickBehavior::Delay);

            let mut stall_window = MIN_STALL_WINDOW;
            let mut last_seen = (0, 0);
            let mut healthy_since = Instant::now();
            let mut suspension_grace_until = Instant::now();
            let mut last_tick = Instant::now();
            let mut replacements: u64 = 0;

            loop {
                probe.tick().await;

                let gap = last_tick.elapsed();
                last_tick = Instant::now();
                if gap > MAX_PROBE_GAP {
                    warn!(
                        gap_s = gap.as_secs(),
                        "Watchdog was not scheduled; re-arming instead of judging the connector"
                    );
                    note_activity(&this.last_activity);
                    healthy_since = Instant::now();
                    continue;
                }

                if this.deactivation.is_suspended() {
                    suspension_grace_until = Instant::now() + SUSPENDED_RECONNECT_DELAY;
                }
                if Instant::now() < suspension_grace_until {
                    note_activity(&this.last_activity);
                    continue;
                }

                let Ok(client) = this.get_client().await else {
                    continue;
                };

                let stats = client.statistics();
                let seen = (
                    stats.in_bytes.load(Ordering::Relaxed),
                    stats.out_bytes.load(Ordering::Relaxed),
                );
                if seen != last_seen {
                    last_seen = seen;
                    note_activity(&this.last_activity);
                    if healthy_since.elapsed() >= MIN_STALL_WINDOW {
                        stall_window = MIN_STALL_WINDOW;
                    }
                    continue;
                }
                healthy_since = Instant::now();

                let idle = since_activity(&this.last_activity);
                if idle < stall_window {
                    continue;
                }

                replacements += 1;
                error!(
                    idle_s = idle.as_secs(),
                    state = ?client.connection_state(),
                    replacements = replacements,
                    "NATS event loop stalled; replacing the client"
                );
                drop(client);

                note_activity(&this.last_activity);
                match this.connect().await {
                    Ok(()) => {
                        info!("Replaced stalled NATS client");
                        stall_window = widen_stall_window(stall_window);
                    }
                    Err(e) => error!("Failed to replace stalled NATS client: {:#}", e),
                }
                last_seen = (0, 0);
            }
        });
    }

    async fn nats_auth_headers(config_service: AgentConfigurationService) -> HeaderMap {
        let mut headers = HeaderMap::new();
        let Some(value) = config_service
            .get_access_token()
            .await
            .ok()
            .filter(|token| !token.is_empty())
            .and_then(|token| HeaderValue::from_str(&format!("Bearer {}", token)).ok())
        else {
            warn!("No usable access token; connecting to NATS without it");
            return headers;
        };
        headers.insert(AUTHORIZATION, value);
        headers
    }

    async fn reauthenticate_for_nats(
        auth_service: AgentAuthService,
        deactivation: Arc<DeactivationService>,
        connection_url: String,
    ) -> std::result::Result<String, async_nats::AuthError> {
        // Suspended: skip reauth so NATS reconnects fail locally instead of hammering the gateway.
        if deactivation.is_suspended() {
            return Err(async_nats::AuthError::new(
                "client suspended; skipping NATS reauthentication".to_string(),
            ));
        }

        info!(
            url = %connection_url,
            "Auth URL callback triggered - performing reauthentication"
        );

        match timeout(Duration::from_secs(10), auth_service.reauthenticate()).await {
            Ok(Ok(_)) => {
                info!("Reauthentication successful in auth_url_callback");
                Ok(connection_url)
            }
            Ok(Err(e)) => {
                error!("Reauthentication failed in auth_url_callback: {}", e);
                Err(async_nats::AuthError::new(format!(
                    "Reauthentication failed: {}",
                    e
                )))
            }
            Err(_) => {
                error!("Reauthentication timed out in auth_url_callback after 10s");
                Err(async_nats::AuthError::new(
                    "Reauthentication timed out after 10s".to_string(),
                ))
            }
        }
    }

    #[cfg(test)]
    pub(crate) fn use_client_for_tests(&self, client: Client) {
        self.client.send_replace(Some(Arc::new(client)));
    }

    pub async fn get_client(&self) -> Result<Arc<Client>> {
        self.client
            .borrow()
            .clone()
            .context("NATS client is not initialized. Call connect() first.")
    }
}

/// What a failed attempt without a token says about the way to the server.
fn probe_result(error: &ConnectError, tls_done: bool) -> std::result::Result<(), ProbeError> {
    let source = error.source();
    let reason = || source.map_or_else(|| error.to_string(), ToString::to_string);
    match error.kind() {
        ConnectErrorKind::AuthorizationViolation => Ok(()),
        ConnectErrorKind::TimedOut => Err(ProbeError::Timeout),
        _ if tls_done => {
            use tokio_websockets::{upgrade::Error::DidNotSwitchProtocols, Error::Upgrade};
            match source.and_then(|source| source.downcast_ref()) {
                Some(Upgrade(DidNotSwitchProtocols(status))) => {
                    Err(ProbeError::Upgrade(Some(*status)))
                }
                Some(_) => Err(ProbeError::Upgrade(None)),
                // Not a WebSocket error: the upgrade went through and the server closed, for want of a token.
                None => Ok(()),
            }
        }
        kind => Err(match rustls_error(error) {
            Some(rustls::Error::InvalidCertificate(error)) => {
                ProbeError::Certificate(error.clone())
            }
            Some(error) => ProbeError::Tls(error.clone()),
            None if kind == ConnectErrorKind::Tls => ProbeError::RootCertificates(reason()),
            None => ProbeError::Unreachable(reason()),
        }),
    }
}

fn rustls_error<'a>(error: &'a (dyn Error + 'static)) -> Option<&'a rustls::Error> {
    // `source()` of an io::Error skips the error it holds, so this looks inside each one.
    std::iter::successors(Some(error), |&error| error.source())
        .filter_map(|error| error.downcast_ref::<io::Error>()?.get_ref())
        .find_map(|held| held.downcast_ref())
}

#[cfg(test)]
#[path = "nats_connection_manager_tests.rs"]
mod tests;
