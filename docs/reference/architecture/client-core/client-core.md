# Client Core

## Purpose

The Client Core module is the server-side client and device orchestration layer in OpenFrame OSS. It exposes enrollment and agent-facing HTTP endpoints, serves client feature flags through GraphQL, consumes device and tool events from NATS JetStream, processes remote-management results, coordinates software and operating-system update workflows, and runs distributed background sweeps.

The module is a Spring-based Maven artifact published as `com.openframe.oss:openframe-client-core` at version `7.3.41`. It depends on shared OpenFrame contracts and infrastructure supplied by modules such as Data NATS, Data Redis, Machine Delivery, Data Mongo Sync, Audit Core, and Core. Their detailed documentation is maintained separately.

## Architectural Role

Client Core sits between client software running on managed machines and the rest of the OpenFrame platform. Its main boundaries are:

- **HTTP and GraphQL ingress** for registration, authentication, installer tickets, log-key retrieval, secret replacement, and feature flags.
- **NATS ingress** for heartbeats, connection changes, machine facts, installed agents, tool connections, execution results, package-management reports, package-update status, and operating-system update status.
- **Kafka ingress** for optional delivery hand-off from a tenant service.
- **Persistence and domain services** for machines, tools, scripts, software actions, delivery records, audit records, and update stability.
- **Distributed scheduling** for retries, watchdogs, online-device dispatch, schedule execution, software automation, and OS-update cleanup.

```mermaid
flowchart LR
    Agent["OpenFrame Agent"] -->|"HTTP enrollment and token calls"| Http["Client Core HTTP Controllers"]
    Agent -->|"NATS events and results"| Nats["NATS and JetStream Listeners"]
    Tenant["Tenant Service"] -->|"Optional Kafka delivery handoff"| Kafka["Delivery Dispatch Listener"]
    Http --> Services["Client Core Domain Services"]
    Nats --> Services
    Kafka --> Services
    Schedules["Scheduled Sweeps"] --> Services
    Services --> Mongo["Mongo and Domain Repositories"]
    Services --> Redis["Redis Locks and Cache"]
    Services --> Audit["Audit and Event Publishing"]
    Services -->|"NATS commands and deliveries"| Agent
```

## Component Areas

### Configuration

`AsyncConfig` enables asynchronous execution and exposes `toolInstallExecutor`. The executor creates one virtual thread per task and decorates each task with the current audit context through `AuditRecorder`, preserving audit attribution across asynchronous tool-install work.

`PasswordEncoderConfig` provides a BCrypt `PasswordEncoder` for client credentials and related authentication flows.

`ShedLockConfig` enables Spring scheduling and ShedLock. It uses a Redis-backed `LockProvider` with tenant-aware key construction and an environment suffix. This allows multiple Client Core replicas to compete for a scheduled job while only one replica performs each run per tenant and environment. The default maximum lock duration is ten minutes.

### HTTP Controllers

#### Agent Enrollment

`AgentController` exposes the agent lifecycle under `/api/agents`:

| Route | Purpose | Required credentials |
|---|---|---|
| `POST /api/agents/register` | Register a new machine and return an agent registration response | `X-Initial-Key` |
| `POST /api/agents/register/check` | Validate registration input and the initial key without creating the machine | `X-Initial-Key` |
| `POST /api/agents/reinstall` | Reinstall or re-enroll an existing machine | `X-Initial-Key`, `X-Machine-Id`, and `X-Client-Secret` |
| `POST /api/agents/uninstall` | Uninstall the agent from a machine | `X-Machine-Id` and `X-Client-Secret` |

`AgentRegistrationRequest` requires `hostname`, `organizationId`, `agentVersion`, and `osType`. It also carries network, hardware, operating-system, status, and optional installer-user data. The nested `AgentRegistrationTagInput` allows tags to be created and assigned during registration. A missing tag key is rejected by validation; a new key is created as a custom tag by the registration workflow.

