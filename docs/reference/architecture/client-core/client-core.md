# Client Core

Client Core is the Spring-based runtime module for managing OpenFrame machines and their installed agents. It exposes agent registration and token endpoints, publishes feature flags through GraphQL, consumes NATS and JetStream events from machines, accepts Kafka delivery hand-offs, tracks delivery results, and runs scheduled RMM recovery and dispatch work.

The module is published as `com.openframe.oss:openframe-client-core` at version `7.3.41`. It is consumed by OpenFrame OSS Tenant as a Maven dependency. The module also assembles functionality from the OpenFrame data, delivery, Kafka, crypto, and Fleet MDM libraries in this repository, plus the external NATS client library.

## Responsibilities

Client Core sits between machine-side agents and the tenant service layer. Its responsibilities are grouped into five areas:

- **Agent lifecycle:** Register, reinstall, uninstall, and authenticate agents.
- **Machine state ingestion:** Convert connection, heartbeat, hostname, operating-system, timezone, and installed-agent events into service-layer updates.
- **RMM execution:** Receive command, script, software, operating-system-update, package-manager, package-adoption, and package-update results.
- **Delivery orchestration:** Consume Kafka delivery hand-offs, submit local deliveries, process agent acknowledgements, and record completed or failed deliveries.
- **Coordination and recovery:** Run scheduled dispatches, retries, watchdogs, backfills, and software-management sweeps with Redis-backed distributed locks.

## Architecture Overview

The module uses Spring MVC for HTTP endpoints, Netflix DGS for GraphQL, NATS and JetStream for machine-facing events, Kafka for delivery hand-off and outbound event logs, Mongo-backed repositories through data services, and Redis for distributed scheduler locks.

```mermaid
flowchart LR
    Agent["OpenFrame Agent"] -->|"HTTP registration and token requests"| Http["Client Core HTTP Controllers"]
    Agent -->|"NATS machine events"| Nats["NATS and JetStream Listeners"]
    Nats --> Services["Client Core Services"]
    Kafka["Tenant Kafka"] -->|"Delivery hand-off"| Dispatch["Delivery Dispatch Listener"]
    Dispatch --> Services
    Services --> Mongo["MongoDB Data Services"]
    Services -->|"NATS commands and delivery results"| Agent
    GraphQL["GraphQL Client"] --> Flags["Feature Flags Data Fetcher"]
    Flags --> Services
    Schedulers["Scheduled RMM Jobs"] --> Services
    Schedulers --> Redis["Redis ShedLock"]
    Services --> Events["Kafka Event Logs"]
```

## Request And Event Flow

A typical agent lifecycle begins with registration. The agent submits machine facts and optional tags using an initial key. Client Core delegates registration to `AgentRegistrationService`, where the machine record and related tool state are created. Later token requests are handled through the OAuth-compatible endpoint and may be rejected when the machine is deleted, the tenant is blocked, or credentials are invalid.

Machine telemetry follows a separate event path. NATS subjects identify the machine or user, and listeners extract that identity before deserializing the payload. Valid events are passed to focused services such as `MachineStatusService`, `MachineHostnameService`, or `MachineOsInfoService`. JetStream messages are acknowledged after successful processing; malformed or permanently invalid messages are acknowledged and dropped, while transient processing failures are normally left unacknowledged so they can be redelivered.

```mermaid
sequenceDiagram
    participant Agent as "OpenFrame Agent"
    participant API as "Agent Controller"
    participant Registration as "Registration Service"
    participant Store as "Mongo Data Services"
    participant Bus as "NATS or JetStream"
    participant Listener as "Client Core Listener"
    participant Status as "Machine Service"

    Agent->>API: POST /api/agents/register with machine facts
    API->>Registration: register initial key and request
    Registration->>Store: create or update machine state
    Store-->>Registration: persisted machine
    Registration-->>API: registration response
    API-->>Agent: machine credentials and response
    Agent->>Bus: publish heartbeat or machine event
    Bus->>Listener: deliver subject and payload
    Listener->>Status: update machine state
    Listener-->>Bus: acknowledge after successful processing
```

