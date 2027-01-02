# Data Nats

The Data Nats module is OpenFrame's NATS integration layer for machine messaging. It supplies lazy NATS connection setup, delivery specifications, subject routing, JetStream consumers, and wire models for agent lifecycle events, tool management, package management, OS updates, notifications, and RMM execution.

The module is published as `com.openframe.oss:openframe-data-nats` at version `7.3.41`. It is a Spring-oriented Java module and is enabled selectively through application properties rather than being an independently running service.

## Purpose and Scope

Data Nats provides the boundary between OpenFrame's domain and delivery abstractions and the NATS protocols used by OpenFrame agents.

Its responsibilities are:

- Create a NATS connection lazily while preserving the standard `nats.spring.*` configuration and listener behavior.
- Register delivery specifications that convert domain delivery seeds into typed wire payloads and machine-specific subjects.
- Route current delivery traffic through the delivery engine and retain a legacy route for script schedules.
- Publish core NATS messages and consume durable JetStream push messages.
- Define stable message models, stream names, subject filters, result states, and compatibility behavior for evolving agents.
- Reveal encrypted script environment variables only at the wire boundary.
- Normalize scheduled-script arguments before they are sent to an agent.

The module does not own the delivery database, rollout scheduling, agent version-floor policy, or the generic dispatcher. Those concerns are supplied by adjacent OpenFrame libraries and are composed here through interfaces such as `DeliverySpec`, `DeliveryDispatcher`, `DeliverySeed`, and `DeliveryPayload`.

## Architecture Overview

Data Nats has four cooperating areas: connection configuration, delivery, inbound listeners and models, and RMM helpers.

```mermaid
flowchart LR
    Domain["OpenFrame domain and delivery seeds"] --> Specs["Delivery specifications"]
    Specs --> Routes["Delivery routes"]
    Routes --> Publisher["NATS message publisher"]
    Publisher --> NATS["NATS and JetStream"]
    NATS --> Listener["Durable JetStream push listeners"]
    Listener --> Models["Inbound wire models"]
    Models --> Processing["OpenFrame result and event processing"]
    Config["Spring NATS properties"] --> Connection["Lazy NATS connection"]
    Connection --> Publisher
    Connection --> Listener
    Crypto["Tenant encryption service"] --> Specs
```

### Main Component Groups

| Group | Primary components | Responsibility |
| --- | --- | --- |
| Connection | `LazyNatsConnectionAutoConfiguration`, `NatsAuthTokenSupplier`, `OnNatsAutoConfigurationNotExcluded` | Replaces eager NATS connection creation with a lazy, conditionally enabled connection while retaining Spring NATS options and listeners. |
| Delivery specifications | `ClientUpdateDeliverySpec`, `ToolInstallationDeliverySpec`, `OsUpdateInstallDeliverySpec`, `PackageUpdateDeliverySpec`, and related specifications | Map delivery seeds to `DeliveryRequest` objects, payload classes, subjects, rollout behavior, and offline behavior. |
| Delivery routes | `EngineDeliveryRoute`, `LegacyDeliveryRoute`, `DeliveryRoute` | Select the current engine or compatibility route and define generation, reachability, persistence, and batch behavior. |
| Publisher adapter | `NatsDeliveryPublisher`, `AbstractMachineNatsPublisher` | Adapt OpenFrame delivery publishing to the NATS publisher and expand machine subject templates. |
| JetStream listener base | `AbstractJetStreamPushListener` | Create or update durable push consumers, dispatch messages, apply explicit acknowledgement settings supplied by subclasses, and clean up on shutdown. |
| Wire models | `ClientConnectionEvent`, agent messages, delivery result messages, package status messages, and RMM messages | Define JSON-compatible inbound and outbound contracts, including forward-compatible unknown-value handling. |
| RMM helpers | `ScriptArgsTokenizer`, `ScriptScheduleBatch`, `PackageUpdateWire` | Prepare command, script, package, and update payloads for agent-facing subjects. |

