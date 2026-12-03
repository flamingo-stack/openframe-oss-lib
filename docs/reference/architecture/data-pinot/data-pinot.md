# Data Pinot

The Data Pinot module provides the Pinot-backed query layer for high-volume device and client-log data. It is a Spring configuration and repository module that creates Pinot connections, optionally warms the broker, builds domain-oriented queries, maps Pinot result sets into application projections, and normalizes query failures as `PinotQueryException` instances.

The module is published as `com.openframe.oss:openframe-data-pinot` at version `7.3.41`.

## Purpose And Scope

Data Pinot is optimized for read-heavy analytical workflows rather than transactional persistence. Its repositories expose two primary capabilities:

- Device counts and filter facets for status, connectivity, client age, device type, operating-system type, organization, tags, directory sources, and directory-user links.
- Searchable and pageable client logs with date and timestamp filtering, relevance search, selectable sort fields, organization options, and keyset pagination.

The module owns the Pinot client connections and result-set mapping. Table creation and Pinot schema/table initialization are provided by the separate Pinot initializer artifact, so this module treats table names and endpoints as configuration inputs.

## Architecture Overview

```mermaid
flowchart LR
    App["Spring Application"] --> Config["PinotConfig"]
    Config --> Broker["Pinot Broker Connection"]
    Config --> Controller["Pinot Controller Connection"]
    Warmup["PinotBrokerWarmup"] --> Broker
    DeviceRepo["PinotClientDeviceRepository"] --> Base["AbstractPinotRepository"]
    LogRepo["PinotClientLogRepository"] --> Base
    Base --> Broker
    Broker --> Devices["Pinot Devices Table"]
    Broker --> Logs["Pinot Logs Table"]
    DeviceRepo --> DeviceApi["Device Facet And Count Consumers"]
    LogRepo --> LogApi["Log Search Consumers"]
    Controller --> Initializer["Pinot Table Configuration"]
```

At runtime, `PinotConfig` creates two `Connection` beans. Repositories use the broker-qualified connection for SQL execution. The controller-qualified connection is available for administration and table-management integrations. `PinotBrokerWarmup` is an optional startup optimization and does not prevent the application from becoming ready when the warm-up query fails.

## Configuration

The module requires these endpoint properties:

| Property | Purpose | Required |
|---|---|---|
| `pinot.broker.url` | Broker host list used for query execution | Yes |
| `pinot.controller.url` | Controller host list used to create the controller connection | Yes |
| `pinot.tables.devices.name` | Devices table name | No, defaults to `devices` in the device repository and warm-up lookup |
| `pinot.tables.logs.name` | Logs table name | No, defaults to `logs` |
| `pinot.broker.warmup.enabled` | Enables the application-ready broker warm-up query | No, disabled unless set to `true` |

The endpoint values are passed directly to the Pinot client factory. Deployment configuration should therefore provide host-list syntax accepted by the Apache Pinot client library.

## Connection And Startup Behavior

### Pinot Configuration

`PinotConfig` is a Spring `@Configuration` class with two beans:

- `pinotBrokerConnection` uses `ConnectionFactory.fromProperties` and sets the `brokerList` property from `pinot.broker.url`.
- `pinotControllerConnection` uses `ConnectionFactory.fromHostList` with `pinot.controller.url`.

Repositories select the broker connection with `@Qualifier("pinotBrokerConnection")`, preventing accidental use of the controller connection for analytical queries.

### Broker Warm-Up

`PinotBrokerWarmup` is active only when `pinot.broker.warmup.enabled=true`. After `ApplicationReadyEvent`, it executes a lightweight `SELECT COUNT(*)` query against the configured devices table. The operation is deliberately non-blocking:

1. A startup log announces the warm-up.
2. Pinot receives a count query with a limit of one.
3. Success is logged.
4. Any exception is logged as a warning and startup continues.

This behavior can reduce first-query latency without making Pinot availability a hard application-readiness dependency.

## Repository Layer

### Abstract Pinot Repository

`AbstractPinotRepository` centralizes the mechanics shared by concrete repositories:

- Executes SQL through a Pinot `Connection`.
- Obtains the first `ResultSet` from the returned `ResultSetGroup`.
- Creates a row-index mapper once per result set, avoiding repeated column-discovery work for every row.
- Converts execution failures into `PinotQueryException` while retaining the original cause.
- Provides helpers for single-column results, ordered value-count facets, and count queries.
- Builds column-name-to-index maps for projections that select many columns.
- Returns `null` for a selected column absent from the result set, allowing a rolling deployment to tolerate a schema that has not yet caught up.

Single-column queries discard null and empty values. Value-count queries additionally discard Pinot's string sentinel `"null"`. These rules prevent missing dimension values from becoming user-visible filter options.

### Device Repository

`PinotClientDeviceRepository` implements the device-facing Pinot repository contract and reads from the configured devices table. It accepts a tenant identifier and a common filter set, then delegates query construction to `PinotQueryBuilder` before using the base repository to execute and map results.

Supported filter dimensions are:

- `status`
- `connectivity`
- `clientOutdated`
- `deviceType`
- `osType`
- `organizationId`
- `tags`
- `tagKeyValues`
- `directorySources`
- `directoryUserLink`

The repository exposes a filtered device count plus filter-option methods for the dimensions above. Facet queries select the requested field, count rows, group by that field, order by count descending, and apply a limit of 10,000. The explicit limit avoids Pinot's smaller default group cap from silently omitting low-count buckets.

#### Device Filter Semantics

- Deleted devices are excluded by default.
- A request that explicitly includes `DELETED` allows deleted devices into the normal filtered count and facet universe.
- Organization facets use an active-device universe containing `MANAGED`, `ONLINE`, and `OFFLINE` statuses.
- The client-outdated facet runs two filtered count queries and returns the keys `true` and `false`.
- Unknown agent versions are represented by a negative version key or, when null handling is enabled, a null value. Both are classified as not outdated.
- Status and connectivity filters are omitted when their own facet is being calculated. This produces facet counts that show available values under the other active filters.
- Multi-value columns such as directory sources are filtered by membership semantics supported by Pinot.
- Empty or blank requested statuses are removed before query construction.

The version threshold comes from `ClientVersionThreshold`, which supplies the minimum supported agent-version key. An agent is outdated when its version key is non-negative and below that threshold.

### Client Log Repository

`PinotClientLogRepository` implements log retrieval over the configured logs table. It supports:

- Date-range filtering by `eventTimestamp` and `ingestDay`.
- Optional timestamp bounds.
- Tool-type, event-type, severity, organization, and device filters.
- Relevance search through `whereRelevanceLogSearch`.
- Distinct filter-option queries for event types, severities, tool types, and available ingest days.
- Distinct organization ID and name options mapped to `OrganizationOption`.
- Keyset pagination with a stable `toolEventId` tie-breaker.

Log rows are projected from these selected fields: `toolEventId`, `ingestDay`, `toolType`, `eventType`, `severity`, `userId`, `deviceId`, `hostname`, `nickname`, `executionSource`, `scriptCreationSource`, `organizationId`, `organizationName`, `summary`, and `eventTimestamp`.

Optional string fields are converted from empty schema defaults to `null`, preserving the API distinction between an absent value and an empty string. If a selected column is missing from the result set, the base repository returns `null` for that field. The timestamp is converted from Pinot epoch milliseconds to `Instant`.

## Log Pagination And Sorting

The log repository defaults to sorting by `eventTimestamp`. It also supports text sorting by `severity`, `eventType`, `toolType`, `organizationId`, `deviceId`, and `ingestDay`. Every supported sort uses `toolEventId` as a deterministic secondary key.

The pagination process is:

```mermaid
flowchart TD
    Start["Receive Log Query"] --> Filters["Apply Tenant, Date, Time, And Facet Filters"]
    Filters --> SortCheck{"Sort Field Supported?"}
    SortCheck -->|"No"| Error["Throw PinotQueryException"]
    SortCheck -->|"Yes"| Direction["Resolve Fetch Direction"]
    Direction --> Cursor{"Cursor Present?"}
    Cursor -->|"No"| Order["Order By Sort Field And Tool Event ID"]
    Cursor -->|"Yes"| Seek["Apply Keyset-After Predicate"]
    Seek --> Order
    Order --> Limit["Apply Page Limit"]
    Limit --> Execute["Execute And Map Result Set"]
```

For a cursor, the repository stores the primary sort value together with `toolEventId`. Timestamp cursors use epoch milliseconds; text cursors use the corresponding text value. Backward pagination reverses the fetch direction so the query can seek efficiently rather than using offset-based pagination.

Unsupported or blank sort fields fail fast with the message `Logs cannot be sorted by the requested field`.

## Data Models

### Organization Option

`OrganizationOption` is a Lombok data class with public `id` and `name` fields. It provides no-argument and all-argument constructors, a builder, accessors, and value methods. Organization option queries discard rows with a blank ID and fall back to the ID when the organization name is absent.

### Pinot Event Entity

`PinotEventEntity` is currently an empty marker class in the module's model package. It establishes an extension point for a future event-oriented Pinot entity but does not currently participate in query execution or mapping.

## Query And Error Flow

```mermaid
sequenceDiagram
    participant Caller as "Application Service"
    participant Repo as "Pinot Repository"
    participant Builder as "PinotQueryBuilder"
    participant Base as "AbstractPinotRepository"
    participant Broker as "Pinot Broker"

    Caller->>Repo: Request filtered devices or logs
    Repo->>Builder: Add tenant, filters, sort, and limit
    Builder-->>Repo: Build Pinot SQL
    Repo->>Base: Execute query and provide row mapper
    Base->>Broker: Execute SQL
    Broker-->>Base: Return ResultSetGroup
    Base->>Base: Select first result set and map rows
    Base-->>Repo: Return projections or counts
    Repo-->>Caller: Return domain result
    Broker-->>Base: Query failure
    Base-->>Repo: Raise PinotQueryException
    Repo-->>Caller: Propagate normalized query error
```

The repositories focus on domain filters and projection rules, while the base class owns connection execution, result-set access, and error normalization. This separation keeps Pinot-specific iteration details out of device and log behavior.

## Operational Considerations

- Ensure the configured devices and logs tables contain the columns selected by the repositories. Missing columns degrade individual mapped fields to `null`, but missing required timestamp data can still make a projection invalid.
- Keep table names synchronized with the Pinot initializer configuration.
- Treat broker connectivity as required for repository operations; the optional warm-up only tests connectivity and does not provide a retry loop.
- Monitor `PinotQueryException` logs, which include the failed query and original exception.
- Preserve the `toolEventId` tie-breaker when changing log pagination or sorting, because it guarantees stable keyset traversal for equal sort values.
- Preserve explicit facet limits when adding filter dimensions. Pinot's default group limit can otherwise produce incomplete filter-option lists.

## Module Components

| Component | Responsibility |
|---|---|
| `PinotConfig` | Creates broker and controller Pinot connections |
| `PinotBrokerWarmup` | Performs an optional non-blocking readiness warm-up |
| `AbstractPinotRepository` | Executes queries, maps rows, handles common result semantics, and normalizes errors |
| `PinotClientDeviceRepository` | Counts devices and computes device filter facets |
| `PinotClientLogRepository` | Searches, filters, sorts, pages, and projects client logs |
| `OrganizationOption` | Represents an organization filter option |
| `PinotEventEntity` | Empty event-entity extension point |

## Published Artifact And Consumers

Data Pinot is part of the Maven publication set of OpenFrame OSS Library as `com.openframe.oss:openframe-data-pinot:7.3.41`. The repository ecosystem facts identify OpenFrame OSS Tenant as a downstream consumer of the library's Maven modules. The module itself consumes the Apache Pinot client through the project's Maven dependency management; the supplied repository tree does not specify that client's pinned version.

For source and release information, see the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib).