## HTTP Interfaces

### Agent Authentication

`AgentAuthController` maps `POST /oauth/token` to `AgentAuthService.issueClientToken`. It accepts `grant_type`, an optional `refresh_token`, and optional client credentials. Its response handling is explicit:

| Condition | HTTP status | Response behavior |
|---|---:|---|
| Token issued | 200 | Returns `AgentTokenResponse` as JSON. |
| Machine deleted | 410 | Returns the exception message. |
| Tenant blocked | 403 | Returns the exception message. |
| Invalid argument or credentials | 401 | Returns the exception message. |
| Unexpected processing failure | 400 | Returns a generic `server_error` response and logs the exception. |

The controller source is [`AgentAuthController.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-client-core/src/main/java/com/openframe/client/controller/AgentAuthController.java).

### Agent Registration And Removal

`AgentController` maps `/api/agents` to registration operations:

| Method | Path | Required inputs | Delegated operation |
|---|---|---|---|
| POST | `/api/agents/register` | `X-Initial-Key`, validated `AgentRegistrationRequest` | `AgentRegistrationService.register` |
| POST | `/api/agents/register/check` | `X-Initial-Key`, validated `AgentRegistrationRequest` | `AgentRegistrationService.checkInitialKey` |
| POST | `/api/agents/reinstall` | `X-Initial-Key`, `X-Machine-Id`, `X-Client-Secret`, validated request | `AgentRegistrationService.reinstall` |
| POST | `/api/agents/uninstall` | `X-Machine-Id`, `X-Client-Secret` | `AgentUninstallService.uninstall` |

The uninstall operation returns `204 No Content`. So does the check, which only validates the key and leaves a ticket unused. Registration and reinstallation return `AgentRegistrationResponse`.

`AgentRegistrationRequest` requires `hostname`, `organizationId`, `agentVersion`, and `osType`. It also carries network facts, hardware facts, operating-system facts, device status and type, the optional installing user, and a list of tag inputs. Each `AgentRegistrationTagInput` requires a nonblank key; its values are assigned during registration, and a missing organization tag can be created as a custom tag.

### Agent Log Key

`GET /agent/log-key` delegates to `AgentLogKeyFetchService.fetch` and returns an `AgentKeyResponse`. The endpoint is implemented by `AgentLogKeyController` and is intended to provide the agent-side log ingestion credential.

## GraphQL Feature Flags

`ClientFeatureFlagsDataFetcher` registers the `clientFeatureFlags` DGS query. It obtains the feature-flag map from `OpenFrameClientConfigurationService` and converts each entry into `ClientFeatureFlagResponse` values containing:

- The flag name.
- Whether the flag is enabled.
- The minimum client version for which the flag applies.

This keeps the persisted client configuration model separate from the GraphQL response contract.

## Agent Registration And Tool Identity

The registration pipeline supports post-processing through `AgentRegistrationProcessor`. `DefaultAgentRegistrationProcessor` is a conditional no-op bean, so an application can provide a specialized implementation without changing Client Core.

Tool-specific identifiers are normalized through the `ToolAgentIdTransformer` strategy:

- `MeshCentralAgentIdTransformer` produces either the tenant-scoped `node/<configured-node-id>/<agent-id>` form or the legacy `node//<agent-id>` form. Blank identifiers are returned unchanged with a warning.
- `FleetMdmAgentIdTransformer` resolves a Fleet UUID or osquery host identifier to a positive Fleet host ID. It prefers UUID matches, falls back to an osquery host identifier lookup, selects a valid enrolled host, and opportunistically writes host facts. Failure to write host facts does not fail the tool connection.

The Fleet transformer depends on the `fleetmdm` SDK artifact published by this repository. Its resolution path is deliberately separate from registration persistence so an unresolved external identifier remains a retryable registration concern.

## NATS And JetStream Event Processing

Most machine events use `AbstractJetStreamPushListener` from the data-NATS library. Each listener defines a stream, subject filter, consumer name, delivery group, and delivery subject. Machine IDs are normally extracted from subjects such as `machine.*.heartbeat`; user-installed-agent events use `user.*.installed-agent` and extract a user ID instead.

### Machine State Events

| Listener | Stream or subject | Service action | Invalid-message behavior |
|---|---|---|---|
| `ClientConnectionListener` | Spring consumer beans for connection events | Marks a machine online or offline using the event timestamp. | Wraps failures in `NatsException`. |
| `MachineHeartbeatListener` | `machine.*.heartbeat` | Processes a server-side timestamp as a heartbeat. | Logs the failure; dispatcher drains on shutdown. |
| `InstalledAgentListener` | `machine.*.installed-agent` | Records the installed agent type and version. | Leaves failures unacknowledged for redelivery. |
| `UserInstalledAgentListener` | `user.*.installed-agent` | Upserts an agent installed by a user. | Leaves failures unacknowledged for redelivery. |
| `MachineHostnameListener` | `machine.*.hostname` | Updates the machine hostname. | Acknowledges blank hostnames without updating; retries processing failures. |
| `MachineOsInfoListener` | `machine.*.os-info` | Updates operating-system version and build. | Acknowledges malformed or blank-version reports; retries transient failures. |
| `MachineTimezoneListener` | `machine.*.timezone` | Updates the machine timezone. | Acknowledges blank values without updating; retries processing failures. |
| `ToolConnectionListener` | `machine.*.tool-connection` | Adds or updates a tool connection. | Leaves failures unacknowledged for redelivery. |
| `ToolUninstallDoneListener` | Spring application event | Removes or reconciles tool OS-support records after a tool uninstall delivery completes. | Logs reconciliation failures. |

The connection and heartbeat listeners use NATS dispatchers directly and drain them for up to five seconds during destruction. JetStream listeners use the shared push-listener abstraction and explicit acknowledgements.

### Delivery Events

`DeliveryResultListener` consumes delivery result messages, validates the delivery reference, and maps agent results to `DeliveryTracker` operations:

- `ACKED` calls `acknowledge`.
- `DONE` calls `done`.
- `FAILED` calls `fail` with the agent-provided error.

Malformed or incomplete results are counted, logged, and acknowledged so they do not block the stream. Unexpected processing errors remain unacknowledged.

`DeliveryDispatchListener` consumes Kafka hand-offs only when tenant Kafka is enabled and a dispatch topic is configured. It validates audience, machine targeting, payload shape, delivery type, target ID, and dispatch ID. It then resolves the delivery specification, converts the payload to the registered type, submits a `DeliveryRequest` to `LocalDeliverySink`, and persists a `ProcessedCommand` record. Existing dispatch IDs are treated as duplicates and skipped.

The companion `DeliveryDispatchListenerConfiguration` enables Kafka, uses record acknowledgement, converts deserialization failures into handler-visible errors, and applies differentiated retry policies:

- Mongo resource or transient failures retry indefinitely with a five-second delay.
- Other failures retry with a one-second delay for ten attempts, then are counted as unrecoverable and skipped.

## RMM Result Processing

`AbstractRmmResultListener` provides a common NATS-dispatcher implementation for command and script result messages. It extracts the machine ID, parses the result with `RmmResultParser`, logs metadata without logging sensitive command output, and delegates to `RmmResultService`.

The concrete listeners subscribe to these subjects:

| Listener | Subject | Feature condition |
|---|---|---|
| `CommandResultListener` | `machine.*.command-execution.result` | Always registered with the module. |
| `ScriptResultListener` | `machine.*.script-execution.result` | Always registered with the module. |
| `ScriptBootstrapResultListener` | `machine.*.script-bootstrap-execution.result` | Always registered with the module. |
| `SoftwareResultListener` | `machine.*.software-execution.result` | `openframe.rmm.software.enabled=true`. |

Other RMM listeners handle execution acknowledgements, OS-update reports, package-manager bootstrap reports, package-adoption status, and package-update status. The OS-update listener records receive and processing metrics and drops malformed reports after acknowledging them. Package-management listeners validate required identifiers and state before handing events to their processors.

### Package Update State Reduction

`PackageUpdateDeviceStateReducer` is a pure state-transition utility. It applies incoming waiting, done, and failed states, clears stale detail fields, records event identity and timestamps, and manages deadlines for `WAIT` mode updates. An approved waiting state brings the deadline forward to the server's current time. Undelivered requests become failed with the `NOT_DELIVERED` reason.

For an aggregate request, `rollUpStatus` returns:

1. `FAILED` when all devices are terminal and any device failed.
2. `COMPLETED` when all devices are terminal and none failed.
3. `WAITING` when at least one device is waiting.
4. `IN_PROGRESS` when at least one device is in progress.
5. `SCHEDULED` otherwise.

## Scheduling And Distributed Coordination

`AsyncConfig` enables asynchronous execution and supplies a virtual-thread-per-task executor named `toolInstallExecutor`. `PasswordEncoderConfig` supplies a BCrypt `PasswordEncoder`.

`ShedLockConfig` enables scheduling and scheduler locks. It creates a Redis-backed `LockProvider` using tenant-scoped keys built by `OpenframeRedisKeyBuilder`. The default maximum lock duration is ten minutes. This prevents duplicate work when multiple Client Core replicas run the same scheduled task.

The scheduler set includes:

| Scheduler group | Function | Typical condition |
|---|---|---|
| Device online dispatch | Dispatches scripts or actions when eligible devices become online. | Always enabled for the base dispatch scheduler. |
| Script scheduling | Runs due script schedules and retries queued deliveries. | Controlled by schedule-runner and execution-retry properties. |
| Script watchdogs | Marks stuck schedule jobs and executions as failed. | Controlled by watchdog properties. |
| Software scheduling | Runs software schedules and reconnect or online dispatches. | `openframe.rmm.software.enabled=true`. |
| Package automation | Triggers package auto-updates and sweeps adoption failures. | Software and package feature properties. |
| Fleet host facts backfill | Reconciles serial, hostname, model, manufacturer, OS UUID, and related Fleet facts. | Enabled by default unless explicitly disabled. |
| Tool OS-support sweep | Reconciles minimum supported operating-system records. | Base scheduler. |

`DeviceDispatchEligibility` requires a managed device with a connected status and online telemetry. `DeviceOnlineCriteriaArmingListener` creates an idempotent sentinel when a qualifying device comes online; duplicate-key races are treated as evidence that another worker already armed the dispatch.

`DeviceLocalOccurrence` and `ScheduleRecurrence` centralize timezone-aware occurrence calculation and repeat scheduling. They protect against invalid zones, already handled occurrences, nonpositive repeat intervals, and clock differences between device-local times and server instants.

## Delivery Recovery And Republishers

When queued or stuck delivery records require recovery, the watchdog layer selects a `DeliveryRepublisher` by `DeliveryChannel`:

- `ScheduleDeliveryRepublisher` decrypts protected script environment values in the tenant context before republishing a schedule message through `ScriptScheduleNatsPublisher`.
- `SoftwareDeliveryRepublisher` republishes software messages through `SoftwareNatsPublisher` when software management is enabled.

Republish failures are logged as warnings so the watchdog can continue processing other records. The scheduled retry and watchdog components use ShedLock to ensure one active sweep across replicas.

## Observability And Outbound Events

`DeviceOnlineDispatchMetrics` exposes gauges for pending `DEVICE_ONLINE` sentinels and the configured dispatch batch size. It refreshes the pending count on a scheduled interval and logs, rather than fails, when the repository cannot be queried.

The delivery listeners use `DeliveryMetrics` to count received, rejected, duplicate, and unrecoverable hand-offs and results. OS-update handling uses `DeviceOsReportMetrics` for report timing, payload size, receipt time, failures, and outcomes.

`DefaultEventLogsPublisher` is the fallback `EventLogsPublisher`. It publishes command-result events to the configured OSS tenant Kafka topic through `OssTenantRetryingKafkaProducer`. A deployment can supply another publisher bean, such as a shared-Kafka implementation, and the default is then not selected.

## Configuration And Feature Gates

Client Core is intentionally property-driven. Important gates visible in the module include:

- `spring.oss-tenant.kafka.enabled` and `openframe.delivery.dispatch-topic` enable Kafka delivery hand-off consumption.
- `openframe.rmm.software.enabled` enables software result handling, package automation, and software delivery republishing.
- `openframe.rmm.software.package-update.enabled` enables package-update status processing.
- `openframe.rmm.os-update.enabled` enables machine OS-update reports.
- `openframe.rmm.package-manager-bootstrap.enabled` enables package-manager bootstrap reports.
- `openframe.rmm.schedule.runner.enabled` enables script schedule execution.
- `openframe.rmm.execution.retry.enabled` enables queued-delivery retries.
- `openframe.rmm.execution.watchdog.enabled` and `openframe.rmm.schedule.watchdog.enabled` enable execution and schedule watchdogs.
- `openframe.fleet.host-facts.backfill.enabled` controls Fleet host-facts reconciliation.
- `openframe.client.meshcentral.node-id` and `openframe.client.meshcentral.tenant-scoped-node-id` control MeshCentral identifier formatting.

Exact intervals, cron expressions, lock durations, Kafka topic names, and external service endpoints should be supplied by the consuming application configuration. The Java defaults shown in the source are fallback behavior, not a complete deployment configuration.

## Failure Handling And Operational Invariants

Several invariants are central to safe operation:

- **Acknowledge only after successful state application.** Most JetStream consumers acknowledge after the delegated service completes.
- **Drop permanently invalid messages.** Malformed payloads, missing required identifiers, and unknown contract states are acknowledged and logged where the listener can classify them as unrecoverable.
- **Redeliver transient failures.** Database, service, and downstream processing failures generally leave messages unacknowledged or propagate through Kafka error handling.
- **Deduplicate dispatches.** Delivery dispatch IDs are persisted in `ProcessedCommand` before the hand-off is considered complete.
- **Coordinate replicas.** Redis-backed ShedLock prevents duplicate scheduled sweeps across Client Core pods.
- **Avoid sensitive payload logging.** RMM result failures log subject and payload size rather than raw script or command output.
- **Keep optional capabilities isolated.** Software, OS-update, package, and watchdog features are guarded by independent properties.

## Source Map

The primary implementation areas are:

- [Configuration](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/config)
- [Controllers](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/controller)
- [Listeners](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/listener)
- [Metrics](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/metrics)
- [Publishers](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/publisher)
- [Schedulers](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/scheduler)
- [Services](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client/service)

## Related Library Artifacts

Client Core relies on sibling artifacts from OpenFrame OSS Library for shared contracts and infrastructure:

- `openframe-data-nats` supplies NATS models, JetStream listener support, and publishers.
- `openframe-data-mongo-common`, `openframe-data-mongo-sync`, and `openframe-data-mongo-reactive` supply documents, repositories, tenant isolation, and Mongo configuration.
- `openframe-data-redis` supplies Redis keys and infrastructure used by ShedLock.
- `openframe-data-kafka` supplies Kafka configuration, messages, serializers, and retrying producers.
- `openframe-machine-delivery` supplies delivery seeds, tracking events, and delivery identifiers.
- `openframe-core-crypto` supplies tenant-aware decryption for protected schedule environment values.
- `fleetmdm` supplies the Fleet MDM client and host models used by Fleet identifier transformation.

The published Maven coordinate for this module is `com.openframe.oss:openframe-client-core:7.3.41`.
