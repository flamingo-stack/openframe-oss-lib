# Notification Core

## Purpose

The Notification Core module defines the application-neutral contracts and orchestration boundaries for creating, classifying, delivering, and synchronizing notifications. It is a Spring-based library artifact published as `com.openframe.oss:openframe-notification-core` at version `7.3.41`.

The module does not implement a concrete delivery provider. Instead, it supplies:

- A validated command object for notification creation.
- A type-specification SPI that maps domain seeds into client-visible notification data.
- A channel SPI for delivery providers such as mail or push.
- A dedicated executor for asynchronous channel work.
- A read-state listener SPI and a conditional NATS relay for live client synchronization.
- Transaction-event integration so notification commit listeners can be registered for programmatic transactions.

The module consumes notification documents and categories from the data model and uses the NATS notification publisher when Spring Cloud Stream is enabled.

## Module Position

Notification Core is a reusable backend library. Applications that publish notifications provide concrete implementations of its SPIs and compose it with persistence, NATS, and delivery-provider modules. The separate Notification Mail artifact supplies mail-specific services; Notification Core remains responsible for the common contracts and lifecycle boundaries.

```mermaid
flowchart LR
    Seed["Domain Notification Seed"] --> Spec["Notification Type Spec"]
    Spec --> Command["Notification Command"]
    Command --> Persist["Notification Persistence"]
    Persist --> Commit["Transaction Commit"]
    Commit --> Channels["Notification Channels"]
    Persist --> Read["Read State Transition"]
    Read --> Listener["Read State Listener"]
    Listener --> Nats["NATS User Subject"]
    Channels --> Provider["Delivery Provider"]
```

## Architecture Overview

The module is organized around four concerns:

1. **Notification Modeling** — `NotificationCommand` captures the normalized inputs needed to create a notification, while `NotificationTypeSpec` defines how a domain-specific seed becomes stored attributes and presentation text.
2. **Delivery Extension** — `NotificationChannel` is the provider-neutral delivery contract. Implementations must isolate provider failures so an unreachable recipient cannot fail notification processing.
3. **Execution and Transactions** — `NotificationChannelExecutorConfig` owns the executor used for channel work. `NotificationTransactionEventListenerFactory` narrows transactional event listener registration to notification broadcaster methods.
4. **Read-State Propagation** — `NotificationReadEventListener` receives persisted read-state changes. `NotificationReadEventNatsListener` relays user transitions to NATS when stream integration is enabled.

```mermaid
flowchart TD
    subgraph Modeling["Notification Modeling"]
        TypeSpec["Notification Type Spec"]
        Seed["Notification Seed"]
        Command["Notification Command"]
        Seed --> TypeSpec
        TypeSpec --> Command
    end

    subgraph Delivery["Delivery Boundary"]
        Channel["Notification Channel"]
        Executor["Virtual Thread Executor"]
        Provider["Provider Implementation"]
        Executor --> Channel
        Channel --> Provider
    end

    subgraph State["Read State"]
        Mutation["Persisted Read Mutation"]
        ReadSpi["Read Event Listener SPI"]
        Relay["Conditional NATS Relay"]
        Mutation --> ReadSpi
        ReadSpi --> Relay
    end

    Command --> Delivery
    Command --> Mutation
```

## Core Components

### Notification Channel

`com.openframe.notification.channel.NotificationChannel` is the delivery-provider SPI. Each implementation exposes a stable channel name through `name()` and delivers a notification through `deliver(String userId, Notification notification, NotificationCategory category)`.

The contract explicitly requires implementations not to throw when a recipient is unreachable or a provider is unavailable. Delivery is therefore treated as a best-effort side effect that must not cause the notification itself to fail. Implementations should catch provider-specific failures, record appropriate diagnostics, and return control to the caller.

The channel receives:

- The target user identifier.
- The persisted `Notification` document.
- The notification `NotificationCategory`, allowing providers to apply category-specific behavior.

### Notification Channel Executor Configuration

`com.openframe.notification.config.NotificationChannelExecutorConfig` registers the bean named `notificationChannelExecutor`. It creates an executor with `Executors.newVirtualThreadPerTaskExecutor()`.

This executor is library-owned so asynchronous channel work does not fall back to unbounded platform threads when a consuming application has no default executor. Consumers that use the named executor should preserve the provider-failure isolation required by `NotificationChannel`.

### Notification Command

`com.openframe.notification.service.NotificationCommand` is an immutable command object built with Lombok's builder. It captures the notification's content, targeting, classification, presentation metadata, and optional entity reference.

Its fields are:

| Field | Role |
|---|---|
| `title` | Required user-visible title. Blank values are rejected. |
| `description` | Optional user-visible detail. |
| `severity` | Required severity classification. |
| `correlationId` | Optional identifier for tracing or grouping related work. |
| `audience` | Required recipient audience. |
| `type` | Required notification type. |
| `attributes` | Required client-facing attribute map, defensively copied with `Map.copyOf`. |
| `applePushCategory` | Optional iOS action-button category. |
| `category` | Required notification category. |
| `settingsGroup` | Optional preference/settings group. |
| `entity` | Optional domain entity reference. |

