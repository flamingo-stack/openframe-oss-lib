# Data Nats

The Data Nats module is the OpenFrame messaging adapter for NATS and NATS JetStream. It provides Spring Boot integration, lazy connection startup, durable JetStream listeners, machine-scoped RMM messaging, package and tool delivery contracts, and delivery routing for current and legacy OpenFrame agents.

The module is published as `com.openframe.oss:openframe-data-nats:7.3.41`. Its NATS client implementation is supplied by the pinned `async_nats` dependency at version `0.53.1` in the NATS Rust Client repository. The Java code in this module uses the NATS Java client and Spring NATS auto-configuration at runtime.

## Responsibilities

Data Nats has five primary responsibilities:

- Establish NATS connections without forcing an application to connect during bean construction.
- Convert OpenFrame delivery seeds into typed wire payloads and machine-specific subjects.
- Route commands through the current delivery engine or the legacy core-NATS path.
- Consume durable JetStream messages with explicit acknowledgement and retry limits.
- Define stable message contracts for agents, package management, notifications, OS updates, and RMM execution.

It is a transport and wire-contract module rather than a business workflow engine. Scheduling, persistence, tenant selection, and delivery orchestration are supplied by adjacent OpenFrame modules; Data Nats supplies the NATS-facing implementation of those concerns.

## Architecture Overview

```mermaid
flowchart LR
    Producer["OpenFrame service or delivery scheduler"] --> Registry["DeliverySpec registry"]
    Registry --> Engine["Engine delivery route"]
    Registry --> Legacy["Legacy delivery route"]
    Engine --> Dispatcher["Delivery dispatcher"]
    Dispatcher --> Publisher["NATS message publisher"]
    Legacy --> Publisher
    Publisher --> Core["Core NATS subjects"]
    Publisher --> Streams["JetStream streams"]
    Streams --> Listener["Durable push listener"]
    Listener --> Handler["Message handler"]
    Core --> Agent["OpenFrame agent"]
    Streams --> Agent
    Agent --> Results["Status and execution results"]
    Results --> Streams
```

The current route is generation 1 and delegates to the shared delivery dispatcher. The legacy route is generation 0 and is retained for contracts that older agents consume directly. A caller can select the highest-generation route that can reach the target agent and delivery type.

## Module Areas

### Connection Management

`LazyNatsConnectionAutoConfiguration` replaces the eager NATS connection bean supplied by `NatsAutoConfiguration`. When `nats.spring.server` is absent, no connection is created. When a server is configured, the module creates a lazy connection using the same Spring NATS properties and optional `ConnectionListener` and `ErrorListener` beans.

`OnNatsAutoConfigurationNotExcluded` prevents the replacement from activating when an application explicitly excludes Spring NATS auto-configuration. This preserves the application’s opt-out decision and avoids creating a second connection path.

The connection starter is registered alongside the lazy connection so applications can trigger startup at the appropriate lifecycle point. Invalid NATS options are surfaced as an `IllegalStateException` while the connection factory is being prepared.

### Delivery Specifications

Delivery specifications implement the shared `DeliverySpec` contract. Each specification defines:

- The `DeliveryType` it owns.
- The Java payload class serialized onto NATS.
- How a seed becomes a `DeliveryRequest`.
- The subject template for a machine.
- Whether the command can be rolled out to every machine.
- Any target status, operating-system, timeout, offline, or encryption policy.

All delivery specifications are conditional on `spring.cloud.stream.enabled`. This keeps the NATS delivery engine disabled in applications that do not enable the stream-backed delivery path.

