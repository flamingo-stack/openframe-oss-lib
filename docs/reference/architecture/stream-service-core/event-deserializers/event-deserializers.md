# Event Deserializers

The Event Deserializers module converts Kafka records into the normalized `DeserializedDebeziumMessage` representation consumed by the stream-processing pipeline. It is part of the Stream Service Core and covers Fleet MDM activity, RMM execution results, operating-system update history, remote-session audits, identity and SaaS audit events, and access-change events.

The module is intentionally split between two deserialization styles:

- `IntegratedToolEventDeserializer` provides the shared CDC-oriented pipeline for tool events whose payloads can be mapped through overridable field extractors.
- Direct `KafkaMessageDeserializer` implementations handle event shapes that need custom identifiers, pre-enriched tenant data, strict timestamp handling, or specialized output fields.

All classes are Spring components. The Kafka listener selects a deserializer by `MessageType`, and downstream handlers receive the normalized message rather than source-specific JSON structures.

## Module Position in the Stream Pipeline

```mermaid
flowchart LR
    Source["Kafka source record"] --> Listener["JsonKafkaListener"]
    Listener --> Selector["MessageType selection"]
    Selector --> Integrated["Integrated tool deserializers"]
    Selector --> Direct["Direct event deserializers"]
    Integrated --> Normalized["DeserializedDebeziumMessage"]
    Direct --> Normalized
    Normalized --> Mapping["Unified event mapping"]
    Normalized --> Handlers["Stream handlers and event sinks"]
```

The deserializers do not publish records themselves. They establish the canonical event envelope used by event handlers, log storage, Pinot projections, RMM write-back, and other stream destinations.

## Core Responsibilities

### Source Normalization

Each implementation extracts source-specific fields such as tenant, agent or machine, source event type, source identifier, user, message, timestamp, result, error, and supplemental details. The output preserves the original `after` JSON in `debeziumMessage` where appropriate while also exposing normalized fields for indexing and routing.

### Deterministic Identity

The shared base class creates a deterministic UUID from an event identity composed of the integrated tool, source table or collection, and source event identifier. If a source identifier is missing, it uses a content-hash fallback. Specialized deserializers construct source-aware IDs before storing them in the normalized envelope. These rules support replay-safe upserts.

### Event Classification

Source event names are mapped to `UnifiedEventType` through `EventTypeMapper` where a mapping exists. Specialized implementations add explicit failure classification for Microsoft 365, Google Workspace, RMM results, OS updates, and policy membership checks.

### Details and Outcome Preservation

The shared implementation builds a details object with up to three sections:

- `error` for failures, timeouts, stderr, or source error payloads.
- `result` for stdout, query output, command metadata, script metadata, or successful policy data.
- `additional_info` for source-specific fields that do not belong to either outcome section.

Individual implementations retain JSON values when possible and fall back to strings when a source field is malformed or not encoded as JSON.

## Shared Deserialization Contract

### Integrated Tool Base Class

`IntegratedToolEventDeserializer` defines the template used by Fleet, MeshCentral, OS update, and RMM result implementations.

1. Read the Debezium `after` object.
2. Return no normalized record for a missing or null `after` object.
3. Optionally transform the raw object with `toEventNode`.
4. Resolve the source event timestamp, falling back to the Debezium processing timestamp.
5. Extract source type, source message ID, agent, tenant, source tool ID, and user-facing message.
6. Build deterministic identity and map the source event to `UnifiedEventType`.
7. Combine error, result, and additional details into one JSON document.
8. Set visibility and skip-processing flags.

The base class formats `ingestDay` in UTC as `yyyy-MM-dd`, reads either a relational `table` or MongoDB `collection` from Debezium source metadata, and uses `eventsToSkip` and `eventsInvisible` lists supplied by subclasses.

### Normalized Fields

| Field | Purpose |
| --- | --- |
| `payload` | Original Debezium payload, retained for downstream consumers. |
| `agentId` | Tool agent or device identifier when the event is device-scoped. |
| `machineId` | Machine identifier for events that distinguish it from an agent. |
| `tenantId` | Canonical tenant or source tenant discriminator. |
| `sourceEventType` | Original or derived source event name. |
| `toolEventId` | Stable source-level identity before deterministic UUID conversion where applicable. |
| `unifiedEventType` | Platform-wide event classification. |
| `message` | Human-readable summary. |
| `integratedToolType` | Originating integration, such as Fleet or RMM. |
| `debeziumMessage` | Serialized source event body. |
| `details` | Structured error, result, and supplementary event information. |
| `eventTimestamp` | Source event time, or processing time when unavailable. |
| `ingestDay` | UTC calendar day derived from `eventTimestamp`. |
| `skipProcessing` | Indicates that the event should not continue through normal processing. |
| `isVisible` | Controls whether the event is exposed to normal event views. |