Construction enforces these invariants:

- `title` must not be blank.
- `severity`, `audience`, `type`, `attributes`, and `category` must be non-null.
- The attributes map is immutable from the command consumer's perspective.

The constructor is package-private, so callers are expected to use the builder API exposed by the class. This keeps validation centralized at command creation time.

```mermaid
flowchart TD
    Input["Builder Inputs"] --> Validate["Validate Required Fields"]
    Validate -->|"Invalid"| Reject["Illegal Argument or Null Error"]
    Validate -->|"Valid"| Copy["Copy Attributes Map"]
    Copy --> Command["Immutable Notification Command"]
```

### Notification Type Specification

`com.openframe.notification.spec.NotificationTypeSpec<S extends NotificationSeed>` is the type-level SPI for turning a domain seed into notification data. It deliberately centralizes the projection that clients see.

A type specification provides:

- `getType()` — the notification type identifier.
- `getSeedClass()` — the seed class accepted by the specification.
- `attrs(S seed)` — the pure seed-to-attributes projection.
- `getSettingsGroup()` — an optional notification preference group.
- `category(S seed)` — the notification category.
- `entity(S seed)` — an optional entity reference.
- `severity(S seed)` — the notification severity.
- `audience(S seed)` — the target audience.
- `composeTitle(S seed)` — the user-visible title.
- `composeDescription(S seed)` — the user-visible description.
- `getApplePushCategory()` — an optional iOS action-button category.

The `entity(S seed)` method is intentionally abstract rather than having a permissive default. A type specification must make its entity behavior explicit, preventing a new specification from silently shipping without an entity decision.

The `attrs` method is described as the only place deciding what clients see in the stored attributes projection. Implementations should keep this transformation pure and deterministic, and should avoid leaking mutable input state.

### Notification Read-State Listener

`com.openframe.notification.readstate.NotificationReadEventListener` is an SPI invoked after a read-state write has been persisted. It is intended for side effects such as push retraction and live web updates.

The listener is called synchronously after the write, so implementations must return quickly or hand work to their own asynchronous machinery. A listener failure must be logged and skipped without changing the mutation result or preventing other listeners from running. This behavior defines a non-blocking extension boundary around read-state persistence.

### NATS Read-State Listener

`com.openframe.notification.service.NotificationReadEventNatsListener` is a Spring `@Service` implementation of `NotificationReadEventListener`. It is active only when the `spring.cloud.stream.enabled` property is present.

Its behavior is:

1. Ignore events whose recipient type is not `USER`.
2. Convert the read-state transition name to the corresponding `NotificationEventType`.
3. Publish notification identifiers and the event type to the recipient's NATS subject through `NotificationNatsPublisher.publishReadStateToUser`.

The relay intentionally publishes an id-less top-level payload containing only notification IDs. This preserves compatibility with older web clients that reject READ or DELETED payloads when a top-level notification ID is absent. Any payload-shape change must therefore be evaluated against that client guard before implementation.

```mermaid
sequenceDiagram
    participant Store as "Notification Store"
    participant Spi as "Read State Listener"
    participant Relay as "NATS Read Relay"
    participant Nats as "NATS Publisher"
    participant Tabs as "User Web Tabs"

    Store->>Spi: Persist transition
    Spi->>Relay: Notify changed state
    Relay->>Relay: Ignore non-user recipient
    Relay->>Nats: Publish notification IDs and event type
    Nats->>Tabs: Broadcast user read-state update
```

### Transaction Listener Factory

`com.openframe.notification.service.NotificationTransactionEventListenerFactory` extends Spring's `TransactionalEventListenerFactory`. Its `supportsMethod` implementation accepts only methods declared directly by `NotificationBroadcaster` and that are otherwise supported by the parent factory.

This restriction registers commit listeners for notifications written through programmatic transactions without broadly changing transactional listener behavior for unrelated application events. The factory is package-private, which keeps it an internal integration detail of the notification service.

## End-to-End Notification Flow

A typical notification flow is driven by a domain seed and a type specification:

1. A producer creates a domain-specific `NotificationSeed`.
2. The matching `NotificationTypeSpec` derives title, description, attributes, category, severity, audience, optional settings group, optional entity, and optional push category.
3. The producer builds a `NotificationCommand`, triggering required-field validation and defensive copying of attributes.
4. The notification is persisted by the surrounding notification service.
5. Transaction-aware notification listeners run at the appropriate commit boundary.
6. Configured channel implementations deliver the notification using the notification channel executor.
7. If a recipient later reads or dismisses the notification, persisted read-state listeners are invoked.
8. When Spring Cloud Stream is enabled and the recipient is a user, the NATS listener broadcasts the changed notification IDs to that user's active clients.

