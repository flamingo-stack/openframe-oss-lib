# Tool Event Storage

The Tool Event Storage module defines the serialized event model used by the OpenFrame Loki integration. Its single core component, `LokiLogEvent`, represents a tool event as a tenant-aware record that can be written to Loki as JSON and reconstructed when a service retrieves the event.

The module is a child of the [Data Loki](data-loki.md) module and is implemented in the `openframe-data-loki` library, published as `com.openframe.oss:openframe-data-loki:7.3.41`. It does not perform network operations or persistence itself. Instead, it provides the data contract consumed by the Loki client and tool-event repository described in the parent module.

## Purpose And Scope

Tool Event Storage has a deliberately narrow scope:

- Define the fields that describe a tool execution or tool-generated event.
- Provide a Jackson-compatible representation for JSON serialization and deserialization.
- Preserve optional fields without emitting null-valued properties.
- Tolerate additional JSON properties when reading events produced by a newer version.
- Supply a stable object for the surrounding Loki repository to serialize as a log line.

The module does not create Loki streams, build LogQL, call the Loki HTTP API, split oversized records, or reconstruct multi-part records. Those responsibilities belong to the surrounding [Data Loki](data-loki.md) implementation.

## Module Location

| Item | Value |
| --- | --- |
| Package | `com.openframe.data.loki.toolevent` |
| Class | `LokiLogEvent` |
| Source file | `openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEvent.java` |
| Library | `com.openframe.oss:openframe-data-loki` |
| Version | `7.3.41` |

Source: [LokiLogEvent.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEvent.java)

## Architecture Overview

```mermaid
flowchart LR
    Producer["OpenFrame service"] --> Event["LokiLogEvent"]
    Event --> Mapper["Jackson mapper"]
    Mapper --> Line["JSON log line"]
    Line --> Repository["Loki log event repository"]
    Repository --> Client["Loki client"]
    Client --> Gateway["Loki gateway"]
    Gateway --> Query["Tool event lookup"]
    Query --> Mapper
    Mapper --> Event
```

`LokiLogEvent` sits between application-level tool-event data and the Loki-specific repository. On the write path, Jackson converts the object into a JSON line. On the read path, Jackson converts a returned line back into the same model. The repository supplies the stream labels and metadata used to locate the event; the model supplies the event payload.

## Component Responsibilities

### LokiLogEvent

`LokiLogEvent` is a mutable Java data class with the following annotations:

- `@Data` generates accessors, `equals`, `hashCode`, and `toString` through Lombok.
- `@Builder` supports readable construction when only selected fields are available.
- `@NoArgsConstructor` provides the default constructor required by common Jackson binding paths.
- `@AllArgsConstructor` provides a constructor covering every declared field.
- `@JsonInclude(JsonInclude.Include.NON_NULL)` omits fields whose values are `null` during serialization.
- `@JsonIgnoreProperties(ignoreUnknown = true)` allows deserialization to continue when stored JSON contains fields not present in the current class.

The class contains no business logic, validation, transport code, or persistence annotations. It is a transport and serialization model for the tool-event boundary.

## Event Data Model

| Field | Type | Role |
| --- | --- | --- |
| `tenantId` | `String` | Identifies the tenant associated with the event. |
| `toolType` | `String` | Identifies the tool family that produced the event. |
| `eventType` | `String` | Describes the kind of event. |
| `toolEventId` | `String` | Identifies the tool event for lookup and correlation. |
| `ingestDay` | `String` | Carries the event's ingestion-day value when supplied by the producer. |
| `eventTimestamp` | `long` | Stores the event time as a millisecond-based numeric timestamp for the surrounding Loki flow. |
| `severity` | `String` | Records the event severity. |
| `message` | `String` | Contains the human-readable event message. |
| `details` | `String` | Contains additional event details. |
| `userId` | `String` | Identifies the user associated with the event when applicable. |
| `deviceId` | `String` | Identifies the device associated with the event when applicable. |
| `hostname` | `String` | Records the device or host name when available. |
| `nickname` | `String` | Stores a user-facing or device-facing nickname when available. |
| `executionSource` | `String` | Identifies where execution originated. |
| `scriptCreationSource` | `String` | Identifies where a script was created when the event concerns a script. |
| `organizationId` | `String` | Identifies the organization associated with the event. |
| `organizationName` | `String` | Stores the organization name for display or context. |

