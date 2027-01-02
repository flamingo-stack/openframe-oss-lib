# Event Publishing

## Overview

The Event Publishing module provides the transactional boundary between MongoDB aggregate writes and downstream event consumers. It turns supported Spring Data repository changes into MongoDB outbox rows, preserves tenant and aggregate identity, records document versions, and exposes a stable published-event envelope for consumers.

The module is published as `com.openframe.oss:openframe-event-publishing` at version `7.3.41`.

Event Publishing is deliberately opt-in. Applications enable the feature globally and then enable individual aggregate types. When it is disabled, repositories remain ordinary Spring Data repositories and the module does not require the event transaction or outbox infrastructure for dormant applications.

## Responsibilities

Event Publishing has five primary responsibilities:

- Define the public event contract through `PublishedEvent` and `PublishedRecord`.
- Derive event and dead-letter topic names from the registered aggregate specifications.
- Intercept supported repository writes and publish their changes through an outbox transaction.
- Persist outbox rows in the tenant-scoped MongoDB `event_outbox` collection.
- Validate configuration and repository wiring at startup so that an enabled aggregate cannot silently fail to publish.

The module does not publish arbitrary MongoDB writes. Writes made directly through `MongoTemplate`, unsupported custom repository methods, or repository methods that cannot return the affected documents are outside the automatic publishing path.

## Architecture Overview

The module is organized around a registry-driven contract. Aggregate specifications describe the published aggregate types, while configuration selects which registered types are active. Repository infrastructure applies the publication behavior only to repositories whose document type has a matching specification.

```mermaid
flowchart LR
    Config["Events Configuration"] --> Registry["Aggregate Spec Registry"]
    Registry --> Catalog["Event Topic Catalog"]
    Registry --> Interceptor["Publishing Repository Interceptor"]
    Repository["Spring Data Repository"] --> Interceptor
    Interceptor --> Transaction["Mongo Transaction Runner"]
    Transaction --> Document["Aggregate Document"]
    Transaction --> Outbox["MongoDB Event Outbox"]
    Outbox --> Debezium["Debezium Outbox Router"]
    Debezium --> Topics["Event Topics"]
    Topics --> Consumers["Downstream Consumers"]
    Topics --> DeadLetter["Dead Letter Topics"]
```

The code shown for this module establishes the repository, transaction, and outbox sides of this flow. Debezium, topic creation, and downstream processing are supplied by surrounding platform modules and runtime infrastructure.

## Published Event Contract

### `PublishedEvent`

`com.openframe.publishing.api.spec.PublishedEvent` is a marker interface for an aggregate event DTO. Implementations represent only the public fields intended for consumers. They must not expose the MongoDB document itself.

This separation keeps persistence details private and allows a published event schema to remain stable even when the stored aggregate changes.

### `PublishedRecord`

`com.openframe.publishing.api.model.PublishedRecord<E extends PublishedEvent>` is the envelope delivered to consumers. It contains:

| Field | Meaning |
| --- | --- |
| `tenantId` | Tenant that owns the aggregate change. |
| `version` | Aggregate version used to order changes. |
| `deleted` | Whether the record represents deletion. |
| `schemaVersion` | Version of the published envelope schema. |
| `event` | Published event DTO, or `null` for a deletion. |

The current envelope schema is version `1`. Consumers are expected to reject a newer schema version that they do not understand. A deletion intentionally has a `null` event, allowing a tombstone-style record to communicate removal without exposing a deleted document.

The source contract is available in [`PublishedRecord.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/model/PublishedRecord.java) and [`PublishedEvent.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/spec/PublishedEvent.java).

## Topic Naming

`EventTopicCatalog` is the single naming authority for published event topics and their dead-letter topics. Given a configured prefix and an aggregate type name, it creates the event topic by concatenation:

```text
Event topic:       <topic-prefix><type-name>
Dead-letter topic: <topic-prefix><type-name>-dlt
```

`findAllTopics` obtains every type from `AggregateSpecRegistry`, sorts the type names, and returns both the event topic and its dead-letter topic for each type. It includes all registered specifications regardless of feature switches. This makes topic provisioning deterministic and permits a type to be enabled later without changing the catalog's naming rules.

