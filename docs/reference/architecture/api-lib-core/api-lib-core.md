# Api Lib Core

Api Lib Core is the reusable API-domain library for OpenFrame's Java services. It defines the contracts, DTOs, validation rules, mappers, utility functions, and domain services shared by the dashboard GraphQL API and external REST integrations. The module does not own transport controllers; those are assembled by Api Service Core. Instead, it gives those entry points a consistent model for devices, RMM operations, OS updates, software, vulnerabilities, tickets, knowledge-base content, logs, tools, and time tracking.

The published Maven artifact is `com.openframe.oss:openframe-api-lib:7.3.41`. It is consumed by OpenFrame services, including the tenant application, which pins the library family at version `7.0.11` in the repository ecosystem graph. The library also uses data-layer documents and repositories, security principals, audit support, core exceptions and utilities, and Fleet MDM SDK models.

## Responsibilities

Api Lib Core concentrates on application-domain behavior that must remain consistent across API surfaces:

- Defines request, response, filter, command, and pagination DTOs under `com.openframe.api.dto`.
- Applies Bean Validation constraints at API boundaries, including identifier safety, batch limits, date ranges, and schedule grid rules.
- Converts API inputs into data-layer entities and query filters, while preserving tenant and authorization semantics.
- Provides services for tickets, installed agents, tool connections, OS updates, logs, and knowledge-base publication lifecycle behavior.
- Maps Fleet MDM software and vulnerability data into API responses.
- Exposes extension points such as `TicketEventListener` and `TicketRatingProvider` so deployments can add side effects without changing the ticket core.

## Architecture Overview

Api Lib Core sits between transport-facing components and the shared data, security, messaging, and external-integration modules.

```mermaid
flowchart LR
    Transport["GraphQL and REST adapters"] --> ApiLib["Api Lib Core"]
    ApiLib --> Dtos["API DTOs and validation"]
    ApiLib --> Domain["Domain services and mappers"]
    Domain --> Data["Mongo documents and repositories"]
    Domain --> Security["Auth principals and tenant context"]
    Domain --> External["Fleet MDM SDK and external data"]
    Domain --> Events["Audit and ticket event extension points"]
    Data --> Storage["MongoDB, Loki, and supporting stores"]
```

Api Service Core supplies controllers, GraphQL data fetchers, configuration, and application wiring. Api Lib Core supplies the behavior those adapters invoke. The separation keeps transport concerns out of reusable domain services and allows the same ticket and RMM rules to serve multiple interfaces.

## Module Areas

### API Contracts and DTOs

The DTO packages model the public and internal application contract:

- `audit` models log events, detail records, filter criteria, and organization filter choices.
- `command` models single-machine, batch, and cancellation requests for ad-hoc commands.
- `device` models enrollment state, device facets, tags, logs, and package-manager status.
- `knowledgebase` models article creation, updates, filtering, and opaque cursors.
- `organization` models organization filters and keyset cursors.
- `rmm` models script execution, schedules, software management, OS updates, and vulnerabilities.
- `shared` provides Relay-style pagination arguments, cursor encoding, and deletion input.
- `ticket` models creation, updates, filtering, lifecycle transitions, statistics, and status management.
- `timetracking` models timer start/stop commands and employee aggregates.
- `tool` models integrated-tool filtering and lists.

Most mutable request DTOs use Lombok `@Data` with builders where convenient. Immutable response values use Lombok `@Value` or builder-backed response classes. This makes the same objects suitable for GraphQL argument binding, REST request binding, service mapping, and response serialization.

### Device, Audit, and Log Contracts

Device filter responses expose facet options as `value`, `label`, and `count`. `DeviceFilters` groups status, connectivity, operating-system, organization, tag, directory, user-link, MDM, and disk-encryption facets, together with the filtered count. Empty MDM and disk-encryption facets default to empty lists rather than null.

`LogEvent` is the summary representation used in lists. `LogDetails` extends that representation with the event message and details. `LogFilterCriteria` supports both day-oriented and timestamp-oriented ranges, plus event type, tool type, severity, organization, and device constraints. `DeviceLogEntry` distinguishes ingestion time from the agent-reported timestamp and carries a cursor for ordered retrieval.

When `openframe.tool-events.store` is `loki`, `LokiLogDetailsService` resolves the tenant from `TenantIdProvider`, queries `LokiLogEventRepository`, and maps the result through `LogDetailsMapper`. The service is conditionally registered, so another storage implementation can be used without changing callers.

