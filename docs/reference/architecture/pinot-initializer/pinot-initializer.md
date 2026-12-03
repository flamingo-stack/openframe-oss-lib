# Pinot Initializer

## Purpose

The Pinot Initializer module provisions and reconciles Apache Pinot schemas and table configurations when an OpenFrame management service becomes ready. It packages the deployment policy for the `devices`, `logs`, and optional `audit_events` tables and applies the corresponding JSON resources through the Pinot controller REST API.

The module is published as `com.openframe.oss:openframe-pinot-initializer` at version `7.3.41`. It is a Spring Boot configuration module rather than a standalone process: an application includes it, supplies Pinot connection settings and classpath resources, and receives startup-time table initialization.

## Responsibilities

- Register the OpenFrame Pinot table definitions as Spring beans.
- Load schemas and table configurations from `classpath:pinot/config/`.
- Resolve Spring environment placeholders inside those JSON resources.
- Create or update schemas and realtime or offline table configurations.
- Retry transient network-access failures with configurable limits.
- Reload existing Pinot segments after table configuration deployment.
- Detect schema column changes and best-effort force-commit realtime consuming segments so new columns become active promptly.
- Continue processing the remaining tables when one table fails, while reporting the complete failure set at the end of startup.

## Architecture Overview

The module has three cooperating components:

- `OssPinotTables` declares the table-specific `PinotConfig` beans.
- `PinotConfig` is the immutable-in-practice configuration data shape assembled through Lombok-generated accessors and a builder.
- `PinotConfigInitializer` listens for `ApplicationReadyEvent`, loads resources, compares and deploys configuration, and communicates with Pinot through `RestTemplate`.

```mermaid
flowchart LR
    App["Spring Boot Application"] --> Ready["ApplicationReadyEvent"]
    Ready --> Init["PinotConfigInitializer"]
    Tables["OssPinotTables"] --> Config["PinotConfig Beans"]
    Config --> Init
    Init --> Resources["Classpath Pinot JSON Resources"]
    Init --> Controller["Pinot Controller REST API"]
    Controller --> Schema["Schemas"]
    Controller --> TablesApi["Realtime or Offline Tables"]
    Controller --> Segments["Segment Reload and Commit"]
```

## Startup Flow

`PinotConfigInitializer.init()` runs after the Spring application has emitted `ApplicationReadyEvent`.

1. The initializer checks `pinot.config.enabled`. If it is false, it logs that deployment is disabled and returns without contacting Pinot.
2. It iterates over the injected list of `PinotConfig` beans.
3. For each table, it loads the schema and realtime table configuration from the classpath and resolves required environment placeholders.
4. It compares the desired schema columns with the controller's stored schema. A missing stored schema is treated as unchanged because no existing consuming segment can have the old definition.
5. It posts the schema to the Pinot `/schemas` endpoint.
6. It updates the table through `PUT /tables/{tableNameWithType}`. If Pinot returns not found, it creates the table through `POST /tables`.
7. If an offline table resource is configured, it deploys that configuration as well.
8. It requests a segment reload. A not-found response is treated as a normal case for a table without segments.
9. When schema columns changed, it best-effort calls the realtime table force-commit endpoint.
10. It records failures per table and continues with the next table. The final log distinguishes complete success from partial or total failure.

```mermaid
flowchart TD
    Start["Application Ready"] --> Enabled{"Pinot Configuration Enabled?"}
    Enabled -->|"No"| Skip["Log Disabled and Return"]
    Enabled -->|"Yes"| ForEach["Process Each PinotConfig"]
    ForEach --> Load["Load JSON and Resolve Placeholders"]
    Load --> Compare["Compare Desired and Stored Columns"]
    Compare --> Schema["Deploy Schema"]
    Schema --> Realtime["Update or Create Realtime Table"]
    Realtime --> Offline{"Offline Configuration Present?"}
    Offline -->|"Yes"| OfflineDeploy["Update or Create Offline Table"]
    Offline -->|"No"| Reload["Reload Segments"]
    OfflineDeploy --> Reload
    Reload --> Changed{"Schema Columns Changed?"}
    Changed -->|"Yes"| Commit["Best-Effort Force Commit"]
    Changed -->|"No"| Success["Table Deployment Complete"]
    Commit --> Success
    Success --> More{"More Tables?"}
    More -->|"Yes"| ForEach
    More -->|"No"| Finish["Log Overall Result"]
    Skip --> Finish
```

