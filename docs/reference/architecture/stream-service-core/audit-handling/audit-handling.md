# Audit Handling

## Overview

The Audit Handling module is the audit boundary for the stream service's integrated-tool events. It adapts deserialized Debezium messages and their enrichment data to the stream audit pipeline, while also defining the lookup contract used to associate remote sessions with audit records.

The module is intentionally small and coordination-focused:

- `ToolEventAuditHandler` registers an audit destination for common stream events and delegates recording to `StreamAudit`.
- `RemoteSessionLookup` defines tenant-, machine-, relay-, and time-based lookup operations for remote-session audit identifiers.
- `ToolRows` provides package-local JSON normalization and common audit-detail helpers for tool-event processors.

The implementation is activated as part of the stream service. Tool-event audit handling is conditional and is only registered when the `openframe.audit.enabled` property is set to `true`.

## Architecture Overview

```mermaid
flowchart LR
    Debezium["Deserialized Debezium Message"] --> Handler["Tool Event Audit Handler"]
    Enriched["Integrated Tool Enriched Data"] --> Handler
    Handler --> StreamAudit["Stream Audit"]
    StreamAudit --> ToolEvents["Fleet or Mesh Audit Event Builder"]
    ToolEvents --> Recorder["Audit Recorder"]
    Recorder --> AuditDestination["Audit Destination"]
    SessionConsumer["Remote Session Consumer"] --> SessionLookup["Remote Session Lookup"]
    SessionLookup --> SessionIdentifiers["Remote Session Audit Identifiers"]
```

`ToolEventAuditHandler` is the stream-facing adapter. It receives the message and enrichment pair supplied by the generic message-handler pipeline, then passes both values to `StreamAudit`. `StreamAudit` selects the event builder for the integrated tool, creates one or more audit events, derives actor and parent-event context, and records each event through the audit recorder.

`RemoteSessionLookup` is a separate contract in the same package. It does not perform persistence itself; an implementation can resolve a remote session by relay identity or identify the session active for a machine at a particular instant.

## Processing Flow

```mermaid
flowchart TD
    Start["Incoming Integrated Tool Event"] --> Enabled{{"Audit Enabled?"}}
    Enabled -->|"No"| Disabled["Handler Not Registered"]
    Enabled -->|"Yes"| Dispatch["Message Handler Dispatch"]
    Dispatch --> Validate["Stream Audit Validates Tenant"]
    Validate --> MissingTenant{{"Tenant Present?"}}
    MissingTenant -->|"No"| Skip["Warn and Skip Audit Recording"]
    MissingTenant -->|"Yes"| Select["Select Fleet or Mesh Event Builder"]
    Select --> Build["Build Tool Audit Events"]
    Build --> Context["Build Actor and Parent Context"]
    Context --> Record["Record Each Audit Entry"]
    Record --> Complete["Audit Processing Complete"]
```

## Components

### Tool Event Audit Handler

`ToolEventAuditHandler` is a Spring component implementing the generic `MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData>` contract.

Its behavior is defined by three methods:

- `getType()` returns `EventHandlerType.COMMON_TYPE`, identifying the common event-handler category.
- `getDestination()` returns `Destination.KAFKA_AUDIT`, routing the handler to the Kafka audit destination.
- `handle(...)` delegates to `StreamAudit.recordToolEvents(...)` without transforming the message or enrichment object.

The class uses constructor injection through Lombok's required-arguments support. The `@ConditionalOnProperty` annotation prevents the component from being created unless `openframe.audit.enabled=true`. This makes audit emission an explicit deployment configuration choice rather than an unconditional side effect of stream processing.

Source: [ToolEventAuditHandler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/audit/ToolEventAuditHandler.java)

### Remote Session Lookup

`RemoteSessionLookup` is a lookup interface for remote-session correlation. It exposes two operations:

- `findByRelayId(String tenantId, String machineId, String relayId)` finds identifiers using the tenant, machine, and relay dimensions.
- `findByMachineIdAndTime(String tenantId, String machineId, Instant at)` finds the session associated with a machine at a specific point in time.

Both methods return `Optional<RemoteSessionAuditIds>`, so an absent session is represented explicitly and callers do not need to interpret `null`. The `Instant` parameter makes time-sensitive correlation precise and timezone-independent.

The returned `RemoteSessionAuditIds` value contains the audit-session identifier, the start event identifier, the start root-event identifier, and the technician identifier. Together these fields allow downstream event construction to preserve session identity and event ancestry.

Source: [RemoteSessionLookup.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/audit/RemoteSessionLookup.java)

### Tool Rows

`ToolRows` is a package-local utility class implemented with Lombok's utility-class pattern. It centralizes conversion rules used while translating tool payloads into audit details.

Its helpers provide the following behavior:

- `parse(ObjectMapper, String)` parses JSON text and unwraps a JSON string that itself contains serialized JSON. This supports payloads that arrive either as an object or as a double-encoded object.
- `text(JsonNode, String)` and `text(JsonNode)` extract non-empty scalar text. Null, missing, non-value, and whitespace-only values become `null`.
- `plain(JsonNode)` converts arrays to Java lists and scalar JSON values to Java primitives or strings.
- `scalar(JsonNode)` preserves booleans, integral numbers, and floating-point numbers in native Java forms, while converting other value nodes to text and complex nodes to serialized JSON text.
- `toolTime(DeserializedDebeziumMessage)` converts the message's epoch-millisecond event timestamp to an `Instant`.
- `baseDetails(DeserializedDebeziumMessage)` creates an insertion-ordered detail map containing the source event type under `AuditDetailKey.TOOL_EVENT_TYPE`.

Keeping these conversions in one utility makes audit-row construction consistent across tool-specific processors and avoids leaking Jackson node types into audit detail maps.

Source: [ToolRows.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/audit/ToolRows.java)

## Audit Coordination

The handler delegates to `StreamAudit`, which is the module's principal coordination dependency. Its tool-event path performs the following operations:

1. Reads the integrated tool type from the Debezium message.
2. Rejects the event when the enriched tenant identifier is blank, logging the tool, event identifier, and source event type.
3. Selects Fleet or Mesh event construction based on the integrated tool type.
4. Records every resulting `ToolAuditEvent`.
5. Creates an audit context from the event actor.
6. Adds parent and root event identifiers when the event belongs to an existing event tree.
7. Sends the audit entry and context to `AuditRecorder`.
8. Catches runtime failures around event construction and logs that the event was not recorded.

The same coordinator also records the end of command and script executions. Those end events are attributed to a device actor created from the machine identifier, and their parent and root identifiers are retained for event lineage.

## Data and Error Semantics

### Tenant Isolation

Tenant identity is required before a tool event can be recorded. A missing tenant is treated as a safely skippable event: the handler logs a warning and does not invoke the event builders or recorder. This prevents an event from being emitted without tenant scope.

### Event Lineage

Audit contexts preserve event hierarchy. A root event uses the actor-derived context directly. A child event extends that context with its parent event identifier and root event identifier, allowing consumers to reconstruct the sequence of related actions.

### JSON Normalization

Tool payloads can contain scalars, arrays, nested objects, and double-encoded JSON. `ToolRows` converts these forms into stable Java values while retaining numeric and boolean types. Missing and blank textual fields are normalized to `null`, which avoids creating misleading empty audit attributes.

### Failure Handling

The coordinator catches runtime failures while building or recording tool events and logs the failure with identifying event metadata. The handler itself does not retry or throw from this path. Retry, dead-letter, and transport behavior therefore remains the responsibility of the surrounding stream-processing infrastructure.

## Configuration

| Property | Required value | Effect |
| --- | --- | --- |
| `openframe.audit.enabled` | `true` | Registers `ToolEventAuditHandler` as a Spring component. |
| `openframe.audit.enabled` | Any other value or absent | Does not register the tool-event audit handler. |

The handler also advertises `Destination.KAFKA_AUDIT` through the generic message-handler contract. The concrete Kafka topology and destination provisioning are outside the three components documented here.

## Dependencies and Boundaries

The module depends on stream-service types for deserialized Debezium messages, enriched integrated-tool data, and message-handler dispatch. It also depends on shared audit-domain types such as audit detail keys, actor and context models, audit entries, and the audit recorder.

It does not own:

- Debezium consumption or Kafka listener lifecycle.
- Tool-specific event interpretation.
- Audit persistence or transport implementation.
- Remote-session persistence.
- Retry policy or delivery guarantees.

Those responsibilities belong to the surrounding stream-service and audit infrastructure. Audit Handling supplies the adapter, correlation contract, and payload normalization used at this boundary.

## Operational Considerations

- Enable `openframe.audit.enabled` only when the audit destination and its recorder path are configured.
- Monitor warnings for missing tenant identifiers because those events are intentionally not recorded.
- Monitor error logs from `StreamAudit` for event-building failures; the log includes the integrated tool, tool event identifier, and source event type.
- Preserve parent and root event identifiers when implementing new audit event builders so event lineage remains queryable.
- Implement `RemoteSessionLookup` with tenant and machine scoping in every lookup path to prevent cross-tenant correlation.

## Summary

Audit Handling is a narrow but important integration layer in the stream service. It turns enabled integrated-tool messages into audit-recording operations, enforces tenant presence, preserves event ancestry, and provides consistent JSON-to-row conversion. Its public lookup contract also gives remote-session implementations a stable way to correlate audit events with relay sessions and technician activity.
