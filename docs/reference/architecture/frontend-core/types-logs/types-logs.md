# Types Logs

The Types Logs module defines the shared TypeScript contracts and presentation metadata used to represent operational log entries and render log lists in the OpenFrame frontend. It is a small, dependency-light type module: it does not fetch, transform, persist, or display logs itself. Instead, it gives data providers and log-list components a common vocabulary for severity, timestamps, optional tool attribution, loading behavior, empty states, and click handling.

The source is [`openframe-frontend-core/src/types/logs.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/logs.types.ts).

## Module Responsibilities

Types Logs has four primary responsibilities:

- Define the normalized `LogEntry` shape consumed by log views.
- Define `LogsListProps`, the configuration contract for a log-list presentation component.
- Restrict log severity to five supported levels through `LogSeverity`.
- Provide stable color and human-readable label mappings for severity indicators.

The module intentionally separates log data from rendering concerns. A producer supplies `LogEntry` values, while a consumer decides how to lay them out, constrain their height, show loading rows, and respond to user interaction.

## Architecture Overview

Types Logs sits at the boundary between log-producing application code and frontend presentation code. The optional `ToolType` association connects a log to the tool that generated or owns it, while the presentation props allow a list component to remain reusable across pages and data sources.

```mermaid
flowchart LR
    Producer["Log Producer"] --> Entry["LogEntry"]
    Tool["ToolType"] --> Entry
    Entry --> List["LogsListProps"]
    List --> View["Log List View"]
    Severity["LogSeverity"] --> Entry
    Severity --> Colors["Severity Colors"]
    Severity --> Labels["Severity Labels"]
    Colors --> View
    Labels --> View
    View --> Handler["Optional Log Click Handler"]
```

## Core Type Definitions

### Log Severity

`LogSeverity` is a string-literal union with five values:

| Value | Display Label | Default Color | Intended Meaning |
| --- | --- | --- | --- |
| `DEBUG` | Debug | `#888888` | Diagnostic detail useful for development or troubleshooting. |
| `INFO` | Info | `#888888` | Normal operational information. |
| `WARNING` | Warning | `#e1b32f` | An unusual condition that may require attention. |
| `ERROR` | Error | `#f36666` | A failed operation or recoverable fault. |
| `CRITICAL` | Critical | `#b43b3b` | A severe failure or condition requiring immediate attention. |

The union prevents unsupported severity values from entering typed frontend code. The color and label records are keyed by the same union, so adding a severity requires updating the type and both mappings together.

### Log Entry

`LogEntry` is the canonical representation of one log item:

```typescript
export interface LogEntry {
  id: string;
  ingestDay: string;
  eventType: string;
  severity: LogSeverity;
  title: string;
  timestamp: string | Date;
  toolType?: ToolType;
  toolIcon?: string;
  message?: string;
  metadata?: Record<string, unknown>;
}
```

#### Required Fields

- `id`: Stable identifier for the entry. It can be used as a React key, a selection target, or a correlation handle.
- `ingestDay`: Day-level ingestion value. The module does not prescribe its serialized format; producers and consumers should agree on a consistent representation.
- `eventType`: Machine-oriented classification of the event.
- `severity`: One of the supported `LogSeverity` values.
- `title`: Short human-readable summary.
- `timestamp`: Event time represented as either an ISO-compatible string or a JavaScript `Date`.

#### Optional Fields

- `toolType`: The related tool, typed through the shared `ToolType` definition from `tool.types.ts`.
- `toolIcon`: An icon identifier or source understood by the consuming view.
- `message`: Additional human-readable detail.
- `metadata`: Extensible structured data. Its values are intentionally `unknown`, requiring consumers to narrow values before use.

The interface supports both compact log rows and richer detail panels. A list can use the required summary fields, while a detail view can additionally inspect `message` and `metadata`.

### Logs List Properties

`LogsListProps` describes the host contract for a log-list component:

```typescript
export interface LogsListProps {
  logs: LogEntry[];
  maxHeight?: string | number;
  showConnector?: boolean;
  onLogClick?: (log: LogEntry) => void;
  loading?: boolean;
  skeletonRows?: number;
  emptyMessage?: string;
  className?: string;
}
```

| Property | Type | Purpose |
| --- | --- | --- |
| `logs` | `LogEntry[]` | Entries to render. An empty array represents an empty result, not an error. |
| `maxHeight` | `string \| number` | Optional height constraint for the list container. The value may follow the host UI convention for CSS-like strings or numeric dimensions. |
| `showConnector` | `boolean` | Controls whether visual connectors are shown between entries, useful for timeline-style layouts. |
| `onLogClick` | `(log: LogEntry) => void` | Optional callback invoked when a user selects an entry. |
| `loading` | `boolean` | Indicates that the list is currently reading log data. |
| `skeletonRows` | `number` | Number of loading rows to draw. It represents the page size or limit read by the host and has a component-defined typical default when omitted. |
| `emptyMessage` | `string` | Optional replacement text for the empty state. |
| `className` | `string` | Optional styling hook passed to the consuming component. |

`LogsListProps` deliberately leaves data retrieval outside the module. This permits the same list contract to work with synchronous fixtures, paginated API responses, streaming updates, or cached state.

### Severity Dot Properties

The source also exports `LogSeverityDotProps`, a discriminated union for a severity indicator:

```typescript
export type LogSeverityDotProps = {
  size?: 'sm' | 'md' | 'lg';
  className?: string;
} & (
  | { severity: LogSeverity; loading?: boolean }
  | { severity?: undefined; loading: true }
);
```

The type supports two valid modes:

1. **Severity mode:** `severity` is present and identifies the dot color. `loading` may optionally also be set.
2. **Loading mode:** `loading: true` is required and `severity` must be omitted. The indicator can then render its own loading form.

This model prevents a caller from accidentally providing an absent severity without explicitly declaring the loading state. `size` supports small, medium, and large presentation variants, while `className` provides an additional styling hook.

## Severity Metadata

### Color Mapping

`LOG_SEVERITY_COLORS` maps every `LogSeverity` to a default hexadecimal color:

```typescript
export const LOG_SEVERITY_COLORS: Record<LogSeverity, string> = {
  DEBUG: '#888888',
  INFO: '#888888',
  WARNING: '#e1b32f',
  ERROR: '#f36666',
  CRITICAL: '#b43b3b',
};
```

Because the mapping uses `Record<LogSeverity, string>`, TypeScript requires an entry for every supported severity. Consumers should use this mapping rather than duplicating severity color decisions in individual views.

### Label Mapping

`LOG_SEVERITY_LABELS` provides display labels while keeping the underlying values stable for APIs and logic:

```typescript
export const LOG_SEVERITY_LABELS: Record<LogSeverity, string> = {
  DEBUG: 'Debug',
  INFO: 'Info',
  WARNING: 'Warning',
  ERROR: 'Error',
  CRITICAL: 'Critical',
};
```

This separation allows a view to use uppercase protocol values for filtering and comparison while showing title-cased text to users.

## Data Flow

A typical log-list flow starts with an external source and ends with a user interaction callback. Types Logs defines the contracts at each handoff but does not implement the source, transport, or rendering operation.

```mermaid
flowchart TD
    Source["Log Source"] --> Normalize["Normalize Source Data"]
    Normalize --> Entries["LogEntry Array"]
    Entries --> Props["Build LogsListProps"]
    Props --> Loading{{"Loading?"}}
    Loading -->|"Yes"| Skeleton["Render Skeleton Rows"]
    Loading -->|"No"| HasLogs{{"Entries Available?"}}
    HasLogs -->|"No"| Empty["Render Empty Message"]
    HasLogs -->|"Yes"| Rows["Render Log Rows"]
    Rows --> SeverityView["Resolve Severity Label and Color"]
    Rows --> OptionalData["Render Optional Message and Metadata"]
    Rows --> Click["Invoke onLogClick When Selected"]
```

## Component Interaction

The following interaction illustrates how a list view can use the contracts without coupling them to a particular data source:

```mermaid
sequenceDiagram
    participant Source as Log Source
    participant Host as Host State
    participant List as Log List View
    participant User as User
    Source->>Host: Return or update log records
    Host->>Host: Normalize records as LogEntry values
    Host->>List: Pass logs and loading state through LogsListProps
    List->>List: Resolve labels and colors from severity mappings
    List-->>User: Render rows, metadata, and optional connectors
    User->>List: Select a log row
    List-->>Host: Call onLogClick with the selected LogEntry
```

## Loading, Empty, and Interactive States

The properties support three common list states:

### Loading State

Set `loading` to `true` while the host is reading records. `skeletonRows` can communicate the expected page size to the list so the layout reserves an appropriate amount of space. For severity dots, use the loading branch of `LogSeverityDotProps` when no actual severity is available yet.

### Empty State

Pass an empty `logs` array after a successful read with no matching records. `emptyMessage` can provide context such as a filter-specific message. An empty array should not be used to imply that the request is still loading; use `loading` for that distinction.

### Interactive State

Provide `onLogClick` when a row should open a detail view, apply a selection, or trigger another host-owned action. The callback receives the complete `LogEntry`, including optional metadata, so the host does not need to reconstruct the selected record from a row index.

## Usage Pattern

A consumer can assemble the module contracts as follows:

```typescript
import {
  LOG_SEVERITY_COLORS,
  LOG_SEVERITY_LABELS,
  type LogEntry,
  type LogsListProps,
} from '../types/logs.types';

const logs: LogEntry[] = [
  {
    id: 'log-42',
    ingestDay: '2025-01-15',
    eventType: 'device.sync.failed',
    severity: 'ERROR',
    title: 'Device synchronization failed',
    timestamp: '2025-01-15T12:30:00Z',
    message: 'The device did not respond before the timeout.',
    metadata: { deviceId: 'device-42', retryable: true },
  },
];

const props: LogsListProps = {
  logs,
  showConnector: true,
  onLogClick: (log) => openLogDetails(log.id),
};

const severityLabel = LOG_SEVERITY_LABELS[logs[0].severity];
const severityColor = LOG_SEVERITY_COLORS[logs[0].severity];
```

The import path in an application depends on its configured package entry point. The example uses the source-relative path to show the relationship between the contracts and the source file; consumers should prefer the package's public export when one is configured.

## Design Considerations

### Timestamp Flexibility

`timestamp` accepts both `string` and `Date` to accommodate API payloads and already-parsed client state. A renderer should normalize the value before formatting and should avoid assuming that every string has already been converted to a local timezone.

### Extensible Metadata

`metadata` is a `Record<string, unknown>` rather than an untyped object. This preserves forward compatibility for event-specific fields while requiring consumers to validate or narrow values before displaying or calculating with them.

### Tool Attribution

`toolType` and `toolIcon` are optional because not every event originates from a known tool. Consumers should render tool context only when present and should not infer a tool from the event title.

### Severity Accessibility

The color mapping is a visual aid, not a complete semantic description. Log views should also expose the label from `LOG_SEVERITY_LABELS` so severity is understandable without relying on color alone.

### Consistent Mapping Updates

When introducing a new severity, update all of the following as one change:

1. The `LogSeverity` union.
2. `LOG_SEVERITY_COLORS`.
3. `LOG_SEVERITY_LABELS`.
4. Any filtering, rendering, or validation code that assumes the existing severity set.

## Operational Boundaries

Types Logs does not define:

- API endpoints or query parameters.
- Log persistence or ingestion behavior.
- Pagination or cursor mechanics.
- Timestamp formatting or timezone policy.
- Severity filtering logic.
- Tool icon loading.
- A concrete list, row, or detail component.

Those concerns belong to the consuming application and its data or presentation layers. Types Logs provides the stable contracts needed to connect those layers without imposing their implementation.

## Source Reference

For the authoritative definitions, see [`openframe-frontend-core/src/types/logs.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/logs.types.ts) in the OpenFrame OSS Library repository.
