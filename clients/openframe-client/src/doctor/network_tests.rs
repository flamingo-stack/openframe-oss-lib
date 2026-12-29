use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::mpsc;

use super::*;
use crate::test_support::{runs_behind_proxy, SERVER_CERTIFICATE, SERVER_KEY};
use async_nats::rustls::{
    self,
    pki_types::{ServerName, UnixTime},
};

#[tokio::test(start_paused = true)]
async fn a_dns_server_that_never_answers_is_not_waited_for() {
    let lookup = std::future::pending::<io::Result<std::iter::Empty<_>>>();
    let checked = timeout(2 * DNS_TIMEOUT, check_dns_resolve("acme.test", lookup)).await;
    let (finding, addresses) = checked.expect("its own limit");
    assert_eq!((finding.code, finding.status), (Code::Dns, Status::Fail));
    assert!(addresses.is_empty());
}

/// The request head, up to the empty line.
fn read_head(stream: &mut impl Read) -> String {
    let mut head = Vec::new();
    let mut byte = [0];
    while !head.ends_with(b"\r\n\r\n") && stream.read(&mut byte).unwrap_or(0) == 1 {
        head.push(byte[0]);
    }
    String::from_utf8(head).unwrap()
}

/// A server with the HTTP client's TLS, and the requests it got. As a proxy it answers in place of every host.
fn web_server(answer: String) -> (String, mpsc::Receiver<String>) {
    web_server_during(0..usize::MAX, answer)
}

/// Ends every connection outside `served` at once.
fn web_server_during(
    served: std::ops::Range<usize>,
    answer: String,
) -> (String, mpsc::Receiver<String>) {
    let (certificate, key) = (SERVER_CERTIFICATE.as_bytes(), SERVER_KEY.as_bytes());
    let identity = native_tls::Identity::from_pkcs8(certificate, key).unwrap();
    let acceptor = native_tls::TlsAcceptor::new(identity).unwrap();
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let host = listener.local_addr().unwrap().to_string();
    let (received, requests) = mpsc::channel();
    std::thread::spawn(move || {
        for (number, stream) in listener.incoming().enumerate() {
            let mut stream = stream.unwrap();
            if !served.contains(&number) {
                continue;
            }
            let mut first = [0];
            if stream.peek(&mut first).is_ok() && first == *b"C" {
                assert!(read_head(&mut stream).starts_with("CONNECT "));
                stream.write_all(b"HTTP/1.1 200 OK\r\n\r\n").unwrap();
            }
            // A client that only connects or cannot use this TLS ends the handshake.
            if let Ok(mut stream) = acceptor.accept(stream) {
                let _ = received.send(read_head(&mut stream));
                let _ = stream.write_all(answer.as_bytes());
                let _ = stream.shutdown();
            }
        }
    });
    (host, requests)
}

fn answer(status: u16, seconds_ago: i64) -> String {
    let date = (Utc::now() - TimeDelta::seconds(seconds_ago)).format("%a, %d %b %Y %H:%M:%S GMT");
    // Following the redirect of a 302 would end in a refused connection.
    format!("HTTP/1.1 {status} X\r\nLocation: https://127.0.0.1:9/\r\nDate: {date}\r\nContent-Length: 0\r\n\r\n")
}

#[tokio::test]
async fn the_unverified_request_shows_issuer_and_clock_and_gives_nothing_away() {
    let (host, requests) = web_server(answer(302, 600));
    let seen = observe(&host, Client::builder().no_proxy(), Duration::from_secs(20))
        .await
        .unwrap();
    assert_eq!(
        seen.issuer.as_deref(),
        Some("Test Inspection CA, OpenFrame Test")
    );
    let ahead = seen.clock_ahead.unwrap().num_seconds();
    assert!((600..630).contains(&ahead), "{ahead} seconds");

    let request = requests.recv_timeout(Duration::from_secs(5)).unwrap();
    let mut lines: Vec<_> = request.trim_end().lines().collect();
    lines.sort_unstable();
    let host = format!("host: {host}");
    assert_eq!(lines, ["GET /ws/nats HTTP/1.1", "accept: */*", &host]);
}

