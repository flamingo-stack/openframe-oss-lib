# Data Mongo Common

## Purpose

The Data Mongo Common module is the shared persistence contract for OpenFrame's MongoDB-backed services. It defines Mongo document models, embedded value objects, query-filter transfer objects, tenant-aware repository interfaces, and deterministic helper policies used by both blocking and reactive data modules.

The module is intentionally implementation-light. Mongo-specific repository implementations and infrastructure live in the Data Mongo Sync and Data Mongo Reactive modules. Data Mongo Common supplies the stable shapes and invariants those implementations share.

The module is published as `com.openframe.oss:openframe-data-mongo-common:7.3.41`. The OpenFrame OSS Tenant repository consumes this artifact at version `7.0.11` according to the available ecosystem snapshot. The consumer snapshot is partial, so the listed consumers are not an exhaustive proof of non-use elsewhere.

## Architecture Overview

```mermaid
flowchart TD
    Services["OpenFrame Services"] --> Common["Data Mongo Common"]
    Common --> Documents["Mongo Documents and Value Objects"]
    Common --> Contracts["Repository Contracts and Query Filters"]
    Common --> Policies["Validation, Naming, Retention, and Defaulting Policies"]
    Sync["Data Mongo Sync"] --> Common
    Reactive["Data Mongo Reactive"] --> Common
    Sync --> Mongo[("MongoDB")]
    Reactive --> Mongo
```

Data Mongo Common sits below application services and above the two access styles:

- **Documents and value objects** define persisted collections, embedded fields, indexes, timestamps, version fields, and tenant or customer scope markers.
- **Repository contracts** expose technology-neutral operations so blocking and reactive implementations can share service-facing semantics.
- **Policies and helpers** centralize behavior that must remain identical across services, such as notification defaults, version ordering, tag validation, cursor pagination, secret sealing, and derived execution identifiers.
- **Scope metadata** records whether a model is tenant-wide, customer-scoped, or intentionally outside customer filtering.

## Tenant and Customer Isolation

`TenantScoped` is the foundational interface. Implementing documents expose `getTenantId()` and `setTenantId(String)`, allowing tenant-aware Mongo infrastructure to apply isolation consistently.

The models use several complementary patterns:

| Pattern | Examples | Meaning |
| --- | --- | --- |
| Tenant marker | `Device`, `Ticket`, `Notification`, `SsoIdentity` | Every record belongs to a tenant and can be filtered by `tenantId`. |
| Unique tenant key | `TenantOnboardingProgress`, `MongoRegisteredClient`, `NotificationSettings` | Mongo indexes enforce one logical record per tenant or tenant/user pair. |
| Customer snapshot | `CommandExecution`, `DeviceOsPendingUpdate`, `Ticket` | Customer or organization identifiers are copied at write time so historical access remains stable if a device moves. |
| Customer bypass | `PackageCatalogRepositoryImpl` | Shared catalog data is explicitly treated as outside customer scope. |
| Embedded value | `ContactPerson`, `Alert`, `ComplianceRequirement`, `ScriptEnvVar` | The object is stored inside a parent document rather than as a collection of its own. |

Tenant isolation is not merely a query convention. Compound indexes commonly place `tenantId` first, and several models use tenant-scoped deterministic IDs such as `tenantId:machineId` or `tenantId:fleetHostId`.

## Document Domains

### Identity, Authentication, and Authorization

The authentication models support local credentials, federated identity, OAuth clients, and agent signing keys:

- **`AuthUser`** extends the shared user model with password hash, login provider, external subject, last-login time, and cached avatar URL. A compound tenant/email index enforces tenant-local uniqueness.
- **`SsoIdentity`** binds a provider and stable subject to one OpenFrame user. Its global `(provider, subject)` unique index intentionally prevents one SSO account from being attached to multiple users, even when email addresses are tenant-local.
- **`AppleUserToken`** stores an encrypted Apple refresh token for account-deletion revocation. The user identifier is unique, and the tenant identifier is indexed.
- **`MongoRegisteredClient`** stores tenant-specific OAuth client registration: authentication methods, grants, redirect URIs, scopes, proof-key and consent requirements, and token lifetimes.
- **`OAuthToken`** stores access and refresh token material, expiry instants, user, client, and scopes.
- **`AgentTokenKey`** stores tenant-scoped signing key material. Partial uniqueness allows at most one active key per tenant while a second index prevents duplicate key IDs.
- **`LegacyRoleProjection`** preserves the old `users.roles` representation. Only `OWNER` and `ADMIN` project to legacy roles; lower effective roles produce an empty list.

