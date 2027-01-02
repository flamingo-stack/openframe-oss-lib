# Data Pinot

The Data Pinot module provides the OpenFrame data-access layer for Apache Pinot. It creates broker and optional controller connections, applies broker authentication when configured, warms the broker connection when requested, and exposes repository implementations for analytics-oriented device, log, and audit-event queries.

The module is published as the Maven artifact `com.openframe.oss:openframe-data-pinot:7.3.41`. It is a library module rather than a standalone service: applications supply Pinot endpoints and table names through Spring Boot configuration, then consume the repository interfaces and projections supplied by the broader OpenFrame data layer.

## Responsibilities

The Data Pinot module is responsible for:

- Binding `pinot.*` settings into strongly typed configuration properties.
- Creating a shared Apache Pinot broker connection for query workloads.
- Optionally creating a Pinot controller connection for applications that manage Pinot metadata or tables.
- Attaching Google Cloud ID-token authentication to broker requests when an audience is configured.
- Optionally issuing a non-blocking broker warm-up query after application startup.
- Executing and mapping Pinot result sets consistently through `AbstractPinotRepository`.
- Providing tenant-scoped device facets and counts.
- Providing cursor-based log search, sorting, filtering, and option discovery.
- Providing tenant-visible audit-event retrieval, counting, filtering, and chain analysis.
- Converting Pinot null sentinels and schema drift into API-friendly nullable values where practical.

## Architecture Overview

Data Pinot follows a shared-connection, repository-oriented design. Configuration creates infrastructure beans, repositories build domain-specific Pinot SQL, and the common repository base translates Pinot results into projections.

```mermaid
flowchart LR
    Application["OpenFrame Application"] --> Spring["Spring Boot Configuration"]
    Spring --> Broker["Shared Pinot Broker Connection"]
    Spring --> Controller["Optional Pinot Controller Connection"]
    Broker --> Base["Abstract Pinot Repository"]
    Base --> Device["Device Repository"]
    Base --> Logs["Log Repository"]
    Base --> Audit["Audit Event Repository"]
    Device --> DeviceTable["Pinot Devices Table"]
    Logs --> LogsTable["Pinot Logs Table"]
    Audit --> AuditTable["Pinot Audit Events Table"]
    Broker --> Warmup["Optional Startup Warm-Up"]
```

### Connection Roles

| Connection | Bean or component | Purpose | Creation rule |
|---|---|---|---|
| Broker | `pinotBrokerConnection` | Executes analytical queries through the Pinot broker | Requires `pinot.broker.url` |
| Controller | `pinotControllerConnection` | Supports controller-facing Pinot operations in applications that need it | Enabled by default unless `pinot.controller.enabled=false`; requires `pinot.controller.url` when enabled |
| Warm-up | `PinotBrokerWarmup` | Executes a lightweight device-table query to initialize the broker path | Requires `pinot.broker.warmup.enabled=true` and a broker connection |

The audit-reader configuration imports the broker configuration and audit repository without requiring a controller connection. This supports broker-only readers and keeps controller access out of read-only deployments.

## Configuration And Lifecycle

### Property Binding

`PinotProperties` binds the `pinot` prefix and groups settings into broker and controller endpoints. Broker authentication is nested under `pinot.broker.auth`.

The relevant settings are:

| Property | Meaning | Default or requirement |
|---|---|---|
| `pinot.broker.url` | Pinot broker URL or host list used for query execution | Required for broker-backed repositories |
| `pinot.broker.auth.audience` | Token audience for broker requests | When absent, broker authentication is disabled |
| `pinot.broker.auth.startup-timeout` | Maximum wait for the first broker token | `15s` |
| `pinot.controller.url` | Pinot controller URL or host list | Required when the controller connection is enabled |
| `pinot.controller.enabled` | Enables controller connection creation | `true` when missing |
| `pinot.broker.warmup.enabled` | Enables the post-startup warm-up query | Must be explicitly `true` |
| `pinot.tables.devices.name` | Device table used by device queries and warm-up | Device repository defaults to `devices` |
| `pinot.tables.logs.name` | Log table used by log queries | Log repository defaults to `logs` |
| `pinot.tables.audit-events.name` | Audit-event table used by audit queries | Required for the audit repository |

