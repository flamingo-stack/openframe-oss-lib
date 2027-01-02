# Jetstream Object Store

The Jetstream Object Store module provides an asynchronous Rust API for storing, retrieving, listing, watching, linking, updating, deleting, and sealing large objects on top of NATS JetStream. It is implemented by the `async_nats` library consumed by OpenFrame clients and is backed by a JetStream stream that stores object metadata and chunk payloads separately.

The module is a library component rather than an OpenFrame application service. Applications obtain an `ObjectStore` through a JetStream context, then use the object-store API to exchange binary content without managing JetStream subjects, consumers, chunk sequencing, or digest validation directly.

## Module Scope

The module is implemented in the `async_nats` artifact from the NATS Rust Client repository. The repository graph identifies `async_nats` version `0.53.1` as the pinned upstream dependency of OpenFrame OSS Library. The implementation source is available in the [NATS Rust Client object-store module](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/object_store/mod.rs).

Its responsibilities are:

- Represent an object-store bucket and its JetStream configuration.
- Validate and encode bucket and object names.
- Publish object data as acknowledged chunks.
- Publish rolled-up metadata describing the complete object.
- Reconstruct objects through an asynchronous read stream.
- Verify the SHA-256 digest after the final chunk is consumed.
- Expose metadata listing and change-watch streams.
- Create same-bucket and cross-bucket links.
- Rename or revise object metadata.
- Delete object metadata and purge its chunks.
- Seal a bucket by making its underlying stream immutable.

It does not define the JetStream connection, stream, consumer, or publish protocols itself. Those concerns are supplied by the surrounding JetStream context, stream, consumer, message, and response modules in the module tree.

## Architecture Overview

An object store is a logical bucket backed by one JetStream stream. Each object has a metadata record and zero or more data chunks. Metadata is addressed by the object name, while chunks are addressed by a generated object identifier called `nuid`.

```mermaid
flowchart LR
    Application["OpenFrame Client or Rust Application"] --> Context["JetStream Context"]
    Context --> Store["ObjectStore"]
    Store --> Metadata["Metadata Records"]
    Store --> Chunks["Object Chunk Records"]
    Metadata --> Stream["JetStream Stream"]
    Chunks --> Stream
    Store --> Consumers["Ordered Consumers"]
    Consumers --> ReadAPI["AsyncRead, List, and Watch"]
    Stream --> Storage["File or Memory Storage"]
```

The `ObjectStore` contains the bucket name and the underlying JetStream `Stream`. The stream is responsible for persistence, replication, retention, publishing, purging, and consumer creation. The object-store layer adds the object protocol on top of those primitives.

### Relationship to JetStream Components

The module depends on the following surrounding capabilities:

- **JetStream context:** Creates, retrieves, updates, and deletes object-store buckets. The context also supplies publishing and client inbox creation.
- **JetStream stream:** Stores metadata and chunk messages, supports direct or raw message retrieval, and purges old content.
- **Push consumers:** Deliver object chunks, list results, and watch events as ordered streams.
- **JetStream messages:** Provide payloads, pending counts, and acknowledgement behavior.
- **Digest and date utilities:** Compute SHA-256 integrity values and serialize modification times.
- **NATS headers:** Mark metadata messages for subject rollup using the `NATS_ROLLUP` header.

The object-store API therefore sits between application-level file operations and lower-level JetStream stream and consumer operations.

## Data Model

### Bucket Configuration

`Config` describes the bucket and its underlying stream settings:

| Field | Meaning |
| --- | --- |
| `bucket` | Bucket name. |
| `description` | Optional human-readable purpose. |
| `max_age` | Maximum age of values, represented as a duration. |
| `max_bytes` | Maximum total storage size. |
| `storage` | `File` or `Memory` storage mode. |
| `num_replicas` | Replication factor, with a maximum of five. |
| `compression` | Whether stream compression is enabled. |
| `placement` | Optional cluster and tag placement settings. |

Bucket creation and retrieval are exposed by the JetStream context through operations corresponding to `create_object_store`, `get_object_store`, and deletion of an object store.

### Object Metadata

`ObjectInfo` is the durable description of an object. It includes:

- `name`: logical object name.
- `description`: optional description.
- `metadata`: application-defined string key-value metadata.
- `headers`: optional NATS headers associated with the object.
- `options`: chunking and link information.
- `bucket`: owning bucket name.
- `nuid`: unique identifier for the stored object version and its chunks.
- `size`: total payload size in bytes.
- `chunks`: number of stored payload chunks.
- `modified`: optional last-modified timestamp.
- `digest`: URL-safe SHA-256 digest in the form `SHA-256=<encoded digest>`.
- `deleted`: tombstone state.

