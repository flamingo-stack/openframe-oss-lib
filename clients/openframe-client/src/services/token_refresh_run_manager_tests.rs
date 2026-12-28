use super::*;
use crate::clients::AuthClient;
use crate::platform::directories::DirectoryManager;
use crate::services::agent_configuration_service::AgentConfigurationService;
use crate::services::shared_token_service::SharedTokenService;
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine as _};
use std::sync::Mutex;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::time::Instant;

const ISSUED: i64 = 1_800_000_000;
const TTL: i64 = 3600;
const THREE_HOURS: i64 = 3 * 3600;
const PROD: RefreshTiming = RefreshTiming {
    margin: Duration::from_secs(300),
    min_lead: Duration::from_secs(30),
    fallback_interval: Duration::from_secs(1800),
    max_ttl: Duration::from_secs(86_400),
    min_interval: Duration::from_secs(60),
    wait_slice: Duration::from_secs(60),
    retry_interval: Duration::from_secs(60),
    reauth_timeout: Duration::from_secs(30),
};
/// Production timing scaled to milliseconds so the real loop can be observed within a test.
const FAST: RefreshTiming = RefreshTiming {
    margin: Duration::from_millis(100),
    min_lead: Duration::from_millis(50),
    fallback_interval: Duration::from_secs(5),
    max_ttl: Duration::from_secs(86_400),
    min_interval: Duration::from_millis(200),
    wait_slice: Duration::from_millis(50),
    retry_interval: Duration::from_millis(100),
    reauth_timeout: Duration::from_secs(2),
};

impl TokenRefreshRunManager {
    fn with_timing(mut self, timing: RefreshTiming) -> Self {
        self.timing = timing;
        self
    }
}

fn token(iat: Option<i64>, exp: i64) -> String {
    let payload = match iat {
        Some(iat) => format!(r#"{{"iat":{iat},"exp":{exp}}}"#),
        None => format!(r#"{{"exp":{exp}}}"#),
    };
    format!("h.{}.s", URL_SAFE_NO_PAD.encode(payload.as_bytes()))
}

fn response(access_token: String, expires_in: Option<i64>) -> AgentTokenResponse {
    AgentTokenResponse {
        access_token,
        refresh_token: "refresh".into(),
        token_type: "Bearer".into(),
        expires_in,
    }
}

fn fresh(expires_in: Option<i64>) -> AgentTokenResponse {
    response(token(Some(ISSUED), ISSUED + TTL), expires_in)
}

fn delay_of(schedule: RefreshSchedule, sent_boot: Duration) -> Duration {
    schedule.due - sent_boot
}

#[test]
fn production_timing_matches_the_documented_values() {
    let timing = RefreshTiming::default();
    assert_eq!(timing.margin, PROD.margin);
    assert_eq!(timing.min_lead, PROD.min_lead);
    assert_eq!(timing.fallback_interval, PROD.fallback_interval);
    assert_eq!(timing.max_ttl, PROD.max_ttl);
    assert_eq!(timing.min_interval, PROD.min_interval);
    assert_eq!(timing.wait_slice, PROD.wait_slice);
    assert_eq!(timing.retry_interval, PROD.retry_interval);
    assert_eq!(timing.reauth_timeout, PROD.reauth_timeout);
}

#[test]
fn refresh_delay_comes_from_token_lifetime_not_device_clock() {
    let sent = boot_clock::now();
    // Device clock three hours ahead: the new token already looks expired to the wall clock.
    let schedule = schedule_after_refresh(&PROD, &fresh(Some(TTL)), ISSUED + THREE_HOURS, sent);
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
}

#[test]
fn refresh_delay_is_the_same_with_an_accurate_clock() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(&PROD, &fresh(Some(TTL)), ISSUED, sent);
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
}

#[test]
fn refresh_delay_is_the_same_with_the_clock_far_behind() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(&PROD, &fresh(Some(TTL)), ISSUED - 86_400, sent);
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
}

