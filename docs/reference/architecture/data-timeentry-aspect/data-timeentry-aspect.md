# Data Timeentry Aspect

The Data Timeentry Aspect module provides Spring Boot auto-configuration for cascading changes related to time entries. It assembles a time-entry cascade service and an aspect that coordinates time-entry behavior with tickets and published aggregate topics.

The module is intentionally small: its public entry point is `TimeEntryCascadeAutoConfiguration`, while the cascade implementation is delegated to `TimeEntryCascadeService` and `TimeEntryCascadeAspect`.

## Module Scope

Data Timeentry Aspect is a Java and Spring Boot library published as `com.openframe.oss:openframe-data-timeentry-aspect` at version `7.3.41`.

The module contains one supplied core component:

- `TimeEntryCascadeAutoConfiguration` — enables and wires the time-entry cascade beans.

The auto-configuration references two implementation classes in the same module and three collaborators from other library modules:

- `TimeEntryCascadeService` — performs the service-level cascade work. Its repository dependency is `TimeEntryRepository`.
- `TimeEntryCascadeAspect` — applies the cascade behavior at the aspect boundary. It receives the cascade service, `TicketRepository`, and `PublishedAggregateTopics`.
- `TimeEntryRepository` — synchronous time-entry persistence abstraction from `openframe-data-mongo-sync`.
- `TicketRepository` — ticket persistence abstraction from `openframe-data-mongo-sync`.
- `PublishedAggregateTopics` — event-publishing topic configuration from `openframe-event-publishing`.

The supplied source exposes the composition and activation contract. The detailed join rules, pointcuts, repository queries, and event payload behavior belong to `TimeEntryCascadeService` and `TimeEntryCascadeAspect`, which are not included in the supplied core source excerpt.

## Architecture Overview

The module follows a small auto-configuration and aspect-service-repository design. Spring creates the service first, then injects it into the aspect together with ticket persistence and aggregate-topic configuration.

```mermaid
flowchart TD
    Application["Spring Boot Application"] --> AutoConfig["TimeEntryCascadeAutoConfiguration"]
    AutoConfig --> CascadeService["TimeEntryCascadeService"]
    AutoConfig --> CascadeAspect["TimeEntryCascadeAspect"]
    CascadeService --> TimeEntryRepo["TimeEntryRepository"]
    CascadeAspect --> CascadeService
    CascadeAspect --> TicketRepo["TicketRepository"]
    CascadeAspect --> TopicConfig["PublishedAggregateTopics"]
    TimeEntryRepo --> MongoSync["openframe-data-mongo-sync"]
    TicketRepo --> MongoSync
    TopicConfig --> EventPublishing["openframe-event-publishing"]
```

### Responsibilities

| Component | Responsibility | Boundary |
| --- | --- | --- |
| `TimeEntryCascadeAutoConfiguration` | Conditionally registers the cascade service and aspect as Spring beans | Spring Boot startup |
| `TimeEntryCascadeService` | Encapsulates time-entry cascade operations | Time-entry persistence |
| `TimeEntryCascadeAspect` | Connects cross-cutting cascade behavior to ticket changes and published topics | Application operations and event publication |
| `TimeEntryRepository` | Provides time-entry data access | Mongo-backed repository layer |
| `TicketRepository` | Provides ticket data access required by cascade handling | Mongo-backed repository layer |
| `PublishedAggregateTopics` | Supplies the configured topics used when aggregate changes are published | Event-publishing configuration |

## Auto-Configuration Lifecycle

`TimeEntryCascadeAutoConfiguration` is annotated with `@AutoConfiguration`, so it can be discovered by Spring Boot's auto-configuration mechanism when the artifact is on the application classpath.

The configuration is guarded by:

```java
@ConditionalOnProperty(
    name = "openframe.timeentry.cascade.enabled",
    havingValue = "true",
    matchIfMissing = true
)
```

This creates the following behavior:

1. If `openframe.timeentry.cascade.enabled` is `true`, the cascade beans are registered.
2. If the property is absent, the beans are registered because `matchIfMissing = true`.
3. If the property has any other value, including `false`, the configuration is skipped.
4. When enabled, Spring resolves `TimeEntryRepository`, creates `TimeEntryCascadeService`, resolves `TicketRepository` and `PublishedAggregateTopics`, and creates `TimeEntryCascadeAspect`.

```mermaid
flowchart TD
    Startup["Application Startup"] --> Discover["Discover Auto-Configuration"]
    Discover --> Property["Read openframe.timeentry.cascade.enabled"]
    Property --> Enabled{{"Enabled or Missing?"}}
    Enabled -->|"Yes"| ServiceBean["Create TimeEntryCascadeService"]
    ServiceBean --> AspectBean["Create TimeEntryCascadeAspect"]
    AspectBean --> Active["Cascade Integration Active"]
    Enabled -->|"No"| Disabled["Skip Cascade Bean Registration"]
```

## Bean Wiring

The configuration defines two beans.

### Time Entry Cascade Service

```java
@Bean
public TimeEntryCascadeService timeEntryCascadeService(
        TimeEntryRepository timeEntryRepository) {
    return new TimeEntryCascadeService(timeEntryRepository);
}
```

The service receives only `TimeEntryRepository` in the supplied configuration. This keeps time-entry persistence behind a dedicated abstraction and gives the aspect a focused service to invoke.

### Time Entry Cascade Aspect

```java
@Bean
public TimeEntryCascadeAspect timeEntryCascadeAspect(
        TimeEntryCascadeService timeEntryCascadeService,
        TicketRepository ticketRepository,
        PublishedAggregateTopics publishedTopics) {
    return new TimeEntryCascadeAspect(
            timeEntryCascadeService,
            ticketRepository,
            publishedTopics);
}
```

