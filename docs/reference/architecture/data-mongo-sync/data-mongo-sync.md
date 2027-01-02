# Data Mongo Sync

## Purpose

Data Mongo Sync is the synchronous MongoDB persistence module in the OpenFrame OSS Library. It provides Spring Data MongoDB configuration, tenant-aware repository infrastructure, domain-specific repositories, persistence services, retry observability, and MongoDB lifecycle listeners.

The module is published as:

- **Maven artifact:** `com.openframe.oss:openframe-data-mongo-sync`
- **Version:** `7.3.41`
- **Source path:** `openframe-data-mongo-sync/src/main/java/com/openframe/data`
- **Core components:** 144

Data Mongo Sync supports both tenant-isolated and non-tenant-isolated deployments. It centralizes MongoDB conventions such as custom conversions, repository activation, tenant scoping, cursor pagination, atomic sequences, index management, retry handling, and targeted document updates.

## Architecture Overview

Data Mongo Sync is organized around a configuration layer, shared repository primitives, domain repositories, and supporting services.

```mermaid
flowchart TD
    Application[\"OpenFrame Services and API\"] --> Repositories[\"Domain Repositories\"]
    Application --> Services[\"Mongo-backed Domain Services\"]
    Repositories --> RepositoryCore[\"Repository Core\"]
    Services --> RepositoryCore
    RepositoryCore --> TenantSupport[\"Tenant-aware Repository Support\"]
    TenantSupport --> MongoTemplate[\"Tenant-aware MongoTemplate\"]
    Config[\"Mongo Config\"] --> MongoTemplate
    Config --> Repositories
    MongoTemplate --> MongoDB[\"MongoDB Collections\"]
    Retry[\"Retry Listener\"] --> Repositories
    Audit[\"Audit Logger\"] --> MongoDB
```

### Configuration and Infrastructure

The `mongo-config` components assemble the Spring Data MongoDB infrastructure:

- Enable MongoDB auditing and mapping conversion.
- Register shared custom conversions.
- Convert `LocalDate` values using UTC midnight.
- Persist `BigDecimal` values as MongoDB Decimal128 values.
- Select tenant-aware or non-tenant-aware repository configuration.
- Create a tenant-aware primary `MongoTemplate` when tenant isolation is enabled.
- Create or reconcile required indexes.
- Enable Spring Retry for retryable persistence operations.

### Repository and Service Layers

The repository layer contains domain-focused components for:

- Access roles and assignments.
- Authentication users and OAuth tokens.
- Devices, MDM state, and device publishing.
- Machine delivery and delivery sequences.
- Email blocking policies.
- Events, installers, knowledge-base items, notifications, and onboarding.
- Organizations, tenants, users, and user publishing.
- Push devices and notification settings.
- RMM policies, software, operating-system updates, and package matching.
- Tickets, ticket publishing, and time tracking.
- Tools and integrated-tool projections.

Supporting service components provide machine field updates, MDM state management, RMM software behavior, and software matching.

## Data Flow

A typical tenant-isolated persistence operation flows through the repository contract and shared tenant infrastructure before reaching MongoDB.

```mermaid
sequenceDiagram
    participant Caller as Application Caller
    participant Contract as Repository Contract
    participant Impl as Repository Implementation
    participant Support as Tenant-aware Support
    participant Template as Tenant-aware MongoTemplate
    participant Mongo as MongoDB

    Caller->>Contract: Request query or update
    Contract->>Impl: Invoke persistence operation
    Impl->>Support: Build tenant-scoped criteria
    Support->>Template: Execute query or update
    Template->>Mongo: Read or write tenant-scoped document
    Mongo-->>Template: Persistence result
    Template-->>Impl: Map result
    Impl-->>Caller: Return domain result
```

## Repository Structure

The module is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data`

Its principal areas are:

| Area | Responsibility |
| --- | --- |
| `mongo-config` | MongoDB configuration, conversions, repository activation, tenant isolation, indexes, and retry setup |
| `repository-core` | Tenant-aware repository support, cursor decoding, identifier filtering, and sequence primitives |
| `repository-access` | Role aggregation and role indexes |
| `repository-device` | Device inventory queries, updates, scheduling, and organization lookups |
| `repository-delivery` | Machine-delivery repository contracts and lifecycle operations |
| `repository-delivery-impl` | Tenant-aware delivery persistence and sequence allocation |
| `repository-ticket` | Ticket queries, updates, attachments, pagination, and projections |
| `repository-user` | User and invitation queries, pagination, and scoped organization updates |
| `repository-rmm-*` | RMM software, policy, script, schedule, vulnerability, and operating-system update persistence |
| `service-machine` | Machine field descriptors and agent-version comparison |
| `service-mdm` | MDM state recording, status derivation, request tracking, and wiped-device retirement |
| `service-rmm-software` | Homebrew and WinGet package-manager behavior |
| `service-rmm-software-matching` | Matching Fleet-reported software to package catalogs |
| `retry-listener` | Retry-attempt, recovery, and exhausted-retry logging |
| `audit-logger` | MongoDB save lifecycle logging for integrated tool agents |

## Core Components Documentation

The following component documentation describes the principal parts of Data Mongo Sync:

- [Mongo Config](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/mongo/config) — configuration, conversions, tenant-aware templates, indexes, and retry enablement.
- [Repository Core](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository) — shared repository support, cursor handling, tenant criteria, and sequence access.
- [Repository Access](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/access) — effective-role aggregation and role indexes.
- [Repository Device](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data/repository/device) — device inventory persistence and device-oriented projections.
- [Repository Delivery](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data/repository/delivery) — machine-delivery contracts and lifecycle state transitions.
- [Repository Notification](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data/repository/notification) — notification retrieval, read states, settings, and customer visibility.
- [Repository RMM Policy](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/policy) — software policies, scripts, schedules, executions, and action summaries.
- [Repository RMM OSUpdate](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate) — operating-system state, updates, device status, and update history.
- [Repository RMM Software](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data/repository/rmm/software) — software inventory, title aggregation, and vulnerability persistence.
- [Repository Ticket](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data/repository/ticket) — ticket operations, attachment upserts, pagination, and projection support.
- [Repository User](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data/repository/user) — user search, invitation queries, pagination, and organization scope updates.
- [Service MDM](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/mdm) — device MDM state and lifecycle services.
- [Service RMM Software](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software) — package-manager-specific script and argument handling.
- [Service RMM Software Matching](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software/matching) — conservative software-to-package matching strategies.
- [Retry Listener](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/retry) — retry lifecycle observability.
- [Audit Logger](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/audit) — MongoDB save-event logging.

## Design Characteristics

- **Tenant isolation:** Tenant-aware repositories and templates scope persistence operations to the active tenant when enabled.
- **Explicit repository behavior:** Complex filtering, aggregation, pagination, and updates use custom repository implementations rather than leaking MongoDB details to callers.
- **Stable pagination:** Many repositories use keyset cursors and deterministic sorting for repeatable result pages.
- **Atomic updates:** Sequence allocation, token registration, state transitions, and selected field updates use MongoDB atomic operations.
- **Shared conversion policy:** MongoDB conversion behavior is centralized to keep persisted values consistent across repositories.
- **Operational resilience:** Retry configuration and retry listeners provide controlled handling and observability for optimistic-locking and transient data-access failures.
- **Projection support:** Publishing components reconcile denormalized ticket, time-entry, and other read-model fields after domain changes.