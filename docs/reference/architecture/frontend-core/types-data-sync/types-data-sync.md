# Types Data Sync

The Types Data Sync module defines the shared data contracts used to describe records mirrored from external systems, the freshness of those mirrors, the sources displayed in source summaries, and the channels through which page data can be retrieved. It is a TypeScript type-and-constant module located at `openframe-frontend-core/src/types/data-sync.ts`.

The module is intentionally presentation- and transport-friendly: its values can be returned by a server, consumed by shared-page components, and reused by documentation or host integrations without requiring a runtime class or persistence layer.

## Purpose And Responsibilities

Types Data Sync provides four closely related capabilities:

- **Source identity:** Defines the supported synchronization systems and their display names.
- **Synchronization freshness:** Represents the source of a mirrored record set and the last successful read.
- **Source presentation:** Describes a source with an optional key and avatar or site icon.
- **Data access metadata:** Describes the channels, such as MCP, API, or RSS, through which data can be taken away.

It also centralizes the maximum number of source faces shown before a compact `+N` indicator and provides a runtime type guard for validating unknown source values.

## Module Structure

The module contains one source-name registry, one type guard, four interfaces, and one presentation constant.

```mermaid
flowchart TD
    Registry["DATA_SYNC_SOURCES registry"] --> SourceType["DataSyncSource union"]
    SourceType --> Guard["isDataSyncSource type guard"]
    SourceType --> Sync["DataSync synchronization metadata"]
    Sync --> SyncLine["Shared-page synchronization display"]
    Pictured["PicturedSource presentation model"] --> Live["DataLiveSources aggregate"]
    Faces["SOURCES_ROW_FACES display limit"] --> Live
    Channel["DataChannel access metadata"] --> Page["Shared-page data access UI"]
```

## Source Identity

### `DATA_SYNC_SOURCES`

`DATA_SYNC_SOURCES` is the canonical source registry. It maps machine-readable keys to the names shown to users:

| Key | Display Name |
| --- | --- |
| `clickup` | ClickUp |
| `hubspot` | HubSpot |
| `github` | GitHub |
| `openframe` | OpenFrame |
| `stripe` | Stripe |
| `quickbooks` | QuickBooks |

The registry uses `as const`, so both its keys and values remain literal types. This prevents separate consumers from maintaining competing source lists or display-name mappings.

### `DataSyncSource`

`DataSyncSource` is derived from the keys of `DATA_SYNC_SOURCES`. Its effective union is:

```typescript
type DataSyncSource =
  | 'clickup'
  | 'hubspot'
  | 'github'
  | 'openframe'
  | 'stripe'
  | 'quickbooks'
```

Consumers should use the machine-readable key in data contracts and resolve the user-facing name through `DATA_SYNC_SOURCES`.

### `isDataSyncSource`

`isDataSyncSource(value: unknown): value is DataSyncSource` validates an unknown value at runtime. It returns `true` only when:

1. The value is a string.
2. The string is an own property of `DATA_SYNC_SOURCES`.

The own-property check is important because it rejects inherited object properties and limits accepted values to the registry. When the function returns `true`, TypeScript narrows the value to `DataSyncSource` for subsequent use.

```typescript
const source: unknown = payload.source

if (isDataSyncSource(source)) {
  const displayName = DATA_SYNC_SOURCES[source]
  console.log(displayName)
}
```

Unknown or newly introduced source keys should not be silently treated as valid. They should be rejected, handled as unavailable, or added deliberately to the registry and its consuming flows.

## Synchronization Metadata

### `DataSync`

`DataSync` describes where a list's records are mirrored from and when the mirror last completed a successful read.

| Property | Type | Meaning |
| --- | --- | --- |
| `source` | `DataSyncSource` | The registered system from which records are read. |
| `syncedAt` | `string \| null` | An ISO instant for the last successful read, or `null` when synchronization has never run. |

A `null` value is distinct from an old timestamp. It indicates that the system has no successful synchronization to report, whereas a timestamp indicates that at least one read completed.

```typescript
const sync: DataSync = {
  source: 'github',
  syncedAt: '2026-01-15T10:30:00.000Z',
}
```

The type is described as server-safe, making it suitable for inclusion beside records in a shared-page endpoint response. The module does not parse or validate the timestamp format at runtime; producers should emit ISO-formatted instants and consumers should handle malformed or absent values defensively at their boundary.

## Source Presentation Models

### `PicturedSource`

`PicturedSource` is the display model for one source row. It contains:

| Property | Type | Meaning |
| --- | --- | --- |
| `key` | `string \| undefined` | An optional stable identifier for the source. |
| `name` | `string` | The name shown to the user. |
| `avatarUrl` | `string \| null \| undefined` | An optional avatar or site-icon URL. |

`avatarUrl` permits both `null` and omission, which supports data from APIs that explicitly return a missing image as `null` as well as locally constructed objects that omit it. Consumers should provide a fallback visual when no URL is available.

```typescript
const source: PicturedSource = {
  key: 'github',
  name: 'GitHub',
  avatarUrl: 'https://github.com/github.png',
}
```

The `name` field is intentionally independent from `DataSyncSource`. A pictured source can represent a presentation-oriented source row even when it does not have a registered synchronization key.

### `SOURCES_ROW_FACES`

`SOURCES_ROW_FACES` is set to `4`. It defines the number of source faces a source-row presentation displays before collapsing the remaining sources into a `+N` indicator.

The constant centralizes a visual rule so that loading and loaded states can use the same limit. It does not limit the number of sources returned by the server or stored in `DataLiveSources`.

### `DataLiveSources`

`DataLiveSources` summarizes all sources from which a page's data is pulled as it is published.

