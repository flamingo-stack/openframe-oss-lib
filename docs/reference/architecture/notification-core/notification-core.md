# Notification Core

## Purpose

The Notification Core module is the policy and delivery boundary for application notifications. It converts typed notification seeds into validated, immutable notification commands, broadcasts those commands to the persistence and delivery pipeline, and exposes extension points for channel delivery and read-state reactions.

The module is published as `com.openframe.oss:openframe-notification-core` at version `7.3.41`. It is designed to be consumed by OpenFrame services rather than to own a particular transport provider. Provider-specific implementations, including mail delivery, are supplied by adjacent modules such as Notification Mail.

## Responsibilities

Notification Core provides five related responsibilities:

- **Emission:** `NotificationEmitter` resolves a notification type specification and emits a command without allowing notification failures to break the originating business operation.
- **Command validation:** `NotificationCommand` is an immutable boundary object that validates required notification fields and defensively copies attributes.
- **Channel extension:** `NotificationChannel` defines a provider-neutral delivery SPI for user recipients.
- **Read-state extension:** `NotificationReadEventListener` lets consumers react to persisted read or dismiss transitions.
- **Live read-state relay:** `NotificationReadEventNatsListener` forwards user read-state changes to NATS when cloud-stream integration is enabled.

The module also supplies a dedicated virtual-thread executor for notification channel work so an application does not silently fall back to an unbounded default executor.

## Architecture Overview

Notification Core sits between typed notification producers, notification type specifications, the broadcaster, persistence-backed notification state, and optional channel or NATS integrations.

```mermaid
flowchart LR
    Producer["Business Flow"] --> Seed["Notification Request and Seed"]
    Seed --> Emitter["Notification Emitter"]
    Emitter --> Registry["Notification Type Registry"]
    Registry --> Spec["Notification Type Specification"]
    Spec --> Command["Immutable Notification Command"]
    Command --> Broadcaster["Notification Broadcaster"]
    Broadcaster --> Store["Notification Persistence and Fanout"]
    Store --> Channel["Notification Channels"]
    Store --> ReadEvent["Persisted Read-State Event"]
    ReadEvent --> Listener["Read-State Listeners"]
    Listener --> Nats["NATS Read-State Relay"]
```

The implementation shown in this module depends on contracts supplied by the notification data and messaging layers:

- Notification documents and enums come from the data model, including `Notification`, `NotificationCategory`, `NotificationSettingGroup`, `NotificationSeverity`, and recipient types.
- Notification broadcasting and type registration are consumed as service/specification contracts. Their implementations are outside the provided component set.
- NATS publication uses `NotificationNatsPublisher` and `NotificationEventType` from the data NATS layer.
- Mail or other provider implementations can implement `NotificationChannel` without changing the emitter or command model.

## Notification Emission

### Notification Emitter

`NotificationEmitter` is the application-facing service. A caller provides a `NotificationRequest`; the emitter obtains its `NotificationSeed`, reads the seed's `NotificationType`, and asks `NotificationTypeRegistry` for the matching `NotificationTypeSpec`.

The emitter then builds a `NotificationCommand` by invoking the specification for each derived field:

1. Cast the seed to the class declared by `NotificationTypeSpec.getSeedClass()`.
2. Project client-visible attributes with `attrs(seed)`.
3. Resolve the audience, title, description, severity, category, optional settings group, optional entity reference, and optional Apple push category.
4. Preserve the caller's correlation identifier.
5. Submit the completed command to `NotificationBroadcaster.broadcast()`.

The seed-to-spec cast is an intentional wiring check. If a type is registered with a specification for the wrong seed class, the failure occurs while constructing the command instead of later in a specification implementation.

### Failure Isolation

Both overloads of `notify` are deliberately non-throwing:

- `notify(request)` delegates with no correlation identifier.
- `notify(request, correlationId)` catches runtime failures from registry lookup, seed conversion, specification evaluation, command construction, and broadcasting.
- The failure is logged with the notification type.
- The exception is swallowed so a defect in notification handling cannot fail the business flow that emitted the notification.

This behavior means callers should not use `NotificationEmitter.notify` as an acknowledgement that a notification was persisted or delivered. Operational monitoring must use logs and downstream delivery or persistence telemetry.

## Type Specifications