## Deserializer Inventory

| Deserializer | Message type | Source or responsibility |
| --- | --- | --- |
| `AccessChangeEventDeserializer` | `ACCESS_CHANGE_EVENT` | Identity profile creation and directory account link changes. |
| `CommandResultDeserializer` | `COMMAND_EXECUTED` | Native OpenFrame command results and command input enrichment. |
| `FleetEventDeserializer` | `FLEET_MDM_EVENT` | General Fleet activity rows. |
| `FleetHostSoftwareDeserializer` | `FLEET_MDM_HOST_SOFTWARE_EVENT` | Fleet host software CDC rows, including deletes. |
| `FleetPolicyActivityDeserializer` | `FLEET_MDM_POLICY_ACTIVITY_EVENT` | Fleet policy CRUD activity and policy metadata. |
| `FleetPolicyMembershipEventDeserializer` | `FLEET_MDM_POLICY_MEMBERSHIP_EVENT` | Policy pass or fail status for a host. |
| `FleetQueryResultEventDeserializer` | `FLEET_MDM_QUERY_RESULT_EVENT` | Scheduled query results and query metadata. |
| `GoogleWorkspaceAuditEventDeserializer` | `GOOGLE_WORKSPACE_AUDIT_EVENT` | Google Workspace Admin SDK audit events. |
| `MeshCentralEventDeserializer` | `MESHCENTRAL_EVENT` | MeshCentral event documents, including nested JSON payloads. |
| `Microsoft365AuditEventDeserializer` | `MICROSOFT_365_AUDIT_EVENT` | Microsoft Graph Entra directory audit events. |
| `OsUpdateHistoryEventDeserializer` | `OS_UPDATE_HISTORY_EVENT` | Device-reported update install and uninstall history. |
| `RemoteSessionAuditEventDeserializer` | `REMOTE_SESSION_AUDIT_EVENT` | Remote-session lifecycle audit records. |
| `ScriptResultDeserializer` | `SCRIPT_EXECUTED` | Saved-script results and sanitized script input enrichment. |

## Fleet Event Deserializers

### General Fleet Activity

`FleetEventDeserializer` maps `activity_type` to a human-readable message through `FleetActivityTypeMapping`. It uses `id` as the tool event identifier, `created_at` as the source timestamp, and `details` as both the fallback message and supplemental details. Tenant data is read from the Fleet-fork `team_id` field. An explicit `agentId` is preferred when present.

### Host Software Changes

`FleetHostSoftwareDeserializer` is deliberately minimal because `host_software` and `host_software_windows_details` do not carry `team_id`. It accepts the `after` row for normal CDC records and the `before` row for delete records, stamps the event as Fleet, and preserves the Debezium timestamp. `DeviceSoftwareHandler` resolves tenant context from `host_id` later in the pipeline.

### Policy Activity

`FleetPolicyActivityDeserializer` handles policy creation, edits, and deletion activity. It extracts `policy_id` from the JSON-encoded `details` field, resolves policy metadata through `FleetMdmCacheService`, and appends the policy name to the mapped activity message when available. For `edited_policy` and `deleted_policy`, it evicts the cached policy before looking it up again.

In shared-cluster deployments, `team_id` is translated to the canonical tenant through the optional `ClusterTenantIdResolver` before Fleet API lookups. The serialized result can contain policy name, query, resolution, description, platform, and criticality.

### Policy Membership

`FleetPolicyMembershipEventDeserializer` derives pass or fail from the `passes` field. Its source event type is `POLICY_MEMBERSHIP_PASS` or `POLICY_MEMBERSHIP_FAIL`, and its tool ID combines `policy_id` and `host_id`. A passing event stores policy details as `result`; a failing event stores the same information as `error`. Policy names and metadata are resolved through the Fleet cache with shared-cluster tenant scoping.

### Query Results

`FleetQueryResultEventDeserializer` represents scheduled query execution with the fixed source type `EXECUTE_SCHEDULED_QUERY`. It uses `host_id` as the agent and `id` as the source event identifier. Query metadata is resolved using `query_id` and can provide the query name for messages and SQL for result or error details.

