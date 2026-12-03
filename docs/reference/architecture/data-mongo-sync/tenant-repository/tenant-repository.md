# Tenant Repository

The Tenant Repository module defines the MongoDB persistence contract for tenant documents in OpenFrame. It specializes Spring Data MongoDB's repository abstraction for the `Tenant` document and adds tenant-specific lookup, existence, profile-update, projection, and counting operations.

The implementation is intentionally small: database behavior is expressed through repository method signatures and Spring Data annotations rather than handwritten persistence code. The repository is exposed as a Spring component through `@Repository` and is part of the synchronous MongoDB data-access layer.

## Purpose and Scope

Tenant Repository provides the persistence boundary for tenant records. Its responsibilities are to:

- Persist and retrieve `Tenant` documents using their string identifiers.
- Locate a tenant by its domain.
- Check whether a domain is already associated with a tenant.
- Update only a tenant's profile fields without replacing the complete document.
- Retrieve only domains for a list of domain values through a projection.
- Report the total number of tenant documents.
- Inherit the additional tenant contract defined by `BaseTenantRepository`.

The module does not define the `Tenant` document, tenant-isolation configuration, validation rules, controllers, or business workflows. Those concerns belong to the surrounding data and service layers.

## Position in the Data Layer

Tenant Repository sits below application services and above MongoDB. Spring Data supplies the standard CRUD implementation for `MongoRepository`, while the tenant-specific methods add the query and update behavior required by OpenFrame.

```mermaid
flowchart TD
    ApplicationService["Application Service"] --> TenantRepository["Tenant Repository"]
    TenantRepository --> SpringData["Spring Data MongoDB"]
    SpringData --> MongoDB["MongoDB Tenant Collection"]
    TenantRepository --> TenantDocument["Tenant Document"]
```

The repository is one of the specialized repositories in the synchronous MongoDB module. Related persistence areas include device, organization, user, ticket, notification, onboarding, and RMM repositories. Tenant Repository should remain focused on tenant records rather than becoming a general-purpose cross-domain data-access object.

## Core Contract

The declaration is:

```java
@Repository
public interface TenantRepository
        extends MongoRepository<Tenant, String>,
                BaseTenantRepository<Optional<Tenant>, Boolean, String> {
}
```

This declaration establishes two contracts:

- `MongoRepository<Tenant, String>` supplies standard Spring Data CRUD operations for `Tenant` documents whose identifier type is `String`.
- `BaseTenantRepository<Optional<Tenant>, Boolean, String>` supplies the shared tenant-facing contract. The provided component includes the concrete overrides for domain lookup and domain existence, but the base interface definition is outside the supplied source.

Because the interface is annotated with `@Repository`, Spring can discover it as a persistence component and generate the backing proxy at application startup.

## Operations

### Domain Lookup

`findByDomain(String domain)` returns `Optional<Tenant>`. Spring Data derives a query from the method name, matching the tenant's `domain` property.

The optional result makes the not-found case explicit. Callers should handle an absent tenant rather than assuming that a matching document exists.

### Domain Existence Check

`existsByDomain(String domain)` returns `Boolean` and performs an existence-oriented lookup. It is appropriate when a caller only needs to determine whether a domain is already registered and does not need the complete tenant document.

### Targeted Profile Update

`updateProfile(String tenantId, String name, String website, LocalDateTime updatedAt)` performs an annotated MongoDB update against the document identified by `tenantId`:

```java
@Query("{ '_id': ?0 }")
@Update("{ '$set': { 'name': ?1, 'website': ?2, 'updatedAt': ?3 } }")
long updateProfile(String tenantId, String name, String website, LocalDateTime updatedAt);
```

The operation changes only `name`, `website`, and `updatedAt`. It returns the number of updated tenants:

- `1` indicates that the tenant identifier matched a document.
- `0` indicates that no tenant matched the identifier.

This targeted update is important for shared documents. A load-and-save sequence could overwrite fields added by another library or service that the current caller does not know about. The `$set` update narrows the write set and preserves all other document fields.

The timestamp is supplied by the caller as a `LocalDateTime`; the repository does not generate or normalize it in the shown contract.

### Domain Projection

`findByDomainIn(List<String> domains)` returns `List<DomainView>`. The nested `DomainView` interface exposes only the `getDomain()` accessor:

```java
interface DomainView {
    String getDomain();
}
```

This is a closed projection. It allows callers to retrieve matching domain values without materializing complete `Tenant` objects. The method is useful when the caller needs a domain-oriented result set and not tenant profile or configuration fields.

### Tenant Count

`count()` returns the total number of tenant documents. It overrides the inherited repository operation and preserves the standard Spring Data count contract.

## Data Flow