These models are consumed by authorization, gateway, API, client, and security services. Sensitive token and key fields are expected to be encrypted before persistence by the surrounding service or encryption infrastructure.

### Client, Tool, and Device Configuration

Configuration models describe how clients and integrated agents are installed and controlled:

- **`ClientFeatureFlag`** pairs an enabled flag with the minimum client version that may apply it. This prevents a flag from reaching an older binary before its fix is shipped.
- **`DownloadConfiguration`** describes operating-system-specific download links, names, installation type, bundle or service identifiers, and minimum OS version.
- **`IntegratedToolAgentConfiguration`**, **`ToolAgentAsset`**, and **`LocalFilenameConfiguration`** describe a tool agent release, its assets, local filenames, command arguments, status, and supported downloads.
- **`ToolOsSupport`** maps OpenFrame OS types to download OS names and compares dotted OS versions. Invalid or unavailable versions do not claim that a machine is unsupported.
- **`Device`** is the tenant-scoped device document. It links a machine, serial and model information, OS version, lifecycle status, type, last check-in, configuration, and health.
- **`RequiredTools`** defines the tool connections required for a device to count as managed: Fleet MDM and MeshCentral.
- **`MachineName`** chooses a human-facing machine name, preferring a non-blank technician nickname over the OS hostname.
- **`ClientVersionKey`** converts a numeric major/minor/patch version into a sortable long. Parts longer than six digits and the development version `0.0.0` are treated as unknown.
- **`Alert`**, **`SecurityAlert`**, and **`ComplianceRequirement`** are embedded device-health and compliance values.
- **`MdmRequest`** standardizes request ID, request time, and requesting actor fields for MDM operations.
- **`FleetHostDeletion`** and **`PendingHostMdmState`** hold deferred Fleet host deletion and pending host facts with tenant-aware deterministic IDs.

### Connectors and Delivery

The connector documents support Debezium recovery and machine delivery:

- **`ConnectorCheckpoint`** stores captured connector offsets keyed by base name.
- **`ConnectorBackfill`** records a gap backfill, its connector, state, creation time, and send time.
- **`ConnectorAlert`** records retryable connector failures, attempt counts, resolution state, and timestamps per tenant.
- **`ConnectorRecreationEvent`** records connector recreation events used by a rolling-window rate limiter. Old events are purged on write rather than by a TTL index.
- **`MachineDeliveryRollout`** stores one delivery payload for each `(type, targetId)` pair, including body hash, sequence, cursor, dispatch count, parent event, and root event. Starting a rollout replaces the running rollout for that target.

The connector records are operational state; they are not domain event history. Their timestamps and status fields support recovery schedulers and safe retry behavior.

### Notifications, Push, and Feature Flags

- **`Notification`** stores tenant-scoped in-app notification history, severity, category, title, description, attributes, Apple push category, and an optional correlation key. Its created-at field carries a 30-day Mongo TTL index.
- **`NotificationRetention`** centralizes the 30-day history/read-state retention period as `2,592,000` seconds.
- **`NotificationSettings`** stores per-user, per-tenant delivery preferences. Absence means enabled, and only explicitly listed groups are muted.
- **`NotificationSettingsPolicy`** implements the defaulting rules for the master switch and notification groups.
- **`PushDevice`** stores a user's push token, platform, app version, and lifecycle timestamps. Tenant/token uniqueness prevents duplicate registrations while tenant/user indexing supports lookup.
- **`FeFeatureFlags`** stores per-tenant frontend overrides. A present map entry overrides configuration; an absent entry falls back to application defaults.

```mermaid
flowchart LR
    Event["Domain Event"] --> Notification["Notification"]
    Notification --> Settings["Notification Settings"]
    Settings --> Decision{{"Enabled?"}}
    Decision -->|"Yes"| InApp["In-App or Push Delivery"]
    Decision -->|"No"| Suppressed["Suppressed"]
    Notification --> Retention["30-Day TTL"]
```

