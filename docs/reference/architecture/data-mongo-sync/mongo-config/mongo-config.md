# Mongo Config

## Purpose

The Mongo Config module is the configuration layer for synchronous Spring Data MongoDB support in the OpenFrame OSS Library. It assembles the MongoDB mapping and repository infrastructure used by the surrounding `data-mongo-sync` module and provides the policies that make persistence consistent across deployments:

- MongoDB infrastructure is enabled only when the application opts in.
- Mapping uses one shared custom-conversions bean.
- `LocalDate` values are persisted at UTC midnight.
- `BigDecimal` values are persisted as MongoDB Decimal128 values.
- Repository activation follows the tenant-isolation setting.
- Tenant-isolation mode uses a tenant-aware primary `MongoTemplate`.
- Retry annotations are enabled for optimistic-locking and other retryable operations.
- Required, unique, partial, collated, and TTL indexes are created or reconciled during application startup.

The module contains nine configuration components:

| Component | Responsibility |
| --- | --- |
| `MongoInfraConfig` | Enables auditing and provides the shared `MappingMongoConverter`. |
| `MongoCustomConversionsConfig` | Defines the single `MongoCustomConversions` bean. |
| `MongoConversionsContributor` | Extension point for adding converters to that shared bean. |
| `LocalDateUtcMongoConverters` | Converts `LocalDate` to and from MongoDB `Date` using UTC. |
| `MongoSyncConfig` | Enables non-tenant-aware repositories. |
| `TenantAwareSyncConfig` | Enables repositories for tenant-isolation mode. |
| `TenantIsolationAutoConfiguration` | Provides the tenant-aware primary `MongoTemplate`. |
| `MongoIndexConfig` | Ensures required indexes and removes selected legacy indexes. |
| `RetryConfiguration` | Enables Spring Retry. |

## Architecture Overview

Mongo Config is activated by application properties and then composes Spring Data infrastructure, repository scanning, conversion, tenant isolation, and index maintenance.

```mermaid
flowchart TD
    Properties["Application Properties"] --> Infra["Mongo Infrastructure"]
    Properties --> RepositoryMode{{"Tenant Isolation Enabled?"}}
    Infra --> Conversions["Shared Mongo Custom Conversions"]
    Infra --> Mapping["Mapping Mongo Converter"]
    Conversions --> Mapping
    RepositoryMode -->|"No"| StandardRepositories["Standard Mongo Repositories"]
    RepositoryMode -->|"Yes"| TenantRepositories["Tenant-Aware Mongo Repositories"]
    TenantRepositories --> TenantTemplate["Primary Tenant-Aware Mongo Template"]
    Mapping --> TenantTemplate
    Mapping --> StandardTemplate["Standard Mongo Template"]
    IndexLifecycle["Mongo Index Lifecycle"] --> MongoDatabase["MongoDB Collections"]
    StandardTemplate --> MongoDatabase
    TenantTemplate --> MongoDatabase
    Retry["Spring Retry"] --> RepositoryOperations["Retryable Repository Operations"]
```

## Activation And Modes

### MongoDB Infrastructure

`MongoInfraConfig` is conditional on `spring.data.mongodb.enabled=true`. It is ordered before Spring Boot's `DataMongoAutoConfiguration`, enables Mongo auditing, and imports `MongoCustomConversionsConfig`.

The configuration creates a `MappingMongoConverter` from the application-provided `MongoDatabaseFactory`, `MongoMappingContext`, and the shared `MongoCustomConversions` bean. It also configures `__dot__` as the replacement for dots in map keys, allowing map keys that MongoDB would otherwise reject.

If `spring.data.mongodb.enabled` is absent or false, this infrastructure is not enabled by this module.

### Standard Repository Mode

When both of the following conditions are true, `MongoSyncConfig` enables repositories under `com.openframe.data.repository`:

- `spring.data.mongodb.enabled=true`
- `openframe.tenant-isolation.enabled=false` or is absent

Repositories marked with `TenantAwareRepository` are excluded in this mode. This prevents tenant-aware fragments from being activated when the application is using the ordinary MongoDB repository path.

### Tenant-Isolation Mode

When both `spring.data.mongodb.enabled=true` and `openframe.tenant-isolation.enabled=true`, `TenantAwareSyncConfig` enables the complete repository package, including tenant-aware repositories.

`TenantIsolationAutoConfiguration` then provides a primary bean named `mongoTemplate`. That bean is a `TenantAwareMongoTemplate`, so repository operations resolve through tenant-aware Mongo operations rather than Boot's ordinary template. The tenant ID provider is injected lazily to avoid imposing construction-order requirements on the concrete provider.

If a `CustomerScopeProvider` is available, the template obtains it at query time. This allows customer-scope enforcement to be present without requiring its dependencies during template construction.

