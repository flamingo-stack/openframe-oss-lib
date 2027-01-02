# Repository Event

The Repository Event module provides the MongoDB persistence boundary for external application events. It defines one Spring Data MongoDB repository, `ExternalApplicationEventRepository`, for storing and retrieving `ExternalApplicationEvent` documents.

The module is part of the `openframe-data-mongo-sync` source area in OpenFrame OSS Library. It does not define controllers, services, event publication logic, validation, or a custom repository implementation. Its responsibility is limited to declaring the repository contract and the query methods used by application services.

## Purpose and Scope

The Repository Event module supports two event lookup patterns in addition to the standard operations inherited from Spring Data MongoDB:

- Retrieve events for a user within an inclusive time range represented by two `Instant` values.
- Retrieve events by event type and a metadata tag map.

The repository is annotated with `@Repository`, so Spring can discover it as a persistence component when the surrounding application enables repository scanning.

## Module Position

The module sits below the MongoDB synchronization data layer and focuses on one document type. The surrounding application is responsible for constructing `ExternalApplicationEvent` instances, selecting the appropriate database configuration, and deciding when repository operations should be executed.

```mermaid
flowchart TD
    ApplicationService["Application Service"] --> EventRepository["ExternalApplicationEventRepository"]
    EventRepository --> SpringData["Spring Data MongoDB"]
    SpringData --> MongoDB["MongoDB Collection"]
    EventRepository --> EventDocument["ExternalApplicationEvent Document"]
```

The repository is a data-access contract rather than an event bus. Calling a repository method performs persistence-oriented access to MongoDB; it does not publish an event to NATS, Kafka, or another messaging system.

## Core Component

### External Application Event Repository

`ExternalApplicationEventRepository` is a public interface with the following declaration:

```java
@Repository
public interface ExternalApplicationEventRepository
        extends MongoRepository<ExternalApplicationEvent, String> {

    List<ExternalApplicationEvent> findByUserIdAndTimestampBetween(
            String userId,
            Instant start,
            Instant end);

    @Query("{'type': ?0, 'metadata.tags': ?1}")
    List<ExternalApplicationEvent> findByTypeAndTags(
            String type,
            Map<String, String> tags);
}
```

The repository uses `String` as the document identifier type and returns lists for both custom lookups. Spring Data derives or executes the query implementation at runtime; the module contains no concrete repository class.

## Repository Contract

### Inherited Persistence Operations

Because the interface extends `MongoRepository<ExternalApplicationEvent, String>`, it inherits the standard Spring Data repository contract for the `ExternalApplicationEvent` document. This includes the usual categories of operations:

- Create or update a document through save operations.
- Retrieve a document by its identifier.
- Retrieve collections of documents through standard query methods.
- Delete documents through identifier-based or entity-based operations.
- Determine whether a document exists and count documents.

The exact transaction, write concern, collection naming, conversion, and database selection behavior comes from the consuming application's Spring Data MongoDB configuration and the `ExternalApplicationEvent` document mapping.

### User and Timestamp Lookup

```java
List<ExternalApplicationEvent> findByUserIdAndTimestampBetween(
        String userId,
        Instant start,
        Instant end);
```

This method uses Spring Data method-name query derivation. It filters on two document properties:

1. `userId` must match the supplied `userId`.
2. `timestamp` must fall between `start` and `end` according to Spring Data's `Between` predicate semantics.

The method accepts Java `Instant` values, allowing callers to express the bounds as absolute points in time. The repository does not normalize, truncate, or otherwise transform those values in the interface.

```mermaid
flowchart LR
    Caller["Caller"] --> Inputs["User ID and Time Bounds"]
    Inputs --> DerivedQuery["Derived MongoDB Query"]
    DerivedQuery --> UserFilter["userId Match"]
    DerivedQuery --> TimeFilter["timestamp Between Bounds"]
    UserFilter --> Results["Event List"]
    TimeFilter --> Results
```

### Type and Tag Lookup

```java
@Query("{'type': ?0, 'metadata.tags': ?1}")
List<ExternalApplicationEvent> findByTypeAndTags(
        String type,
        Map<String, String> tags);
```

This method uses an explicit MongoDB query. The positional parameters map as follows:

- `?0` is the `type` argument.
- `?1` is the `tags` argument.

The query requires a matching `type` field and a matching `metadata.tags` field. The repository passes the supplied `Map<String, String>` as the value for the tag criterion; it does not merge, normalize, or selectively compare individual map entries in Java.

Because the method returns a list, an unmatched query produces an empty result collection rather than a single optional value. Multiple matching events may be returned.

```mermaid
flowchart TD
    TagCaller["Caller"] --> TypeValue["Event Type"]
    TagCaller --> TagValue["Metadata Tag Map"]
    TypeValue --> ExplicitQuery["Explicit MongoDB Query"]
    TagValue --> ExplicitQuery
    ExplicitQuery --> TypeCriterion["type Equals Parameter"]
    ExplicitQuery --> TagCriterion["metadata.tags Equals Parameter"]
    TypeCriterion --> MatchingEvents["Matching Events"]
    TagCriterion --> MatchingEvents
```