```mermaid
flowchart TD
    Domain["Domain Event"] --> Seed["Notification Seed"]
    Seed --> Spec["Notification Type Spec"]
    Spec --> Command["Validated Notification Command"]
    Command --> Transaction["Programmatic Transaction"]
    Transaction --> Stored["Stored Notification"]
    Stored --> Delivery["Channel Delivery"]
    Delivery --> Provider["Mail, Push, or Other Provider"]
    Stored --> ReadAction["User Read or Dismiss Action"]
    ReadAction --> ReadWrite["Persist Read State"]
    ReadWrite --> Relay["Optional NATS Relay"]
    Relay --> Clients["Open User Clients"]
```

## Integration Boundaries

### Persistence and Notification Documents

The module imports `Notification`, `NotificationCategory`, `NotificationSettingGroup`, and `NotificationSeverity` from the shared data model. Notification Core assumes those types define the persisted notification shape and classification vocabulary; it does not redefine them.

### NATS

The read-state relay depends on the shared `NotificationNatsPublisher` and `NotificationEventType` contracts. NATS propagation is conditional rather than intrinsic to every consumer: the relay is registered only when `spring.cloud.stream.enabled` is configured.

### Delivery Providers

Provider modules implement `NotificationChannel`. The module tree includes Notification Mail, which publishes `HubspotApiEmailService` and `SmtpEmailService`; those services are separate provider implementations and are not duplicated here. A provider should adapt its own API, honor the channel contract's non-throwing delivery requirement, and use the configured channel executor when performing asynchronous work.

### Transaction Infrastructure

The transaction listener factory is designed for notification methods declared by `NotificationBroadcaster`. The broadcaster itself was not included in the supplied core component set, so its concrete persistence and event-publication implementation is outside the verified scope of this document.

## Configuration and Runtime Behavior

| Concern | Configuration or contract | Runtime effect |
|---|---|---|
| Channel executor | Bean name `notificationChannelExecutor` | Uses one virtual thread per channel task. |
| NATS read-state relay | Property `spring.cloud.stream.enabled` | Registers the NATS listener when the property is present. |
| Channel failure handling | `NotificationChannel.deliver` contract | Provider or recipient failure must not fail notification processing. |
| Read listener failure handling | `NotificationReadEventListener` contract | A failing listener is logged and skipped. |
| Transaction listener scope | `NotificationTransactionEventListenerFactory` | Supports transactional methods declared by `NotificationBroadcaster`. |

## Design Invariants

- Notification commands are validated before they enter downstream processing.
- Notification command attributes are copied defensively and cannot be mutated through the original input map.
- Notification type specifications own the seed-to-client projection.
- Delivery is best effort and must not turn provider unavailability into notification failure.
- Read-state listeners run after persistence and must not alter the mutation result.
- User read-state events are relayed to NATS only when stream integration is enabled.
- Read-state relay payload compatibility with older clients is part of the public behavior.
- Transactional listener registration is narrowly scoped to notification broadcaster methods.

## Extension Guidance

When adding a notification type:

1. Define a `NotificationSeed` implementation containing only the data needed to compose the notification.
2. Implement `NotificationTypeSpec` for that seed.
3. Make the `attrs` projection explicit and stable because it determines client-visible stored attributes.
4. Decide category, severity, audience, entity reference, settings group, and iOS push category deliberately.
5. Build a `NotificationCommand` so required values are validated at the boundary.
6. Add or reuse delivery channels without allowing provider failures to escape `deliver`.
7. If a new read-state side effect is needed, implement `NotificationReadEventListener`, return quickly, and isolate failures.
8. If changing NATS read-state payloads, verify compatibility with clients that consume READ and DELETED events.

## Published Artifact and Consumers

Notification Core is published as:

```text
com.openframe.oss:openframe-notification-core:7.3.41
```

The repository ecosystem identifies OpenFrame OSS Tenant as a downstream Maven consumer of the OpenFrame OSS Library artifacts, including Notification Mail and the broader library set. The supplied ecosystem snapshot does not list a separate direct consumer row for Notification Core, so consumers should be treated as potentially transitive within the published library ecosystem.

## Source Files

The verified implementation files for this module are:

- [NotificationChannel.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/channel/NotificationChannel.java)
- [NotificationChannelExecutorConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/config/NotificationChannelExecutorConfig.java)
- [NotificationReadEventListener.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/readstate/NotificationReadEventListener.java)
- [NotificationCommand.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/service/NotificationCommand.java)
- [NotificationReadEventNatsListener.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/service/NotificationReadEventNatsListener.java)
- [NotificationTransactionEventListenerFactory.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/service/NotificationTransactionEventListenerFactory.java)
- [NotificationTypeSpec.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-core/src/main/java/com/openframe/notification/spec/NotificationTypeSpec.java)
