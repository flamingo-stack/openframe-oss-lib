# Data Loki

The Data Loki module provides the OpenFrame integration with Grafana Loki for storing and retrieving tool-event logs. It is a Spring Boot library that assembles configuration properties, an HTTP client, LogQL escaping utilities, and a serialized event model into a tenant-aware logging path.

The module publishes as `com.openframe.oss:openframe-data-loki:7.3.41`.

## Purpose and Scope

Data Loki is responsible for four related concerns:

- Building safe LogQL string literals from untrusted tenant, tool, and event identifiers.
- Creating a configured Loki HTTP client with connection, read, and per-query limits.
- Serializing tool events into Loki log lines and reconstructing them from ordered records.
- Registering the Loki integration only when `openframe.loki.enabled` is `true`.

It is not a general-purpose Loki query service. Its repository API is specialized for tool events, while the lower-level client exposes range queries and pushes for the surrounding OpenFrame services.

## Architecture Overview

```mermaid
flowchart LR
    App["OpenFrame application"] --> Config["LokiConfig"]
    Properties["openframe.loki properties"] --> Config
    Config --> Client["LokiClient"]
    Config --> Repository["LokiLogEventRepository"]
    Repository --> Query["LogQl"]
    Repository --> Client
    Client --> Http["Loki HTTP API"]
    Repository --> Event["LokiLogEvent"]
```

`LokiConfig` creates the shared client and the tool-event repository. `LokiLogEventRepository` converts domain events into Loki labels, metadata, and JSON lines. `LokiClient` performs HTTP operations and normalizes Loki responses. `LogQl` prevents untrusted values from changing stream selectors or pipeline expressions.

## Main Data Flow

### Writing a Tool Event

```mermaid
sequenceDiagram
    participant Service as "OpenFrame service"
    participant Repo as "LokiLogEventRepository"
    participant Client as "LokiClient"
    participant Loki as "Loki gateway"

    Service->>Repo: save(event)
    Repo->>Repo: Serialize event as JSON
    Repo->>Repo: Split lines over 256 KiB when needed
    Repo->>Client: push(labels, timestamp, line, metadata)
    Client->>Loki: POST push request
    Loki-->>Client: Success or error
    Client-->>Repo: Return or throw translated exception
    Repo-->>Service: Complete save
```

Each event uses the fixed `job=tool-events` label plus `tenant_id` and `tool_type`. The event timestamp, supplied in milliseconds by `LokiLogEvent`, is converted to nanoseconds for Loki. Large JSON lines are split into UTF-8-safe parts, with `part` and `parts` metadata allowing later reconstruction.

### Reading a Tool Event

```mermaid
sequenceDiagram
    participant Service as "OpenFrame service"
    participant Repo as "LokiLogEventRepository"
    participant Client as "LokiClient"
    participant Loki as "Loki gateway"

    Service->>Repo: find(tenant, tool, timestamp, eventId)
    Repo->>Repo: Quote all selector and filter values
    Repo->>Client: queryRange(LogQL, narrow time window, tenant actor)
    Client->>Loki: Query range request
    Loki-->>Client: Streams and values
    Client->>Client: Flatten, sort, and limit entries
    Client-->>Repo: Ordered Loki entries
    Repo->>Repo: Collect and validate all parts
    Repo-->>Service: Event or empty result
```

The repository queries a very narrow timestamp range and requests four records at a time. If an event is split, it follows the returned records until all parts are collected. Missing parts result in an empty optional and a warning rather than a partially reconstructed event.

## Configuration

Configuration is bound under `openframe.loki`, deliberately separate from the `loki.url` setting used by the Logback push appender. The integration is inactive by default because the configuration class is conditional on `openframe.loki.enabled=true`.

| Property | Default | Description |
| --- | --- | --- |
| `openframe.loki.enabled` | `false` | Enables the Spring beans for the Loki client and repository. |
| `openframe.loki.url` | none | Required base URL of the Loki gateway when enabled. |
| `openframe.loki.max-query-bytes-read` | empty | Optional per-request Loki query limit, such as `5GB`. |
| `openframe.loki.connect-timeout` | `2s` | Maximum time to establish an HTTP connection. |
| `openframe.loki.read-timeout` | `30s` | Maximum duration for normal query and push requests. |
| `openframe.loki.tool-event-read-timeout` | `10s` | Shorter timeout used by tool-event pushes and lookups. |