#[tokio::test]
async fn a_server_that_never_answers_is_not_waited_for() {
    let silent = TcpListener::bind("127.0.0.1:0").unwrap();
    let host = silent.local_addr().unwrap().to_string();
    let limit = Duration::from_millis(200);
    let seen = observe(&host, Client::builder().no_proxy(), limit);
    let seen = timeout(Duration::from_secs(5), seen).await;
    assert!(seen.expect("its own limit").is_none());
}

#[test]
fn a_host_that_answers_only_through_the_proxy_is_a_failure() {
    let (web_host, _requests) = web_server(answer(401, 0));
    let name = "doctor::network::tests::a_host_that_answers_only_through_the_proxy_is_a_failure";
    if !runs_behind_proxy(name, &format!("http://{web_host}")) {
        return;
    }

    // From here on another process runs: its proxy is the server above, and `web_host` is a server of its own.
    let closing = TcpListener::bind("127.0.0.1:0").unwrap();
    let closing_host = closing.local_addr().unwrap().to_string();
    std::thread::spawn(move || closing.incoming().for_each(drop));
    let refusing = TcpListener::bind("127.0.0.1:0").unwrap().local_addr();
    let refusing_host = refusing.unwrap().to_string();
    // The first four connections are the TCP check, HTTPS, the look at the certificate and NATS.
    let (failing_host, _requests) = web_server_during(0..3, answer(401, 0));
    let (recovering_host, _requests) = web_server_during(4..usize::MAX, answer(401, 0));
    // Longer than a DNS label can be, so it fails without a DNS query.
    let unresolvable = "a".repeat(64);
    use Code::*;
    let blocked = &[Dns, Tcp, Nats, Proxy][..];
    let https_works = &[Dns, Tcp, Tls, Nats, Clock, Proxy];
    let cases = [
        (
            "closes every connection",
            &closing_host,
            false,
            Status::Fail,
            blocked,
        ),
        (
            "refuses connections",
            &refusing_host,
            false,
            Status::Fail,
            &[Dns, Tcp, Proxy],
        ),
        (
            "does not resolve",
            &unresolvable,
            false,
            Status::Fail,
            &[Dns, Proxy],
        ),
        (
            "not trusted, so its clock is not either",
            &web_host,
            false,
            Status::Info,
            blocked,
        ),
        (
            "answers directly, then fails",
            &failing_host,
            false,
            Status::Info,
            blocked,
        ),
        (
            "fails, then answers directly",
            &recovering_host,
            false,
            Status::Info,
            blocked,
        ),
        (
            "trusted by HTTPS in local mode",
            &web_host,
            true,
            Status::Info,
            https_works,
        ),
    ];
    let runtime = tokio::runtime::Runtime::new().unwrap();
    for (name, host, local_mode, status, expected) in cases {
        // Trusts nothing, so NATS stays blocked.
        let local_tls = local_mode.then(|| Err(anyhow::anyhow!("no certificate authority")));
        let findings = runtime.block_on(check_network(host, "id", local_tls));
        let codes: Vec<_> = findings.iter().map(|f| f.code).collect();
        assert_eq!(codes, expected, "{name}");
        assert_eq!(findings.last().unwrap().status, status, "{name}");
        let blocked = findings
            .iter()
            .any(|f| matches!(f.code, Dns | Tcp | Nats) && f.status == Status::Fail);
        assert!(blocked, "{name}: the agent itself cannot connect");
    }
    let not_blocked = runtime.block_on(check_proxy(&closing_host, false));
    assert_eq!(not_blocked.unwrap().status, Status::Info);
}

#[tokio::test]
async fn nats_waits_for_the_https_answer() {
    let server = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let host = server.local_addr().unwrap().to_string();
    let mut unanswered = Vec::new();
    let next = async {
        // The TCP check, HTTPS and the look at the certificate.
        for _ in 0..3 {
            unanswered.push(server.accept().await.unwrap());
        }
        timeout(Duration::from_millis(200), server.accept()).await
    };
    tokio::select! {
        _ = check_network(&host, "id", None) => panic!("HTTPS has no answer yet"),
        next = next => assert!(next.is_err(), "NATS connected before the HTTPS answer"),
    }
}