Registration credentials are represented by the sealed `RegistrationCredential` type. A tenant-key credential records an enrollment-key identifier, while a ticket credential records the ticket, code, organization, issuer, and enrollment origin. `DefaultAgentRegistrationProcessor` provides an intentionally empty extension point for deployments that need post-registration behavior.

#### Agent Authentication And Secrets

`AgentAuthController` handles `POST /oauth/token`. It delegates grant processing to `AgentAuthService` and maps domain failures to client-facing statuses:

- Deleted machines return `410 Gone`.
- Blocked tenants return `403 Forbidden`.
- Invalid requests return `401 Unauthorized`.
- Unexpected failures return a generic `400` response without exposing internal details.

`AgentClientSecretController` handles `PUT /agent/client-secret`. It requires a JWT whose principal is an agent with a nonblank machine ID. The optional `X-Client-Secret` header identifies the current secret, and `ClientSecretReplaceRequest` requires a replacement secret between 32 and 72 characters containing only letters, digits, hyphens, and underscores.

`AgentLogKeyController` exposes `GET /agent/log-key`. The service returns an `AgentKeyResponse`, and the surrounding audit service records the first-fetch behavior where applicable.

#### Installer Tickets

`InstallerTicketController` handles `POST /api/installer/ticket`. It accepts a bounded installer code, installer version, and a platform restricted to `windows` or `macos`. The controller derives the client IP from the edge header and socket address using `ClientIps`, then delegates ticket issuance. `InstallerTicketResponse` returns the ticket and organization, user, and MSP metadata while excluding the ticket from generated string output.

### GraphQL Feature Flags

`ClientFeatureFlagsDataFetcher` registers the `clientFeatureFlags` DGS query. It reads the feature-flag map from `OpenFrameClientConfigurationService` and converts each entry into a `ClientFeatureFlagResponse` containing the flag name, enabled state, and optional minimum client version.

This gives agents or client-facing consumers a single response shape while keeping storage-specific `ClientFeatureFlag` documents inside the data layer.

### Agent Identity Transformation

The `ToolAgentIdTransformer` interface normalizes tool-specific agent identifiers after an agent connects:

- `MeshCentralAgentIdTransformer` converts an agent ID to either the tenant-scoped `node/{nodeId}/{agentToolId}` form or the legacy `node//{agentToolId}` form, controlled by configuration.
- `FleetMdmAgentIdTransformer` resolves Fleet identifiers first by UUID and then by `osquery_host_id`. It selects an enrolled host with a valid positive host ID and an osquery version, returns that numeric ID, and opportunistically fills machine facts. Failure to store facts does not fail the tool connection, but failure to resolve the host does.

The `lastAttempt` parameter allows implementations to coordinate retry behavior. The Fleet implementation currently owns resolution failures through exceptions, while the caller is responsible for retry and final error persistence.

## Event Consumption

### NATS Connection And Machine Facts

Client Core uses `AbstractJetStreamPushListener` for durable event streams and NATS dispatchers for high-frequency or result subjects. Topic extractors derive machine or user identifiers from subject tokens.

| Listener | Stream or subject | Responsibility |
|---|---|---|
| `MachineHeartbeatListener` | `machine.*.heartbeat` | Marks a machine alive using the server receive time and drains its dispatcher during shutdown |
| `ClientConnectionListener` | Spring consumer bindings for connection events | Transitions a machine online or offline using the event timestamp |
| `InstalledAgentListener` | `INSTALLED_AGENTS`, `machine.*.installed-agent` | Records an installed agent and leaves failures unacknowledged for redelivery |
| `UserInstalledAgentListener` | `INSTALLED_AGENTS`, `user.*.installed-agent` | Upserts an agent installed by a user |
| `MachineHostnameListener` | `MACHINE_HOSTNAME`, `machine.*.hostname` | Updates a nonblank hostname |
| `MachineOsInfoListener` | `MACHINE_OS_INFO`, `machine.*.os-info` | Updates OS version and build, acknowledging malformed or incomplete reports as terminal input errors |
| `MachineTimezoneListener` | `MACHINE_TIMEZONE`, `machine.*.timezone` | Updates a nonblank machine timezone |
| `ToolConnectionListener` | `TOOL_CONNECTIONS`, `machine.*.tool-connection` | Records a tool connection using consumer version 2 and a delivery group |
| `ToolUninstallDoneListener` | `DeliveryDoneEvent` | Removes tool OS-support records after a tool uninstall completes |