## Connection Lifecycle

`LazyNatsConnectionAutoConfiguration` is ordered before the NATS Spring Boot auto-configuration and exposes a primary `Connection` bean. It returns no connection when `nats.spring.server` is empty, matching the existing no-server behavior. When a server is configured, it creates a lazy connection whose options are built only when the connection is first needed.

The configuration copies the NATS Spring properties into an `Options.Builder`, then attaches an available `ConnectionListener` and `ErrorListener`. `NatsAuthTokenSupplier` is a functional seam for token-based authentication and is injected into the token-login properties used by the connection setup.

`OnNatsAutoConfigurationNotExcluded` prevents the replacement from activating when an application explicitly excludes the standard NATS auto-configuration. This preserves an application's opt-out decision instead of silently restoring a connection through the replacement configuration.

```mermaid
flowchart TD
    Start["Application starts"] --> Selected["Spring selects auto-configurations"]
    Selected --> Excluded{{"NATS auto-configuration excluded?"}}
    Excluded -->|"Yes"| Disabled["Data Nats replacement is disabled"]
    Excluded -->|"No"| Server{{"nats.spring.server configured?"}}
    Server -->|"No"| NoConnection["No NATS connection bean is created"]
    Server -->|"Yes"| Lazy["Create lazy primary Connection"]
    Lazy --> FirstUse["First publisher or listener use"]
    FirstUse --> Options["Build options and attach listeners"]
    Options --> Connected["Connect to NATS"]
```

## Delivery Specifications

All delivery specification components are conditional on `spring.cloud.stream.enabled`. Each specification implements the common `DeliverySpec` contract and supplies:

- A `DeliveryType`.
- The payload class used for serialization.
- A conversion from a delivery seed to a `DeliveryRequest`.
- A machine subject template.
- Optional rollout support, deliverable device statuses, result timeout, offline behavior, or wire transformation.

### Subject and Delivery Matrix

| Delivery type | Subject pattern | Key behavior |
| --- | --- | --- |
| Client feature flags | `machine.{machineId}.feature-flags` | A common flag set can be rolled out to every machine. |
| Client update | `machine.{machineId}.client-update.v2` | Uses a mapped client configuration and supports rollout delivery. |
| Client uninstall | `machine.{machineId}.client-uninstall.v2` | Permits managed, online, offline, pending, and pending-deletion devices. Adds an issuance timestamp. |
| OS update install | `machine.{machineId}.os-update-install` | Sends update identifiers and restart scheduling fields for one device and request. |
| OS update policy state | `machine.{machineId}.os-update-policy-state` | Sends durable state; the agent keeps the highest sequence in the wider delivery protocol. |
| OS update restart | `machine.{machineId}.os-update-restart` | Carries restart mode, countdown, validity, offline behavior, and reconnect window. |
| OS update scan | `machine.{machineId}.os-update-scan` | Requests an immediate OS update report. |
| Package adopt | `machine.{machineId}.package-adopt` | Uses an extended 1,800-second result timeout for reinstall-like work. |
| Package update | `machine.{machineId}.package-update` | Carries source, package reference, update mode, countdown, and deadline. |
| Script schedule | `machine.{machineId}.script-schedule-execution` | Uses core NATS and decrypts encrypted environment variables at send time. |
| Tool installation | `machine.{machineId}.tool-installation.v2` | Sends tool metadata, assets, download configuration, command arguments, and reinstall state. |
| Tool uninstall | `machine.{machineId}.tool-uninstall.v2` | Sends tool agent identity and tool type. |
| Tool update | `machine.{machineId}.tool-update.v2` | Uses a mapped tool-agent update and supports rollout delivery. |

The `.v2` subjects intentionally avoid legacy stream filters. This prevents an agent that listens to both the old and current paths from receiving the same command twice.

### Rollout and Target Semantics

