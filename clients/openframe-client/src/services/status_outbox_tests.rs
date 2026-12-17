use super::*;

#[test]
fn outbox_keys_sort_in_the_order_events_happened() {
    let keys = [
        outbox_key(
            "package-update-status",
            999_999_999,
            "ffffffff-0000-4000-8000-000000000000",
        ),
        outbox_key(
            "package-update-status",
            1_000_000_000,
            "00000000-0000-4000-8000-000000000000",
        ),
        outbox_key(
            "package-update-status",
            1_761_600_000_000_000_001,
            "88888888-0000-4000-8000-000000000000",
        ),
    ];

    let mut sorted = keys.clone();
    sorted.sort();
    assert_eq!(sorted, keys);
}

#[test]
fn an_update_status_keeps_the_key_older_agents_wrote() {
    assert_eq!(
        outbox_key("package-update-status", 42, "e-1"),
        "package-update-status:00000000000000000042:e-1"
    );
}

#[tokio::test]
async fn an_event_that_is_neither_kept_nor_sent_is_refused() {
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    let config = crate::test_support::registered_agent(&directories).await;
    let manager =
        crate::test_support::connection_manager("nats://127.0.0.1:9".into(), &directories, &config);
    let outbox = |store| {
        StatusOutbox::new(
            NatsMessagePublisher::new(manager.clone()),
            Arc::new(store),
            Arc::new(Notify::new()),
        )
    };

    let kept = outbox(ResultStore::open_or_degrade(dir.path().join("kept.redb")))
        .publish("k", "s".into(), "e-1", Vec::new())
        .await;
    let refused = outbox(ResultStore::open_or_degrade(
        dir.path().join("missing").join("x.redb"),
    ))
    .publish("k", "s".into(), "e-1", Vec::new())
    .await;

    assert!(kept);
    assert!(!refused);
}