The catalog is imported when MongoDB is enabled through `AggregateSpecAutoConfiguration`. Its source is available in [`EventTopicCatalog.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/topic/EventTopicCatalog.java).

## Configuration and Feature Switches

Event Publishing uses the `openframe.events` configuration prefix.

```yaml
openframe:
  events:
    enabled: true
    topics:
      device:
        enabled: true
      organization:
        enabled: false
```

The exact aggregate type names are determined by the registered `AggregateSpec` instances. A topic entry with `enabled: true` must name a registered type when the feature is active.

### Global Switch

`openframe.events.enabled` controls the publishing feature as a whole:

- `true` enables the outbox and repository publishing infrastructure when MongoDB is also enabled.
- `false`, or a missing value, leaves automatic publication disabled.
- A per-topic `enabled: true` setting cannot override a disabled global switch.

`PublishingSwitchedOffAutoConfiguration` logs a warning for each per-topic switch that is enabled while the global feature is off. This prevents a configuration mistake from appearing to work silently.

### Per-Type Switches

`EventsProperties` stores the global switch and a map of topic settings keyed by aggregate type. `PublishedAggregateStartupCheck` validates active entries against the `AggregateSpecRegistry`:

- An enabled topic without a registered aggregate specification causes startup failure.
- An unknown but disabled topic produces a warning, which can indicate a typo or configuration from a newer image.

This validation is intentionally strict only for enabled entries because an enabled aggregate with no specification would otherwise appear healthy while publishing nothing.

## Auto-Configuration Lifecycle

The auto-configuration classes divide startup responsibilities so applications that do not publish events do not acquire unnecessary MongoDB behavior.

### `EventsAutoConfiguration`

This configuration is available independently of MongoDB. It binds `EventsProperties` and imports the published aggregate topic support used by event-aware components.

### `AggregateSpecAutoConfiguration`

This configuration is conditional on `spring.data.mongodb.enabled`. It imports the aggregate specification registry and `EventTopicCatalog`, allowing topic discovery and aggregate metadata to be available wherever MongoDB-backed event behavior is used.

### `OutboxAutoConfiguration`

This configuration is enabled only when both `spring.data.mongodb.enabled` and `openframe.events.enabled` are true. It imports:

- `EventsConfiguration` for the lazy `MongoTransactionRunner` bean.
- `PublishedAggregateStartupCheck` for type-switch validation.
- `OutboxPublisher` and `PublishedAggregates` for publication operations and aggregate metadata.
- `PublishingRepositoryStartupCheck` for repository safety validation.
- A static `PublishingRepositoryPostProcessor` bean that attaches the publishing interceptor to eligible repositories.

The post-processor is declared as a static bean so it can participate in repository proxy creation without waiting for the surrounding configuration class.

### `OutboxIndexAutoConfiguration`

This configuration has the same MongoDB and global-switch conditions as the outbox configuration, but is separate so the remaining application context can load without requiring an active MongoDB server. It imports `OutboxIndexInitializer` to create the required TTL index.

### Lazy Transaction Infrastructure

`EventsConfiguration` creates `MongoTransactionRunner` lazily. An application with event publishing disabled therefore does not need to instantiate the transaction runner merely because the library is on its classpath.

## Repository Publication Path

The module instruments supported Spring Data repository operations. `PublishedRepositoryWrites` defines the write signatures recognized by the interceptor:

| Operation group | Methods |
| --- | --- |
| Changes | `save`, `saveAll`, `insert`, and `insert` for iterables |
| Deletions | `deleteById`, `delete`, `deleteAllById`, `deleteAll` for documents, and `deleteAll` |

Change operations are marked with `@PublishesChange`; deletion operations are marked with `@PublishesDelete`. These markers belong to the module's internal interception table and are not intended for application repository methods.

For a repository to publish automatically, its document must be covered by an aggregate specification. The repository must also have:

- A MongoDB `@Version` field, because event versions establish ordering.
- A `PublishingRepositoryInterceptor` in its proxy.
- No `@Update` query method that bypasses document materialization.
- No derived delete method that returns only a count or boolean instead of the deleted documents.
- No custom methods carrying the internal publishing annotations.
- Coverage for every Spring Data write method recognized by the module.

`PublishingRepositoryStartupCheck` enforces these rules after singleton initialization. It permits a service to have no repository for a published document, because a service may consume or inspect an aggregate without writing it. It rejects multiple repositories for the same published document because that would create ambiguous publication points.

Writes outside a supported repository, including direct `MongoTemplate` calls, are not automatically published. Custom writes should use the module's explicit `OutboxPublisher` API rather than attempting to annotate application repository methods with internal markers.

## Transaction and Consistency Model

`MongoTransactionRunner` executes the aggregate write and its corresponding outbox write through a MongoDB transaction with primary read preference and required propagation. The transaction is created only when publication is active.

```mermaid
sequenceDiagram
    participant Caller as "Application Service"
    participant Repo as "Spring Data Repository"
    participant Interceptor as "Publishing Interceptor"
    participant Tx as "Mongo Transaction Runner"
    participant Mongo as "MongoDB"
    participant Router as "Debezium Outbox Router"

    Caller->>Repo: Write aggregate
    Repo->>Interceptor: Intercept supported write
    Interceptor->>Tx: Begin required transaction
    Tx->>Mongo: Write aggregate with new version
    Tx->>Mongo: Insert event_outbox row
    Mongo-->>Tx: Commit
    Tx-->>Interceptor: Return write result
    Mongo-->>Router: Observe committed outbox row
    Router->>Router: Route event or tombstone
```

The runner does not retry a failed transaction. A save may already have incremented the in-memory document version, so replaying the same operation could overwrite a concurrent write. Instead, it translates important MongoDB failures for callers:

- MongoDB write conflict code `112` becomes `OptimisticLockingFailureException`.
- Transient transaction errors become `TransientDataAccessResourceException`.
- Duplicate-key failures, including code `11000`, become `DuplicateKeyException`.
- Other failures are rethrown without being disguised as availability failures.

`requireActiveTransaction` is available to code that must assert that transaction synchronization is active before performing an outbox-dependent operation.

## Outbox Persistence

`OutboxEvent` is stored in the tenant-scoped MongoDB collection `event_outbox`. Each row contains:

| Field | Purpose |
| --- | --- |
| `id` | MongoDB identifier for the outbox row. |
| `aggregateType` | Published aggregate type. |
| `aggregateId` | Identifier of the changed aggregate. |
| `tenantId` | Tenant ownership boundary. |
| `occurredAt` | Timestamp used for retention. |
| `payload` | Published payload map. |

The payload field is written even when it is `null`. This is required by the Debezium outbox routing model: a null payload can become a tombstone, which represents deletion downstream.

`OutboxIndexInitializer` explicitly creates the `event_outbox_occurredAt_ttl` index on `occurredAt`. The index has a seven-day TTL, long enough for the outbox rows to survive a Debezium outage while preventing indefinite retention. Index creation occurs at lifecycle phase `0`, after context refresh and before the application begins serving traffic.

The source files are available in [`OutboxEvent.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/persistence/OutboxEvent.java) and [`OutboxIndexInitializer.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/persistence/OutboxIndexInitializer.java).

## MongoDB Availability Classification

`MongoUnavailability.isMongoUnavailable` classifies failures that are useful to retry later because MongoDB cannot currently be reached. It walks the complete cause chain because Spring may wrap driver failures in `DataAccessResourceFailureException`.

It treats the following as unavailable conditions:

- `DataAccessResourceFailureException`.
- MongoDB socket and timeout exceptions.
- `MongoNotPrimaryException` and `MongoNodeIsRecoveringException`.
- MongoDB exceptions carrying the transient transaction error or `RetryableWriteError` labels.

Two cases are explicitly not classified as MongoDB unavailability:

- `OptimisticLockingFailureException`, which represents an application-level write conflict.
- `MongoSocketReadTimeoutException`, which is treated as a slow query rather than a reason to retry indefinitely.

This distinction allows processing and backfill callers to retry infrastructure outages without masking conflicts or query behavior as availability problems.

## Operational Behavior and Failure Modes

### Startup Failures

The application fails fast when:

- A topic is enabled without a matching aggregate specification.
- A published document repository has no `@Version` field.
- A repository is missing the publishing interceptor.
- A repository has an unsupported `@Update` method.
- A derived delete cannot return the deleted documents.
- More than one repository publishes the same document class.
- A repository write method is not covered by the internal write table.

These checks protect against silent data loss in the event stream. A service that intentionally has no repository for a published aggregate is valid and is logged as publishing no writes for that aggregate.

### Runtime Failures

At runtime, aggregate and outbox writes are committed together. If the transaction fails, neither side should be treated as successfully published. Callers receive a translated exception that distinguishes optimistic conflicts, transient transaction failures, duplicate keys, and other errors.

After commit, Debezium or equivalent outbox infrastructure is responsible for observing the row and forwarding the event. The seven-day TTL is therefore a recovery buffer, not a delivery acknowledgment mechanism.

## Integration Boundaries

Event Publishing is a library module used by OpenFrame services. Its main boundaries are:

- **Aggregate specifications:** define which documents and event types can be published.
- **Spring Data MongoDB:** supplies repository proxies, document metadata, versioning, and Mongo operations.
- **MongoDB:** stores the aggregate and the transactional outbox row.
- **Debezium outbox routing:** reads committed outbox rows and routes payloads to event topics.
- **Topic management and event processing:** consume `EventTopicCatalog` naming so provisioning and processing use the same event and dead-letter topic names.

The module is part of the Maven artifact `com.openframe.oss:openframe-event-publishing:7.3.41`. The repository also publishes the adjacent event-processing and event-jobs artifacts, but those are separate modules with their own runtime responsibilities.

## Source Component Map

| Area | Components |
| --- | --- |
| Public contract | `PublishedEvent`, `PublishedRecord`, `EventTopicCatalog`, `MongoUnavailability` |
| Configuration | `EventsAutoConfiguration`, `EventsConfiguration`, `EventsProperties`, `AggregateSpecAutoConfiguration`, `OutboxAutoConfiguration`, `OutboxIndexAutoConfiguration`, `PublishedAggregateStartupCheck`, `PublishingSwitchedOffAutoConfiguration` |
| Persistence | `OutboxEvent`, `OutboxIndexInitializer` |
| Repository safety | `PublishedRepositoryWrites`, `PublishingRepositoryStartupCheck` |
| Transactions | `MongoTransactionRunner` |

## Design Summary

Event Publishing uses a transactional outbox rather than attempting to publish directly from a repository method. The design keeps aggregate state and its event record in the same MongoDB transaction, makes publication opt-in at both global and aggregate levels, validates wiring before serving traffic, and gives consumers an explicit versioned envelope.

The resulting guarantees depend on the surrounding Debezium and topic-processing infrastructure for delivery after commit. Within the library's scope, the critical invariant is that a supported repository write cannot be considered successfully published unless its corresponding outbox operation participates in the same MongoDB transaction.
