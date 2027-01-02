# Management Service Core

## Overview

The Management Service Core module is the Spring Boot management-plane library for OpenFrame. It assembles application configuration, administrative REST endpoints, startup reconciliation, scheduled maintenance, agent and client configuration seeding, NATS JetStream setup, package-catalog synchronization, and Windows OS-update enrichment.

The module is published as `com.openframe.oss:openframe-management-service-core` at version `7.3.41`. It is consumed by the OpenFrame OSS Tenant service, where it runs alongside the shared data, security, audit, NATS, Redis, and event infrastructure.

The module is intentionally orchestration-oriented. Domain documents and persistence abstractions come from the data modules, while this module coordinates them at startup or on scheduled intervals. Most operations are retryable: failures are logged, state is retained where possible, and a later application start or scheduler tick can try again.

## Architectural Role

Management Service Core sits between HTTP or scheduled triggers and the shared OpenFrame services. Its principal boundaries are:

- **Configuration and security:** component scanning, password encoding, scheduling, and distributed locking.
- **Management APIs:** integrated-tool administration, device-index resynchronization, and a temporary compatibility endpoint.
- **Startup initialization:** agent secrets, agent configurations, client configuration, versions, feature flags, and NATS streams.
- **Operational maintenance:** publication retries, API-key statistics, device heartbeat detection, Fleet MDM maintenance, and package synchronization.
- **Enrichment:** vendor-backed Windows update metadata from MSRC and CISA KEV data.

```mermaid
flowchart LR
    HttpClients["Management API Clients"] --> Controllers["Management Controllers"]
    Schedulers["Scheduled Jobs"] --> Services["Management Services"]
    Startup["Application Startup"] --> Initializers["Startup Initializers"]
    Controllers --> Services
    Initializers --> Services
    Services --> Mongo["MongoDB and Data Repositories"]
    Services --> Redis["Redis and Distributed Locks"]
    Services --> Nats["NATS and JetStream"]
    Services --> Kafka["Kafka and Debezium"]
    Services --> Vendors["External Vendor Feeds"]
    Services --> Audit["Audit Infrastructure"]
```

## Bootstrap Lifecycle

`ManagementConfiguration` scans the `com.openframe` package and contributes a BCrypt `PasswordEncoder`. `ShedLockConfig` enables scheduling and scheduler locks with a default maximum lock duration of ten minutes. Its Redis lock key prefix is tenant-scoped through `OpenframeRedisKeyBuilder`, preventing scheduled work for one tenant from colliding with another tenant's work.

Application runners then establish or reconcile management state. The explicit orders create the following important dependencies:

1. `IntegratedToolAgentInitializer` loads configured agent JSON resources and updates agent fields.
2. `OpenFrameClientConfigurationInitializer` loads `agent-configurations/client-configuration.json`.
3. `OpenFrameClientVersionInitializer` applies the configured client version and propagates release versions to applicable tool agents.
4. `OpenFrameClientFeatureFlagsInitializer` applies configured client feature flags after the client configuration exists.
5. `AgentLogKeyInitializer` creates the agent log key if absent.
6. `AgentRegistrationSecretInitializer` creates the initial agent-registration secret if absent.
7. `NatsStreamConfigurationInitializer` reconciles required JetStream streams and removes obsolete streams.

The two unnumbered secret initializers are deliberately failure-tolerant. An initialization error is logged and the application continues, allowing a later restart to retry. Agent configuration loading is also per-resource tolerant: a missing or malformed resource is logged without preventing other resources from being processed. In contrast, no configured agent resource causes `IntegratedToolAgentInitializer` to fail fast because the service cannot establish a valid agent catalog.

```mermaid
flowchart TD
    Start["Application Starts"] --> Scan["Component Scan and Core Beans"]
    Scan --> AgentConfig["Load Integrated Tool Agent Configurations"]
    AgentConfig --> ClientConfig["Load OpenFrame Client Configuration"]
    ClientConfig --> ClientVersion["Apply Client Version and Release Versions"]
    ClientVersion --> FeatureFlags["Apply Client Feature Flags"]
    FeatureFlags --> Secrets["Ensure Agent Keys and Registration Secret"]
    Secrets --> Streams["Reconcile NATS Streams"]
    Streams --> Ready["Management Ready"]
```

