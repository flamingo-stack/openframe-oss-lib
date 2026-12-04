# Event Repository

The Event Repository module provides the MongoDB persistence boundary for external application events. It is implemented as a Spring Data repository and combines the standard `MongoRepository` CRUD contract with query methods for user- and time-based retrieval and for filtering by event type and metadata tags.

The module contains one core component:

- `ExternalApplicationEventRepository` — a Spring-managed repository for `ExternalApplicationEvent` documents keyed by `String` identifiers.

## Purpose and Scope

The Event Repository module is responsible for:

- Persisting and retrieving `ExternalApplicationEvent` documents in MongoDB.
- Exposing inherited CRUD and pagination operations supplied by `MongoRepository`.
- Finding events for a particular user within an inclusive timestamp range supported by Spring Data's `Between` query derivation.
- Finding events by event type and a supplied metadata-tag criterion.

The module does not define the event document itself, event publication, event consumption, validation, or service-level orchestration. Those concerns remain outside the repository interface and should be handled by the application layers that use it.

## Module Position

The repository is located in the MongoDB synchronous data access area of the library:

```text
MongoDB Sync Data Access
└── Event Repository
    └── ExternalApplicationEventRepository
```

At runtime, Spring Data creates the repository implementation from the interface. The application supplies an `ExternalApplicationEvent` domain document and uses the repository through its generated proxy.

## Architecture Overview

```mermaid
flowchart LR
    Application["Application Service"] --> Repository["ExternalApplicationEventRepository"]
    Repository --> SpringData["Spring Data MongoRepository"]
    SpringData --> MongoDB["MongoDB Collection"]
    Repository -.-> Document["ExternalApplicationEvent Document"]
```

`ExternalApplicationEventRepository` is the module's only declared component. Its dependency direction is intentionally small: application code calls the repository, Spring Data supplies the persistence implementation, and MongoDB stores the event documents.

## Core Component

### ExternalApplicationEventRepository

`ExternalApplicationEventRepository` is declared with `@Repository` and extends:

```java
MongoRepository<ExternalApplicationEvent, String>
```

This declaration establishes the following contract:

- The persisted aggregate/document type is `ExternalApplicationEvent`.
- The repository identifier type is `String`.
- Standard Spring Data MongoDB operations are available, including save, lookup by identifier, delete, existence checks, and collection retrieval.
- Spring Data derives or executes the specialized queries declared by the interface.

The interface contains no custom implementation class. Query execution, proxy generation, and MongoDB interaction are delegated to Spring Data's repository infrastructure.

## Query Operations

### Find Events by User and Time Range

```java
List<ExternalApplicationEvent> findByUserIdAndTimestampBetween(
    String userId,
    Instant start,
    Instant end
);
```

This method uses Spring Data method-name query derivation. It filters documents using both conditions:

1. `userId` equals the supplied user identifier.
2. `timestamp` falls between the supplied `start` and `end` instants.

The result is a `List<ExternalApplicationEvent>`. The method accepts `Instant`, keeping the query boundary representation explicit and suitable for UTC-based event timestamps. Ordering is not declared by the method name, so callers should not assume a particular sort order unless ordering is established elsewhere.

### Find Events by Type and Tags

```java
@Query("{'type': ?0, 'metadata.tags': ?1}")
List<ExternalApplicationEvent> findByTypeAndTags(
    String type,
    Map<String, String> tags
);
```

This method uses an explicit MongoDB query. The first positional parameter is matched against the document's `type` field. The second positional parameter is matched against `metadata.tags`.

The method accepts tags as a `Map<String, String>`, allowing callers to provide the tag criterion as a structured key-value object. The repository does not transform, normalize, merge, or validate the map before passing the criterion to MongoDB.

## Data Flow

```mermaid
flowchart TD
    Request["Repository Method Call"] --> Parameters["User, Time, Type, or Tag Parameters"]
    Parameters --> QuerySelection{{"Which Query?"}}
    QuerySelection -->|"User and time"| DerivedQuery["Derived MongoDB Query"]
    QuerySelection -->|"Type and tags"| ExplicitQuery["Explicit MongoDB Query"]
    QuerySelection -->|"CRUD operation"| CrudQuery["Standard Repository Operation"]
    DerivedQuery --> Mongo["MongoDB"]
    ExplicitQuery --> Mongo
    CrudQuery --> Mongo
    Mongo --> Events["ExternalApplicationEvent Results"]
```

