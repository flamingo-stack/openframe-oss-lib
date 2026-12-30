use super::*;
use tempfile::tempdir;

fn store() -> (ResultStore, tempfile::TempDir) {
    let dir = tempdir().unwrap();
    let path = dir.path().join("outbox.redb");
    (ResultStore::open_or_degrade(path), dir)
}

fn record(execution_id: &str, script_id: &str) -> (String, JournalRecord) {
    let key = entry_key(execution_id, Some(script_id));
    (
        key,
        JournalRecord {
            subject: "machine.m.script-execution.result".to_string(),
            execution_id: execution_id.to_string(),
            schedule_id: Some("sch".to_string()),
            machine_id: "m".to_string(),
            script_id: Some(script_id.to_string()),
            started: false,
            created_at_secs: now_secs(),
        },
    )
}

fn result(execution_id: &str, script_id: &str) -> RmmResult {
    RmmResult {
        execution_id: execution_id.to_string(),
        machine_id: "m".to_string(),
        stdout: "ok".to_string(),
        stderr: String::new(),
        exit_code: 0,
        execution_time_ms: 1,
        timed_out: false,
        cancelled: false,
        error: None,
        failure_reason: None,
        script_id: Some(script_id.to_string()),
        schedule_id: Some("sch".to_string()),
    }
}

#[tokio::test]
async fn invariant_journal_xor_outbox() {
    let (s, _d) = store();
    let (key, rec) = record("ex", "a");
    assert!(s
        .journal_batch("ex".to_string(), vec![(key.clone(), rec)])
        .await
        .unwrap());

    assert!(s.has_batch("ex").await.unwrap());
    assert!(s.pending_keys().await.unwrap().is_empty());

    let bytes = ResultStore::encode_result(&result("ex", "a"), payload_limit(None));
    s.complete(key.clone(), "subj".to_string(), bytes)
        .await
        .unwrap();

    assert!(!s.has_batch("ex").await.unwrap());
    let pending = s.pending_keys().await.unwrap();
    assert_eq!(pending, vec![(key, "subj".to_string())]);
}

#[tokio::test]
async fn journal_batch_rejects_duplicate_execution() {
    let (s, _d) = store();
    let (k1, r1) = record("ex", "a");
    assert!(s
        .journal_batch("ex".to_string(), vec![(k1, r1)])
        .await
        .unwrap());

    let (k2, r2) = record("ex", "b");
    assert!(
        !s.journal_batch("ex".to_string(), vec![(k2, r2)])
            .await
            .unwrap(),
        "a second batch with the same execution_id must be rejected"
    );
    assert!(s.has_batch("ex").await.unwrap());
}

#[tokio::test]
async fn write_ahead_survives_reopen() {
    let dir = tempdir().unwrap();
    let path = dir.path().join("outbox.redb");
    let key = entry_key("ex", Some("a"));
    {
        let s = ResultStore::open_or_degrade(path.clone());
        let bytes = ResultStore::encode_result(&result("ex", "a"), payload_limit(None));
        s.complete(key.clone(), "subj".to_string(), bytes)
            .await
            .unwrap();
    }
    let s = ResultStore::open_or_degrade(path);
    assert_eq!(s.pending_keys().await.unwrap().len(), 1);
    assert!(s.load_payload(key).await.unwrap().is_some());
}