### Command Dispatch and RMM Scripts

Command inputs enforce safe NATS subject construction and bounded fan-out:

- Machine identifiers must match `^[A-Za-z0-9_-]+$`.
- Batch command and batch script inputs allow at most 100 machines.
- Command timeouts must be positive and no greater than 600 seconds.
- Shell and privilege level are required.

Script inputs distinguish saved-script execution from ad-hoc command execution. `CreateScriptInput` and `UpdateScriptInput` define script metadata, shell, privilege, body, platform support, default arguments, timeout, environment variables, and tags. `RunScriptInput` dispatches a saved script, while `BatchRunScriptInput` adds bounded multi-machine execution and optional in-process body testing.

`ScriptEnvVarMapper` protects secret values at the API boundary. Non-secret variables must carry a value. A secret variable may omit its value only when a matching stored value exists in a fallback source; otherwise the mapper rejects the request. The `mask` operation removes secret values from responses while retaining names and the secret marker. Until a separate secret-management implementation is available, the source code explicitly documents that storage is plaintext and that UI, logs, and audit paths must redact values.

Execution history filters exclude system bootstrap executions and test runs by default. `ScriptExecutionHistoryFilter` maps API filters to the data-layer query filter while preserving optional status, initiator, machine, and dispatch-time constraints.

### Scheduling

Script and software schedules use a shared half-hour grid. `ScheduleGrid` requires `startAt` to fall on `xx:00` or `xx:30` and requires repeat intervals to be positive multiples of 1,800 seconds. The DTO layer also enforces a minimum repeat of 1,800 seconds for script schedules.

Schedule inputs support:

- Supported operating systems and target organizations or device types.
- Saved scripts with per-script arguments and environment variables.
- Online and offline behavior, reconnect windows, time references, and start times.
- Device-selection modes on updates.
- Status, platform, author, and date-range filters for schedule lists and schedule runs.

### Software and Vulnerability Contracts

Software DTOs cover discovery, adoption, installation, updates, bundles, schedules, auto-update policies, device-level status, and vulnerability filtering. Multi-machine management is bounded at 100 machines, while a submitted software bundle is bounded at 50 packages.

`PackageUpdateSettingsMapper` applies action-specific rules. Update settings and auto-update settings are valid only for `UPDATE`; providing them for `INSTALL` or `ADOPT` raises a bad-request error. Missing update settings receive a seven-day deadline, a five-minute countdown, and wait mode. Forced updates omit a deadline because the deadline does not apply.

`SoftwareActionKindMapper` maps the action enum directly to its corresponding action kind. `SoftwareFilterOptions` builds facet counts, creates human-readable enum labels, resolves organization names, and sorts organization options case-insensitively. `FleetSoftwareMapper` maps Fleet titles and versions into API software responses, selecting the most widely installed current version and comparing versions with the shared `SoftwareVersions` utility.

`FleetSoftwareOs` maps Fleet sources to Windows or macOS where the source is unambiguous. `FleetSoftwareType` classifies Fleet sources as applications, browser extensions, packages, or other. `FleetVulnerabilityMapper` and `FleetGlobalVulnerabilityMapper` bucket CVSS scores consistently:

| CVSS range | API severity |
| --- | --- |
| 9.0 and above | `CRITICAL` |
| 7.0 to below 9.0 | `HIGH` |
| 4.0 to below 7.0 | `MEDIUM` |
| Above 0 to below 4.0 | `LOW` |
| 0 or missing | `NONE` or null when unavailable |

### OS Update Services

OS update services are enabled only when `openframe.rmm.os-update.enabled=true`. Explicit bean names distinguish the API services from similarly named services in Client Core.

`DeviceOsStateService` verifies device existence, retrieves tenant-scoped OS state, identifies devices that are not manageable, and returns null when a device has never reported an OS state.

`DeviceOsPendingUpdateService` lists pending updates for manageable devices, joins pending records with update metadata, counts pending devices by update identifier, and emits cursor-encoded device pages. It intentionally hides updates for devices that cannot currently be managed while retaining their stored records for future manageability.

`DeviceOsUpdateHistoryService` provides cursor-paginated installation history, counts devices with successful installations, and lists the latest installed update per device. `OsUpdateService` composes these services to scope updates to organizations or devices, validate sortable fields, build filter facets, and calculate pending, installed, and failed device counts. All repository calls include the tenant obtained from `TenantIdProvider`.

