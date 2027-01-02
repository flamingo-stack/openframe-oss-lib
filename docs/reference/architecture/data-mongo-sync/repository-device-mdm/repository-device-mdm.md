# Repository Device Mdm

## Purpose

The Repository Device Mdm module is the MongoDB-facing device-management support layer for Windows devices. It has two complementary responsibilities:

- Build reusable MongoDB `Criteria` objects for Windows MDM enrollment, device-control, and disk-encryption filters.
- Project Windows profile-delivery updates into the latest device status and publish a change event when an actionable outcome can be associated with a machine.

The module lives in the `openframe-data-mongo-sync` library under `com.openframe.data.repository.device.mdm`. It does not expose an HTTP endpoint. Instead, service, repository, and event-processing code can use its criteria factory, update value object, and projection service to keep MDM state queryable and operationally observable.

## Module Position

The module is part of the synchronous MongoDB data layer and sits beside the device repository implementations. Its collaborators are supplied by the surrounding library, including the Windows profile status repository, projection mapper, persisted device-status document, and application event publisher.

```mermaid
flowchart LR
    Consumers["Device and MDM consumers"] --> Criteria["WindowsMdmCriteria"]
    Consumers --> Projector["WindowsProfileStatusProjector"]
    Updates["Profile delivery updates"] --> Update["WindowsProfileStatusUpdate"]
    Update --> Projector
    Projector --> Mapper["WindowsProfileStatusProjectionMapper"]
    Projector --> Repository["WindowsProfileDeviceStatusRepository"]
    Repository --> Mongo["MongoDB device status"]
    Projector --> Events["Application events"]
```

## Architecture Overview

The module uses three focused components:

| Component | Responsibility | Main boundary |
| --- | --- | --- |
| `WindowsMdmCriteria` | Translates domain-level MDM and disk-encryption states into MongoDB criteria | Query construction |
| `WindowsProfileStatusUpdate` | Carries one profile-delivery change and derives stable identity and ordering data | Update normalization |
| `WindowsProfileStatusProjector` | Applies ordered updates to the persisted projection and emits operational change events | Projection and notification |

The design keeps query semantics separate from projection mutation. A caller can use `WindowsMdmCriteria` without constructing a projection update, while the projector can process delivery updates without knowing how higher-level queries are assembled.

## Query Criteria

### MDM Scope

`WindowsMdmCriteria.inMdm(String tenantId)` restricts results to a tenant and then applies the common Windows MDM scope. `inMdm()` applies that scope without a tenant restriction.

A device is considered inside the managed Windows MDM scope when all of the following are true:

1. `osType` is `WINDOWS`.
2. `status` is one of the values represented by `WindowsDiskEncryptionHosts.IN_ORGANIZATION`.
3. `mdmEnrollment.state` is `MANAGED`.
4. `wipe.state` is not `WIPED`.

This scope is intentionally stricter than simply checking enrollment. It excludes wiped devices and devices outside the organization, preventing them from being counted as active managed Windows devices.

### Device MDM Status

`WindowsMdmCriteria.mdmStatusIn(DeviceMdmStatus)` maps an externally meaningful MDM status to persisted fields. The mapping is summarized below.

| Requested status | Matching behavior |
| --- | --- |
| `WIPED` | Windows devices whose wipe state is `WIPED` |
| `WIPE_PENDING` | Windows devices whose wipe state is `WIPE_PENDING` |
| `LOCK_PENDING` | Windows devices with no active wipe and lock state `LOCK_PENDING` |
| `LOCKED` | Windows devices with no active wipe and lock state `LOCKED` |
| `ENROLLED` | Devices enrolled as `MANAGED`, excluding wiped and locked or lock-pending devices |
| `PENDING` | Enrollment state `PENDING`, `UNENROLLED`, or absent, excluding wiped and locked devices |
| `OTHER_MDM` | Enrollment state `OTHER_MDM`, excluding wiped and locked devices |
| `ENROLLMENT_FAILED` | Enrollment state `ENROLLMENT_FAILED`, excluding wiped and locked devices |
| `NOT_SUPPORTED` | Non-Windows devices or Windows devices with enrollment state `NOT_SUPPORTED` |

The `ENROLLED`, `PENDING`, `OTHER_MDM`, and `ENROLLMENT_FAILED` branches use the shared enrolled-device rules. Those rules exclude both wipe states (`WIPED` and `WIPE_PENDING`) and lock states (`LOCK_PENDING` and `LOCKED`). The dedicated wiped and wipe-pending branches remain queryable so device-control workflows can report those conditions explicitly.

### Disk-Encryption Status

