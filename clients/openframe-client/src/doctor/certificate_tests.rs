use super::*;
use crate::test_support::SERVER_CERTIFICATE;

fn der(tag: u8, parts: &[&[u8]]) -> Vec<u8> {
    let content = parts.concat();
    let length = u8::try_from(content.len()).expect("a short form length");
    assert!(length < 128);
    [&[tag, length], &content[..]].concat()
}

/// The start of a certificate whose issuer has these attributes.
fn certificate(version: &[u8], attributes: &[(&[u8], &[u8])]) -> Vec<u8> {
    let sets: Vec<_> = attributes
        .iter()
        .map(|(oid, name)| {
            let attribute = der(0x30, &[&der(0x06, &[oid]), &der(0x0c, &[name])]);
            der(0x31, &[&attribute])
        })
        .collect();
    let serial = der(0x02, &[&[1]]);
    let algorithm = der(0x30, &[]);
    let issuer = der(0x30, &[&sets.concat()]);
    der(
        0x30,
        &[&der(0x30, &[version, &serial, &algorithm, &issuer])],
    )
}

#[test]
fn the_issuer_is_its_common_name_and_organization() {
    const COUNTRY: &[u8] = &[0x55, 4, 6];
    const V3: &[u8] = &[0xa0, 3, 2, 1, 2];
    let long = "x".repeat(80);
    let cases = [
        (
            "both, in the order of the text",
            certificate(V3, &[(ORGANIZATION, b"Acme"), (COMMON_NAME, b"Proxy CA")]),
            Some("Proxy CA, Acme"),
        ),
        (
            "a version 1 certificate has no version field",
            certificate(b"", &[(COUNTRY, b"US"), (ORGANIZATION, b"Acme")]),
            Some("Acme"),
        ),
        (
            "neither",
            certificate(V3, &[(COUNTRY, b"US"), (COMMON_NAME, b"\n")]),
            None,
        ),
        (
            "control characters, line breaks and a mark that reverses the text",
            certificate(V3, &[(COMMON_NAME, b"\x1b[2JEvil\r\n  \xe2\x80\xae[x] CA")]),
            Some("[2JEvil  [x] CA"),
        ),
        (
            "a long name",
            certificate(V3, &[(COMMON_NAME, long.as_bytes())]),
            Some(&long[..MAX_NAME_CHARS]),
        ),
        ("no certificate", b"<html>".to_vec(), None),
    ];
    for (name, certificate, expected) in cases {
        assert_eq!(issuer(&certificate).as_deref(), expected, "{name}");
    }
}

#[test]
fn a_real_certificate_is_read_and_a_cut_one_is_not() {
    let certificate = &rustls_pemfile::certs(&mut SERVER_CERTIFICATE.as_bytes()).unwrap()[0];
    let expected = Some("Test Inspection CA, OpenFrame Test");
    assert_eq!(issuer(certificate).as_deref(), expected);
    for length in 0..certificate.len() {
        assert_eq!(issuer(&certificate[..length]), None, "{length} bytes");
    }
}