```mermaid
flowchart LR
    MongoEnabled["spring.data.mongodb.enabled=true"] --> Mode["Repository Mode"]
    Isolation["openframe.tenant-isolation.enabled"] --> Mode
    Mode -->|"false or absent"| Ordinary["MongoSyncConfig"]
    Mode -->|"true"| Isolated["TenantAwareSyncConfig"]
    Ordinary --> OrdinaryRepositories["Repositories Except Tenant-Aware"]
    Isolated --> AllRepositories["All Mongo Repositories"]
    Isolated --> TenantAware["TenantIsolationAutoConfiguration"]
    TenantAware --> TenantTemplate["Primary mongoTemplate"]
    TenantTemplate --> TenantId["Lazy TenantIdProvider"]
    TenantTemplate --> Scope["Optional CustomerScopeProvider"]
```

## Conversion Policy

### Single Conversions Bean

`MongoCustomConversionsConfig` intentionally defines the only `MongoCustomConversions` bean supplied by the library. Spring Data MongoDB expects one conversions bean; defining another application-level bean can make the context ambiguous or bypass the library's shared policies.

Additional application converters should be supplied through a `MongoConversionsContributor` bean:

```java
@Bean
MongoConversionsContributor applicationConversions() {
    return adapter -> adapter.registerConverter(MyConverter.INSTANCE);
}
```

The contributor is applied to the adapter used to create the shared conversions object. Contributors are consumed in ordered-stream order, so Spring ordering can be used when multiple contributors have an intentional precedence relationship.

### UTC Local-Date Conversion

`LocalDateUtcMongoConverters` registers a writing converter and a reading converter:

- `LocalDate` to `Date`: the date starts at `00:00:00` in UTC.
- `Date` to `LocalDate`: the instant is interpreted in UTC before extracting the date.

This avoids the default system-time-zone behavior of Spring's JSR-310 converters. Without the explicit UTC policy, pods in different time zones can serialize the same logical date to different instants. Exact-date lookups can then miss an existing document and create duplicate or overlapping records.

The converter list is exposed by `LocalDateUtcMongoConverters.converters()` and is registered by `MongoCustomConversionsConfig`.

### BigDecimal Representation

The shared conversions configuration selects `BigDecimalRepresentation.DECIMAL128`. New values are therefore written using MongoDB's decimal type rather than a string representation.

During a mixed-version rollout, older string values may coexist with Decimal128 values in shared collections. Both representations can be read as `BigDecimal`, but MongoDB comparisons and aggregations such as `$gt` and `$sum` require a migration or an explicit normalization strategy before they can safely operate over mixed values.

## Index Lifecycle

`MongoIndexConfig` implements `SmartLifecycle`. Its phase is `0`, and `start()` runs `initIndexes()` before the application is considered ready for normal traffic. The component is marked with `CustomerScopeBypass` because index maintenance changes database metadata and does not read or write customer records.

The lifecycle performs three kinds of work:

1. Creates or ensures load-bearing indexes.
2. Reconciles selected TTL indexes, including changing expiration with MongoDB `collMod` when retention changes.
3. Removes explicitly identified legacy indexes, after checking that each index exists.

The `running` flag is volatile and is set only after index initialization completes successfully.

### Unique And Lookup Indexes

The following indexes are ensured during startup:

| Collection | Keys and behavior | Purpose |
| --- | --- | --- |
| `tenant_service_clients` | `tenantId`, unique | One service client per tenant. |
| `windows_profiles` | `tenantId`, `nameKey`, unique | Unique Windows MDM profile names within a tenant. |
| `sso_identities` | `provider`, `subject`, unique | Enforces one SSO account per user identity. |
| `oauth2_authorizations` | `retiredRefreshTokens.value`, sparse | Resolves retired refresh-token lookups. |
| `invitations` | `acceptTokenHash`, sparse | Resolves invitation acceptance tokens, including records created before hashes existed. |
| `application_events` | `userId`, then descending `timestamp` | User event history lookup and ordering. |
| `application_events` | `type`, then `metadata.tags` | Event type and tag lookup. |
| `agent_token_keys` | `tenantId`, active state, partial unique | At most one active agent token key per tenant. |
| `agent_token_keys` | `tenantId`, `keyId`, unique | Prevents duplicate key identifiers within a tenant. |
| `scripts` | `tenantId`, `name`, partial unique for `ACTIVE` and `ARCHIVED` | Allows reuse of names after soft deletion. |
| `script_schedules` | `tenantId`, `name`, partial unique for `ACTIVE` and `ARCHIVED` | Applies the same soft-delete name policy to schedules. |

The script and script-schedule partial indexes use an explicit `$in` status list rather than `$ne`. MongoDB partial indexes do not support the `$not` expression produced by the latter form. If another non-deleted status is added, the index filter must be updated.

`RoleIndexes.ensure(mongoTemplate)` supplies the role-specific index set used by access resolution. The access resolver assumes that at most one edited copy of each built-in role exists for a tenant.

### TTL Indexes

TTL indexes are ensured for:

| Document or collection | Timestamp field | Retention source | Special behavior |
| --- | --- | --- | --- |
| `DeviceOsUpdateHistoryEntry` | `installedAt` | `DeviceOsUpdateHistoryEntry.RETENTION` | Standard TTL expiration. |
| `OsUpdateOnDevice` | `installedAt` | `DeviceOsUpdateHistoryEntry.RETENTION` | Partial TTL index; only rows with `status=INSTALLED` expire. |
| `OsUpdateStability` | `closesAt` | `OsUpdateStability.RETENTION` | Standard TTL expiration. |