`NotificationTypeSpec<S>` is the typed policy contract for one notification type. Each implementation owns the mapping from a domain seed to the notification representation seen by clients and delivery providers.

| Contract | Responsibility |
|---|---|
| `getType()` | Identifies the notification type handled by the specification. |
| `getSeedClass()` | Declares the seed class required by the specification. |
| `attrs(seed)` | Produces the stored/client-visible attribute projection. |
| `getSettingsGroup()` | Provides an optional notification-settings group. |
| `category(seed)` | Classifies the notification. |
| `entity(seed)` | Provides an optional related entity reference. |
| `severity(seed)` | Supplies the notification severity. |
| `audience(seed)` | Determines the intended recipients. |
| `composeTitle(seed)` | Produces the user-facing title. |
| `composeDescription(seed)` | Produces the user-facing description. |
| `getApplePushCategory()` | Provides the optional iOS action-button category. |

The interface intentionally does not provide a default entity implementation. A specification must make the entity decision explicitly, preventing a new notification type from silently omitting entity context.

`Attrs` is the sole seed-to-attributes projection point. Keeping this mapping in the type specification gives notification types a single, reviewable place to define the data exposed to clients.

## Command Model

`NotificationCommand` is a final, immutable command passed to the broadcaster. It carries:

- Required presentation data: title, severity, audience, type, attributes, and category.
- Optional context: description, correlation identifier, Apple push category, settings group, and entity reference.

Construction enforces the following invariants:

- The title must not be blank.
- Severity, audience, type, attributes, and category must be non-null.
- Attributes are copied with `Map.copyOf`, so later mutations to the source map cannot change the command.

The command is therefore a stable hand-off between notification policy and downstream broadcasting. It does not perform persistence, recipient expansion, channel selection, or provider calls itself.

## Channel Delivery SPI

`NotificationChannel` is the provider-neutral delivery interface. An implementation supplies a stable channel `name()` and a `deliver` method receiving:

- `userId`, the recipient user identifier.
- `Notification`, the persisted notification document.
- `NotificationCategory`, the category used to select or interpret delivery behavior.

Channel implementations must not throw when a recipient is unreachable or a provider is unavailable. Delivery is intentionally isolated from the notification flow: a dead provider must not fail notification creation or other channels. The module-owned executor is available for consumers that run channel delivery asynchronously.

The SPI is compatible with multiple delivery mechanisms. A mail implementation can live in Notification Mail, while in-app or push implementations can be supplied by a consuming service.

## Read-State Processing

### Read-State Listener SPI

`NotificationReadEventListener` reacts to a persisted read-state transition. It is invoked synchronously after the state write, so implementations must return quickly or hand work to their own asynchronous machinery.

Listener failures are isolated by the surrounding read-state dispatch behavior: a throwing listener is logged and skipped, and cannot change the mutation result or prevent other listeners from running. This allows live updates, push retraction, and other reactions to evolve independently.

### NATS Read-State Relay

`NotificationReadEventNatsListener` is a Spring service enabled only when `spring.cloud.stream.enabled` is true. Its processing flow is:

1. Ignore events whose recipient type is not `USER`.
2. Convert the persisted transition name to the corresponding `NotificationEventType`.
3. Call `NotificationNatsPublisher.publishReadStateToUser` with the recipient ID, notification IDs, and event type.

The event is deliberately published with notification IDs at the top level and no top-level notification ID. This preserves compatibility with web clients that guard against read or deleted payloads lacking an individual ID. Any change to that wire shape must be coordinated with those clients.

```mermaid
sequenceDiagram
    participant Mutation as "Read-State Mutation"
    participant Store as "Notification State Store"
    participant Listener as "Read-State Listener"
    participant Nats as "Notification NATS Publisher"
    participant Clients as "Open Web Tabs and Devices"

    Mutation->>Store: Persist read or dismiss transition
    Store->>Listener: Notify persisted transition
    Listener->>Listener: Ignore non-user recipients
    Listener->>Nats: Publish user notification IDs and transition
    Nats-->>Clients: Deliver live read-state update
```

## Executor Configuration

`NotificationChannelExecutorConfig` registers the bean named `notificationChannelExecutor`. It creates an executor with `Executors.newVirtualThreadPerTaskExecutor()`.

The executor is owned by the library so asynchronous channel work has a predictable execution resource even when a consuming application does not define a default executor. Consumers that use Spring asynchronous execution should reference this bean where appropriate rather than relying on an application-wide fallback.