`ObjectMetadata` is the input form used by `put`. It contains the object name, description, optional chunk size, metadata, and headers. `UpdateMetadata` is the input form used when changing an existing object's name or descriptive metadata.

### Links

`ObjectLink` identifies another object by bucket and optional object name:

- A link with a name points to a specific object.
- A link without a name points to another bucket and is resolved as a bucket link.

`add_link` creates a zero-content object that points to an existing object. `add_bucket_link` creates a zero-content object pointing to another bucket. `get` follows links automatically, including links to another bucket, but rejects a bucket link that does not identify a concrete object.

The implementation prevents links to deleted objects, links to links, empty link names, and collisions with existing non-link objects.

## Subject Layout and Storage Protocol

The implementation uses internal subjects under the object-store namespace. The relevant patterns are:

| Subject pattern | Purpose |
| --- | --- |
| `$O.<bucket>.M.<encoded-name>` | Rolled-up metadata for an object. |
| `$O.<bucket>.C.<nuid>` | Chunk messages for one object version. |
| `$O.<bucket>.M.>` | Metadata subject filter for listing and watching. |

Object names are URL-safe base64 encoded before they are placed in metadata subjects. The metadata record is published with the `NATS_ROLLUP` header set to `sub`, so the latest metadata value remains available as the current state for that metadata subject.

A write creates a fresh `nuid`. This makes the chunk subject independent from the logical object name and allows an updated object to be written before the previous version's chunks are purged.

```mermaid
flowchart TD
    LogicalName["Logical Object Name"] --> Encode["URL-Safe Name Encoding"]
    Encode --> MetadataSubject["Metadata Subject"]
    WriteID["Generated Object NUID"] --> ChunkSubject["Chunk Subject"]
    Payload["Input AsyncRead"] --> Chunker["128 KiB Default Chunker"]
    Chunker --> ChunkSubject
    ChunkSubject --> Ack["JetStream Publish Acknowledgements"]
    Metadata["ObjectInfo JSON"] --> MetadataSubject
    MetadataSubject --> Rollup["Subject Rollup"]
    Ack --> Rollup
```

The default chunk size is 128 KiB. A caller may provide a different `chunk_size` through `ObjectMetadata`. The configured size is recorded in `ObjectOptions.max_chunk_size` for the resulting object.

## Write Flow

`ObjectStore::put` accepts object metadata and a mutable `AsyncRead` source. The operation proceeds as follows:

1. Convert the caller's metadata input into `ObjectMetadata`.
2. Look up existing metadata for the same logical name, if present.
3. Generate a new object `nuid` and chunk subject.
4. Read the input asynchronously until EOF.
5. Publish each non-empty buffer as a chunk and wait for its publish acknowledgement.
6. Update the byte count, chunk count, and SHA-256 digest.
7. Validate and encode the logical object name.
8. Build `ObjectInfo` containing size, chunk count, digest, timestamps, metadata, and headers.
9. Publish the metadata record with subject rollup and wait for its acknowledgement.
10. If an older version existed, purge its chunk subject.

```mermaid
sequenceDiagram
    participant App as Application
    participant Store as ObjectStore
    participant Reader as AsyncRead Source
    participant JS as JetStream Stream
    participant Ack as Publish Acknowledgement

    App->>Store: put metadata and reader
    Store->>Store: generate nuid and chunk subject
    loop Until EOF
        Store->>Reader: read next chunk
        Reader-->>Store: bytes or EOF
        Store->>JS: publish chunk
        JS-->>Ack: chunk acknowledgement
        Ack-->>Store: confirmed chunk
    end
    Store->>Store: compute SHA-256 and build ObjectInfo
    Store->>JS: publish rolled-up metadata
    JS-->>Ack: metadata acknowledgement
    Ack-->>Store: confirmed metadata
    Store->>JS: purge prior version chunks when present
    Store-->>App: ObjectInfo
```

A failure while reading input is reported as `PutErrorKind::ReadChunks`. Chunk publication and acknowledgement failures use `PublishChunks`; metadata publication failures use `PublishMetadata`; cleanup failures use `PurgeOldChunks`. Timeouts are mapped to the corresponding timeout error kind.

## Read Flow and Integrity Verification

`ObjectStore::get` first retrieves `ObjectInfo`. Deleted objects are treated as not found. For a normal object, it returns an `Object` implementing `tokio::io::AsyncRead`.

The `Object` does not eagerly download all data. On the first read that requires payload data, it creates an ordered push consumer filtered to the object's chunk subject. Each received payload is copied into the caller's `ReadBuf`. If the caller's buffer is smaller than a message payload, the remainder is retained in an internal queue for the next read.

When the consumer reports no pending messages, the reader finalizes its SHA-256 digest and compares it with the digest stored in `ObjectInfo`. A mismatch returns an `InvalidData` I/O error with the message `wrong digest`. An unexpectedly terminated subscription also fails the read rather than silently returning incomplete data.