The client sends `X-Loki-Query-Limits` only when `maxQueryBytesRead` is nonblank. Loki may lower the effective limit, but the client-side value cannot raise Loki's own configured limits. The tool-event client uses its shorter timeout so an event lookup does not hold a user-facing request while Loki is slow.

## Component Responsibilities

The implementation is documented in focused component pages:

- [LogQL Safety](logql-safety.md) — escaping for LogQL string literals and literal RE2 patterns.
- [Loki Configuration](loki-configuration.md) — conditional Spring Boot activation, property binding, and HTTP client construction.
- [Tool Event Storage](tool-event-storage.md) — the serialized `LokiLogEvent` data contract and its relationship to Loki persistence.

### LogQL Safety

`LogQl` has two distinct escaping operations:

- `quote(String)` creates a double-quoted LogQL string literal and escapes quotes, backslashes, control characters, and DEL using Go-compatible escaping.
- `regexLiteral(String)` escapes RE2 metacharacters for literal pattern matching. Its result is a pattern and should itself be passed through `quote` when embedded in a LogQL string literal.

The repository uses `quote` for every tenant, tool type, and event identifier placed in a query. This is a tenant-isolation boundary: an unescaped quote could otherwise widen the stream selector.

### Loki HTTP Client

`LokiClient` adapts Spring's `RestClient` to the Loki HTTP API. It supports range queries and pushes, applies an optional per-request query limit, and translates transport and HTTP failures into domain-specific Loki exceptions.

For query responses, it accepts only the `streams` result type, ignores malformed values that do not contain a timestamp and line, sorts labels deterministically, and orders entries by timestamp and direction. Equal timestamps are further ordered by labels and line, making repeated reads stable.

HTTP 4xx query responses become rejected-query exceptions, signaling that retrying the same request is inappropriate. Other HTTP failures become ordinary query exceptions. Pushes distinguish bad-request rejection from other push failures, and response bodies are abbreviated to keep exception messages bounded.

### Tool-Event Repository

`LokiLogEventRepository` maps a `LokiLogEvent` to a Loki stream:

- `job` is always `tool-events`.
- `tenant_id` identifies the tenant stream.
- `tool_type` identifies the tool family.
- `tool_event_id` is stored as structured metadata for lookup.
- Multi-part events additionally carry zero-based `part` and total `parts` metadata.

The JSON line contains the complete event object. The repository uses a dedicated Jackson mapper, omits null fields, tolerates unknown fields while reading, and treats an unreadable line as a query failure. UTF-8 splitting backs off over continuation bytes so a part does not cut through a multi-byte character.

## Failure and Consistency Behavior

- Enabling the module without `openframe.loki.url` fails startup through an assertion in `LokiConfig`.
- A failed query or push is surfaced as a Loki-specific runtime exception with a bounded response-body message.
- A query rejected by Loki is not silently retried.
- A missing or incomplete set of event parts returns `Optional.empty()` and emits a warning; callers never receive a truncated event as if it were complete.
- Query results are deterministic for equal timestamps because labels and lines provide tie breakers.
- The per-request query-byte limit is measured over streams selected before later line filters, so narrowing by `machine_id` does not necessarily reduce the metered stream volume.

## Integration Boundaries

Data Loki is a library consumed by OpenFrame services rather than a standalone process. It relies on Spring Boot's `RestClient.Builder` when available, Spring HTTP client timeout support, Jackson for event serialization, and Loki's query and push APIs at runtime. The module's external dependency is the Loki gateway configured by the host application.

The broader event-processing path can hand tool events to a Loki-specific handler in the stream service, while API-facing services can use the repository to retrieve an event by tenant, tool type, timestamp, and event ID. Those neighboring modules are outside this module's source boundary; this document describes only the Data Loki contract they consume.

## Source Map

- [`LogQl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/client/LogQl.java) — LogQL and RE2 escaping.
- [`LokiConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiConfig.java) — Conditional Spring configuration and client construction.
- [`LokiProperties.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiProperties.java) — Bound connection and timeout properties.
- [`LokiLogEvent.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEvent.java) — Serializable tool-event model.

## Operational Guidance

Use the normal `read-timeout` for interactive Loki operations and retain the shorter `tool-event-read-timeout` for event-specific operations. Set `max-query-bytes-read` when tenant-facing queries need an explicit per-request ceiling. Keep tenant and tool identifiers flowing through `LogQl.quote`; do not concatenate raw user-controlled values into LogQL.

When diagnosing incomplete events, inspect the `tool_event_id`, `part`, and `parts` metadata in Loki. A successful response containing only some parts is intentionally treated as unavailable by the repository to preserve event integrity.
