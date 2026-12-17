use tempfile::TempDir;

use super::*;
use crate::test_support::{connection_manager, directories, registered_agent};

#[tokio::test]
async fn before_the_first_connection_the_server_max_payload_is_unknown() {
    let dir = TempDir::new().unwrap();
    let dm = directories(&dir);
    let config = registered_agent(&dm).await;
    let url = "nats://127.0.0.1:9".to_string();
    let manager = connection_manager(url.clone(), &dm, &config);
    let client = async_nats::ConnectOptions::new()
        .retry_on_initial_connect()
        .connect(url)
        .await
        .unwrap();
    manager.use_client_for_tests(client);

    assert_eq!(NatsMessagePublisher::new(manager).max_payload().await, None);
}

#[tokio::test]
async fn acked_publishes_keep_the_jetstream_default_ack_timeout() {
    let dir = TempDir::new().unwrap();
    let dm = directories(&dir);
    let config = registered_agent(&dm).await;
    let manager = connection_manager("nats://127.0.0.1:9".into(), &dm, &config);
    assert_eq!(NatsMessagePublisher::new(manager).ack_timeout, None);
}
