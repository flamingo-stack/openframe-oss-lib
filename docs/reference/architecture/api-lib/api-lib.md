# Api Lib

## Purpose

The Api Lib module is the shared API-domain library for OpenFrame's tenant-facing application services. It defines the DTOs, input contracts, validation rules, cursor codecs, mappers, service helpers, and extension points consumed by API-facing modules.

The module does not expose HTTP routes by itself. Instead, it provides the application-layer vocabulary and reusable domain behavior that controllers, GraphQL data fetchers, external API adapters, and service-core integrations use to validate requests, query tenant-scoped data, construct responses, and coordinate side effects.

The module is published as the Maven artifact `com.openframe.oss:openframe-api-lib:7.3.41`.

## Architectural Role

Api Lib sits between transport adapters and the data, security, auditing, and Fleet integrations. Its DTO packages describe the public request and response shapes, while its services and utilities enforce cross-cutting rules that should remain consistent regardless of the transport used.

```mermaid
flowchart LR
    Transport["GraphQL and REST adapters"] --> ApiLib["Api Lib"]
    ApiLib --> Dto["DTOs and input contracts"]
    ApiLib --> Services["Domain services and helpers"]
    ApiLib --> Validation["Validation and pagination"]
    Services --> Data["Mongo repositories and data documents"]
    Services --> Security["Tenant and caller authorization"]
    Services --> Audit["Audit services"]
    Services --> Fleet["Fleet MDM SDK"]
    ApiLib --> ApiCore["Api Service Core"]
```

The module is designed around these responsibilities:

- **Contract definition:** DTOs under `com.openframe.api.dto` represent audit, device, knowledge base, MDM, organization, RMM, ticket, time tracking, and tool operations.
- **Boundary validation:** Jakarta Bean Validation annotations constrain identifiers, batch sizes, scheduling intervals, ticket fields, machine IDs, and sensitive input combinations.
- **Pagination:** Relay-style connection arguments and opaque cursor utilities provide stable, implementation-independent pagination.
- **Tenant-aware reads:** Services obtain the active tenant through `TenantIdProvider` and apply caller-customer restrictions where data is keyed indirectly through devices or organizations.
- **Domain orchestration:** Ticket, OS update, Fleet software, logging, agent, tool connection, and knowledge-base helpers coordinate repositories and external services.
- **Extension points:** Ticket listeners, conversation sources, and rating providers allow deployments to add side effects without coupling the core ticket domain to chat or notification implementations.

## Component Groups

### Configuration

`DeviceFilterExecutorConfig` supplies the named `deviceFilterFacetExecutor` bean. It creates a bounded, fixed-size `ThreadPoolTaskExecutor` for blocking Pinot facet calls. The thread count defaults to 6 and the queue capacity defaults to 64, both configurable through `openframe.api.device-filters`. A `CallerRunsPolicy` provides back-pressure by executing work on the request thread when the pool is saturated. Core-thread timeout is enabled so idle pods do not retain unused facet threads.

`FleetVulnerabilityStatusProperties` binds `openframe.fleet.vulnerability.status` properties. It provides a 60-second default TTL and a five-second default request timeout for Fleet vulnerability status operations.

### DTOs and API Contracts

The DTO layer is broad because Api Lib is shared by several API surfaces. The main groups are:

| Package area | Responsibilities |
| --- | --- |
| `dto.audit` | Audit event criteria, filter facets, cursors, and Loki/tool log projections. |
| `dto.command` | Single-device and batch ad-hoc command dispatch inputs, including subject-safe machine IDs and bounded timeouts. |
| `dto.device` | Enrollment state, device facets, tags, package-manager state, device logs, and MDM projections. |
| `dto.knowledgebase` | Article create/update commands, assignment targets, filtering, and opaque item cursors. |
| `dto.mdm` | MDM device events, platform status, and recovery-key responses. |
| `dto.organization` | Organization filter options and keyset cursor helpers. |
| `dto.rmm` | Script, schedule, execution, OS update, software, vulnerability, and dispatch contracts. |
| `dto.shared` | Connection arguments, cursor encoding, deletion input, and common pagination primitives. |
| `dto.ticket` | Ticket creation, updates, lifecycle transitions, status management, statistics, and system-created ticket commands. |
| `dto.timetracking` | Time entry creation, timer start/stop, updates, and aggregate employee statistics. |
| `dto.tool` | Tool filter criteria, filter facets, and tool list projections. |