#[test]
fn refresh_never_sooner_than_min_interval() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(
        &PROD,
        &response(token(Some(ISSUED), ISSUED + 20), Some(20)),
        ISSUED,
        sent,
    );
    assert_eq!(delay_of(schedule, sent), PROD.min_interval);
}

#[test]
fn lifetime_falls_back_to_jwt_claims_without_expires_in() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(&PROD, &fresh(None), ISSUED, sent);
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
}

#[test]
fn lifetime_falls_back_to_jwt_claims_when_expires_in_is_not_positive() {
    let sent = boot_clock::now();
    for expires_in in [Some(0), Some(-1)] {
        let schedule = schedule_after_refresh(&PROD, &fresh(expires_in), ISSUED, sent);
        assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
    }
}

#[test]
fn lifetime_is_the_shorter_of_expires_in_and_jwt_claims() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(&PROD, &fresh(Some(7200)), ISSUED, sent);
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
    let schedule = schedule_after_refresh(&PROD, &fresh(Some(1800)), ISSUED, sent);
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(1500));
}

#[test]
fn unknown_lifetime_uses_fallback_interval() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(
        &PROD,
        &response(token(None, ISSUED + TTL), None),
        ISSUED,
        sent,
    );
    assert_eq!(delay_of(schedule, sent), PROD.fallback_interval);
}

#[test]
fn bogus_lifetime_is_capped() {
    let sent = boot_clock::now();
    let schedule = schedule_after_refresh(
        &PROD,
        &response(token(None, ISSUED + TTL), Some(i64::MAX)),
        ISSUED,
        sent,
    );
    assert_eq!(delay_of(schedule, sent), PROD.max_ttl - PROD.margin);
}

#[test]
fn extreme_claims_do_not_panic() {
    let sent = boot_clock::now();
    // `exp - iat` would overflow; the lifetime falls back to `expires_in`.
    let schedule = schedule_after_refresh(
        &PROD,
        &response(token(Some(-1), i64::MAX), Some(TTL)),
        ISSUED,
        sent,
    );
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
    // `now - iat` would overflow; the skew check is skipped.
    let schedule = schedule_after_refresh(
        &PROD,
        &response(token(Some(i64::MIN), ISSUED + TTL), Some(TTL)),
        i64::MAX,
        sent,
    );
    assert_eq!(delay_of(schedule, sent), Duration::from_secs(3300));
    // Nothing usable at all: fallback interval.
    let schedule = schedule_after_refresh(
        &PROD,
        &response(token(Some(-1), i64::MAX), None),
        ISSUED,
        sent,
    );
    assert_eq!(delay_of(schedule, sent), PROD.fallback_interval);
}

#[test]
fn after_adds_the_delay_on_the_boot_clock() {
    let now = boot_clock::now();
    let schedule = RefreshSchedule::after(now, Duration::from_secs(3300));
    assert_eq!(schedule.due, now + Duration::from_secs(3300));
    assert_eq!(
        RefreshSchedule::after(Duration::MAX, Duration::from_secs(1)).due,
        Duration::MAX
    );
}

#[test]
fn boot_clock_keeps_pace_with_instant() {
    let (b0, i0) = (boot_clock::now(), Instant::now());
    std::thread::sleep(Duration::from_millis(30));
    let (b1, i1) = (boot_clock::now(), Instant::now());
    let boot = b1 - b0;
    let mono = i1 - i0;
    assert!(
        boot >= Duration::from_millis(30),
        "boot clock advanced {boot:?}"
    );
    let drift = boot.abs_diff(mono);
    assert!(
        drift < Duration::from_millis(50),
        "boot vs Instant drift {drift:?}"
    );
}

#[tokio::test]
async fn wait_returns_once_due_passes() {
    let schedule = RefreshSchedule::after(boot_clock::now(), Duration::from_millis(50));
    let started = Instant::now();
    schedule.wait(Duration::from_millis(10), || false).await;
    assert!(started.elapsed() >= Duration::from_millis(50));
}

