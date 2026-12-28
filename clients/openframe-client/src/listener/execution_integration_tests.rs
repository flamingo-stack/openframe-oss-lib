use std::path::Path;
use std::sync::Arc;

use futures::StreamExt;
use serde_json::{json, Value};
use tempfile::TempDir;
use tokio::sync::Notify;
use tokio::time::{timeout, Duration};

use super::ExecutionListener;
use crate::clients::AuthClient;
use crate::models::{
    BootstrapScriptMessage, CommandMessage, ExecutionMessage, Feature, FeatureFlags, ScriptMessage,
    ScriptScheduleExecutionMessage, SoftwareScriptMessage,
};
use crate::platform::DirectoryManager;
use crate::services::execution_service::ExecutionService;
use crate::services::local_tls_config_provider::LocalTlsConfigProvider;
use crate::services::nats_connection_manager::NatsConnectionManager;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::services::result_outbox_run_manager::ResultOutboxRunManager;
use crate::services::result_store::{entry_key, now_secs, JournalRecord, ResultStore};
use crate::services::shared_token_service::SharedTokenService;
use crate::services::{
    AgentAuthService, AgentConfigurationService, DeactivationService, InitialConfigurationService,
    MachineIdService,
};
use crate::test_support::NatsServer;

const MACHINE: &str = "it-exec";
const BOUND: Duration = Duration::from_secs(20);
const READY: Duration = Duration::from_secs(60);
const QUIET: Duration = Duration::from_secs(3);

// Cap concurrent brokers and agents so the Windows runner has time to start their listeners.
const MAX_ACTIVE_AGENTS: usize = 2;
static AGENT_SLOTS: tokio::sync::Semaphore = tokio::sync::Semaphore::const_new(MAX_ACTIVE_AGENTS);
const SCHEDULE: &str = "sch-1";

/// Keys of the result the backends before `failure_reason` read (`RmmResultMessage` + `ScriptResultMessage`).
const LEGACY_KEYS: [&str; 10] = [
    "execution_id",
    "machine_id",
    "stdout",
    "stderr",
    "exit_code",
    "execution_time_ms",
    "timed_out",
    "error",
    "script_id",
    "schedule_id",
];

#[cfg(unix)]
mod script {
    pub const SHELL: &str = "SHELL";
    pub const OK: &str = "#!/bin/sh\necho hi\n";
    pub const OK_STDOUT: &str = "hi\n";
    pub const EXITS_3: &str = "#!/bin/sh\necho boom >&2\nexit 3\n";
    pub const EXITS_85: &str = "#!/bin/sh\necho boom >&2\nexit 85\n";
    pub const EXITS_98: &str = "#!/bin/sh\necho boom >&2\nexit 98\n";
    pub const BOOM_STDERR: &str = "boom\n";
    pub const SLEEPS: &str = "#!/bin/sh\nsleep 30\n";
    pub const CANNOT_LAUNCH: &str = "#!/nonexistent/ofcmd-bad\necho hi\n";
    pub fn marks_then_sleeps(marker: &std::path::Path) -> String {
        format!("#!/bin/sh\ntouch '{}'\nsleep 30\n", marker.display())
    }
    pub fn writes_output_then_sleeps(marker: &std::path::Path) -> String {
        format!(
            "#!/bin/sh\necho before-cancel\necho diagnostic >&2\nsleep 30 &\nchild=$!\necho \"$child\" > '{}'\nwait \"$child\"\n",
            marker.display()
        )
    }
    pub const CANNOT_LAUNCH_EXIT: i64 = 85;
}