The aspect is composed from three collaborators:

- The cascade service, which owns time-entry-specific work.
- The ticket repository, which provides ticket state needed for the cascade boundary.
- Published aggregate topics, which provides event-publication topic information.

This composition makes the configuration layer responsible for dependency assembly rather than business logic.

## Data And Event Flow

The exact pointcut and operation names are not present in the supplied source. The following flow documents the observable collaboration implied by the constructor dependencies without asserting a specific ticket operation or event schema.

```mermaid
sequenceDiagram
    participant App as Application Operation
    participant Aspect as TimeEntryCascadeAspect
    participant Ticket as TicketRepository
    participant Service as TimeEntryCascadeService
    participant Entry as TimeEntryRepository
    participant Topics as PublishedAggregateTopics

    App->>Aspect: Enter intercepted operation
    Aspect->>Ticket: Read ticket context
    Aspect->>Service: Apply time-entry cascade
    Service->>Entry: Read or update time-entry state
    Service-->>Aspect: Return cascade result
    Aspect->>Topics: Resolve aggregate topic configuration
    Aspect-->>App: Complete operation
```

The aspect's dependency on `PublishedAggregateTopics` indicates that cascade processing participates in the repository's published-aggregate event model. The topic configuration object is not itself a transport client; it supplies topic metadata to the implementation that performs publication.

## Configuration

The feature property is:

```yaml
openframe:
  timeentry:
    cascade:
      enabled: true
```

To disable automatic registration of both beans:

```yaml
openframe:
  timeentry:
    cascade:
      enabled: false
```

Because the source sets `matchIfMissing = true`, omitting the property keeps the feature enabled. Applications that need an explicit opt-out should set the property to `false` in the relevant environment configuration.

### Configuration Precedence

The property controls the entire auto-configuration, not an individual bean. Disabling it prevents both `TimeEntryCascadeService` and `TimeEntryCascadeAspect` from being registered by this module.

```mermaid
flowchart LR
    PropertySource["Application Property Sources"] --> PropertyValue["openframe.timeentry.cascade.enabled"]
    PropertyValue --> Condition["ConditionalOnProperty"]
    Condition -->|"true or absent"| Register["Register Two Beans"]
    Condition -->|"false or other value"| Omit["Register Neither Bean"]
```

## Dependency Boundaries

### Persistence

`TimeEntryCascadeService` depends on `TimeEntryRepository`, which is supplied by the synchronous Mongo data layer. `TimeEntryCascadeAspect` additionally depends on `TicketRepository`. The aspect module therefore coordinates persistence abstractions but does not define the persistence implementation itself.

### Event Publication

`PublishedAggregateTopics` comes from the event-publishing module. The time-entry module consumes this configuration to align cascade-related publication with the application's aggregate-topic catalog. Transport, outbox handling, and transaction behavior remain owned by the event-publishing infrastructure.

### Spring Boot

The module relies on Spring Boot auto-configuration and conditional configuration. It does not require an application-specific configuration class when the artifact's auto-configuration metadata is correctly packaged and the required repository and publishing beans are available.

## Operational Behavior

When enabled, the module contributes cross-cutting behavior to the host application. Operators should verify the following at startup:

- The `openframe.timeentry.cascade.enabled` property resolves to the intended value.
- `TimeEntryRepository` and `TicketRepository` are available in the application context.
- `PublishedAggregateTopics` is available from the event-publishing configuration.
- The cascade beans are present when the property is enabled and absent when it is disabled.
- The host application's event-publishing configuration includes the topics required by its aggregate workflows.

When the feature is disabled, this module does not create a replacement service or aspect. Any application code that directly requires these beans must therefore make that dependency conditional or keep the feature enabled.

## Testing Considerations

The supplied module tree identifies `TimeEntryCascadeAutoConfiguration` as the core component. Tests for the module should focus on the composition contract:

1. With the property set to `true`, both beans are registered.
2. With the property omitted, both beans are registered because the condition matches missing properties.
3. With the property set to `false`, neither bean is registered by this auto-configuration.
4. The service receives the `TimeEntryRepository` bean.
5. The aspect receives the service, `TicketRepository`, and `PublishedAggregateTopics` beans.
6. The cascade implementation preserves the host application's persistence and event-publication transaction expectations.

Implementation-level tests should separately cover the behavior owned by `TimeEntryCascadeService` and `TimeEntryCascadeAspect`, including ticket and time-entry relationship rules, idempotency, failure handling, and publication semantics. Those details cannot be derived from the supplied auto-configuration source alone.

## Source References

- [TimeEntryCascadeAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-timeentry-aspect/src/main/java/com/openframe/data/timeentry/aspect/TimeEntryCascadeAutoConfiguration.java)
- [TimeEntryCascadeAspect.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-timeentry-aspect/src/main/java/com/openframe/data/timeentry/aspect/TimeEntryCascadeAspect.java)
- [TimeEntryCascadeService.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-timeentry-aspect/src/main/java/com/openframe/data/timeentry/aspect/TimeEntryCascadeService.java)
- [TimeEntryRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/timetracking/TimeEntryRepository.java)
- [PublishedAggregateTopics.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-publishing/src/main/java/com/openframe/publishing/config/PublishedAggregateTopics.java)

## Limitations Of the Supplied Source

The provided core source contains the auto-configuration class only. It proves bean names, constructor wiring, the conditional property, and the default-enabled behavior. It does not expose the implementation of the cascade service or aspect, the intercepted methods, repository query definitions, event names, payload fields, or transaction annotations. This document therefore distinguishes those verified integration contracts from implementation details that require the corresponding source files.
