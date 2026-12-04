# Types Logs

The Types Logs module defines the shared TypeScript contracts and presentation metadata used to represent operational log entries and render collections of logs in the OpenFrame frontend. It is a small, dependency-light module: it describes the shape of log data, the props accepted by a logs-list presentation component, severity-specific visual mappings, and the loading-state contract for severity indicators.

The module contains two primary interfaces, one severity union, one loading-aware display prop type, and two severity lookup records. It does not fetch, persist, transform, or render logs by itself.

## Module Scope

The Types Logs module is located in `openframe-frontend-core/src/types/logs.types.ts` and publishes the following symbols:

| Symbol | Kind | Responsibility |
| --- | --- | --- |
| `LogSeverity` | String union | Restricts severity values to `DEBUG`, `INFO`, `WARNING`, `ERROR`, and `CRITICAL`. |
| `LogEntry` | Interface | Describes one normalized log event. |
| `LogsListProps` | Interface | Describes the data, behavior, and visual options for a logs-list component. |
| `LogSeverityDotProps` | Discriminated union type | Describes a severity dot in either a normal or loading state. |
| `LOG_SEVERITY_COLORS` | Constant record | Maps each severity to a display color. |
| `LOG_SEVERITY_LABELS` | Constant record | Maps each severity to a human-readable label. |

## Architecture Overview

Types Logs sits at the boundary between log-producing application code and reusable frontend presentation code. Producers supply normalized `LogEntry` values. A host component supplies those entries and display controls through `LogsListProps`. A logs-list implementation can then use the severity records and `LogSeverityDotProps` to render consistent indicators.

```mermaid
flowchart LR
    Producer["Log Data Producer"] --> Normalized["LogEntry"]
    Normalized --> ListProps["LogsListProps"]
    ListProps --> LogList["Logs List Component"]
    LogList --> SeverityDot["Severity Dot"]
    SeverityDot --> DotProps["LogSeverityDotProps"]
    DotProps --> ColorMap["LOG_SEVERITY_COLORS"]
    DotProps --> LabelMap["LOG_SEVERITY_LABELS"]
    LogList --> Consumer["User Interaction Consumer"]
```

The module deliberately separates data from presentation concerns:

- `LogEntry` carries event identity, classification, time, optional tool context, and optional diagnostic data.
- `LogsListProps` carries the collection and host-controlled behavior such as loading, empty-state text, sizing, and click handling.
- `LOG_SEVERITY_COLORS` and `LOG_SEVERITY_LABELS` provide stable display metadata without duplicating mappings in components.
- `LogSeverityDotProps` models the exceptional loading state without requiring a fabricated severity value.

## Log Entry Model

`LogEntry` represents one log event after it has been normalized for frontend use.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable identifier for the entry. Suitable for list keys and event selection. |
| `ingestDay` | `string` | Yes | Day associated with ingestion. The type intentionally leaves formatting to the producer and consumer. |
| `eventType` | `string` | Yes | Application- or integration-defined event classification. |
| `severity` | `LogSeverity` | Yes | One of the five supported severity levels. |
| `title` | `string` | Yes | Short, human-readable summary. |
| `timestamp` | `string \| Date` | Yes | Event time represented as a serialized string or a JavaScript `Date`. |
| `toolType` | `ToolType` | No | Optional tool classification imported from the sibling tool type definitions. |
| `toolIcon` | `string` | No | Optional icon identifier, name, or resource reference selected by the host application. |
| `message` | `string` | No | Optional detailed event message. |
| `metadata` | `Record<string, unknown>` | No | Optional extensible diagnostic or integration-specific fields. |

### Required And Optional Data

The required fields establish the minimum information needed to identify, classify, display, and order an event. Optional fields allow callers to enrich a log without forcing every producer to provide tool information or a detailed payload.

`metadata` is intentionally open-ended. Consumers should treat its values as unknown and validate or narrow them before using them as a specific type. This prevents the shared contract from coupling the logs UI to one producer's payload schema.

### Timestamp Handling

The `timestamp` field accepts either a string or a `Date`. This supports both API-facing data, which commonly arrives serialized, and already-parsed data used inside browser components. A renderer should normalize the value at its formatting boundary and should not assume that every string uses the same display format.

`ingestDay` is separate from `timestamp`. The former identifies the ingestion-day grouping or partitioning context, while the latter identifies the event's precise time. Keeping both fields allows a consumer to group records without deriving a day from a potentially timezone-sensitive timestamp.

