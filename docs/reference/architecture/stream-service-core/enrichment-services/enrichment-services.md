# Enrichment Services

The Enrichment Services module is the stream-processing boundary that adds tenant, organization, user, machine, host, and event-type context to incoming OpenFrame activity data. It contains three Spring services with different enrichment strategies:

- **Activity Enrichment Service** joins fleet activity records with host-activity records and publishes normalized activity events.
- **Integrated Tool Data Enrichment Service** resolves tenant and machine context for integrated-tool events using the machine cache and cluster tenancy rules.
- **Pre-Enriched Data Enrichment Service** preserves identity fields already supplied by an event producer and fills in a tenant identifier when necessary.

The module runs inside `openframe-stream-service-core`. It works with the surrounding event deserializers, event mappings, message handlers, fleet models, Kafka configuration, and RMM enrichment flow. Those neighboring modules are represented in the module tree but are not duplicated here because this document focuses on the three enrichment services.

## Architectural Role

Enrichment occurs after an event has been received or deserialized and before downstream consumers use the event for activity projections, audit handling, notifications, or other stream processing. The services do not form one sequential pipeline. Instead, callers select the strategy that matches the event source:

- Kafka activity topics use the Activity Enrichment Service.
- Integrated-tool Debezium messages use the Integrated Tool Data Enrichment Service.
- Producers that already stamped organization and user context use the Pre-Enriched Data Enrichment Service.

```mermaid
flowchart LR
    Sources["Kafka topics and deserialized events"] --> Routing["Stream handlers and event mapping"]
    Routing --> Activity["Activity Enrichment Service"]
    Routing --> Integrated["Integrated Tool Data Enrichment Service"]
    Routing --> PreEnriched["Pre-Enriched Data Enrichment Service"]
    Activity --> ActivityOutput["Enriched fleet activity topic"]
    Integrated --> EventConsumers["Enriched event consumers"]
    PreEnriched --> EventConsumers
    ActivityOutput --> EventConsumers
    EventConsumers --> Projections["Audit, activity, and downstream projections"]
```

## Service Boundaries

| Service | Input shape | Main operation | Output or side effect |
| --- | --- | --- | --- |
| Activity Enrichment Service | `ActivityMessage` and `HostActivityMessage` Kafka records | Correlates activity and host activity by activity identifier | Writes enriched activity messages with Kafka headers |
| Integrated Tool Data Enrichment Service | `DeserializedDebeziumMessage` | Resolves tenant, machine, host, nickname, and organization context | Returns `IntegratedToolEnrichedData` and updates the message tenant identifier |
| Pre-Enriched Data Enrichment Service | `DeserializedDebeziumMessage` | Copies producer-supplied identity fields | Returns `IntegratedToolEnrichedData` and supplies a fallback tenant identifier |

All three services are Spring-managed services. The two Debezium-oriented services implement the `DataEnrichmentService<DeserializedDebeziumMessage>` contract and identify their strategy through `DataEnrichmentServiceType`.

## Activity Enrichment Service

The Activity Enrichment Service is a Kafka Streams topology builder. It consumes activity and host-activity records, correlates them, adds event metadata, and writes the result to the configured enriched-activities topic.

### Inputs and Outputs

The topology reads three configured topic names:

- `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-activities.name`
- `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-host-activities.name`
- `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name`

The first topic is deserialized as `ActivityMessage`. The second is deserialized as `HostActivityMessage`. The output is serialized as an outgoing `ActivityMessage`.

The topology is enabled by default and can be disabled with `kafka.stream.enabled=false`. Its Spring bean method is `buildActivityEnrichmentStream`, which returns the stream after headers have been added.

### Correlation Flow

```mermaid
flowchart TD
    ActivityTopic["Fleet activity topic"] --> ActivityDeserialize["Deserialize ActivityMessage"]
    ActivityDeserialize --> ActivityKey["Key by activity payload ID"]
    HostTopic["Fleet host-activity topic"] --> HostDeserialize["Deserialize HostActivityMessage"]
    HostDeserialize --> HostFilter["Keep records with payload, after, and activity ID"]
    HostFilter --> HostKey["Key by host activity activity ID"]
    ActivityKey --> Join["Left join within five seconds"]
    HostKey --> Join
    Join --> HostEnrichment["Set host ID and agent ID when present"]
    HostEnrichment --> Headers["Add message type and type ID headers"]
    Headers --> Output["Fleet MDM events topic"]
```

The activity stream changes its key to the `id` of the activity in `payload.after`. Null records or records without the required payload are assigned a null key. The host-activity stream discards incomplete records and rekeys valid records by `payload.after.activityId`.

The streams are left-joined with a five-second, no-grace join window. A missing host-activity match does not discard the activity. Instead, the original activity is retained and published without host-specific enrichment.