The OS update response model separates current device state, pending update metadata, historical installation results, policy configuration, and OS version support information. `WindowsRelease` is a small immutable value object for release cycle, build, label, and support-end date data.

### Ticket Domain

The ticket domain is shared by dashboard GraphQL and external REST APIs. `TicketService` handles:

- Cursor and position-based ticket queries with filtering, searching, sorting, and filtered counts.
- Principal-aware visibility, including client-owner scoping for agent principals.
- Ticket creation from forms, dialogs, escalations, and system commands.
- Device, organization, assignee, tag, and cross-entity assignment handling.
- Ticket updates, assignment and unassignment, device and organization unlinking, reordering, and resolved-ticket archival.
- Lifecycle-aware initial status and transition behavior.
- Audit recording and notification or integration callbacks through listeners.

Client-created tickets derive device and organization ownership from the authenticated agent principal. Administrative creation validates referenced devices, organizations, and assignees and rejects a device that belongs to a different selected organization. Tickets are ranked at the top of their status column when created or moved for escalation.

`TicketEventListener` is the side-effect boundary. Registered listeners can react to creation, system creation, updates, assignment, bulk archival, and lifecycle transitions. `TicketRatingProvider` supplies an optional average end-user rating; without a provider, ticket statistics report no rating. `TicketActivityService` updates activity and awaiting-client timestamps while converting repository failures into logged, non-fatal results.

`SystemTicketFields` builds the caller-supplied fields for tickets created without a caller principal. `TicketUserNames` provides consistent denormalized display-name conventions, using email only for the general display-name fallback. `AuthPrincipalUtils` centralizes ADMIN-only checks and actor identification for admin and agent principals.

### Knowledge Base

Knowledge-base commands support article hierarchy, content, summaries, status, tags, target assignments, and temporary attachments. `KnowledgeBaseFilterCriteria` supports parent, item type, status, tags, assignment target, and scope.

`KnowledgeBaseCursors` encodes the same cursor payload used by the data-layer item cursor and GraphQL edges, ensuring that an edge cursor and the connection end cursor for an item match. `KnowledgeBasePublishLifecycleListener` runs before Mongo conversion and stamps `publishedAt` only on the first save in the published state. Unpublishing and republishing do not overwrite the original publication instant.

### Pagination and Cursor Safety

`ConnectionArgs` supports forward pagination with `first` and `after`, or backward pagination with `last` and `before`. Page sizes are constrained to 1 through 100. `CursorCodec` makes internal cursor values opaque by Base64-encoding UTF-8 strings and safely returns null for empty, malformed, or invalid input.

The module uses several cursor layers:

1. API clients receive opaque cursors.
2. API services decode or create opaque cursors around repository-specific raw values.
3. Repositories retain ownership of Mongo identifiers, timestamps, composite keys, and sort direction.
4. Page assemblers use an extra fetched row to determine whether another page exists.

Organization cursors use an organization keyset cursor and default to the updated-at field. Knowledge-base and OS update services similarly preserve repository cursor semantics while hiding implementation details from clients.

### Configuration and Concurrency

`DeviceFilterExecutorConfig` creates the named `deviceFilterFacetExecutor` for blocking Pinot facet calls. The pool has configurable thread and queue limits, defaults to six threads and a queue of 64, uses `CallerRunsPolicy` under saturation, and allows idle core threads to time out after 60 seconds. This avoids blocking the common ForkJoinPool and avoids creating an unbounded thread per facet request.

`FleetVulnerabilityStatusProperties` exposes a 60-second cache TTL and five-second request timeout under `openframe.fleet.vulnerability.status`. `FleetCalls.inParallel` uses one virtual thread per call rather than `parallelStream`, which avoids common-pool starvation on small tenant pods while preserving input order in the returned list.

## Representative Data Flows

### Device Filter Facets

```mermaid
sequenceDiagram
    participant Client as "API client"
    participant Adapter as "API adapter"
    participant Service as "Api Lib Core service"
    participant Executor as "Device facet executor"
    participant Pinot as "Pinot repository"

    Client->>Adapter: Request device filters
    Adapter->>Service: Build filter criteria
    Service->>Executor: Fan out blocking facet queries
    Executor->>Pinot: Query facet and count
    Pinot-->>Executor: Facet results
    Executor-->>Service: Aggregate options and counts
    Service-->>Adapter: DeviceFilters
    Adapter-->>Client: Filter response
```

