# Attachment Upsert

The Attachment Upsert module provides the persistence boundary for ticket attachment metadata in MongoDB. It inserts an attachment only when the tenant-and-ticket attachment identity is not already present, preserves the first committed copy during retries, and reports whether the current operation created a document or reused an existing one.

The module is implemented by `TicketAttachmentUpsertOperationsImpl`, which fulfills the `TicketAttachmentUpsertOperations` contract through Spring Data MongoDB's atomic `findAndModify` operation with upsert semantics.

## Module Scope

Attachment Upsert contains two components:

- `TicketAttachmentUpsertOperations`: the repository-facing interface for idempotent attachment insertion.
- `TicketAttachmentUpsertOperationsImpl`: the MongoDB implementation that builds identity queries, applies insert-only fields, handles concurrent duplicate-key races, and returns an insertion result.

The implementation is part of the `data-mongo-sync` library and operates on `TicketAttachment` documents. It does not upload file bytes or copy objects. Instead, it stores attachment metadata and the storage path selected by the caller.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Ticket Repository or Service"] --> Contract["Ticket Attachment Upsert Operations"]
    Contract --> Implementation["Ticket Attachment Upsert Operations Implementation"]
    Implementation --> QueryBuilder["Tenant and Ticket Query Builder"]
    Implementation --> Identity["Deterministic Attachment ID"]
    Implementation --> MongoTemplate["Spring Data Mongo Template"]
    MongoTemplate --> MongoDB["MongoDB Ticket Attachment Collection"]
    MongoDB --> Result["Existing or Inserted Attachment"]
    Result --> Implementation
```

The interface keeps callers independent from MongoDB query construction. The implementation owns the persistence rules and delegates database interaction to the injected `MongoTemplate`.

## Data Model And Identity

### Attachment Scope

The normal upsert scope is the combination of:

- `tenantId`
- `ticketId`
- `storagePath`

For the overload that accepts a logical storage path, the tenant and logical path determine the deterministic document ID, while the query also remains scoped to the attachment's tenant and ticket.

### Deterministic Document ID

The implementation derives a stable UUID from the UTF-8 bytes of this concatenated identity:

```text
tenantId + "/" + storagePath
```

That value is passed through `UUID.nameUUIDFromBytes` and stored as the MongoDB `_id`. The deterministic ID makes repeated attempts address the same logical attachment instead of creating a new document for each retry.

The implementation defines `_id` locally as `DOCUMENT_ID` and uses the field constants exposed by `TicketAttachment.Fields` for the remaining document properties.

### Insert-Only Fields

When MongoDB creates a document, the upsert update sets:

- `_id`
- `storagePath`
- `fileName`
- `contentType`
- `fileSize`
- `uploadedBy`
- `uploadedAt`

These values are applied with `setOnInsert`, so a retry that finds an existing document does not overwrite the original metadata or timestamp.

`uploadedAt` is generated at operation time using `Instant.now()` and truncated to milliseconds, matching the precision used for persisted MongoDB timestamps.

## Public Operations

### `insertIfAbsent`

```java
TicketAttachment insertIfAbsent(TicketAttachment attachment)
```

This convenience operation performs the result-bearing upsert and returns only the resulting `TicketAttachment`. It is appropriate when the caller needs the stored or reused attachment but does not need to distinguish insertion from reuse.

### `insertIfAbsentWithResult`

```java
TicketAttachmentInsertionResult insertIfAbsentWithResult(TicketAttachment attachment)
```

This operation uses `attachment.getStoragePath()` as the logical identity path. It returns a `TicketAttachmentInsertionResult` containing:

- the existing attachment when the identity was already present, or
- the attachment prepared with its generated ID and persisted timestamp when a new document was inserted;
- an insertion indicator, which is `true` only for the operation that created the document.

### `insertIfAbsentWithResult` With Logical Storage Path

```java
TicketAttachmentInsertionResult insertIfAbsentWithResult(
    TicketAttachment attachment,
    String logicalStoragePath
)
```

This overload separates the logical identity path from `attachment.getStoragePath()`. It derives the deterministic ID from the logical path and queries by that generated ID within the attachment's tenant and ticket scope.

This supports cases where the committed storage path differs from the logical path used to establish idempotency. The inserted document still stores `attachment.getStoragePath()` as the actual path of the committed copy. Consequently, the operation can preserve one logical link while recording the path that was actually committed.

## Upsert Processing Flow

```mermaid
flowchart TD
    Start["Receive Ticket Attachment"] --> Mode{"Logical Storage Path Provided?"}
    Mode -->|"No"| Path["Use Attachment Storage Path"]
    Mode -->|"Yes"| Logical["Use Logical Storage Path"]
    Path --> Scope["Build Tenant and Ticket Scope"]
    Logical --> Scope
    Scope --> ID["Derive Deterministic UUID"]
    Path --> PathQuery["Query Scope and Storage Path"]
    Logical --> IDQuery["Query Scope and Generated ID"]
    ID --> PathQuery
    ID --> IDQuery
    PathQuery --> Update["Build Insert-Only Update"]
    IDQuery --> Update
    Update --> FindModify["MongoDB Find and Modify with Upsert"]
    FindModify --> Existing{"Document Returned?"}
    Existing -->|"Yes"| Reuse["Return Existing Attachment, Inserted False"]
    Existing -->|"No"| Created["Build Inserted Attachment with ID and Timestamp"]
    Created --> Inserted["Return Inserted Attachment, Inserted True"]
    Reuse --> Finish["Complete"]
    Inserted --> Finish
