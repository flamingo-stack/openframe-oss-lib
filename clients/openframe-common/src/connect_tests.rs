use std::time::Duration;

use super::*;

#[test]
fn connect_url_maps_the_server_scheme_to_websockets_and_carries_no_query() {
    assert_eq!(
        build_connect_url("http://localhost:8100"),
        "ws://localhost:8100/ws/nats-api"
    );
    assert_eq!(
        build_connect_url("https://acme.openframe.ai/"),
        "wss://acme.openframe.ai/ws/nats-api"
    );
    assert_eq!(
        build_connect_url("acme.openframe.ai"),
        "wss://acme.openframe.ai/ws/nats-api"
    );
}

#[test]
fn auth_headers_carry_the_token_as_a_sensitive_bearer_value() {
    let headers = auth_headers("eyJhbGciOiJIUzI1NiJ9.payload.signature");

    assert_eq!(headers.len(), 1);
    let value = &headers[AUTHORIZATION];
    assert_eq!(value, "Bearer eyJhbGciOiJIUzI1NiJ9.payload.signature");
    assert!(value.is_sensitive());
}

#[test]
fn auth_headers_are_empty_for_a_token_that_cannot_be_sent() {
    assert!(auth_headers("").is_empty());
    assert!(auth_headers("abc\ndef").is_empty());
}

#[test]
fn mask_token_hides_short_tokens_and_keeps_four_characters_at_each_end() {
    assert_eq!(mask_token(""), "****");
    assert_eq!(mask_token("12345678"), "****");
    assert_eq!(mask_token("eyJhbGciOiJIUzI1NiJ9"), "eyJh...NiJ9 (len 20)");
    assert_eq!(mask_token("ąęółśżźćńą"), "ąęół...źćńą (len 10)");
}

#[test]
fn backoff_doubles_up_to_its_cap() {
    assert_eq!(backoff_ms(0), 1_000);
    assert_eq!(backoff_ms(1), 2_000);
    assert_eq!(backoff_ms(4), 16_000);
    assert_eq!(backoff_ms(5), 30_000);
    assert_eq!(backoff_ms(u32::MAX), 30_000);
}

#[test]
fn reconnect_delay_retries_fast_then_backs_off_with_jitter() {
    for _ in 0..200 {
        for attempt in 1..=3 {
            let delay = reconnect_delay(attempt);
            assert!(delay >= Duration::from_millis(100) && delay <= Duration::from_millis(200));
        }
        let delay = reconnect_delay(4);
        assert!(delay >= Duration::from_millis(500) && delay <= Duration::from_millis(1_000));
        for attempt in [10, 1_000, usize::MAX] {
            let delay = reconnect_delay(attempt);
            assert!(
                delay >= Duration::from_millis(15_000) && delay <= Duration::from_millis(30_000)
            );
        }
    }
}