`WindowsMdmCriteria.inDiskEncryption(Collection<DiskEncryptionState>)` supports one or more requested states. Managed states are combined with the Windows MDM scope. `NOT_MANAGED` is handled as the inverse of that scope, because a device outside MDM has no meaningful managed disk-encryption state. Requesting `NOT_MANAGED` directly inside the private state mapper throws an `IllegalArgumentException` to prevent an invalid low-level query from being constructed.

The managed disk-encryption states are derived as follows:

| State | Required persisted conditions |
| --- | --- |
| `ENCRYPTED` | Encryption is required, conversion status is `FULLY_ENCRYPTED`, and a recovery key is stored |
| `FAILED` | Encryption is required, an error is present, and the fully-encrypted-with-key condition is not satisfied |
| `ENCRYPTING` | Encryption is required, no error is present, and conversion is `ENCRYPTION_IN_PROGRESS` or `ENCRYPTION_PAUSED` |
| `VERIFYING` | Encryption is required, no error is present, conversion is fully encrypted, and the recovery key is not stored as true |
| `PENDING` | Encryption is required, no error is present, and conversion has not started |
| `NOT_REQUIRED` | `diskEncryption.required` is not true |

The distinction between `ENCRYPTED` and `VERIFYING` is important: full BitLocker conversion is not enough for the encrypted state until the recovery key has been stored.

## Profile Status Projection

### Update Identity

`WindowsProfileStatusUpdate` is an immutable Lombok value object containing the tenant, profile, fleet host, source ordering, event time, snapshot marker, delivery kind, status, and failure detail.

Its `projectionId()` combines `tenantId`, `profileUuid`, and `fleetHostId` using colon separators. This makes one persisted projection represent a profile on a particular fleet host within a tenant.

```mermaid
flowchart TD
    Tenant["Tenant identifier"] --> ProjectionId["Projection identity"]
    Profile["Profile UUID"] --> ProjectionId
    FleetHost["Fleet host ID"] --> ProjectionId
    ProjectionId --> Key["tenantId:profileUuid:fleetHostId"]
```

The update kind describes the lifecycle operation:

- `INSTALL` represents installation or delivery of a profile.
- `REMOVING` represents an in-progress removal and does not overwrite the existing delivery outcome.
- `REMOVED` represents a completed removal and marks the projection as removed.

### Binlog Ordering

`binlogOrderKey(String)` recognizes source positions with this shape:

```text
19-digit prefix:19-digit segment:19-digit segment:10-digit segment
```

For a matching position, it removes the first 19-digit prefix and returns the remaining three segments as the comparison key. Null or non-matching positions return `null`, allowing the projector to fall back to the complete source-position string.

This normalization lets the projector compare positions from the event stream consistently while retaining a fallback for sources that do not use the recognized binlog format.

### Projection Lifecycle

`WindowsProfileStatusProjector.project(update, machineId)` performs an upsert-like projection flow:

1. Find the projection by `projectionId()` and tenant.
2. Update the existing row when present.
3. Create a new row through the mapper when absent.
4. Apply status metadata according to the update kind.
5. Save the row.
6. Publish a change only when the row has a machine link and a delivery outcome.

```mermaid
flowchart TD
    Start["Profile status update"] --> Find["Find projection by tenant and projection ID"]
    Find --> Exists{{"Projection exists?"}}
    Exists -->|"No"| Create["Map new projection"]
    Exists -->|"Yes"| Compare["Compare source precedence"]
    Compare --> Older{{"Incoming update older?"}}
    Older -->|"Yes"| Ignore["Ignore update"]
    Older -->|"No"| Replay{{"Same precedence?"}}
    Replay -->|"Yes"| ReplayPath["Replay link or existing outcome"]
    Replay -->|"No"| Update["Update projection metadata"]
    Create --> Apply["Apply status and failure-cycle rules"]
    Update --> Apply
    ReplayPath --> Save["Save projection when changed"]
    Apply --> Save
    Save --> Publish{{"Machine and delivery outcome present?"}}
    Publish -->|"No"| Finish["Finish"]
    Publish -->|"Yes"| Event["Publish WindowsProfileStatusChanged"]
    Event --> Finish
    Ignore --> Finish
```

## Precedence and Replay Rules

The projector prevents stale delivery events from replacing newer state. `comparePrecedence` applies these rules:

1. Snapshot updates without a recognized binlog offset are treated as bootstrap data.
2. A normal ordered update takes precedence over bootstrap data.
3. When both positions have recognized binlog keys, those keys are compared.
4. When either key is unavailable, the original source-position strings are compared.
5. If positions are equal, a non-snapshot update takes precedence over a snapshot update.

