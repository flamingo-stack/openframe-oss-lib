# Data Mongo Common

## Overview

The Data Mongo Common module is the shared persistence model and data-layer contract for OpenFrame's MongoDB-backed services. It defines Spring Data MongoDB documents, embedded value objects, tenant-scoping conventions, query-filter transport objects, serialization helpers, retention policies, indexes, and deterministic identifiers used by synchronous and reactive MongoDB modules.

The module is intentionally focused on shared structure and behavior rather than database connection management. MongoDB infrastructure, custom conversions, index lifecycle, tenant-isolation enforcement, and repository implementations are supplied by the Data Mongo Sync and Data Mongo Reactive modules.

The published Maven artifact is `com.openframe.oss:openframe-data-mongo-common:7.3.41`. It is consumed by the OpenFrame OSS Tenant application together with the synchronous and reactive MongoDB artifacts.

## Architectural Role

Data Mongo Common sits below application services and above MongoDB-specific repository and infrastructure implementations. Its types are shared by authorization, API, management, notification, device, ticketing, RMM, onboarding, event, and delivery flows.

```mermaid
flowchart LR
    Services["OpenFrame Services"] --> Models["Data Mongo Common Models"]
    Models --> Sync["Data Mongo Sync"]
    Models --> Reactive["Data Mongo Reactive"]
    Sync --> Mongo["MongoDB"]
    Reactive --> Mongo
    Models --> Events["Events And Delivery"]
    Models --> Security["Authorization And Tenant Context"]
```

### Module Boundaries

- **Data Mongo Common** defines document shapes, embedded objects, filters, constants, and pure helper logic.
- **Data Mongo Sync** provides synchronous repositories, Mongo configuration, custom conversions, indexes, retry behavior, and tenant-aware repository support.
- **Data Mongo Reactive** provides reactive Mongo configuration and reactive repositories for selected flows such as OAuth and onboarding.
- **Application services** map API inputs to the module's data-layer filters and coordinate business workflows.
- **MongoDB** stores tenant-scoped operational data, audit history, notification state, RMM state, and integration metadata.

## Core Design Principles

### Tenant Scoping

`TenantScoped` is the common contract for documents that belong to a tenant. It exposes a readable and writable `tenantId`, allowing tenant-aware infrastructure and repositories to apply a consistent isolation policy. Most operational collections include an index on `tenantId` or a compound index beginning with `tenantId`.

The contract is deliberately small:

```java
public interface TenantScoped {
    String getTenantId();
    void setTenantId(String tenantId);
}
```

Not every shared type is a persisted document. Embedded values, query filters, summaries, and utility classes do not implement `TenantScoped` when tenant ownership is supplied by their containing document or query context.

### Explicit Invariants Through Indexes

MongoDB annotations encode important invariants close to the model:

- Unique tenant keys prevent duplicate tenant-local records.
- Compound indexes support the access patterns used by list, status, correlation, and watchdog queries.
- Global uniqueness is used only where the business rule is global, such as an SSO provider and stable subject pair.
- TTL indexes enforce bounded retention for notification history, notification read states, and delivery retries.
- Version fields on mutable aggregates support optimistic concurrency.

Index definitions are part of the persistence contract. Live index definitions should be changed through a deliberate migration process rather than edited casually.

### Explicit Defaulting

Several models intentionally distinguish absent data from an explicit false or empty state:

- Missing `NotificationSettings` means notifications are enabled.
- A missing notification setting group is enabled unless it is listed in `mutedGroups`.
- A missing feature-flag override falls back to application configuration.
- A missing user picture means no picture claim is currently known.
- A null OS update failure timestamp means the latest install did not fail or has not been attempted.

Consumers should preserve these semantics instead of normalizing absent fields into potentially different values.

## Document Families

### Authentication And Identity

The authentication family contains the persistence models needed for multi-tenant login and federation:

- `AuthUser` extends the shared user model with password, provider, external identity, login, and cached profile-image state. A unique `(tenantId, email)` compound index prevents duplicate tenant-local accounts.
- `SsoIdentity` links a provider-stable subject to an OpenFrame user. Its unique `(provider, subject)` index is intentionally global, enforcing the rule that one SSO account maps to exactly one user platform-wide.
- `AppleUserToken` stores an encrypted Apple refresh token until account deletion can revoke it. The token is indexed by user and tenant and is deleted after successful revocation.
- `MongoRegisteredClient` stores tenant-local OAuth client registrations, including grants, redirect URIs, scopes, PKCE, consent, and token lifetime settings.
- `OAuthToken` stores access and refresh token material, expiry timestamps, user and client ownership, and scopes.
- `SSOPerTenantConfig` extends the shared SSO configuration with creation and modification timestamps.