For an existing TTL index, `MongoIndexConfig` compares the stored expiration value with the configured retention. If the value changed, it executes `collMod` because recreating an index with the same name and different options produces MongoDB `IndexOptionsConflict` error 85.

The partial TTL policy intentionally keeps pending device-update rows. A pending row retains its install time while a device waits for a restart; only installed rows are eligible for expiration.

### Knowledge Base Folder Indexes

Two indexes on `knowledge_base_items` include the folder-name collation used by repository queries:

- `tenantId`, `parentId`, `type`, `name`, descending `_id`
- `tenantId`, `type`, `name`, descending `_id`

Both use `FOLDER_NAME_COLLATION`. The first supports a level or subtree query, while the second supports whole-knowledge-base listing. The collation is part of index compatibility: a query that specifies a collation can use the index only when the index was created with the same collation.

### Legacy Index Cleanup

The startup process checks before dropping these stale indexes:

| Collection | Legacy indexes |
| --- | --- |
| `tags` | `name`, `key_org_idx`, `key_org_entity_idx` |
| `device_software` | `tenant_title`, `tenant_vuln` |
| `software` | `installations_machine` |

The checks avoid issuing an unnecessary `dropIndex` against shared collections. This matters because even a drop request for an already absent index can acquire an exclusive collection lock. Failures are logged as warnings rather than preventing all other application startup work.

## Startup Sequence

```mermaid
sequenceDiagram
    participant Context as "Spring Application Context"
    participant Infra as "MongoInfraConfig"
    participant Conversion as "MongoCustomConversionsConfig"
    participant Mode as "Repository Configuration"
    participant Indexes as "MongoIndexConfig"
    participant Database as "MongoDB"

    Context->>Infra: Evaluate MongoDB property
    Infra->>Conversion: Create shared conversions
    Conversion->>Conversion: Register UTC dates and Decimal128
    Context->>Mode: Select standard or tenant-aware repositories
    Context->>Indexes: Start lifecycle at phase 0
    Indexes->>Database: Ensure unique and lookup indexes
    Indexes->>Database: Reconcile TTL indexes
    Indexes->>Database: Drop known stale indexes when present
    Database-->>Indexes: Initialization result
    Indexes-->>Context: Mark lifecycle running
```

## Retry Configuration

`RetryConfiguration` enables Spring Retry through `@EnableRetry`. It does not define a retry policy by itself. Retry behavior is therefore supplied by retry annotations or retry-aware components elsewhere in the library, while this module makes the interception mechanism available to the application context.

This is particularly relevant to persistence operations that can encounter optimistic-locking conflicts during concurrent updates.

## Operational Considerations

### Required Properties

A deployment that uses this module should make the MongoDB mode explicit:

```yaml
spring:
  data:
    mongodb:
      enabled: true

openframe:
  tenant-isolation:
    enabled: true
```

Set `openframe.tenant-isolation.enabled` to `false` for the standard repository path. When it is `true`, the application must provide a compatible `TenantIdProvider`; the tenant-aware template resolves it lazily but still requires it when tenant-scoped operations execute.

### Index Startup Dependencies

Index maintenance requires an operational MongoDB connection when the lifecycle starts. A context refresh that stops before lifecycle startup can avoid this connection, but a normal application startup cannot be considered ready until index initialization finishes.

Index creation and cleanup operate on shared collections. Deployments should therefore avoid running incompatible schema/index changes concurrently with unrelated collection-locking maintenance.

### Schema Rollouts

When adding a new status used by scripts or script schedules, update the partial unique index filter. When changing a TTL retention value, allow the startup lifecycle to apply `collMod`. When migrating Decimal128 values, account for older string values because read compatibility does not make mixed-type aggregation semantics safe.

## Source Components

The implementation is in the OpenFrame OSS Library repository:

- [`MongoInfraConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/MongoInfraConfig.java)
- [`MongoCustomConversionsConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/MongoCustomConversionsConfig.java)
- [`MongoConversionsContributor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/MongoConversionsContributor.java)
- [`LocalDateUtcMongoConverters`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/LocalDateUtcMongoConverters.java)
- [`MongoSyncConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/MongoSyncConfig.java)
- [`TenantAwareSyncConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/TenantAwareSyncConfig.java)
- [`TenantIsolationAutoConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/TenantIsolationAutoConfiguration.java)
- [`MongoIndexConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/MongoIndexConfig.java)
- [`RetryConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/config/RetryConfiguration.java)

## Summary

Mongo Config is the policy boundary between application configuration and synchronous MongoDB persistence. It ensures that mapping is deterministic, repository mode matches tenant-isolation settings, custom conversions remain centralized, tenant context is applied when required, retries are available, and database indexes are maintained as part of startup. Its most important invariants are the single conversions bean, UTC date persistence, tenant-aware template selection, and explicit index enforcement for identity, authorization, lifecycle, and retention behavior.