## Severity Model

`LogSeverity` is a closed union:

```typescript
type LogSeverity = 'DEBUG' | 'INFO' | 'WARNING' | 'ERROR' | 'CRITICAL';
```

The union provides compile-time protection against unsupported severity values and gives downstream components an exhaustive set for rendering, filtering, and accessibility labels.

### Severity Display Metadata

The module exports two complete records keyed by `LogSeverity`:

| Severity | Label | Color |
| --- | --- | --- |
| `DEBUG` | Debug | `#888888` |
| `INFO` | Info | `#888888` |
| `WARNING` | Warning | `#e1b32f` |
| `ERROR` | Error | `#f36666` |
| `CRITICAL` | Critical | `#b43b3b` |

Both records are typed as `Record<LogSeverity, string>`. This ensures that every supported severity has a color and label, and that adding a new severity requires updating both mappings at compile time.

The shared color values are presentation defaults, not semantic authorization or alerting rules. A consumer may apply design-system treatment around them, but should preserve the distinction between warning, error, and critical states when presenting logs.

## Logs List Contract

`LogsListProps` defines the host-to-list boundary:

| Property | Type | Required | Behavior |
| --- | --- | --- | --- |
| `logs` | `LogEntry[]` | Yes | Entries displayed by the list. |
| `maxHeight` | `string \| number` | No | Maximum list height. A string can represent a CSS value; a number can be interpreted by the component according to its styling conventions. |
| `showConnector` | `boolean` | No | Enables or disables visual connectors between log items. |
| `onLogClick` | `(log: LogEntry) => void` | No | Callback invoked when a user selects a log entry. |
| `loading` | `boolean` | No | Indicates that the list is waiting for log data. |
| `skeletonRows` | `number` | No | Number of placeholder rows drawn during loading. The host-provided page size or limit is the intended value; the component may use its typical count when omitted. |
| `emptyMessage` | `string` | No | Custom message shown when there are no logs. |
| `className` | `string` | No | Optional styling hook for the list container. |

The list contract keeps loading and empty states separate. An empty `logs` array can mean that a query completed successfully with no results, while `loading` indicates that the result is not ready. Consumers should avoid showing the empty message while loading unless that behavior is explicitly intended.

## Severity Dot States

`LogSeverityDotProps` uses a discriminated union to represent two valid states:

```typescript
type LogSeverityDotProps = {
  size?: 'sm' | 'md' | 'lg';
  className?: string;
} & (
  | { severity: LogSeverity; loading?: boolean }
  | { severity?: undefined; loading: true }
);
```

The normal state supplies a `severity`. The loading state sets `loading: true` and does not require a severity. This allows the indicator to draw its own loading form instead of pretending that an in-flight row has a meaningful severity.

```mermaid
stateDiagram-v2
    [*] --> Normal
    [*] --> Loading
    Normal --> Normal: Severity supplied
    Loading --> Loading: Loading form displayed
    Normal --> [*]
    Loading --> [*]
```

A consumer should select the rendering branch from the loading discriminator first. When the indicator is not loading, it can safely use `severity` to read the color and label maps.

## Data Flow

The module participates in a read-and-render flow rather than owning the read operation.

```mermaid
flowchart TD
    Source["Log Source"] --> Adapter["Application Adapter"]
    Adapter --> Entry["Normalized LogEntry"]
    Entry --> Collection["logs: LogEntry[]"]
    Collection --> LoadingCheck{{"Data Ready?"}}
    LoadingCheck -->|"No"| Skeleton["Render skeletonRows"]
    LoadingCheck -->|"Yes"| EmptyCheck{{"Any Entries?"}}
    EmptyCheck -->|"No"| Empty["Render emptyMessage"]
    EmptyCheck -->|"Yes"| Rows["Render log rows"]
    Rows --> Severity["Resolve severity label and color"]
    Rows --> Timestamp["Format timestamp"]
    Rows --> Metadata["Optionally inspect metadata"]
```

The adapter is responsible for translating API, event-stream, or storage-specific records into `LogEntry`. The list component is responsible for layout and interaction. Types Logs supplies the compile-time agreement between those layers.

## Component Interaction

A typical list interaction uses the following sequence:

```mermaid
sequenceDiagram
    participant Host as Host Component
    participant List as Logs List
    participant Dot as Severity Dot
    participant User as User
    Host->>List: Provide logs and display props
    List->>Dot: Provide severity or loading state
    Dot-->>List: Render mapped visual state
    List-->>User: Display title, time, and severity
    User->>List: Select a log row
    List->>Host: Invoke onLogClick with LogEntry
```

`onLogClick` receives the complete entry rather than only its identifier. This lets the host open a detail view, route to a related tool, or inspect `metadata` without making the list component aware of navigation or domain-specific behavior.

## Rendering And State Process

A logs-list implementation can follow this process:

1. Read `loading` and, when true, render the requested number of skeleton rows.
2. When loading is false, inspect `logs`.
3. If the collection is empty, render `emptyMessage` or the component's default empty-state copy.
4. For each entry, render the title and timestamp, then use `severity` with `LOG_SEVERITY_COLORS` and `LOG_SEVERITY_LABELS`.
5. Include optional tool context when `toolType` or `toolIcon` is present.
6. Expose `message` and `metadata` only where the surrounding product experience needs additional detail.
7. If a row is selected and `onLogClick` exists, pass the original `LogEntry` to the callback.
8. Apply `maxHeight`, `showConnector`, and `className` as presentation options.

This sequence keeps state decisions at the list boundary and keeps individual entries immutable from the type system's perspective.

## Dependency Boundaries

The source imports `ToolType` from `./tool.types`. That dependency enriches an entry with tool-specific context but does not alter the core log contract. The module otherwise relies on TypeScript built-in types and has no runtime service, storage, network, or framework dependency.

```mermaid
flowchart LR
    ToolTypes["Sibling Tool Types"] --> LogEntry["LogEntry"]
    LogEntry --> LogsProps["LogsListProps"]
    LogsProps --> Frontend["Frontend Feature or Component"]
    SeverityTypes["LogSeverity and Display Maps"] --> Frontend
```

The module should remain independent of API clients and UI implementations. Those layers may depend on it, but the shared types should not depend on a specific transport or component library.

## Usage Pattern

The following example shows the intended contract without coupling it to a particular component implementation:

```typescript
import type { LogEntry, LogsListProps } from './types/logs.types';

const logs: LogEntry[] = [
  {
    id: 'log-123',
    ingestDay: '2026-01-15',
    eventType: 'device.sync.completed',
    severity: 'INFO',
    title: 'Device synchronization completed',
    timestamp: '2026-01-15T10:30:00.000Z',
    message: 'The device reported a successful synchronization.',
    metadata: { deviceId: 'device-42' },
  },
];

const props: LogsListProps = {
  logs,
  loading: false,
  showConnector: true,
  onLogClick: (log) => {
    console.log(log.id);
  },
};
```

The example illustrates that producers may provide serialized timestamps and arbitrary metadata while still satisfying the shared contract.

## Extension Guidance

When extending the module:

- Add a new severity only when the product semantics, color mapping, and accessible label are defined together.
- Update every `Record<LogSeverity, string>` when extending `LogSeverity`; the compiler should identify incomplete mappings.
- Keep transport-specific response fields outside `LogEntry` unless they are needed by multiple frontend consumers.
- Prefer adding a narrowly named optional field over widening an existing field to an unrelated union.
- Preserve the loading distinction in `LogSeverityDotProps`; do not use a fake severity such as `LOADING` unless the domain explicitly defines it as a real severity.
- Keep timestamp parsing and localization in the rendering or formatting layer rather than changing the shared field into one preferred runtime representation.

## Operational Considerations

`metadata` can contain sensitive or high-volume values. Components should avoid rendering it indiscriminately and should apply the same redaction and access rules used by the source system. The type accepts unknown values for flexibility, not as an instruction to expose all fields.

Severity colors communicate status but should not be the only accessibility signal. Labels, text, icons, or other semantic cues should accompany color-based indicators where the consuming component supports them.

## Summary

Types Logs provides a stable frontend vocabulary for operational log data:

- `LogEntry` normalizes identity, timing, severity, tool context, and optional detail.
- `LogsListProps` gives a reusable list host control over data, loading, empty, sizing, and interaction behavior.
- `LogSeverityDotProps` models normal and loading indicator states safely.
- The severity color and label records centralize consistent display metadata.

The module is intentionally a contract layer. Data acquisition, normalization, rendering, navigation, and persistence remain responsibilities of the modules that consume these types.
