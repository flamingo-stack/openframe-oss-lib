# Object Store Core

The Object Store Core module provides the Rust client-side object-storage abstraction for NATS JetStream. It stores large objects as ordered data chunks, maintains a rolled-up metadata record for each object, and exposes asynchronous APIs for upload, download, discovery, mutation, linking, deletion, and change watching.

The implementation is supplied by the `async_nats` artifact from the [NATS Rust Client source file](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/object_store/mod.rs). OpenFrame clients consume this library through the repository's NATS integration. The module is therefore an adapter over JetStream streams and ordered consumers rather than a standalone storage server.

## Purpose And Scope

Object Store Core turns a JetStream stream into a bucket-oriented blob store. It separates object metadata from object contents:

- **Metadata records** identify the object, its bucket, size, chunk count, digest, timestamps, user metadata, headers, deletion state, and optional link target.
- **Chunk records** contain the object payload, split according to a configurable chunk size.
- **JetStream consumers** provide ordered reads, listings, and watches.
- **Stream operations** provide retention, persistence, replication, purging, and sealing behavior through the bucket configuration.

The module does not define a separate filesystem or database. Durability, storage backend selection, replication, compression, and placement are delegated to JetStream configuration.

## Architectural Overview

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> Store["ObjectStore"]
    Store --> Metadata["Metadata Subjects"]
    Store --> Chunks["Chunk Subjects"]
    Store --> Consumers["Ordered Consumers"]
    Metadata --> Stream["JetStream Object Stream"]
    Chunks --> Stream
    Consumers --> Stream
    Stream --> Backend["File Or Memory Storage"]
```

`ObjectStore` owns a JetStream stream handle and a bucket name. Every high-level operation is implemented using the context, stream, publishing, purge, and ordered-consumer facilities supplied by the surrounding JetStream modules.

## Data Model

### Bucket Configuration

`Config` describes the bucket and its underlying stream characteristics:

| Field | Meaning |
| --- | --- |
| `bucket` | Bucket name. |
| `description` | Optional human-readable purpose. |
| `max_age` | Maximum age of stored values. |
| `max_bytes` | Total byte limit for the bucket. |
| `storage` | File-backed or memory-backed storage. |
| `num_replicas` | Number of cluster replicas, up to the server-supported limit. |
| `compression` | Whether stream compression is enabled. |
| `placement` | Optional cluster and tag placement policy. |

Bucket creation and retrieval are performed by the JetStream context. Object Store Core consumes the resulting `ObjectStore`; it does not itself establish a NATS connection.

### Object Metadata

`ObjectInfo` is the persisted description of an object. Its important fields are:

- `name`: logical object name.
- `description`: optional descriptive text.
- `metadata`: application-defined key-value metadata.
- `headers`: optional NATS headers associated with the object.
- `options`: chunking and link information.
- `bucket`: owning bucket name.
- `nuid`: unique identifier for the stored object version and its chunk subject.
- `size`: total payload size in bytes.
- `chunks`: number of payload chunks.
- `modified`: last modification time.
- `digest`: URL-safe SHA-256 digest encoded as `SHA-256=...`.
- `deleted`: tombstone state used by metadata and watchers.

`ObjectMetadata` is the input model for `put`. It supports a name, description, optional chunk size, application metadata, and headers. `UpdateMetadata` is the corresponding input for metadata changes. `ObjectOptions` optionally records the maximum chunk size and an `ObjectLink`.

### Subject Layout

The implementation uses encoded object names and internal subjects with the following shape:

```text
$O.<bucket>.M.<encoded-object-name>   object metadata
$O.<bucket>.C.<object-nuid>            object payload chunks
```

Metadata is published with a NATS rollup header for the `sub` subject. This makes the latest metadata value addressable while preserving the stream as the source of listing and watch events. Object names are URL-safe base64 encoded before being placed in subjects.

## Core Components

### ObjectStore

`ObjectStore` is the primary bucket handle. It contains the bucket name and the underlying JetStream stream. Its public operations are:

| Operation | Description |
| --- | --- |
| `get` | Resolves metadata and returns an asynchronous object reader. |
| `put` | Reads an `AsyncRead`, publishes chunks, computes a digest, and publishes metadata. |
| `info` | Retrieves and decodes the latest metadata record. |
| `delete` | Publishes a deleted metadata state and purges the object's chunks. |
| `list` | Streams all current, non-deleted object metadata. |
| `watch` | Streams newly published metadata changes. |
| `watch_with_history` | Streams the latest value per metadata subject and subsequent changes. |
| `update_metadata` | Changes an object's name or description and republishes metadata. |
| `add_link` | Creates an object pointing to an existing object. |
| `add_bucket_link` | Creates an object pointing to another bucket. |
| `seal` | Marks the underlying stream sealed, preventing further changes. |

### Object

`Object` implements Tokio's `AsyncRead`. It lazily creates an ordered consumer for the object's chunk subject when the caller first reads. The reader buffers data when the caller's `ReadBuf` is smaller than a received chunk, and it tracks the SHA-256 digest while streaming.

When the final chunk is consumed, the calculated digest is compared with `ObjectInfo.digest`. A mismatch produces an invalid-data I/O error. This validates the complete object without requiring the entire payload to be held in memory.

### List And Watch

`List` and `Watch` both implement `Stream<Item = Result<ObjectInfo, ...>>`, but have different delivery semantics:

- `List` creates an ordered consumer with an `All` delivery policy. It stops when the consumer reports no pending messages and skips deleted metadata records.
- `Watch` uses a `New` delivery policy and reports future changes.
- `watch_with_history` uses `LastPerSubject`, so callers first receive the latest metadata for each object and then receive subsequent changes.

Both streams deserialize metadata payloads into `ObjectInfo` and surface consumer or deserialization failures through their respective error types.

## Upload Flow

The `put` operation is a two-phase publish sequence. It first writes chunk payloads and then publishes the authoritative metadata record.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Store as "ObjectStore"
    participant Reader as "AsyncRead"
    participant JS as "JetStream"
    App->>Store: put(metadata, reader)
    Store->>Store: Create object NUID and chunk subject
    loop Until reader is exhausted
        Store->>Reader: read_buf(chunk buffer)
        Reader-->>Store: payload bytes
        Store->>JS: Publish chunk
        JS-->>Store: Publish acknowledgement
    end
    Store->>Store: Compute SHA-256 and build ObjectInfo
    Store->>JS: Publish rolled-up metadata
    JS-->>Store: Publish acknowledgement
    Store->>JS: Purge previous object chunks when replacing
    Store-->>App: Return ObjectInfo
```

