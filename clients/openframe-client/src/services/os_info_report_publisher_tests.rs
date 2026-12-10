use tempfile::TempDir;

use super::*;
use crate::platform::os_version;
use crate::services::nats_message_publisher::NatsMessagePublisher;
use crate::test_support::{
    connection_manager, directories, registered_agent, status_outbox, until_outbox_drained,
    NatsServer,
};

/// A core publish into a subject no stream captures yet is gone; the outbox keeps the report until the stream acks it.
#[tokio::test]
async fn a_report_sent_before_the_stream_exists_is_stored_once_it_does() {
    let Some(server) = NatsServer::start() else {
        return;
    };
    let dir = TempDir::new().unwrap();
    let dm = directories(&dir);
    let config = registered_agent(&dm).await;
    let manager = connection_manager(server.url(), &dm, &config);
    let client = async_nats::connect(server.url()).await.unwrap();
    manager.use_client_for_tests(client.clone());
    let (outbox, store, flush) = status_outbox(NatsMessagePublisher::new(manager), &dm);

    OsInfoReportPublisher::new(outbox, config).publish().await;
    let stream = async_nats::jetstream::new(client)
        .create_stream(async_nats::jetstream::stream::Config {
            name: "MACHINE_OS_INFO".into(),
            subjects: vec!["machine.*.os-info".into()],
            ..Default::default()
        })
        .await
        .unwrap();
    flush.notify_one();
    until_outbox_drained(&store).await;

    let report = stream
        .get_last_raw_message_by_subject("machine.machine.os-info")
        .await
        .expect("the report is stored in MACHINE_OS_INFO");
    let body: serde_json::Value = serde_json::from_slice(&report.payload).unwrap();
    let os = os_version::current();
    let version = os.version.as_ref().expect("the running OS has a version");
    assert_eq!(body["osVersion"], version.to_string());
    assert_eq!(body["osBuild"], os.build.as_str());
}