Most mutable request DTOs use Lombok `@Data`; immutable response or filter objects commonly use `@Value` and builders. This keeps transport binding convenient while making response construction explicit.

### Cursor And Pagination Contracts

`ConnectionArgs` models forward and backward Relay pagination. Both `first` and `last` are constrained to 1 through 100. `CursorCodec` makes internal cursor values opaque by Base64-encoding UTF-8 values and safely returning `null` for absent or invalid input.

Domain-specific cursor helpers add stable sort semantics:

- `AuditEventCursors` encodes `occurredAt` descending with `eventId` as the tie-breaker and rejects cursors with an incompatible sort.
- `KnowledgeBaseCursors` encodes the repository's knowledge-base item cursor before it is exposed through GraphQL edges.
- `OrganizationCursors` delegates to `OrganizationKeysetCursor` and exposes a standard last-activity cursor.
- Device, OS update, ticket, and execution services use the same opaque-cursor principle when returning paged results.

```mermaid
flowchart TD
    Request["Client pagination request"] --> Args["ConnectionArgs validation"]
    Args --> Decode["Decode opaque cursor"]
    Decode --> Repository["Repository keyset query"]
    Repository --> Assemble["Assemble page and page info"]
    Assemble --> Encode["Encode next cursors"]
    Encode --> Response["API response"]
```

### Command And Batch Safety

Command and RMM inputs deliberately constrain fan-out and subject construction:

- `RunCommandInput` and `CancelExecutionInput` require machine IDs matching `^[A-Za-z0-9_-]+$`.
- `BatchRunCommandInput` limits a batch to 100 machines and command timeouts to 600 seconds.
- `BatchRunScriptInput` applies the same 100-machine ceiling and validates script environment variables.
- Software-management inputs also cap machine fan-out at 100 and require package selections.
- Scheduling inputs require repeat intervals of at least 1,800 seconds where applicable. `ScheduleGrid` additionally requires start times and repeat values to align to 30-minute slots.

These constraints protect NATS subject construction, bound repository writes and publishes, and prevent unbounded work from a single API request.

### Audit And Log Contracts

The audit DTOs separate filtering from presentation:

- `AuditEventFilterCriteria` captures time ranges, actor and target dimensions, outcomes, organization and device scope, correlation identifiers, and text search.
- `AuditEventFilters` and `AuditEventFilterOption` expose facet values and counts for filter controls.
- `AuditEventCursors` produces a deterministic cursor for descending event timelines.
- `LogFilterCriteria` and `LogFilters` describe tool-event log filters and selectable organization options.
- `LogEvent` is the list projection, while `LogDetails` adds the full event details payload.

`LokiLogDetailsService` is active only when `openframe.tool-events.store=loki`. It loads a tenant-scoped event from the Loki repository, maps it to `LogDetails`, and applies caller-customer visibility. Events with an organization are checked against the caller's allowed customers; events without one are authorized through device visibility.

### Device, Agent, And Tool Visibility

`InstalledAgentService` and `ToolConnectionService` treat installed agents and tool connections as device-associated records rather than independently customer-owned records. Their collection methods first exclude disconnected records, group results by machine ID, and preserve the input machine order for DataLoader-style fan-out.

When caller-customer restrictions are active, lookups by agent or connection ID and lookups by machine ID are allowed only when the associated machine is visible. `disconnectAll` marks existing records disconnected when a device is deleted without completing its client-side uninstall flow.

```mermaid
flowchart TD
    Lookup["Agent or tool connection lookup"] --> Device["Resolve associated device"]
    Device --> Visible{{"Device visible to caller?"}}
    Visible -->|"No"| Empty["Return empty result"]
    Visible -->|"Yes"| Status["Exclude disconnected records"]
    Status --> Result["Return connection or agent data"]
```

### Knowledge Base Lifecycle

`KnowledgeBasePublishLifecycleListener` is a Mongo lifecycle listener that stamps `publishedAt` the first time a knowledge-base item is saved with `PUBLISHED` status. Once set, the timestamp is retained across later unpublish, republish, archive, and unarchive operations. This gives API consumers a stable first-publication timestamp.

`CreateArticleCommand`, `UpdateArticleCommand`, and `KnowledgeBaseFilterCriteria` cover article content, hierarchy, status, tags, attachments, and assignment targets. The update contract distinguishes an unchanged parent from an explicit move to the root through `moveToRoot`.