### Host and Agent Enrichment

When a matching host activity has a non-null host identifier, the service sets both of these fields on the activity payload:

- `hostId` receives the host identifier.
- `agentId` receives the host identifier converted to a string.

The service leaves the activity unchanged when the activity payload is incomplete, no matching host activity is available, or the matching host activity has a null host identifier. These cases are logged at warning or debug level rather than causing the stream operation to fail.

### Output Headers

A fixed-key processor adds two headers before publication:

- `MESSAGE_TYPE_HEADER` contains `FLEET_MDM_POLICY_ACTIVITY_EVENT` for `created_policy`, `edited_policy`, `deleted_policy`, and `applied_spec_policy` activity types.
- `MESSAGE_TYPE_HEADER` contains `FLEET_MDM_EVENT` for all other activity types or when the activity type cannot be resolved.
- `__TypeId__` contains `com.openframe.kafka.model.debezium.CommonDebeziumMessage`.

The processor forwards the original record after adding the headers. It does not alter the stream key.

## Integrated Tool Data Enrichment Service

The Integrated Tool Data Enrichment Service enriches deserialized events from tools such as Fleet MDM, MeshCentral, and RMM. It combines event data with the machine and organization cache and applies tenant-aware lookup rules for shared and tenant-specific clusters.

### Enrichment Sequence

```mermaid
sequenceDiagram
    participant Handler as "Event handler"
    participant Service as "Integrated Tool Data Enrichment Service"
    participant Tenant as "Cluster tenant resolver or tenant provider"
    participant Cache as "Machine ID cache"
    participant Result as "IntegratedToolEnrichedData"

    Handler->>Service: getExtraParams(message)
    Service->>Tenant: Resolve canonical tenant identifier
    Tenant-->>Service: tenant ID
    Service->>Cache: Find machine by scoped agent ID or agent ID
    Cache-->>Service: CachedMachineInfo or no match
    alt Machine found
        Service->>Cache: Find organization by organization ID
        Cache-->>Service: CachedOrganizationInfo or no match
        Service->>Result: Set machine and organization fields
    else Machine not found
        Service->>Cache: Try machine ID when available
        Cache-->>Service: CachedMachineInfo or no match
    end
    Service->>Result: Set user ID
    Service-->>Handler: Return enriched data
```

### Tenant Resolution

The constructor accepts an optional `ClusterTenantIdResolver`:

- When no resolver is available, the service uses `TenantIdProvider.getTenantId()` and writes that tenant identifier back to the message.
- When a resolver is available, the service resolves the message's cluster-scoped identifier using the integrated tool type. Examples of such identifiers include a MeshCentral domain or a Fleet team identifier. The resolved canonical tenant identifier is written both to the result and to the message.

This design supports both a tenant-per-cluster deployment and a shared cluster where a cluster-scoped tool identifier must be mapped to a canonical tenant.

### Machine Resolution

The service first attempts to resolve a machine from the message's `agentId`. It then falls back to `machineId` when an agent lookup does not produce a result.

For numeric agent identifiers that are only unique within a tenant and tool, the service uses a tenant-scoped cache lookup when all of the following are available:

- A cluster tenant resolver bean exists.
- The resolved tenant identifier is not blank.
- The integrated tool maps to a `ToolType`.

The integrated-tool-to-cache mapping is:

| Integrated tool | Machine cache tool type |
| --- | --- |
| `FLEET` | `FLEET_MDM` |
| `MESHCENTRAL` | `MESHCENTRAL` |
| `RMM` | `OPENFRAME_RMM` |
| `MICROSOFT_365` | None |
| `GOOGLE_WORKSPACE` | None |
| `OPENFRAME` | None |

Directory-oriented event types do not use machine-cache tool scoping because they are expected to be pre-enriched and do not represent an agent machine lookup.

### Fields Produced

When a machine is found, the result receives its machine ID, hostname, and nickname. The service then looks up the machine's organization and, when available, copies the organization ID and organization name. The message user ID is always copied into the result for a non-null message, even when machine resolution fails.

A null input returns an empty `IntegratedToolEnrichedData` object. A missing machine does not throw an exception; the service logs a warning when an agent identifier cannot be resolved and returns the fields that could be determined.

## Pre-Enriched Data Enrichment Service

The Pre-Enriched Data Enrichment Service handles events whose producers already supplied organization, user, machine, and tenant context. It is intended for sources such as organization-scoped Microsoft 365 directory audit polling, where there is no agent machine to resolve.

The service copies these fields directly from the deserialized message:

- Organization ID
- Organization name
- User ID
- Machine ID

For the tenant identifier, it keeps the message tenant when that value is non-blank. Otherwise, it calls `TenantIdProvider.getTenantId()`. The selected tenant identifier is written to both `IntegratedToolEnrichedData` and the original message.