```mermaid
flowchart TD
    Request["Get Object"] --> Info["Read ObjectInfo"]
    Info --> Deleted{{"Deleted?"}}
    Deleted -->|"Yes"| NotFound["Return NotFound"]
    Deleted -->|"No"| Link{{"Link Present?"}}
    Link -->|"Yes"| Resolve["Resolve Same or Other Bucket"]
    Link -->|"No"| Reader["Create AsyncRead Object"]
    Resolve --> Reader
    Reader --> Consumer["Ordered Chunk Consumer"]
    Consumer --> Buffer["Fill ReadBuf and Retain Remainder"]
    Buffer --> Pending{{"Chunks Pending?"}}
    Pending -->|"Yes"| Consumer
    Pending -->|"No"| Digest["Finalize SHA-256"]
    Digest --> Verify{{"Digest Matches?"}}
    Verify -->|"Yes"| Complete["Complete Read"]
    Verify -->|"No"| Invalid["Return InvalidData"]
```

## Metadata Lookup, Listing, and Watching

### Lookup

`info` validates the object name, encodes it, and retrieves the latest metadata record for the corresponding metadata subject. When the underlying stream permits direct reads, it uses the direct-last-message path. Otherwise, it uses the stream's last-raw-message operation. Payload JSON is deserialized into `ObjectInfo`.

Lookup errors distinguish invalid names, missing objects, timeouts, and other stream or decoding failures.

### Listing

`list` creates an ordered consumer over all metadata subjects in the bucket with an `All` delivery policy. It returns a `List` stream. The stream tracks pending messages and stops after the consumer has delivered the initial metadata set. Deleted records are skipped, so callers receive only objects that are currently not marked deleted.

Listing is a snapshot-like traversal of the metadata history visible to the created consumer. It should not be interpreted as a continuously updating collection; use `watch` for changes after the listing begins.

### Watching

`watch` creates an ordered consumer with a `New` delivery policy and emits future metadata changes. `watch_with_history` uses `LastPerSubject`, so it first emits the latest value for each metadata subject and then continues with changes.

Both APIs return a `Watch` stream whose items are deserialized `ObjectInfo` values. The watch filter is `$O.<bucket>.M.>` and therefore observes metadata changes, including updates and deletion tombstones.

## Update, Delete, and Seal Operations

### Updating Metadata

`update_metadata` retrieves the current object info, then applies the requested name and description changes. When renaming:

1. The new name is validated.
2. The destination name is checked for an existing object.
3. The old metadata subject is purged when the destination is unused.
4. Updated metadata is published under the new subject using rollup.

The current implementation reads the existing object and then writes the revised `ObjectInfo`. The returned record retains the object's content identity, chunk count, size, digest, and `nuid` while changing the requested metadata fields.

Name collisions return `NameAlreadyInUse`. Invalid names, failed purges, metadata publication failures, not-found conditions, and timeouts are represented by `UpdateMetadataErrorKind` values.

### Deleting an Object

`delete` reads the current metadata, changes its size and chunk count to zero, marks it deleted, and publishes the tombstone metadata with rollup. It then purges the chunk subject associated with the object's `nuid`.

This two-part operation ensures that metadata consumers can observe the deletion while the object's payload chunks are removed from the stream. Failures are classified as metadata, chunk purge, not-found, invalid-name, timeout, or general errors.

### Sealing a Bucket

`seal` obtains the underlying stream configuration, sets its `sealed` flag, and updates the stream through the JetStream context. A sealed object store prevents further changes to the bucket and its objects. Because sealing changes the underlying stream, it requires a mutable `ObjectStore` reference.

## Name Validation and Encoding

Bucket names accept ASCII letters, digits, underscores, and hyphens. Object names accept letters, digits, hyphens, slashes, underscores, equals signs, and periods, with additional restrictions that the name must not be empty or begin or end with a period.

The implementation encodes object names using URL-safe base64 before constructing metadata subjects. This separates the logical object naming API from the subject token representation and allows supported object-name characters to be carried safely in NATS subjects.

Invalid names are rejected before metadata lookup or publication and are surfaced through the operation-specific error type.

## Public API Surface

