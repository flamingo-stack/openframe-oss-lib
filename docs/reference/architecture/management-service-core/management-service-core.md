# Management Service Core

## Purpose

The Management Service Core module is the startup, administration, synchronization, and maintenance layer for an OpenFrame tenant-management deployment. It is published as `com.openframe.oss:openframe-management-service-core:7.3.41` and is consumed by the OpenFrame OSS Tenant application.

The module does not own the primary device, tool, configuration, or update repositories. Instead, it coordinates services supplied by the data, audit, NATS, Redis, Debezium, and client-configuration libraries. Its responsibilities are to:

- bootstrap management data and messaging infrastructure when the application starts;
- expose administrative REST endpoints for integrated tools, device-index repair, and backward compatibility;
- schedule tenant-aware synchronization and maintenance jobs;
- keep agent and client versions, feature flags, and publish state aligned with deployment configuration;
- enrich Windows operating-system update records from vendor and government security feeds;
- synchronize Homebrew and WinGet package catalogues;
- provide extension points for post-save tool processing.

## Architectural Position

Management Service Core sits above shared persistence and messaging services. Controllers and scheduled jobs delegate domain work to services from the surrounding OpenFrame libraries, while Redis and NATS provide coordination and delivery infrastructure.

```mermaid
flowchart LR
    App["Management Application"] --> Config["Management Configuration"]
    App --> Startup["Startup Initializers"]
    App --> Jobs["Scheduled Maintenance"]
    App --> Rest["Administrative REST API"]
    Startup --> Mongo["Mongo Services"]
    Startup --> Nats["NATS and JetStream"]
    Startup --> Client["Client and Agent Configuration"]
    Jobs --> Redis["Redis and ShedLock"]
    Jobs --> External["MSRC, CISA, Brew, WinGet"]
    Rest --> Tools["Integrated Tool Services"]
    Rest --> Devices["Device and Pinot Services"]
    Tools --> Debezium["Debezium Connectors"]
    Tools --> Audit["Audit Recording"]
```

### Runtime Boundaries

| Boundary | Management Service Core Responsibility | Collaborating Capability |
| --- | --- | --- |
| Application startup | Run ordered initialization tasks and tolerate retryable setup failures where appropriate | Spring Boot `ApplicationRunner` |
| Tenant administration | Read and save integrated-tool configuration using the current tenant context | Integrated-tool and tenant services |
| Device indexing | Replay all machines into the Pinot-facing machine-tag event path | Machine repository and machine-tag event service |
| Messaging | Create, update, and remove tenant NATS streams | NATS stream management service and JetStream |
| Scheduling | Prevent duplicate work across management instances | Redis-backed ShedLock |
| Agent delivery | Initialize versions and retry unpublished client or tool-agent updates | NATS publishers and publish-state documents |
| Security data | Enrich Windows update records with CVEs, severity, and exploitation status | MSRC CVRF and CISA KEV clients |
| Package discovery | Replace Homebrew and WinGet catalogue snapshots | Package catalogue fetchers and writer |

## Configuration And Scheduling

`ManagementConfiguration` enables component scanning for `com.openframe` and registers a BCrypt `PasswordEncoder`. `ShedLockConfig` enables Spring scheduling and scheduler locks with a default maximum lock duration of ten minutes. Its Redis key prefix is tenant-scoped, so scheduled work belonging to different tenants does not collide.

Package-catalogue synchronization uses a separate global Redis lock because the catalogue is shared rather than tenant-specific. OS-update enrichment, agent publishing, API-key statistics, and other scheduled jobs use explicit lock names and configurable lock durations.

```mermaid
flowchart TD
    Trigger["Scheduled Trigger"] --> Enabled{{"Feature Enabled?"}}
    Enabled -->|"No"| Skip["No Scheduled Bean"]
    Enabled -->|"Yes"| Lock["Acquire Redis ShedLock"]
    Lock --> Acquired{{"Lock Acquired?"}}
    Acquired -->|"No"| Wait["Another Instance Runs"]
    Acquired -->|"Yes"| Work["Execute Service Operation"]
    Work --> Success["Record Success"]
    Work --> Failure["Log Failure and Retry Later"]
```

Most jobs are guarded by `@ConditionalOnProperty`. This keeps optional capabilities disabled unless their deployment configuration explicitly enables them. A job generally catches operational failures, logs the failure, and allows the next scheduled execution to retry instead of stopping the management application.