### Onboarding, Tenant, and Organization Data

- **`TenantOnboardingProgress`** is the single tenant-wide initial-setup record. The completed-step set is authoritative, and completion occurs only through the explicit completion action.
- **`UserOnboardingProgress`** is independent per user and tenant. It tracks completed steps, skip state, completion state, tour dialog, and whether the final setup screen was seen.
- **`SSOPerTenantConfig`** extends the shared SSO configuration with creation and modification timestamps.
- **`ContactPerson`** is an embedded organization contact value.
- **`OrganizationQueryFilter`** carries category, employee-count, contract, status, activity-window, and exclusion criteria for repository implementations.
- **`DefaultTenantIdProvider`** supplies the configured tenant ID and defaults to `oss` when no tenant-specific provider is installed.

### Email and External Application Events

- **`BlockedEmailAddress`** and **`BlockedEmailDomain`** use canonical email or domain values as their Mongo IDs, making exact lookups straightforward. The caller sets `createdAt` because an assigned ID makes the save appear to be an update to Spring Data auditing.
- **`ExternalApplicationEvent`** stores tenant-scoped external events, serialized payload, actor, timestamp, and source/version/tag metadata.

### RMM Scripts, Schedules, Software, and OS Updates

The RMM model family represents command execution, scheduled work, software orchestration, and operating-system update posture.

#### Scripts and Commands

- **`CommandExecution`** persists one machine's attempt within a batch command. It records queued/running/terminal status, shell, privilege, timeout, output, exit code, failure reason, correlation IDs, and customer snapshot.
- Persisted stdout and stderr are capped at 64 KiB. Truncation flags distinguish incomplete stored output from complete agent-side output.
- **`ScriptEnvVar`** provides immutable-style `sealed` and `revealed` transformations. Only secret, non-empty, unencrypted values are encrypted; only encrypted values are decrypted. Collection helpers apply the same rule to lists.
- **`ScriptDeliveryRetry`** stores retry messages with an absolute-expiry TTL index.
- **`ScheduledScriptCustomParams`** carries script ID, arguments, and environment variables for scheduled executions.
- **`ScriptQueryFilter`**, **`ScriptExecutionQueryFilter`**, **`ScriptScheduleQueryFilter`**, and **`ScheduleRunQueryFilter`** keep API-independent filtering criteria in the data layer. Null or empty lists generally mean no constraint; service code supplies business-specific exclusions such as hidden sources or test runs.

#### Scheduling and Dispatch

- **`ScheduleScriptMachineAssigned`** and **`SoftwareScheduleMachineAssigned`** maintain unique tenant/schedule/machine assignments.
- **`ScheduleScriptExecution`** aggregates one schedule fire and correlates it to leaf script executions. It snapshots targeted organizations for customer-scope decisions.
- **`SoftwareScheduleOnlineDispatch`** and **`SoftwareBundleOnlineDispatch`** track first-online dispatch state, expiry, and pending work.
- **`SoftwareSchedulePackage`** describes a package manager, package name, optional Homebrew subtype, and software ID.
- **`SoftwareExecutionId`** creates stable UUID-based IDs for bundles, schedules, and auto-update jobs. Auto-update IDs intentionally group devices by tenant, package, and version.

#### Software Actions and Vulnerabilities

- **`PackageAutoUpdatePolicy`** keeps one package policy per tenant, machine, package manager, and package name, while additional indexes support tenant/package and tenant/software lookups.
- **`PackageUpdateDeviceState`** tracks per-machine state for a package update request, including waiting holders, deadlines, retries, versions, reboot state, and failure data.
- **`SoftwareActionSummary`** is an aggregate result for an execution or schedule, including machine counts and timestamps.
- **`Vulnerability`** stores tenant/CVE uniqueness, affected software, device counts, discovery time, and update time. Its embedded `AffectedSoftware` values support software-title and device-count reporting.
- **`SoftwareActionQueryFilter`** filters software action status, action, kind, and package-manager engine.

#### OS Updates

