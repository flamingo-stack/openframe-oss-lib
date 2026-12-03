# Event Publishing

## Purpose

The Event Publishing module provides the transactional bridge between MongoDB aggregate writes and downstream event consumers. It captures changes made through Spring Data repositories in a MongoDB outbox, assigns a stable aggregate type and tenant identity, and exposes versioned event records for transport through the surrounding event infrastructure.

The module is published as `com.openframe.oss:openframe-event-publishing:7.3.41`. It is a library rather than a standalone service: applications contribute aggregate specifications and repositories, while this module supplies configuration, interception, persistence, validation, topic naming, and transaction boundaries.

The design has four important properties:

- **Transactional capture:** the aggregate write and its outbox row are committed together.
- **Explicit opt-in:** global and per-type switches control whether publishing is active.
- **Schema discipline:** consumers receive a `PublishedRecord` with a schema version and a public event DTO, not a MongoDB document.
- **Startup safety:** invalid specifications, repository layouts, and unsupported write methods fail fast instead of silently losing events.

## Architecture Overview

```mermaid
flowchart LR
    App["Application service"] --> Config["Spring Boot auto-configuration"]
    App --> Repository["Spring Data repository"]
    Repository --> Interceptor["Publishing repository interceptor"]
    Interceptor --> Transaction["Mongo transaction runner"]
    Transaction --> Aggregate["Aggregate document"]
    Transaction --> Outbox["MongoDB event_outbox"]
    Outbox --> Debezium["Outbox transport or Debezium router"]
    Debezium --> Topics["Event topic and dead-letter topic"]
    Topics --> Consumer["Event processing consumers"]
    Registry["Aggregate specification registry"] --> Interceptor
    Registry --> Catalog["Event topic catalog"]
    Catalog --> Topics
```

At startup, auto-configuration assembles the registry and topic catalog whenever MongoDB is enabled, and binds event properties in every application context. When publishing is enabled, repository post-processing adds the publishing interceptor and startup checks inspect the resulting repository proxies. An enabled repository write then participates in the same MongoDB transaction as its outbox insert.

The outbox is later consumed by the transport layer. The event-publishing module does not itself implement Kafka, Debezium, or JetStream delivery. Its topic catalog and record contract are designed to be consumed by adjacent event-processing and data-integration modules.

## Module Boundaries

### Public Event Contract

The public contract is intentionally small:

- `PublishedEvent` is a marker interface for an aggregate-specific event DTO. Implementations expose only fields intended for consumers; MongoDB persistence details remain private.
- `PublishedRecord<E>` wraps the event with `tenantId`, the aggregate `version`, a `deleted` flag, and `schemaVersion`.
- `PublishedRecord.CURRENT_SCHEMA_VERSION` is `1`. A consumer can reject a record produced with a newer schema version rather than attempting an unsafe decode.
- A delete record has `deleted: true` and a null event payload. This preserves the aggregate identity and versioning metadata while representing removal as a tombstone-compatible message.

The source definitions are [PublishedEvent](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/spec/PublishedEvent.java) and [PublishedRecord](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/model/PublishedRecord.java).

### Topic Catalog

`EventTopicCatalog` is the single naming authority for published event topics and dead-letter topics. Given a configured prefix and an aggregate type name, it produces:

- an event topic formed as `topicPrefix + typeName`;
- a dead-letter topic formed by appending `-dlt` to the event topic.

The catalog reads aggregate type names from `AggregateSpecRegistry`, sorts them for deterministic output, and returns both the event and dead-letter definition for every registered type. It deliberately includes topics even when a per-type switch is off. This allows a type to be enabled later without requiring topic creation order to match feature rollout order.

The source definition is [EventTopicCatalog](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/topic/EventTopicCatalog.java).

### Configuration and Feature Switches

`EventsProperties` binds the `openframe.events` namespace:

```yaml
openframe:
  events:
    enabled: true
    topics:
      device:
        enabled: true
```

The switches operate at two levels:

1. `openframe.events.enabled` is the global publishing switch.
2. `openframe.events.topics.<type>.enabled` controls a registered aggregate type.

`EventsAutoConfiguration` binds these properties and imports the published-topic support in every service, including services that do not use MongoDB. `AggregateSpecAutoConfiguration` imports the aggregate registry and topic catalog only when `spring.data.mongodb.enabled` is true. `OutboxAutoConfiguration` activates the transaction runner, publisher, repository checks, and publishing post-processor only when both MongoDB and global event publishing are enabled.

If global publishing is off but a per-type switch is on, `PublishingSwitchedOffAutoConfiguration` logs a warning explaining that no event is published or processed. If global publishing is on and a type is enabled without a matching aggregate specification, `PublishedAggregateStartupCheck` throws an `IllegalStateException`. Unknown but disabled names produce a warning, which helps distinguish typos from configuration written for a newer image.

