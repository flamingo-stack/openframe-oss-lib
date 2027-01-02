# Deployment Orchestration

The Deployment Orchestration module initializes and reconciles Apache Pinot schemas and table configurations when the Spring application becomes ready. It reads configuration resources from the classpath, resolves environment placeholders, applies safe task and reload policies, communicates with the Pinot controller over HTTP, and retries transient connectivity failures.

The module is implemented by [`PinotConfigInitializer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-pinot-initializer/src/main/java/com/openframe/management/config/pinot/PinotConfigInitializer.java). The initializer receives a collection of `PinotConfig` definitions, so the actual set of deployed tables is supplied by the surrounding Pinot initializer configuration rather than hard-coded in this class.

## Purpose and Responsibilities

Deployment Orchestration is a startup-time control loop for Pinot configuration. Its responsibilities are to:

- Wait for `ApplicationReadyEvent` before modifying the Pinot controller.
- Stop immediately when Pinot configuration deployment is disabled.
- Load schema, realtime-table, and optional offline-table JSON resources from `classpath:pinot/config/`.
- Resolve required Spring environment placeholders before parsing or sending configuration.
- Create or update schemas and tables through the Pinot controller API.
- Compare schema columns and reload-sensitive table settings with the controller's stored state.
- Trigger segment reloads only when the configured reload policy determines that one is necessary.
- Prevent `UpsertCompactMergeTask` from being deployed unless explicitly enabled.
- Stamp a deterministic SHA-256 reload hash after a successful reload, allowing later starts to skip unchanged reloads.
- Commit consuming realtime segments when schema columns change, so new columns become active for newly written data.
- Isolate failures per table during the startup pass and report all failed table names together.

## Architectural Context

The module sits between Spring Boot startup, classpath configuration resources, and the Pinot controller. `PinotConfig` objects describe which resources belong to each table; `ResourceLoader` and `Environment` turn those descriptions into resolved JSON; `RestTemplate` performs controller operations; and `ObjectMapper` provides structural comparison, normalization, and response parsing.

```mermaid
flowchart LR
    SpringApp["Spring Boot Application"] -->|"ApplicationReadyEvent"| Initializer["PinotConfigInitializer"]
    ConfigBeans["PinotConfig Definitions"] --> Initializer
    Resources["Classpath Pinot JSON"] -->|"Load and resolve placeholders"| Initializer
    Initializer -->|"HTTP JSON API"| Controller["Pinot Controller"]
    Controller --> Schemas["Schemas"]
    Controller --> Tables["Realtime and Offline Tables"]
    Controller --> Reloads["Segment Reload Jobs"]
```

The initializer is a Spring `@Configuration` component. Spring uses the public constructor to inject a `ResourceLoader`, an `Environment`, and the list of `PinotConfig` definitions. The constructor creates a default `RestTemplate` for controller communication. A package-private constructor accepts a `RestTemplate`, which supports isolated testing of HTTP behavior.

## Startup Lifecycle

The public `init()` method is registered for `ApplicationReadyEvent`. Deployment is table-oriented: one table failure is logged and collected while the remaining table definitions continue through the same startup pass.

```mermaid
flowchart TD
    Ready["Application Ready"] --> Enabled{"Pinot Configuration Enabled?"}
    Enabled -->|"No"| Skip["Log Disabled and Return"]
    Enabled -->|"Yes"| Iterate["Iterate Over PinotConfig Definitions"]
    Iterate --> Deploy["Deploy One Table"]
    Deploy --> Outcome{"Deployment Succeeds?"}
    Outcome -->|"Yes"| More{"More Tables?"}
    Outcome -->|"No"| Record["Record Table Failure and Continue"]
    Record --> More
    More -->|"Yes"| Deploy
    More -->|"No"| Summary["Log Success or Failed Table Summary"]
```

A failed table does not abort the loop over other tables. However, the method does not throw the collected failures after the loop; operational visibility is provided through error logs that identify the affected tables and preserve the preceding stack traces.

## Per-Table Deployment Flow

For every `PinotConfig`, `deployPinotConfig` performs comparison before deployment, then applies schema and table resources in a controlled order.

```mermaid
sequenceDiagram
    participant App as Spring Application
    participant Init as PinotConfigInitializer
    participant Files as Classpath Resources
    participant Pinot as Pinot Controller
    participant Job as Reload Job

    App->>Init: Publish ApplicationReadyEvent
    Init->>Files: Load schema and table JSON
    Files-->>Init: Resource contents
    Init->>Init: Resolve required placeholders
    Init->>Pinot: Read stored schema
    Pinot-->>Init: Existing schema or not found
    Init->>Pinot: Read stored table configuration
    Pinot-->>Init: Existing table or not found
    Init->>Pinot: POST schema
    Pinot-->>Init: Schema response
    Init->>Pinot: PUT table configuration
    Pinot-->>Init: Updated or created table
    alt Reload required
        Init->>Pinot: POST segment reload
        Pinot-->>Init: Reload job response
        Init->>Job: Poll reload status when configured
        Job-->>Init: Completed or failed status
        Init->>Pinot: Stamp reload hash after success
    else Reload not required
        Init->>Init: Keep stored hash and skip reload
    end
```

The effective order is:

1. Load and resolve the schema and realtime table resources.
2. Remove the compact-merge task when `pinot.tables.devices.compact-merge.enabled` is false.
3. Compare schema columns with the stored schema.
4. Compute the reload hash from reload-sensitive table settings.
5. Compare the computed hash with the stored table metadata.
6. Deploy the schema.
7. Deploy the realtime table configuration without the hash when a reload is about to start, or with the hash when no reload is needed.
8. Deploy the optional offline table configuration.
9. Trigger a segment reload when required.
10. Stamp the hash immediately or asynchronously after reload completion, depending on configuration.
11. Force a commit of consuming realtime segments when schema columns changed.

## Resource Loading and Placeholder Resolution

Configuration paths in `PinotConfig` are interpreted relative to `classpath:pinot/config/`. A missing resource raises an `IOException`, preventing an incomplete configuration from being sent to Pinot. Resource streams are closed automatically after their contents are read.

The entire resource text is passed through `Environment.resolveRequiredPlaceholders`. This means unresolved placeholders fail deployment instead of silently producing invalid controller requests. Placeholder resolution occurs before JSON parsing, comparison, hashing, and HTTP submission, so the deployed configuration reflects the active environment.

## Schema Deployment

Schema deployment uses the Pinot controller endpoint:

```text
POST http://{pinot-controller}/schemas
```

Before sending the request, the initializer parses the JSON to catch malformed configuration. The request uses `application/json` for content and accepts JSON responses. A successful deployment requires HTTP `200 OK`; any other response is treated as a failure.

Before deployment, `columnsChange` compares the desired schema with the stored schema. The comparison intentionally considers only field identity and shape across:

- `dimensionFieldSpecs`
- `metricFieldSpecs`
- `dateTimeFieldSpecs`
- `complexFieldSpecs`

Each field is represented by its name and data type. Multi-value fields are represented with an array suffix. Field ordering does not affect the comparison because the fields are collected into a sorted map.

A missing stored schema is treated as no column change because no historical segment could have been built against that schema. If the stored schema cannot be read or compared, the initializer conservatively treats the schema as changed.

## Table Creation and Update

Table deployment derives a controller table name from the base `tableName` and `tableType` in the JSON:

- `REALTIME` becomes `{tableName}_REALTIME`.
- Any other table type becomes `{tableName}_OFFLINE`.

The initializer first attempts:

```text
PUT http://{pinot-controller}/tables/{table-name-with-type}
```

If Pinot returns `404 Not Found`, it falls back to:

```text
POST http://{pinot-controller}/tables
```

A successful update or creation requires HTTP `200 OK`. An offline configuration, when present, is deployed through the same update-or-create logic after the realtime configuration.

## Reload Decision Model

Segment reloads are expensive because they rebuild persisted segments. The initializer therefore hashes only configuration that changes how segment data is built. The hash input contains:

- `tableIndexConfig`, excluding `streamConfigs`.
- `fieldConfigList`.
- `ingestionConfig.transformConfigs`.

The normalized JSON is serialized and hashed with SHA-256. The resulting hexadecimal digest is stored at:

```text
metadata.customConfigs.openframe.reloadHash
```

The reload policy is controlled by `pinot.config.reload-on-change.enabled`:

- `false`: every startup requests a reload, preserving the earlier always-reload behavior.
- `true`: a reload occurs only when schema columns changed or the computed reload hash differs from the stored hash.

A table that does not yet exist is treated as unchanged for hash comparison because it has no persisted segments to rebuild. A stored table with no hash, or a stored configuration that cannot be compared, is treated as changed so it receives one corrective reload.

```mermaid
flowchart TD
    Start["Resolved Table Configuration"] --> Hash["Compute Reload-Sensitive SHA-256 Hash"]
    Hash --> Compare["Compare With Stored Metadata Hash"]
    Schema["Compare Schema Columns"] --> Decision{"Reload On Change Enabled?"}
    Compare --> Decision
    Decision -->|"No"| Reload["Reload Segments"]
    Decision -->|"Yes, Schema Changed"| Reload
    Decision -->|"Yes, Hash Changed"| Reload
    Decision -->|"Yes, Both Unchanged"| NoReload["Skip Segment Reload"]
    Reload --> Unstamped["Deploy Config Without Hash"]
    Unstamped --> Trigger["Trigger Reload Job"]
    Trigger --> Complete{"Reload Complete Without Failures?"}
    Complete -->|"Yes"| Stamp["Stamp Hash"]
    Complete -->|"No or Timeout"| RetryNext["Leave Hash Unstamped for Next Startup"]
```

The realtime configuration is deliberately deployed without the hash before a reload. If the reload fails, the absence of the hash ensures that a future startup will retry it. When no reload is required, the stamped configuration is deployed directly.

## Segment Reload and Hash Stamping

A reload is requested through:

```text
POST http://{pinot-controller}/segments/{table-name-with-type}/reload
```

Pinot may return a per-table `reloadJobId` nested inside a JSON string in the response's `status` field. The initializer extracts that identifier as follows:

1. Parse the outer response.
2. Read `status` as a JSON string.
3. Parse the nested per-table map.
4. Read the table's `reloadJobId`.

The controller can report three meaningful outcomes:

- An empty job identifier means there are no segments to reload, so the operation is considered complete.
- A non-empty job identifier starts status polling when reload-on-change mode is enabled.
- A missing job identifier leaves the hash unstamped, causing a later startup to retry.

When asynchronous waiting is enabled, the waiter polls:

```text
GET http://{pinot-controller}/segments/segmentReloadStatus/{job-id}
```

Reload completion requires a non-negative total segment count, successful segments greater than or equal to the total, and zero failed server calls. Any failure count, polling timeout, missing job identifier, or status-read problem leaves the hash unstamped. The polling task runs on a virtual thread named `pinot-reload-wait`, keeping the startup thread available while readiness remains governed by Spring event processing.

After a successful reload, the initializer reads the currently stored table configuration, adds the new hash under `metadata.customConfigs`, and updates only that current configuration. This protects a newer startup's table settings from being replaced by an older asynchronous stamping task.

## Realtime Schema Evolution

A realtime consuming segment keeps the schema it had when it started. A segment reload affects completed segments, but it does not retroactively change the active consuming segment. When schema columns change, the initializer therefore attempts:

```text
POST http://{pinot-controller}/{table-name}/forceCommit
```

This operation is best effort. A failed force commit is logged as a warning and does not fail the deployment, because the next consuming segment can still begin using the new columns.

The force-commit request is made only for tables whose `tableType` is `REALTIME`. Offline tables do not use this path.

## Compact-Merge Task Policy

The `withEnabledTasks` method controls the `UpsertCompactMergeTask` entry in:

```text
task.taskTypeConfigsMap
```

When `pinot.tables.devices.compact-merge.enabled` is true, the table configuration is sent unchanged. When it is false, the initializer removes that task before deployment. This allows the controller to stop managing the task on subsequent configuration updates without changing the source JSON resource.

If the task map or task entry is absent, the table configuration is left unchanged.

## Retry and Failure Handling

All controller operations that are wrapped by `deployWithRetry` retry `ResourceAccessException`, which represents connectivity or resource-access failures. The defaults are:

| Setting | Default | Behavior |
| --- | ---: | --- |
| `pinot.config.enabled` | `true` | Enables startup deployment. |
| `pinot.config.retry.max-attempts` | `5` | Maximum attempts for retryable operations. |
| `pinot.config.retry.delay-ms` | `5000` | Delay between retry attempts. |
| `pinot.config.reload-on-change.enabled` | `false` | Enables hash- and schema-aware reload suppression. |
| `pinot.tables.devices.compact-merge.enabled` | `false` | Retains the compact-merge task when enabled. |
| `pinot.config.reload-wait.timeout-ms` | `600000` | Maximum asynchronous reload wait time. |
| `pinot.config.reload-wait.poll-ms` | `5000` | Delay between reload status polls. |

Non-connectivity exceptions are treated as non-retryable and fail the current operation immediately. Interrupted retry or polling sleeps restore the thread interrupt flag before raising an error.

A `404 Not Found` has operation-specific behavior:

- A missing schema is treated as having no column change.
- A missing table during update triggers table creation.
- A missing segment set during reload is treated as nothing to reload.

Other HTTP errors and malformed responses are surfaced as deployment failures or conservative comparison changes, depending on the operation.

## Configuration Contract

The initializer requires the following injected or configured values:

| Value | Source | Use |
| --- | --- | --- |
| Pinot controller URL | `pinot.controller.url` | Host and port used to construct controller endpoints. |
| Deployment enabled flag | `pinot.config.enabled` | Enables or disables the startup pass. |
| Retry limits | `pinot.config.retry.max-attempts`, `pinot.config.retry.delay-ms` | Controls transient controller retries. |
| Reload policy | `pinot.config.reload-on-change.enabled` | Selects unconditional or change-aware segment reloads. |
| Compact-merge policy | `pinot.tables.devices.compact-merge.enabled` | Controls removal of the compact-merge task. |
| Reload wait policy | `pinot.config.reload-wait.timeout-ms`, `pinot.config.reload-wait.poll-ms` | Controls asynchronous reload monitoring. |
| Table definitions | Injected `List<PinotConfig>` | Identifies schema, realtime, and optional offline resources. |

The class expects each JSON resource to include the fields needed to identify its schema or table. In particular, table comparison and endpoint construction require `tableName` and `tableType`.

## Operational Observability

Logs identify the controller target, table name, comparison result, deployment phase, retry attempt, reload job, completion status, and final per-table outcome. Important signals include:

- `Pinot configuration deployment is disabled`: startup deployment was intentionally skipped.
- `columns changed` or `indexes changed`: the next deployment may reload segments.
- `hash left unstamped`: a later startup will retry the reload.
- `reload job ... failed`: one or more segments failed to rebuild.
- `Affected tables may be missing, stale, or rejected`: at least one table failed during the startup pass.

Because asynchronous hash stamping can continue after the initial table deployment call returns, operators should inspect reload status and subsequent startup behavior when a hash remains absent.

## Design Invariants

The implementation preserves several safety properties:

1. **No silent placeholder substitution:** required environment placeholders must resolve.
2. **No premature success marker:** a reload hash is not stamped before the reload is known to have completed, unless the legacy unconditional mode intentionally stamps immediately.
3. **Retryable transport failures are retried:** transient resource-access failures receive bounded retries.
4. **Comparison failures are conservative:** inability to compare stored schema or table state generally results in a reload rather than suppressing one.
5. **Current configuration is protected:** asynchronous stamping starts from the controller's current table configuration and changes only the hash metadata.
6. **Per-table isolation:** one table's failure does not prevent other configured tables from being attempted.
7. **Schema evolution is accounted for:** changed columns trigger both historical segment reload consideration and a best-effort realtime consuming-segment commit.

## Source Reference

The complete implementation and the authoritative endpoint behavior are available in [`PinotConfigInitializer.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-pinot-initializer/src/main/java/com/openframe/management/config/pinot/PinotConfigInitializer.java).
