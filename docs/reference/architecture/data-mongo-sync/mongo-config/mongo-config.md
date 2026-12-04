# Mongo Config

## Overview

The Mongo Config module is the configuration layer for synchronous MongoDB access in the `openframe-data-mongo-sync` library. It assembles the Spring Data MongoDB infrastructure used by OpenFrame services, including:

- Conditional activation of MongoDB and repository support.
- A single, shared custom-conversions bean.
- UTC-stable `LocalDate` persistence and Decimal128 `BigDecimal` persistence.
- Mongo auditing and a configured `MappingMongoConverter`.
- Startup-time index creation, migration cleanup, and TTL maintenance.
- Optional tenant-aware Mongo operations for isolated deployments.
- Spring Retry enablement for retryable data operations.

The module does not implement domain repositories itself. Instead, it establishes the infrastructure and repository mode that the repository modules in the parent `data-mongo-sync` module use.

## Position In the Data Layer

Mongo Config sits below synchronous repositories and above Spring Boot and Spring Data MongoDB. Its behavior is selected by application properties, so the same library can support shared-database operation and tenant-isolation operation without two repository configurations being active at once.

```mermaid
flowchart TD
    Application["OpenFrame Service"] --> Properties["MongoDB And Tenant Properties"]
    Properties --> Infra["Mongo Infra Config"]
    Properties --> Mode{{"Tenant Isolation Enabled?"}}
    Infra --> Conversion["Mongo Custom Conversions"]
    Infra --> Mapping["Mapping Mongo Converter"]
    Mode -->|"No"| Shared["Mongo Sync Config"]
    Mode -->|"Yes"| Tenant["Tenant Aware Sync Config"]
    Tenant --> TenantTemplate["Tenant Aware Mongo Template"]
    Shared --> Repositories["Standard Mongo Repositories"]
    Tenant --> Repositories
    Mapping --> Repositories
    Infra --> Indexes["Mongo Index Config"]
    Indexes --> Mongo[("MongoDB")]
    Repositories --> Mongo
```

## Configuration Components

### Mongo Infra Config

`MongoInfraConfig` is the entry point for Mongo infrastructure when `spring.data.mongodb.enabled` is `true`. It runs before Spring Boot's standard Mongo auto-configuration, enables Mongo auditing, and imports `MongoCustomConversionsConfig`.

It defines the `MappingMongoConverter` used by Spring Data repositories. The converter:

- Uses the application `MongoDatabaseFactory` and `MongoMappingContext`.
- Receives the module's single `MongoCustomConversions` instance.
- Replaces dots in map keys with `__dot__`, allowing map keys that would otherwise conflict with MongoDB field-name rules.

When MongoDB is disabled, this configuration is not activated.

### Mongo Custom Conversions Config

`MongoCustomConversionsConfig` owns the only `MongoCustomConversions` bean in this module. Keeping one bean is important because Spring Data MongoDB expects one authoritative conversion configuration; defining another one can create bean ambiguity or silently omit shared converters.

The bean configures three policies:

1. `BigDecimal` values are written using MongoDB Decimal128.
2. `LocalDate` values use the UTC converters from `LocalDateUtcMongoConverters`.
3. Additional application-specific converters are applied through ordered `MongoConversionsContributor` beans.

The contributor interface is intentionally an extension point rather than a second conversions bean. A service that needs an extra converter should publish a `MongoConversionsContributor` bean and configure the supplied `MongoConverterConfigurationAdapter`.

### Local Date UTC Converters

`LocalDateUtcMongoConverters` provides the paired writing and reading converters used by every custom-conversions configuration in this module:

- `LocalDateToUtcDateConverter` maps the start of a `LocalDate` at `00:00Z` to a MongoDB `Date`.
- `UtcDateToLocalDateConverter` reads a MongoDB `Date` as a `LocalDate` in UTC.

This avoids the default system-time-zone behavior of Spring's JSR-310 converters. Without the explicit UTC zone, two service instances in different time zones can encode the same logical date as different instants. That can break exact-date lookups and produce duplicate or overlapping period records.

### Mongo Sync Config

`MongoSyncConfig` activates standard synchronous repositories when both conditions are true:

- `spring.data.mongodb.enabled` is true.
- `openframe.tenant-isolation.enabled` is false or absent.