### Broker Authentication

`PinotBrokerConfiguration` creates a shared `org.apache.pinot.client.Connection`. When `pinot.broker.auth.audience` is blank, the connection is created without an authorization header. When an audience is present, the configuration:

1. Trims the audience to avoid minting a token for an accidental whitespace variant.
2. Creates a Google Cloud ID-token credential backed by `ComputeEngineCredentials`.
3. Requests the full token format so the broker can match the expected identity claims.
4. Starts a refreshable `PinotBrokerToken` and waits for the initial token within the configured startup timeout.
5. Installs a request-header provider that supplies the token to broker HTTP requests.
6. Closes the token refresher if connection construction fails.
7. Closes the token refresher when the Spring context is destroyed.

A credential failure therefore appears during application startup rather than being deferred until the first analytical query.

### Controller Connection

`PinotConfig` imports the broker configuration and conditionally exposes a controller connection through `ConnectionFactory.fromHostList`. Setting `pinot.controller.enabled=false` lets a broker-only application avoid requiring controller settings. This is useful for query readers and services that do not create or modify Pinot schemas.

### Warm-Up Behavior

When enabled, `PinotBrokerWarmup` listens for `ApplicationReadyEvent` and executes a bounded `COUNT(*)` query against the configured devices table. A failure is logged as a warning and does not prevent the application from becoming ready. The warm-up is intended to prime the HTTP and broker path, not to validate application correctness or table contents.

## Query Execution Foundation

`AbstractPinotRepository` centralizes the mechanics shared by all concrete repositories:

- Executes a query using the injected broker connection.
- Selects the first result set from `ResultSetGroup`.
- Builds a row-index mapper once per result set, allowing column lookup structures to be reused across rows.
- Converts execution failures into `PinotQueryException` after logging the query and exception.
- Provides helpers for one-column queries, key-count aggregation queries, and count queries.
- Builds column-name-to-index maps so projections are resilient to query-column ordering.
- Treats Pinot's string sentinel `"null"` as a missing value for nullable fields.
- Returns `null` for selected columns absent from a result set, allowing a deployed application to tolerate a schema that is temporarily behind the code.

The concrete repositories depend on `PinotQueryBuilder` for tenant predicates, filtering, ordering, grouping, keyset pagination, and query construction. The builder is part of the repository package used by these implementations, although it is not included in the supplied core-component list.

```mermaid
flowchart TD
    Query["Repository Query"] --> Execute["AbstractPinotRepository.executeQuery"]
    Execute --> ResultGroup["Pinot ResultSetGroup"]
    ResultGroup --> ResultSet["First ResultSet"]
    ResultSet --> IndexMap["Column Index Map"]
    IndexMap --> RowMapper["Projection Row Mapper"]
    RowMapper --> Projection["Domain Projection List"]
    Execute --> Failure["Query Failure"]
    Failure --> PinotException["PinotQueryException"]
```

## Device Analytics

`PinotClientDeviceRepository` reads the configured devices table and implements filter-option and count operations through `PinotDeviceRepository`.

### Supported Facets

The repository exposes options and counts for:

- Status.
- Connectivity.
- Client version freshness.
- Device type.
- Operating-system type.
- Organization.
- Tag key values.
- Directory sources.
- Directory user links.
- MDM status.
- Disk-encryption state.

All facet queries use grouped counts, sort by count descending, and apply an explicit upper bound of 10,000 groups. The explicit limit avoids Pinot's smaller default group cap from silently dropping low-frequency filter values.

### Filtering Rules

The repository applies a shared filter set to both ordinary counts and facet queries. The rules include:

- Tenant scoping is delegated to `PinotQueryBuilder`.
- Deleted devices are excluded by default.
- A caller explicitly requesting the deleted status can include archived devices.
- The field currently being faceted is excluded from the facet's predicate so that its options describe the surrounding result set.
- Status, connectivity, device type, operating-system type, organization, tags, directory attributes, MDM status, and disk-encryption state are applied only when values are supplied.
- Multi-value directory-source columns are queried by membership rather than exact scalar equality.
- A missing directory source is represented by an empty value and is omitted from source options.
- A missing external directory user link uses its configured default value and remains countable.