#[tokio::test]
async fn https_is_asked_as_the_agent_and_any_answer_counts() {
    let (host, requests) = web_server(answer(401, 0));
    let asked = ask_https(&host, "local-id", true).await;
    assert!(asked.is_ok(), "{asked:?}");
    let request = requests.recv_timeout(Duration::from_secs(5)).unwrap();
    assert!(request.starts_with("GET /ws/nats HTTP/1.1"), "{request}");
    assert!(request.contains("x-machine-id: local-id"), "{request}");

    let untrusted = ask_https(&host, "local-id", false).await;
    assert!(
        matches!(untrusted, Err(HttpsError::NoConnection(_))),
        "{untrusted:?}"
    );
    let (host, _requests) = web_server(String::new());
    let silent = ask_https(&host, "local-id", true).await;
    assert!(matches!(silent, Err(HttpsError::NoAnswer(_))), "{silent:?}");
}

#[test]
fn https_is_a_finding_of_its_own_only_when_nats_does_not_say_what_blocks_both() {
    let no_connection = || Err(HttpsError::NoConnection("bad\nversion".into()));
    let no_answer = || Err(HttpsError::NoAnswer("timed\nout".into()));
    let cut = || Err(ProbeError::Upgrade(None));
    let cases = [
        (
            Ok(()),
            Ok(()),
            "",
            Some((Status::Pass, "HTTPS connection ok")),
        ),
        (
            Ok(()),
            Err(ProbeError::Timeout),
            "Acme Inspection",
            Some((Status::Pass, "ok, certificate issued by 'Acme Inspection'")),
        ),
        (
            no_connection(),
            Ok(()),
            "",
            Some((Status::Fail, "(bad version), so the agent cannot register")),
        ),
        (
            no_connection(),
            cut(),
            "",
            Some((Status::Fail, "(bad version)")),
        ),
        (
            no_answer(),
            Ok(()),
            "",
            Some((Status::Warn, "(timed out). This can be temporary")),
        ),
        (no_connection(), Err(ProbeError::Timeout), "", None),
        (
            no_answer(),
            Err(ProbeError::Unreachable("".into())),
            "",
            None,
        ),
        (
            no_connection(),
            Err(ProbeError::Certificate(CertificateError::UnknownIssuer)),
            "Acme Inspection",
            None,
        ),
    ];
    for (https, connected, issuer, expected) in cases {
        let case = format!("{https:?} {connected:?}");
        let finding = https_finding("acme.test", https, &connected, &seen(issuer, None));
        let shown = finding.map(|f| (f.status, f.advice.unwrap_or(f.title)));
        assert_eq!(
            shown.as_ref().map(|(status, _)| *status),
            expected.map(|(status, _)| status),
            "{case}"
        );
        if let (Some((_, text)), Some((_, part))) = (shown, expected) {
            assert!(text.contains(part), "{case}: {text}");
        }
    }
}

#[test]
fn the_clock_is_worth_a_warning_from_five_minutes() {
    let cases = [
        (299, None),
        (-299, None),
        (300, Some("5 minutes ahead of")),
        (-300, Some("5 minutes behind")),
        (-3 * 3600, Some("3 hours behind")),
        (36 * 3600, Some("36 hours ahead of")),
        (400 * 86400, Some("400 days ahead of")),
    ];
    for (seconds, expected) in cases {
        let ahead = TimeDelta::seconds(seconds);
        assert_eq!(clock_error(ahead).as_deref(), expected, "{seconds}");
        let finding = clock_finding(ahead);
        let status = expected.map_or(Status::Pass, |_| Status::Warn);
        assert_eq!((finding.code, finding.status), (Code::Clock, status));
        assert!(finding.title.contains(expected.unwrap_or("matches")));
    }
}

fn seen(issuer: &str, clock_ahead: Option<i64>) -> Observation {
    Observation {
        issuer: Some(issuer.to_string()).filter(|issuer| !issuer.is_empty()),
        clock_ahead: clock_ahead.map(TimeDelta::seconds),
    }
}

