use super::*;

#[tokio::test(start_paused = true)]
async fn the_same_time_zone_is_sent_again_before_the_backend_drops_it() {
    let sent = ("Europe/Kyiv".to_string(), Instant::now());

    assert!(due(None, "Europe/Kyiv"), "the first one");
    assert!(due(Some(&sent), "Europe/Berlin"), "a new one");
    assert!(!due(Some(&sent), "Europe/Kyiv"), "the same one, just sent");

    tokio::time::advance(TIMEZONE_RESEND_INTERVAL).await;
    assert!(
        due(Some(&sent), "Europe/Kyiv"),
        "the same one, before an hour passes"
    );
}
