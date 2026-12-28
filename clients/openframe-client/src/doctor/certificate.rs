use der::asn1::AnyRef;
use der::{Decode, SliceReader, Tagged};

const COMMON_NAME: &[u8] = &[0x55, 4, 3];
const ORGANIZATION: &[u8] = &[0x55, 4, 10];
const MAX_NAME_CHARS: usize = 64;

/// Common name and organization of who issued this DER certificate, which nobody has verified.
pub(super) fn issuer(certificate: &[u8]) -> Option<String> {
    let certificate = *children(certificate).first()?;
    let signed_part = *children(certificate.value()).first()?;
    // An optional version, the serial number and the signature algorithm come first.
    let issuer = *children(signed_part.value())
        .iter()
        .skip_while(|field| field.tag().is_context_specific())
        .nth(2)?;
    let attributes: Vec<_> = children(issuer.value())
        .iter()
        .flat_map(|set| children(set.value()))
        .collect();
    let names: Vec<_> = [COMMON_NAME, ORGANIZATION]
        .into_iter()
        .filter_map(|wanted| {
            attributes
                .iter()
                .find_map(|attribute| match children(attribute.value())[..] {
                    [oid, name] if oid.value() == wanted => printable(name.value()),
                    _ => None,
                })
        })
        .collect();
    (!names.is_empty()).then(|| names.join(", "))
}

/// The DER values one after another in `bytes`, up to the first that is malformed.
fn children(bytes: &[u8]) -> Vec<AnyRef<'_>> {
    let Ok(mut reader) = SliceReader::new(bytes) else {
        return Vec::new();
    };
    std::iter::from_fn(|| AnyRef::decode(&mut reader).ok()).collect()
}

/// The text comes from an unknown server: no control characters for the terminal or the log.
fn printable(name: &[u8]) -> Option<String> {
    let name: String = String::from_utf8_lossy(name)
        .chars()
        .filter(|c| c.is_alphanumeric() || c.is_ascii_punctuation() || *c == ' ')
        .take(MAX_NAME_CHARS)
        .collect();
    Some(name.trim().to_string()).filter(|name| !name.is_empty())
}

#[cfg(test)]
#[path = "certificate_tests.rs"]
mod tests;