The `data` field is parsed as JSON when possible and otherwise retained as text under `result.output`. The `error` field follows the same rule under `error.output`. Missing or deleted query metadata does not prevent the event from being emitted.

## RMM Result Deserializers

`RmmResultDeserializer` centralizes parsing for native command and saved-script results. It extracts tenant and machine identifiers, creates an execution-plus-machine identity, and uses `eventTimestamp` when available. Standard result fields include stdout, exit code, and execution duration. Standard error fields include stderr, explicit error text, failure reason, exit code, and timeout state.

The `ExecutionOutcomeClassifier` used by `ScriptResultDeserializer` determines whether a result is successful. This avoids treating only a non-zero exit code as failure when timeout or agent-reported failure state also matters.

### Command Results

`CommandResultDeserializer` binds the shared behavior to `COMMAND_EXECUTED` and always maps the source event to `CMD_RUN_FINISHED`. It enriches the result with the dispatched command, shell, privilege level, and timeout seconds by looking up `CommandExecution` using `(tenantId, executionId, machineId)`.

Command events feed both generic event-log and Pinot destinations and command-specific Mongo write-back. The deserializer does not perform destination routing; downstream handlers correlate command execution records themselves.

### Script Results

`ScriptResultDeserializer` binds the shared behavior to `SCRIPT_EXECUTED`, deriving `SCRIPT_RUN_FINISHED` or `SCRIPT_RUN_FAILED`. Its identity combines execution ID, machine ID, and script ID. It enriches the result with the saved script document and can produce software-install or software-update messages from the associated execution row.

Secret environment-variable values are removed before the script document is written to event details. Script identifiers, tenant ID, and content hash are also excluded from the embedded input document. This is a deliberate data-protection boundary: execution logs retain useful input context without copying secret values.

## SaaS and Identity Audit Events

### Google Workspace

`GoogleWorkspaceAuditEventDeserializer` handles pre-enriched, poller-produced records rather than ordinary CDC rows. The poller fans out each Reports API activity into one Kafka record per event. The deserializer uses `activityTime` when valid, falls back to the Kafka processing timestamp, and builds an organization-scoped ID from `uniqueQualifier`, `eventKey` or `eventIndex`, and `organizationId`.

Failure is inferred from an event name containing `_FAILURE`. Other event types are mapped through `EventTypeMapper`, with unmapped events classified as `GWS_AUDIT_OTHER`. Details preserve the nested raw `event`, IP address, and multi-connection identifiers. The Reports API parameter union is intentionally passed through without assuming every value is stored under `value`; consumers must account for boolean, integer, multi-value, and nested multi-message values.

### Microsoft 365

`Microsoft365AuditEventDeserializer` handles pre-enriched Microsoft Graph directory audit records. It uses `activityDateTime` when parseable, preserves the Graph category as the source type, and creates an organization-scoped ID from `auditId` and `organizationId`. Results of `failure` and `timeout` become `M365_AUDIT_FAILURE`; unmapped categories become `M365_AUDIT_OTHER`.

Details retain `initiatedBy`, `targetResources`, `additionalDetails`, and connection metadata. The initiating user's `userPrincipalName` is exposed as the normalized user ID.

### Access Changes

`AccessChangeEventDeserializer` handles identity profile and directory account changes with explicit validation. Null rows, missing timestamps, and invalid timestamps are skipped. Known actions map to identity-specific unified event types; unknown actions are retained with `UNKNOWN` classification but marked `skipProcessing`.

The tool ID combines `accessChangeId` and `organizationId` when both exist. Readable messages distinguish profile creation, verified-email account linking, synchronization-based linking, and unlinking. Selected source fields are copied into a compact details object, while tenant and organization metadata are preserved directly in the normalized message.

## MeshCentral and Device Lifecycle Events

### MeshCentral

`MeshCentralEventDeserializer` supports source payloads represented either as JSON objects or as JSON-encoded strings. It combines `etype` and `action` into the source event type when both are present, extracts Mongo-style IDs from either `_id.$oid` or scalar `_id`, and reads the tenant from `domain`.

The source timestamp is taken from `time.$date`. `msgid` is passed to event-type mapping when it is an exact integer. `msgid` and `msgArgs` are retained as agent-log details. Server timeline statistics are marked to skip processing, while remaining events remain visible.

