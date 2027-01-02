# Pinot Initializer

The Pinot Initializer module provisions and maintains the Apache Pinot schemas and table configurations required by OpenFrame. It runs as a Spring configuration component when the host application becomes ready, loads JSON resources from the classpath, resolves Spring environment placeholders, compares desired configuration with the Pinot controller, and deploys changes through the controller HTTP API.

The module publishes the Maven artifact `com.openframe.oss:openframe-pinot-initializer` at version `7.3.41`.

## Purpose and Scope

Pinot Initializer is responsible for:

- Declaring the OpenFrame Pinot tables as Spring beans.
- Loading schema and realtime or offline table configuration resources from `classpath:pinot/config/`.
- Resolving environment placeholders before configuration is sent to Pinot.
- Creating or updating schemas and table configurations through the Pinot controller.
- Optionally avoiding unnecessary segment reloads by comparing schema columns and a canonical hash of segment-affecting table settings.
- Optionally enabling Pinot's `UpsertCompactMergeTask` for the devices table.
- Waiting for asynchronous segment reloads before recording a successful reload hash.
- Committing realtime consuming segments after a schema-column change so new fields are picked up by newly created segments.
- Retrying controller operations that fail because the controller is temporarily unreachable.

It does not implement Pinot query repositories or application-facing audit, device, and log queries. Those runtime access patterns belong to the data-Pinot module, while this module prepares the Pinot-side resources consumed by them.

## Architecture Overview

The module has three cooperating parts:

1. **Table declarations** in `OssPinotTables` define the logical tables and resource filenames.
2. **Configuration data** in `PinotConfig` carries a table name and its schema and table configuration resources.
3. **Startup orchestration** in `PinotConfigInitializer` performs comparison, deployment, segment reload, and reload-state management.

```mermaid
flowchart TD
    ApplicationReady["Spring Application Ready"] --> Initializer["Pinot Config Initializer"]
    Tables["OSS Pinot Tables"] --> ConfigBeans["Pinot Config Beans"]
    ConfigBeans --> Initializer
    Initializer --> Resources["Classpath Pinot JSON Resources"]
    Initializer --> Environment["Spring Environment Placeholder Resolution"]
    Initializer --> Comparison["Schema and Index Comparison"]
    Comparison --> Controller["Pinot Controller HTTP API"]
    Initializer --> Deploy["Schema and Table Deployment"]
    Deploy --> Controller
    Initializer --> Reload["Optional Segment Reload"]
    Reload --> Controller
    Initializer --> DataPinot["Data Pinot Repositories"]
```

## Detailed Component Documentation

- [Table Declarations](table_declarations.md) explains the Spring table beans and the `PinotConfig` model.
- [Deployment Orchestration](deployment_orchestration.md) details startup reconciliation, controller operations, reload hashing, and failure handling.

## Managed Tables

`OssPinotTables` always declares two table configurations:

| Logical table | Schema resource | Realtime table resource | Optional behavior |
|---|---|---|---|
| `devices` | `schema-devices.json` | `table-config-devices.json` | Compact merge is controlled by `pinot.tables.devices.compact-merge.enabled`. |
| `logs` | `schema-logs.json` | `table-config-logs-realtime.json` | Always declared by this module. |

The audit table is conditional:

| Logical table | Schema resource | Realtime table resource | Condition |
|---|---|---|---|
| `audit_events` | `schema-audit-events.json` | `table-config-audit-events-realtime.json` | `openframe.audit.enabled=true` |

The `PinotConfig` model also supports an offline table resource through `tableOfflineConfigFile`. The current table declarations do not set that field, but the initializer deploys it when a configuration bean supplies one.

## Startup Lifecycle

The initializer listens for `ApplicationReadyEvent`. This makes Pinot provisioning a post-startup configuration step rather than a constructor-time side effect.

