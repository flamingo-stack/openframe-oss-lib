use super::*;
use std::fs::File;
use std::io::Read;
use tokio::time::{sleep, timeout, Duration};

const BOUND: Duration = Duration::from_secs(10);
/// The pipe's own descriptor needs SYSTEM as the creator.
const TEST_SDDL: &str = "D:P(A;;GA;;;WD)";

fn pipe_name() -> String {
    format!(r"\\.\pipe\openframe-chat-test-{}", uuid::Uuid::new_v4())
}

/// A caller that reads only when asked to: an async client reads ahead on its own.
fn open(name: &str) -> File {
    File::open(name).unwrap()
}

async fn accept(listener: &mut Listener) -> Connection {
    timeout(BOUND, listener.accept())
        .await
        .expect("the caller is accepted")
        .unwrap()
}

async fn read_all(mut client: File) -> String {
    let read = tokio::task::spawn_blocking(move || {
        let mut answer = String::new();
        client.read_to_string(&mut answer).map(|_| answer)
    });
    timeout(BOUND, read)
        .await
        .expect("the server closes the pipe")
        .unwrap()
        .unwrap()
}

fn caller(image: &str, session: u32) -> Caller {
    Caller {
        pid: 1,
        image: image.into(),
        session,
    }
}

#[test]
fn only_the_installed_path_passes() {
    let installed = Path::new(r"\\?\C:\ProgramData\OpenFrame\openframe-chat\agent.exe");
    let same = |image: &str| is_same_path(Path::new(image), installed);

    assert!(same(r"C:\ProgramData\OpenFrame\openframe-chat\agent.exe"));
    assert!(same(r"c:\PROGRAMDATA\openframe\OpenFrame-Chat\AGENT.EXE"));
    assert!(same(
        r"\\?\C:\ProgramData\OpenFrame\openframe-chat\agent.exe"
    ));

    assert!(!same(r"C:\Users\user\agent.exe"));
    assert!(!same(r"C:\Users\user\OpenFrame\openframe-chat\agent.exe"));
    assert!(!same(
        r"C:\ProgramData\OpenFrame\openframe-chat\agent.exe.old"
    ));
    assert!(!same(r"C:\ProgramData\OpenFrame\openframe-chat"));
    assert!(!same(""));
}

#[test]
fn only_a_session_of_a_user_passes() {
    assert!(caller("chat.exe", 1).check_session().is_ok());
    assert!(caller("chat.exe", 7).check_session().is_ok());
    assert!(caller("chat.exe", 0).check_session().is_err());
}

#[tokio::test]
async fn a_hard_link_to_the_chat_is_not_the_chat() {
    let dir = tempfile::tempdir().unwrap();
    let chat = dir.path().join("agent.exe");
    let link = dir.path().join("link.exe");
    std::fs::write(&chat, b"x").unwrap();
    std::fs::hard_link(&chat, &link).unwrap();

    for (image, passes) in [(&chat, true), (&link, false)] {
        let image = std::fs::canonicalize(image).unwrap();
        let image = image.to_str().unwrap().to_ascii_uppercase();
        let checked = caller(&image, 1)
            .check_binary(async { Ok(chat.clone()) })
            .await;
        assert_eq!(checked.is_ok(), passes, "{image}: {checked:?}");
    }
}

#[tokio::test]
async fn a_chat_that_is_not_installed_is_refused() {
    let missing = tempfile::tempdir().unwrap().path().join("agent.exe");
    let image = missing.to_str().unwrap().to_string();

    assert!(caller(&image, 1)
        .check_binary(async { Ok(missing) })
        .await
        .is_err());
    assert!(caller(&image, 1)
        .check_binary(async { anyhow::bail!("no chat is installed") })
        .await
        .is_err());
}

#[test]
fn the_pipe_descriptor_is_well_formed() {
    SecurityDescriptor::from_sddl(PIPE_SDDL).unwrap();
}

#[tokio::test]
async fn the_answer_is_readable_after_the_server_closed_the_pipe() {
    let name = pipe_name();
    let mut listener = Listener::bind_with(&name, TEST_SDDL).unwrap();
    let client = open(&name);

    let connection = accept(&mut listener).await;
    let caller = connection.caller().unwrap();
    assert_eq!(caller.pid, std::process::id());
    let own_image = std::fs::canonicalize(std::env::current_exe().unwrap()).unwrap();
    assert!(
        is_same_path(&caller.image, &own_image),
        "{} is not {}",
        caller.image.display(),
        own_image.display()
    );
    let mut own_session = 0;
    unsafe {
        windows::Win32::System::RemoteDesktop::ProcessIdToSessionId(
            std::process::id(),
            &mut own_session,
        )
    }
    .unwrap();
    assert_eq!(caller.session, own_session);

    timeout(BOUND, connection.answer(b"the answer"))
        .await
        .expect("the write does not wait for the reader")
        .unwrap();
    assert_eq!(read_all(client).await, "the answer");
}

#[tokio::test]
async fn a_refused_caller_reads_no_bytes() {
    let name = pipe_name();
    let mut listener = Listener::bind_with(&name, TEST_SDDL).unwrap();
    let client = open(&name);

    drop(accept(&mut listener).await);

    assert_eq!(read_all(client).await, "");
}

#[tokio::test]
async fn callers_that_leave_or_never_read_do_not_hold_up_the_next_one() {
    let name = pipe_name();
    let mut listener = Listener::bind_with(&name, TEST_SDDL).unwrap();

    let never_reads = open(&name);
    let connection = accept(&mut listener).await;
    timeout(BOUND, connection.answer(b"unread"))
        .await
        .expect("the write does not wait for the reader")
        .unwrap();

    drop(open(&name));
    let connection = accept(&mut listener).await;
    let _ = timeout(BOUND, connection.answer(b"lost"))
        .await
        .expect("the write does not wait for a caller that left");

    let next = open(&name);
    let connection = accept(&mut listener).await;
    connection.answer(b"the answer").await.unwrap();
    assert_eq!(read_all(next).await, "the answer");
    drop(never_reads);
}

#[tokio::test]
async fn the_name_stays_served_while_a_caller_is_handled() {
    let name = pipe_name();
    let mut listener = Listener::bind_with(&name, TEST_SDDL).unwrap();
    let _first = open(&name);
    let _handled = accept(&mut listener).await;

    let second = open(&name);
    accept(&mut listener)
        .await
        .answer(b"the answer")
        .await
        .unwrap();

    assert_eq!(read_all(second).await, "the answer");
}

#[tokio::test]
async fn a_name_that_is_already_served_is_not_joined() {
    let name = pipe_name();
    let listener = Listener::bind_with(&name, TEST_SDDL).unwrap();

    assert!(Listener::bind_with(&name, TEST_SDDL).is_err());
    drop(listener);
    timeout(BOUND, async {
        while Listener::bind_with(&name, TEST_SDDL).is_err() {
            sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("a name that is no longer served can be taken");
}

#[tokio::test]
async fn a_caller_cannot_open_the_pipe_for_writing() {
    let name = pipe_name();
    let _listener = Listener::bind_with(&name, TEST_SDDL).unwrap();

    assert!(File::options().read(true).write(true).open(&name).is_err());
}