#[tokio::test]
async fn wait_returns_at_once_when_already_due() {
    let schedule = RefreshSchedule::after(
        boot_clock::now().saturating_sub(Duration::from_secs(1)),
        Duration::ZERO,
    );
    let started = Instant::now();
    schedule.wait(PROD.wait_slice, || false).await;
    assert!(started.elapsed() < Duration::from_millis(100));
}

#[tokio::test]
async fn wait_returns_once_suspended_instead_of_waiting_out_the_schedule() {
    let schedule = RefreshSchedule::after(boot_clock::now(), Duration::from_secs(3600));
    let suspended = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let flag = suspended.clone();
    tokio::spawn(async move {
        sleep(Duration::from_millis(50)).await;
        flag.store(true, std::sync::atomic::Ordering::Release);
    });

    timeout(
        Duration::from_secs(2),
        schedule.wait(Duration::from_millis(10), || {
            suspended.load(std::sync::atomic::Ordering::Acquire)
        }),
    )
    .await
    .expect("wait ignored the pause");
}

/// Minimal HTTP/1.1 token endpoint: every request gets a token minted `issued_offset` seconds from now.
struct MockAuthServer {
    url: String,
    hits: Arc<Mutex<Vec<Instant>>>,
}

impl MockAuthServer {
    fn hits(&self) -> Vec<Instant> {
        self.hits.lock().unwrap().clone()
    }
}

async fn mock_auth_server(ttl: i64, issued_offset: i64) -> MockAuthServer {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    let hits = Arc::new(Mutex::new(Vec::new()));
    let recorder = hits.clone();
    tokio::spawn(async move {
        while let Ok((mut socket, _)) = listener.accept().await {
            let recorder = recorder.clone();
            tokio::spawn(async move {
                let mut buf = vec![0u8; 8192];
                let mut read = 0;
                while read < buf.len() {
                    let n = socket.read(&mut buf[read..]).await.unwrap_or(0);
                    if n == 0 {
                        break;
                    }
                    read += n;
                    let head = String::from_utf8_lossy(&buf[..read]).to_ascii_lowercase();
                    if let Some(end) = head.find("\r\n\r\n") {
                        let body_len = head
                            .lines()
                            .find_map(|l| l.strip_prefix("content-length:"))
                            .and_then(|v| v.trim().parse::<usize>().ok())
                            .unwrap_or(0);
                        if read >= end + 4 + body_len {
                            break;
                        }
                    }
                }
                recorder.lock().unwrap().push(Instant::now());
                let iat = Utc::now().timestamp() + issued_offset;
                let body = format!(
                    r#"{{"accessToken":"{}","refreshToken":"r","tokenType":"Bearer","expiresIn":{ttl}}}"#,
                    token(Some(iat), iat + ttl)
                );
                let reply = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = socket.write_all(reply.as_bytes()).await;
                let _ = socket.shutdown().await;
            });
        }
    });
    MockAuthServer { url, hits }
}

/// A registered agent in a temp dir holding a token from two hours ago, wired to `base_url`.
async fn registered_manager(dir: &tempfile::TempDir, base_url: String) -> TokenRefreshRunManager {
    let dm = DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().join("app"),
        dir.path().join("secured"),
    );
    let config = AgentConfigurationService::new(dm.clone()).unwrap();
    config
        .save_registration_data("machine".into(), "client".into(), "secret".into())
        .await
        .unwrap();
    let issued = Utc::now().timestamp() - 7200;
    config
        .update_tokens(token(Some(issued), issued + TTL), "refresh".into())
        .await
        .unwrap();
    let deactivation = DeactivationService::new(&dm);
    let auth_client = AuthClient::new(base_url, reqwest::Client::new(), deactivation.clone());
    let shared = SharedTokenService::new(dm, false);
    let auth = AgentAuthService::new(auth_client, config, shared);
    TokenRefreshRunManager::new(auth, deactivation).with_timing(FAST)
}

fn min_gap(hits: &[Instant]) -> Option<Duration> {
    hits.windows(2).map(|w| w[1] - w[0]).min()
}

