# Types Data Sync

The Types Data Sync module defines the shared contract for describing where page records are mirrored from and when each source was last read successfully. It is a small TypeScript module, but it provides a common vocabulary used by shared-page synchronization metadata, data-sync display components, documentation hooks, and hosts that answer a `sync` read.

Source: [data-sync.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/data-sync.ts)

## Purpose and Scope

The Types Data Sync module provides three related capabilities:

- A closed registry of supported synchronization systems and their display names.
- A `DataSyncSource` type derived from that registry, so source keys remain consistent across the frontend.
- A server-safe `DataSync` interface containing the source identifier and the timestamp of the last successful mirror read.

The module also exports `isDataSyncSource`, a runtime type guard for validating unknown values before they are used as synchronization source keys.

The module does not perform synchronization, fetch records, persist timestamps, or render user interface elements. Those responsibilities belong to the hosts and presentation layers that consume this contract.

## Architecture Overview

`DATA_SYNC_SOURCES` is the source of truth. The `DataSyncSource` type is derived from its keys, while `isDataSyncSource` uses the same object for runtime validation. `DataSync` then combines a validated source with synchronization metadata.

```mermaid
flowchart TD
    Registry["DATA_SYNC_SOURCES registry"] --> SourceType["DataSyncSource type"]
    Registry --> SourceGuard["isDataSyncSource guard"]
    SourceType --> SyncContract["DataSync interface"]
    SourceGuard --> SyncContract
    SyncContract --> SharedPage["Shared page synchronization metadata"]
    SyncContract --> DataSyncLine["DataSyncLine presentation"]
    SyncContract --> DocumentationHook["Documentation hook"]
    SyncContract --> SyncHost["Host answering a sync read"]
```

This design keeps compile-time and runtime behavior aligned. Adding a source to the registry automatically expands the TypeScript union, and the guard accepts the same set of keys at runtime.

## Supported Sources

The registry currently supports the following source keys and display names:

| Source key | Display name | Typical meaning |
| --- | --- | --- |
| `clickup` | ClickUp | Records mirrored from ClickUp. |
| `hubspot` | HubSpot | Records mirrored from HubSpot. |
| `github` | GitHub | Records mirrored from GitHub. |
| `openframe` | OpenFrame | Records mirrored from OpenFrame. |
| `stripe` | Stripe | Records mirrored from Stripe. |
| `quickbooks` | QuickBooks | Records mirrored from QuickBooks. |

The key is the stable programmatic value. The mapped value is the human-readable name intended for page labels and other display contexts.

## Core Types and Values

### `DATA_SYNC_SOURCES`

`DATA_SYNC_SOURCES` is a read-only object created with `as const`. Its keys are machine-readable source identifiers and its values are the names shown to users.

```typescript
export const DATA_SYNC_SOURCES = {
  clickup: 'ClickUp',
  hubspot: 'HubSpot',
  github: 'GitHub',
  openframe: 'OpenFrame',
  stripe: 'Stripe',
  quickbooks: 'QuickBooks',
} as const;
```

Because the object is constant, callers can safely use it for lookup operations without widening the keys or display names to general `string` values.

### `DataSyncSource`

`DataSyncSource` is the union of the registry keys:

```typescript
type DataSyncSource =
  | 'clickup'
  | 'hubspot'
  | 'github'
  | 'openframe'
  | 'stripe'
  | 'quickbooks';
```

The source union prevents arbitrary strings from being assigned to `DataSync.source` in typed code. Consumers should use the registry rather than duplicating this union manually.

### `DataSync`

`DataSync` describes one mirror status record:

| Property | Type | Description |
| --- | --- | --- |
| `source` | `DataSyncSource` | The system from which the records are read. |
| `syncedAt` | `string \| null` | The ISO instant of the mirror's last successful read, or `null` if it has never run. |

The interface is intentionally server-safe: it contains only a source identifier and a serialized timestamp, making it suitable for transport alongside shared-page records.

Example:

```typescript
const sync: DataSync = {
  source: 'github',
  syncedAt: '2026-01-15T12:30:00.000Z',
};
```

A source that has not completed a successful read is represented as follows:

```typescript
const pendingSync: DataSync = {
  source: 'stripe',
  syncedAt: null,
};
```

## Runtime Validation

### `isDataSyncSource`

`isDataSyncSource(value: unknown): value is DataSyncSource` checks whether an unknown value is a string and an own property of `DATA_SYNC_SOURCES`.

```typescript
export function isDataSyncSource(value: unknown): value is DataSyncSource {
  return typeof value === 'string'
    && Object.prototype.hasOwnProperty.call(DATA_SYNC_SOURCES, value);
}
```

The guard is useful at boundaries where values are not trusted by the TypeScript compiler, including API responses, query parameters, persisted data, and generic JSON payloads.

```typescript
function parseSource(value: unknown): DataSyncSource | null {
  return isDataSyncSource(value) ? value : null;
}
```

The use of `Object.prototype.hasOwnProperty.call` avoids relying on a value's inherited properties and makes the check safe for arbitrary input. Values that are not strings, unsupported strings, inherited property names, `null`, and `undefined` are rejected.

## Data Flow

A synchronization host produces metadata after reading records. The metadata travels with the shared-page response and is then interpreted by consumers such as a line or icon in the page UI.