## Management APIs

### Integrated Tool Administration

`IntegratedToolController` exposes `/v1/tools` for tenant-scoped integrated-tool management.

| Operation | Behavior |
|---|---|
| `GET /v1/tools` | Returns all tools and records credential-view audit entries. |
| `GET /v1/tools/{id}` | Returns one tool when found and audits credential viewing. |
| `POST /v1/tools/{key}` | Saves or updates a tool addressed by its tenant-scoped key. |

The POST path treats the path variable as the stable tool key, not the MongoDB document identifier. For an existing tool, the implementation preserves the existing document ID and preserves an existing API key when the incoming payload omits it. For a new tool, it clears the ID so persistence can generate a fresh one. It then assigns the current tenant, enables the tool, and avoids a write when the resulting configuration is unchanged.

A successful save is wrapped by `ManagementAudit`, followed by Debezium connector creation or update and invocation of every `IntegratedToolPostSaveHook`. Hook failures are isolated and logged so an optional side effect cannot invalidate the tool save. The `IntegratedToolPostSaveHook` interface is the module's lightweight extension point for service-specific post-save behavior.

### Device Pinot Resynchronization

`DevicePinotResyncController` exposes `POST /v1/devices/pinot-resync`. It reads all machines through `MachineRepository`, sends them through `MachineTagEventService.processMachineSaveAll`, and returns a completion status with the number of machines processed. The operation is audited as `PLATFORM_DEVICE_INDEX_SYNC`; the count is recorded when the result contains one or more devices.

This endpoint is a full resynchronization trigger rather than an incremental update API. It is therefore operationally significant for large tenants and should be protected by the application's surrounding authorization and audit configuration.

### Deprecated Release Endpoint

`ReleaseVersionController` retains `POST /v1/cluster-registrations` as a no-op compatibility endpoint. It returns a successful response for an existing cluster-registration job but does not update release state. Client versions are now initialized by `OpenFrameClientVersionInitializer`. The endpoint is marked for removal, together with its caller, by 2026-07-11.

## Startup Configuration and Version Propagation

`IntegratedToolAgentInitializer` reads agent configuration paths from `AgentConfigurationProperties`. It deserializes each resource into an `IntegratedToolAgentConfiguration`, then applies deployment properties for:

- Agent versions, including the top-level MeshCentral and Fleet MDM versions.
- The nested `osqueryd` asset version for Fleet MDM.
- Minimum supported OS versions by operating system.
- Additional run-command arguments.

`OpenFrameClientConfigurationInitializer` loads the packaged client configuration and updates it through `OpenFrameClientConfigurationService`. `OpenFrameClientVersionInitializer` passes the configured client version to `ClientVersionService`, which is responsible for updating the client document and marking release-version agents for republishing. Feature flags are processed afterward by `ClientFeatureFlagsService`.

The `AgentVersionUpdatePublishFallbackScheduler` provides a recovery path for publication failures. When enabled, it periodically checks the OpenFrame client configuration and enabled integrated tool agents. Entities with no publish state, an unpublished state below the configured attempt limit, or an otherwise retryable state are sent to their respective NATS publishers. Client and agent processing are isolated so a failure in one category does not stop the other.

## NATS and JetStream Stream Reconciliation

`NatsStreamConfigurationInitializer` declares file-backed, limits-retention JetStream streams for machine and user events. The configured stream families cover tool connections, installed agents, hostnames, time zones, operating-system information, execution acknowledgements, delivery results, package-manager responses, OS-update responses, package updates, OS-update installation and restart results, and package-adoption status.

Several short-lived streams use explicit maximum ages, generally one hour for transient inventory responses and one day for delivery or package-operation results. The initializer also accepts streams from `AdditionalStreamConfigurationProvider`. Legacy streams named `TOOL_INSTALLATION`, `CLIENT_UPDATE`, `CLIENT_UNINSTALL`, and `TOOL_UPDATE` are deleted when present. Deletion failures are logged and retried on the next application start.