#[tokio::test]
async fn real_loop_stays_bounded_when_every_token_looks_already_expired() {
    // Tokens minted three hours in the past are what a device three hours ahead of the server sees.
    let server = mock_auth_server(1, -THREE_HOURS).await;
    let dir = tempfile::tempdir().unwrap();
    registered_manager(&dir, server.url.clone()).await.start();

    crate::test_support::wait_until(|| server.hits().len() >= 3).await;

    // One refresh at start, then one per lifetime (1 s) — never closer than the floor; the old code did hundreds.
    let hits = server.hits();
    assert!(
        hits[2] - hits[0] >= Duration::from_millis(500),
        "three refreshes within {:?}",
        hits[2] - hits[0]
    );
    assert!(min_gap(&hits).unwrap() >= FAST.min_interval - Duration::from_millis(10));
}

#[tokio::test]
async fn a_refresh_tells_how_far_the_device_clock_is_from_the_backends() {
    // A device three hours ahead of the server.
    let server = mock_auth_server(3600, -THREE_HOURS).await;
    let dir = tempfile::tempdir().unwrap();
    let manager = registered_manager(&dir, server.url.clone()).await;
    let clock = manager.server_clock();
    assert_eq!(clock.read(), None);

    manager.start();

    crate::test_support::wait_until(|| clock.read().is_some()).await;
    let off = clock.read().unwrap().drift.num_seconds() - THREE_HOURS;
    assert!(off.abs() <= 5, "{off}");
}

#[tokio::test]
async fn real_loop_has_the_same_cadence_with_an_accurate_clock() {
    let server = mock_auth_server(1, 0).await;
    let dir = tempfile::tempdir().unwrap();
    registered_manager(&dir, server.url.clone()).await.start();

    crate::test_support::wait_until(|| server.hits().len() >= 3).await;

    let hits = server.hits();
    assert!(
        hits[2] - hits[0] >= Duration::from_millis(500),
        "three refreshes within {:?}",
        hits[2] - hits[0]
    );
    assert!(min_gap(&hits).unwrap() >= FAST.min_interval - Duration::from_millis(10));
}

#[tokio::test]
async fn real_loop_refreshes_once_at_start_and_then_waits_out_the_lifetime() {
    let server = mock_auth_server(TTL, -THREE_HOURS).await;
    let dir = tempfile::tempdir().unwrap();
    registered_manager(&dir, server.url.clone()).await.start();

    tokio::time::sleep(Duration::from_secs(2)).await;

    assert_eq!(server.hits().len(), 1);
}

// Suspension only exists where self-uninstall is supported.
#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn real_loop_goes_quiet_once_the_token_endpoint_keeps_answering_403() {
    use crate::test_support::{mock_server, wait_until};

    let server = mock_server(&[403]).await;
    let dir = tempfile::tempdir().unwrap();
    let manager = registered_manager(&dir, server.url.clone()).await;
    manager.start();

    // Five 403s pause the client; the sixth request is the client-credentials fallback already under way.
    wait_until(|| server.requests().len() >= 6).await;
    tokio::time::sleep(FAST.retry_interval * 10).await;

    assert_eq!(server.requests().len(), 6, "token requests after the pause");
    assert!(manager.deactivation.is_suspended());
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
#[tokio::test]
async fn real_loop_hands_a_pause_that_starts_mid_wait_to_the_probe() {
    use crate::test_support::wait_until;

    let server = mock_auth_server(TTL, 0).await;
    let dir = tempfile::tempdir().unwrap();
    let manager = registered_manager(&dir, server.url.clone()).await;
    manager.start();
    // Written only after the start refresh's 200 was recorded, so that 200 cannot end the pause below.
    let shared_token = dir.path().join("secured").join("shared_token.enc");
    wait_until(|| shared_token.exists()).await;

    for _ in 0..5 {
        manager
            .deactivation
            .on_gateway_status(reqwest::StatusCode::FORBIDDEN)
            .await;
    }
    // The loop took the first probe delay, so the next one is doubled.
    wait_until(|| manager.deactivation.probe_backoff() == Some(Duration::from_secs(120))).await;

    assert_eq!(
        server.hits().len(),
        1,
        "a refresh went out beside the probe"
    );
}