It scans `com.openframe.data.repository` and excludes repositories marked with `TenantAwareRepository`. The exclusion prevents tenant-aware repository fragments from being selected in shared-database mode. `ClientVersionThreshold` is imported as part of repository setup.

### Tenant Aware Sync Config

`TenantAwareSyncConfig` activates when both MongoDB and tenant isolation are enabled. It scans the same repository package but does not exclude tenant-aware repositories, allowing tenant-aware repository fragments to participate in the persistence layer.

The two repository configurations are mutually exclusive by their conditions. This prevents standard and tenant-aware repository modes from competing for the same application context.

### Tenant Isolation Auto Configuration

`TenantIsolationAutoConfiguration` provides the primary `mongoTemplate` bean when `openframe.tenant-isolation.enabled` is true. The bean is a `TenantAwareMongoTemplate` constructed from:

- `MongoDatabaseFactory` for database access.
- The configured `MongoConverter` for mapping.
- A lazily resolved `TenantIdProvider` for the current tenant identity.

The lazy provider avoids construction-order coupling between the template and the concrete tenant provider. The template remains the bean named `mongoTemplate`, which causes Spring Boot's default template auto-configuration to back off and lets repositories resolve tenant-aware operations transparently.

### Retry Configuration

`RetryConfiguration` enables Spring Retry annotations for the synchronous Mongo layer. It does not define retry policies itself; it makes retry interception available to components that declare retry behavior, such as optimistic-locking support elsewhere in `data-mongo-sync`.

### Mongo Index Config

`MongoIndexConfig` implements `SmartLifecycle`. At lifecycle phase `0`, its `start()` method initializes indexes after the application context has refreshed and before normal traffic is expected. Index initialization is idempotent where possible and records the running state for lifecycle management.

The configuration manages the following index categories:

| Area | Index behavior | Purpose |
| --- | --- | --- |
| SSO identities | Unique `provider` and `subject` | Enforces one SSO account per user. |
| OAuth authorizations | Sparse `retiredRefreshTokens.value` | Supports unknown refresh-token lookups without indexing absent values. |
| Application events | `userId` plus descending `timestamp` | Supports user event history queries. |
| Application events | `type` plus `metadata.tags` | Supports event classification and tag filtering. |
| Audit events | Seven-day TTL on `occurredAt` | Automatically removes old audit events. |
| OS update history | Document-specific TTL on `installedAt` | Applies the retention period defined by the OS update document. |
| Scripts | Partial unique `tenantId` and `name` | Allows name reuse after soft deletion. |
| Script schedules | Partial unique `tenantId` and `name` | Applies the same soft-delete-aware naming rule to schedules. |
| Knowledge-base folders | Collated name indexes | Supports case-insensitive, natural-name ordering. |

The script and schedule indexes include only `ACTIVE` and `ARCHIVED` records. The filter uses MongoDB's supported `$in` operator rather than `$ne`, because `$ne` is not valid in a partial-index expression in the target MongoDB deployment.

The index lifecycle also removes legacy indexes from tags, device software, and software collections. It deliberately does not drop the ordinary script `{tenantId, name}` index: Spring may recreate that index, and dropping it during a shared collection's concurrent index build can abort another deployment's build.

For existing TTL indexes, `ensureTtlIndex` compares the current retention period. If the duration changed, it uses MongoDB's `collMod` command instead of attempting to recreate the index, avoiding an `IndexOptionsConflict` failure.

Knowledge-base folder indexes include the same collation used by folder queries. This is required for MongoDB to use the index for case-insensitive and natural numeric ordering.

## Startup And Request Flow

```mermaid
sequenceDiagram
    participant App as "OpenFrame Service"
    participant Context as "Spring Application Context"
    participant Infra as "Mongo Infra Config"
    participant Mode as "Repository Mode"
    participant Index as "Mongo Index Config"
    participant Mongo as "MongoDB"

    App->>Context: Start application
    Context->>Infra: Activate when MongoDB is enabled
    Infra->>Context: Register converter and auditing infrastructure
    Context->>Mode: Evaluate tenant isolation property
    Mode->>Context: Register shared or tenant-aware repositories
    Context->>Index: Start lifecycle at phase 0
    Index->>Mongo: Ensure indexes and remove stale indexes
    Mongo-->>Index: Index state available
    Index-->>Context: Mark lifecycle running
    Context-->>App: Application ready for Mongo operations
```

