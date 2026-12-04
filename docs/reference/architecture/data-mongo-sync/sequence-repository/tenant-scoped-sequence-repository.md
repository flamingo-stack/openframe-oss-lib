# Tenant Scoped Sequence Repository

The Tenant Scoped Sequence Repository provides tenant-isolated, monotonically increasing sequence values for MongoDB-backed services. It implements the `SequenceRepository` contract and delegates atomic counter updates to `TenantAwareMongoTemplate`.

The implementation belongs to the `openframe-data-mongo-sync` artifact and is enabled only when tenant isolation is active. This keeps sequence state separated between tenant pods without requiring callers to construct a composite key.

## Purpose and Scope

The Tenant Scoped Sequence Repository is responsible for one operation:

- Accept a logical sequence name.
- Locate that sequence within the current tenant scope.
- Atomically increment its value.
- Return the incremented value to the caller.

The repository does not manage tenant context itself. Tenant scoping is supplied by `TenantAwareMongoTemplate`, while tenant identity stamping for newly upserted documents is handled by the tenant persistence infrastructure.

## Module Position

The repository is a child of the sequence-repository area in `data-mongo-sync`. It shares the `SequenceRepository` abstraction with the default sequence implementation, but its Spring registration is limited to tenant-isolated deployments.

```mermaid
flowchart TD
    Caller["Sequence Consumer"] --> Contract["SequenceRepository"]
    Contract --> Implementation["SequenceRepositoryImpl"]
    Implementation --> Template["TenantAwareMongoTemplate"]
    Template --> MongoDB["MongoDB TenantSequence Document"]
    Implementation -.-> Configuration["openframe.tenant-isolation.enabled = true"]
```

## Architecture

### SequenceRepositoryImpl

`SequenceRepositoryImpl` is a Spring `@Repository` that implements `SequenceRepository`. Lombok's required-constructor generation injects the `TenantAwareMongoTemplate` dependency.

Its core behavior is defined by `getNextValue(String sequenceName)`:

1. Build a query matching the logical sequence `name`.
2. Build an update that increments `value` by one.
3. Configure MongoDB find-and-modify to return the updated document and create it when absent.
4. Execute the operation through the tenant-aware template.
5. Read the resulting value and return it.

Source: [SequenceRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/SequenceRepositoryImpl.java)

### SequenceRepository Contract

The implementation satisfies the `SequenceRepository` abstraction in `openframe-data-mongo-sync`. The contract exposes the sequence allocation operation without coupling callers to MongoDB query objects, tenant metadata, or document persistence details.

The shared contract is located in `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/SequenceRepository.java`.

### TenantAwareMongoTemplate

`TenantAwareMongoTemplate` is the boundary where tenant isolation is applied. For this repository's `findAndModify` call, the template automatically adds the current tenant identity to the query because `TenantSequence` implements the tenant-scoped document contract.

This design gives the repository a simple query based on `name` while preserving tenant isolation at the persistence boundary. The implementation therefore does not need to maintain a compound key such as `(tenantId, sequenceName)` in application code.

The tenant-aware template is located in `openframe-data-mongo-sync/src/main/java/com/openframe/data/mongo/TenantAwareMongoTemplate.java`.

### TenantSequence

`TenantSequence` is the MongoDB document type used by the operation. The repository reads its resulting `value`, while the tenant-aware persistence path supplies the tenant identity for an upserted document.

The document type is located in `openframe-data-mongo-common/src/main/java/com/openframe/data/document/sequence/TenantSequence.java`.

## Data Flow

```mermaid
sequenceDiagram
    participant Consumer as Sequence Consumer
    participant Repository as SequenceRepositoryImpl
    participant Template as TenantAwareMongoTemplate
    participant Mongo as MongoDB

    Consumer->>Repository: getNextValue(sequenceName)
    Repository->>Repository: Match name and increment value
    Repository->>Template: findAndModify(query, update, options, TenantSequence)
    Template->>Template: Add current tenant scope
    Template->>Mongo: Atomic find and modify with upsert
    Mongo-->>Template: Updated TenantSequence
    Template-->>Repository: Tenant-scoped result
    Repository-->>Consumer: Incremented integer
```

## Counter Update Semantics

The operation uses the following MongoDB semantics:

- **Match:** `name` equals the supplied `sequenceName`.
- **Update:** increment `value` by `1`.
- **Return value:** return the new document rather than the previous document.
- **Create-if-missing:** upsert a sequence document when no matching tenant-scoped sequence exists.
- **Tenant boundary:** the effective query includes the current tenant through `TenantAwareMongoTemplate`.

Because the increment and read occur through one `findAndModify` operation, concurrent callers can allocate successive values without a separate read-then-write race in repository code.

```mermaid
flowchart LR
    Request["Sequence Name"] --> Query["name = sequenceName"]
    Query --> Scope["Add Current Tenant Scope"]
    Scope --> Atomic["findAndModify: increment value"]
    Atomic --> Existing["Existing Tenant Sequence"]
    Atomic --> NewDocument["Upsert Tenant Sequence"]
    Existing --> Result["Return New Value"]
    NewDocument --> Result
```

## Activation and Dependency Injection

The repository is conditional on the Spring property:

```yaml
openframe:
  tenant-isolation:
    enabled: true
```

When `openframe.tenant-isolation.enabled` is `true`, Spring registers `SequenceRepositoryImpl` as a repository bean. When the property is absent, false, or has another value, this implementation is not registered.

This condition prevents the tenant-scoped implementation from being used in deployments that do not provide tenant isolation. The module can therefore coexist with a default sequence repository, with the active configuration determining which implementation is available.

## Failure and Edge Considerations

- **Missing tenant context:** Correct isolation depends on the tenant context recognized by `TenantAwareMongoTemplate`. Calls should occur within a valid tenant-scoped execution context.
- **Missing sequence:** The upsert option creates the sequence document and applies the increment in the same operation. The first returned value is therefore the incremented value, subject to the document model's default field behavior.
- **Concurrent requests:** MongoDB's find-and-modify operation is used to combine selection, increment, and return of the updated document.
- **Bean availability:** If tenant isolation is disabled, this implementation is intentionally absent from the Spring context.
- **Logging:** Successful increments are logged at debug level with the logical sequence name and resulting value. The log message does not change persistence behavior.

## Example Lifecycle

For a tenant with no existing `ticket` sequence, a call for `ticket` follows this conceptual lifecycle:

```text
1. The caller requests the next value for ticket.
2. TenantAwareMongoTemplate scopes the lookup to the current tenant.
3. MongoDB finds no matching tenant-scoped document.
4. MongoDB upserts the document and increments value.
5. The repository returns the resulting integer.
6. A later request for ticket increments the same tenant-scoped document.
```

A different tenant can use the same logical sequence name without sharing the counter, because the tenant scope is applied by the persistence template.

## Operational Guidance

Use this repository when sequence values must be isolated per tenant and the service is running with tenant isolation enabled. Callers should provide stable logical sequence names and should treat the returned value as the allocated value.

Changes to tenant query injection, tenant stamping, or the `TenantSequence` document model can change the repository's isolation guarantees. Such changes should be reviewed together with the tenant-aware MongoDB infrastructure and any consumers of `SequenceRepository`.

## Related Artifacts

The implementation is published as part of `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41`. The tenant document type is supplied by the companion `com.openframe.oss:openframe-data-mongo-common` artifact at the same library release line.
