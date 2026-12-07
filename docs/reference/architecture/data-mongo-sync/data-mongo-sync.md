# Data Mongo Sync

## Purpose

Data Mongo Sync is the synchronous MongoDB persistence module for OpenFrame. It provides Spring Data MongoDB infrastructure, tenant-aware access patterns, repository implementations, domain-specific queries, aggregation pipelines, lifecycle updates, and supporting services.

The module is published as `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41` and is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data`

The module contains 115 indexed components. It supports both shared-database deployments and tenant-isolated deployments through conditional MongoDB configuration and tenant-aware repository infrastructure.

## Architecture Overview

Data Mongo Sync separates MongoDB configuration and shared repository support from domain-specific repositories. Application and service layers depend on repository contracts, while the module translates those contracts into Spring Data MongoDB queries, updates, and aggregations.

```mermaid
flowchart TD
    Application[\"OpenFrame Application Services\"] --> Contracts[\"Repository Contracts\"]
    Contracts --> Repositories[\"Domain Repository Implementations\"]
    Repositories --> Support[\"Repository Support\"]
    Support --> Config[\"Mongo Config\"]
    Config --> Template[\"MongoTemplate or TenantAwareMongoTemplate\"]
    Template --> MongoDB[(\"MongoDB\")]
    Repositories --> Aggregations[\"Queries, Updates, and Aggregations\"]
    Aggregations --> MongoDB
    Config --> Conversions[\"Custom Conversions and Mapping\"]
    Config --> Indexes[\"Indexes, Migrations, and TTL Maintenance\"]
```

Tenant isolation is selected through application configuration. Shared repositories use standard MongoDB infrastructure, while tenant-aware repositories add tenant criteria and use `TenantAwareMongoTemplate`.

```mermaid
flowchart LR
    Properties[\"MongoDB and Tenant Properties\"] --> Mode{{\"Tenant Isolation Enabled?\"}}
    Mode -->|\"No\"| Shared[\"Shared MongoDB Configuration\"]
    Mode -->|\"Yes\"| Tenant[\"Tenant-Aware MongoDB Configuration\"]
    Shared --> Repository[\"Synchronous Repositories\"]
    Tenant --> Repository
    Repository --> Collections[\"Tenant-Scoped or Shared Collections\"]
```

## Repository Structure

| Area | Path | Components | Role |
| --- | --- | ---: | --- |
| Data Mongo Sync | `openframe-data-mongo-sync/src/main/java/com/openframe/data` | 115 | Synchronous MongoDB configuration, repositories, services, and persistence support |
| Mongo Config | `.../mongo-config` | 9 | MongoDB infrastructure, conversions, auditing, indexes, migrations, and tenant-aware configuration |
| Repository Support | `.../repository-support` | 2 | Tenant-aware repository helpers and cursor decoding |
| Repository Packages | `.../repository` | 8 shared components plus domain repositories | Shared repository infrastructure and domain-specific persistence boundaries |
| Services and Utilities | `.../service` and related packages | Included in total | Machine, RMM, software-matching, retry, and audit support |

## Core Component Documentation

### Mongo Config

Mongo Config establishes the synchronous MongoDB infrastructure used by the module. It provides:

- Conditional MongoDB and repository activation.
- Shared custom conversions.
- UTC-stable `LocalDate` persistence.
- Decimal128 persistence for `BigDecimal`.
- Mongo auditing and `MappingMongoConverter` configuration.
- Startup index creation, migration cleanup, and TTL maintenance.
- Optional tenant-aware Mongo operations.
- Spring Retry enablement.

Source area: `openframe-data-mongo-sync/src/main/java/com/openframe/data/mongo-config`

### Repository Support

Repository Support provides reusable primitives for custom repositories:

- `TenantAwareRepositorySupport` exposes tenant-aware MongoDB access and tenant criteria.
- `CursorBase64` decodes Base64 pagination cursors and reports malformed values through `InvalidCursorException`.

Source area: `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository`

### Domain Repository Components

The domain repositories provide focused persistence boundaries for OpenFrame features.

| Repository Area | Primary Responsibilities |
| --- | --- |
| Assignment Repository | Tenant-aware assignment queries, counts, grouping, target lookups, sorting, and keyset pagination |
| Auth User Repository | Targeted updates for user login timestamps and profile image URLs |
| Delivery Repository | Machine-delivery selection, lifecycle transitions, reruns, payload replacement, and tenant-local sequencing |
| Device Repository | Device inventory search, facets, pagination, lifecycle updates, wipe coordination, and software reservations |
| Email Repository | Blocked email-address and email-domain policy lookups with fail-open behavior |
| Event Repository | CRUD and filtered retrieval of external application events |
| Knowledgebase Repository | Folder and article queries, cursor pagination, counts, archived access, and subtree relationships |
| Notification Repository | Notification reads, recipient read-state updates, and notification preference persistence |
| Oauth Repository | OAuth token persistence and access-token or refresh-token lookup |
| Onboarding Repository | Tenant-level and user-level onboarding progress persistence |
| Organization Repository | Organization filtering, pagination, counts, sorting, and aggregate publication metadata |
| Push Device Repository | Tenant-aware mobile push-token registration, lookup, and deletion |
| Rmm Policy Repository | RMM policies, scripts, schedules, executions, software actions, and device state |
| Osupdate Repository | Operating-system update catalog queries, pending updates, summaries, and update history |
| Software Repository | Software-title search and device-software or CVE aggregation |
| Sequence Repository | Atomic MongoDB-backed counters for shared and tenant-isolated deployments |
| Tenant Repository | Tenant lookup, domain checks, profile updates, projections, and counts |
| Ticket Repository | Tenant-aware ticket queries, keyset pagination, statistics, transitions, and publication metadata |
| Timetracking Repository | Tenant-scoped time-entry queries, pagination, sorting, and reporting |
| Tool Repository | Integrated-tool filtering, text search, sorting, and facet discovery |
| User Repository | Tenant-scoped user and invitation queries, pagination, and user-derived ticket projections |

## Supporting Services

Data Mongo Sync also contains supporting components that keep persistence behavior consistent across services:

- **Retry Support** observes optimistic-locking and transient data-access retries without changing retry behavior.
- **Machine Service** centralizes machine field metadata and agent-version compatibility checks.
- **RMM Service** records device-wipe outcomes and triggers cleanup after successful wipes.
- **Software Matching Service** maps package-manager actions to scripts and command arguments for Brew and Winget.
- **Software Matching Helpers** correlate Fleet-reported software with package-manager catalogs while preserving ambiguous matches.
- **Audit Dto** logs selected `IntegratedToolAgent` save lifecycle information.

## Data Flow

A typical request enters through an application service, uses a repository contract, and is translated into a tenant-aware query or update. Mongo Config supplies conversions, mapping, indexing, and the selected MongoDB template.

```mermaid
sequenceDiagram
    participant Service as Application Service
    participant Repo as Repository Contract
    participant Impl as Repository Implementation
    participant Support as Repository Support
    participant Mongo as MongoDB

    Service->>Repo: Submit query or persistence operation
    Repo->>Impl: Invoke repository implementation
    Impl->>Support: Apply tenant and cursor support
    Support->>Mongo: Execute query, update, or aggregation
    Mongo-->>Support: Return documents or write result
    Support-->>Impl: Return mapped result
    Impl-->>Repo: Return domain result
    Repo-->>Service: Return application response
```

## Core References

The module's core implementation areas are:

- MongoDB configuration: `openframe-data-mongo-sync/src/main/java/com/openframe/data/mongo-config`
- Repository contracts and implementations: `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository`
- Machine and RMM services: `openframe-data-mongo-sync/src/main/java/com/openframe/data/service`
- Module artifact: `com.openframe.oss:openframe-data-mongo-sync`
- Repository: [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib)