# Event Deserializers

## Purpose

The Event Deserializers module converts heterogeneous event records consumed by the stream service into the common `DeserializedDebeziumMessage` representation. It is implemented in the `com.openframe.stream.deserializer` package and is registered as a set of Spring components, one component per supported `MessageType`.

The module handles three broad input families:

- Debezium change records from Fleet MDM and other persistence-backed event sources.
- Native OpenFrame RMM execution results for commands and saved scripts.
- Pre-enriched audit records produced by Google Workspace and Microsoft 365 pollers.

Each deserializer extracts a source event type, stable event identity, timestamp, tenant and device context where available, a display message, and structured details. The resulting fields are consumed by downstream stream handlers and event projections rather than exposing source-specific payload shapes to every consumer.

## Architectural Overview

The deserializers are selected by `MessageType`. Most tool-backed records share the `IntegratedToolEventDeserializer` pipeline, while pre-enriched audit events and a few specialized records implement the lower-level `KafkaMessageDeserializer` contract directly.

```mermaid
flowchart LR
    Kafka["Kafka Record"] --> Router["Message Type Router"]
    Router --> Integrated["Integrated Tool Pipeline"]
    Router --> Direct["Direct Deserializer"]
    Integrated --> Fleet["Fleet Events"]
    Integrated --> Mesh["MeshCentral Events"]
    Integrated --> Rmm["RMM Results"]
    Integrated --> OsUpdate["OS Update History"]
    Direct --> Audit["Cloud Audit Events"]
    Direct --> Access["Access And Session Events"]
    Fleet --> Normalized["Deserialized Debezium Message"]
    Mesh --> Normalized
    Rmm --> Normalized
    OsUpdate --> Normalized
    Audit --> Normalized
    Access --> Normalized
```

## Normalized Output

The shared output object carries the fields needed by event storage and stream processing:

| Field | Meaning |
| --- | --- |
| `sourceEventType` | Source-specific operation or category, such as a Fleet activity type or RMM run state. |
| `toolEventId` | Stable source identity used to support idempotent processing. |
| `unifiedEventType` | OpenFrame-wide classification resolved by `EventTypeMapper` or explicit mapping logic. |
| `message` | Human-readable event summary for logs and activity views. |
| `integratedToolType` | The originating integration, derived from the message type for most records. |
| `eventTimestamp` | Source event time when available, otherwise the Debezium processing timestamp. |
| `ingestDay` | UTC calendar day derived from the effective event timestamp. |
| `details` | JSON containing error, result, source details, or enrichment metadata. |
| `tenantId`, `organizationId`, `organizationName` | Multi-tenant and organization context. |
| `agentId`, `machineId`, `userId` | Device, agent, or actor context when the source supplies it. |
| `skipProcessing` and `isVisible` | Downstream routing and presentation controls. |

## Common Processing Flow

The integrated-tool base class performs the standard sequence below. Concrete implementations provide source-specific extraction hooks.

```mermaid
flowchart TD
    Start["Receive Debezium Message"] --> After["Read Payload After Field"]
    After --> Present{"After Row Present?"}
    Present -->|"No"| NullResult["Return No Result"]
    Present -->|"Yes"| Normalize["Convert Source Row To Event Node"]
    Normalize --> Timestamp["Resolve Source Timestamp Or Processing Timestamp"]
    Timestamp --> Identity["Build Stable Tool Event ID"]
    Identity --> Classification["Map Source Type To Unified Event Type"]
    Classification --> Details["Build Error, Result, And Additional Details"]
    Details --> Output["Build Deserialized Debezium Message"]
```

`IntegratedToolEventDeserializer` also provides safe string extraction, UTC day formatting, tenant extraction for Fleet `team_id`, deterministic UUID generation, and fallback content-hash identity generation when a source primary key is missing. Its details builder parses the strings returned by `getError`, `getResult`, and `getDetails`, placing them under `error`, `result`, and `additional_info` respectively.

## Deserializer Inventory

### Integrated Tool Foundation

`IntegratedToolEventDeserializer` is the main template for CDC-backed integrations. Subclasses identify the agent, event type, source identifier, display message, timestamp, tenant, and optional result or error data. It uses the Debezium table or collection name with the source identifier to create a deterministic UUID, making repeated delivery of the same event idempotent.

`RmmResultDeserializer` specializes the template for native command and script results. It extracts execution identity, machine and tenant context, standard output, standard error, exit code, timeout state, failure reason, and event timestamp. It produces separate structured error and result blocks and keeps numeric fields numeric when possible.

### Fleet Events

`FleetEventDeserializer` handles general Fleet MDM activity rows. It reads `activity_type`, `id`, `details`, and `created_at`, maps activity types to readable messages, and uses the Fleet `team_id` as tenant context. If no message mapping exists, the raw details field is used as the message.

