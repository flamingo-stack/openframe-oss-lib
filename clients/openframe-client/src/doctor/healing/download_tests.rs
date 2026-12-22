use super::*;

#[test]
fn only_our_staged_installers_in_the_secured_folder_count() {
    let secured = Path::new(r"C:\ProgramData\OpenFrame\secured");
    let prefix = "ndp48-x86-x64-allos-enu";

    assert!(is_staged(
        Path::new(r"C:\ProgramData\OpenFrame\secured\ndp48-x86-x64-allos-enu-1b4e28ba.exe"),
        secured,
        prefix
    ));
    assert!(is_staged(
        Path::new(r"c:\programdata\openframe\SECURED\NDP48-x86-x64-AllOS-ENU-1b4e28ba.EXE"),
        secured,
        prefix
    ));
    assert!(!is_staged(
        Path::new(r"C:\Users\Public\ndp48-x86-x64-allos-enu-1b4e28ba.exe"),
        secured,
        prefix
    ));
    assert!(!is_staged(
        Path::new(r"C:\ProgramData\OpenFrame\secured\ndp48-x86-x64-allos-enu.txt"),
        secured,
        prefix
    ));
    assert!(!is_staged(
        Path::new(r"C:\ProgramData\OpenFrame\secured\dotnet48-install.txt"),
        secured,
        prefix
    ));
}

/// Serves one response of `length` bytes: each chunk after its pause, then silence on an open connection.
async fn serve(length: usize, chunks: Vec<(Duration, Vec<u8>)>) -> String {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/installer.exe", listener.local_addr().unwrap());
    tokio::spawn(async move {
        let (mut stream, _) = listener.accept().await.unwrap();
        let _ = stream.read(&mut [0u8; 1024]).await;
        let head = format!("HTTP/1.1 200 OK\r\nContent-Length: {length}\r\n\r\n");
        stream.write_all(head.as_bytes()).await.unwrap();
        for (pause, chunk) in chunks {
            tokio::time::sleep(pause).await;
            if stream.write_all(&chunk).await.is_err() {
                return;
            }
        }
        std::future::pending::<()>().await;
    });
    url
}

#[tokio::test]
async fn a_slow_download_that_keeps_sending_runs_past_the_stall_limit() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("installer.exe");
    let stall = Duration::from_millis(500);
    let pause = Duration::from_millis(60);
    let url = serve(10, vec![(pause, vec![7u8]); 10]).await;
    let started = std::time::Instant::now();

    download(&url, &path, "installer", 1024, stall)
        .await
        .unwrap();

    assert!(started.elapsed() > stall, "{:?}", started.elapsed());
    assert_eq!(std::fs::read(&path).unwrap(), vec![7u8; 10]);
}

#[tokio::test]
async fn a_download_that_goes_silent_ends_at_the_stall_limit() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("installer.exe");
    let url = serve(10, vec![(Duration::ZERO, vec![7u8; 4])]).await;

    let stalled = tokio::time::timeout(
        Duration::from_secs(15),
        download(&url, &path, "installer", 1024, Duration::from_millis(200)),
    )
    .await
    .expect("the stall limit ends the download");

    let message = format!("{:#}", stalled.unwrap_err());
    assert!(message.contains("sent nothing"), "{message}");
}