For a normal repository operation, the converter and repository mode then participate as follows:

```mermaid
flowchart LR
    Request["Service Operation"] --> Repository["Spring Data Repository"]
    Repository --> Operations{{"Tenant Isolation?"}}
    Operations -->|"No"| Standard["Standard Mongo Operations"]
    Operations -->|"Yes"| Isolated["Tenant Aware Mongo Operations"]
    Standard --> Converter["Mapping Mongo Converter"]
    Isolated --> TenantFilter["Tenant Context And Query Isolation"]
    TenantFilter --> Converter
    Converter --> DateRules["UTC Dates And Decimal128"]
    Converter --> Mongo[("MongoDB")]
    DateRules --> Mongo
```

## Property Matrix

| `spring.data.mongodb.enabled` | `openframe.tenant-isolation.enabled` | Active repository configuration | Template behavior |
| --- | --- | --- | --- |
| `false` or absent | Any | No Mongo repository configuration from these conditional classes | No Mongo infrastructure activation from `MongoInfraConfig`. |
| `true` | `false` or absent | `MongoSyncConfig` | Spring's standard Mongo template and repositories. |
| `true` | `true` | `TenantAwareSyncConfig` | `TenantAwareMongoTemplate` is the primary `mongoTemplate`. |

`MongoIndexConfig` and other non-conditional configuration classes should be considered in the context of the application's component-scan and auto-configuration arrangement. The intended runtime path is that index initialization runs only where Mongo infrastructure is active and a `MongoTemplate` is available.

## Data Consistency Guarantees

### Date Stability

All `LocalDate` values represented by the shared conversions are encoded at UTC midnight. This makes equality and deduplication behavior independent of the host or pod time zone.

### Decimal Compatibility

New `BigDecimal` values are written as Decimal128. Existing deployments may contain a mixture of string and Decimal128 representations during migration or in installations that were not migrated. Both representations can be read as `BigDecimal`, but aggregation and comparison queries over mixed historical data may require data normalization before using operators such as `$gt` or `$sum`.

### Tenant Isolation

Tenant-aware operation is enabled at both repository registration and Mongo template selection. The repository mode ensures tenant-aware fragments are available, while the primary template supplies the tenant context used to isolate operations.

### Index-Enforced Invariants

Several application assumptions depend on indexes rather than application checks alone. In particular, the unique SSO identity index enforces the one-provider-and-subject-to-one-user rule, and the partial unique script indexes enforce active-name uniqueness while permitting reuse after soft deletion.

## Operational Considerations

- Enable MongoDB before expecting repository or index configuration to activate.
- Treat `openframe.tenant-isolation.enabled` as a deployment-wide mode switch; changing it changes both repository registration and the primary Mongo template.
- Keep the partial-index status list synchronized with every non-deleted script and schedule status.
- Do not add another `MongoCustomConversions` bean. Add a `MongoConversionsContributor` instead.
- Preserve explicit index names when changing index definitions so deployments can reconcile existing indexes predictably.
- When changing a TTL duration, rely on the existing `collMod` path rather than manually dropping the index during a rollout.
- Review mixed string and Decimal128 fields before running MongoDB comparisons or aggregations over migrated collections.

## Component Summary

| Component | Responsibility |
| --- | --- |
| `MongoInfraConfig` | Activates Mongo auditing, conversion, and mapping infrastructure. |
| `MongoCustomConversionsConfig` | Defines the single shared custom-conversions bean. |
| `MongoConversionsContributor` | Provides an extension point for additional converters. |
| `LocalDateUtcMongoConverters` | Persists and reads `LocalDate` values in UTC. |
| `MongoSyncConfig` | Registers non-tenant-aware synchronous repositories. |
| `TenantAwareSyncConfig` | Registers repositories for tenant-isolation mode. |
| `TenantIsolationAutoConfiguration` | Supplies the primary tenant-aware Mongo template. |
| `MongoIndexConfig` | Ensures, updates, and removes MongoDB indexes during startup. |
| `RetryConfiguration` | Enables Spring Retry interception. |

## Module Boundaries

Mongo Config is deliberately focused on infrastructure policy. Domain-specific repository methods, document models, tenant-aware repository support, and application services remain in neighboring parts of `openframe-data-mongo-sync`. This separation lets services reuse the same conversion, index, auditing, and tenant-mode behavior while retaining independent repository implementations.