The identity model separates trusted provider identifiers from mutable email claims. This is important for preventing account takeover when provider email data is not authoritative.

### Devices And Tool Configuration

The device family represents managed machines and the values used to determine their state:

- `Device` stores tenant ownership, machine linkage, hardware identity, OS version, status, type, last check-in, configuration, and health.
- `Alert`, `SecurityAlert`, and `ComplianceRequirement` are embedded status records for health, security, and compliance presentation.
- `MachineName.preferred` selects a non-blank technician nickname and otherwise uses the OS hostname.
- `ClientVersionKey.parse` converts a bounded `major.minor.patch` version into a comparable numeric key and rejects unknown, malformed, oversized, or `0.0.0` development versions.
- `RequiredTools.REQUIRED_TOOL_TYPES` defines the tool connections required before a device is considered managed.
- `IntegratedToolAgentConfiguration`, `ToolAgentAsset`, `LocalFilenameConfiguration`, and `DownloadConfiguration` describe downloadable agent and asset metadata.
- `ToolOsSupport` maps supported operating systems to download configuration names and compares dotted minimum OS versions.

The device types are consumed by client management, tool installation, fleet views, software operations, compliance, and API data fetchers.

### Connector Recovery And Delivery

Connector and delivery documents coordinate long-running integration work:

- `ConnectorCheckpoint` stores connector offsets captured for a Debezium base name.
- `ConnectorBackfill` records a gap recovery request and its lifecycle status.
- `ConnectorAlert` records tenant-specific connector failures, retry attempts, and resolution state.
- `ConnectorRecreationEvent` records connector recreation events for rolling-window rate limiting across management replicas.
- `MachineDeliveryRollout` stores one delivery payload per tenant and target, including sequence, cursor, dispatch count, content hash, and rollout status.

These documents provide durable coordination state. Schedulers and publishers in other modules interpret their statuses and timestamps.

### Notifications And Push Delivery

The notification family separates the notification event from recipient-specific state and user preferences:

- `Notification` stores title, description, category, severity, attributes, push metadata, tenant ownership, and an optional correlation key.
- `NotificationReadState` stores recipient, notification, entity, status, and read timestamps. Its compound indexes support recipient, category, type, and entity-wide archive queries.
- `NotificationSettings` stores a user's tenant-local master switch and muted groups. Absence of a document means all delivery is enabled.
- `NotificationSettingsPolicy` centralizes the defaulting rules for master and group enablement.
- `NotificationRetention.HISTORY_TTL_SECONDS` sets notification and read-state retention to 30 days.
- `PushDevice` stores tenant/user device tokens and platform metadata, with unique tenant-token registration.

Notification creation and read-state writes are designed to support in-place correlation updates, efficient unread queries, and automatic history expiration.

### Onboarding And Feature Flags

`TenantOnboardingProgress` stores one explicit setup record per tenant. Completed steps are add-only and idempotent, while the tenant-wide `completed` marker is set only by the explicit completion action.

`UserOnboardingProgress` stores independent progress per `(userId, tenantId)`. It tracks completed steps, skip state, completion, the Mingo tour dialog, and whether the final setup screen has been seen. Reset operations are expected to clear the associated state rather than infer progress from other records.

`FeFeatureFlags` stores per-tenant frontend overrides in a map. A property present in the map overrides configuration; an absent property falls back to the configured default. `ClientFeatureFlag` adds minimum-client-version gating for agent behavior, preventing a flag from being applied to clients too old to support it.

### Tickets And Audit Data

The ticket family provides the persistence model for PSA workflows:

- `Ticket` is the primary aggregate and stores current status, ownership, requester, organization, device, assignment, activity, resolution, AI state, and optimistic version information.
- `TicketAttachment` stores external object-storage metadata rather than file contents.
- `TicketNote` stores editable technician notes separately from chat messages.
- `TicketStatusHistory` stores immutable status-transition snapshots, including actor, reason, and old/new status labels.
- `EmailTicketOwner` models an email-based owner and validates that its address is non-blank.
- `ContactPerson` is an embedded organization value object.
- `OrganizationQueryFilter` carries organization filtering criteria without coupling repositories to the API module.

`AuditEntry` is a builder-based in-memory audit representation. It validates the presence of an outcome, derives a target type when one is absent, and converts supported detail values into plain JSON-friendly values. `AuditJsonTextConverter` serializes audit maps into relaxed JSON with ISO-8601 dates, plain decimal numbers, and string ObjectIds. `AuditConstants` centralizes audit headers, request/session attributes, and the one-minute duplicate suppression window.