### OS Update History

`OsUpdateHistoryEventDeserializer` models one install or uninstall operation as a log event. It identifies the source operation from `operation` and success from `result`, producing separate source types for installed, install failed, uninstalled, and uninstall failed outcomes. The source timestamp is `installedAt`, representing when the device performed the operation rather than when it reported it.

The event identity combines `machineId` and `entryKey`, making repeated publication of the same update history row idempotent. Details retain the update identifier, operation, result, and error code.

### Remote Sessions

`RemoteSessionAuditEventDeserializer` directly maps a session audit row. It requires an event type, session ID, technician identity, and parseable `occurredAt` timestamp. The tool ID combines session ID and event type, while the unified event type is resolved from the event type enum. It exposes the Mesh node as `agentId`, the machine separately, and the technician ID as the normalized user ID.

## Access Change and Audit Data Flow

```mermaid
flowchart TD
    Record["Kafka record"] --> Payload["Debezium payload"]
    Payload --> Shape{{"Source shape"}}
    Shape --> Fleet["Fleet CDC row"]
    Shape --> Rmm["RMM execution result"]
    Shape --> Audit["Pre-enriched audit event"]
    Shape --> Session["Remote session or access audit"]
    Fleet --> Common["Common field extraction"]
    Rmm --> Outcome["Outcome and detail extraction"]
    Audit --> Organization["Organization-scoped identity"]
    Session --> Explicit["Explicit event mapping"]
    Common --> Envelope["Normalized event envelope"]
    Outcome --> Envelope
    Organization --> Envelope
    Explicit --> Envelope
    Envelope --> Downstream["Handlers and storage"]
```

## Failure, Null, and Fallback Behavior

- Integrated tool deserializers return no record when `after` is null.
- Fleet host software checks `after` first and uses `before` for deletes.
- Access-change events explicitly emit a skipped envelope for missing rows or invalid timestamps.
- Google Workspace and Microsoft 365 fall back from source timestamps to the Debezium processing timestamp.
- MeshCentral accepts object and string JSON forms and logs parse failures without inventing source fields.
- Query, policy, script, and command enrichment is best effort. Missing repository or cache data does not prevent the base event from being emitted.
- Malformed result and error JSON is retained as text rather than discarded where the implementation supports that fallback.
- Source-specific failures are represented in normalized event types and structured details; they are not generally thrown as deserialization exceptions.

## Security and Data-Quality Considerations

- Script secret environment-variable values are removed before script input is embedded in event details.
- Tenant context is taken from source data for shared Fleet rows and resolved through `ClusterTenantIdResolver` when a Fleet API lookup requires canonical tenant scoping.
- Organization suffixes on SaaS audit IDs prevent records from different linked organizations from overwriting one another.
- Deterministic IDs and composite source keys make replay and poller overlap safe.
- Timestamp parsing is explicit and UTC-based for ingest-day derivation.
- Consumers should treat `details` as structured JSON, but must tolerate source values stored as strings when the source payload is not valid JSON.

## Extension Guidelines

When adding a deserializer:

1. Bind exactly one `MessageType` through `getType()`.
2. Prefer `IntegratedToolEventDeserializer` when the source is a normal Debezium `after` row and can use the common envelope.
3. Use a direct implementation when the source is pre-enriched, has a nonstandard identity rule, or requires strict validation.
4. Define a stable source tool ID before deterministic UUID generation.
5. Prefer source timestamps and document processing-time fallback behavior.
6. Map source event types through `EventTypeMapper` or an explicit, documented mapping.
7. Keep error and result data structured, but provide safe text fallbacks for malformed JSON.
8. Avoid copying secrets or sensitive source payloads into derived details.
9. Preserve tenant and organization boundaries in composite IDs and external cache lookups.
10. Add tests for null rows, malformed timestamps, missing identifiers, replay identity, failure classification, and enrichment misses.

## Component Source Files

The implementation files are in the Stream Service Core source tree:

- [IntegratedToolEventDeserializer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/deserializer/IntegratedToolEventDeserializer.java)
- [RmmResultDeserializer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/deserializer/RmmResultDeserializer.java)
- [FleetEventDeserializer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/deserializer/FleetEventDeserializer.java)
- [ScriptResultDeserializer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/deserializer/ScriptResultDeserializer.java)
- [CommandResultDeserializer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/deserializer/CommandResultDeserializer.java)