The model uses nullable `String` fields for optional context and a primitive `long` for `eventTimestamp`. Because `long` is primitive, an absent timestamp is represented by Java's default value of `0`, not `null`. Producers should therefore supply a meaningful timestamp before handing the event to the storage path.

## Serialization Contract

```mermaid
sequenceDiagram
    participant Service as "OpenFrame service"
    participant Model as "LokiLogEvent"
    participant Jackson as "Jackson mapper"
    participant Repo as "Tool event repository"
    participant Loki as "Loki gateway"

    Service->>Model: Build event fields
    Model->>Jackson: Provide serializable object
    Jackson->>Repo: Produce JSON line without null fields
    Repo->>Loki: Push event with timestamp and stream metadata
    Loki-->>Repo: Return stored event record
    Repo->>Jackson: Read JSON line
    Jackson->>Model: Ignore unknown fields and bind known fields
    Model-->>Service: Return reconstructed event
```

Serialization behavior is intentionally compatible with an evolving log schema:

1. Known fields are serialized using their Java property names.
2. Null-valued fields are omitted from the JSON output.
3. The event timestamp remains numeric because it is declared as `long`.
4. Unknown properties in stored JSON do not prevent the known portion of an event from being read.
5. The model does not itself enforce required fields; validation and completeness decisions remain with the caller or repository.

## Relationship To Loki Storage

The parent [Data Loki](data-loki.md) module maps selected model values into Loki-specific storage structures. In that integration:

- `tenantId` participates in tenant stream selection.
- `toolType` participates in tool-event stream selection.
- `toolEventId` is carried as structured metadata for lookup.
- `eventTimestamp` supplies the event time used by the Loki push and query flow.
- The complete `LokiLogEvent` object is serialized into the JSON log line.

The distinction between payload and storage metadata is important. The model contains the complete event context, while the repository adds Loki labels and multi-part metadata such as `part` and `parts` when a serialized line must be split. The Tool Event Storage module defines the payload only.

```mermaid
flowchart TD
    Input["Tool event input"] --> Model["LokiLogEvent"]
    Model --> Payload["Complete JSON payload"]
    Model --> Labels["Repository-selected labels"]
    Model --> Timestamp["Event timestamp"]
    Payload --> Push["Loki push entry"]
    Labels --> Push
    Timestamp --> Push
    Push --> Stored["Loki tool-events stream"]
```

## Construction Patterns

The Lombok-generated builder is suitable when an event is assembled from multiple sources:

```java
LokiLogEvent event = LokiLogEvent.builder()
    .tenantId(tenantId)
    .toolType(toolType)
    .eventType(eventType)
    .toolEventId(toolEventId)
    .eventTimestamp(eventTimestamp)
    .severity(severity)
    .message(message)
    .deviceId(deviceId)
    .build();
```

The no-argument constructor and generated setters support frameworks or callers that populate the event incrementally. The all-argument constructor is available through Lombok but is less resilient to field-order changes, so the builder is generally clearer for application code.

The class does not normalize strings, trim values, assign identifiers, calculate timestamps, or infer organization and device relationships. Such policies must be applied before construction or in the service that owns the event.

## Read And Write Flow

```mermaid
flowchart LR
    Create["Create event"] --> Populate["Populate event context"]
    Populate --> Serialize["Serialize with Jackson"]
    Serialize --> Split{{"Record exceeds storage size?"}}
    Split -->|"No"| Push["Push one Loki entry"]
    Split -->|"Yes"| Parts["Repository splits serialized data"]
    Parts --> PushParts["Push ordered parts"]
    Push --> Query["Query by tenant, tool, time, and event ID"]
    PushParts --> Query
    Query --> Collect["Collect returned records"]
    Collect --> Deserialize["Deserialize JSON payload"]
    Deserialize --> Complete["Return complete LokiLogEvent"]
```

The split and reassembly steps shown in this flow are performed by the parent Data Loki repository, not by `LokiLogEvent`. The model remains unchanged whether its serialized representation occupies one Loki entry or several entries.