#[cfg(windows)]
mod script {
    pub const SHELL: &str = "CMD";
    pub const OK: &str = "@echo hi\r\n";
    pub const OK_STDOUT: &str = "hi\r\n";
    pub const EXITS_3: &str = "@echo boom>&2\r\n@exit /b 3\r\n";
    pub const EXITS_85: &str = "@echo boom>&2\r\n@exit /b 85\r\n";
    pub const EXITS_98: &str = "@echo boom>&2\r\n@exit /b 98\r\n";
    pub const BOOM_STDERR: &str = "boom\r\n";
    pub const SLEEPS: &str = "@ping -n 31 127.0.0.1 >nul\r\n";
    pub const CANNOT_LAUNCH: &str = "@exit /b -1073741515\r\n";
    pub fn marks_then_sleeps(marker: &std::path::Path) -> String {
        format!(
            "@echo started>\"{}\"\r\n@ping -n 31 127.0.0.1 >nul\r\n",
            marker.display()
        )
    }
    pub fn writes_output_then_sleeps(marker: &std::path::Path) -> String {
        format!(
            "@echo before-cancel\r\n@echo diagnostic>&2\r\n@powershell.exe -NoProfile -NonInteractive -Command \"Set-Content -LiteralPath '{}' -Value $PID -Encoding ascii; Start-Sleep -Seconds 30\"\r\n",
            marker.display()
        )
    }
    pub const CANNOT_LAUNCH_EXIT: i64 = -1073741515;
}

use script::*;

#[derive(Clone, Copy)]
enum Kind {
    Command,
    Script,
    Bootstrap,
    #[cfg_attr(windows, allow(dead_code))]
    Software,
}

#[cfg(unix)]
const SINGLE_KINDS: [Kind; 4] = [Kind::Command, Kind::Script, Kind::Bootstrap, Kind::Software];
#[cfg(windows)]
const SINGLE_KINDS: [Kind; 3] = [Kind::Command, Kind::Script, Kind::Bootstrap];

impl Kind {
    fn name(self) -> &'static str {
        match self {
            Kind::Command => CommandMessage::KIND,
            Kind::Script => ScriptMessage::KIND,
            Kind::Bootstrap => BootstrapScriptMessage::KIND,
            Kind::Software => SoftwareScriptMessage::KIND,
        }
    }

    fn request(self, execution_id: &str, code: &str, timeout_secs: u64) -> Value {
        match self {
            Kind::Command => json!({
                "executionId": execution_id,
                "code": code,
                "shell": SHELL,
                "timeout": timeout_secs,
            }),
            _ => json!({
                "executionId": execution_id,
                "scriptId": format!("{execution_id}-script"),
                "code": code,
                "shell": SHELL,
                "timeoutSeconds": timeout_secs,
            }),
        }
    }
}

struct Agent {
    _server: NatsServer,
    _dir: TempDir,
    manager: NatsConnectionManager,
    publisher: NatsMessagePublisher,
    config: AgentConfigurationService,
    tester: async_nats::Client,
    results: async_nats::Subscriber,
    acks: async_nats::Subscriber,
    seen: Vec<(String, Value)>,
    store: Arc<ResultStore>,
    flush: Arc<Notify>,
    flags: FeatureFlags,
    _slot: tokio::sync::SemaphorePermit<'static>,
}

impl Agent {
    async fn start() -> Option<Self> {
        Self::start_with(FeatureFlags::only(&[Feature::ScriptFailureReason])).await
    }

    async fn start_with(flags: FeatureFlags) -> Option<Self> {
        let mut agent = Self::boot(flags).await?;
        agent.listen().await;
        Some(agent)
    }