#[tokio::test]
async fn recover_distinguishes_started_flag() {
    let (s, _d) = store();
    let (k1, r1) = record("ex", "a");
    let (k2, mut r2) = record("ex", "b");
    r2.started = true;
    s.journal_batch("ex".to_string(), vec![(k1, r1), (k2, r2)])
        .await
        .unwrap();

    let recovered = s
        .recover(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
        .await
        .unwrap();
    assert_eq!(recovered, 2);
    assert!(!s.has_batch("ex").await.unwrap());

    let mut errors: Vec<String> = Vec::new();
    for (key, _) in s.pending_keys().await.unwrap() {
        let bytes = s.load_payload(key).await.unwrap().unwrap();
        let r: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(r["exit_code"], 85);
        assert_eq!(r["failure_reason"], "INTERRUPTED");
        errors.push(r["error"].as_str().unwrap().to_string());
    }
    errors.sort();
    assert_eq!(
        errors,
        vec![ERROR_INTERRUPTED.to_string(), ERROR_NOT_STARTED.to_string()]
    );
}

#[tokio::test]
async fn recover_is_idempotent() {
    let (s, _d) = store();
    let (k, r) = record("ex", "a");
    s.journal_batch("ex".to_string(), vec![(k, r)])
        .await
        .unwrap();
    assert_eq!(
        s.recover(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
            .await
            .unwrap(),
        1
    );
    assert_eq!(
        s.recover(&FeatureFlags::only(&[Feature::ScriptFailureReason]))
            .await
            .unwrap(),
        0
    );
    assert_eq!(s.pending_keys().await.unwrap().len(), 1);
}

#[tokio::test]
async fn same_batch_two_scripts_coexist() {
    let (s, _d) = store();
    let a = ResultStore::encode_result(&result("ex", "a"), payload_limit(None));
    let b = ResultStore::encode_result(&result("ex", "b"), payload_limit(None));
    s.complete(entry_key("ex", Some("a")), "subj".to_string(), a)
        .await
        .unwrap();
    s.complete(entry_key("ex", Some("b")), "subj".to_string(), b)
        .await
        .unwrap();
    assert_eq!(s.pending_keys().await.unwrap().len(), 2);
}

#[tokio::test]
async fn enqueue_persists_without_a_journal_row() {
    let (s, _d) = store();
    // enqueue does NOT create a journal entry (unlike complete).
    s.enqueue("ack:ex".to_string(), "subj".to_string(), b"hi".to_vec())
        .await
        .unwrap();
    assert!(
        !s.has_batch("ex").await.unwrap(),
        "enqueue must not journal"
    );
    let pending = s.pending_keys().await.unwrap();
    assert_eq!(pending, vec![("ack:ex".to_string(), "subj".to_string())]);
    assert_eq!(
        s.load_payload("ack:ex".to_string()).await.unwrap().unwrap(),
        b"hi"
    );
}

#[tokio::test]
async fn ack_and_result_entries_coexist_under_distinct_keys() {
    let (s, _d) = store();
    s.enqueue(
        "ack:ex".to_string(),
        "ack-subj".to_string(),
        b"ack".to_vec(),
    )
    .await
    .unwrap();
    let r = ResultStore::encode_result(&result("ex", "a"), payload_limit(None));
    s.enqueue(entry_key("ex", Some("a")), "result-subj".to_string(), r)
        .await
        .unwrap();
    assert_eq!(s.pending_keys().await.unwrap().len(), 2);
}

#[tokio::test]
async fn oversize_result_is_truncated_under_limit() {
    let limit = payload_limit(None);
    let mut r = result("ex", "a");
    r.stdout = "x".repeat(limit + 1024);
    r.stderr = "diagnostic".to_string();
    r.timed_out = true;
    r.failure_reason = Some(FailureReason::AgentTimedOut);
    let bytes = ResultStore::encode_result(&r, limit);
    assert!(bytes.len() <= limit);
    let decoded: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(decoded["error"], TRUNCATION_MARKER);
    assert_eq!(decoded["failure_reason"], "AGENT_TIMED_OUT");
    assert_eq!(
        decoded["stderr"], "diagnostic",
        "stderr preferred over stdout"
    );
}

#[tokio::test]
async fn prune_keeps_newest_drops_oldest() {
    let (s, _d) = store();
    for i in 0..5 {
        let mut r = record("ex", &format!("s{}", i));
        r.1.created_at_secs = i as u64;
        let bytes =
            ResultStore::encode_result(&result("ex", &format!("s{}", i)), payload_limit(None));
        s.complete(r.0, "subj".to_string(), bytes).await.unwrap();
    }
    let dropped = s.prune_oldest(2).await.unwrap();
    assert_eq!(dropped, 3);
    assert_eq!(s.len().await.unwrap(), 2);
}

#[test]
fn a_result_over_the_gateway_frame_limit_goes_out_truncated_under_it() {
    let mut big = result("ex", "a");
    big.stdout = "x".repeat(1_200_000);
    for advertised in [None, Some(5 * 1024 * 1024)] {
        let bytes = ResultStore::encode_result(&big, payload_limit(advertised));
        assert!(bytes.len() < 1_048_576, "{advertised:?}: {}", bytes.len());
        let sent: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(sent["error"], TRUNCATION_MARKER);
        assert!(!sent["stdout"].as_str().unwrap().is_empty());
    }
}

#[test]
fn payload_limit_is_the_smaller_of_server_and_gateway_frame_minus_headroom() {
    use crate::config::update_config::NATS_PAYLOAD_HEADROOM_BYTES;

    let frame = 1_048_576 - NATS_PAYLOAD_HEADROOM_BYTES;
    assert_eq!(payload_limit(None), frame);
    assert_eq!(payload_limit(Some(5 * 1024 * 1024)), frame);
    assert_eq!(
        payload_limit(Some(512 * 1024)),
        512 * 1024 - NATS_PAYLOAD_HEADROOM_BYTES
    );
    assert_eq!(payload_limit(Some(1024)), 0);
}

#[tokio::test]
async fn with_the_flag_off_a_recovered_result_carries_no_failure_reason() {
    let (s, _d) = store();
    let (k, r) = record("ex", "a");
    s.journal_batch("ex".to_string(), vec![(k, r)])
        .await
        .unwrap();

    assert_eq!(s.recover(&FeatureFlags::default()).await.unwrap(), 1);

    let (key, _) = s.pending_keys().await.unwrap().remove(0);
    let bytes = s.load_payload(key).await.unwrap().unwrap();
    let r: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
    assert!(r.get("failure_reason").is_none(), "{r}");
    assert_eq!(r["exit_code"], 85);
    assert_eq!(r["error"], ERROR_NOT_STARTED);
}

#[tokio::test]
async fn a_delivery_does_not_remove_a_newer_payload_queued_under_its_key() {
    let (s, _d) = store();
    let key = "installed-agent:openframe-chat".to_string();
    s.enqueue(key.clone(), "subj".into(), b"1.7.99".to_vec())
        .await
        .unwrap();
    s.enqueue(key.clone(), "subj".into(), b"1.7.118".to_vec())
        .await
        .unwrap();

    s.remove_delivered(key.clone(), b"1.7.99".to_vec())
        .await
        .unwrap();
    assert_eq!(
        s.load_payload(key.clone()).await.unwrap(),
        Some(b"1.7.118".to_vec())
    );

    s.remove_delivered(key.clone(), b"1.7.118".to_vec())
        .await
        .unwrap();
    assert_eq!(s.load_payload(key).await.unwrap(), None);
    assert_eq!(s.len().await.unwrap(), 0);
}

#[tokio::test]
async fn recover_drops_an_unreadable_entry_and_still_reports_the_others() {
    let (s, _d) = store();
    let (k, r) = record("good", "a");
    s.journal_batch("good".to_string(), vec![(k, r)])
        .await
        .unwrap();
    s.with_db(|db| {
        let txn = db.begin_write()?;
        txn.open_table(JOURNAL)?
            .insert("bad:a", b"not a record".as_slice())?;
        txn.commit()?;
        Ok(())
    })
    .await
    .unwrap();

    assert_eq!(s.recover(&FeatureFlags::default()).await.unwrap(), 1);

    assert!(!s.has_batch("bad").await.unwrap());
    assert!(!s.has_batch("good").await.unwrap());
    let pending = s.pending_keys().await.unwrap();
    assert_eq!(pending.len(), 1);
    assert_eq!(pending[0].0, entry_key("good", Some("a")));
}

#[cfg(unix)]
#[test]
fn a_new_store_file_is_owner_only() {
    use std::os::unix::fs::PermissionsExt;
    let (store, dir) = store();

    assert!(store.db.is_some());
    let mode = std::fs::metadata(dir.path().join("outbox.redb"))
        .unwrap()
        .permissions()
        .mode();
    assert_eq!(mode & 0o777, 0o600);
}