`FleetPolicyActivityDeserializer` extends the same Fleet activity behavior for policy changes. It parses policy metadata from the activity details, falls back to `FleetMdmCacheService` when the name is not embedded, and evicts cached policy data for edit and delete events. Policy fields such as query, resolution, platform, criticality, and description are emitted as a result block.

`FleetPolicyMembershipEventDeserializer` represents a policy check for a host. It derives pass or fail from `passes`, creates a composite policy-and-host identifier, and emits policy metadata as a result for passing checks or an error for failures. The event timestamp prefers `updated_at` and falls back to `created_at`.

`FleetQueryResultEventDeserializer` represents scheduled query execution. It resolves query metadata through `FleetMdmCacheService`, reports success or failure in the message, and preserves query output or error text as structured JSON when possible. Non-JSON output is retained as plain text rather than discarded.

`FleetHostSoftwareDeserializer` is intentionally minimal. Host software rows do not carry `team_id`; the downstream `DeviceSoftwareHandler` resolves tenant context from `host_id`. The deserializer selects `after` for normal records and `before` for deletes, then supplies Fleet type and the payload timestamp.

Fleet policy and query deserializers optionally use `ClusterTenantIdResolver`. In a shared cluster, the stamped Fleet team identifier is converted into the canonical tenant identifier before a Fleet API cache lookup. In a per-tenant deployment, the optional resolver is absent and the deployment-scoped client is used.

### MeshCentral Events

`MeshCentralEventDeserializer` handles records that may arrive as an object or as a JSON string. It extracts the node identifier, event type and action, Mongo-style `_id` values, message text, domain, and nested domain identifiers. It also reads Mongo extended JSON timestamps and numeric message identifiers.

The source event type combines `etype` and `action` when both are present. The `SERVER_TIMELINE_STATS` source type is marked for skipped processing. Agent log fields such as `msgid` and `msgArgs` are retained in additional details.

### RMM Execution Results

`CommandResultDeserializer` binds the shared RMM result pipeline to `COMMAND_EXECUTED`. It maps results to the command-finished source type, differentiates cancellation, timeout, and ordinary completion messages, and enriches the result block with the dispatched command input. The input lookup uses tenant, execution, and machine identifiers against `CommandExecutionRepository`.

`ScriptResultDeserializer` binds the same pipeline to `SCRIPT_EXECUTED`. It classifies failures through `ExecutionOutcomeClassifier`, resolves a script or software package name for the display message, and attaches the saved script definition to the result. Sensitive environment variable values are removed before serialization, and identifying fields such as script ID, tenant ID, and content hash are excluded from the logged input.

```mermaid
flowchart TD
    Result["RMM Execution Result"] --> Shared["RMM Result Deserializer"]
    Shared --> Common["Extract Machine, Execution, Output, And Status"]
    Common --> CommandCheck{"Message Type"}
    CommandCheck -->|"Command Executed"| Command["Command Result Deserializer"]
    CommandCheck -->|"Script Executed"| Script["Script Result Deserializer"]
    Command --> CommandRepo["Load Command Input"]
    Script --> ScriptRepo["Load Script Or Package Metadata"]
    ScriptRepo --> Redact["Remove Secret Environment Values"]
    CommandRepo --> Details["Structured Result And Error Details"]
    Redact --> Details
```

### OS Update History

`OsUpdateHistoryEventDeserializer` turns a device-reported install or uninstall record into an RMM log event. It distinguishes install from uninstall and successful from failed outcomes, builds a readable message including the update title and error code, and uses `machineId:entryKey` as the source identity.

The report time is used for the event timestamp so that log retention systems do not reject delayed records. The original installation time is preserved in the details under `installed_at`, alongside identifier, operation, result, and error code.

### Cloud Audit Events

`GoogleWorkspaceAuditEventDeserializer` handles pre-enriched Admin SDK Reports API events. The poller fans out an activity into one Kafka record per event, so the deserializer remains one-to-one. It uses `eventKey`, or the legacy `eventIndex`, with `uniqueQualifier` and `organizationId` to form an organization-safe stable identity. Failure is inferred from event names containing `_FAILURE`; other classifications use `EventTypeMapper` with an `GWS_AUDIT_OTHER` fallback.

The original nested event payload, IP address, and connection metadata are retained in details. The parameter union under the nested event is intentionally passed through unchanged, allowing consumers to handle string, boolean, integer, multi-value, and nested multi-message values according to the Reports API shape.

`Microsoft365AuditEventDeserializer` handles pre-enriched Microsoft Graph directory audit events. It uses `auditId` plus `organizationId` as the stable identity, classifies `failure` and `timeout` results as `M365_AUDIT_FAILURE`, and maps other categories through `EventTypeMapper`. Initiating user, target resources, additional details, and connection metadata are retained. The actor's user principal name is copied to `userId`.

### Access And Remote Session Events