```mermaid
sequenceDiagram
    participant Spring as "Spring Application"
    participant Init as "Pinot Config Initializer"
    participant Files as "Classpath Resources"
    participant Controller as "Pinot Controller"
    participant Waiter as "Reload Waiter"

    Spring->>Init: ApplicationReadyEvent
    Init->>Init: Check pinot.config.enabled
    Init->>Files: Load schema and table JSON
    Files-->>Init: Resource text
    Init->>Init: Resolve placeholders and normalize settings
    Init->>Controller: Compare schema columns
    Init->>Controller: Compare stored reload hash
    Init->>Controller: Deploy schema
    Init->>Controller: Create or update table config
    alt Reload required
        Init->>Controller: Trigger segment reload
        Controller-->>Init: Reload job identifier
        Init->>Waiter: Monitor reload asynchronously when enabled
        Waiter->>Controller: Poll reload status
        Controller-->>Waiter: Completion status
        Waiter->>Controller: Stamp successful reload hash
    else No reload required
        Init->>Init: Keep existing segments
    end
    Init-->>Spring: Listener returns
```

## Configuration

The initializer reads the following properties:

| Property | Default | Description |
|---|---:|---|
| `pinot.controller.url` | required | Host and port portion used to build controller URLs. The initializer prefixes it with `http://`. |
| `pinot.config.enabled` | `true` | Disables all deployment work when false. |
| `pinot.config.retry.max-attempts` | `5` | Maximum attempts for retryable controller operations. |
| `pinot.config.retry.delay-ms` | `5000` | Delay between retry attempts. |
| `pinot.config.reload-on-change.enabled` | `false` | When false, startup requests a reload for every table. When true, reloads happen only after a column or reload-hash change. |
| `pinot.tables.devices.compact-merge.enabled` | `false` | Keeps `UpsertCompactMergeTask` in the devices table configuration when true. |
| `pinot.config.reload-wait.timeout-ms` | `600000` | Maximum time to wait for a reload job before leaving the hash unstamped. |
| `pinot.config.reload-wait.poll-ms` | `5000` | Poll interval for reload status. |

When `pinot.config.enabled=false`, the listener logs that deployment is disabled and exits without contacting Pinot.

## Deployment Algorithm

For each `PinotConfig`, deployment proceeds as follows:

1. Load the schema and realtime table JSON from `classpath:pinot/config/`.
2. Resolve required Spring placeholders in the raw JSON.
3. Remove `UpsertCompactMergeTask` from the devices table configuration unless compact merge is enabled.
4. Compare desired schema columns with the schema held by Pinot.
5. Compute a reload hash from segment-affecting settings.
6. Compare the desired hash with the hash stored in the controller table metadata.
7. Decide whether a segment reload is needed.
8. Post the schema to `/schemas`.
9. Update the table through `/tables/{tableNameAndType}`, creating it through `/tables` when the update returns not found.
10. Deploy an offline configuration when `tableOfflineConfigFile` is present.
11. Trigger `/segments/{tableNameAndType}/reload` when required.
12. Stamp the reload hash immediately or after successful asynchronous completion, depending on reload settings.
13. Force-commit realtime consuming segments after a detected column change.

A failure for one table is logged and collected. The initializer continues attempting other tables, then logs a summary of failed table deployments.

## Reload Detection and Hashing

The reload hash is a SHA-256 digest of a canonical JSON object containing:

- `tableIndexConfig`, excluding `streamConfigs`.
- `fieldConfigList`.
- `ingestionConfig.transformConfigs`.

This intentionally excludes settings such as stream flush thresholds and topics that do not change how persisted segments are built. A table without a stored hash is treated as changed when it can be read, which causes a one-time reload for tables deployed before hash tracking existed. A table not found in the controller is treated as having no changed indexes because it has no existing segments to rebuild.

The `metadata.customConfigs.openframe.reloadHash` value records the hash used to build the current segments. Before a reload, the table configuration is deployed without the new hash. The hash is only written after the reload succeeds, so a failed or incomplete reload is retried on the next application start.

## Schema-Column Changes

The initializer compares the names, data types, and single-value versus multi-value cardinality of fields in these schema sections:

- `dimensionFieldSpecs`
- `metricFieldSpecs`
- `dateTimeFieldSpecs`
- `complexFieldSpecs`

A schema missing from the controller is treated as having no column change because no existing segment uses an older schema. If comparison fails for another reason, the initializer treats the schema as changed to favor correctness.

