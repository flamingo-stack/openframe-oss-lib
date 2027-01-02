# Data Loki

The Data Loki module is the OpenFrame OSS Library integration for querying and writing structured log data in Grafana Loki. It provides a conditional Spring Boot configuration, a small LogQL escaping utility, a Loki HTTP client, and a repository for tool-event reads and writes.

The module is published as `com.openframe.oss:openframe-data-loki` at version `7.3.41`. It is used alongside the API and stream-processing modules: stream handlers can persist tool events, while API services can retrieve log details through the repository abstraction.

## Responsibilities

Data Loki has four primary responsibilities:

- Configure the Loki integration only when `openframe.loki.enabled=true`.
- Build outbound Loki requests with connection and read timeouts.
- Escape untrusted values before placing them in LogQL stream selectors or regular-expression filters.
- Represent and persist structured tool-event data, including tenant, device, execution, severity, and organization context.

## Architecture Overview

```mermaid
flowchart LR
    Config["LokiConfig"] --> Properties["LokiProperties"]
    Config --> Client["LokiClient"]
    Config --> Repository["LokiLogEventRepository"]
    Repository --> Client
    Client --> Loki["Loki Gateway"]
    Query["LogQL Query Input"] --> LogQl["LogQl Escaping"]
    LogQl --> Client
    Event["LokiLogEvent"] --> Repository
    Stream["Stream Event Handler"] --> Repository
    Api["API Log Details Service"] --> Repository
```

`LokiConfig` is the composition root. It creates a general-purpose `LokiClient` and a second client-backed `LokiLogEventRepository`. Both clients target the configured Loki base URL, but the repository client uses the shorter tool-event timeout.

## Component Responsibilities

### LogQL Safety

[`LogQl`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/client/LogQl.java) is a stateless utility for handling values that originate outside the query implementation. Its `quote` method creates a double-quoted LogQL string literal using Go-style escaping for quotes, backslashes, control characters, and common whitespace characters. Its `regexLiteral` method escapes RE2 metacharacters so a value is matched literally rather than interpreted as a pattern.

The two operations have distinct purposes:

- Use `quote` when a value is inserted as a LogQL string literal.
- Use `regexLiteral` when a value is used as a regular-expression pattern, then pass the resulting pattern through `quote` when it is inserted into the query.

This boundary is important for tenant isolation. A quote or selector character supplied by a caller must not be able to widen a query to another tenant's streams.

### Spring Boot Configuration