| Delivery type | Subject pattern | Important behavior |
|---|---|---|
| Client feature flags | `machine.{machineId}.feature-flags` | Same flag set can be rolled out to every machine. |
| Client update | `machine.{machineId}.client-update.v2` | Uses a mapper and is a rollout-capable command. |
| Client uninstall | `machine.{machineId}.client-uninstall.v2` | Available to managed, online, offline, pending, and pending-deletion devices. |
| Package adopt | `machine.{machineId}.package-adopt` | Uses an 1,800-second result timeout for reinstall-sized operations. |
| Package update | `machine.{machineId}.package-update` | Carries source, package reference, mode, countdown, and deadline. |
| Script schedule | `machine.{machineId}.script-schedule-execution` | Core-NATS subject shared by current and legacy paths. |
| Tool installation | `machine.{machineId}.tool-installation.v2` | Maps tool-agent metadata, assets, download configuration, and commands. |
| Tool uninstall | `machine.{machineId}.tool-uninstall.v2` | Carries tool-agent identity and tool type. |
| Tool update | `machine.{machineId}.tool-update.v2` | Rollout-capable and filtered by minimum supported operating-system version. |

`OpenFrameClientTarget.ID` supplies the shared target identifier `openframe-client` for client update, uninstall, and feature-flag operations.

### Delivery Routing

`DeliveryRoute` abstracts one way to carry a delivery type to an agent. It exposes reachability by agent version, rollout support, offline retention, and send operations.

`EngineDeliveryRoute` is generation 1. It obtains delivery types from `DeliverySpecRegistry`, checks the type’s `DeliveryProperties` toggle, and applies an `AgentVersionFloor`. It holds commands for offline machines and delegates both individual and rollout dispatches to `DeliveryDispatcher`. Rollouts are permitted only when the registered specification reports `canDeliverToEveryMachine()`.

`LegacyDeliveryRoute` is generation 0. Its current compatibility map contains the script-schedule contract. It publishes the same script-schedule subject used by agents that predate the delivery engine. Legacy publication omits the delivery block, applies the specification’s wire transformation, and uses either transient or persistent NATS publication according to the route definition.

```mermaid
flowchart TD
    Seed["Delivery seed"] --> Select["Select highest reachable route"]
    Select --> NewRoute["Generation 1 engine route"]
    Select --> OldRoute["Generation 0 legacy route"]
    NewRoute --> Enabled["Type enabled and agent floor admits version"]
    Enabled --> Dispatch["Shared delivery dispatcher"]
    OldRoute --> LegacySubject["Compatibility subject"]
    Dispatch --> CurrentAgent["Current agent contract"]
    LegacySubject --> LegacyAgent["Legacy agent contract"]
```

The `.v2` suffix on client, tool-installation, tool-uninstall, and tool-update subjects separates the newer per-machine contract from older stream filters. This prevents an agent listening to both paths from processing a command twice.

### JetStream Listening

`AbstractJetStreamPushListener` is the base class for durable push consumers. A subclass supplies the stream, filter subject, durable consumer name, delivery group, delivery subject, and message handler.

On `ApplicationReadyEvent`, the listener:

1. Creates a dispatcher managed by the NATS connection.
2. Reads the existing consumer configuration or creates the consumer when it does not exist.
3. Applies explicit acknowledgements, `DeliverPolicy.All`, a 30-second default acknowledgement wait, and a maximum of 50 deliveries.
4. Subscribes to the filtered subject with the durable push configuration.
5. Delegates each message to `handleMessage`.

On shutdown, the listener unsubscribes and drains the dispatcher for up to five seconds. `isLastAttempt` identifies the final delivery attempt so subclasses can finalize failure handling before JetStream stops retrying.

```mermaid
sequenceDiagram
    participant App as "Spring application"
    participant Listener as "JetStream listener"
    participant Nats as "NATS JetStream"
    participant Handler as "Message handler"

    App->>Listener: ApplicationReadyEvent
    Listener->>Nats: Get durable consumer
    Nats-->>Listener: Existing consumer or not found
    Listener->>Nats: Create or update consumer
    Listener->>Nats: Subscribe with explicit acknowledgements
    Nats-->>Handler: Push message
    Handler->>Nats: Ack or allow retry
    App->>Listener: Shutdown
    Listener->>Nats: Unsubscribe and drain dispatcher
```

### Wire Models and Result Streams

The model packages define JSON-compatible contracts shared with OpenFrame agents. Most inbound status models use `@JsonIgnoreProperties(ignoreUnknown = true)` so agents can add fields without breaking older backend versions. Enum fields that may evolve are configured to become `null` when an unknown value is received.

