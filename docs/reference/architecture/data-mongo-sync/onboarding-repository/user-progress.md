# User Progress

The User Progress module provides the MongoDB repository used to persist and retrieve onboarding progress for an individual user within a tenant. It is a focused persistence boundary in the `data-mongo-sync` layer: the module defines one Spring Data repository interface and delegates storage operations to MongoDB through Spring Data's `MongoRepository` abstraction.

The repository is intentionally tenant-explicit. Callers must provide both the user identifier and the tenant identifier when loading progress, because this repository is not decorated with the platform's tenant-aware repository behavior.

## Module Scope

The User Progress module contains the `UserOnboardingProgressRepository` interface:

- **Persistence technology:** MongoDB through Spring Data MongoDB.
- **Aggregate type:** `UserOnboardingProgress`.
- **Repository identifier:** `String`.
- **Lookup key:** the combination of `userId` and `tenantId`.
- **Result semantics:** `Optional<UserOnboardingProgress>` for the composite lookup.
- **Spring integration:** registered with `@Repository`.
- **Published artifact:** `com.openframe.oss:openframe-data-mongo-sync`, released by OpenFrame OSS Library at version `7.3.41` in the indexed repository state.

The module does not contain controllers, business workflows, validation rules, transaction orchestration, or onboarding state transitions. Those responsibilities belong to callers and higher-level service modules.

## Architecture Overview

The repository sits between application services and the onboarding progress document. Spring Data supplies the standard persistence implementation at runtime, while the repository adds the domain-specific composite lookup required by user onboarding.

```mermaid
flowchart LR
    Caller["Onboarding Service or Application Caller"] --> Repository["UserOnboardingProgressRepository"]
    Repository --> SpringData["Spring Data MongoRepository"]
    SpringData --> Mongo["MongoDB UserOnboardingProgress Document"]
    Repository -.-> Model["UserOnboardingProgress Model"]
```

The dotted relationship represents the repository's generic type dependency: the interface persists and returns the `UserOnboardingProgress` document, but the document definition is not implemented in this module.

## Repository Contract

### UserOnboardingProgressRepository

`UserOnboardingProgressRepository` is a Spring Data repository interface declared in:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/UserOnboardingProgressRepository.java`

[View UserOnboardingProgressRepository in the source repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/UserOnboardingProgressRepository.java)

Its declaration establishes the following contract:

```java
@Repository
public interface UserOnboardingProgressRepository
        extends MongoRepository<UserOnboardingProgress, String> {

    Optional<UserOnboardingProgress> findByUserIdAndTenantId(
            String userId,
            String tenantId);
}
```

### Inherited Operations

Because the interface extends `MongoRepository<UserOnboardingProgress, String>`, callers also receive Spring Data's standard repository operations, including the capabilities to:

- Save or update a progress document.
- Retrieve a document by its string identifier.
- Determine whether a document exists.
- Delete a document.
- Retrieve all documents or page through them where supported by the inherited API.

The module does not override these inherited methods. Their exact persistence behavior is provided by Spring Data MongoDB and the application's MongoDB configuration.

### Composite Lookup

The module adds the derived query method:

```java
Optional<UserOnboardingProgress> findByUserIdAndTenantId(
        String userId,
        String tenantId);
```

Spring Data interprets the method name as an equality query over both fields. Conceptually, the lookup is equivalent to:

```text
userId == supplied userId AND tenantId == supplied tenantId
```

The `Optional` result makes absence explicit. A missing progress document is a normal lookup outcome and should be handled by the caller rather than represented as a `null` value.

## Tenant Isolation Model

The repository deliberately uses a plain `@Repository` annotation instead of the platform's tenant-aware repository annotation. The source documents two important runtime assumptions:

1. The SaaS-side runtime runs with tenant isolation disabled for this repository path.
2. The tenant aspect is bypassed, so callers must pass `tenantId` explicitly to `findByUserIdAndTenantId`.

This design makes tenant scoping part of the method contract rather than an implicit interceptor concern.

```mermaid
flowchart TD
    Request["Onboarding Progress Request"] --> Inputs["Read userId and tenantId"]
    Inputs --> Lookup["findByUserIdAndTenantId(userId, tenantId)"]
    Lookup --> Query["MongoDB equality query on both fields"]
    Query --> Match{{"Matching document found?"}}
    Match -->|"Yes"| Present["Return Optional containing progress"]
    Match -->|"No"| Absent["Return Optional.empty()"]
```

### Isolation Invariant

For a caller to retrieve the intended record, both dimensions of identity must be supplied correctly:

- A `userId` without a `tenantId` is insufficient for this repository's explicit lookup contract.
- A `tenantId` without a `userId` is insufficient to identify one user's progress.
- The caller is responsible for obtaining these values from the authenticated request or the surrounding tenant-aware workflow.

The repository itself does not show authorization decisions, principal extraction, or input validation. Those concerns must be enforced before invoking it.

## Data Flow

The normal read path is a short synchronous flow. The repository interface is injected into a higher-level component, which supplies the two identity fields and receives either a document or an empty result.

```mermaid
sequenceDiagram
    participant Caller as Onboarding Caller
    participant Repo as UserOnboardingProgressRepository
    participant Spring as Spring Data MongoDB
    participant Store as MongoDB
    Caller->>Repo: findByUserIdAndTenantId(userId, tenantId)
    Repo->>Spring: Execute derived query
    Spring->>Store: Match userId and tenantId
    Store-->>Spring: Document or no match
    Spring-->>Repo: Optional<UserOnboardingProgress>
    Repo-->>Caller: Progress result
