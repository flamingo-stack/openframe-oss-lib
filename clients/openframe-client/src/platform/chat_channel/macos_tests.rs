use super::*;
use std::os::fd::AsFd;
use std::process::Stdio;
use tokio::io::AsyncReadExt;
use tokio::process::Command;
use tokio::time::{timeout, Duration};

const BOUND: Duration = Duration::from_secs(10);

fn mode(path: &Path) -> u32 {
    fs::metadata(path).unwrap().permissions().mode() & 0o777
}

#[tokio::test]
async fn binding_sets_the_modes_whatever_they_were() {
    let temp = tempfile::tempdir().unwrap();
    let dir = temp.path().join("run");
    let socket = dir.join("chat.sock");
    fs::create_dir(&dir).unwrap();
    fs::set_permissions(&dir, fs::Permissions::from_mode(0o777)).unwrap();

    for _ in 0..2 {
        Listener::bind(socket.to_str().unwrap()).unwrap();

        assert_eq!(mode(&dir), 0o755);
        assert_eq!(mode(&socket), 0o666);
    }
}

#[tokio::test]
async fn a_path_that_is_not_the_agents_own_directory_is_not_used() {
    let temp = tempfile::tempdir().unwrap();
    let real = temp.path().join("real");
    let link = temp.path().join("link");
    let file = temp.path().join("file");
    fs::create_dir(&real).unwrap();
    fs::set_permissions(&real, fs::Permissions::from_mode(0o700)).unwrap();
    std::os::unix::fs::symlink(&real, &link).unwrap();
    fs::write(&file, b"x").unwrap();

    for dir in [&link, &file] {
        let socket = dir.join("chat.sock");
        assert!(Listener::bind(socket.to_str().unwrap()).is_err());
    }

    assert_eq!(mode(&real), 0o700);
    assert_eq!(fs::read_dir(&real).unwrap().count(), 0);
}

#[test]
fn a_directory_of_another_user_is_not_used() {
    if unsafe { libc::geteuid() } == 0 {
        eprintln!("skipping: as root there is no root-owned directory of another user");
        return;
    }

    let error = prepare_directory(Path::new("/private/var")).unwrap_err();

    assert!(
        error.to_string().contains("not a directory owned"),
        "{error:#}"
    );
}

#[test]
fn only_a_session_with_graphic_access_passes() {
    let gui_login = 0x2030;
    let ssh_login = 0x1020;
    let root_session = 0x0001;

    assert!(has_graphic_access(gui_login));
    assert!(!has_graphic_access(ssh_login));
    assert!(!has_graphic_access(root_session));
    assert!(!has_graphic_access(0));
}

#[tokio::test]
async fn a_caller_is_known_by_its_process_session_and_signature() {
    let temp = tempfile::tempdir().unwrap();
    let socket = temp.path().join("chat.sock");
    let mut listener = Listener::bind(socket.to_str().unwrap()).unwrap();
    let nc = Command::new("/usr/bin/nc")
        .arg("-U")
        .arg(&socket)
        .stdin(Stdio::piped())
        .kill_on_drop(true)
        .spawn()
        .unwrap();

    let connection = timeout(BOUND, listener.accept())
        .await
        .expect("nc connects")
        .unwrap();
    let caller = connection.caller().unwrap();

    assert_eq!(caller.to_string(), format!("pid {}", nc.id().unwrap()));

    let own_session = u32::MAX;
    let (mut id, mut attributes) = (0, 0);
    assert_eq!(
        unsafe { SessionGetInfo(own_session, &mut id, &mut attributes) },
        0
    );
    assert_eq!(
        caller.check_session().is_ok(),
        has_graphic_access(attributes)
    );

    let nc_requirement = r#"identifier "com.apple.nc" and anchor apple"#;
    check_signature(caller.token, nc_requirement).unwrap();
    assert!(check_signature(caller.token, &chat_requirement()).is_err());
}

#[tokio::test]
async fn an_answer_ends_even_while_another_process_holds_the_socket() {
    let temp = tempfile::tempdir().unwrap();
    let socket = temp.path().join("chat.sock");
    let mut listener = Listener::bind(socket.to_str().unwrap()).unwrap();
    let mut client = UnixStream::connect(&socket).await.unwrap();
    let connection = timeout(BOUND, listener.accept())
        .await
        .expect("the client is accepted")
        .unwrap();
    let _inherited = connection.0.as_fd().try_clone_to_owned().unwrap();

    connection.answer(b"the answer").await.unwrap();

    let mut answer = String::new();
    timeout(BOUND, client.read_to_string(&mut answer))
        .await
        .expect("the answer ends")
        .unwrap();
    assert_eq!(answer, "the answer");
}

#[test]
fn the_chat_requirement_is_well_formed() {
    chat_requirement().parse::<SecRequirement>().unwrap();
}