### RMM And Fleet Operations

The RMM DTOs and services cover four related operational areas:

1. **Scripts and schedules:** Create, update, filter, and dispatch saved scripts; define environment variables; schedule execution; and inspect execution history.
2. **Software management:** Select packages, create or update software bundles, adopt software, schedule actions, enable automatic updates, and filter software installed across devices.
3. **OS updates:** Read device OS state, pending updates, update history, device/update relationships, install previews, policies, support dates, stability, and device counts.
4. **Vulnerabilities:** Filter vulnerabilities by severity or exploitation state and map Fleet vulnerability data into API response models.

`DeviceOsStateService`, `DeviceOsPendingUpdateService`, `DeviceOsUpdateHistoryService`, `OsUpdateOnDeviceService`, and `OsUpdateService` are conditional on `openframe.rmm.os-update.enabled=true`. They consistently verify device existence, scope repository reads by tenant, and use cursor pagination for potentially large histories and device lists.

OS update behavior includes several important domain rules:

- A device marked not manageable does not show pending updates, although stored pending rows remain available if manageability changes later.
- Non-manageable devices show installed update history but not actionable pending states.
- Windows support dates are resolved lazily from release metadata so a missing reference service does not make the base OS-state read fail.
- Skipping a Windows update also skips other update rows representing the same KB, preventing a policy from installing the same KB through another edition-specific update ID.
- Organization and status facets count values without the currently selected facet, keeping filter dropdowns useful.

Fleet mapping utilities normalize external data:

- `FleetSoftwareOs` maps Fleet sources to Windows or macOS where the source is platform-specific.
- `FleetSoftwareType` classifies sources as applications, browser extensions, packages, or other.
- `FleetSoftwareMapper` selects the most widely installed current version, computes the highest observed version, counts older versions, and rolls up vulnerability counts.
- `FleetVulnerabilityMapper` and `FleetGlobalVulnerabilityMapper` bucket CVSS scores into `NONE`, `LOW`, `MEDIUM`, `HIGH`, or `CRITICAL` and safely parse discovery timestamps.
- `FleetCalls` uses virtual threads rather than the common fork-join pool for parallel Fleet calls, avoiding single-core pod contention.

### Ticket Domain

`TicketService` is the largest domain service in the supplied component set. It is shared by dashboard GraphQL and external REST adapters and provides:

- Ticket queries with filters, search, sorting, customer scope, counted results, and cursor pagination.
- Ticket creation for administrators, agents, dialogs, escalations, and system-generated events.
- Updates to title, description, device, organization, requester, assignee, tags, external references, and assignments.
- Assignment, unassignment, device and organization unlinking, archiving, reordering, and lifecycle integration.
- Validation of linked devices, organizations, assignees, requesters, external-reference uniqueness, and client-owner visibility.
- Audit annotations for ticket creation, updates, assignment, unlinking, and lifecycle actions.

The ticket implementation uses `TicketEventListener` to publish integration side effects such as notifications, chat synchronization, attachment linking, and AI handoff. `TicketConversationSource` supplies conversation messages when a conversational subsystem is present, and `TicketRatingProvider` supplies optional average end-user ratings for ticket statistics.

`TicketDedupKeys` normalizes alert deduplication keys by stripping Java whitespace and treating blank values as absent. `SystemTicketFields` builds the base ticket fields for system-created tickets without requiring a caller principal. `TicketUserNames` centralizes denormalized display-name conventions, falling back to email only where the display-name contract permits it.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Adapter as "Transport Adapter"
    participant Ticket as "TicketService"
    participant Repo as "Ticket Repository"
    participant Listener as "Ticket Event Listener"
    Client->>Adapter: Create or update ticket
    Adapter->>Ticket: Validated command and principal
    Ticket->>Ticket: Check access and linked references
    Ticket->>Repo: Save tenant-scoped ticket
    Repo-->>Ticket: Saved ticket
    Ticket->>Listener: Publish domain side effects
    Ticket-->>Adapter: Ticket response
    Adapter-->>Client: API result