The following flow describes the profile-update path, including the repository's partial-update behavior.

```mermaid
flowchart LR
    Caller["Tenant Service"] --> Request["Tenant ID, Name, Website, Timestamp"]
    Request --> Method["updateProfile()"]
    Method --> Query["Match _id"]
    Query --> Update["Set name, website, updatedAt"]
    Update --> Store["MongoDB Tenant Document"]
    Store --> Result["Updated Count"]
    Result --> Caller
```

For a domain lookup, Spring Data translates the method name into a property query and maps the result to the `Tenant` document type.

```mermaid
sequenceDiagram
    participant Service as Tenant Service
    participant Repo as Tenant Repository
    participant Mongo as MongoDB
    Service->>Repo: findByDomain(domain)
    Repo->>Mongo: Query tenant by domain
    Mongo-->>Repo: Matching document or no result
    Repo-->>Service: Optional<Tenant>
```

## Component Interaction

The repository's behavior is divided between framework-generated operations and explicit tenant-specific declarations.

```mermaid
flowchart TD
    Contract["Tenant Repository Contract"] --> Crud["MongoRepository CRUD"]
    Contract --> Shared["BaseTenantRepository Contract"]
    Contract --> Derived["Derived Domain Queries"]
    Contract --> Explicit["Explicit Profile Update"]
    Crud --> Standard["Save, Find, Delete, Count"]
    Shared --> TenantOperations["Shared Tenant Operations"]
    Derived --> DomainLookup["findByDomain"]
    Derived --> DomainExists["existsByDomain"]
    Derived --> DomainProjection["findByDomainIn"]
    Explicit --> ProfileFields["name, website, updatedAt"]
```

The interface contains no service orchestration, transaction policy, authorization decision, or event publication. Those behaviors must be provided by callers or by infrastructure configuration around the repository.

## Query and Update Semantics

| Operation | Input | Result | Persistence behavior |
| --- | --- | --- | --- |
| `findByDomain` | One domain | `Optional<Tenant>` | Derived lookup by `domain` |
| `existsByDomain` | One domain | `Boolean` | Derived existence check by `domain` |
| `updateProfile` | Tenant ID, name, website, timestamp | `long` | `$set` update of three fields by `_id` |
| `findByDomainIn` | List of domains | `List<DomainView>` | Derived `IN` query with a domain-only projection |
| `count` | None | `long` | Counts tenant documents |

The supplied source does not specify ordering for `findByDomainIn`, pagination, case normalization, uniqueness enforcement, or behavior for an empty domain list. Callers should not rely on those behaviors unless they are established elsewhere in the data model or database configuration.

## Consistency and Safety Considerations

### Partial Writes

Use `updateProfile` when changing only the tenant's name, website, and modification timestamp. Replacing a whole document with a stale or incomplete object can remove fields owned by other components. The annotated update avoids that class of data loss for this profile-edit path.

### Identifier Matching

The update query matches MongoDB's `_id` field with the first method argument. The method reports the matched update count through its `long` result, allowing a caller to detect an unknown tenant identifier.

### Optional Results

`findByDomain` does not throw a not-found exception by contract. Service code should define the appropriate response for an empty `Optional`, such as a not-found outcome or a registration-flow decision.

### Projection Boundaries

`DomainView` deliberately exposes only `domain`. Code using `findByDomainIn` should not expect profile or configuration properties to be available from the projection.

## Integration with Tenant-Aware Persistence

Tenant Repository is located under the synchronous MongoDB repository package, alongside tenant-isolation configuration and repository support in the parent data module. The supplied component does not itself show how tenant context is selected or enforced. Therefore, tenant-aware behavior should be attributed to the surrounding MongoDB configuration and repository infrastructure rather than to this interface alone.

When extending the repository, preserve the separation between:

1. Tenant identity and domain lookup.
2. Tenant profile updates.
3. Shared tenant-context and isolation infrastructure.
4. Application-level authorization and workflow decisions.

## Extension Guidance

When adding a tenant operation:

- Prefer Spring Data method derivation for straightforward property lookups.
- Use a targeted `@Query` and `@Update` for partial modifications to shared documents.
- Return a projection when callers need only a small, stable subset of fields.
- Preserve explicit not-found semantics with `Optional` or an equivalent result contract.
- Keep timestamps and other caller-owned values explicit unless a shared auditing policy requires otherwise.
- Confirm the behavior of inherited methods in `BaseTenantRepository` before redefining or duplicating them.
- Add tests at the repository or integration level for query filters, update counts, and preservation of unrelated fields.

## Source Reference

The documented interface is available in the OpenFrame OSS Library source:

- [TenantRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tenant/TenantRepository.java)