A null message produces an empty result. The service reports the `PRE_ENRICHED` `DataEnrichmentServiceType`.

## Strategy Selection

The enrichment services expose distinct strategy types so the stream-processing layer can select behavior based on event origin and available context.

```mermaid
flowchart TD
    Message["Deserialized event"] --> HasStampedContext{{"Producer supplied identity context?"}}
    HasStampedContext -->|"Yes"| Pre["Pre-Enriched Data Enrichment Service"]
    HasStampedContext -->|"No"| ToolEvent{{"Integrated tool event?"}}
    ToolEvent -->|"Yes"| Integrated["Integrated Tool Data Enrichment Service"]
    ToolEvent -->|"No"| ActivityEvent{{"Fleet activity topic record?"}}
    ActivityEvent -->|"Yes"| Activity["Activity Enrichment Service"]
    ActivityEvent -->|"No"| Other["Other stream-processing path"]
    Pre --> Enriched["Enriched event context"]
    Integrated --> Enriched
    Activity --> Enriched
```

The decision is conceptual rather than a method inside one class. Activity enrichment operates on Kafka Streams records, while the two Debezium services operate through the common data-enrichment contract.

## Dependencies and Collaborating Modules

The module relies on the following neighboring capabilities from the broader stream service:

- **Event deserializers** provide typed Debezium and fleet messages consumed by the data-enrichment services.
- **Fleet models** provide `ActivityMessage`, `HostActivityMessage`, and the nested activity payloads used by the Kafka topology.
- **Event mappings and message handlers** route source events and invoke the appropriate enrichment behavior.
- **Kafka configuration** supplies topic names, serialization, and stream enablement properties.
- **Redis data access** supplies `MachineIdCacheService`, cached machine records, and cached organization records.
- **Tenant identity services** supply either the cluster-aware resolver or the default tenant provider.
- **RMM enrichment** is a separate sibling strategy for RMM-specific enrichment and is not duplicated by the integrated-tool service.

The published library artifacts include `com.openframe.oss:openframe-stream-service-core` version `7.3.41`. The repository also publishes the shared data, core, security, and API artifacts used by applications that assemble the stream service. Downstream OpenFrame services consume selected artifacts, so changes to public enrichment contracts, message fields, headers, or strategy types should be treated as cross-repository compatibility changes.

## Configuration and Operational Behavior

### Required Configuration

Activity enrichment requires the three inbound and output topic properties described above. It also requires Kafka Streams to be enabled unless the application explicitly sets `kafka.stream.enabled=false`.

The Debezium enrichment services require their injected tenant and cache collaborators. The cluster tenant resolver is optional. Its absence is meaningful: it selects the tenant-per-cluster behavior rather than indicating a configuration error.

### Null and Missing Data Handling

The module favors resilient enrichment over event rejection:

- Null activity records and incomplete payloads are preserved or filtered according to the topology stage.
- Missing host activity leaves the base activity intact.
- A missing host ID prevents host and agent updates but does not fail the join.
- A missing machine permits a partial enrichment result.
- A missing organization permits machine fields to be returned without organization fields.
- A null Debezium message returns an empty enrichment object.

This behavior allows downstream processing to distinguish an event with no available enrichment from an event that failed to deserialize or process.

## End-to-End Data Flow

```mermaid
flowchart LR
    FleetActivity["Fleet activity"] --> ActivityTopology["Activity Kafka topology"]
    FleetHost["Fleet host activity"] --> ActivityTopology
    ActivityTopology --> FleetEvent["Enriched fleet event"]
    ToolDebezium["Integrated-tool Debezium event"] --> ToolService["Integrated tool enrichment"]
    DirectoryEvent["Pre-enriched directory event"] --> PreService["Pre-enriched enrichment"]
    ToolService --> CommonContext["Tenant, machine, organization, and user context"]
    PreService --> CommonContext
    FleetEvent --> Consumers["Stream consumers and projections"]
    CommonContext --> Consumers
```

## Maintenance Considerations

When changing this module, preserve the following contracts:

1. Keep the five-second left-join semantics unless event latency and missing-match behavior are intentionally changing.
2. Preserve the output message headers because downstream deserializers and handlers use the message type metadata.
3. Keep policy activity names synchronized with the message-type classification logic.
4. Do not remove the machine-ID fallback without confirming that all producers provide agent identifiers.
5. Treat tenant-scoped machine lookup as required for shared clusters and avoid replacing it with an unscoped lookup.
6. Keep the original message tenant synchronized with the returned enrichment result.
7. Preserve partial-result behavior for missing cache records so one unavailable lookup does not drop an otherwise valid event.
8. When changing public fields, strategy types, or message metadata, verify consumers in the OpenFrame OSS Tenant and OpenFrame OSS Frontend repositories before merging.