## Startup Initialization

Spring Boot runners establish the baseline configuration needed by the rest of the platform. Explicit order values are used where one initializer depends on documents created by another.

| Runner | Order | Startup Responsibility |
| --- | ---: | --- |
| `AgentLogKeyInitializer` | Default | Creates the agent log key if it is missing. A failure is logged and retried at a later startup. |
| `AgentRegistrationSecretInitializer` | Default | Creates the initial agent-registration secret through `AgentRegistrationSecretManagementService`. |
| `IntegratedToolAgentInitializer` | 20 | Loads classpath agent JSON files, applies configured versions, minimum operating-system versions, and extra run arguments, then updates stored agent configurations. |
| `OpenFrameClientConfigurationInitializer` | 30 | Loads `agent-configurations/client-configuration.json` and updates the OpenFrame client configuration document. |
| `OpenFrameClientVersionInitializer` | 40 | Applies the configured OpenFrame client release and propagates it to release-managed tool agents. |
| `OpenFrameClientFeatureFlagsInitializer` | 50 | Applies configured client feature flags after the client configuration document exists. |
| `NatsStreamConfigurationInitializer` | Default | Saves required JetStream stream definitions, applies additional definitions, and removes obsolete streams. |

The agent initializer treats a missing configured resource as skippable, while an empty agent-configuration list is a startup configuration error. The NATS initializer similarly treats failed deletion of an obsolete stream as retryable and does not prevent management startup.

### Version Propagation

Agent versions are resolved by agent identifier. MeshCentral receives the configured mesh version. Fleet MDM receives the configured Fleet version, and its nested `osqueryd` asset receives the configured osquery version. Agents without an override retain the version declared in their JSON configuration.

The OpenFrame client version initializer runs after the tool-agent and client-configuration initializers. Its delegated processing updates the client configuration and marks release-managed tool agents for republishing. The fallback scheduler later retries unpublished entities, subject to the configured maximum attempt count.

```mermaid
sequenceDiagram
    participant Boot as "Application Startup"
    participant Agent as "Tool Agent Initializer"
    participant ClientConfig as "Client Configuration Initializer"
    participant Version as "Client Version Initializer"
    participant Flags as "Feature Flag Initializer"
    participant Publish as "Publish Fallback"

    Boot->>Agent: Load agent resources
    Agent->>Agent: Apply configured agent versions and launch settings
    Boot->>ClientConfig: Load client-configuration.json
    ClientConfig->>ClientConfig: Persist client configuration
    Boot->>Version: Process configured client version
    Version->>Version: Mark release-managed entities for publication
    Boot->>Flags: Process configured feature flags
    Flags->>Flags: Persist flags on client configuration
    Publish->>Publish: Retry entities with unpublished state
```

## Administrative REST API

### Integrated Tool Endpoints

`IntegratedToolController` exposes `/v1/tools` for tenant-scoped integrated-tool administration:

- `GET /v1/tools` returns all tools and records credential-safe audit views.
- `GET /v1/tools/{id}` returns one tool when present, or an error payload when absent.
- `POST /v1/tools/{key}` creates or updates the tool identified by its tenant-scoped key.

The path variable is the logical tool key, such as `meshcentral-server`, not the Mongo document identifier. On update, the controller reuses the existing document identifier. On create, it clears the identifier so the persistence layer can generate a new one. It sets the tenant identifier from `TenantIdProvider` and forces the tool enabled.

When an update omits an existing API key, the stored key is retained. This protects credentials from being erased by synchronization payloads that contain configuration but not secrets. Unchanged tool configurations are not rewritten.

After a successful save, the controller:

1. creates or updates the tool's Debezium connectors;
2. invokes every `IntegratedToolPostSaveHook`;
3. isolates hook failures so a failed side effect does not turn a successful tool save into an error;
4. returns the saved tool.

Unexpected failures return HTTP 500 with an error status and message. `IntegratedToolPostSaveHook` is the lightweight extension point for service-specific post-save effects without Spring event infrastructure.

### Device Pinot Resynchronization

`DevicePinotResyncController` exposes `POST /v1/devices/pinot-resync`. It loads every machine from `MachineRepository`, passes the collection to `MachineTagEventService.processMachineSaveAll`, and returns a completion status with the number of machines processed. The operation is audited as `PLATFORM_DEVICE_INDEX_SYNC` only when at least one device is resynchronized.