`OpenFrameClientTarget.ID` is `openframe-client`. Client update, client feature flag, and tool update specifications mark their payloads as deliverable to every machine because one release or configuration is shared across the rollout. Per-machine commands instead carry a request target and machine ID.

`ClientUninstallDeliverySpec` broadens the allowed statuses because uninstall is the remaining command a device pending deletion may still need to receive. `PackageAdoptDeliverySpec` increases the result timeout to 1,800 seconds because adoption or reinstallation can outlive the normal delivery timeout.

### Wire Transformation and Secret Handling

`ScriptScheduleDeliverySpec` keeps encrypted environment variables in stored schedule data and invokes `wireForm` immediately before publication. It creates a tenant-scoped `EncryptionContext` using `SecretPurpose.SCRIPT_ENV_VAR`, then reveals the variables through the configured `EncryptionService`.

The encryption service is obtained through an `ObjectProvider`, allowing applications that never send scheduled scripts to start without encryption configuration. A failure to prepare a legacy message is logged and isolated to that message by `LegacyDeliveryRoute`; it does not prevent other machine messages from being attempted.

## Delivery Routes

`DeliveryRoute` defines a generation-aware transport abstraction. A route states which delivery types it supports, whether an agent version is reachable, whether all machines can be reached, whether offline commands are held, and how individual or bulk sends are performed.

### Engine Delivery Route

`EngineDeliveryRoute` is generation 1 and is the preferred route when Spring Cloud Stream delivery is enabled. It delegates to:

1. `DeliverySpecRegistry` for supported types and payload construction.
2. `DeliveryProperties` for per-type enablement.
3. `AgentVersionFloorResolver` for agent compatibility floors.
4. `DeliveryDispatcher` for dispatch, bulk dispatch, and rollout dispatch.

The route holds commands for offline machines and admits an agent only when the type is enabled and the agent version satisfies the type's floor. Rollouts are allowed only when the corresponding delivery specification reports `canDeliverToEveryMachine()`.

### Legacy Delivery Route

`LegacyDeliveryRoute` is generation 0 and currently defines the script-schedule compatibility subject. It publishes the wire-form payload directly to `machine.{machineId}.script-schedule-execution` using core NATS. The route does not hold messages for offline machines because a plain publish is transient.

The legacy route publishes one seed at a time. It obtains the registered specification, builds the request, transforms the payload, and publishes it. This path intentionally omits the delivery block when the payload contract leaves it null, matching the older agent contract.

```mermaid
flowchart TD
    Seed["Delivery seed"] --> Select["Select highest reachable route generation"]
    Select --> Engine{{"Engine route available?"}}
    Engine -->|"Yes"| Enabled["Check type enablement and agent version floor"]
    Enabled --> Dispatch["DeliveryDispatcher"]
    Dispatch --> Stream["Current NATS delivery subject"]
    Engine -->|"No"| Legacy{{"Legacy subject exists?"}}
    Legacy -->|"Yes"| Wire["Build and wire-form payload"]
    Wire --> Core["Core NATS publish"]
    Legacy -->|"No"| Reject["No route for delivery type"]
```

## JetStream Consumption

`AbstractJetStreamPushListener` is the base for durable push consumers. At `ApplicationReadyEvent`, it obtains a JetStream context, creates a dispatcher, builds consumer configuration, and subscribes to the configured stream and subject.

Consumer configuration defaults are explicit:

- Explicit acknowledgement policy.
- Deliver all messages.
- Thirty-second acknowledgement wait.
- A maximum of fifty deliveries.
- Durable consumer name and delivery group supplied by the subclass.
- A filtered subject and delivery subject supplied by the subclass.

Existing consumers are updated in place. A 404 from JetStream management causes the durable consumer to be created. Other API failures are wrapped in `NatsException`. Messages are handed to `handleMessage` on a dispatcher-managed thread through `SystemJob.run`, making the listener's system work context explicit.