## Table Definitions

`OssPinotTables` contributes the following Spring beans:

| Table | Schema Resource | Realtime Resource | Offline Resource | Activation |
| --- | --- | --- | --- | --- |
| `devices` | `schema-devices.json` | `table-config-devices.json` | None | Always registered |
| `logs` | `schema-logs.json` | `table-config-logs-realtime.json` | None | Always registered |
| `audit_events` | `schema-audit-events.json` | `table-config-audit-events-realtime.json` | None | Only when `openframe.audit.enabled=true` |

All resources are resolved relative to `classpath:pinot/config/`. The initializer requires each configured resource to exist and raises a deployment failure when a resource cannot be read.

## Configuration Model

`PinotConfig` contains four properties:

| Property | Meaning |
| --- | --- |
| `name` | Logical OpenFrame table name used in logging and failure reporting. |
| `schemaFile` | Schema JSON filename under `classpath:pinot/config/`. |
| `tableRealtimeConfigFile` | Realtime table configuration JSON filename. |
| `tableOfflineConfigFile` | Optional offline table configuration JSON filename. |

The class provides a no-argument constructor, an all-argument constructor, getters and setters, equality support, and a builder through Lombok annotations. The initializer receives all `PinotConfig` beans as a Spring-injected list.

## Runtime Properties

The initializer reads these Spring properties:

| Property | Default | Use |
| --- | --- | --- |
| `pinot.controller.url` | Required | Host and port portion used to construct Pinot controller URLs. The code prepends `http://`. |
| `pinot.config.enabled` | `true` | Enables or disables startup deployment. |
| `pinot.config.retry.max-attempts` | `5` | Maximum attempts for operations that fail with `ResourceAccessException`. |
| `pinot.config.retry.delay-ms` | `5000` | Delay between retry attempts in milliseconds. |
| `openframe.audit.enabled` | Application-defined | Controls registration of the `audit_events` table bean. |

The controller URL is used to form endpoints such as `http://{pinot.controller.url}/schemas`, `http://{pinot.controller.url}/tables`, and `http://{pinot.controller.url}/segments/{table}/reload`.

## Pinot Controller Operations

### Schema Deployment

The desired schema is parsed before it is submitted. The initializer sends it as JSON with `POST /schemas` and considers HTTP 200 the successful response. Other responses are treated as deployment failures.

Before deployment, `columnsChange()` compares the desired schema with the stored controller schema. It examines dimension, metric, date-time, and complex field specifications. Each field is normalized to a name plus data type and to either single-value or multi-value arity. A sorted map makes the comparison independent of field ordering.

If the stored schema cannot be retrieved or compared, the initializer conservatively treats the schema as changed. This causes the realtime consuming-segment safeguard to run after deployment.

### Table Creation and Update

For each table configuration, the initializer extracts `tableName` and `tableType` from JSON. It appends `_REALTIME` for realtime tables and `_OFFLINE` for all other table types when addressing the update endpoint.

The update-first strategy is:

1. `PUT /tables/{tableNameWithType}`.
2. If the controller responds with HTTP 404, `POST /tables` using the same configuration document.
3. Accept HTTP 200 as the successful response for either operation.

This makes startup idempotent for existing tables while allowing first-time creation.

### Segment Reload

After table configuration deployment, the initializer sends `POST /segments/{tableNameWithType}/reload`. A successful response is logged with the controller response body. HTTP 404 is interpreted as meaning that the table has no segments yet, so there is nothing to reload.

Segment reload is important when a schema column is added because already-persisted segments need to be reloaded before queries can observe the new schema consistently.

### Realtime Consuming-Segment Commit

A realtime consuming segment retains the schema with which it started. Segment reload only reaches completed segments. When the normalized column set changes, the initializer checks the table configuration and, for a realtime table, calls `POST /tables/{tableName}/forceCommit`.

