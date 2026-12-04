# Default Sequence Repository

The Default Sequence Repository provides MongoDB-backed, monotonically increasing sequence values for deployments that do not use tenant isolation. It implements the `SequenceRepository` contract and stores one counter document for each sequence name.

The implementation belongs to the `openframe-data-mongo-sync` module of OpenFrame OSS Library and is packaged in the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact. The repository is enabled by default when tenant isolation is not enabled, making it suitable for single-tenant and OSS pod deployments.

## Purpose and Scope

The Default Sequence Repository is responsible for one operation:

- Accept a logical sequence name.
- Atomically increment the corresponding MongoDB counter.
- Return the newly assigned integer value.
- Create the counter document when the sequence is used for the first time.

It deliberately does not scope counters by tenant. Tenant-aware deployments use the sibling `SequenceRepositoryImpl` implementation instead.

## Architecture Overview

The repository is a thin persistence adapter. Spring creates it as a repository bean, injects a `MongoTemplate`, and selects it conditionally according to the tenant-isolation property. Each call translates directly into a MongoDB `findAndModify` operation.

```mermaid
flowchart LR
    Caller["Sequence Consumer"] --> Contract["SequenceRepository Contract"]
    Contract --> Default["DefaultSequenceRepository"]
    Default --> Template["MongoTemplate"]
    Template --> Mongo["MongoDB"]
    Mongo --> Counter["TenantSequence Counter Document"]
    Counter --> Template
    Template --> Default
    Default --> Caller
```

## Component Responsibilities

### Default Sequence Repository

`DefaultSequenceRepository` is the concrete, non-tenant-scoped implementation. Its responsibilities are limited to constructing the query and update, configuring upsert behavior, invoking `MongoTemplate`, and returning the resulting value.

The class is annotated with the following Spring and Lombok annotations:

- `@Repository` registers the class as a Spring persistence component.
- `@RequiredArgsConstructor` generates a constructor for the final `MongoTemplate` dependency.
- `@Slf4j` provides the class logger used for debug-level sequence tracing.
- `@ConditionalOnProperty` controls whether Spring creates this implementation.

### MongoTemplate

`MongoTemplate` performs the database operation. The repository does not open connections, manage transactions, or build a MongoDB client. Those responsibilities remain with the Spring Data Mongo configuration supplied by the surrounding data module.

### TenantSequence

`TenantSequence` is the document type used for the counter result. The implementation relies on a `name` field to identify a sequence and a `value` field to hold its current integer value.

### SequenceRepository Contract

The implementation exposes `getNextValue(String sequenceName)`. Consumers use the contract rather than depending on MongoDB-specific details. This allows the tenant-scoped implementation to provide the same operation with different keying behavior.

## Activation and Bean Selection

The repository is active when the following property is absent or explicitly set to `false`:

```yaml
openframe:
  tenant-isolation:
    enabled: false
```

The `matchIfMissing = true` setting means that an unset property selects this implementation. Conversely, setting the property to `true` prevents this bean from being registered, allowing the tenant-scoped repository implementation to handle sequence allocation.

```mermaid
flowchart TD
    Startup["Spring Application Startup"] --> Property{"Tenant Isolation Enabled?"}
    Property -->|"Missing or false"| Register["Register DefaultSequenceRepository"]
    Property -->|"true"| Skip["Do Not Register DefaultSequenceRepository"]
    Register --> Single["Use One Counter Per Sequence Name"]
    Skip --> Tenant["Use Tenant-Scoped Repository"]
```

This condition is a deployment-level choice. It should remain consistent with the data model and service topology: non-isolated pods use globally unique sequence names, while tenant-isolated pods require tenant-aware sequence allocation.

## Sequence Allocation Flow

The `getNextValue` method performs the following steps for a supplied sequence name:

1. Build a query matching `TenantSequence.name` to `sequenceName`.
2. Build an update that increments `TenantSequence.value` by one.
3. Configure `FindAndModifyOptions` to return the updated document and to insert a document when no match exists.
4. Execute the operation through `MongoTemplate.findAndModify`.
5. Read the resulting `value`.
6. Write a debug log containing the sequence name and assigned value.
7. Return the assigned value to the caller.

```mermaid
sequenceDiagram
    participant Consumer as Sequence Consumer
    participant Repo as DefaultSequenceRepository
    participant Mongo as MongoTemplate
    participant Store as MongoDB

    Consumer->>Repo: getNextValue(sequenceName)
    Repo->>Repo: Build name query
    Repo->>Repo: Build value increment
    Repo->>Mongo: findAndModify(query, update, options, TenantSequence)
    Mongo->>Store: Match name, increment value, upsert
    Store-->>Mongo: Updated TenantSequence
    Mongo-->>Repo: Updated document
    Repo->>Repo: Log assigned value
    Repo-->>Consumer: Return integer value
```

## MongoDB Operation Semantics

The persistence operation has three important characteristics:

### Name-Based Keying

The query uses an equality criterion on `name`:

```java
Criteria.where("name").is(sequenceName)
```

Therefore, all callers using the same sequence name share the same counter document in a non-tenant-scoped deployment. Different sequence names use independent counters.

