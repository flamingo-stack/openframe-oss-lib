use super::*;
use async_nats::rustls;

#[tokio::test(start_paused = true)]
async fn a_dns_server_that_never_answers_is_not_waited_for() {
    let lookup = std::future::pending::<io::Result<std::iter::Empty<_>>>();
    let checked = timeout(2 * DNS_TIMEOUT, check_dns_resolve("acme.test", lookup)).await;
    let (finding, addresses) = checked.expect("its own limit");
    assert_eq!((finding.code, finding.status), (Code::Dns, Status::Fail));
    assert!(addresses.is_empty());
}

#[test]
fn each_nats_problem_gets_its_own_advice_on_one_line() {
    let handshake = rustls::Error::AlertReceived(rustls::AlertDescription::HandshakeFailure);
    let cases = [
        (Ok(()), Status::Pass, ""),
        (Err(ProbeError::Timeout), Status::Fail, "did not answer"),
        (
            Err(ProbeError::Unreachable("refused".into())),
            Status::Fail,
            "cannot connect to acme.test (refused)",
        ),
        (
            Err(ProbeError::Certificate(CertificateError::UnknownIssuer)),
            Status::Fail,
            "does not trust the certificate",
        ),
        (
            Err(ProbeError::Certificate(CertificateError::NotValidForName)),
            Status::Fail,
            "Check the DNS settings",
        ),
        (
            Err(ProbeError::Certificate(CertificateError::Expired)),
            Status::Fail,
            "has expired. Check the date and time",
        ),
        (
            Err(ProbeError::Certificate(CertificateError::NotValidYet)),
            Status::Fail,
            "is not valid yet. Check the date and time",
        ),
        (
            Err(ProbeError::Tls(handshake)),
            Status::Fail,
            "needs TLS 1.3",
        ),
        (
            Err(ProbeError::RootCertificates("one\ntwo".into())),
            Status::Fail,
            "cannot be read (one two)",
        ),
        (
            Err(ProbeError::Upgrade(None)),
            Status::Fail,
            "cut during the WebSocket upgrade",
        ),
        (
            Err(ProbeError::Upgrade(Some(503))),
            Status::Warn,
            "HTTP 503. This can be temporary",
        ),
    ];
    for (connected, status, part) in cases {
        let case = format!("{connected:?}");
        let finding = nats_finding("acme.test", connected);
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