#[test]
fn each_nats_problem_gets_its_own_advice_on_one_line() {
    let handshake = rustls::Error::AlertReceived(rustls::AlertDescription::HandshakeFailure);
    let certificate = |error| Err(ProbeError::Certificate(error));
    let nothing = || seen("", None);
    let proxy = || seen("Proxy CA", Some(0));
    let cases = [
        (Ok(()), nothing(), Status::Pass, ""),
        (
            Err(ProbeError::Timeout),
            nothing(),
            Status::Fail,
            "acme.test did not answer the agent in time. The agent does not use a proxy: allow direct HTTPS with TLS 1.3 and WebSocket",
        ),
        (
            Err(ProbeError::Unreachable("refused".into())),
            nothing(),
            Status::Fail,
            "cannot connect to acme.test (refused). The agent does not use a proxy",
        ),
        (
            certificate(CertificateError::UnknownIssuer),
            nothing(),
            Status::Fail,
            "root certificate for the whole computer, on Windows in the 'Local Machine' store",
        ),
        (
            certificate(CertificateError::UnknownIssuer),
            proxy(),
            Status::Fail,
            "does not trust the certificate of acme.test (issued by 'Proxy CA'). If a firewall",
        ),
        (
            certificate(CertificateError::NotValidForName),
            proxy(),
            Status::Fail,
            "for a different name (issued by 'Proxy CA'). Check the DNS settings",
        ),
        (
            certificate(CertificateError::NotValidForNameContext {
                expected: ServerName::try_from("acme.test").unwrap(),
                presented: Vec::new(),
            }),
            nothing(),
            Status::Fail,
            "for a different name. Check the DNS settings",
        ),
        (
            certificate(CertificateError::ExpiredContext {
                time: UnixTime::now(),
                not_after: UnixTime::now(),
            }),
            nothing(),
            Status::Fail,
            "has expired. Check the date and time of this device first",
        ),
        (
            certificate(CertificateError::NotValidYetContext {
                time: UnixTime::now(),
                not_before: UnixTime::now(),
            }),
            nothing(),
            Status::Fail,
            "is not valid yet. Check the date and time of this device first",
        ),
        (
            certificate(CertificateError::Expired),
            nothing(),
            Status::Fail,
            "has expired. Check the date and time of this device first",
        ),
        (
            certificate(CertificateError::NotValidYet),
            seen("Proxy CA", Some(-3 * 3600)),
            Status::Fail,
            "is not valid yet, and the clock of this device is 3 hours behind the server. Set",
        ),
        (
            certificate(CertificateError::Expired),
            proxy(),
            Status::Fail,
            "(issued by 'Proxy CA') has expired. The clock of this device is right",
        ),
        (
            Err(ProbeError::Tls(handshake.clone())),
            nothing(),
            Status::Fail,
            "HandshakeFailure). The agent needs TLS 1.3",
        ),
        (
            Err(ProbeError::Tls(handshake)),
            proxy(),
            Status::Fail,
            "The certificate there is issued by 'Proxy CA'. The agent needs TLS 1.3",
        ),
        (
            Err(ProbeError::RootCertificates("one\ntwo".into())),
            nothing(),
            Status::Fail,
            "cannot be read (one two)",
        ),
        (
            Err(ProbeError::Upgrade(None)),
            nothing(),
            Status::Fail,
            "cut during the WebSocket upgrade",
        ),
        (
            Err(ProbeError::Upgrade(Some(503))),
            nothing(),
            Status::Warn,
            "HTTP 503. Check the server URL. If it is right, try again",
        ),
        (
            Err(ProbeError::Upgrade(Some(410))),
            nothing(),
            Status::Warn,
            "HTTP 410. This OpenFrame address is no longer in use. Check the server URL.",
        ),
    ];
    for (connected, seen, status, part) in cases {
        let case = format!("{connected:?} {seen:?}");
        let finding = nats_finding("acme.test", connected, &seen);
        assert_eq!(
            (finding.code, finding.status),
            (Code::Nats, status),
            "{case}"
        );
        let advice = finding.advice.unwrap_or_default();
        assert!(advice.contains(part), "{case}: {advice}");
        assert!(!advice.contains('\n'), "{case}: {advice}");
    }
}