[`LokiConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiConfig.java) is enabled only when the `openframe.loki.enabled` property is `true`. It enables [`LokiProperties`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiProperties.java) and exposes two beans:

- `LokiClient`, configured with the normal Loki read timeout.
- `LokiLogEventRepository`, configured with the tool-event read timeout.

The configuration reuses an available Spring `RestClient.Builder`, preserving the application's standard outbound HTTP observation when one is present. It applies the configured base URL and creates a request factory with the configured connect and read timeouts. If Loki is enabled without a non-blank URL, startup fails with a clear configuration assertion.

### Loki Client

[`LokiClient`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/client/LokiClient.java) is the HTTP boundary for Loki operations. It sends queries and pushes through Spring's `RestClient`, enforces the configured maximum query response size where supported by Loki, and translates rejected or failed operations into module-specific exceptions.

The client distinguishes query and push failures from query rejection, allowing callers to handle an invalid or disallowed request differently from a transport or server failure. The client also maps Loki log entries into the module's log model for repository consumers.

### Tool-Event Repository

[`LokiLogEventRepository`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEventRepository.java) provides the tool-event-oriented persistence boundary. It uses a `LokiClient` and JSON mapping to write events and locate a specific event when the application requests tool-event details. Its separate client timeout keeps opening an individual event from waiting as long as broad, user-facing log queries.

The repository is designed to work with the broader tool-event flow. Current code also indicates a dual-storage path in which tool events can be written to Loki and Cassandra, with event-detail reads selected according to the surrounding application configuration. Data Loki itself owns the Loki side of that boundary.

### Tool-Event Data Model

[`LokiLogEvent`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEvent.java) is a Jackson-compatible DTO with builder, getter, setter, no-argument, and all-argument support. It is tolerant of unknown JSON fields and omits null properties during serialization.

The model carries the following groups of data:

| Group | Fields |
| --- | --- |
| Identity and tenancy | `tenantId`, `organizationId`, `organizationName` |
| Tool event identity | `toolType`, `eventType`, `toolEventId`, `ingestDay` |
| Event content | `eventTimestamp`, `severity`, `message`, `details` |
| Actor and device context | `userId`, `deviceId`, `hostname`, `nickname` |
| Execution context | `executionSource`, `scriptCreationSource` |

## Configuration

All settings use the `openframe.loki` prefix. The prefix intentionally differs from the common `loki` namespace because OSS deployments may already use `loki.url` for a Logback push appender.

| Property | Default | Description |
| --- | --- | --- |
| `openframe.loki.enabled` | `false` | Activates the Data Loki beans when set to `true`. |
| `openframe.loki.url` | None | Base URL of the Loki gateway. Required when the integration is enabled. |
| `openframe.loki.max-query-bytes-read` | Empty | Optional per-request query byte ceiling sent to Loki. It can lower Loki's limit but cannot raise it. |
| `openframe.loki.connect-timeout` | `2s` | Maximum time to establish an HTTP connection. |
| `openframe.loki.read-timeout` | `30s` | Maximum duration for a normal query or push request. |
| `openframe.loki.tool-event-read-timeout` | `10s` | Maximum duration for a tool-event push or single-event lookup. |

The query byte ceiling is measured against the streams selected before a `machine_id` filter is applied. Consequently, narrowing to one device does not necessarily reduce the cost measured for the selected tenant streams. Loki must have per-request limits enabled for the header to take effect; an empty value omits the header.

A representative configuration is:

```yaml
openframe:
  loki:
    enabled: true
    url: http://loki.internal.openframe.ai:80
    max-query-bytes-read: 5GB
    connect-timeout: 2s
    read-timeout: 30s
    tool-event-read-timeout: 10s
```

## Request and Data Flow

```mermaid
sequenceDiagram
    participant Caller as "API or Stream Handler"
    participant Repo as "LokiLogEventRepository"
    participant Client as "LokiClient"
    participant Escape as "LogQl"
    participant Gateway as "Loki Gateway"

    Caller->>Repo: Save or find tool event
    Repo->>Escape: Escape tenant and event values
    Escape-->>Repo: Safe LogQL literals
    Repo->>Client: Execute query or push
    Client->>Gateway: HTTP request with timeout and limits
    Gateway-->>Client: Loki response
    Client-->>Repo: Mapped log entry or result
    Repo-->>Caller: Tool-event result
```

For a query, the safe construction order is to escape each untrusted value first, assemble the selector and filters, and then let `LokiClient` perform the request. For a push, `LokiLogEvent` supplies the structured event payload and the repository delegates transport behavior to the client.

## Failure and Timeout Behavior

The module has several deliberate failure boundaries:

1. **Disabled integration:** With the enabled property absent or false, `LokiConfig` contributes no Loki beans.
2. **Invalid enabled configuration:** An enabled integration without a URL fails during bean creation rather than failing later on the first request.
3. **Connection timeout:** A Loki endpoint that cannot be reached within `connect-timeout` fails promptly.
4. **Normal request timeout:** Broad user-facing queries and ordinary pushes are bounded by `read-timeout`.
5. **Tool-event timeout:** Individual tool-event operations use the shorter `tool-event-read-timeout`.
6. **Loki rejection:** A request rejected by Loki is surfaced separately from a general query failure, allowing callers to distinguish request policy or validity problems from transport failures.

## Integration Boundaries

Data Loki is a library module rather than a standalone service. The surrounding application supplies the Spring Boot runtime, the optional observed `RestClient.Builder`, and the Loki gateway endpoint.

The module participates in these repository-level flows:

- The stream-processing layer can hand tool events to the repository after consuming event messages.
- API services can use the repository to resolve log details for a device or tool event.
- Cassandra-backed persistence may coexist with Loki for tool-event durability and detail lookup, with the application selecting the appropriate source.
- Loki remains the external log-query and log-ingest system; Data Loki does not provision Loki or define its server-side retention policy.

## Testing and Maintenance Notes

The code graph identifies configuration, client, repository, and integration tests covering the Loki wiring and tool-event behavior. Changes to query construction should preserve the `LogQl` escaping boundary, and changes to timeout or response-size behavior should be tested at the HTTP-client boundary.

When adding a new query filter:

1. Identify whether the value is a LogQL string or an RE2 pattern.
2. Route the value through `LogQl.quote` or `LogQl.regexLiteral` as appropriate.
3. Keep tenant selectors constrained by escaped values.
4. Preserve the distinction between the normal read timeout and the tool-event timeout.
5. Verify both successful responses and Loki rejection or transport failures.

## Published Artifact and Consumers

Data Loki is part of the `com.openframe.oss` Maven publication at version `7.3.41`. The repository ecosystem records the OpenFrame OSS Tenant as a downstream consumer of the library's Maven artifacts. The ecosystem snapshot has partial coverage, so the recorded consumer list should not be treated as an exhaustive statement about every deployment.

## Source Files

- [`LogQl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/client/LogQl.java)
- [`LokiConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiConfig.java)
- [`LokiProperties.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiProperties.java)
- [`LokiLogEvent.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEvent.java)
- [`LokiClient.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/client/LokiClient.java)
- [`LokiLogEventRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEventRepository.java)