```

## Concurrency And Retry Behavior

The implementation uses `FindAndModifyOptions.options().upsert(true)`. This gives the operation a single database-side path for finding an existing document or inserting one when no match exists.

A concurrent operation may still win the unique-key race and cause MongoDB to raise `DuplicateKeyException`. The implementation handles that race as follows:

1. Catch `DuplicateKeyException` from `findAndModify`.
2. Check whether an actual Spring transaction is active.
3. If a transaction is active, rethrow the exception rather than performing a read fallback inside the transaction.
4. Otherwise, read the document again using the primary read preference.
5. Return the concurrently committed document when it is visible.
6. Rethrow the original duplicate-key exception if the document cannot be found.

```mermaid
sequenceDiagram
    participant Caller as Caller
    participant Ops as Upsert Implementation
    participant Mongo as MongoDB
    Caller->>Ops: insertIfAbsentWithResult(attachment)
    Ops->>Mongo: findAndModify with upsert
    alt Matching document exists
        Mongo-->>Ops: Existing attachment
        Ops-->>Caller: Result with inserted false
    else No matching document
        Mongo-->>Ops: Insert document
        Ops-->>Caller: Result with inserted true
    else Concurrent insert wins
        Mongo-->>Ops: Duplicate key exception
        alt Transaction is active
            Ops-->>Caller: Rethrow duplicate key exception
        else No active transaction
            Ops->>Mongo: Find matching document on primary
            Mongo-->>Ops: Concurrent attachment
            Ops-->>Caller: Result with inserted false
        end
    end