#### Machine and Client Events

The basic event models represent agent and tool state changes:

- `ClientConnectionEvent` records a timestamp and client name.
- `InstalledAgentMessage` identifies a machine, agent type, and version.
- `UserInstalledAgentMessage` records the agent type and version for a user installation.
- `MachineHostnameMessage` reports a hostname.
- `MachineTimezoneMessage` reports a timezone.
- `ToolConnectionMessage` identifies a tool type and agent tool ID.
- `NotificationMessage` carries severity, category, event type, text, timestamps, attributes, and notification IDs.

#### Delivery Results

`DeliveryResultMessage` is consumed from stream `DELIVERY_RESULT` with the filter `machine.*.delivery.result`. It carries the original `DeliveryRef`, a tolerant `DeliveryResult` enum, and an optional error string.

`PackageAdoptStatusMessage` uses stream `PACKAGE_ADOPT_STATUS` and filter `machine.*.package-adopt.status`. It reports completion or failure, adoption outcome, restart requirements, and agent-owned failure reasons.

`PackageUpdateStatusMessage` uses stream `PACKAGE_UPDATE_STATUS` and filter `machine.*.package-update.status`. Its state model distinguishes waiting, done, and failed phases. Waiting data explains blockers such as a running application or busy package manager; done data reports upgrade or already-latest results; failed data reports manager, timeout, support, or supersession failures.

`MachinePackageManagersMessage` uses stream `MACHINE_PACKAGE_MANAGERS` and filter `machine.*.package-managers`. It reports package-manager states and dependency states.

`MachineOsUpdatesMessage` uses stream `MACHINE_OS_UPDATES` and filter `machine.*.os-updates`. It preserves agent-provided strings for manageability, patch, scan, reboot, and update states. Its nested structures represent platform updates, Windows metadata, CVEs, KB identifiers, download state, reboot behavior, and installation history.

### RMM Command and Script Contracts

The RMM models cover ad-hoc commands, saved scripts, scheduled script batches, acknowledgements, cancellation, and results.

- `CommandMessage` is sent on `machine.{machineId}.command-execution` and includes execution ID, code, shell, privilege level, and timeout.
- `ScriptMessage` is sent on `machine.{machineId}.script-execution` and adds script and schedule identifiers, arguments, environment variables, and timeout seconds.
- `CancelMessage` carries the execution ID needed to abort an in-flight operation.
- `ScriptExecutionAcknowledgeMessage` confirms an execution and identifies the schedule and script IDs involved.
- `CommandResultMessage` and `ScriptResultMessage` are distinct concrete types even though they share the fields in sealed `RmmResultMessage`. This lets downstream routing distinguish command execution from saved-script execution without an in-payload discriminator.

`RmmResultMessage` maps the agent’s snake-case JSON to Java camel-case fields and captures output, error, exit code, execution time, timeout state, and failure reason.

`ScriptArgsTokenizer` converts user-supplied argument strings into positional tokens. Whitespace separates tokens, quoted spans preserve embedded spaces, and null or blank elements contribute no token. A null input remains null so the wire contract can distinguish no arguments from an empty list.

`ScriptScheduleBatch` builds schedule items from stored scripts and optional per-schedule overrides. Custom arguments and environment variables take precedence over script defaults. The resulting items retain the script body, shell, privilege level, default timeout, and tokenized arguments.

`ScriptScheduleExecutionItem.revealed` decrypts environment-variable values through a supplied function. `ScriptScheduleDeliverySpec` uses the tenant-scoped encryption service with `SecretPurpose.SCRIPT_ENV_VAR`; secrets are stored encrypted and revealed only in the wire form sent to the agent.

### Tool and Package Payload Construction

`ToolInstallationDeliverySpec` converts an `IntegratedToolAgent` and `IntegratedTool` into a `ToolInstallationMessage`. The resulting payload includes tool identity, version, session type, command arguments, reinstall state, download configurations, and nested assets. Asset sources are restricted to the wire values `TOOL_API` and `GITHUB`.