```mermaid
flowchart LR
    Initializer["NATS Stream Initializer"] --> Required["Required Stream Definitions"]
    Initializer --> Additional["Additional Stream Provider"]
    Required --> StreamService["NATS Stream Management Service"]
    Additional --> StreamService
    StreamService --> Ensure["Create or Update Streams"]
    Initializer --> Removed["Removed Stream Names"]
    Removed --> Delete["Delete If Present"]
```

## Scheduled Operations

Schedulers are activated with `@ConditionalOnProperty` where the operation is optional. Schedules that mutate shared state commonly use `@SchedulerLock`; the lock is backed by Redis through the shared ShedLock configuration or a dedicated package-catalog lock executor.

| Scheduler | Responsibility | Coordination and failure behavior |
|---|---|---|
| `OsUpdateEnrichmentScheduler` | Enrich stale OS-update records and refresh Windows build data. | Conditional; UTC cron; ShedLock; records failed runs in metrics. |
| `PackageCatalogSyncScheduler` | Replace Homebrew and WinGet package snapshots. | Conditional; separate intervals and global Redis locks; retains the previous snapshot on failure. |
| `AgentVersionUpdatePublishFallbackScheduler` | Retry unpublished client and agent updates. | Conditional; ShedLock; caps retries. |
| `ApiKeyStatsSyncScheduler` | Move Redis API-key statistics into MongoDB. | Enabled by default unless disabled; ShedLock; failures retry on the next tick. |
| `DeviceHeartbeatOfflineDetectionScheduler` | Mark stale devices offline. | Conditional; failure is logged for the next tick. |
| `FleetHostDeletionScheduler` | Delete due Fleet MDM hosts. | Conditional; tenant-aware ShedLock; only runs when the Fleet tool exists. |
| `FleetMdmSetupScheduler` | Ensure Fleet MDM setup and API-token state. | Conditional; looks up the `fleetmdm-server` tool and retries on later ticks. |
| `FleetWindowsMdmAddressScheduler` | Synchronize Fleet's Windows MDM address. | Conditional; operates only when the Fleet tool exists. |
| `WindowsDiskEncryptionResyncScheduler` | Reconcile Windows disk-encryption state. | Conditional; tenant-aware ShedLock and retry-on-failure behavior. |

The scheduler layer intentionally keeps orchestration thin. Each scheduler delegates domain work to a management service and catches failures at the job boundary, which prevents one failed maintenance task from stopping unrelated scheduled tasks.

## OS-Update Enrichment

The OS-update enrichment pipeline is enabled only when both `openframe.rmm.os-update.enabled` and `openframe.rmm.os-update.enrichment.enabled` are true. `OsUpdateEnrichmentScheduler` runs two UTC jobs:

- It enriches records older than the configured TTL, in batches, using the configured cron and lock durations.
- It refreshes Windows version/build information at a separate refresh interval while using the same cron family.

`OsUpdateEnricher` defines the enrichment contract. `WindowsOsUpdateEnricher` applies it to Windows updates and combines two vendor sources:

1. MSRC CVRF data supplies KB-to-CVE relationships, severity, CVSS scores, exploited indicators, and Windows fixed-build information.
2. The CISA KEV catalog supplies the set of known-exploited CVE IDs.

Updates are grouped by bulletin month. The month is first extracted from a display name such as `2026-11 Cumulative Update ...`; if unavailable, the published timestamp supplies the month. KB identifiers are normalized by removing a leading `KB` before matching MSRC records. Matched records receive sorted CVE IDs, the most severe available rating, the highest available CVSS score, exploitation state, and an enrichment timestamp.

Source outages are handled conservatively. If CISA is unavailable, an earlier exploitation flag is not cleared. If MSRC is unavailable for a month, those updates remain eligible for a later run. Updates without usable bulletin data are marked as checked when they can be evaluated but do not receive fabricated vulnerability data. `MsrcCvrfBulletin`, `MsrcKbArticle`, and `MsrcWindowsBuild` are the normalized internal models; `MsrcCvrfDocument` and `CisaKevCatalog` model only the external JSON fields required by the enrichment logic.

```mermaid
flowchart TD
    Trigger["Scheduled Enrichment"] --> Candidate["Find Stale OS Updates"]
    Candidate --> Group["Group Windows Updates by Bulletin Month"]
    Group --> Msrc["Read MSRC CVRF Bulletin"]
    Group --> Kev["Read CISA KEV Catalog"]
    Msrc --> Match["Match KBs and Aggregate CVE Metadata"]
    Kev --> Match
    Match --> Preserve["Preserve Prior Exploitation State When KEV Is Unavailable"]
    Preserve --> Store["Store Enrichment Timestamp and Metadata"]
```