| Type or operation | Role |
| --- | --- |
| `Config` | Bucket and stream configuration. |
| `ObjectStore` | Bucket handle and primary object-store operations. |
| `Object` | Lazy asynchronous reader for stored payloads. |
| `ObjectInfo` | Durable object metadata and integrity information. |
| `ObjectMetadata` | Input metadata for writes. |
| `UpdateMetadata` | Input metadata for revisions and renames. |
| `ObjectOptions` | Link and chunking options. |
| `ObjectLink` | Same-bucket or cross-bucket link target. |
| `AsObjectInfo` | Allows link creation from an `Object` or `ObjectInfo`. |
| `List` | Stream of current, non-deleted object metadata. |
| `Watch` | Stream of object metadata changes. |
| `put` | Streams an `AsyncRead` into acknowledged JetStream chunks. |
| `get` | Resolves metadata and returns a lazy `AsyncRead` object. |
| `info` | Retrieves the latest metadata record. |
| `list` | Enumerates visible objects. |
| `watch` | Observes new metadata changes. |
| `watch_with_history` | Observes latest metadata and subsequent changes. |
| `update_metadata` | Changes object metadata and optionally its name. |
| `delete` | Publishes a deletion tombstone and purges chunks. |
| `add_link` | Creates a link to an existing object. |
| `add_bucket_link` | Creates a link to another bucket. |
| `seal` | Makes the underlying bucket stream immutable. |

## Error Handling

The module uses typed error aliases over shared error infrastructure. Important error families include:

- `InfoError`: invalid names, missing metadata, timeouts, and lookup failures.
- `GetError`: lookup, consumer creation, link resolution, and read setup failures.
- `PutError`: input read, chunk publication, metadata publication, cleanup, and validation failures.
- `DeleteError`: metadata rollup and chunk purge failures.
- `UpdateMetadataError`: invalid names, collisions, purge failures, and publication failures.
- `AddLinkError`: invalid link targets, collisions, and metadata publication failures.
- `WatchError` and `ListError`: consumer creation and stream delivery failures.
- `SealError`: stream-info and stream-update failures.
- `WatcherError` and `ListerError`: message delivery or JSON deserialization failures.

Timeout conversions preserve timeout semantics when lower-level consumer, stream, publish, or purge errors are converted into object-store errors. Consumers should inspect the operation-specific kind and retain the source error when diagnosing transport or server failures.

## Operational Considerations

### Storage and Retention

The bucket's `max_age` and `max_bytes` settings are enforced by the underlying JetStream stream. Object chunks and metadata therefore share the stream's persistence and retention behavior. Applications should size `max_bytes` for both payload chunks and metadata, and should account for replicas when estimating cluster storage requirements.

### Consistency and Replacement

A successful `put` publishes all chunks before publishing the metadata that makes the new version discoverable. Existing object chunks are purged after the new metadata is acknowledged. If an operation fails before metadata publication, callers may need operational cleanup for chunks that were already published; the implementation reports the failure stage so that such incidents can be distinguished from metadata visibility failures.

### Link Resolution

Links do not copy content. Reads follow the target object, and cross-bucket links require the referenced bucket to be available through the same JetStream context. Links to links are intentionally rejected, keeping resolution bounded and avoiding recursive link chains.

### Integrity

Digest verification happens while reading, not only while writing. A successful write records a SHA-256 digest, and a complete read verifies all received bytes against that value. Consumers should treat digest mismatch and premature subscription termination as data-integrity failures.

### Sealing

Sealing is a terminal lifecycle action for a bucket. It modifies the underlying stream configuration and should be performed only after all intended writes, updates, and deletes have completed.

## Example Usage Pattern

The following example demonstrates the normal lifecycle without depending on an application-specific service:

```rust
use async_nats::jetstream;
use async_nats::jetstream::object_store::ObjectMetadata;
use futures_util::StreamExt;
use tokio::io::AsyncReadExt;

async fn object_lifecycle() -> Result<(), Box<dyn std::error::Error>> {
    let client = async_nats::connect("demo.nats.io").await?;
    let context = jetstream::new(client);
    let bucket = context.get_object_store("documents").await?;

    let mut input = tokio::fs::File::open("document.txt").await?;
    let metadata = ObjectMetadata {
        name: "document.txt".to_string(),
        description: Some("Example document".to_string()),
        ..Default::default()
    };
    let written = bucket.put(metadata, &mut input).await?;

    let mut object = bucket.get(&written.name).await?;
    let mut contents = Vec::new();
    object.read_to_end(&mut contents).await?;

    let mut objects = bucket.list().await?;
    while let Some(item) = objects.next().await {
        let info = item?;
        println!("{} bytes: {}", info.name, info.size);
    }

    Ok(())
}
```

## Summary

Jetstream Object Store turns JetStream streams and ordered consumers into a blob-oriented API. It separates metadata from payload chunks, acknowledges each write stage, lazily reads data through `AsyncRead`, verifies SHA-256 integrity, and exposes list and watch streams for application coordination. Its links, metadata updates, deletion tombstones, retention configuration, and sealing behavior provide the lifecycle controls needed by OpenFrame clients while leaving persistence and delivery to the underlying NATS JetStream implementation.