```

### MDM And Device Safety Helpers

`DeviceMdmResponse` represents enrollment, lock, wipe, and disk-encryption state, including request and failure timestamps. `RecoveryKey` deliberately excludes the key from `toString` to reduce accidental secret disclosure in logs.

`LockScreenMessageText` normalizes Windows line endings, limits messages to 240 Unicode code points, permits line feeds, and rejects other control characters and surrogate code points. This prevents malformed or unsafe lock-screen content from reaching device management integrations.

### Validation Utilities

`ContractPeriodValidator` validates that a contract end date is not before its start date and reports the violation on the end-date property. `ValidationPatterns.NOT_BLANK` provides a reusable non-whitespace pattern for partially optional update fields.

`ScriptEnvVarMapper` enforces environment-variable semantics:

- A non-secret variable must provide a value.
- A secret variable may omit its value only when a stored fallback exists.
- Existing secret values are resolved by name during updates.
- `mask` removes secret values from output while preserving names and secret markers.

The mapper's behavior is especially important because the current DTO documentation states that secret values are stored in plaintext until a separate secret-management implementation is available. Callers must therefore rely on masking and redaction at the API, UI, log, and audit boundaries.

## Request And Response Flow

A typical request follows this path:

1. A GraphQL or REST adapter binds incoming data to an Api Lib input DTO.
2. Jakarta Validation checks required fields, identifier patterns, limits, and nested input values.
3. A domain service derives the active tenant and caller visibility scope.
4. The service maps API DTOs to data-layer filters or documents.
5. A repository or external integration performs the read or write.
6. The service maps domain results into response DTOs, including opaque cursors and filter counts.
7. Audit annotations, listeners, or integration hooks publish required side effects.

```mermaid
flowchart TD
    Input["Validated API input"] --> Scope["Resolve tenant and caller scope"]
    Scope --> Domain["Api Lib domain service"]
    Domain --> Query["Repository or external SDK call"]
    Query --> Rules["Apply visibility and domain rules"]
    Rules --> Mapping["Map domain result to DTO"]
    Mapping --> Cursor["Encode cursor or facets"]
    Cursor --> Output["Transport response"]
```

## Configuration Properties

The supplied components define or consume these properties:

| Property | Default | Purpose |
| --- | --- | --- |
| `openframe.api.device-filters.facet-threads` | `6` | Fixed number of blocking device-filter facet workers. |
| `openframe.api.device-filters.facet-queue-capacity` | `64` | Queue capacity for device-filter facet work. |
| `openframe.fleet.vulnerability.status.ttl-seconds` | `60` | Cache lifetime for Fleet vulnerability status data. |
| `openframe.fleet.vulnerability.status.request-timeout-seconds` | `5` | Fleet vulnerability status request timeout. |
| `openframe.tool-events.store` | none | Enables Loki log details when set to `loki`. |
| `openframe.rmm.os-update.enabled` | none | Enables Api Lib OS-update services when set to `true`. |

## Dependency Boundaries

Api Lib relies on neighboring OpenFrame libraries for domain documents, repositories, tenant identity, security access, audit annotations, core exceptions, and external Fleet models. In particular, the supplied components reference the data repositories and documents, `openframe-core`, `openframe-security-core`, `openframe-audit`, and the Fleet MDM SDK. The module also participates in the Maven artifact set published by OpenFrame OSS Library.

The module's most important boundary rule is that transport-specific concerns stay outside the shared domain behavior. Controllers and data fetchers bind requests, while Api Lib owns reusable validation, visibility, mapping, orchestration, and response semantics.

## Operational Considerations

- Keep machine IDs subject-safe because several commands are interpolated into NATS subjects.
- Preserve opaque cursors at API boundaries; clients should not depend on Mongo IDs or composite key formats.
- Treat empty and null filter lists according to each DTO's documented semantics. Many RMM filters interpret both as no constraint, while update inputs use null to mean unchanged and empty lists to mean none.
- Do not expose secret environment-variable values in logs, audit records, or response payloads.
- Apply customer restrictions before returning device-associated agents, tool connections, logs, or RMM data.
- Keep blocking Pinot and Fleet calls off shared common pools by using the provided executors or virtual-thread helpers.
- When changing a public DTO, validation limit, cursor format, or service method, review downstream consumers because this artifact is consumed by OpenFrame tenant and frontend repositories.

## Summary

Api Lib is the reusable application-domain foundation for OpenFrame APIs. It combines strongly validated contracts with tenant-aware services, cursor-based pagination, RMM and Fleet orchestration, ticket workflows, MDM safety checks, and explicit integration extension points. Its central design goal is consistency: every API surface should apply the same authorization, validation, mapping, and lifecycle rules before data reaches clients or external agents.