On shutdown, the subscription is unsubscribed and the dispatcher is drained for up to five seconds. The `isLastAttempt` helper lets subclasses distinguish the final delivery attempt at the configured maximum.

## Wire Models and Message Contracts

### Agent and Machine Events

The model package contains small event payloads for client connection, installed-agent, hostname, timezone, tool connection, user-installed-agent, and notification events. These classes are intentionally simple JavaBeans because their primary responsibility is stable JSON serialization and deserialization at the NATS boundary.

### Delivery Results

`DeliveryResultMessage` listens to stream `DELIVERY_RESULT` with subject filter `machine.*.delivery.result`. It carries the original `DeliveryRef`, a tolerant `DeliveryResult` enum, and an optional error. Unknown result enum values deserialize as null, allowing a newer agent to communicate with an older backend without rejecting the entire message.

### Package Status

`PackageAdoptStatusMessage` uses stream `PACKAGE_ADOPT_STATUS` and filter `machine.*.package-adopt.status`. It represents `DONE` and `FAILED` states and includes adoption outcomes such as `ADOPTED_IN_PLACE`, `REINSTALLED`, and `ALREADY_MANAGED`.

`PackageUpdateStatusMessage` uses stream `PACKAGE_UPDATE_STATUS` and filter `machine.*.package-update.status`. Its state model separates `WAITING`, `DONE`, and `FAILED` details. Waiting messages describe blockers and phases, successful messages describe upgrade results and reboot or relaunch requirements, and failed messages preserve agent-specific failure reasons and exit codes.

### OS Update Status and Reports

The OS update models distinguish commands from reports:

- `OsUpdateInstallMessage`, `OsUpdateRestartMessage`, `OsUpdateScanMessage`, and `OsUpdatePolicyStateMessage` are outbound delivery payloads.
- `OsUpdateInstallResultMessage` is an inbound per-update result on `OS_UPDATE_INSTALL_RESULT` with filter `machine.*.os-update.install-result`.
- `MachineOsUpdatesMessage` is an inbound report on `MACHINE_OS_UPDATES` with filter `machine.*.os-updates`.

The report deliberately keeps agent-added enum-like values as strings and ignores unknown JSON properties. This is a forward-compatibility choice: a report should remain consumable when the agent learns a new state before the backend does.

### RMM Execution

`CommandMessage` and `ScriptMessage` are core NATS outbound payloads for ad-hoc and saved-script execution. Their corresponding result types share the sealed `RmmResultMessage` base. `CommandResultMessage` and `ScriptResultMessage` are distinct Java types, so downstream processing can distinguish command and saved-script results without an in-payload discriminator.

The result base maps the agent's snake_case JSON fields to camelCase Java properties and preserves execution metadata such as output, exit code, duration, timeout, cancellation, and failure reason. `ScriptExecutionAcknowledgeMessage` represents acknowledgement of scheduled script execution.

## RMM and Package Helpers

### Script Argument Tokenization

`ScriptArgsTokenizer` converts each user-supplied argument string into positional argv tokens and flattens the results. Quoted spans remain a single token, whitespace separates unquoted tokens, and null or blank elements contribute nothing. A null input remains null to preserve the distinction between no arguments and an empty token list.

This is important because the agent passes the resulting values positionally to interpreters such as PowerShell or `sh`; the server does not send one shell command line for the agent to reinterpret.

### Scheduled Script Batches

`ScriptScheduleBatch` creates one `ScriptScheduleExecutionItem` per script in a schedule. Schedule-specific arguments and environment variables override the script defaults, while code, shell, privilege level, and timeout come from the script. Arguments are tokenized before being placed on the wire. The resulting batch is later processed by `ScriptScheduleDeliverySpec`, which reveals encrypted environment variables.

### Package Update Wire Conversion

`PackageUpdateWire` converts domain package update requests into NATS delivery seeds. It maps source origins to wire values, creates manager-specific package references, and derives countdown and deadline fields from the selected update mode. It also provides separate builders for deadline-forced and user-approved force operations; user approval produces a zero countdown and an explicit user origin.

## End-to-End Message Flow

```mermaid
sequenceDiagram
    participant Domain as "OpenFrame delivery logic"
    participant Spec as "Delivery specification"
    participant Route as "Engine or legacy route"
    participant Publisher as "NATS publisher"
    participant Agent as "OpenFrame agent"
    participant Result as "JetStream result consumer"

    Domain->>Spec: Create delivery request from seed
    Spec->>Spec: Build payload and subject
    Spec->>Route: Return typed DeliveryRequest
    Route->>Publisher: Publish on machine subject
    Publisher->>Agent: Deliver command or state
    Agent-->>Publisher: Publish result or status
    Publisher-->>Result: Store in JetStream stream
    Result->>Result: Dispatch and acknowledge message
```

## Configuration and Operational Behavior

### Activation Conditions

- The lazy connection configuration requires the NATS client and NATS Spring auto-configuration classes.
- It remains inactive when the standard NATS auto-configuration is explicitly excluded.
- Delivery specifications, routes, and `NatsDeliveryPublisher` require `spring.cloud.stream.enabled` to be true.
- A NATS server must be present in `nats.spring.server` for the lazy connection to connect.

### Reliability Boundaries

The current engine route delegates offline retention and result handling to the delivery engine and its policies. The legacy script-schedule route uses core NATS and therefore does not retain a message for an agent that is not subscribed at publication time. Durable JetStream listeners retry according to explicit acknowledgement, acknowledgement wait, and maximum delivery settings supplied by `AbstractJetStreamPushListener`.

### Compatibility Rules

- `.v2` command subjects isolate current delivery traffic from legacy stream filters.
- Legacy script schedules retain their original core NATS subject.
- Unknown enum values are frequently read as null in inbound status models.
- Unknown JSON properties are ignored in agent-owned reports and status messages.
- `DeliveryRef` is included where the current delivery protocol needs correlation, while older legacy payloads may omit it.
- OS update installation results are per update, not per install command; delivery acknowledgement only indicates that the command was written down.

## Dependencies and Ecosystem Position

Data Nats is one artifact in the OpenFrame OSS Library publication. It composes with the library's delivery, data-document, crypto, and core abstractions and uses the NATS client stack at runtime.

The repository also consumes `async_nats` version `0.53.1` from the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs) as an ecosystem dependency. That Rust dependency is separate from the Java NATS connection classes described here; the Data Nats module's supplied source uses the Java `io.nats.client` APIs.

The library publishes `com.openframe.oss:openframe-data-nats` version `7.3.41`. The broader repository is consumed by OpenFrame OSS Tenant and other OpenFrame applications through its published artifacts, but this module's runtime behavior remains the NATS transport and message-contract boundary described above.

## Design Guidance for Maintainers

When adding a delivery type:

1. Add a seed that contains the fields needed to build the agent payload.
2. Add a `DeliverySpec` implementation with a unique `DeliveryType`, payload class, subject template, and explicit rollout or offline semantics.
3. Decide whether the subject must be versioned to avoid legacy stream overlap.
4. Register any required mappings or message models with the surrounding delivery configuration.
5. Add inbound status models with tolerant deserialization when the agent may evolve independently.
6. Keep secret decryption in `wireForm`, immediately before publication, and use the tenant-specific encryption context.

When adding a JetStream listener, provide stream, filter subject, durable consumer, delivery group, delivery subject, and message handling semantics through a subclass of `AbstractJetStreamPushListener`. Preserve explicit acknowledgement and shutdown cleanup behavior.

When changing a public wire model, treat subject names, stream names, JSON field names, enum values, null semantics, and retry behavior as compatibility surfaces. Agent versions may not upgrade at the same time as the backend.