This operation is explicitly best effort. A failure is logged as a warning and does not fail the deployment, allowing new columns to take effect with the next consuming segment even when the current force-commit request cannot be completed.

## Retry and Failure Semantics

`deployWithRetry()` retries only `ResourceAccessException`, which represents a resource or network-access problem. It does not retry HTTP or JSON failures because those generally indicate invalid configuration, an incompatible controller response, or another non-transient error.

The retry behavior is:

- Attempt the operation immediately.
- On a resource-access failure, increment the attempt count and sleep for `pinot.config.retry.delay-ms`.
- Stop and throw after `pinot.config.retry.max-attempts` attempts.
- Restore the interrupted flag and fail if the retry sleep is interrupted.

Each table is isolated at the top-level loop. A failed table is added to a failure list, while later tables still run. Therefore, a successful method return from `init()` does not necessarily mean every table deployed successfully; operators must check the final log for the failure summary.

## HTTP Request Conventions

Every request uses JSON headers:

- `Content-Type: application/json`
- `Accept: application/json`

The module uses a default `RestTemplate` in its Spring-injected constructor. A package-private constructor accepts a `RestTemplate`, which supports focused tests with a mock or specialized client without changing production wiring.

## Dependency Boundaries

The module relies on Spring Boot lifecycle and configuration facilities, Jackson JSON parsing, Lombok-generated model behavior, and the Pinot controller HTTP API. It does not contain a Pinot client SDK or a persistence layer. Pinot remains the system of record for deployed schemas and table definitions.

At the OpenFrame library level, the initializer complements the Pinot data-access module: `data-pinot` supplies application-side Pinot configuration, repositories, and event models, while Pinot Initializer owns startup provisioning of the controller-side schema and table metadata. The initializer also aligns with event-producing components that publish device, log, or audit data, but it does not consume those events itself.

```mermaid
flowchart LR
    Producers["OpenFrame Event and Data Producers"] --> PinotData["Pinot Data Access"]
    PinotData --> PinotCluster["Apache Pinot"]
    Initializer["Pinot Initializer"] -->|"Schemas and Table Metadata"| PinotCluster
    Management["Management Service Startup"] --> Initializer
    PinotCluster --> Queries["Device and Log Queries"]
```

## Operational Considerations

- Ensure the required schema and table JSON files are packaged under `pinot/config/`.
- Set `pinot.controller.url` to a reachable controller host and port. The property should not include the `http://` prefix because the implementation adds it.
- Keep the JSON `schemaName`, `tableName`, and `tableType` fields consistent with the intended Pinot resources.
- Treat a final failure summary as an operational error even if the Spring application remains running. A table can be missing, stale, or rejected while other tables succeed.
- Use `pinot.config.enabled=false` when an application environment must start without managing Pinot configuration.
- When changing field names, data types, or single-value versus multi-value arity, account for the schema comparison and realtime force-commit behavior.
- Remember that force commit is best effort; verify the resulting Pinot table and segment state when rolling out schema changes.

## Component Responsibilities

### OssPinotTables

Defines the OpenFrame table inventory as Spring `PinotConfig` beans. It provides stable resource names and makes audit-table provisioning conditional on the audit feature property.

### PinotConfig

Carries the logical table name and the schema and table configuration resource names. It is deliberately independent of HTTP, Spring lifecycle events, and Pinot JSON parsing.

### PinotConfigInitializer

Coordinates the complete deployment lifecycle. Its public lifecycle entry point is `init()`, while resource loading, placeholder resolution, retries, REST operations, schema comparison, table-name normalization, and realtime safeguards remain internal implementation steps.

## Published Artifact

The module is included in the OpenFrame OSS Library Maven publication:

```text
com.openframe.oss:openframe-pinot-initializer:7.3.41
```

The OpenFrame OSS Tenant is recorded as a downstream Maven consumer of the library at version `7.0.11` in the repository ecosystem metadata. Consumer version alignment should be checked before changing public configuration properties, bean names, or the `PinotConfig` shape.