    /// What `Client::start` brings up before the execution listeners: NATS, the store, the flusher.
    async fn boot(flags: FeatureFlags) -> Option<Self> {
        let slot = AGENT_SLOTS
            .acquire()
            .await
            .expect("agent slots are never closed");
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
        let deactivation = DeactivationService::new(&directories);
        let auth = AgentAuthService::new(
            AuthClient::new(
                "http://127.0.0.1:9".into(),
                reqwest::Client::new(),
                deactivation.clone(),
            ),
            config.clone(),
            SharedTokenService::new(directories.clone(), false),
        );
        let manager = NatsConnectionManager::new(
            server.url(),
            config.clone(),
            initial.clone(),
            auth,
            LocalTlsConfigProvider::new(initial),
            deactivation,
            MachineIdService::new(&directories),
        );
        manager.use_client_for_tests(async_nats::connect(server.url()).await.unwrap());

        let tester = async_nats::connect(server.url()).await.unwrap();
        async_nats::jetstream::new(tester.clone())
            .create_stream(async_nats::jetstream::stream::Config {
                name: "EXECUTION_ACK".into(),
                subjects: vec!["machine.*.execution.acknowledge".into()],
                ..Default::default()
            })
            .await
            .unwrap();
        let results = tester
            .subscribe(format!("machine.{MACHINE}.*.result"))
            .await
            .unwrap();
        let acks = tester
            .subscribe(format!("machine.{MACHINE}.execution.acknowledge"))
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

        Some(Self {
            _server: server,
            _dir: dir,
            manager,
            publisher,
            config,
            tester,
            results,
            acks,
            seen: Vec::new(),
            store,
            flush,
            flags,
            _slot: slot,
        })
    }

    async fn listen(&mut self) {
        let execution = ExecutionService::new(&self.flags);
        macro_rules! listen {
            ($message:ty) => {
                ExecutionListener::<$message>::new(
                    self.manager.clone(),
                    self.publisher.clone(),
                    execution.clone(),
                    self.config.clone(),
                    self.store.clone(),
                    self.flush.clone(),
                )
                .start()
                .await
                .unwrap()
            };
        }
        listen!(CommandMessage);
        listen!(ScriptMessage);
        listen!(BootstrapScriptMessage);
        listen!(SoftwareScriptMessage);
        listen!(ScriptScheduleExecutionMessage);

        for kind in SINGLE_KINDS {
            self.until_listening(kind.name(), |id| kind.request(id, OK, 30))
                .await;
        }
        self.until_listening(ScriptScheduleExecutionMessage::KIND, |id| {
            schedule(id, &[("probe", OK, 30)])
        })
        .await;
    }

    async fn until_listening(&mut self, kind: &str, request: impl Fn(&str) -> Value) {
        let prefix = format!("probe-{kind}-");
        timeout(READY, async {
            for attempt in 0..u32::MAX {
                self.send(kind, request(&format!("{prefix}{attempt}")))
                    .await;
                let wait = Duration::from_secs(1 << attempt.min(3));
                let answered =
                    timeout(wait, async {
                        loop {
                            if self.seen.iter().any(|(_, r)| {
                                r["execution_id"].as_str().unwrap().starts_with(&prefix)
                            }) {
                                return;
                            }
                            self.read_one().await;
                        }
                    })
                    .await;
                if answered.is_ok() {
                    return;
                }
            }
        })
        .await
        .unwrap_or_else(|_| panic!("the {kind} listener never answered"));
    }

    async fn send(&self, kind: &str, request: Value) {
        self.tester
            .publish(
                format!("machine.{MACHINE}.{kind}"),
                serde_json::to_vec(&request).unwrap().into(),
            )
            .await
            .unwrap();
        self.tester.flush().await.unwrap();
    }

    async fn read_one(&mut self) {
        let message = self
            .results
            .next()
            .await
            .expect("result subscription closed");
        let result: Value = serde_json::from_slice(&message.payload).unwrap();
        self.seen.push((message.subject.to_string(), result));
    }

    async fn result(&mut self, execution_id: &str, script_id: Option<&str>) -> (String, Value) {
        let matches = |r: &Value| {
            r["execution_id"] == execution_id && script_id.is_none_or(|id| r["script_id"] == id)
        };
        timeout(BOUND, async {
            loop {
                if let Some(at) = self.seen.iter().position(|(_, r)| matches(r)) {
                    return self.seen.remove(at);
                }
                self.read_one().await;
            }
        })
        .await
        .unwrap_or_else(|_| panic!("no result for {execution_id} {script_id:?}"))
    }

