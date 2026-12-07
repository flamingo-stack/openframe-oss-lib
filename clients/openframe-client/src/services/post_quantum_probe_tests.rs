use super::*;
use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer};
use rustls::ServerConfig;
use std::sync::atomic::{AtomicBool, Ordering};
use tokio::io::{copy_bidirectional, AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio_rustls::TlsAcceptor;

const MIDDLEBOX_MAX_CLIENT_HELLO: usize = 1000;
const TEST_LIMIT: Duration = Duration::from_secs(2);

#[derive(Clone, Copy)]
enum LargeHello {
    Close,
    Hold,
    CloseFirst,
}

struct TlsServer {
    address: String,
    roots: RootCertStore,
}

async fn tls_server() -> TlsServer {
    let certified = rcgen::generate_simple_self_signed(vec!["localhost".to_string()]).unwrap();
    let cert = CertificateDer::from(certified.cert.der().to_vec());
    let key = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(certified.key_pair.serialize_der()));
    let config = ServerConfig::builder_with_provider(Arc::new(aws_lc_rs::default_provider()))
        .with_safe_default_protocol_versions()
        .unwrap()
        .with_no_client_auth()
        .with_single_cert(vec![cert.clone()], key)
        .unwrap();
    let acceptor = TlsAcceptor::from(Arc::new(config));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    tokio::spawn(async move {
        while let Ok((tcp, _)) = listener.accept().await {
            let acceptor = acceptor.clone();
            tokio::spawn(async move {
                let _ = acceptor.accept(tcp).await;
            });
        }
    });

    let mut roots = RootCertStore::empty();
    roots.add(cert).unwrap();
    TlsServer {
        address: format!("localhost:{port}"),
        roots,
    }
}

async fn middlebox(backend: String, large_hello: LargeHello) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let dropped_one = Arc::new(AtomicBool::new(false));
    tokio::spawn(async move {
        while let Ok((mut client, _)) = listener.accept().await {
            let backend = backend.clone();
            let dropped_one = dropped_one.clone();
            tokio::spawn(async move {
                let mut header = [0u8; 5];
                client.read_exact(&mut header).await.unwrap();
                let record_len = u16::from_be_bytes([header[3], header[4]]) as usize;
                let drop_it = record_len > MIDDLEBOX_MAX_CLIENT_HELLO
                    && match large_hello {
                        LargeHello::Close | LargeHello::Hold => true,
                        LargeHello::CloseFirst => !dropped_one.swap(true, Ordering::SeqCst),
                    };
                if drop_it {
                    if let LargeHello::Hold = large_hello {
                        tokio::time::sleep(TEST_LIMIT * 2).await;
                    }
                    return;
                }
                let mut server = TcpStream::connect(backend).await.unwrap();
                server.write_all(&header).await.unwrap();
                let _ = copy_bidirectional(&mut client, &mut server).await;
            });
        }
    });
    format!("localhost:{port}")
}

#[tokio::test]
async fn a_clean_network_reports_post_quantum_and_classical_handshakes_as_ok() {
    let server = tls_server().await;

    let line = probe_round(&server.address, server.roots, TEST_LIMIT).await;

    assert_eq!(line, "pq=ok(X25519MLKEM768) classical=ok(X25519)");
}

#[tokio::test]
async fn a_middlebox_that_drops_a_large_client_hello_fails_only_the_post_quantum_handshake() {
    let server = tls_server().await;
    let address = middlebox(server.address, LargeHello::Close).await;

    let line = probe_round(&address, server.roots, TEST_LIMIT).await;

    assert!(line.starts_with("pq=failed("), "{line}");
    assert!(line.ends_with(" classical=ok(X25519)"), "{line}");
}

#[tokio::test]
async fn a_middlebox_that_black_holes_a_large_client_hello_times_out_only_the_post_quantum_handshake(
) {
    let server = tls_server().await;
    let address = middlebox(server.address, LargeHello::Hold).await;

    let line = probe_round(&address, server.roots, TEST_LIMIT).await;

    assert!(line.starts_with("pq=failed(timed out"), "{line}");
    assert!(line.ends_with(" classical=ok(X25519)"), "{line}");
}

#[tokio::test]
async fn a_single_failed_post_quantum_handshake_is_retried_before_it_is_reported() {
    let server = tls_server().await;
    let address = middlebox(server.address, LargeHello::CloseFirst).await;

    let line = probe_round(&address, server.roots, TEST_LIMIT).await;

    assert_eq!(line, "pq=ok(X25519MLKEM768) classical=ok(X25519)");
}