`ToolUpdateDeliverySpec` uses `ToolAgentUpdateMessageMapper` and admits a machine only when its operating-system version meets the matching download configuration’s minimum version. Missing download configurations or missing operating-system minimums do not reject the machine.

`PackageUpdateWire` translates backend package-update requests into wire-level source and package-reference structures. It supports automatic, administrator, and user origins, package-manager-specific references, wait and force modes, deadline-force transitions, and user-approved force transitions. A user-approved force update uses a zero countdown.

`PackageAdoptDeliverySpec` copies the request ID, package reference, and bundle ID into a package-adopt message. Its longer result timeout accounts for reinstall operations that download a complete application. `PackageUpdateDeliverySpec` carries source, package reference, mode, countdown, and deadline values without embedding backend persistence types in the wire payload.

## Subject and Stream Conventions

Machine-scoped subjects use the form `machine.{machineId}.<operation>`. Stream filters use `machine.*` so one durable consumer can receive events for all machines while retaining the machine identifier in the payload or subject.

The main conventions are:

- Commands use operation names such as `command-execution`, `script-execution`, `package-update`, and `tool-installation`.
- Command results append `.result` to the command subject.
- Status events append `.status` to package operations.
- Durable event streams have explicit names such as `DELIVERY_RESULT`, `PACKAGE_UPDATE_STATUS`, and `MACHINE_OS_UPDATES`.
- Newer delivery-engine subjects use `.v2` where an older stream filter would otherwise overlap.

## Configuration and Lifecycle

### Connection Configuration

The lazy connection honors the Spring NATS property set exposed by `NatsProperties`, including the configured server and connection options. Connection and error listeners are injected when present. Excluding `NatsAutoConfiguration` also excludes the lazy replacement.

### Delivery Configuration

The delivery specifications, routes, and `NatsDeliveryPublisher` activate only when `spring.cloud.stream.enabled` is true. Delivery type enablement and agent version floors are evaluated by the engine route through the shared delivery configuration and version-floor resolver.

### Startup and Shutdown

Connection creation is deferred until the application actually starts the NATS connection. Durable JetStream consumers subscribe after the application emits `ApplicationReadyEvent`. During shutdown, listeners unsubscribe and drain their dispatchers to reduce in-flight message loss.

## Operational Considerations

- Configure a NATS server before expecting a connection bean; no server value intentionally produces no connection.
- Keep durable consumer names and stream/filter coordinates stable. They define message replay and retry behavior.
- Treat subject changes as agent-contract changes. The `.v2` conventions exist to avoid duplicate delivery across old and new consumers.
- Preserve unknown fields in inbound models and avoid making evolving agent enum values fatal.
- Validate agent version floors before enabling a delivery type for broad rollout.
- Keep script environment variables encrypted at rest and use the delivery specification’s wire transformation before publication.
- Monitor the final JetStream delivery attempt. The listener allows subclasses to perform terminal failure handling at `maxDeliver`.
- Remember that legacy core-NATS publication does not retain messages for offline machines. The caller must retain or retry work when using a non-stream route.

## Source Components

The primary implementation is in the `openframe-data-nats` module of the repository:

- [LazyNatsConnectionAutoConfiguration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-nats/src/main/java/com/openframe/data/nats/connection/LazyNatsConnectionAutoConfiguration.java)
- [OnNatsAutoConfigurationNotExcluded](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-nats/src/main/java/com/openframe/data/nats/connection/OnNatsAutoConfigurationNotExcluded.java)
- [Delivery specifications](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-nats/src/main/java/com/openframe/data/nats/delivery)
- [Delivery routes](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-nats/src/main/java/com/openframe/data/nats/delivery/route)
- [JetStream listener base](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-nats/src/main/java/com/openframe/data/nats/listener/AbstractJetStreamPushListener.java)
- [NATS wire models](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-nats/src/main/java/com/openframe/data/nats/model)
- [RMM wire models](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-nats/src/main/java/com/openframe/data/nats/rmm/model)

These links point to paths represented by the supplied module tree and core-component headers. No unverified sibling documentation links are included.