## Runtime Interaction

At runtime, Spring Data creates a proxy implementation for `ExternalApplicationEventRepository`. Consumers depend on the interface, while the generated proxy translates repository calls into MongoDB operations.

```mermaid
sequenceDiagram
    participant Caller as Application Service
    participant Proxy as Spring Data Repository Proxy
    participant Mongo as MongoDB
    Caller->>Proxy: findByUserIdAndTimestampBetween(userId, start, end)
    Proxy->>Mongo: Execute derived user and timestamp query
    Mongo-->>Proxy: Matching event documents
    Proxy-->>Caller: List of ExternalApplicationEvent
    Caller->>Proxy: findByTypeAndTags(type, tags)
    Proxy->>Mongo: Execute explicit type and metadata.tags query
    Mongo-->>Proxy: Matching event documents
    Proxy-->>Caller: List of ExternalApplicationEvent
```

The interface itself does not define retries, paging, sorting, caching, authorization, tenant filtering, or event retention. Those concerns must be supplied by the caller, the shared MongoDB configuration, or other modules when required.

## Data Flow

The Repository Event data flow has three stages:

1. A consuming service supplies an `ExternalApplicationEvent` or lookup parameters.
2. The Spring Data proxy maps the repository operation to MongoDB persistence or query behavior.
3. MongoDB returns persisted documents, which Spring Data converts back to `ExternalApplicationEvent` instances.

```mermaid
flowchart TD
    EventInput["Event or Lookup Parameters"] --> RepositoryContract["Repository Contract"]
    RepositoryContract --> QueryTranslation["Spring Data Query Translation"]
    QueryTranslation --> MongoOperation["MongoDB Operation"]
    MongoOperation --> StoredData["Stored Event Documents"]
    StoredData --> Mapping["Document Mapping"]
    Mapping --> EventOutput["ExternalApplicationEvent Results"]
```

## Dependencies and Boundaries

### Direct Dependencies Visible in the Component

The source declares dependencies on:

- `ExternalApplicationEvent`, the persisted document type.
- Spring Data MongoDB's `MongoRepository` abstraction.
- Spring Data MongoDB's `@Query` annotation.
- Spring's `@Repository` stereotype.
- `Instant` for timestamp bounds.
- `List` and `Map` for method inputs and outputs.

The repository does not directly depend on a messaging client, web framework controller, or application service.

### Boundary Responsibilities

| Concern | Repository Event Responsibility | Typically Supplied Elsewhere |
| --- | --- | --- |
| Persistence contract | Declares the repository interface | — |
| Query definition | Derives one query and declares one explicit query | — |
| Document schema | References `ExternalApplicationEvent` | Document definition and mapping configuration |
| Database connection | Not configured here | Spring Data and MongoDB configuration |
| Event creation | Not performed here | Calling service or event-processing flow |
| Event publication | Not performed here | Event-publishing or messaging components |
| Authorization | Not performed here | Application service and security layers |
| Tenant isolation | Not declared here | Consuming configuration or service boundary, if applicable |

## Query Semantics and Usage Considerations

### Time Range Queries

Callers should provide a deliberate time zone and precision policy before converting application timestamps to `Instant`. The repository accepts absolute instants and does not document a default for missing bounds. Callers should also define how they handle an empty result and whether a broad time range is acceptable for the expected collection size.

### Tag Queries

The explicit query addresses the `metadata.tags` path as one query value. The method contract therefore should not be interpreted as a general-purpose tag search or as a query for any subset of map entries unless that behavior is established by the mapped document shape and MongoDB matching rules in the consuming application.

### Result Size

Both custom methods return an unpaged `List`. Large time windows or common event types can produce large result sets. If bounded retrieval is needed, callers must use another repository contract or add a deliberately reviewed repository method rather than assuming pagination is applied automatically.

### Null and Validation Behavior

The interface does not declare nullability annotations or input validation. Validation and null handling depend on Spring Data behavior, MongoDB query handling, and the caller's conventions. Callers should validate required identifiers, event types, tag maps, and time bounds before invoking the repository.

## Error and Failure Boundary

The repository exposes Spring Data and MongoDB failures through the generated repository proxy. The interface does not catch exceptions or translate them into application-specific errors. Connection failures, mapping failures, invalid query values, and database operation errors must be handled at an appropriate higher layer.

## Extension Guidance

Changes to this module should preserve the separation between persistence contracts and application behavior:

- Add derived methods when the query maps cleanly to document property names and supported Spring Data keywords.
- Use `@Query` when the MongoDB shape requires an explicit query, and keep positional parameter mappings clear.
- Prefer return types that communicate cardinality and boundedness to callers.
- Confirm the `ExternalApplicationEvent` document structure before adding nested-field queries.
- Add indexes or database configuration in the appropriate MongoDB configuration layer rather than assuming an interface method creates an index.
- Consider cross-repository consumers before renaming the repository or its public methods, because this library publishes reusable artifacts.

## Source Location

The implementation contract is located at:

```text
openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/event/ExternalApplicationEventRepository.java
```

This module contains one core component: `ExternalApplicationEventRepository`.