### OS Update Visibility

```mermaid
flowchart TD
    Request["OS update request"] --> Tenant["Resolve tenant"]
    Tenant --> Scope["Resolve organization or device scope"]
    Scope --> State["Read device manageability"]
    State --> Pending["Read pending updates"]
    State --> History["Read successful install history"]
    Pending --> Counts["Combine pending and failed counts"]
    History --> Counts
    Counts --> Page["Map responses and encode cursors"]
    Page --> Result["Return scoped page"]
```

### Ticket Creation

```mermaid
flowchart TD
    Input["Create ticket input"] --> Principal["Inspect authenticated principal"]
    Principal --> Agent{{"Agent principal?"}}
    Agent -->|"yes"| Device["Load principal device and organization"]
    Agent -->|"no"| Admin["Validate admin references"]
    Device --> Status["Apply initial lifecycle status"]
    Admin --> Status
    Status --> Rank["Compute top status-column rank"]
    Rank --> Save["Save ticket"]
    Save --> Assign["Create tags and assignments"]
    Save --> Notify["Invoke TicketEventListener extension points"]
```

## Validation and Error Semantics

Validation is intentionally split between declarative DTO constraints and service-level domain checks:

- Jakarta Validation handles required fields, maximum sizes, positive values, patterns, and nested validation.
- `ScheduleGrid`, `ScriptEnvVarMapper`, and software settings mappers enforce cross-field rules.
- Ticket services validate principal scope and referenced device, organization, and user state.
- `ContractPeriodValidator` rejects an end date before a start date and attaches the violation to the end-date field.
- Invalid sort fields generally fall back to repository defaults for tickets and OS updates; vulnerability sorting rejects unknown fields with a bad-request error.
- Repository failures in ticket activity stamping are logged and converted to empty results so auxiliary activity updates do not fail the primary operation.

## Integration Boundaries

Api Lib Core depends on the following neighboring library responsibilities:

- **Core Foundation**: exceptions, software-version comparison, shared utilities, and common domain values.
- **Data Mongo Common, Reactive, and Sync**: documents, repositories, tenant isolation, and persistence queries.
- **Security Core and OAuth**: authenticated principals, actor types, and authorization context.
- **Audit**: audited method execution and audit recording for ticket operations.
- **Data Loki and Data Pinot**: log detail retrieval and blocking facet/query access.
- **SDK Fleet MDM**: software, vulnerability, and host models returned by Fleet.
- **Data NATS and event modules**: downstream command, delivery, and event-processing behavior invoked by API-service integrations.
- **Api Service Core**: controllers, data fetchers, application configuration, and transport-specific wiring that expose this library's contracts.

These relationships are integration boundaries rather than links to undocumented files. The API library owns the reusable domain behavior; transport modules decide how requests are exposed and neighboring data modules decide how persistence or external calls are implemented.

## Operational Considerations

- Preserve tenant scoping on every repository operation. The OS update and Loki services explicitly obtain tenant identity through `TenantIdProvider`; equivalent services should follow the same rule.
- Keep batch limits and subject-safe identifier patterns when adding new machine fan-out operations.
- Do not expose secret environment-variable values through response DTOs, logs, or audit details.
- Use opaque cursors at API boundaries and repository-specific cursors internally.
- Keep blocking Pinot and Fleet calls off shared common pools by using the provided executor or `FleetCalls` pattern.
- Preserve explicitly named API OS-update beans because Client Core provides similarly named services.
- Add ticket side effects through `TicketEventListener` rather than coupling the ticket domain to chat, notifications, or attachment subsystems.

## Source Files

The implementation is in the `openframe-api-lib` Maven module. The following representative source files are documented by this page:

- [DeviceFilterExecutorConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-lib/src/main/java/com/openframe/api/config/DeviceFilterExecutorConfig.java)
- [ScriptEnvVarMapper.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-lib/src/main/java/com/openframe/api/mapper/ScriptEnvVarMapper.java)
- [TicketService.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-lib/src/main/java/com/openframe/api/service/ticket/TicketService.java)
- [OsUpdateService.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-lib/src/main/java/com/openframe/api/service/rmm/osupdate/OsUpdateService.java)
- [FleetSoftwareMapper.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-lib/src/main/java/com/openframe/api/util/FleetSoftwareMapper.java)

The module tree contains additional DTOs, services, mappers, repositories, and extension interfaces beyond the representative core components described above.