Organization options use a stricter active-device universe: only `ONLINE` and `OFFLINE` devices are counted. The implementation also retains `MANAGED` in the active-status compatibility list for migration-era data. Other device counts use the default universe that excludes only `DELETED` unless deleted devices were explicitly selected.

### Client Freshness

The client-outdated facet is calculated as two filtered counts rather than a grouped query. The minimum supported version comes from `ClientVersionThreshold`:

- Outdated: `agentVersionKey` is non-negative and below the threshold.
- Not outdated: the key is negative, at or above the threshold, or null.

This treats unknown client versions as not outdated according to the repository's current contract.

## Log Analytics

`PinotClientLogRepository` queries the configured logs table and maps rows to `LogProjection` values. It supports ordinary searches and relevance searches with the same tenant, date, timestamp, tool-type, event-type, severity, organization, and device filters.

### Log Results

A log projection includes identifiers and operational context such as:

- Tool event ID and ingest day.
- Tool type, event type, and severity.
- User, device, hostname, and nickname.
- Execution and script-creation sources.
- Organization identity and display name.
- Summary and event timestamp.

Optional fields whose Pinot values are blank are converted to `null`, preserving the API distinction between an absent value and an empty string.

### Sorting And Pagination

The repository supports deterministic keyset pagination. The primary key tie-breaker is `toolEventId`.

The default sort column is `eventTimestamp`. Text sorting is supported for severity, event type, tool type, organization ID, device ID, and ingest day. Unsupported sort columns fail with `PinotQueryException` rather than producing an ambiguous query.

For each page, the repository:

1. Validates the requested sort column.
2. Derives the fetch direction, including reverse traversal for backward paging.
3. Applies the position predicate using the selected sort value and `toolEventId`.
4. Orders by the requested column and the primary key.
5. Applies the caller's page limit.

This avoids offset scans and keeps page boundaries stable when many rows share the same timestamp or text value.

### Log Filter Options

The repository provides distinct event-type, severity, tool-type, ingest-day, and organization options. Option queries use a 10,000-row limit to avoid Pinot's default group or distinct-result cap. Organization options return an ID/name pair and discard rows without an organization ID.

## Audit Event Analytics

`PinotClientAuditEventRepository` is enabled only when both `pinot.broker.url` and `pinot.tables.audit-events.name` are configured. `PinotAuditReaderConfiguration` makes this repository available to broker-only audit readers.

### Audit Projection

`AuditEventProjection` models an audit record with identity, timing, outcome, actor, delegation, approval, origin, network, session, correlation, tenancy, organization, device, target, details, and change information. Actor roles are decoded from a BSON-array representation stored in a Pinot string column.

The projection includes:

- Event ID and schema version.
- Occurrence time, action, outcome, and reason.
- Actor type, ID, name, email, and roles.
- On-behalf-of and approver information.
- Origin tool, source IP, user agent, and session identifiers.
- Correlation, parent, and root event IDs.
- Tenant, organization, and device information.
- Target information, details, and changes.

### Tenant Visibility And Filtering

Every audit query begins with tenant visibility constraints and a timestamp range. Actions listed in `AuditAction.NAMES_HIDDEN_FROM_TENANT` are excluded from tenant-facing results.

Additional filters cover actor types, actions, outcomes, actor IDs, target types and IDs, device IDs, correlation IDs, parent and root event IDs, remote sessions, organizations, top-level-only events, and free-text search. Remote-session filtering matches either the remote-session column or the target ID because both representations occur in the event model.

Search checks words beginning with the requested text across actor, delegate, approver, and target names, and also supports exact event ID, correlation ID, and selected device IDs.

### Paging And Chain Counts

Event pages use occurrence time plus event ID as a keyset cursor. The cursor is applied before ordering and limiting, which provides stable pagination for equal timestamps.

The repository also supports:

- Total event counts.
- Counts grouped by a selected audit column.
- Child-event counts grouped by parent event ID.
- Failed or refused event counts grouped by root event ID.

Grouped counts are capped at 10,000 groups. Failed-chain analysis considers both `FAILURE` and `REFUSED` outcomes.

## Data Models

| Model | Role |
|---|---|
| `PinotProperties` | Typed broker, authentication, and controller settings |
| `PinotProperties.Endpoint` | URL holder for controller settings |
| `AuditEventProjection` | Immutable audit-event read projection |
| `OrganizationOption` | Organization ID/name option returned by option queries |
| `PinotEventEntity` | Placeholder event entity type in the current module |

The supplied repository implementations also use read-side models and contracts from neighboring OpenFrame data packages, including audit filters, log projections, cursors, device thresholds, and Pinot query-building helpers.

## Operational Considerations

### Startup Failures

A missing broker URL prevents broker configuration from producing a usable connection. When authentication is enabled, inability to obtain the initial token fails startup within the configured timeout. A missing controller URL fails startup only when the controller connection is enabled.

### Non-Blocking Warm-Up

Warm-up failures do not fail readiness. Operators should treat the warning as an indication that the first real query may still encounter connectivity, authentication, table, or schema problems.

### Schema Evolution

Repository mapping is deliberately tolerant in several places. Missing selected columns become null values, Pinot's string sentinel becomes null, and blank optional log values are omitted. Required timestamp access and query-level failures still propagate as `PinotQueryException`; tolerance should not be interpreted as permission to omit required schema columns indefinitely.

### Query Limits

Facet and option queries use explicit limits of 10,000. This is a defensive boundary, not an indication that all result sets are unbounded. Callers should continue to use the repository's page limits and keyset cursors for event and log lists.

### Resource Cleanup

The broker configuration owns the token refresher and authenticated HTTP transport lifecycle through the Spring context. If authenticated connection construction fails, the token is closed immediately. On normal shutdown, the configuration closes the token refresher through `DisposableBean`.

## Integration With Neighboring Modules

The Data Pinot module is used alongside other OpenFrame libraries rather than owning ingestion or schema initialization:

- The Data Kafka and event-processing libraries provide event transport and models that can feed analytical pipelines.
- The Pinot Initializer artifact provisions Pinot tables and configuration, while Data Pinot consumes those tables at runtime.
- Management service functionality exposes device resynchronization operations that can coordinate with Pinot-backed device data.
- API and external API service libraries consume repository contracts and projections to expose device, log, and audit views.
- Mongo-backed data modules remain the source of transactional application data; Pinot is the read-optimized analytical store for the queries implemented here.

```mermaid
flowchart TD
    Mongo["Transactional Mongo Data"] --> Events["Event Publishing And Processing"]
    Events --> PinotTables["Pinot Tables"]
    Initializer["Pinot Initializer"] --> PinotTables
    PinotTables --> DataPinot["Data Pinot Repositories"]
    DataPinot --> Api["API And External API Services"]
    Management["Management Resynchronization"] --> DataPinot
```

## Component Reference

### Configuration Components

- `PinotAuditReaderConfiguration` conditionally imports broker configuration and the audit repository for broker-only audit readers.
- `PinotBrokerConfiguration` creates the shared broker connection, optional authenticated transport, token lifecycle, and shutdown cleanup.
- `PinotBrokerWarmup` performs an optional post-startup device-table query.
- `PinotConfig` imports broker configuration and conditionally creates the controller connection.
- `PinotProperties` and its nested `Endpoint`, `Broker`, and `Auth` types bind and document runtime settings.

### Model Components

- `AuditEventProjection` represents the complete audit read model returned to callers.
- `OrganizationOption` represents an organization filter option.
- `PinotEventEntity` is an empty placeholder for a Pinot event entity.

### Repository Components

- `AbstractPinotRepository` supplies query execution, result mapping, count helpers, null handling, and exception translation.
- `PinotClientAuditEventRepository` implements tenant-safe audit search, pagination, aggregation, and event-chain counts.
- `PinotClientDeviceRepository` implements device counts and filter facets with status, organization, inventory, directory, MDM, encryption, and client-version rules.
- `PinotClientLogRepository` implements log search, relevance search, option discovery, sorting validation, and keyset pagination.

## Summary

Data Pinot is the read-side boundary between OpenFrame services and Apache Pinot. Its configuration layer controls broker and controller connectivity, its authentication path supports Google Cloud workload identity, and its repository layer turns tenant-scoped analytical queries into stable projections and filter options. The shared execution base, explicit aggregation limits, keyset pagination, and schema-tolerant mapping provide consistent behavior across device, log, and audit workloads.