The JetStream listeners distinguish bad input from transient processing failures. Malformed or structurally incomplete messages are usually acknowledged to prevent endless redelivery. Repository or downstream service failures generally remain unacknowledged so JetStream can redeliver them.

```mermaid
sequenceDiagram
    participant Agent as "OpenFrame Agent"
    participant NATS as "NATS JetStream"
    participant Listener as "Client Core Listener"
    participant Service as "Domain Service"
    participant Store as "Mongo Repository"

    Agent->>NATS: Publish machine event
    NATS->>Listener: Deliver subject and payload
    Listener->>Listener: Extract machine ID and parse JSON
    Listener->>Service: Apply machine or tool change
    Service->>Store: Persist change
    Store-->>Service: Success
    Service-->>Listener: Processing complete
    Listener->>NATS: Acknowledge message
```

### Remote Management Results

`AbstractRmmResultListener` centralizes dispatcher setup, subject subscription, typed parsing through `RmmResultParser`, machine-ID extraction, metadata-only error logging, and five-second dispatcher draining. Concrete listeners cover command execution, script execution, bootstrap scripts, and software execution.

`ScriptExecutionAcknowledgeListener` consumes `machine.*.execution.acknowledge`, verifies that the machine in the payload matches the subject, and marks the saved command or script as running through `ScriptExecutionAcknowledgeService`.

The design deliberately avoids logging raw command or script output in the generic RMM result path. Errors record the subject and payload size instead.

### Delivery Results And Kafka Handoff

`DeliveryResultListener` consumes delivery results from NATS JetStream. It validates the delivery reference and result state before forwarding `ACKED`, `DONE`, or `FAILED` to `DeliveryTracker`. Invalid or malformed reports are acknowledged and counted as rejected; unexpected processing failures remain eligible for redelivery.

When enabled, `DeliveryDispatchListenerConfiguration` enables Kafka and creates a record-acknowledged listener factory. `DeliveryDispatchListener` accepts individual or batch hand-off messages, validates audience, machine, delivery reference, and payload completeness, resolves a `DeliverySpec`, and submits a `DeliveryRequest` to `LocalDeliverySink`.

The listener uses `ProcessedCommandRepository` for dispatch-id idempotency. Mongo connectivity failures retry indefinitely with a five-second backoff, while other failures retry ten times with a one-second backoff before being counted as unrecoverable. A malformed Kafka value is surfaced to the error handler through `ErrorHandlingDeserializer` rather than blocking the consumer poll loop.

`DefaultEventLogsPublisher` is the OSS fallback publisher for command-result logs. It publishes to the configured oss-tenant Kafka topic only when another `EventLogsPublisher` implementation is not present.

## Remote Management And Software Workflows

### Package Adoption And Updates

Package-adoption status is consumed only when `openframe.rmm.software.enabled` is true. The listener validates event, request, machine, and state identifiers before invoking `PackageAdoptStatusProcessor`.

Package-update status is enabled by both `openframe.rmm.software.enabled` and `openframe.rmm.software.package-update.enabled`. `PackageUpdateDeviceStateReducer` is a pure state reducer that:

- Applies `WAITING`, `DONE`, and `FAILED` details.
- Arms a deadline for an application-running wait in `WAIT` mode.
- Moves an approved update deadline to the server's current time.
- Marks undelivered requests as failed without changing the device event clock.
- Rolls multiple device states up to a single scheduled, in-progress, waiting, completed, or failed status.

`PackageUpdateDeliveryFailureListener` closes orders that never reached a device. Deadline-forced updates receive a distinct audit path because the order may still be installed after the application closes.

### Operating-System Updates

OS-update listeners are conditional on `openframe.rmm.os-update.enabled`:

- `MachineOsUpdatesListener` applies device OS reports and records report metrics.
- `OsUpdateInstallResultListener` validates request ID, update identifier, and outcome before applying install results.
- `OsUpdateRestartStatusListener` validates request ID and restart state before updating restart prompts and metrics.

Malformed OS-update messages are acknowledged and dropped. Processing failures are not acknowledged, allowing JetStream redelivery. `OsUpdateInstallScheduler` closes sent commands and unanswered installs. `OsUpdatePolicyInstallScheduler` sends due policy installs when both OS-update and legacy stream support are enabled.

`OsUpdateStabilityService` evaluates the stability of installed updates from repeated device reports. It groups closely timed installs, establishes a device or peer baseline, counts post-install blue screens, unexpected shutdowns, and application crashes, detects rollback, assigns a score from 1 to 10, and persists the evolving stability record. `OsUpdateUnstableSpec` converts an unstable result into a warning notification for active owners, including the update name, score, and principal failure reasons.

### Scheduling And Watchdogs

All schedulers are Spring components. Many are protected by `@SchedulerLock`, so a multi-replica deployment does not execute the same sweep concurrently. Availability is controlled by feature properties.

| Scheduler group | Examples | Main purpose |
|---|---|---|
| Device online | `DeviceOnlineDispatchScheduler`, `SoftwareBundleOnlineDispatchScheduler`, `SoftwareScheduleOnlineDispatchScheduler` | Dispatch work when devices become online or reconnect |
| Script execution | `ScheduleScriptScheduler`, `ScriptDeliveryRetryScheduler`, `ScriptExecutionWatchdogScheduler`, `CommandExecutionWatchdogScheduler` | Run due schedules, retry queued deliveries, and close stuck executions |
| Software automation | `SoftwareScheduleScheduler`, `PackageAutoUpdateTriggerScheduler`, `PackageAdoptEngineFailureScheduler` | Run software schedules, trigger auto-updates, and sweep failed adoption engines |
| OS updates | `OsUpdateInstallScheduler`, `OsUpdatePolicyInstallScheduler` | Send due updates and close unanswered or expired install work |
| Device facts | `FleetHostFactsBackfillScheduler` | Retry missing Fleet hardware and OS fact enrichment |
| Tool compatibility | `ToolOsSupportSweepScheduler` | Reconcile minimum OS support records |
| Observability | `DeviceOnlineDispatchMetrics` | Refresh the pending online-dispatch gauge |

`ShedLockConfig` supplies the shared Redis lock provider. `DeviceOnlineCriteriaArmingListener` creates a unique sentinel when a matching device comes online, handling concurrent inserts with duplicate-key protection. `DeviceDispatchEligibility` restricts dispatch to managed devices whose telemetry status is online.

`DeviceLocalOccurrence` and `ScheduleRecurrence` provide time calculations for local-machine schedules and recurring jobs. They account for invalid time zones, repeat intervals, already-handled sentinels, and occurrences that are already due.

Watchdog republishers restore stuck schedule or software deliveries. `ScheduleDeliveryRepublisher` decrypts tenant-scoped script environment values before republishing, while `SoftwareDeliveryRepublisher` republishes software messages through the software NATS publisher.

## Auditing And Failure Semantics

`AgentAudit` is the central audit facade for client lifecycle and remote-management actions. It records registration tickets, registration and reinstall decisions, client-secret replacement, authentication failures, log-key access, installation and uninstall operations, schedule runs, software dispatches, command completion, delivery failures, and OS-update outcomes. It propagates parent and root event identifiers so device results remain connected to the initiating operation.