    /// Reads results for `QUIET`, then the execution ids of every result not yet taken.
    async fn heard_within_quiet(&mut self) -> Vec<String> {
        let _ = timeout(QUIET, async {
            loop {
                self.read_one().await;
            }
        })
        .await;
        self.seen
            .iter()
            .map(|(_, r)| r["execution_id"].as_str().unwrap_or_default().to_string())
            .collect()
    }

    async fn ack(&mut self, execution_id: &str) -> Value {
        timeout(BOUND, async {
            loop {
                let message = self.acks.next().await.expect("ack subscription closed");
                let ack: Value = serde_json::from_slice(&message.payload).unwrap();
                if ack["executionId"] == execution_id {
                    return ack;
                }
            }
        })
        .await
        .unwrap_or_else(|_| panic!("no ack for {execution_id}"))
    }
}

async fn until_exists(marker: &Path) {
    timeout(BOUND, async {
        while !marker.exists() {
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
    })
    .await
    .unwrap_or_else(|_| panic!("{} never appeared", marker.display()));
}

fn schedule(execution_id: &str, scripts: &[(&str, &str, u64)]) -> Value {
    json!({
        "executionId": execution_id,
        "scheduleId": SCHEDULE,
        "scripts": scripts
            .iter()
            .map(|(script_id, code, timeout_secs)| json!({
                "scriptId": script_id,
                "code": code,
                "shell": SHELL,
                "timeoutSeconds": timeout_secs,
            }))
            .collect::<Vec<_>>(),
    })
}

/// The status rule of the backends before `failure_reason` (`RmmResultDeserializer.isFailed`,
/// `CommandExecutionHandler.decideStatus`).
fn legacy_status(result: &Value) -> &'static str {
    let timed_out = result["timed_out"] == true;
    let non_zero = result["exit_code"].as_i64() != Some(0);
    let error = result["error"]
        .as_str()
        .is_some_and(|e| !e.trim().is_empty());
    if timed_out || non_zero || error {
        "FAILED"
    } else {
        "SUCCESS"
    }
}

fn assert_wire_shape(result: &Value, allow_reason: bool) {
    for key in [
        "execution_id",
        "machine_id",
        "stdout",
        "stderr",
        "exit_code",
        "execution_time_ms",
        "timed_out",
    ] {
        assert!(result.get(key).is_some(), "missing {key} in {result}");
    }
    for key in result.as_object().unwrap().keys() {
        let known =
            LEGACY_KEYS.contains(&key.as_str()) || (allow_reason && key == "failure_reason");
        assert!(known, "unexpected key {key} in {result}");
    }
    assert_eq!(result["machine_id"], MACHINE);
}

fn result_subject(kind: &str) -> String {
    format!("machine.{MACHINE}.{kind}.result")
}