| Property | Type | Meaning |
| --- | --- | --- |
| `total` | `number` | The total number of sources available. |
| `sources` | `PicturedSource[]` | The leading sources, ordered with the best-known source first. |

`total` and `sources.length` serve different purposes. `total` communicates the complete count, while `sources` contains the subset needed for the visible source row. A consumer should not assume that the array contains every source when `total` is larger than the array length.

```typescript
const liveSources: DataLiveSources = {
  total: 6,
  sources: [
    { key: 'openframe', name: 'OpenFrame' },
    { key: 'github', name: 'GitHub', avatarUrl: null },
    { key: 'stripe', name: 'Stripe' },
    { key: 'hubspot', name: 'HubSpot' },
  ],
}
```

## Data Access Channels

### `DataChannel`

`DataChannel` describes a way to retrieve or take away page data and the page that explains that channel.

| Property | Type | Meaning |
| --- | --- | --- |
| `label` | `string` | The user-facing channel name, such as `MCP`, `API`, or `RSS`. |
| `href` | `string` | The destination that explains or exposes the channel. |

The module does not constrain `href` to a particular URL format. Hosts should validate and authorize destinations according to their own routing and security rules before rendering or navigating to them.

```typescript
const channel: DataChannel = {
  label: 'API',
  href: '/docs/api',
}
```

## Data Flow

The typical flow starts with source information from a synchronization response, passes through the shared data model, and ends in source and access presentations.

```mermaid
sequenceDiagram
    participant Host as "Page Host"
    participant Endpoint as "Sync Endpoint"
    participant Types as "Types Data Sync"
    participant View as "Shared Page View"
    Host->>Endpoint: Request records and sync metadata
    Endpoint-->>Host: Records, DataSync, DataLiveSources, DataChannel[]
    Host->>Types: Validate source with isDataSyncSource
    Types-->>Host: Narrowed DataSyncSource or rejected value
    Host->>View: Render source names, faces, freshness, and channels
    View-->>Host: Show up to SOURCES_ROW_FACES faces and remaining count
```

## Component Interaction

The contracts are complementary rather than hierarchical. `DataSync` identifies synchronization state, `DataLiveSources` summarizes the sources currently contributing data, and `DataChannel` describes how the resulting data can be accessed.

```mermaid
flowchart LR
    External["External Systems"] --> Mirror["Mirror or Publishing Host"]
    Mirror --> SyncMeta["DataSync"]
    Mirror --> SourceSummary["DataLiveSources"]
    Mirror --> Access["DataChannel[]"]
    SyncMeta --> Freshness["Freshness Display"]
    SourceSummary --> FacesView["Sources Row"]
    Access --> ChannelView["Access Links"]
    Registry["DATA_SYNC_SOURCES"] --> Freshness
    Registry --> FacesView
```

## Integration Guidance

### Producing Synchronization Metadata

Producers should:

- Emit only keys present in `DATA_SYNC_SOURCES` for `DataSync.source`.
- Set `syncedAt` to an ISO instant only after a successful read.
- Use `null` when no successful read has occurred.
- Keep synchronization metadata beside the associated record list when exposing a shared-page response.

### Rendering Source Summaries

Consumers should:

- Use `total` for the overall count.
- Render the supplied `sources` in their given order.
- Use `SOURCES_ROW_FACES` when deciding how many faces to show.
- Calculate the overflow count from the complete total and the visible subset, while guarding against inconsistent upstream values.
- Treat a missing or null `avatarUrl` as a request for a fallback icon or avatar.

### Handling Untrusted Input

When data crosses an API, storage, or host boundary, validate the source before indexing the registry. `isDataSyncSource` is appropriate for checking an unknown `source` value, but it does not validate complete `DataSync`, `DataLiveSources`, or `DataChannel` objects. Full object validation remains the responsibility of the boundary that receives the data.

## Invariants And Edge Cases

- `DataSync.source` must be one of the six keys registered in `DATA_SYNC_SOURCES`.
- `syncedAt: null` means no successful synchronization has been recorded; it should not be rendered as a real timestamp.
- `DataLiveSources.total` may exceed `sources.length` because the array is a visible or best-known subset.
- `PicturedSource.key` is optional, so rendering must not require it as a React key or domain identifier without a fallback strategy.
- `PicturedSource.avatarUrl` may be omitted or explicitly null.
- `DataChannel.href` is a string contract, not proof that the destination exists or is safe to navigate to.
- `SOURCES_ROW_FACES` controls presentation only and must not be used to truncate the underlying source data.

## Scope And Non-Responsibilities

Types Data Sync does not:

- Execute synchronization jobs.
- Fetch records from ClickUp, HubSpot, GitHub, OpenFrame, Stripe, or QuickBooks.
- Persist timestamps or source metadata.
- Parse or compare timestamp freshness.
- Render the source row or access links.
- Authorize access to a `DataChannel` destination.

It supplies the shared vocabulary and compile-time contracts that those other layers use.

## Maintenance Considerations

Adding a synchronization source is a cross-cutting change. Update `DATA_SYNC_SOURCES` first, then review every producer, validator, display path, fixture, and API contract that consumes `DataSyncSource`. Because `DataSyncSource` is derived from the registry, TypeScript will expose many incomplete switch statements or incompatible assignments during compilation.

When changing the shape of `PicturedSource`, `DataLiveSources`, or `DataChannel`, preserve compatibility for server responses and host integrations. In particular, avoid changing the meaning of `null` versus omission without auditing all consumers.

## Summary

Types Data Sync is the shared contract layer for synchronized page data. Its registry and type guard keep source identity consistent, `DataSync` communicates mirror freshness, `PicturedSource` and `DataLiveSources` support compact source summaries, and `DataChannel` exposes documented retrieval paths. Together, these definitions let hosts publish and render synchronization metadata without coupling the UI to any specific synchronization implementation.
