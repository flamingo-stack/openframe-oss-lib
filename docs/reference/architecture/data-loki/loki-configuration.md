# Loki Configuration

The Loki Configuration module wires the OpenFrame Loki integration into a Spring Boot application. It binds connection and request-limit settings under `openframe.loki`, conditionally creates the Loki client when integration is enabled, and exposes a tool-event repository backed by that client.

The module is part of the `openframe-data-loki` library, published as `com.openframe.oss:openframe-data-loki` version `7.3.41`. It is configuration and dependency-injection glue: query construction, response handling, and tool-event persistence are implemented by the collaborating Loki client and repository components.

## Responsibilities

The module has two cooperating configuration components:

- **LokiConfig** conditionally activates the integration and creates the HTTP-backed Loki client and tool-event repository beans.
- **LokiProperties** defines and binds the `openframe.loki` configuration namespace, including enablement, endpoint, timeout, and per-query read-limit settings.

The configuration deliberately uses `openframe.loki` rather than `loki`. The latter is reserved by OSS deployments for the Logback Loki push appender, so the separate namespace prevents application-client settings from colliding with logging-appender settings.

## Architecture Overview

```mermaid
flowchart TD
    Application["Spring Boot Application"] --> Condition{{"openframe.loki.enabled = true?"}}
    Condition -->|"No"| Disabled["Loki integration not created"]
    Condition -->|"Yes"| Properties["LokiProperties\nopenframe.loki"]
    Properties --> Config["LokiConfig"]
    Config --> Builder["RestClient.Builder\nObjectProvider"]
    Config --> Settings["HttpClientSettings\nconnect and read timeouts"]
    Builder --> RestClient["RestClient\nbase URL and request factory"]
    Settings --> RestClient
    RestClient --> LokiClient["LokiClient"]
    LokiClient --> ClientBean["LokiClient bean"]
    LokiClient --> EventRepository["LokiLogEventRepository bean"]
```

`LokiConfig` obtains the application’s auto-configured `RestClient.Builder` when one is available. If no builder is available, it falls back to `RestClient.builder()`. The resulting client uses the configured Loki URL and a request factory built from the configured connection and read timeouts.

## Component Responsibilities

### LokiConfig

`LokiConfig` is a Spring `@Configuration` class with two activation-related annotations:

- `@ConditionalOnProperty(name = "openframe.loki.enabled", havingValue = "true")` prevents the configuration from contributing beans unless Loki is explicitly enabled.
- `@EnableConfigurationProperties(LokiProperties.class)` enables binding of `openframe.loki.*` settings into `LokiProperties`.

When active, it declares two beans:

1. `LokiClient lokiClient(...)` creates the general-purpose Loki client using `readTimeout`.
2. `LokiLogEventRepository lokiLogEventRepository(...)` creates a repository using a Loki client configured with the shorter `toolEventReadTimeout`.

Both bean methods delegate to the same private factory method. This keeps URL validation, HTTP-client construction, and query-size configuration consistent while allowing different read-timeout policies for ordinary requests and tool-event operations.

Before constructing a client, the factory validates that `openframe.loki.url` contains text. If Loki is enabled without a URL, startup fails with the message `openframe.loki.url must be set when openframe.loki.enabled=true`.

Source: [LokiConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiConfig.java)

### LokiProperties

`LokiProperties` is a Lombok data class bound with `@ConfigurationProperties(prefix = "openframe.loki")`. Spring Boot converts configuration values into the declared Java types, including `Duration` values such as `2s`, `30s`, and `10s`.

The class provides the following settings:

| Property | Type | Default | Purpose |
| --- | --- | --- | --- |
| `openframe.loki.enabled` | Boolean | `false` | Enables conditional creation of Loki integration beans. |
| `openframe.loki.url` | String | None | Base URL of the Loki gateway. Required when enabled. |
| `openframe.loki.max-query-bytes-read` | String | Empty | Optional per-request query read ceiling, for example `5GB`. |
| `openframe.loki.connect-timeout` | Duration | `2s` | Maximum time used to establish the HTTP connection. |
| `openframe.loki.read-timeout` | Duration | `30s` | Maximum duration for ordinary Loki queries and pushes. |
| `openframe.loki.tool-event-read-timeout` | Duration | `10s` | Maximum duration for tool-event pushes and single-event lookups. |

Source: [LokiProperties.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/config/LokiProperties.java)

## Configuration Lifecycle

```mermaid
sequenceDiagram
    participant Boot as Spring Boot
    participant Config as LokiConfig
    participant Props as LokiProperties
    participant Factory as Client Factory
    participant Loki as Loki Gateway

    Boot->>Props: Bind openframe.loki properties
    Boot->>Config: Evaluate conditional configuration
    alt Loki disabled
        Config-->>Boot: No Loki beans
    else Loki enabled
        Config->>Factory: Create general client with readTimeout
        Factory->>Props: Read URL and limits
        Factory->>Factory: Validate URL and build HTTP settings
        Factory-->>Boot: Register LokiClient
        Config->>Factory: Create event client with toolEventReadTimeout
        Factory-->>Boot: Register LokiLogEventRepository
        Loki-->>Factory: Serve client requests at configured URL
    end
```

The condition is evaluated before bean creation. Therefore, setting `openframe.loki.enabled` to `false` is not merely a runtime switch for individual calls: it keeps the Loki client and tool-event repository out of the application context.

## HTTP Client Construction

The private client factory performs the following steps:

1. Assert that the configured URL is nonblank.
2. Start with `HttpClientSettings.defaults()`.
3. Apply `connectTimeout` and the timeout supplied by the caller through `withTimeouts(...)`.
4. Obtain the application `RestClient.Builder`, or create a standalone builder when none is available.
5. Set the configured Loki URL as the `RestClient` base URL.
6. Detect and build a suitable request factory from the HTTP settings.
7. Build the `RestClient`.
8. Construct `LokiClient` with the `RestClient` and `maxQueryBytesRead`.

When Spring Boot provides a shared `RestClient.Builder`, Loki calls can participate in the application’s standard `http.client.requests` observation, including outbound metrics and tracing. The fallback preserves functionality in contexts where no Boot-managed builder exists, such as a reduced test or library environment.

## Timeout Policies

The module intentionally uses two read-timeout policies:

```mermaid
flowchart LR
    Properties["LokiProperties"] --> Standard["LokiClient bean"]
    Properties --> ToolEvents["LokiLogEventRepository bean"]
    Standard --> StandardTimeout["readTimeout\ndefault 30s"]
    ToolEvents --> ToolTimeout["toolEventReadTimeout\ndefault 10s"]
    StandardTimeout --> StandardRequests["Ordinary queries and pushes"]
    ToolTimeout --> ToolRequests["Tool-event pushes and single-event lookups"]
```

- The standard client uses `readTimeout`, which is intended for user-facing reads and remains below Loki’s own query timeout by default.
- The repository uses `toolEventReadTimeout`, which is shorter so opening a single tool event does not wait as long when Loki is slow.
- Both clients use the same `connectTimeout`, URL, and query-byte limit. Only the read timeout varies between the two construction paths.

## Query Read Limit

`maxQueryBytesRead` is passed directly to `LokiClient` as a per-request limit. It is represented as a string so Loki-style size values such as `5GB` can be supplied without converting them in the configuration class.

The limit is intended to constrain this client’s requests rather than change Loki’s global server policy. The corresponding request header can lower Loki’s own effective limit but cannot raise it. Loki only honors the header when `querier.per_request_limits_enabled` is enabled.

The byte ceiling is evaluated against the streams selected by the query before a `machine_id` filter is applied. Consequently, narrowing a query to one device does not necessarily reduce the cost counted against the limit when the selector still matches the same stream set over the same time window. An empty value omits the per-request limit.

## Bean Interaction

```mermaid
classDiagram
    class LokiProperties {
        +boolean enabled
        +String url
        +String maxQueryBytesRead
        +Duration connectTimeout
        +Duration readTimeout
        +Duration toolEventReadTimeout
    }

    class LokiConfig {
        +LokiClient lokiClient(ObjectProvider, LokiProperties)
        +LokiLogEventRepository lokiLogEventRepository(ObjectProvider, LokiProperties)
        -LokiClient lokiClient(ObjectProvider, LokiProperties, Duration)
    }

    class LokiClient {
        +RestClient restClient
        +String maxQueryBytesRead
    }

    class LokiLogEventRepository {
        +LokiClient lokiClient
    }

    LokiConfig --> LokiProperties : binds
    LokiConfig ..> LokiClient : creates
    LokiConfig ..> LokiLogEventRepository : creates
    LokiLogEventRepository --> LokiClient : delegates Loki operations
```

The repository receives a separately constructed `LokiClient` rather than reusing the general `LokiClient` bean. This is deliberate: it gives tool-event operations their own shorter read timeout while retaining the same endpoint and request-limit behavior.

## Configuration Examples

A minimal enabled configuration is:

```yaml
openframe:
  loki:
    enabled: true
    url: http://loki.internal.openframe.ai:80
```

An explicitly tuned configuration is:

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

Keep `url` configured only when the integration is enabled. The conditional annotation prevents bean creation while disabled, but enabling the property without a nonblank URL fails validation during bean creation.

## Operational Considerations

- **Enablement is explicit.** The default `enabled` value is `false`; applications must opt in.
- **Endpoint validation is fail-fast.** A missing or blank URL is rejected before a client can issue requests.
- **Timeouts are request bounds.** They limit connection establishment and individual request reads; they do not guarantee that Loki will complete processing within those values.
- **Tool-event access is intentionally more impatient.** A slow Loki service should not keep an event-opening request waiting as long as a broader user-facing query.
- **Observability is preserved when available.** Using Boot’s `RestClient.Builder` allows the standard outbound HTTP observation to cover Loki calls.
- **Server settings still apply.** The client-side query-byte header cannot increase Loki’s configured limits, and Loki may ignore it when per-request limits are disabled.

## Failure Modes and Diagnostics

| Symptom | Likely cause | Diagnostic focus |
| --- | --- | --- |
| No Loki beans are present | `openframe.loki.enabled` is not exactly `true` | Inspect the resolved Spring configuration and active profiles. |
| Startup fails with the URL assertion message | Loki is enabled but `openframe.loki.url` is missing or blank | Set a reachable Loki gateway URL. |
| Requests fail while connecting | The endpoint is unreachable or `connect-timeout` is too short | Verify network routing, DNS, and the connection timeout. |
| Ordinary queries time out | Loki processing exceeds `read-timeout` | Check query range, stream selection, Loki health, and timeout sizing. |
| Tool-event opens time out sooner | The shorter `tool-event-read-timeout` is working as configured | Check the event query and Loki latency before increasing the dedicated timeout. |
| A query is rejected or truncated by byte limits | The selected streams exceed `max-query-bytes-read` or Loki’s own limit | Reduce the time range or stream scope and review Loki per-request limit settings. |

## Scope and Extension Points

This module does not define LogQL, serialize tool events, or implement Loki response parsing. Those concerns belong to the client and tool-event layers that consume the clients created here. Changes to endpoint binding, bean activation, timeout policy, or request-size policy should remain in this configuration module so all Loki consumers receive consistent behavior.