## Compatibility And Evolution

`@JsonIgnoreProperties(ignoreUnknown = true)` provides forward-read tolerance: a newer producer can add a property without causing an older consumer to reject the event during deserialization. `@JsonInclude(JsonInclude.Include.NON_NULL)` keeps output compact and avoids writing absent optional context as explicit JSON nulls.

These annotations do not provide unrestricted schema compatibility. Renaming a field, changing a field's type, or changing the meaning of an existing field can still break consumers or alter event interpretation. Changes to field names should be treated as storage-schema changes because existing JSON lines may remain in Loki after a library upgrade.

When adding a field:

1. Prefer an optional nullable field when older consumers can safely ignore it.
2. Preserve the existing Java property name for fields already stored in Loki.
3. Confirm that the repository's query and display paths do not require the new field to be present.
4. Add serialization and deserialization coverage for both old and new event shapes.

## Failure And Edge-Case Behavior

The model itself has limited failure behavior because it is a data class:

- Null string values are allowed and omitted during serialization.
- An unset `eventTimestamp` has the primitive default value `0`.
- Unknown JSON properties are ignored during deserialization.
- No field-level validation rejects blank identifiers, invalid severity values, or inconsistent relationships.
- Jackson-level type errors can still occur if stored JSON supplies a value incompatible with a declared Java field type.

The surrounding repository adds the operational behavior. According to [Data Loki](data-loki.md), unreadable event lines are treated as query failures, and incomplete multi-part events are returned as unavailable rather than as truncated events.

## Security And Data Handling

`LokiLogEvent` carries tenant, organization, user, device, host, and execution context. The class does not redact, encrypt, authorize, or isolate those values. Tenant isolation is enforced by the repository's query and stream-selection logic, including LogQL escaping described in [Logql Safety](logql-safety.md).

Callers should treat the event as potentially sensitive operational data:

- Populate identity and organization fields only when required by the event contract.
- Avoid placing secrets or credentials in `message` or `details`.
- Preserve the tenant and organization association when forwarding events.
- Do not assume that omission of null fields removes sensitive values already present in non-null fields.

## Testing Guidance

Tests for Tool Event Storage should focus on the serialization contract and model shape:

- Build an event with the builder and verify every supplied field is retained.
- Verify that null string fields are omitted from serialized JSON.
- Verify that `eventTimestamp` is serialized as a number.
- Deserialize JSON containing an additional property and confirm that known fields remain available.
- Deserialize representative events with optional identity, device, organization, and execution fields absent.
- Verify round-trip preservation of Unicode text in `message` and `details`.
- Confirm that a zero timestamp is handled deliberately by the caller or repository.
- Exercise the parent repository separately for Loki labels, event lookup, large-record splitting, and incomplete-part handling.

A model-level round-trip test confirms the object-to-JSON contract. Repository-level tests are still needed to confirm that the serialized object is placed in the correct Loki stream and can be found using the expected tenant, tool, timestamp, and event identifiers.

## Integration Boundaries

The Tool Event Storage module has the following dependency direction:

```mermaid
flowchart TD
    Application["Application event producer"] --> ToolEvent["Tool Event Storage"]
    ToolEvent --> Jackson["Jackson serialization"]
    ToolEvent --> Repository["Data Loki repository"]
    Repository --> Safety["Logql Safety"]
    Repository --> Configuration["Loki Configuration"]
    Configuration --> Client["Loki client"]
    Client --> External["Loki HTTP API"]
```

It is a leaf-like model component from a runtime perspective: it depends on Jackson annotations and Lombok-generated behavior, while the network and configuration layers depend on it indirectly through the repository. Keeping this boundary narrow makes the event model reusable by API, processing, and persistence paths without coupling those callers to Loki client mechanics.

## Source Reference

- [LokiLogEvent.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/toolevent/LokiLogEvent.java) — event fields, Lombok annotations, and Jackson compatibility settings.
- [Data Loki](data-loki.md) — parent module responsibilities, repository behavior, Loki query and push flows.
- [Loki Configuration](loki-configuration.md) — conditional creation of the Loki client and tool-event repository.
- [Logql Safety](logql-safety.md) — escaping used when the repository builds tenant- and event-scoped LogQL.
