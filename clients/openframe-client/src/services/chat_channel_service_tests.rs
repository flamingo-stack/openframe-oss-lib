use super::*;
use crate::models::{InitialConfiguration, Installation, InstalledTool};
use crate::test_support::{directories, registered_agent};
use anyhow::bail;
use tempfile::TempDir;
use tokio::io::AsyncReadExt;
use tokio::net::UnixStream;

const BOUND: Duration = Duration::from_secs(10);

const ANSWER: &str =
    r#"{"token":"machine-token","serverUrl":"https://tenant.example","machineId":"machine"}"#;

struct Fixture {
    service: ChatChannelService,
    agent: AgentConfigurationService,
    _dir: TempDir,
}

/// The channel of a registered agent, for callers in a session that passes.
async fn fixture(dev_mode: bool) -> Fixture {
    let dir = tempfile::tempdir().unwrap();
    let directories = directories(&dir);
    let initial = InitialConfigurationService::new(directories.clone()).unwrap();
    initial
        .save(&InitialConfiguration {
            server_host: "tenant.example".into(),
            ..Default::default()
        })
        .unwrap();
    let agent = registered_agent(&directories).await;
    let service = ChatChannelService::new(
        agent.clone(),
        initial,
        InstalledToolsService::new(directories.clone()).unwrap(),
        directories,
        dev_mode,
    );
    Fixture {
        service: ChatChannelService {
            endpoint: dir.path().join("run/chat.sock").display().to_string(),
            check_session: |_| Ok(()),
            ..service
        },
        agent,
        _dir: dir,
    }
}

async fn connect(endpoint: &str) -> UnixStream {
    timeout(BOUND, async {
        loop {
            match UnixStream::connect(endpoint).await {
                Ok(stream) => return stream,
                Err(_) => sleep(Duration::from_millis(10)).await,
            }
        }
    })
    .await
    .expect("the channel accepts connections")
}

async fn ask(endpoint: &str) -> String {
    let mut stream = connect(endpoint).await;
    let mut answer = String::new();
    timeout(BOUND, stream.read_to_string(&mut answer))
        .await
        .expect("the agent closes the connection")
        .unwrap();
    answer
}

#[tokio::test]
async fn a_process_that_is_not_the_chat_gets_no_bytes() {
    let f = fixture(false).await;
    f.service.start();

    assert_eq!(ask(&f.service.endpoint).await, "");
}

#[tokio::test]
async fn the_dev_bypass_answers_with_the_stored_settings() {
    let f = fixture(true).await;
    f.service.start();

    assert_eq!(ask(&f.service.endpoint).await, ANSWER);
}

#[tokio::test]
async fn the_dev_bypass_does_not_skip_the_session_check() {
    let mut f = fixture(true).await;
    f.service.check_session = |_| bail!("not a user's session");
    f.service.start();

    assert_eq!(ask(&f.service.endpoint).await, "");
}

#[tokio::test]
async fn the_next_caller_gets_a_renewed_token() {
    let f = fixture(true).await;
    f.service.start();
    assert_eq!(ask(&f.service.endpoint).await, ANSWER);

    f.agent
        .update_tokens("renewed-token".into(), "refresh".into())
        .await
        .unwrap();

    assert_eq!(
        ask(&f.service.endpoint).await,
        ANSWER.replace("machine-token", "renewed-token")
    );
}

#[tokio::test]
async fn an_agent_without_a_token_or_machine_id_answers_nothing_until_it_has_both() {
    let f = fixture(true).await;
    f.service.start();

    f.agent
        .update_tokens(String::new(), String::new())
        .await
        .unwrap();
    assert_eq!(ask(&f.service.endpoint).await, "");

    f.agent
        .update_tokens("machine-token".into(), "refresh".into())
        .await
        .unwrap();
    f.agent
        .save_registration_data(String::new(), String::new(), String::new())
        .await
        .unwrap();
    assert_eq!(ask(&f.service.endpoint).await, "");

    f.agent
        .save_registration_data("machine".into(), "client".into(), "secret".into())
        .await
        .unwrap();
    assert_eq!(ask(&f.service.endpoint).await, ANSWER);
}

#[tokio::test]
async fn a_socket_left_by_an_earlier_agent_is_replaced() {
    let f = fixture(true).await;
    let socket = std::path::Path::new(&f.service.endpoint);
    std::fs::create_dir(socket.parent().unwrap()).unwrap();
    // Not a listener: a process another test forks right now would keep that one answering.
    drop(std::os::unix::net::UnixDatagram::bind(socket).unwrap());

    f.service.start();

    assert_eq!(ask(&f.service.endpoint).await, ANSWER);
}

#[tokio::test]
async fn callers_that_leave_or_never_read_do_not_hold_up_the_next_one() {
    let f = fixture(true).await;
    f.service.start();

    let mut never_read = Vec::new();
    for _ in 0..20 {
        drop(connect(&f.service.endpoint).await);
        never_read.push(connect(&f.service.endpoint).await);
    }

    let answer = timeout(STEP_BOUND, ask(&f.service.endpoint))
        .await
        .expect("the channel is free for the next caller");
    assert_eq!(answer, ANSWER);
}

#[tokio::test]
async fn the_installed_chat_is_the_one_on_record() {
    let f = fixture(false).await;
    assert!(f.service.installed_chat().await.is_err());

    let app = "/Applications/OpenFrame.app/Contents/MacOS/openframe-chat";
    f.service
        .installed_tools_service
        .save(InstalledTool {
            tool_agent_id: "openframe-chat".into(),
            installation: Installation::GuiApp {
                executable_path: app.into(),
                bundle_id: None,
            },
            ..Default::default()
        })
        .await
        .unwrap();

    assert_eq!(
        f.service.installed_chat().await.unwrap(),
        std::path::Path::new(app)
    );
}

#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn a_slow_check_does_not_make_the_other_callers_wait() {
    let mut f = fixture(true).await;
    f.service.check_session = |_| {
        std::thread::sleep(Duration::from_millis(800));
        Ok(())
    };
    f.service.start();
    let endpoint = f.service.endpoint.clone();

    let started = std::time::Instant::now();
    let asks: Vec<_> = (0..4)
        .map(|_| {
            let endpoint = endpoint.clone();
            tokio::spawn(async move { ask(&endpoint).await })
        })
        .collect();
    for ask in asks {
        assert_eq!(ask.await.unwrap(), ANSWER);
    }
    // One at a time the four checks alone take 3.2 s.
    assert!(
        started.elapsed() < Duration::from_millis(1600),
        "{:?}",
        started.elapsed()
    );
}