An older update is ignored. An update with equal precedence is replayed rather than applied as a newer mutation. Replay can still repair or complete a machine link, and it can republish an existing outcome when the same projection is encountered again.

## Machine Linking

Delivery events can arrive before the system knows the machine identifier. The projector preserves that ordering gap instead of manufacturing a link:

- A non-blank `machineId` supplied with an update is preferred.
- For an `INSTALL` update without a machine identifier, the machine link remains absent.
- For non-install updates without a machine identifier, an existing machine link is retained.
- `attachMachine` later links an unlinked projection only when the supplied identifier has text and the stored row is still unlinked.

This allows status ingestion and machine discovery to proceed independently while still associating future events with the correct device.

## Failure-Cycle Tracking

Failure state is tracked separately from the latest delivery status so incident handling can distinguish a continuing failure from a newly observed failure:

- The first `FAILED` update in a cycle records `failureCycleId` from the source position.
- A live failure without a machine link records `unlinkedFailureAt` using the update timestamp.
- Snapshot failures do not create an unlinked live-failure timestamp.
- A `VERIFIED` or `REMOVED` outcome clears the failure-cycle and unlinked-failure fields.
- Replaying the first unlinked failure can restore the unlinked-failure timestamp from the stored update time.

Failure detail is copied only for `FAILED` updates. Other statuses clear the detail so an old error message does not remain attached to a successful or removed profile.

## Event Publication

`publishChange` emits `WindowsProfileStatusChanged` only when both conditions hold:

1. The projection has a machine identifier.
2. It has a delivery outcome, defined as a non-null status or a removed flag.

When a linked failure carries `unlinkedFailureAt`, the event is published first and the marker is then cleared and persisted. This makes the marker a one-time reporting aid rather than a repeatedly emitted incident signal.

A `REMOVING` update is deliberately not applied as a new status. It represents an intermediate operation, so the previous outcome remains until a subsequent status or `REMOVED` update arrives.

## Responsibilities By Component

### `WindowsMdmCriteria`

- Defines persisted MongoDB field paths for MDM and disk-encryption data.
- Encodes the common managed Windows scope.
- Provides status and encryption-state query factories.
- Handles multi-state encryption queries with `orOperator`.
- Separates managed-device filtering from the `NOT_MANAGED` inverse case.

### `WindowsProfileStatusUpdate`

- Provides an immutable transport object for profile-delivery changes.
- Defines the supported delivery lifecycle kinds.
- Builds a tenant/profile/fleet-host projection identity.
- Normalizes recognized binlog positions for deterministic ordering.

### `WindowsProfileStatusProjector`

- Coordinates repository lookup, mapping, persistence, and event publication.
- Rejects stale updates and handles equal-precedence replays.
- Preserves machine links across events that lack a machine identifier.
- Tracks failure cycles and one-time unlinked failures.
- Publishes only machine-addressable delivery outcomes.

## Operational Invariants

The following invariants should be preserved when changing the module:

- A device outside the Windows MDM scope must not be treated as having a managed disk-encryption state.
- A device cannot be reported as fully encrypted until its recovery key is stored.
- Wiped devices are excluded from ordinary enrolled-state queries.
- An older source position must never overwrite a newer projection.
- An `INSTALL` update without a machine identifier must not erase an existing link during replay or later updates.
- A `REMOVING` update must not replace a previous delivery outcome.
- A status change without a machine link must not publish an addressable profile event.
- A failure cycle ends only on verification or removal.

## Testing Considerations

Tests for this module should cover both query semantics and event-driven projection behavior:

- Verify each `DeviceMdmStatus` branch, including wipe and lock exclusions.
- Verify every disk-encryption state and the recovery-key distinction between `ENCRYPTED` and `VERIFYING`.
- Verify combinations containing `NOT_MANAGED` and combinations containing only managed states.
- Verify recognized, null, and malformed source positions.
- Verify bootstrap, stale, equal, and newer update precedence.
- Verify installation before machine discovery followed by `attachMachine`.
- Verify failure-cycle creation, replay, clearing, and one-time event reporting.
- Verify that `REMOVING` preserves the prior status and that `REMOVED` clears failure-cycle data.
- Verify that events are suppressed when there is no machine link or no delivery outcome.

## Source Layout

The module's implementation files are:

- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/mdm/WindowsMdmCriteria.java`
- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/mdm/WindowsProfileStatusProjector.java`
- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/mdm/WindowsProfileStatusUpdate.java`

The surrounding repository, mapper, document, event, and domain-enum types are owned by adjacent parts of the OpenFrame OSS Library. This document describes the contracts consumed by the three components above without duplicating those adjacent implementations.