### Atomic Increment

The update uses MongoDB's increment operator through Spring Data:

```java
new Update().inc("value", 1)
```

The increment and document lookup are issued as one `findAndModify` operation. This is the key correctness property for concurrent callers: callers do not need to read a value, increment it in application memory, and write it back in separate operations.

### First-Use Initialization

The operation uses both of these options:

```java
FindAndModifyOptions.options()
    .returnNew(true)
    .upsert(true)
```

`upsert(true)` creates the counter when the sequence name does not yet exist. `returnNew(true)` makes the method return the post-increment document rather than the previous document. Consequently, the first successful allocation returns the value produced by the increment on the newly created counter.

## Data Flow

The logical data model is intentionally small:

```mermaid
erDiagram
    TENANT_SEQUENCE {
        string name "Sequence identifier"
        int value "Current counter value"
    }
```

Although the document type is named `TenantSequence`, this implementation does not add a tenant criterion. In this context, the document represents a sequence shared by the deployment's non-isolated workload.

## Concurrency and Consistency

The repository is designed for concurrent sequence allocation:

- The database performs the increment operation rather than the Java process.
- The lookup and increment occur within one MongoDB `findAndModify` command.
- The updated document is returned by the same operation.
- Upsert avoids a separate check-then-create race for first use.

The returned integer is therefore the value assigned by the database operation observed by that caller. The code does not provide a retry loop, explicit transaction, or application-level duplicate recovery. Availability and retry behavior are supplied by the surrounding MongoDB and Spring configuration.

## Class Structure

```mermaid
classDiagram
    class SequenceRepository {
        <<interface>>
        +getNextValue(sequenceName) int
    }

    class DefaultSequenceRepository {
        -MongoTemplate mongoTemplate
        +DefaultSequenceRepository(mongoTemplate)
        +getNextValue(sequenceName) int
    }

    class MongoTemplate {
        +findAndModify(query, update, options, type) TenantSequence
    }

    class TenantSequence {
        +String name
        +int value
    }

    SequenceRepository <|.. DefaultSequenceRepository
    DefaultSequenceRepository --> MongoTemplate
    MongoTemplate --> TenantSequence
```

The generated required-arguments constructor receives the `MongoTemplate`. No mutable repository state is maintained between calls; the counter state lives in MongoDB.

## Operational Behavior

### Logging

After a successful operation, the repository emits a debug message with the sequence name and resulting value:

```text
Sequence 'example-sequence' incremented to: 42
```

The log is useful when diagnosing allocation order or unexpected sequence consumption. Because it is debug-level logging, normal production log levels can omit it.

### Error Handling

The method does not catch exceptions or convert them into a repository-specific error. A failure from `MongoTemplate`, MongoDB connectivity, serialization, or result handling propagates to the caller and is handled by the surrounding service layer.

The implementation also assumes that `findAndModify` returns a `TenantSequence`. That assumption follows from the configured upsert and return-new options under normal operation.

### Value Range

The method returns Java's primitive `int`, and the persisted value is read through `TenantSequence.getValue()`. The usable range is therefore bounded by the integer representation used by the document model and Java API. If a deployment expects counters beyond that range, the contract and document model would need to change together.

## Deployment Guidance

Use the Default Sequence Repository when:

- The deployment is single-tenant or otherwise does not require tenant isolation.
- Sequence names are unique within the deployment's shared namespace.
- MongoDB is the system of record for generated sequence values.
- Consumers need an atomic next-value operation rather than an eventually consistent counter.

Do not select it for a tenant-isolated deployment merely because the property is absent. The default behavior is intentionally non-isolated, so tenant isolation must be explicitly enabled when required.

## Testing Considerations

Tests for this component should verify the observable repository contract and the MongoDB operation configuration:

- A sequence name is included in the query.
- The `value` field is incremented by one.
- `returnNew` causes the returned value to be the updated value.
- `upsert` permits first-use allocation.
- Repeated calls for one name advance the same counter.
- Different names do not share a counter.
- The bean is enabled when `openframe.tenant-isolation.enabled` is missing or `false`.
- The bean is not selected when the property is `true`.
- MongoDB or template failures are propagated rather than silently ignored.

A focused repository test can mock `MongoTemplate` and capture the `Query`, `Update`, and `FindAndModifyOptions`. An integration test can verify the actual counter behavior against MongoDB, including concurrent callers and first-use upsert behavior.

## Relationship to the Sequence Repository Area

The Default Sequence Repository is the non-tenant branch of the sequence repository area under `data-mongo-sync`. The neighboring tenant-scoped implementation provides the alternative used when tenant isolation is enabled. The shared `SequenceRepository` abstraction keeps callers independent from this selection mechanism.

Other sequence-related consumers in the surrounding application can therefore request the next value without knowing whether the active persistence strategy is deployment-wide or tenant-scoped.

## Source Location

The implementation is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/DefaultSequenceRepository.java`

The `openframe-data-mongo-sync` Maven artifact is published as `com.openframe.oss:openframe-data-mongo-sync` at version `7.3.41` in the current repository ecosystem metadata.