- **`DeviceOsPendingUpdate`** stores the latest pending update per tenant, machine, and update identifier, including discovery, failure, download, reboot, and macOS presence data.
- **`DeviceOsUpdateHistoryEntry`** stores immutable install history with a 90-day retention policy and unique entry key per tenant, machine, and install event.
- **`LastOsInstall`**, **`OsUpdateInstalledTogetherCount`**, **`OsUpdateStabilityCounts`**, and **`OsUpdateStabilityReason`** are projection and reporting values for latest installs, co-installed updates, stability scores, and score penalties.
- **`OsVersionBuild`** stores the latest security build and optional hotpatch for a tenant/platform/OS-version tuple. Optimistic locking via `@Version` protects concurrent bulletin refreshes.

### Tickets, Tags, and Audit Messages

- **`Ticket`** is the primary tenant- and customer-scoped ticket document. It owns status, requester, external reference, device and organization snapshots, assignment, escalation, activity timestamps, deduplication state, and optimistic versioning.
- **`TicketAttachment`** stores metadata for externally stored files; the binary content remains in S3, MinIO, or equivalent storage.
- **`TicketNote`** stores editable internal notes linked to a ticket. Customer scope is inherited through the ticket rather than duplicated as an owner field.
- **`TicketStatusHistory`** is append-only status transition history with plain snapshots of old and new status names and kinds, so renamed or deleted live statuses do not rewrite historical meaning.
- **`EmailTicketOwner`** and **`SystemTicketOwner`** represent email and OpenFrame automation as ticket owners. The persisted class name of `EmailTicketOwner` is data and must not be renamed or moved without migration.
- **`TicketRepeatDigest`** produces a SHA-256 digest of title and description, separated by a null character, to distinguish changed alert repeats from identical repeats.
- **`TagAssignment`** provides a polymorphic tenant-scoped entity/tag link with optional per-device values and a uniqueness constraint across tenant, entity, tag, and entity type.
- **`TagValidation`** requires keys and values to begin with an alphanumeric character, contain only alphanumerics, underscores, or hyphens, and be no longer than 64 characters.
- **`AuditConstants`** centralizes audit headers, session attributes, failure reasons, and the one-hour duplicate window.
- **`AuditEventMessage`** is the nullable-safe event payload exchanged with audit infrastructure, including actor, tenant, organization, device, target, correlation, request, and change details.

### Package Catalog and Shared Repository Contracts

`PackageCatalogRepositoryCustom` and `PackageCatalogRepositoryImpl` provide a shared-catalog implementation using `MongoTemplate`:

1. Bulk upsert replaces entries by ID in unordered mode.
2. Name search filters by package manager.
3. A case-insensitive aggregation assigns exact, prefix, or contains scores.
4. Results are ordered by score, popularity or name, then package ID.
5. Cursor pagination carries score, package ID, and the secondary ordering key.
6. The response returns hits, total count, and a `hasMore` indicator.

The repository is explicitly marked as a customer-scope bypass because the catalog contains no customer data.

Technology-neutral base interfaces keep blocking and reactive implementations aligned:

- **`BaseApiKeyRepository`** defines find-by-ID/user, list-by-user, and expired-key operations.
- **`BaseTenantRepository`** defines find-by-domain and existence-by-domain operations.
- **`BaseIntegratedToolRepository`** defines lookup by tool type and human-readable key.
- **`BaseUserRepository`** defines find and existence checks by email and status.

The generic return types allow one contract to support `Optional`/`List` in blocking code and `Mono`/`Flux` in reactive code without importing either access technology into the common module.

## Persistence Invariants

### Indexes and Uniqueness

Indexes encode business constraints as well as query performance. Important examples include:

- one active agent token key per tenant;
- one SSO identity per provider subject globally;
- one OAuth client per tenant/client ID;
- one notification-settings document per tenant/user;
- one onboarding record per tenant or tenant/user;
- one assignment per tenant/schedule/machine;
- one command execution row per tenant/execution/machine;
- one ticket number, external reference, or active deduplication key where applicable.

Index changes should be treated as migrations. Several documents explicitly warn that live index definitions must not be edited in place.

### Retention and TTL

Mongo TTL indexes are used only where the data has a deliberate retention policy:

- notification history: 30 days;
- device OS update history: 90 days from `installedAt`;
- script delivery retry: expires at the stored `expiresAt` instant.

Connector recreation events use application-side purging instead, and therefore do not have a TTL index.

### Auditing and Timestamps

The module uses Spring Data auditing annotations for created and modified timestamps where infrastructure supplies auditing. Some models deliberately set timestamps in callers because assigned IDs make Spring Data classify every save as an update. Consumers must preserve those semantics when adding repository implementations.

### Serialization and Stable Data Names

Mongo class names and stored discriminators can become part of persisted data. `EmailTicketOwner` documents this explicitly. Renaming persisted classes, collection names, enum values, or identifier derivation inputs requires a migration or compatibility plan.

## Data Flow Examples

### Tenant-Scoped Notification

```mermaid
sequenceDiagram
    participant Service as "Application Service"
    participant Policy as "Notification Settings Policy"
    participant Mongo as "MongoDB"
    participant Device as "Push Device"

    Service->>Mongo: Save tenant notification
    Service->>Mongo: Read tenant and user settings
    Service->>Policy: Evaluate master and group defaults
    Policy-->>Service: Enabled or suppressed
    Service->>Mongo: Read tenant user push devices
    Mongo-->>Device: Delivery metadata
```

### RMM Command Lifecycle

```mermaid
flowchart LR
    Dispatch["Dispatch Command"] --> Queued["QUEUED Command Execution"]
    Queued --> Running["RUNNING after Agent Acknowledgment"]
    Running --> Terminal["Terminal Status and Output"]
    Terminal --> History["Customer-Scoped History"]
    Running --> Watchdog["Watchdog Deadline Sweep"]
    Watchdog --> Terminal
```

### OS Update Reporting

```mermaid
flowchart TD
    Agent["Agent Reports Update"] --> Pending["Device OS Pending Update"]
    Agent --> History["Device OS Update History"]
    Pending --> Enrichment["Build and Stability Enrichment"]
    History --> Enrichment
    Enrichment --> Report["Tenant and Customer Reports"]
```

## Integration With Neighboring Modules

- **Data Mongo Sync** supplies synchronous Mongo configuration, indexes, tenant isolation, repositories, services, and retry behavior over these common documents.
- **Data Mongo Reactive** supplies reactive configuration and repositories over the same persistence model.
- **Data Kafka**, **Data NATS**, and event-publishing modules consume document state to publish delivery, audit, connector, and lifecycle events.
- **API Service Core**, **External API Service Core**, **Management Service Core**, **Client Core**, **Gateway Service Core**, and **Stream Service Core** use the documents and filters as service-layer contracts.
- **Core Crypto** and security modules provide encryption and authorization behavior around sensitive fields and scoped reads.
- **Machine Delivery**, notification modules, and RMM services use the rollout, notification, script, schedule, package, and OS-update records to coordinate asynchronous work.

These relationships describe the module tree and published artifact contracts; Data Mongo Common itself does not expose HTTP endpoints or start background workers.

## Extension Guidance

When adding a new model:

1. Decide whether it is tenant-scoped, customer-scoped, embedded, or intentionally shared.
2. Define the collection and document identity explicitly.
3. Put tenant fields first in compound indexes when tenant filtering is part of the access path.
4. Encode uniqueness and lifecycle retention in indexes where the invariant is database-enforceable.
5. Keep API-layer filter types out of this module; create a data-layer filter and map it in the service layer.
6. Document encryption, snapshot, migration, and defaulting semantics beside the fields they govern.
7. Reuse shared helpers such as `MachineName`, `ClientVersionKey`, `TagValidation`, `NotificationSettingsPolicy`, and `SoftwareExecutionId` instead of duplicating their rules.
8. Treat public model names, collection names, persisted class names, and derived IDs as compatibility surfaces because downstream OpenFrame repositories consume the published artifact.

## Operational Summary

Data Mongo Common is the schema and behavior boundary shared by OpenFrame's persistence adapters. Its most important responsibilities are enforcing tenant-aware data shapes, preserving customer-scope history, making asynchronous RMM and connector state durable, centralizing notification and security defaults, and keeping synchronous and reactive repositories interchangeable at the contract level.