```mermaid
flowchart LR
    ExternalSystem["External source"] --> SyncHost["Synchronization host"]
    SyncHost --> ReadResult["Records and last successful read"]
    ReadResult --> SyncMetadata["DataSync metadata"]
    SyncMetadata --> SharedResponse["Shared page response"]
    SharedResponse --> PageConsumer["Shared page consumer"]
    PageConsumer --> SourceLabel["Display source name"]
    PageConsumer --> FreshnessState["Display freshness state"]
```

The contract does not prescribe how freshness is calculated. It only carries the timestamp required by a consumer to calculate or display freshness according to the host application's rules.

## Component Interaction

The registry, type alias, guard, and interface form a single validation path:

```mermaid
sequenceDiagram
    participant Input as "Untrusted input"
    participant Guard as "isDataSyncSource"
    participant Registry as "DATA_SYNC_SOURCES"
    participant Contract as "DataSync"
    participant UI as "Shared page consumer"
    Input->>Guard: "Provide unknown source value"
    Guard->>Registry: "Check own registry key"
    Registry-->>Guard: "Accept or reject"
    Guard-->>Contract: "Narrow accepted value to DataSyncSource"
    Contract-->>UI: "Provide source and syncedAt"
    UI->>Registry: "Resolve display name"
    Registry-->>UI: "Return human-readable label"
```

The interface itself does not execute at runtime. It documents the shape expected by the transport and presentation layers, while the registry and guard provide the runtime behavior.

## Synchronization Status Flow

The `syncedAt` value distinguishes an uninitialized mirror from a mirror with a recorded successful read. A consumer can use the following conceptual process without changing the shared contract.

```mermaid
flowchart TD
    Start["Receive DataSync"] --> Validate["Validate source"]
    Validate -->|"Invalid"| Reject["Reject or handle malformed metadata"]
    Validate -->|"Valid"| HasTimestamp{{"Has syncedAt?"}}
    HasTimestamp -->|"No"| NeverRun["Show source has not synchronized"]
    HasTimestamp -->|"Yes"| ParseTimestamp["Parse ISO instant"]
    ParseTimestamp --> TimestampValid{{"Timestamp valid?"}}
    TimestampValid -->|"No"| InvalidTimestamp["Handle malformed timestamp"]
    TimestampValid -->|"Yes"| ShowFreshness["Show last successful read"]
```

`isDataSyncSource` addresses source validation. Timestamp parsing and freshness presentation remain responsibilities of the consuming layer.

## Integration Guidance

### Producing Metadata

A host that returns synchronized records should use one of the registered source keys and set `syncedAt` to the timestamp of the most recent successful read. If no successful read has occurred, it should use `null` rather than an invented timestamp.

```typescript
const responseSync: DataSync = {
  source: 'openframe',
  syncedAt: lastSuccessfulRead?.toISOString() ?? null,
};
```

### Consuming Metadata

Consumers should resolve display names through `DATA_SYNC_SOURCES` instead of maintaining a second label map.

```typescript
function getSourceLabel(sync: DataSync): string {
  return DATA_SYNC_SOURCES[sync.source];
}
```

When metadata originates outside typed code, validate the source before constructing a `DataSync` value. A validated source does not make `syncedAt` valid; consumers should separately handle missing or malformed timestamps.

### Extending the Registry

To add a synchronization source:

1. Add a lower-case, stable key to `DATA_SYNC_SOURCES`.
2. Add its user-facing display name as the value.
3. Allow the derived `DataSyncSource` type to update automatically.
4. Verify all producers, consumers, documentation hooks, and presentation components handle the new source.
5. Add or update boundary validation tests for accepted and rejected values.

Do not duplicate the source union or display-name map in another module. The registry is the single source of truth for both.

## Error and Edge-Case Behavior

| Input or state | Expected behavior |
| --- | --- |
| A registered source key | `isDataSyncSource` returns `true`. |
| An unregistered string | The guard returns `false`. |
| A non-string value | The guard returns `false`. |
| `syncedAt: null` | Represents a mirror that has never completed a successful read. |
| A valid ISO timestamp | Represents the time of the last successful read. |
| A malformed timestamp string | The `DataSync` type alone does not reject it; the consumer or transport validator must handle it. |
| A new source added only to a producer | Consumers may fail to display it correctly; update the shared registry and dependent behavior together. |

## Testing Considerations

Tests for this module should focus on the registry contract and boundary behavior:

- Confirm every registry key is accepted by `isDataSyncSource`.
- Confirm unsupported strings, numbers, objects, `null`, and `undefined` are rejected.
- Confirm `DATA_SYNC_SOURCES` returns the expected display label for each source.
- Confirm `DataSync` values support both an ISO timestamp and `null`.
- Confirm consumers do not assume that a non-null timestamp is automatically valid without parsing or validation.

Because `DataSyncSource` is derived from the registry, compile-time checks should also ensure that consumers use registered keys rather than free-form strings.

## Boundaries and Non-Responsibilities

The Types Data Sync module intentionally does not define:

- External-system clients or synchronization jobs.
- API routes or response envelopes.
- Persistence models for mirror state.
- Timestamp parsing, freshness thresholds, retry behavior, or scheduling.
- Visual layouts for source labels, sync lines, or sync icons.

These boundaries keep the module reusable across the frontend's shared pages and allow each integration to own its transport and operational concerns.

## Summary

The Types Data Sync module is the shared synchronization metadata contract for the frontend core library. Its registry defines supported systems and display labels, its derived type constrains source keys, its guard validates untrusted values, and its `DataSync` interface carries the source and last-successful-read timestamp. Together, these pieces provide a small, consistent boundary between synchronization hosts, shared-page responses, and presentation consumers.