async fn child_process_reported_by(marker: &Path) -> sysinfo::Pid {
    let pid = timeout(BOUND, async {
        loop {
            if let Some(pid) = std::fs::read_to_string(marker)
                .ok()
                .and_then(|contents| contents.trim().parse::<u32>().ok())
            {
                return pid;
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .expect("command never reported the child process ID");
    sysinfo::Pid::from_u32(pid)
}

async fn assert_child_stopped(pid: sysinfo::Pid) {
    timeout(Duration::from_secs(2), async {
        let mut system = sysinfo::System::new();
        while child_is_running(&mut system, pid) {
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    })
    .await
    .unwrap_or_else(|_| panic!("child process {pid} survived cancellation"));
}

fn child_is_running(system: &mut sysinfo::System, pid: sysinfo::Pid) -> bool {
    system.refresh_process(pid)
        && system.process(pid).is_some_and(|process| {
            !matches!(
                process.status(),
                sysinfo::ProcessStatus::Zombie | sysinfo::ProcessStatus::Dead
            )
        })
}

#[tokio::test]
async fn cancel_stops_the_matching_command_or_script_and_keeps_partial_output() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    let markers = tempfile::tempdir().unwrap();
    let mut running = Vec::new();
    for kind in [Kind::Command, Kind::Script] {
        let id = format!("cancel-{}", kind.name());
        let marker = markers.path().join(&id);
        agent
            .send(
                kind.name(),
                kind.request(&id, &writes_output_then_sleeps(&marker), 15),
            )
            .await;
        running.push((kind, id, marker));
    }

    let mut active = Vec::new();
    for (kind, id, marker) in running {
        active.push((kind, id, child_process_reported_by(&marker).await));
    }
    let mut system = sysinfo::System::new();
    for (index, (kind, id, child_pid)) in active.iter().enumerate() {
        assert!(child_is_running(&mut system, *child_pid));

        for execution_id in ["unrelated", id, id] {
            agent
                .send("command-cancel", json!({ "executionId": execution_id }))
                .await;
        }

        let (subject, result) = agent.result(id, None).await;
        assert_eq!(subject, result_subject(kind.name()));
        assert_eq!(result["cancelled"], true, "{result}");
        assert_eq!(result["timed_out"], false, "{result}");
        assert!(result["stdout"].as_str().unwrap().contains("before-cancel"));
        assert!(result["stderr"].as_str().unwrap().contains("diagnostic"));
        assert!(result.get("failure_reason").is_none(), "{result}");
        assert_child_stopped(*child_pid).await;
        for (_, other_id, other_child) in &active[index + 1..] {
            assert!(
                child_is_running(&mut system, *other_child),
                "canceling {id} stopped {other_id}",
            );
        }
    }
}

#[tokio::test]
async fn a_script_is_cancelled_while_the_command_listener_is_down() {
    let Some(mut agent) = Agent::boot(FeatureFlags::only(&[Feature::ScriptFailureReason])).await
    else {
        return;
    };
    let _scripts = ExecutionListener::<ScriptMessage>::new(
        agent.manager.clone(),
        agent.publisher.clone(),
        ExecutionService::new(&agent.flags),
        agent.config.clone(),
        agent.store.clone(),
        agent.flush.clone(),
    )
    .start()
    .await
    .unwrap();
    agent
        .until_listening(ScriptMessage::KIND, |id| Kind::Script.request(id, OK, 30))
        .await;

    let markers = tempfile::tempdir().unwrap();
    let marker = markers.path().join("alone");
    let code = writes_output_then_sleeps(&marker);
    agent
        .send(
            ScriptMessage::KIND,
            Kind::Script.request("alone", &code, 15),
        )
        .await;
    let child_pid = child_process_reported_by(&marker).await;
    agent
        .send("command-cancel", json!({ "executionId": "alone" }))
        .await;

    let (_, result) = agent.result("alone", None).await;
    assert_eq!(result["cancelled"], true, "{result}");
    assert_child_stopped(child_pid).await;
}

#[tokio::test]
async fn without_the_store_a_second_message_runs_nothing_and_cancel_reports_once() {
    let Some(mut agent) = Agent::boot(FeatureFlags::only(&[Feature::ScriptFailureReason])).await
    else {
        return;
    };
    let unusable = agent._dir.path().join("missing").join("outbox.redb");
    agent.store = Arc::new(ResultStore::open_or_degrade(unusable));
    assert!(!agent.store.enabled());
    agent.listen().await;

    let markers = tempfile::tempdir().unwrap();
    for kind in [Kind::Command, Kind::Script] {
        let id = format!("degraded-twice-{}", kind.name());
        let marker = markers.path().join(&id);
        let code = writes_output_then_sleeps(&marker);
        agent.send(kind.name(), kind.request(&id, &code, 15)).await;
        let child_pid = child_process_reported_by(&marker).await;
        agent.ack(&id).await;

        // A second run would report at once, so it cannot hide behind the first.
        agent.send(kind.name(), kind.request(&id, OK, 30)).await;
        agent.ack(&id).await;
        agent
            .send("command-cancel", json!({ "executionId": id }))
            .await;

        let (_, result) = agent.result(&id, None).await;
        assert_eq!(result["cancelled"], true, "{result}");
        assert_child_stopped(child_pid).await;
        let heard = agent.heard_within_quiet().await;
        assert!(!heard.contains(&id), "{id} reported twice");
    }
}

#[tokio::test]
async fn a_clean_run_goes_out_exactly_as_before_on_every_kind() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    for kind in SINGLE_KINDS {
        let id = format!("ok-{}", kind.name());
        agent.send(kind.name(), kind.request(&id, OK, 30)).await;

        let ack = agent.ack(&id).await;
        assert_eq!(ack["machineId"], MACHINE);
        let (subject, result) = agent.result(&id, None).await;
        assert_eq!(subject, result_subject(kind.name()));
        assert_wire_shape(&result, false);
        assert_eq!(result["exit_code"], 0);
        assert_eq!(result["stdout"], OK_STDOUT);
        assert_eq!(result["timed_out"], false);
        assert!(result.get("error").is_none(), "{result}");
        assert!(result.get("failure_reason").is_none(), "{result}");
        match kind {
            Kind::Command => assert!(result.get("script_id").is_none(), "{result}"),
            _ => assert_eq!(result["script_id"], format!("{id}-script")),
        }
        assert_eq!(legacy_status(&result), "SUCCESS");
    }
}

#[tokio::test]
async fn a_script_own_exit_code_carries_no_reason_on_every_kind() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    for kind in SINGLE_KINDS {
        for (code, exit) in [(EXITS_3, 3), (EXITS_85, 85), (EXITS_98, 98)] {
            let id = format!("exit-{exit}-{}", kind.name());
            agent.send(kind.name(), kind.request(&id, code, 30)).await;
        }
    }
    for kind in SINGLE_KINDS {
        for exit in [3, 85, 98] {
            let id = format!("exit-{exit}-{}", kind.name());
            let (subject, result) = agent.result(&id, None).await;
            assert_eq!(subject, result_subject(kind.name()));
            assert_wire_shape(&result, false);
            assert_eq!(result["exit_code"], exit);
            assert_eq!(result["stderr"], BOOM_STDERR);
            assert_eq!(result["timed_out"], false);
            assert!(result.get("error").is_none(), "{result}");
            assert!(result.get("failure_reason").is_none(), "{result}");
            assert_eq!(legacy_status(&result), "FAILED");
        }
    }
}

#[tokio::test]
async fn agent_failures_carry_their_reason_and_keep_the_legacy_fields_on_every_kind() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    for kind in SINGLE_KINDS {
        agent
            .send(
                kind.name(),
                kind.request(&format!("timeout-{}", kind.name()), SLEEPS, 1),
            )
            .await;
        agent
            .send(
                kind.name(),
                kind.request(&format!("launch-{}", kind.name()), CANNOT_LAUNCH, 30),
            )
            .await;
    }

    for kind in SINGLE_KINDS {
        let (subject, timed_out) = agent
            .result(&format!("timeout-{}", kind.name()), None)
            .await;
        assert_eq!(subject, result_subject(kind.name()));
        assert_wire_shape(&timed_out, true);
        assert_eq!(timed_out["exit_code"], 98);
        assert_eq!(timed_out["timed_out"], true);
        assert!(timed_out["stderr"]
            .as_str()
            .unwrap()
            .ends_with("Script timed out after 1 seconds"));
        assert!(timed_out.get("error").is_none(), "{timed_out}");
        assert_eq!(timed_out["failure_reason"], "AGENT_TIMED_OUT");
        assert_eq!(legacy_status(&timed_out), "FAILED");

        let (subject, launch) = agent.result(&format!("launch-{}", kind.name()), None).await;
        assert_eq!(subject, result_subject(kind.name()));
        assert_wire_shape(&launch, true);
        assert_eq!(launch["exit_code"], CANNOT_LAUNCH_EXIT);
        assert_eq!(launch["timed_out"], false);
        assert_eq!(launch["error"], launch["stderr"]);
        assert!(!launch["error"].as_str().unwrap().is_empty());
        assert_eq!(launch["failure_reason"], "COULD_NOT_LAUNCH");
        assert_eq!(legacy_status(&launch), "FAILED");
    }
}

#[tokio::test]
async fn a_schedule_reports_every_script_with_its_own_outcome() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    agent
        .send(
            ScriptScheduleExecutionMessage::KIND,
            schedule(
                "batch",
                &[
                    ("ok", OK, 30),
                    ("exits-85", EXITS_85, 30),
                    ("times-out", SLEEPS, 1),
                    ("cannot-launch", CANNOT_LAUNCH, 30),
                ],
            ),
        )
        .await;

    let ack = agent.ack("batch").await;
    assert_eq!(ack["scheduleId"], SCHEDULE);
    assert_eq!(
        ack["scriptIds"],
        json!(["ok", "exits-85", "times-out", "cannot-launch"])
    );

    for (script_id, exit, reason, status) in [
        ("ok", 0, None, "SUCCESS"),
        ("exits-85", 85, None, "FAILED"),
        ("times-out", 98, Some("AGENT_TIMED_OUT"), "FAILED"),
        (
            "cannot-launch",
            CANNOT_LAUNCH_EXIT,
            Some("COULD_NOT_LAUNCH"),
            "FAILED",
        ),
    ] {
        let (subject, result) = agent.result("batch", Some(script_id)).await;
        assert_eq!(subject, result_subject(ScriptMessage::KIND));
        assert_wire_shape(&result, reason.is_some());
        assert_eq!(result["schedule_id"], SCHEDULE);
        assert_eq!(result["exit_code"], exit, "{script_id}");
        assert_eq!(result["failure_reason"].as_str(), reason, "{script_id}");
        assert_eq!(
            result.get("error").is_some(),
            reason == Some("COULD_NOT_LAUNCH"),
            "{script_id}"
        );
        assert_eq!(legacy_status(&result), status, "{script_id}");
    }
}