The transaction runner is lazy. An application with publishing disabled does not need to create a Mongo transaction manager merely because the library is on its classpath.

The source definitions are [EventsProperties](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/EventsProperties.java), [EventsAutoConfiguration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/EventsAutoConfiguration.java), [AggregateSpecAutoConfiguration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/AggregateSpecAutoConfiguration.java), [OutboxAutoConfiguration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/OutboxAutoConfiguration.java), [OutboxIndexAutoConfiguration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/OutboxIndexAutoConfiguration.java), and [PublishingSwitchedOffAutoConfiguration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/PublishingSwitchedOffAutoConfiguration.java).

### MongoDB Outbox Persistence

`OutboxEvent` maps to the `event_outbox` MongoDB collection and contains:

| Field | Role |
| --- | --- |
| `id` | MongoDB identifier for the outbox row |
| `aggregateType` | Registered type used to route the event |
| `aggregateId` | Identifier of the changed aggregate |
| `tenantId` | Tenant scope carried to consumers |
| `occurredAt` | Event time and TTL-index field |
| `payload` | Public event fields, or an explicitly written null for a delete |

The payload is written even when null. This is required by the outbox router: a null payload can become a transport tombstone while still retaining the row key and routing metadata.

`OutboxIndexInitializer` creates the `event_outbox_occurredAt_ttl` index during lifecycle phase zero. Rows expire after seven days, giving the transport pipeline time to recover from an outage without retaining already-routed events indefinitely. Index creation is explicit because Mongo auto-index creation is not assumed to be enabled.

The source definitions are [OutboxEvent](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/persistence/OutboxEvent.java) and [OutboxIndexInitializer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/persistence/OutboxIndexInitializer.java).

## Write Capture Flow

```mermaid
sequenceDiagram
    participant Caller as "Application caller"
    participant Repo as "Spring Data repository"
    participant Interceptor as "Publishing interceptor"
    participant Tx as "Mongo transaction runner"
    participant Mongo as "MongoDB"
    participant Transport as "Outbox transport"

    Caller->>Repo: Save or delete aggregate
    Repo->>Interceptor: Intercept repository write
    Interceptor->>Tx: Start required transaction
    Tx->>Mongo: Write aggregate document
    Tx->>Mongo: Insert event_outbox row
    Mongo-->>Tx: Commit result
    Tx-->>Interceptor: Return document or result
    Interceptor-->>Caller: Return repository result
    Transport->>Mongo: Read committed outbox row
    Transport->>Transport: Route by aggregate type
```

The repository interception model covers the standard Spring Data write methods represented by the internal `PublishedRepositoryWrites` contract:

- `save`, `saveAll`, `insert`, and `insert(Iterable)` publish changes;
- `deleteById`, `delete`, `deleteAllById`, `deleteAll(Iterable)`, and `deleteAll` publish deletes.

The aggregate version is essential. Published repositories must expose a Mongo `@Version` field so consumers can order changes. The interceptor and its startup checks also distinguish document writes from delete operations, allowing a delete to produce a tombstone record even though the document is no longer available after the operation.

Writes made directly through `MongoTemplate` or another path outside the recognized repository proxy are not intercepted. Custom writes should use the module's explicit publisher API rather than bypassing the repository contract.

## Repository Safety Checks

`PublishingRepositoryStartupCheck` inspects Spring Data repository factory metadata after singleton initialization. For each repository whose document is covered by an aggregate specification, it verifies that:

- no document has more than one publishing repository;
- the document has a Mongo version field;
- the repository proxy contains `PublishingRepositoryInterceptor`;
- no query method uses `@Update`, because it returns no changed documents to publish;
- derived deletes do not return only a count or boolean, because the deleted documents cannot then be represented;
- application repository methods do not misuse the library's internal publishing annotations;
- every base write method is represented by `PublishedRepositoryWrites` and therefore cannot silently escape publication after a Spring Data upgrade.

These checks are deliberately stricter than ordinary repository validation. A repository that is unused in a particular service may be absent, but a repository that exists for a published document must be wired in a way that makes its events observable. A service can therefore share the same aggregate specification library while publishing only the documents for which it has tenant-aware repositories.

The source definitions are [PublishedRepositoryWrites](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/repository/PublishedRepositoryWrites.java) and [PublishingRepositoryStartupCheck](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/repository/PublishingRepositoryStartupCheck.java).

## Transaction Semantics and Error Translation

`MongoTransactionRunner` creates a local `MongoTransactionManager` with primary read preference and required propagation. It is intentionally not registered as the application's general transaction manager: doing so could turn unrelated dormant `@Transactional` methods into Mongo transactions. The runner is used specifically around the aggregate and outbox writes.