`MachineDeletedAuditFailureStatus` maps a `MachineDeletedException` to HTTP `410 Gone` for audit-aware failure handling.

The module follows three broad failure policies:

1. **Permanent input errors** are rejected, counted where metrics exist, and acknowledged so malformed messages do not block a stream.
2. **Transient infrastructure or persistence failures** are logged and left unacknowledged for JetStream redelivery, or retried by Kafka error handling.
3. **Scheduled work failures** are caught and logged so one failed sweep does not terminate the scheduler thread. ShedLock prevents overlapping retries across replicas.

## Data Contracts

The main client-facing DTOs are intentionally narrow and validated at the boundary:

- `AgentRegistrationRequest` describes machine identity, software version, hardware, operating system, and initial tags.
- `ClientSecretReplaceRequest` constrains replacement credentials before service processing.
- `CreateClientRequest` carries OAuth grant types and scopes for client creation workflows.
- `InstallerTicketRequest` and `InstallerTicketResponse` represent installer exchange data while excluding secrets from string representations.
- `MetricsMessage` carries machine ID, CPU, memory, and timestamp for metrics ingestion.

NATS payloads are represented by contracts from Data NATS, including connection events, machine facts, delivery results, RMM results, package updates, and OS-update messages. Persistence models and repositories are supplied by Data Mongo Common, Data Mongo Sync, and their RMM-specific children in the module tree.

## Configuration Surface

The exact defaults are defined by the consuming service configuration, but the components shown here use the following property families:

- `openframe.shedlock.environment`
- `openframe.rmm.execution.watchdog.*`
- `openframe.rmm.execution.retry.*`
- `openframe.rmm.schedule.watchdog.*`
- `openframe.rmm.schedule.runner.*`
- `openframe.rmm.software.*`
- `openframe.rmm.os-update.*`
- `openframe.rmm.device-online.dispatch.*`
- `openframe.rmm.package-manager-bootstrap.enabled`
- `openframe.fleet.host-facts.backfill.*`
- `openframe.tool-os-support.sweep.*`
- `spring.oss-tenant.kafka.enabled`
- `openframe.delivery.dispatch-topic` and `openframe.delivery.dispatch-group`
- `openframe.oss-tenant.kafka.topics.outbound.logs-events`
- `openframe.client.meshcentral.node-id` and `openframe.client.meshcentral.tenant-scoped-node-id`

Feature properties are important operational controls: disabling a feature prevents its listeners and schedulers from being registered, rather than merely causing them to ignore messages at runtime.

## Operational Considerations

- Ensure Redis connectivity and tenant-aware key configuration before enabling scheduled work in multiple replicas.
- Monitor JetStream consumer lag and redelivery counts. Repeated redelivery usually indicates a downstream service or persistence problem, while acknowledged rejection indicates malformed client input.
- Treat client secrets, installer tickets, script environment values, and command output as sensitive. The module excludes several secrets from `toString` output and avoids raw RMM payload logging in the generic result listener.
- Keep NATS stream and consumer names stable. Consumer names and delivery groups are part of the durable processing contract.
- When enabling Kafka delivery hand-off, configure both the tenant Kafka switch and a nonblank dispatch topic. Without both values, the dispatch listener is intentionally absent.
- Preserve dispatch IDs and delivery references when changing producers. They provide the idempotency boundary for local hand-off and result tracking.

## Source Organization

The implementation is located under `openframe-client-core/src/main/java/com/openframe/client` in the OpenFrame OSS Library repository. The main source areas are `config`, `controller`, `datafetcher`, `dto`, `listener`, `metrics`, `publisher`, `scheduler`, and `service`.

Verified repository source path: [Client Core source tree](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-client-core/src/main/java/com/openframe/client)