`AccessChangeEventDeserializer` handles access-change rows with explicit validation. It skips records without an `after` row or a valid ISO-8601 `occurredAt` value. Known actions are mapped to unified event types, while unknown actions are retained in the normalized record but marked with `skipProcessing`. The tool event identity combines the access-change ID and organization ID when available, and a controlled subset of source fields is copied into details.

`RemoteSessionAuditEventDeserializer` handles remote-session audit records directly. It derives the event type from the source `eventType`, uses `sessionId:eventType` as the identity, maps the event type to `UnifiedEventType`, and includes session and technician information in details. It also preserves mesh node, machine, tenant, and technician identifiers.

## Data And Dependency Boundaries

The module depends on the following collaborators and shared contracts:

| Dependency | Role |
| --- | --- |
| `KafkaMessageDeserializer` | Common contract used by all concrete components. |
| `DeserializedDebeziumMessage` | Normalized output model passed to downstream stream processing. |
| `MessageType` | Selects the deserializer and supplies integration metadata. |
| `EventTypeMapper` | Converts source event categories to unified event classifications. |
| `FleetActivityTypeMapping` | Provides readable messages for Fleet activity types. |
| `TimestampParser` | Parses ISO-8601 timestamps in Fleet and related records. |
| `FleetMdmCacheService` | Resolves policy and query metadata without embedding all metadata in CDC rows. |
| `ClusterTenantIdResolver` | Translates Fleet team identifiers in shared-cluster deployments. |
| `CommandExecutionRepository` | Loads native command input for result enrichment. |
| `ScriptExecutionRepository` and `ScriptRepository` | Resolve script execution, package, and script metadata. |
| `ExecutionOutcomeClassifier` | Applies the shared success and failure policy to script results. |
| Jackson `ObjectMapper` | Parses source JSON and constructs safe structured details. |

The deserializers do not perform Kafka consumption, persistence, or final routing. Those responsibilities belong to the surrounding stream-service listener, message handlers, enrichment services, and projections. This separation keeps source parsing and normalization local while allowing downstream handlers to operate on a consistent contract.

## Identity And Idempotency

Stable identity is essential because Kafka delivery, poller cursor overlap, and CDC replay can deliver the same logical event more than once. The module uses source-specific strategies:

- Integrated CDC events use a deterministic UUID derived from integration, table or collection, and source ID.
- Missing source IDs use a content hash fallback, which is less desirable and is logged as a warning.
- RMM results combine execution and machine identifiers, with scripts also including script ID.
- OS update history combines machine ID and entry key.
- Cloud audit events add organization ID because one source event can be copied to multiple organizations.
- Remote-session audits combine session ID and event type.
- Access changes append organization ID when present.

When adding a new deserializer, prefer a stable source key over a timestamp or generated random identifier. Include an organization discriminator when the same upstream record can be fanned out across organizations.

## Error And Null Handling

The module uses several deliberate handling policies:

- Integrated deserializers return no result when the Debezium `after` row is absent.
- `AccessChangeEventDeserializer` returns a skipped normalized record for missing rows or invalid event times so the source payload can remain observable without entering normal processing.
- Fleet host software accepts `before` for delete events because the deleted row is absent from `after`.
- Invalid optional JSON in MeshCentral, Fleet details, query output, and query errors is logged and represented as plain text or omitted, depending on the field.
- RMM failures combine stderr, explicit errors, failure reasons, exit codes, and timeout state into a structured error block.
- Audit event timestamp parsing falls back to the Kafka or Debezium processing timestamp when the source timestamp is malformed.
- Script input enrichment never writes secret environment variable values to event details.

## Extension Guidance

To add a new event source:

1. Bind a Spring component to a unique `MessageType`.
2. Choose `IntegratedToolEventDeserializer` when the source follows the standard extraction pipeline. Override only the source-specific hooks.
3. Use a direct `KafkaMessageDeserializer` implementation when the record is pre-enriched or requires a different output policy.
4. Define a stable `getEventToolId` strategy and document any fan-out discriminator.
5. Prefer source timestamps, but retain the processing-time fallback.
6. Return structured JSON from `getError`, `getResult`, and `getDetails` where possible.
7. Keep secrets and credentials out of `details` and result enrichment.
8. Map source categories through the shared event mapping facilities, with an explicit fallback for unknown categories.
9. Verify tenant behavior for both shared-cluster and per-tenant deployments.
10. Ensure the new `MessageType` is routed to this component by the surrounding Kafka message handling configuration.

## Operational Considerations

The most important operational signals are warnings about missing identifiers, invalid timestamps, unresolved Fleet metadata, malformed JSON, and fallback content hashes. These indicate degraded normalization rather than necessarily failed Kafka consumption. Repository lookups and Fleet cache calls are intentionally best effort for display enrichment; the underlying event can still be normalized when metadata is unavailable.

The module is stateless apart from injected repositories and cache services. Its deterministic identity and pure field extraction make replay safe, while enrichment lookups can change the display message or details if referenced metadata is later updated.
