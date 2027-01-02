# Repository Installer

The Repository Installer module provides MongoDB-backed persistence operations for device installation and registration workflows. It is part of the `openframe-data-mongo-sync` library and groups the custom repository contracts and implementations for two installer-domain records:

- Install codes, which track usage, enrolment totals, revocation, and active-code counts per organization.
- Registration tickets, which provide a single-use, time-limited registration claim that can be returned to an unused state.

The module deliberately exposes workflow-oriented operations instead of leaking MongoDB query construction to callers. Both implementations use Spring Data MongoDB's `MongoTemplate` and target the installer document types `InstallCode` and `RegistrationTicket`.

## Module Location

The Repository Installer module is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/installer`

The implementation depends on the MongoDB document classes in `com.openframe.data.document.installer`, Spring Data MongoDB, and Java's `Instant` type. The document definitions are outside the supplied component set, so this document describes only the fields addressed by the repository operations.

## Architecture Overview

The module follows a small contract-and-adapter design. Interfaces define the operations required by installer workflows, while implementations translate those operations into targeted MongoDB updates and counts.

```mermaid
flowchart TD
    Caller["Installer workflow"] --> InstallContract["CustomInstallCodeRepository"]
    Caller --> TicketContract["CustomRegistrationTicketRepository"]
    InstallContract --> InstallImpl["CustomInstallCodeRepositoryImpl"]
    TicketContract --> TicketImpl["CustomRegistrationTicketRepositoryImpl"]
    InstallImpl --> MongoTemplate["Spring Data MongoTemplate"]
    TicketImpl --> MongoTemplate
    MongoTemplate --> InstallDocument["InstallCode document"]
    MongoTemplate --> TicketDocument["RegistrationTicket document"]
    InstallDocument --> MongoDB[("MongoDB")]
    TicketDocument --> MongoDB
```

### Responsibilities by Component

| Component | Responsibility |
| --- | --- |
| `CustomInstallCodeRepository` | Defines lifecycle and aggregate operations for install codes. |
| `CustomInstallCodeRepositoryImpl` | Implements install-code updates and counts using `MongoTemplate`. |
| `CustomRegistrationTicketRepository` | Defines claim and rollback operations for registration tickets. |
| `CustomRegistrationTicketRepositoryImpl` | Atomically attempts to claim valid tickets and can clear a claim. |

## Install-Code Persistence

### Contract

`CustomInstallCodeRepository` exposes four operations:

- `markUsed(String codeId, Instant usedAt)` records the most recent use time for one install code.
- `countEnrolment(String codeId)` increments the code's enrolment counter by one.
- `revokeAll(String organizationId, Instant revokedAt)` revokes every currently active install code for an organization and returns the number of modified records.
- `countActive(String organizationId)` counts currently active install codes for an organization.

The contract is intentionally independent of MongoDB query types. Callers supply a code identifier, organization identifier, and event timestamps, while the implementation owns field names and update semantics.

### Implementation Behavior

`CustomInstallCodeRepositoryImpl` uses the following document fields:

| Field | Use |
| --- | --- |
| `_id` | Identifies one install code for point updates. |
| `lastUsedAt` | Stores the timestamp supplied to `markUsed`. |
| `enrolledCount` | Stores the enrolment total incremented by `countEnrolment`. |
| `organizationId` | Selects an organization's install codes. |
| `revokedAt` | Marks a code as revoked. A null value is treated as active. |

Point operations use `updateFirst`:

1. `markUsed` matches `_id` and sets `lastUsedAt` to the supplied `Instant`.
2. `countEnrolment` matches `_id` and increments `enrolledCount` by one.

Organization-wide operations use a shared active-code predicate:

```text
organizationId equals the requested organization identifier
and revokedAt is null
```

`revokeAll` applies one multi-document update that sets `revokedAt` for every matching code. Its return value is MongoDB's modified-document count, not the number of documents matched if a matching document was already in the requested state. `countActive` applies the same predicate and returns the MongoDB count for `InstallCode` documents.

### Install-Code Flow

```mermaid
flowchart LR
    Start["Install-code request"] --> Operation{"Operation"}
    Operation -->|"mark used"| MarkUsed["Match by _id"]
    MarkUsed --> SetUsed["Set lastUsedAt"]
    Operation -->|"record enrolment"| CountEnrolment["Match by _id"]
    CountEnrolment --> Increment["Increment enrolledCount"]
    Operation -->|"revoke organization"| ActiveFilter["Filter organizationId and revokedAt null"]
    ActiveFilter --> Revoke["Set revokedAt"]
    Operation -->|"count active"| CountFilter["Filter organizationId and revokedAt null"]
    CountFilter --> ActiveCount["Return matching count"]