### RMM Commands, Scripts, Scheduling, And Software

The RMM family is the largest operational domain in the module. It supplies shared state for dispatch, execution, scheduling, package updates, and vulnerability reporting.

#### Command And Script Execution

- `CommandExecution` stores one machine's ad-hoc command attempt, with lifecycle status, shell, privilege, timeout, output, exit code, timing, and failure information.
- Its unique `(tenantId, executionId, machineId)` index prevents duplicate machine rows within a batch execution.
- Output is capped at 64 KiB per stream; truncation flags indicate that the complete output remains on the agent.
- `ScriptDeliveryRetry` stores retry payloads and expires them through an `expiresAt` TTL index.
- `ScriptEnvVar` provides immutable-style sealing and revealing of secret environment values and supports bulk operations.

#### Schedules And Dispatch

- `ScheduleScriptExecution` is the aggregate row for one scheduled fire and correlates its leaf executions through `executionId`.
- `ScheduleScriptMachineAssigned` and `SoftwareScheduleMachineAssigned` represent tenant-local schedule assignments with unique schedule-machine pairs.
- `ScheduledScriptCustomParams` stores script arguments and environment variables.
- `SoftwareScheduleOnlineDispatch` and `SoftwareBundleOnlineDispatch` defer dispatch until a machine is first observed online, tracking expiry and dispatch status.
- `SoftwareSchedulePackage` describes a package manager, package name, optional Homebrew subtype, and software identifier.

#### Software Actions And Auto-Update

- `PackageAutoUpdatePolicy` stores tenant/machine/package policy state and the latest request identity.
- `PackageUpdateDeviceState` tracks per-machine package update progress, waiting reasons, holders, retry count, versions, and result details.
- `SoftwareActionSummary` provides an aggregate view of machine counts and action lifecycle.
- `SoftwareExecutionId` deterministically derives UUIDs for bundles, schedules, and auto-update jobs. Auto-update identity includes tenant, package, and version so machines joining later share the same logical job.

#### OS Updates And Vulnerabilities

- `DeviceOsPendingUpdate` stores one pending update per tenant, machine, and update identifier, with discovered time and latest failure state.
- `DeviceOsUpdateHistoryEntry` stores immutable installation records and retains them for 90 days from `installedAt`.
- `LastOsInstall` is a projection value for the latest installation.
- `OsVersionBuild` stores the latest vendor security build for a tenant/platform/OS-version tuple and uses optimistic versioning.
- `Vulnerability` stores tenant CVEs, affected software, discovery time, counts, and update time. Nested `AffectedSoftware` values identify impacted software titles and installed versions.

### Tags And Filtering

`TagAssignment` provides a unified discriminator-based association between a tag and an entity such as a device or script. Its unique index prevents duplicate tenant/entity/tag/type combinations while allowing per-device tag values.

`TagValidation` is the shared validation boundary for tag keys and values. Both must be non-empty, no longer than 64 characters, start with an alphanumeric character, and contain only alphanumerics, underscores, or hyphens.

The module also defines dependency-free query filters used by repositories and service mappers:

- `OrganizationQueryFilter` filters organizations by category, employee range, contract state, status, activity window, and exclusions.
- `ToolQueryFilter` filters integrated tools by enabled state, type, category, and platform category.
- `UserQueryFilter` carries literal case-insensitive substring criteria for email and name plus status. Despite the legacy `Regex` suffix, callers must not treat the values as regular expressions.
- `ScriptQueryFilter`, `ScriptExecutionQueryFilter`, `ScriptScheduleQueryFilter`, `ScheduleRunQueryFilter`, and `SoftwareActionQueryFilter` express RMM list constraints without importing API-layer DTOs.

## Persistence And Lifecycle Semantics

### Creation And Modification Timestamps

Models use Spring Data auditing annotations where the persistence configuration enables auditing. Some types intentionally require the caller to assign timestamps because their identifiers are assigned before saving. In particular, blocked email records use the canonical email or domain as the identifier, so `@CreatedDate` does not fire as it would for a newly generated identifier.

### Retention

The module declares retention at the model boundary when expiration is intrinsic to the data:

| Data | Retention mechanism | Policy |
| --- | --- | --- |
| Notifications | TTL index on `createdAt` | 30 days |
| Notification read states | TTL index on `createdAt` | 30 days |
| Script delivery retries | TTL index on `expiresAt` | Per-record expiry |
| OS update history | Collection TTL configured by Mongo infrastructure using `installedAt` | 90 days |
| Connector recreation events | Explicit purge during writes | Rolling-window limiter, no TTL index |