For realtime tables, a column change also causes a best-effort call to `/tables/{tableName}/forceCommit`. Existing consuming segments retain their original columns, so committing them starts new segments that use the new schema. Failure of this best-effort operation is logged but does not fail the deployment.

## Reload Completion

When reload-on-change is enabled, the controller response is parsed for a per-table `reloadJobId`. The initializer polls `/segments/segmentReloadStatus/{jobId}` until one of these outcomes occurs:

- All segments report success and no server calls failed: the hash is stamped.
- Any segment reports failure: the hash remains unstamped.
- The response has no usable job identifier: the hash remains unstamped.
- The timeout expires: the hash remains unstamped.

The wait runs on a virtual-thread-backed executor so the startup listener does not block while a long reload runs. The configuration is read again before stamping, and only the current controller configuration is modified. This prevents an older waiter from replacing a newer table configuration.

## Pinot Controller Operations

| Operation | HTTP method | Endpoint pattern | Purpose |
|---|---|---|---|
| Deploy schema | `POST` | `/schemas` | Creates or updates the schema definition. |
| Update table | `PUT` | `/tables/{tableNameAndType}` | Applies a realtime or offline table configuration. |
| Create table | `POST` | `/tables` | Fallback when table update returns not found. |
| Read table | `GET` | `/tables/{tableName}?type={type}` | Reads the stored table configuration for comparison and stamping. |
| Read schema | `GET` | `/schemas/{schemaName}` | Reads the stored schema for column comparison. |
| Reload segments | `POST` | `/segments/{tableNameAndType}/reload` | Rebuilds persisted segments using the current configuration. |
| Reload status | `GET` | `/segments/segmentReloadStatus/{jobId}` | Polls asynchronous reload completion. |
| Force commit | `POST` | `/tables/{tableName}/forceCommit` | Rotates realtime consuming segments after a schema-column change. |

Requests use JSON content and accept headers. The controller URL is assembled as `http://{pinot.controller.url}`; TLS termination or secure transport must therefore be supplied outside this component if required by the deployment environment.

## Retry and Failure Semantics

Only `ResourceAccessException`, which represents connectivity or resource-access failures from `RestTemplate`, is retried. Other exceptions, including malformed JSON, unsuccessful HTTP responses, and invalid configuration, fail the current operation immediately. Interrupted retry or polling sleeps restore the thread interrupt flag and fail the operation.

Each table is isolated at the top-level loop. A failed table does not prevent later table configurations from being attempted, but the application log reports the overall deployment as failed and identifies affected table names.

## Component Responsibilities

### OssPinotTables

`OssPinotTables` is a Spring `@Configuration` class that creates the `PinotConfig` beans for the OpenFrame tables. It centralizes logical table names and resource filenames and gates the audit-events bean on the audit feature property.

### PinotConfig

`PinotConfig` is a Lombok-backed data model with builder, no-argument, and all-argument construction. Its fields identify the logical table and the schema, realtime, and optional offline resource files consumed by the initializer.

### PinotConfigInitializer

`PinotConfigInitializer` owns lifecycle orchestration and controller integration. It handles resource loading, placeholder resolution, JSON parsing, comparison, hashing, HTTP deployment, retries, reload polling, and operational logging.

## Relationship to Other OpenFrame Modules

The module is a provisioning dependency for applications that use Pinot-backed data access. The related data-Pinot module contains Pinot configuration and repository components that read device, log, and audit data; Pinot Initializer supplies the schemas and table definitions those repositories expect. Kafka and event-processing components can populate the realtime tables, while management and API components can invoke the resulting data paths. These relationships are runtime integration points rather than direct implementation details of the initializer.

## Operational Guidance

- Set `pinot.controller.url` to the reachable Pinot controller host and port.
- Keep the JSON resources and their placeholder values synchronized with the consuming data model.
- Enable `pinot.config.reload-on-change.enabled` to avoid rebuilding unchanged segments on startup.
- Monitor logs for unstamped reload hashes, because an unstamped hash intentionally causes another reload attempt on the next start.
- Treat a failed force-commit warning as a signal to inspect realtime segment rotation, even though deployment continues.
- Enable compact merge only when the devices table and Pinot cluster are configured for that task.
- Ensure the controller endpoint is reachable before application readiness if startup deployment must complete promptly.