#[tokio::test]
async fn a_schedule_cut_by_a_restart_is_reported_interrupted() {
    let Some(mut agent) = Agent::boot(FeatureFlags::only(&[Feature::ScriptFailureReason])).await
    else {
        return;
    };
    let subject = result_subject(ScriptMessage::KIND);
    let record = |script_id: &str, started: bool| JournalRecord {
        subject: subject.clone(),
        execution_id: "cut".into(),
        schedule_id: Some(SCHEDULE.into()),
        machine_id: MACHINE.into(),
        script_id: Some(script_id.into()),
        started,
        created_at_secs: now_secs(),
    };
    agent
        .store
        .journal_batch(
            "cut".into(),
            vec![
                (entry_key("cut", Some("running")), record("running", true)),
                (entry_key("cut", Some("pending")), record("pending", false)),
            ],
        )
        .await
        .unwrap();
    assert_eq!(agent.store.recover(&agent.flags).await.unwrap(), 2);
    agent.flush.notify_one();

    for (script_id, error) in [
        ("running", "interrupted by agent restart; outcome unknown"),
        ("pending", "not executed: agent restarted earlier in batch"),
    ] {
        let (got, result) = agent.result("cut", Some(script_id)).await;
        assert_eq!(got, subject);
        assert_wire_shape(&result, true);
        assert_eq!(result["exit_code"], 85);
        assert_eq!(result["timed_out"], false);
        assert_eq!(result["error"], error);
        assert_eq!(result["schedule_id"], SCHEDULE);
        assert_eq!(result["failure_reason"], "INTERRUPTED");
        assert_eq!(legacy_status(&result), "FAILED");
    }
}