```

The primary read preference in the fallback is important: after a duplicate-key race, the implementation must prefer the authoritative primary rather than risk reading a stale replica and incorrectly reporting failure.

## Component Responsibilities

### `TicketAttachmentUpsertOperations`

The interface defines the supported persistence contract without exposing `MongoTemplate`, MongoDB query objects, read preferences, or transaction handling. Callers can choose between a simple attachment return value and an insertion-aware result.

### `TicketAttachmentUpsertOperationsImpl`

The implementation is constructed with a required `MongoTemplate` dependency. Its responsibilities are:

1. Select the identity strategy based on the overload used.
2. Build the tenant-and-ticket scope.
3. Generate a deterministic attachment ID.
4. Construct an insert-only MongoDB update.
5. Execute the atomic upsert.
6. Convert a returned document into a reuse result.
7. Build the inserted return value when MongoDB reports no pre-existing document.
8. Resolve non-transactional duplicate-key races through a primary read.

## Query Strategies

| Operation | Query identity | Stored storage path | Intended behavior |
|---|---|---|---|
| `insertIfAbsent(attachment)` | Tenant, ticket, and attachment storage path | Attachment storage path | Reuse the document for the same ticket-scoped path |
| `insertIfAbsentWithResult(attachment)` | Tenant, ticket, and attachment storage path | Attachment storage path | Same identity behavior with insertion status |
| `insertIfAbsentWithResult(attachment, logicalStoragePath)` | Tenant, ticket, and deterministic ID from logical path | Attachment storage path | Keep one logical link while recording the committed path |

The first two operations explicitly match `Fields.storagePath`. The logical-path overload matches `_id` derived from the tenant and logical storage path.

## Dependency Relationships

```mermaid
flowchart TD
    TicketAttachment["Ticket Attachment Document"] --> Operations["Ticket Attachment Upsert Operations"]
    Operations --> OperationsImpl["Ticket Attachment Upsert Operations Implementation"]
    OperationsImpl --> Fields["Ticket Attachment Field Constants"]
    OperationsImpl --> MongoTemplate["Spring Data Mongo Template"]
    OperationsImpl --> FindModify["Find and Modify Upsert"]
    OperationsImpl --> TransactionManager["Spring Transaction Synchronization Manager"]
    FindModify --> MongoDB["MongoDB"]
    TransactionManager --> RaceHandling["Transaction-Aware Duplicate-Key Handling"]
```

The module relies on the surrounding `data-mongo-sync` model and repository layers for the `TicketAttachment` type and result type. It does not define the attachment document schema itself; it consumes the model's getters, builder, and field-name constants.

## Return Semantics

### Existing Document

When `findAndModify` returns an existing `TicketAttachment`, the implementation returns that document with `inserted` set to `false`. The existing document remains authoritative, including its original storage path, metadata, ID, and upload timestamp.

### Newly Inserted Document

When `findAndModify` returns `null`, the implementation treats the operation as a successful insertion. It constructs the return value from the input attachment and applies:

- the deterministic ID calculated for the selected identity path;
- the millisecond-truncated `uploadedAt` value used by the update.

The insertion result is marked as `true`.

### Duplicate-Key Failure Without a Visible Copy

If the fallback primary read cannot find the concurrently inserted document, the original `DuplicateKeyException` is rethrown. This avoids falsely claiming that the attachment was inserted or silently converting an inconsistent database state into a successful result.

## Operational Considerations

- **Idempotency:** Retrying an operation with the same tenant and identity path resolves to the same document ID or query match.
- **Metadata preservation:** `setOnInsert` prevents retries from replacing metadata from the first committed copy.
- **Tenant isolation:** Every query includes the attachment's tenant ID.
- **Ticket isolation:** Normal storage-path matching includes the attachment's ticket ID.
- **Timestamp precision:** Upload times are normalized to milliseconds before persistence and return.
- **Read consistency after races:** Duplicate-key recovery reads from the MongoDB primary.
- **Transaction behavior:** Duplicate-key exceptions are not hidden while an actual transaction is active.
- **Storage responsibility:** The module stores metadata and paths; it does not create, move, or validate the underlying file object.

## Failure Modes

| Condition | Behavior |
|---|---|
| MongoDB finds an existing match | Return the existing attachment and mark the result as not inserted |
| MongoDB inserts successfully | Return the generated attachment and mark the result as inserted |
| Concurrent operation inserts first outside a transaction | Read the winner from the primary and return it as an existing attachment |
| Concurrent operation inserts first inside a transaction | Propagate `DuplicateKeyException` |
| Duplicate-key fallback cannot find the winner | Propagate the original `DuplicateKeyException` |
| MongoDB or `MongoTemplate` fails for another reason | Propagate the underlying persistence exception |

## Source Components

- [`TicketAttachmentUpsertOperations.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketAttachmentUpsertOperations.java)
- [`TicketAttachmentUpsertOperationsImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketAttachmentUpsertOperationsImpl.java)

## Summary

Attachment Upsert is a small, focused repository operation with strong retry and concurrency semantics. It establishes a deterministic identity from tenant and storage-path data, performs an atomic MongoDB upsert, preserves the first committed metadata, and distinguishes newly inserted attachments from attachments reused during retries. The logical-path overload additionally supports stable logical links when the physical storage path of the committed copy is different.