The default chunk size is 128 KiB. A caller can override it through `ObjectMetadata.chunk_size`. Each chunk is acknowledged before the next phase completes. If an existing object has the same name, its old chunk subject is purged after the replacement metadata is published.

Errors distinguish failures while reading input, publishing chunks, publishing metadata, purging old chunks, invalid names, timeouts, and other failures. A metadata publish failure is not silently converted into a successful upload.

## Download Flow

`get` first calls `info`. Deleted objects are rejected as not found. If the metadata identifies a link, the method follows the link; a same-bucket link is resolved recursively, while a cross-bucket link is resolved through the JetStream context.

For a concrete object, `get` constructs an `Object` reader. The reader creates an ordered consumer filtered to the object's NUID-specific chunk subject and returns chunks in stream order.

```mermaid
flowchart TD
    Start["get object name"] --> Metadata["Read latest metadata"]
    Metadata --> Deleted{"Deleted?"}
    Deleted -->|"Yes"| NotFound["Return not found"]
    Deleted -->|"No"| Link{"Link target present?"}
    Link -->|"Same bucket"| Resolve["Resolve linked object"]
    Link -->|"Other bucket"| OtherBucket["Load target bucket and resolve"]
    Link -->|"No"| Reader["Create lazy Object reader"]
    Resolve --> Reader
    OtherBucket --> Reader
    Reader --> Chunks["Consume ordered chunks"]
    Chunks --> Digest["Verify SHA-256 digest"]
    Digest --> Result["Return bytes or I/O error"]
```

A link with no object name represents a bucket link. Attempting to read that link returns `GetErrorKind::BucketLink`, because it identifies a bucket rather than a concrete object.

## Metadata And Lifecycle Operations

### Reading Information

`info` encodes the requested name, validates it, retrieves the latest metadata subject, and deserializes the JSON payload. When direct stream access is enabled, it uses a direct last-value lookup; otherwise it uses the regular last-message lookup. It reports invalid names, missing objects, timeouts, and underlying failures through `InfoError`.

### Updating Metadata

`update_metadata` can change the name and description of an object. When renaming, it:

1. Validates the new name.
2. Checks that the destination name is unused.
3. Purges the old metadata subject.
4. Publishes the updated object information under the new subject.

A name collision returns `NameAlreadyInUse`. The method preserves the object's payload NUID, size, chunk count, digest, and other existing information while changing the requested metadata fields.

### Deleting Objects

`delete` reads the current metadata, changes its size and chunk count to zero, marks it deleted, and publishes a rolled-up tombstone. It then purges the object's chunk subject. Listing skips this tombstone, while watchers can observe it as a change event.

### Sealing A Bucket

`seal` retrieves the stream configuration, sets its sealed flag, and updates the stream. Sealing is irreversible at the stream level for normal object mutations: subsequent uploads, metadata changes, deletions, and links cannot be used to modify the sealed bucket. Failures are categorized as stream-info, update, timeout, or other errors.

## Linking Model

Object links contain no payload chunks. They are metadata records whose `ObjectOptions.link` identifies either:

- A named object in the same or another bucket, created by `add_link`.
- A bucket without a concrete object name, created by `add_bucket_link`.

`add_link` validates that the source exists, is not deleted, is not itself a link, and that the destination name is not already occupied. This prevents link chains and keeps resolution bounded. `add_bucket_link` creates a bucket-level reference and does not require a source object.

## Validation And Integrity

The module validates names before using them in subjects. Bucket names accept alphanumeric characters, underscores, and hyphens. Object names accept the documented subject-safe character set and reject empty names or names beginning or ending with a period. Names are encoded before being embedded in internal subjects.

Integrity is enforced in two places:

- JetStream publish acknowledgements confirm that chunks and metadata were accepted.
- The reader computes SHA-256 as chunks arrive and compares it with the digest persisted in metadata.

The digest check detects incomplete, reordered, or corrupted object data from the perspective of the client reader. Consumer termination before all chunks arrive is also reported as an I/O failure.

## Error Surface

The public operation-specific errors expose stable categories that callers can use for retry and reporting decisions:

| Error type | Representative categories |
| --- | --- |
| `InfoError` | Invalid name, not found, timeout, other. |
| `GetError` | Not found, consumer creation, bucket link, timeout, other. |
| `PutError` | Input read, chunk publish, metadata publish, old-chunk purge, invalid name, timeout. |
| `DeleteError` | Metadata, chunk purge, not found, invalid name, timeout, other. |
| `UpdateMetadataError` | Invalid name, name collision, metadata publish, purge, not found, timeout. |
| `AddLinkError` | Empty name, missing source, deleted source, link-to-link, existing object, publish failure. |
| `WatchError` and `ListError` | Consumer creation, timeout, and other setup failures. |
| `WatcherError` and `ListerError` | Consumer, deserialization, and stream processing failures. |
| `SealError` | Stream info, stream update, timeout, and other failures. |

Underlying errors are retained where possible, allowing callers to inspect the original JetStream, consumer, publish, purge, or I/O failure.

## Operational Considerations

- Use a stable bucket name and configure storage, limits, replication, compression, and placement through the bucket `Config`.
- Select a chunk size appropriate for object size and network behavior. The default is 128 KiB.
- Treat `put` as a streaming operation: the source only needs to implement Tokio `AsyncRead` and does not need to fit in memory.
- Consume returned `Object` values as asynchronous readers and continue reading until completion so digest verification runs.
- Use `watch_with_history` when a consumer needs an initial snapshot followed by updates; use `watch` for changes created after subscription.
- Account for tombstones when observing metadata changes. `list` filters deleted entries, but watchers can receive deletion records.
- Do not use bucket links as readable objects. Resolve a concrete object link before attempting to read payload data.
- Seal a bucket only after all writes and metadata changes are complete.

## Example Usage

The following example shows the main upload, download, listing, and watch APIs. It uses only public Object Store Core interfaces; bucket creation or retrieval is delegated to the JetStream context.

```rust
use futures_util::StreamExt;
use tokio::io::AsyncReadExt;

async fn use_object_store(
    bucket: async_nats::jetstream::object_store::ObjectStore,
) -> Result<(), Box<dyn std::error::Error>> {
    let mut input = tokio::fs::File::open("document.bin").await?;
    let uploaded = bucket.put("document.bin", &mut input).await?;

    let mut object = bucket.get(&uploaded.name).await?;
    let mut contents = Vec::new();
    object.read_to_end(&mut contents).await?;

    let mut objects = bucket.list().await?;
    while let Some(result) = objects.next().await {
        let info = result?;
        println!("{} bytes: {:?}", info.size, info.name);
    }

    let mut changes = bucket.watch().await?;
    if let Some(change) = changes.next().await {
        println!("changed object: {:?}", change?.name);
    }

    Ok(())
}
```

## Relationship To JetStream

Object Store Core depends on the surrounding JetStream abstractions for:

- Context and bucket acquisition.
- Stream creation, configuration, direct reads, and purging.
- Ordered push consumers for object reads, lists, and watches.
- Publish acknowledgements and NATS headers.
- Stream storage type, placement, retention, and replication behavior.

The published implementation is part of the `async_nats` dependency supplied by the NATS Rust Client. In the OpenFrame OSS Library ecosystem, the repository consumes `async_nats` version 0.53.1 from the NATS Rust Client and exposes Rust library artifacts that can be used by downstream OpenFrame services. The Object Store Core source itself remains in the upstream NATS client artifact, while this repository packages and consumes the capability for OpenFrame clients.

## Source Reference

The implementation documented here is the `object_store` module in the NATS Rust Client:

- [Object Store Core implementation](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/object_store/mod.rs)

This source reference is external because the module is provided by the `nats.rs` dependency rather than defined in the `flamingo-stack/openframe-oss-lib` repository itself.