## Package Catalog Synchronization

When `openframe.package-search.sync.enabled` is true, `PackageCatalogSyncScheduler` maintains package-search snapshots for Homebrew and WinGet. Each catalog has its own fixed-delay schedule, lock name, and fetch/write path. The writer replaces entries for the relevant package manager only after a successful fetch, so a source failure leaves the previous catalog intact.

`BrewFormulaJson` models formula metadata such as aliases, stable version, homepage, license, and disabled state. `BrewCaskJson` models cask tokens, names, artifacts, versions, and legacy tokens. `WingetEntry` is the normalized internal representation used for identifiers, versions, hash prefixes, product codes, upgrade codes, normalized names and publishers, and package family names.

`PackageCatalogSyncLockConfig` creates a dedicated global Redis lock executor. Unlike tenant-scoped management jobs, catalog synchronization is a shared catalog operation, so its lock prefix is global rather than tenant-scoped.

## Security, Audit, and Data Boundaries

The module relies on shared modules for cross-cutting concerns rather than implementing them locally:

- **Audit:** `ManagementAudit`, `@Audited`, and audit detail metadata record tool credential views, tool registration, and device index synchronization.
- **Persistence:** Mongo document services and repositories provide integrated tools, machines, client configuration, agents, OS updates, and package catalogs.
- **Tenant isolation:** `TenantIdProvider`, tenant-aware Redis keys, and shared repository infrastructure scope mutable state to the active tenant.
- **Distributed coordination:** Redis-backed ShedLock prevents duplicate execution across management instances.
- **Messaging:** NATS publishers and JetStream management services distribute client, agent, delivery, and inventory changes.
- **Change propagation:** Debezium connector management is triggered after integrated-tool saves.
- **Secrets:** BCrypt is configured for password hashing; agent log keys and registration secrets are initialized through dedicated services.

`DefaultAgentRegistrationSecretManagementProcessor` is a fallback extension implementation. It is used only when no application-specific processor is present and logs the creation of the initial secret at debug level without adding another external side effect.

## Operational Considerations

- Ensure Redis is available before enabling scheduled jobs that require ShedLock or package-catalog synchronization.
- Configure tenant context correctly for management requests and tenant-scoped scheduled work.
- Treat `POST /v1/devices/pinot-resync` as an expensive administrative operation because it reads and republishes every machine.
- Monitor initializer logs for missing agent resources, failed secret creation, failed NATS stream deletion, and failed configuration propagation.
- Monitor OS-update enrichment metrics for source failures, no-data matches, and successful enrichments.
- Monitor package synchronization metrics and verify that a failed source does not replace a previously good snapshot.
- Remove callers of the deprecated cluster-registration endpoint before removing the compatibility controller.

## Component Inventory

The principal implementation areas are:

- `com.openframe.management.config`: application scanning, password encoding, scheduling, and lock configuration.
- `com.openframe.management.controller`: management REST endpoints and request models.
- `com.openframe.management.hook`: integrated-tool post-save extension contracts.
- `com.openframe.management.initializer`: startup reconciliation for secrets, agents, client configuration, versions, feature flags, and NATS streams.
- `com.openframe.management.osupdate`: enrichment contracts, scheduling, normalized bulletin models, and Windows enrichment.
- `com.openframe.management.osupdate.parser`: focused MSRC CVRF and CISA KEV input models.
- `com.openframe.management.packagesearch`: Homebrew and WinGet models, synchronization locking, and scheduled catalog replacement.
- `com.openframe.management.scheduler`: recurring operational maintenance and publication fallback.
- `com.openframe.management.service`: management orchestration services, including the currently empty compatibility-oriented `OpenFrameClientVersionUpdateService` process method.
- `com.openframe.management.service.processor`: pluggable processing of agent-registration-secret initialization.

This inventory describes the supplied core components. Additional services referenced by the controllers and schedulers are supplied by the broader OpenFrame library and application composition, rather than reimplemented in the files documented here.