### Optimistic Concurrency

`Ticket` and `OsVersionBuild` include Spring Data `@Version` fields. Repository updates must preserve version checks and handle optimistic-lock failures as concurrency outcomes rather than silently overwriting another writer.

### Polymorphic Mongo Data

`EmailTicketOwner` participates in stored polymorphic ticket-owner data. Its class name is persisted in Mongo type metadata, so renaming or moving the class requires a data migration and coordinated reader compatibility.

## Representative Data Flows

### Tenant-Scoped Read And Write

```mermaid
sequenceDiagram
    participant Service as "Application Service"
    participant Repo as "Tenant-Aware Repository"
    participant Mongo as "MongoDB"

    Service->>Repo: Build query with tenant context
    Repo->>Mongo: Apply tenant predicate and indexes
    Mongo-->>Repo: Return tenant-local documents
    Repo-->>Service: Map documents to service result
    Service->>Repo: Save document with tenantId
    Repo->>Mongo: Validate uniqueness and persist
    Mongo-->>Repo: Acknowledge write
```

### Script Execution Lifecycle

```mermaid
flowchart TD
    Start["Dispatch Request"] --> Aggregate["Create Execution Aggregate"]
    Aggregate --> MachineRows["Create Per-Machine Rows"]
    MachineRows --> Agent["Agent Runs Command Or Script"]
    Agent --> Result["Receive Result Frame"]
    Result --> Update["Update Status, Output, And Timing"]
    Update --> Complete["Complete Or Mark Failed"]
    Agent --> Retry["Persist Delivery Retry"]
    Retry --> Expire["TTL Removes Expired Retry"]
```

### Notification State

```mermaid
flowchart LR
    Event["Domain Event"] --> Notification["Notification Document"]
    Notification --> ReadState["Recipient Read State"]
    Preferences["Notification Settings"] --> Policy["Notification Settings Policy"]
    Policy --> Delivery["In-App, NATS, Or Push Delivery"]
    ReadState --> Archive["Unread, Read, Or Archive Queries"]
    Retention["30-Day TTL"] --> Notification
    Retention --> ReadState
```

## Integration With Neighboring Modules

### Data Mongo Sync

The synchronous module supplies the repositories that consume these documents and filters. It also supplies Mongo infrastructure such as custom conversions, indexes, retries, tenant isolation, and service implementations. Data Mongo Common should remain free of repository implementation details so both sync and reactive consumers can share the same model contract.

### Data Mongo Reactive

The reactive module uses selected common documents for non-blocking OAuth and onboarding persistence. Reactive repositories must preserve the same tenant uniqueness and defaulting semantics as synchronous repositories.

### API And Service Modules

API DTOs are not used as repository filter types. Service layers translate API filter inputs into the common filter objects, keeping persistence code independent of GraphQL or REST transport models. The same separation applies to RMM execution and scheduling filters.

### Event, NATS, Kafka, And Delivery Modules

Event and messaging modules use common documents as durable state around event processing, connector recovery, machine delivery, notifications, and agent execution. The common module defines the state and correlation identities; publishers, listeners, schedulers, and handlers define when state transitions occur.

## Extension And Change Guidance

When adding or changing a model:

1. Decide whether it is a persisted document, embedded value, projection, filter, or pure helper.
2. Implement `TenantScoped` when the record is tenant-owned and must participate in tenant isolation.
3. Define uniqueness and query indexes from actual access patterns, with tenant fields first for tenant-local data.
4. Document null, absent, default, and lifecycle semantics in the model.
5. Treat collection names, field names, enum values, stored type names, and correlation identifiers as compatibility contracts.
6. Add migrations when changing live index definitions or polymorphic stored class names.
7. Preserve API independence by placing repository filters and projections in this module rather than importing transport DTOs.
8. Coordinate public changes with downstream consumers because the library is published as `com.openframe.oss:openframe-data-mongo-common` and is consumed by OpenFrame OSS Tenant.

## Summary

Data Mongo Common is the persistence vocabulary shared across OpenFrame. Its tenant-scoped documents, explicit indexes, lifecycle constants, filters, and pure helpers provide stable contracts for Mongo repositories and higher-level services. The module does not own connection setup or repository orchestration; instead, it makes those layers consistent by centralizing the data shapes and invariants that must remain compatible across synchronous, reactive, event-driven, and API-facing components.