The configuration does not define provider retry policy, persistence transactions, or delivery scheduling. Those concerns remain with the broadcaster, channel implementation, or consuming service.

## End-to-End Flow

```mermaid
flowchart TD
    Start["Domain Event or Service Action"] --> Request["Create Notification Request"]
    Request --> Emit["Notification Emitter"]
    Emit --> Lookup["Resolve Type Specification"]
    Lookup --> Project["Project Seed to Notification Fields"]
    Project --> Validate["Validate and Freeze Command"]
    Validate --> Broadcast["Broadcast Command"]
    Broadcast --> Persist["Persist Notification"]
    Persist --> Deliver["Fan Out to Channels"]
    Deliver --> Complete["Business Flow Continues"]
    Emit -.-> Swallow["Log Runtime Failure and Continue"]
    Lookup -.-> Swallow
    Project -.-> Swallow
    Validate -.-> Swallow
    Broadcast -.-> Swallow
```

The dotted path represents the emitter's failure-isolation boundary. Channel-level failures are separately constrained by the `NotificationChannel` contract and should not be allowed to invalidate notification creation.

## Integration Boundaries

### Data Model

Notification Core uses notification document types from the data Mongo common layer. The provided components reference the notification document, category, severity, settings group, recipient type, and read-state concepts. Persistence repositories and document definitions are owned by the data modules rather than by this core module.

### Messaging

The optional read-state relay uses the data NATS layer. Standard NATS client and JetStream functionality is supplied by the upstream NATS Rust Client artifact, while the Java-facing notification publisher contract is supplied by OpenFrame's data NATS module.

### Mail Delivery

Notification Mail supplies concrete email services, including SMTP and HubSpot-backed implementations. Those services are downstream channel/provider concerns; Notification Core remains independent of their credentials, transport configuration, and provider APIs.

### Consuming Services

Services consuming `com.openframe.oss:openframe-notification-core:7.3.41` can register notification type specifications, provide a broadcaster implementation, add channel implementations, and register read-state listeners. They should treat the public command, SPI, and specification contracts as integration surfaces because the library is consumed by other OpenFrame repositories.

## Operational Considerations

- **Correlation:** Supply a correlation identifier when a notification should be associated with a request, job, or domain operation. The value is carried on `NotificationCommand` but is optional.
- **Observability:** Emission failures are logged and swallowed. Alerting should therefore monitor the relevant error log rather than relying on exceptions at the business boundary.
- **Compatibility:** Keep NATS read-state payload shape compatible with existing clients, particularly the absence of a top-level notification ID.
- **Isolation:** Keep channel providers defensive and non-throwing for unreachable recipients and provider outages.
- **Immutability:** Treat command attributes as read-only after construction.
- **Threading:** Use the library-provided `notificationChannelExecutor` for channel work that needs asynchronous execution.
- **Type Registration:** Ensure each `NotificationType` maps to a specification with the matching seed class; the emitter's cast is the intended early detection mechanism.

## Public Component Summary

| Component | Role |
|---|---|
| `NotificationEmitter` | Resolves notification specifications, builds commands, and broadcasts them with failure isolation. |
| `NotificationChannel` | Defines provider-neutral delivery behavior. |
| `NotificationChannelExecutorConfig` | Registers the virtual-thread executor for channel work. |
| `NotificationReadEventListener` | Defines reactions to persisted read-state transitions. |
| `NotificationReadEventNatsListener` | Publishes user read-state transitions to NATS when enabled. |
| `NotificationCommand` | Validated immutable hand-off from notification policy to broadcasting. |
| `NotificationTypeSpec` | Defines typed seed projection and presentation policy for one notification type. |

## Extension Checklist

When adding a notification type or integration:

1. Define a seed implementing the notification seed contract.
2. Implement a `NotificationTypeSpec` for that seed class.
3. Register the specification in the notification type registry.
4. Define required attributes, category, audience, severity, and presentation text explicitly.
5. Decide whether settings-group and entity metadata are applicable.
6. Add or update a broadcaster/channel integration without making provider failures escape the notification boundary.
7. If read-state behavior is needed, implement `NotificationReadEventListener` and keep the callback fast.
8. If changing NATS read-state payloads, verify compatibility with existing web clients before publishing the change.