#[tokio::test]
async fn a_run_cut_by_a_restart_is_reported_interrupted_on_every_kind() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    let markers = tempfile::tempdir().unwrap();
    for kind in SINGLE_KINDS {
        let id = format!("cut-{}", kind.name());
        let marker = markers.path().join(&id);
        agent
            .send(
                kind.name(),
                kind.request(&id, &marks_then_sleeps(&marker), 30),
            )
            .await;
        until_exists(&marker).await;
    }

    agent.store.recover(&agent.flags).await.unwrap();
    agent.flush.notify_one();

    for kind in SINGLE_KINDS {
        let id = format!("cut-{}", kind.name());
        let (subject, result) = agent.result(&id, None).await;
        assert_eq!(subject, result_subject(kind.name()));
        assert_wire_shape(&result, true);
        assert_eq!(result["exit_code"], 85);
        assert_eq!(
            result["error"],
            "interrupted by agent restart; outcome unknown"
        );
        assert_eq!(result["failure_reason"], "INTERRUPTED");
        assert_eq!(legacy_status(&result), "FAILED");
        match kind {
            Kind::Command => assert!(result.get("script_id").is_none(), "{result}"),
            _ => assert_eq!(result["script_id"], format!("{id}-script")),
        }
    }
}

#[tokio::test]
async fn a_reported_run_is_not_reported_again_after_a_restart_on_every_kind() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    for kind in SINGLE_KINDS {
        let id = format!("done-{}", kind.name());
        agent.send(kind.name(), kind.request(&id, OK, 30)).await;
        agent.result(&id, None).await;
        assert!(!agent.store.has_batch(&id).await.unwrap(), "{id}");
    }

    assert_eq!(agent.store.recover(&agent.flags).await.unwrap(), 0);
    agent.flush.notify_one();
    let heard = agent.heard_within_quiet().await;
    for kind in SINGLE_KINDS {
        let id = format!("done-{}", kind.name());
        assert!(!heard.contains(&id), "{id} reported twice");
    }
}