The runner does not retry a failed transaction. A repository save may already have incremented the in-memory version, so replaying the same action could overwrite a competing write. Instead, it translates selected Mongo failures into Spring exceptions:

| Mongo condition | Translated result | Meaning |
| --- | --- | --- |
| Write conflict, code `112` | `OptimisticLockingFailureException` | Another writer changed the aggregate; the caller should resolve the conflict |
| Transient transaction error label | `TransientDataAccessResourceException` | Infrastructure or failover condition that may be retried by a higher-level policy |
| Duplicate key, including code `11000` | `DuplicateKeyException` | The operation violated a uniqueness constraint |
| Other failure | Original failure | No broader classification is imposed |

The source definition is [MongoTransactionRunner](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/transaction/MongoTransactionRunner.java).

## Mongo Availability Classification

`MongoUnavailability.isMongoUnavailable` is a shared retry classification used by processing listeners and backfill work. It walks the complete cause chain because Spring may wrap a driver exception in `DataAccessResourceFailureException`.

It treats socket failures, Mongo timeouts, not-primary and recovering-node errors, data-access resource failures, transient transaction labels, and `RetryableWriteError` as Mongo unavailability. It deliberately excludes `OptimisticLockingFailureException` and `MongoSocketReadTimeoutException`: a write conflict is an application-level concurrency result, while a read timeout is treated as a slow query rather than an outage suitable for indefinite retry.

The source definition is [MongoUnavailability](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/api/util/MongoUnavailability.java).

## Event Lifecycle

```mermaid
flowchart TD
    Start["Application starts"] --> Switch["Evaluate global and per-type switches"]
    Switch -->|"Publishing disabled"| Plain["Keep repositories plain and log enabled-topic warnings"]
    Switch -->|"Publishing enabled"| Specs["Load aggregate specifications"]
    Specs --> Validate["Validate enabled types and repository proxies"]
    Validate -->|"Invalid"| Fail["Fail startup"]
    Validate -->|"Valid"| Index["Ensure seven-day outbox TTL index"]
    Index --> Write["Capture versioned aggregate write"]
    Write --> Atomic["Commit aggregate and outbox row together"]
    Atomic --> Route["Route by catalog topic"]
    Route --> Consume["Consume event or dead-letter record"]
```

## Integration With the Wider Platform

Event Publishing is the producer-side foundation for the OpenFrame event pipeline:

- The **NATS and JetStream** libraries provide transport primitives and durable stream or consumer behavior used elsewhere in the platform; they are not implemented by this module.
- The **Event Processing** module defines processing-side topic configuration and event topic names. Event Publishing's catalog is the producer-side naming source for aggregate topics and dead-letter topics.
- The **Data Kafka** and **Debezium initializer** modules provide Kafka configuration and connector lifecycle support for transporting MongoDB outbox changes.
- The **Stream Service Core** module consumes and deserializes downstream events after transport.
- The **Event Jobs** module can use the publication contract and Mongo availability classification for reconciliation or backfill workflows.

These integrations are intentionally separated. Event Publishing guarantees that a committed aggregate change has a corresponding outbox row; transport and consumers determine how that row is delivered, retried, projected, or dead-lettered.

## Operational Guidance

### Enabling Publishing Safely

1. Register an aggregate specification for each type to be published.
2. Ensure each published document has a Mongo version field.
3. Ensure the service has at most one repository for each published document.
4. Set `openframe.events.enabled` to `true`.
5. Enable only the desired `openframe.events.topics.<type>.enabled` entries.
6. Confirm startup checks pass and the outbox TTL index is created.
7. Verify that the downstream transport has created the catalog topics and their `-dlt` companions.

### Disabling Publishing

Set `openframe.events.enabled` to `false`. Repository publication infrastructure is not activated, and per-type settings do not cause writes or processing. If any per-type setting remains enabled, the library emits a warning so an accidental partial disable is visible in service logs.

### Diagnosing Missing Events

Check the following in order:

- whether global publishing and the aggregate-specific switch are enabled;
- whether the aggregate type exactly matches a registered specification;
- whether the write went through a recognized Spring Data repository;
- whether startup reported a missing interceptor, missing version field, unsupported `@Update` method, or an invalid delete return type;
- whether the aggregate and `event_outbox` row committed in the same Mongo transaction;
- whether the transport can read the row before its seven-day TTL expires;
- whether the event topic or dead-letter topic exists according to `EventTopicCatalog`.

A direct Mongo write will not create an outbox record, and an enabled topic without a matching specification is rejected at startup rather than producing a partially functioning publisher.

## Source Map

The module's principal implementation areas are:

- API contract: `api/model`, `api/spec`, and `api/topic`.
- Feature configuration: `config`.
- Outbox persistence: `persistence`.
- Repository interception and validation: `repository`.
- Mongo transaction handling: `transaction`.

The complete module source is available in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-event-publishing).