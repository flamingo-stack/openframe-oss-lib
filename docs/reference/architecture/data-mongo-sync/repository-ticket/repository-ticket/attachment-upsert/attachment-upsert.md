# Attachment Upsert

The Attachment Upsert module provides idempotent persistence for ticket attachment metadata in MongoDB. It stores each attachment once within its tenant and ticket scope, preserves the first committed metadata on retries, and reports whether the current operation inserted a document or reused an existing one.

## Components

- `TicketAttachmentUpsertOperations` defines the insertion contract.
- `TicketAttachmentUpsertOperationsImpl` implements deterministic identity, atomic upsert, and concurrent duplicate handling with Spring Data MongoDB.

## Identity and Persistence

The normal identity combines `tenantId`, `ticketId`, and `storagePath`. The implementation also derives a deterministic UUID from `tenantId + "/" + storagePath` and uses it as MongoDB `_id`. The logical-storage-path overload derives identity from the logical path while storing the attachment's actual committed storage path.

Insert-only fields are `_id`, `storagePath`, `fileName`, `contentType`, `fileSize`, `uploadedBy`, and millisecond-truncated `uploadedAt`. They are applied with `setOnInsert`, so retries never replace the first committed metadata.

```mermaid
flowchart TD
    input["Ticket Attachment"] --> identity["Tenant and Storage Identity"]
    identity --> upsert["MongoDB Find and Modify with Upsert"]
    upsert --> existing["Existing Attachment"]
    upsert --> inserted["New Attachment"]
    existing --> result_existing["Inserted False"]
    inserted --> result_new["Inserted True"]
```

## Operations

`insertIfAbsent` returns only the resulting attachment. `insertIfAbsentWithResult` additionally exposes whether insertion occurred. The overload accepting `logicalStoragePath` supports a stable logical link when the physical committed path differs.

## Concurrency Behavior

A duplicate-key race is recovered outside a transaction by reading the winner from the MongoDB primary and returning it as an existing attachment. During an active transaction, the duplicate-key exception is rethrown. If the primary read cannot find the winner, the original exception is also rethrown.

```mermaid
sequenceDiagram
    participant Caller
    participant Upsert as "Upsert Implementation"
    participant Mongo as "MongoDB"
    Caller->>Upsert: Insert attachment if absent
    Upsert->>Mongo: Atomic upsert
    alt Existing or inserted
        Mongo-->>Upsert: Result document state
        Upsert-->>Caller: Attachment and insertion flag
    else Duplicate key race
        Mongo-->>Upsert: Duplicate key
        Upsert->>Mongo: Read winner from primary
        Mongo-->>Upsert: Existing attachment
        Upsert-->>Caller: Reused attachment
    end
```

The module stores metadata and paths only. It does not upload, move, or validate the underlying file object.

## Source Components

- [`TicketAttachmentUpsertOperations.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketAttachmentUpsertOperations.java)
- [`TicketAttachmentUpsertOperationsImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketAttachmentUpsertOperationsImpl.java)