The repository returns domain document instances rather than raw MongoDB records. Mapping between MongoDB documents and `ExternalApplicationEvent` instances is handled by Spring Data MongoDB and the document's configured mapping metadata.

## Query Interaction Sequence

```mermaid
sequenceDiagram
    participant Service as Application Service
    participant Repo as ExternalApplicationEventRepository
    participant Spring as Spring Data Proxy
    participant Mongo as MongoDB
    Service->>Repo: Call a repository method
    Repo->>Spring: Dispatch method and parameters
    alt User and timestamp query
        Spring->>Mongo: Match userId and timestamp range
    else Type and tag query
        Spring->>Mongo: Match type and metadata.tags
    else Standard CRUD operation
        Spring->>Mongo: Execute CRUD command
    end
    Mongo-->>Spring: Return matching documents
    Spring-->>Repo: Map documents to events
    Repo-->>Service: Return event list or CRUD result
```

## Query Contract Summary

| Operation | Query mechanism | Input | Result |
|---|---|---|---|
| Standard persistence operations | Inherited from `MongoRepository` | Spring Data CRUD parameters | Standard repository results |
| User and time filtering | Derived query method | `userId`, `start`, `end` | `List<ExternalApplicationEvent>` |
| Type and tag filtering | Explicit `@Query` | `type`, `tags` | `List<ExternalApplicationEvent>` |

## Integration Considerations

### Timestamp Boundaries

Callers should construct `start` and `end` deliberately because the method's `Between` predicate defines the time-window semantics. Applications that process adjacent windows should document whether they rely on the framework's inclusive boundary behavior and should avoid unintentionally re-reading boundary events.

### Result Ordering

Neither specialized method declares a sort order. Consumers that require chronological order should apply an explicit sort at the application or repository-contract level rather than relying on MongoDB's natural order.

### Tag Matching

The explicit query targets `metadata.tags` as a single criterion. Callers should verify that the supplied map shape corresponds to the stored event document shape. This repository does not expose separate methods for matching one tag, multiple tags, or partial tag maps.

### Multi-Tenant Usage

The provided repository interface declares no tenant parameter and no tenant-specific query annotation. If the surrounding MongoDB configuration applies tenant isolation transparently, that behavior belongs to the configured data-access infrastructure rather than this interface. Callers should follow the hosting application's tenant-context requirements.

## Error and Lifecycle Behavior

The interface does not declare checked exceptions or custom error types. Runtime failures from connection issues, mapping errors, invalid query parameters, or MongoDB operations are therefore governed by Spring Data and the hosting application's persistence configuration.

Repository lifecycle and implementation details are managed by Spring's component scanning and repository configuration. The `@Repository` annotation identifies the interface as a persistence component, while the `MongoRepository` parent supplies the generated implementation contract.

## Extension Guidance

When extending the Event Repository module:

- Prefer derived query methods when the property predicates remain clear and stable.
- Use an explicit `@Query` when the MongoDB document path or matching behavior cannot be expressed clearly through method-name derivation.
- Preserve `ExternalApplicationEvent` and `String` as the document and identifier types unless the persistence model changes intentionally.
- Declare sorting explicitly for consumers that require deterministic ordering.
- Keep event transformation, authorization, tenant-context setup, and business decisions in higher layers.
- Add repository-focused tests for new query predicates, timestamp boundaries, tag matching, and empty-result behavior.

## Summary

The Event Repository module is a narrow synchronous MongoDB adapter for external application events. Its single interface, `ExternalApplicationEventRepository`, provides standard Spring Data persistence operations plus two focused read paths: user-and-time retrieval through query derivation and type-and-tag retrieval through an explicit MongoDB query. This keeps storage concerns centralized while leaving event modeling, orchestration, and application policy to the layers above it.