#[tokio::test]
async fn a_second_message_for_a_run_in_progress_runs_nothing_on_every_kind() {
    let Some(mut agent) = Agent::start().await else {
        return;
    };
    let markers = tempfile::tempdir().unwrap();
    for kind in SINGLE_KINDS {
        let id = format!("twice-{}", kind.name());
        let marker = markers.path().join(&id);
        agent
            .send(
                kind.name(),
                kind.request(&id, &marks_then_sleeps(&marker), 30),
            )
            .await;
        until_exists(&marker).await;
        agent.send(kind.name(), kind.request(&id, OK, 30)).await;
    }

    let heard = agent.heard_within_quiet().await;
    for kind in SINGLE_KINDS {
        let id = format!("twice-{}", kind.name());
        assert!(!heard.contains(&id), "{id} ran twice");
    }
}

#[tokio::test]
async fn with_the_flag_off_failures_go_out_without_a_reason_as_before_on_every_kind() {
    let Some(mut agent) = Agent::start_with(FeatureFlags::default()).await else {
        return;
    };
    for kind in SINGLE_KINDS {
        for (prefix, code, timeout_secs) in [
            ("timeout", SLEEPS, 1),
            ("launch", CANNOT_LAUNCH, 30),
            ("exit-85", EXITS_85, 30),
        ] {
            let id = format!("{prefix}-{}", kind.name());
            agent
                .send(kind.name(), kind.request(&id, code, timeout_secs))
                .await;
        }
    }

    for kind in SINGLE_KINDS {
        let (_, timed_out) = agent
            .result(&format!("timeout-{}", kind.name()), None)
            .await;
        assert_wire_shape(&timed_out, false);
        assert_eq!(timed_out["timed_out"], true);
        assert!(timed_out.get("error").is_none(), "{timed_out}");

        let (_, launch) = agent.result(&format!("launch-{}", kind.name()), None).await;
        assert_wire_shape(&launch, false);
        assert_eq!(launch["exit_code"], CANNOT_LAUNCH_EXIT);
        assert_eq!(
            launch.get("error").is_some(),
            CANNOT_LAUNCH_EXIT == 85,
            "{launch}"
        );

        let (_, own_85) = agent
            .result(&format!("exit-85-{}", kind.name()), None)
            .await;
        assert_wire_shape(&own_85, false);
        assert_eq!(own_85["error"], own_85["stderr"]);
        assert_eq!(legacy_status(&own_85), "FAILED");
    }
}