This endpoint is a repair or rebuild operation rather than an incremental update path. It can therefore generate work proportional to the full machine population.

### Deprecated Release Endpoint

`ReleaseVersionController` retains `POST /v1/cluster-registrations` as a temporary no-op for an existing cluster-registration job. The client version is now initialized at startup instead. The endpoint is marked for removal, along with its caller, by 2026-07-11.

## NATS Stream Management

`NatsStreamConfigurationInitializer` declares file-backed, limits-retention JetStream streams for machine and delivery events. The configured subjects cover tool connections, installed agents, hostnames, time zones, operating-system information, execution acknowledgements, delivery results, package-manager information, operating-system updates, package updates, and package adoption status.

Short-lived streams use maximum ages to limit stale telemetry. In particular, time-zone, operating-system, package-manager, and operating-system-update streams use one-hour retention; delivery and package-status streams use one-day retention. Additional stream definitions can be supplied by `AdditionalStreamConfigurationProvider`.

The initializer also removes legacy streams named `TOOL_INSTALLATION`, `CLIENT_UPDATE`, `CLIENT_UNINSTALL`, and `TOOL_UPDATE`. Stream saves and deletes are delegated to `NatsStreamManagementService`, keeping JetStream administration outside the initializer.

```mermaid
flowchart TD
    Start["Management Startup"] --> Definitions["Built-in Stream Definitions"]
    Definitions --> Additional["Additional Stream Provider"]
    Additional --> Save["Save or Update Streams"]
    Save --> Cleanup["Delete Obsolete Streams"]
    Cleanup --> Ready["NATS Event Topology Ready"]
```

## Scheduled Maintenance

### Agent And Client Publication

`AgentVersionUpdatePublishFallbackScheduler` periodically checks the OpenFrame client configuration and all enabled integrated tool agents. It publishes only entities whose `PublishState` is absent or not yet published and whose attempt count is below the configured maximum. Client and tool-agent failures are isolated so one entity cannot prevent other entities from being retried.

### Device And Fleet MDM Maintenance

- `DeviceHeartbeatOfflineDetectionScheduler` periodically marks devices with stale heartbeats as offline when enabled.
- `FleetMdmSetupScheduler` finds the tenant's `fleetmdm-server` tool and retries API-token setup when needed.
- `FleetWindowsMdmAddressScheduler` finds the same tool and synchronizes its Windows MDM address when needed.

These jobs use fixed delays and catch failures so a temporary Fleet MDM or device-state outage is retried on a later tick.

### API-Key Statistics

`ApiKeyStatsSyncScheduler` is enabled by default unless explicitly disabled. It periodically moves API-key statistics from Redis to MongoDB under a distributed lock. This prevents multiple management instances from simultaneously performing the same synchronization.

### Package Catalogue Synchronization

`PackageCatalogSyncScheduler` independently synchronizes Homebrew and WinGet catalogues. Each job fetches a complete external catalogue and replaces only the entries for its package manager. If fetching or writing fails, the previous snapshot is retained.

The package models capture the external formats needed to normalize catalogue data:

- `BrewFormulaJson` represents formula names, descriptions, homepage, license, aliases, stable version, and disabled state.
- `BrewCaskJson` represents cask tokens, names, descriptions, homepage, version, legacy tokens, disabled state, and artifacts.
- `WingetEntry` represents package identity, display and normalized names, publisher data, latest versions, product codes, upgrade codes, package family names, and a normalized lower-case hash prefix for CDN access.

The package synchronizer is guarded by `openframe.package-search.sync.enabled` and uses a global Redis lock. Its two fixed-delay schedules use independently configured Homebrew and WinGet intervals.

## Operating-System Update Enrichment

The OS-update subsystem enriches Windows `OsUpdate` records using the MSRC bulletin for the update month and the CISA Known Exploited Vulnerabilities catalogue. It is enabled only when both `openframe.rmm.os-update.enabled` and `openframe.rmm.os-update.enrichment.enabled` are true.

`OsUpdateEnricher` defines the enrichment contract: an enricher declares whether it applies to an update and enriches a batch with a supplied timestamp. `WindowsOsUpdateEnricher` applies only to Windows updates and:

1. obtains CISA exploited CVE identifiers;
2. derives a bulletin month from a leading `YYYY-MM` display-name prefix or the publication timestamp;
3. loads MSRC KB articles for each month represented in the batch;
4. normalizes KB identifiers by removing a case-insensitive `KB` prefix;
5. combines CVE identifiers from matching KB articles;
6. selects the most severe available rating;
7. marks the update exploited when MSRC or CISA identifies exploitation;
8. records `enrichedAt` for updates that could be checked.

If a source is unavailable, the existing data is preserved where possible and the update remains eligible for a later TTL-based attempt. A missing MSRC match is recorded as no data rather than treated as a successful vulnerability match.

`MsrcCvrfBulletin`, `MsrcKbArticle`, and `MsrcWindowsBuild` are internal normalized forms. The parser models read only the relevant portions of MSRC CVRF documents and the CISA catalogue, ignoring unknown fields so upstream schema expansion does not break deserialization.

The scheduler runs enrichment and Windows-build refresh on a configurable UTC cron. Defaults are a 24-hour enrichment TTL, a batch size of 500, and a six-hour build refresh interval. Both operations use ShedLock and record failed-run metrics.

```mermaid
flowchart LR
    Updates["Windows OS Updates"] --> Group["Group by Bulletin Month"]
    Group --> Msrc["MSRC CVRF Bulletin"]
    Updates --> Kev["CISA KEV Catalogue"]
    Msrc --> Match["Match KB Articles"]
    Kev --> Match
    Match --> Fields["CVEs, Severity, Exploited"]
    Fields --> Stored["Persist Enriched Update"]
    Missing["Unavailable Source"] --> Retry["Leave Eligible for Later TTL Run"]
```

## Extension Points And Transitional Components

`OpenFrameClientVersionUpdateService` is a Spring component with a `process` method that currently contains no implementation. The active startup path uses `ClientVersionService` through `OpenFrameClientVersionInitializer`; callers should not assume that `OpenFrameClientVersionUpdateService` performs version propagation until its implementation is introduced.

`DefaultAgentRegistrationSecretManagementProcessor` is the fallback implementation of `AgentRegistrationSecretManagementProcessor`. It is selected only when no specialized processor is present and logs the identifier of a newly created initial secret at debug level. Deployments can provide a more specific processor without modifying this module.

## Reliability And Failure Semantics

The module favors bounded retries and partial progress:

- startup initializers log recoverable failures rather than preventing management startup when the operation can be retried later;
- scheduled jobs catch operational exceptions and retry on their next execution;
- distributed locks prevent duplicate work across instances;
- tool post-save hooks are isolated from the primary save transaction path;
- package catalogue failures retain the previous complete snapshot;
- OS-update source failures preserve known values and defer incomplete enrichment;
- publication retries stop after the configured attempt limit;
- obsolete NATS stream deletion is retried on the next startup.

These policies make the module suitable for multi-instance deployments, but they also mean that successful application startup does not prove that every external integration has completed. Operators should inspect the structured logs and metrics emitted by the individual services and schedulers.

## Security And Tenant Isolation

The BCrypt encoder provides the module's password-hashing bean. Tool operations obtain the tenant from `TenantIdProvider`, set tenant ownership explicitly, and preserve credentials during non-secret synchronization. Device resynchronization and tool reads are integrated with the audit subsystem, including credential-aware audit views that avoid treating raw credentials as ordinary response data.

ShedLock keys for tenant work are built with `OpenframeRedisKeyBuilder.tenantKey("job-lock")`. Package catalogue synchronization intentionally uses a global key because its data is shared. This distinction is important: changing a tenant-scoped job to a global lock could serialize unrelated tenants, while changing a global catalogue lock to a tenant lock could allow duplicate shared writes.

## Published Artifact And Integration Notes

The module is one artifact in the OpenFrame OSS Library release `7.3.41`. It is consumed by OpenFrame OSS Tenant, where its Spring components become active when the application includes the artifact and enables the corresponding configuration properties. The module relies on shared capabilities from the library's data Mongo, data Redis, data NATS, audit, Debezium, client, event, and security areas rather than duplicating those implementations.

When changing a public controller route, initializer contract, hook interface, scheduled property, or published model, treat the change as a cross-module and cross-repository compatibility change. In particular, preserve the logical integrated-tool key semantics and the startup ordering assumptions unless all callers and deployment configuration are updated together.