```

## Registration-Ticket Persistence

### Contract

`CustomRegistrationTicketRepository` exposes two operations:

- `use(String ticketId, Instant now)` attempts to claim a ticket and reports whether exactly one record was modified.
- `giveBack(String ticketId)` clears the ticket's usage timestamp so it can be claimed again.

### Atomic Claim Semantics

`CustomRegistrationTicketRepositoryImpl.use` performs a conditional `updateFirst`. A ticket is eligible only when all of the following conditions are true:

- `_id` equals the requested ticket identifier.
- `usedAt` is null, so the ticket has not already been claimed.
- `expiresAt` is greater than the supplied `now`, so the ticket has not expired.

For an eligible ticket, the update sets `usedAt` to `now`. The method returns `true` only when MongoDB reports one modified document. Because eligibility and the update are part of one database update operation, concurrent callers cannot both successfully claim the same currently unused ticket through this method.

The method returns `false` when the identifier does not exist, the ticket is already used, or the ticket is expired. It also returns `false` when no document is modified, which makes the result suitable for a claim-or-reject workflow.

### Returning a Ticket

`giveBack` matches the ticket by `_id` and unsets `usedAt`. It does not re-check expiry, and it does not report whether a document was found or changed. As a result, the caller must decide whether returning a ticket is valid for its workflow. Clearing `usedAt` makes the record eligible for a later `use` call only if its `expiresAt` is still greater than the later claim time.

### Registration-Ticket Flow

```mermaid
flowchart TD
    Request["Claim registration ticket"] --> Validate["Match id, unused state, and expiresAt greater than now"]
    Validate -->|"No match"| Reject["Return false"]
    Validate -->|"Match"| Claim["Set usedAt to now"]
    Claim --> Success["Return true"]
    Return["Return ticket"] --> Clear["Match by _id and unset usedAt"]
    Clear --> Reusable["Ticket may be claimed again if not expired"]
```

## Data-Access Patterns

### Query Construction

The implementations centralize repeated query construction in private helpers:

- `byId` creates an `_id` equality query for point operations.
- `activeOf` creates the organization-and-not-revoked query used by active-code operations.

This keeps public methods focused on business intent and ensures that `revokeAll` and `countActive` share the same definition of an active install code.

### Update Operations

The module uses targeted MongoDB updates rather than loading and rewriting entire documents:

- `set` records timestamps.
- `inc` increments enrolment totals.
- `unset` returns a registration ticket to an unused state.
- `updateMulti` applies revocation to all active codes in an organization.

This reduces application-side read-modify-write behavior and preserves the atomicity of individual MongoDB update operations.

## Operational Considerations

### Timestamps

Callers provide `Instant` values. The repository does not generate timestamps, normalize time zones, or compare client and server clocks. The caller should provide a consistent event time, especially for ticket expiry checks and audit-sensitive install-code updates.

### Result Interpretation

- `use` is a success/failure claim result.
- `revokeAll` reports the number of documents modified.
- `countActive` reports the number of documents matching the active predicate.
- `markUsed`, `countEnrolment`, and `giveBack` do not expose MongoDB update counts.

A caller that needs to distinguish a missing identifier from an already-processed record cannot do so through these void methods alone.

### Concurrency

The registration-ticket claim is guarded by its conditional query, making the single-use decision at the database boundary. Install-code enrolment uses MongoDB's increment operator, which avoids a client-side read-modify-write sequence. Organization-wide revocation is a multi-document update and should be treated as a bulk state transition rather than a transaction spanning unrelated collections.

### Indexing Guidance

The supplied implementations do not declare indexes. Deployments should evaluate indexes appropriate to their document volume and query patterns, particularly for:

- `RegistrationTicket`: `_id`, `usedAt`, and `expiresAt` in combination with the claim query.
- `InstallCode`: `organizationId` and `revokedAt` for active-code counts and revocation.

Actual index definitions may be supplied elsewhere in the data module and should be verified before adding duplicates.

## Source Components

- [`CustomInstallCodeRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/installer/CustomInstallCodeRepository.java)
- [`CustomInstallCodeRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/installer/CustomInstallCodeRepositoryImpl.java)
- [`CustomRegistrationTicketRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/installer/CustomRegistrationTicketRepository.java)
- [`CustomRegistrationTicketRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/installer/CustomRegistrationTicketRepositoryImpl.java)

## Summary

The Repository Installer module is a focused MongoDB adapter for installation lifecycle state. It provides organization-scoped install-code management and conditional, single-use registration-ticket claims while keeping MongoDB-specific details behind repository interfaces. Its most important correctness property is the database-level conditional update used by registration-ticket claims, while its most important consistency convention is the shared definition of an active install code: an install code belonging to the organization whose `revokedAt` field is null.