```

For writes, callers use inherited `MongoRepository` methods. The module provides no custom write method, so creation and update semantics are determined by the supplied `UserOnboardingProgress` document and its string identifier.

```mermaid
flowchart LR
    Service["Onboarding Service"] --> Save["Inherited save operation"]
    Save --> Mapping["Spring Data document mapping"]
    Mapping --> Store["MongoDB"]
    Store --> Result["Persisted UserOnboardingProgress"]
```

## Component Relationships

### Relationship to the Progress Document

`UserOnboardingProgressRepository` is parameterized with `UserOnboardingProgress`, imported from the onboarding document model. The repository owns access to that model but does not define its fields or lifecycle rules.

Consequently, this module documents the persistence contract rather than the meaning of individual onboarding steps. Consumers should treat the document model as the source of truth for the stored progress payload.

### Relationship to Tenant Onboarding Progress

The module is a sibling of the tenant onboarding progress repository within the onboarding repository area. The two repositories represent different scopes:

- **User progress:** identified by `userId` and `tenantId`.
- **Tenant progress:** associated with onboarding at tenant scope.

The supplied User Progress component does not define coordination between these scopes. Any workflow that updates both must orchestrate them outside this repository.

### Relationship to Higher-Level Services

No caller implementation is included in the supplied core component. The repository is therefore best understood as an infrastructure dependency that higher-level onboarding or API services inject and use. It should not be treated as an HTTP endpoint or as a complete onboarding service.

## Runtime Behavior

### Registration and Injection

Spring discovers the interface because it is annotated with `@Repository`. During application startup, Spring Data creates a runtime proxy implementing the interface and makes it available for dependency injection.

```mermaid
flowchart TD
    Startup["Application Startup"] --> Scan["Spring scans repository interfaces"]
    Scan --> Register["@Repository interface registered"]
    Register --> Proxy["Spring Data runtime proxy created"]
    Proxy --> Inject["Proxy injected into caller"]
    Inject --> Use["Caller performs onboarding persistence"]
```

### Missing Records

The composite lookup returns `Optional.empty()` when no document matches both identifiers. A caller may then decide whether to initialize a new progress record, report that onboarding has not started, or follow another application-specific path. The repository does not select among those policies.

### Multiple Records

The method expresses a single-result expectation. The document model or database mapping should therefore preserve the intended uniqueness of the `userId` and `tenantId` pair. The repository interface itself does not declare a unique index or perform duplicate detection.

### Errors

MongoDB connectivity failures, mapping failures, and other persistence exceptions are supplied by the Spring Data and MongoDB layers. This module does not catch, translate, retry, or otherwise customize those exceptions.

## Operational Considerations

### Tenant Correctness

The most important operational requirement is preserving the tenant identifier through the complete call chain. Because tenant isolation is explicitly bypassed for this repository, an incorrect tenant identifier can produce an empty result or access another tenant's matching record, depending on the stored data and caller permissions.

### Indexing

The derived query filters on `userId` and `tenantId`. For production workloads, database indexing should be evaluated for this access pattern. The supplied repository interface does not declare indexes, so index creation and validation must be handled by the document model, migration process, or deployment configuration if required.

### Observability

The repository contains no logging, metrics, or tracing code. Persistence observability must be supplied by the surrounding application, Spring Data instrumentation, or the MongoDB platform.

### Transactions

No transaction boundary is declared by the repository. If onboarding changes span multiple documents or repositories, the coordinating service must define the appropriate consistency strategy.

## Testing Guidance

Tests for this module should verify the persistence contract without assuming business behavior that the repository does not own:

1. Save a `UserOnboardingProgress` document and retrieve it with the matching `userId` and `tenantId`.
2. Confirm that a different `tenantId` does not return the original user's tenant-scoped progress.
3. Confirm that a different `userId` does not return the original user's progress.
4. Confirm that an unknown composite key returns `Optional.empty()`.
5. Verify inherited save and delete behavior through the configured MongoDB test strategy.
6. Verify that callers supply tenant identity explicitly rather than relying on an implicit tenant aspect.

The indexed symbol metadata reports one hidden test reference for the repository, but no test source was included in the supplied core component. Test implementation details should therefore be confirmed in the repository's test tree before relying on them.

## Limitations and Non-Responsibilities

The User Progress module does not:

- Define onboarding steps or completion rules.
- Authenticate users or authorize tenant access.
- Extract `userId` or `tenantId` from a request.
- Expose REST or GraphQL endpoints.
- Publish onboarding events.
- Manage MongoDB connections or database configuration.
- Provide tenant-aware interception.
- Guarantee uniqueness through a repository-level declaration.
- Translate persistence errors into API errors.

These boundaries keep the module small and reusable, but they also mean that correctness depends on the services and configuration that call it.

## Summary

User Progress is a narrow MongoDB persistence module for per-user, per-tenant onboarding state. `UserOnboardingProgressRepository` combines Spring Data's standard CRUD contract with one explicit composite lookup, `findByUserIdAndTenantId`. Its plain repository registration is intentional: tenant isolation is bypassed in the stated runtime, so every caller must provide and correctly preserve `tenantId`.
