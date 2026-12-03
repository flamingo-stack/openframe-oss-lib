# Enrichment Services

## Overview

The Enrichment Services module is the stream-processing boundary that adds tenant, organization, machine, host, and event-type context to OpenFrame events. It contains three Spring services in the stream service core:

- `ActivityEnrichmentService` enriches Fleet activity records by joining activity events with host-activity records and publishes normalized activity events to Kafka.
- `IntegratedToolDataEnrichmentService` resolves tenant and machine context for integrated-tool events using the machine cache and optional shared-cluster tenant resolution.
- `PreEnrichedDataEnrichmentService` preserves organization and user context already supplied by an event producer while supplying a tenant identifier when necessary.

Together, these services support downstream event handlers and consumers without requiring every producer to provide the same level of context.

## Module Boundaries

Enrichment Services is part of the stream service core and operates between deserialization or source-specific event handling and downstream event publication. It does not own persistence, Kafka consumer configuration, or source-specific deserializer implementations. Those responsibilities belong to neighboring stream-service components.

The module exposes two enrichment styles:

1. **Kafka Streams enrichment** for Fleet activity records. This style joins two topics, mutates the activity payload with host information, adds Kafka headers, and publishes the result.
2. **Synchronous data enrichment** for deserialized Debezium messages. This style returns an `IntegratedToolEnrichedData` value selected by `DataEnrichmentServiceType`.

```mermaid
flowchart LR
    SourceEvents["Source Events"] --> Deserialization["Deserialization and Event Routing"]
    Deserialization --> Integrated["Integrated Tool Data Enrichment"]
    Deserialization --> PreEnriched["Pre-Enriched Data Enrichment"]
    Integrated --> EnrichedData["IntegratedToolEnrichedData"]
    PreEnriched --> EnrichedData
    FleetActivity["Fleet Activity Topic"] --> Activity["Activity Enrichment Stream"]
    FleetHost["Fleet Host Activity Topic"] --> Activity
    Activity --> FleetEvents["Fleet Events Topic"]
    EnrichedData --> Downstream["Downstream Event Handlers"]
    FleetEvents --> Downstream
```

## Component Responsibilities

### Activity Enrichment Service

`ActivityEnrichmentService` is a Spring Kafka Streams configuration and service that is enabled by default and can be controlled with `kafka.stream.enabled`.

Its `buildActivityEnrichmentStream` bean performs the following operations:

1. Reads activity messages from `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-activities.name`.
2. Rejects unusable activity keys by deriving the stream key from the activity payload identifier only when the message contains a payload and an `after` record.
3. Reads host-activity messages from `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-host-activities.name`.
4. Filters host-activity records without a usable `after` payload or `activityId`, then keys them by `activityId`.
5. Performs a five-second, no-grace left join. The left side remains authoritative, so an activity is retained even when no matching host activity arrives.
6. Copies `hostId` to the activity and sets `agentId` to the string form of that host identifier when host data is available.
7. Adds a message-type header and a Debezium-compatible type header.
8. Publishes the result to `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name` using the outgoing activity serde.

The join is deliberately tolerant: malformed records, missing host records, and host records with a null `hostId` leave the activity unchanged rather than dropping it.

#### Activity Message Headers

The nested `HeaderAdderFixedKey` processor adds:

- `MESSAGE_TYPE_HEADER`, containing `FLEET_MDM_POLICY_ACTIVITY_EVENT` for `created_policy`, `edited_policy`, `deleted_policy`, and `applied_spec_policy` activity types.
- `MESSAGE_TYPE_HEADER`, containing `FLEET_MDM_EVENT` for all other activity types or incomplete activity payloads.
- `__TypeId__`, containing `com.openframe.kafka.model.debezium.CommonDebeziumMessage`.

The processor forwards the original record after adding headers, preserving its key and value.

### Integrated Tool Data Enrichment Service

`IntegratedToolDataEnrichmentService` implements the generic `DataEnrichmentService<DeserializedDebeziumMessage>` contract and identifies itself as `INTEGRATED_TOOLS_EVENTS`.

For a non-null message, it:

1. Resolves the canonical tenant identifier.
2. Resolves machine context by agent identifier first, then by explicit machine identifier as a fallback.
3. Adds machine ID, hostname, and nickname when a cached machine is found.
4. Resolves the machine's organization and adds organization ID and name when organization data is available.
5. Copies the message user ID into the enriched result.

Tenant resolution supports both deployment models:

- In a tenant-specific cluster, `TenantIdProvider` supplies the tenant ID.
- In a shared cluster, an optional `ClusterTenantIdResolver` maps the event's cluster-scoped tenant value, such as a MeshCentral domain or Fleet team ID, to the canonical tenant ID using the integrated tool type.

The resolved tenant ID is written both to `IntegratedToolEnrichedData` and back to the deserialized message so later processing observes the canonical value.

#### Machine Lookup Scoping

When a shared-cluster resolver, a non-blank tenant ID, and a recognized tool type are available, agent lookup is scoped by tenant and tool. This prevents numeric agent identifiers from colliding across tenants or integrated tools. The mapping is:

| Integrated tool | Cache tool type |
|---|---|
| Fleet | `FLEET_MDM` |
| MeshCentral | `MESHCENTRAL` |
| RMM | `OPENFRAME_RMM` |
| Microsoft 365, Google Workspace, OpenFrame | No machine-cache scope |

If scoped lookup is not possible, the service uses the general agent lookup. A direct machine-ID lookup is then attempted if the agent lookup does not resolve a machine.

### Pre-Enriched Data Enrichment Service

`PreEnrichedDataEnrichmentService` implements the same enrichment contract but identifies itself as `PRE_ENRICHED`. It is intended for producers that already stamped organization and user information into the event, such as organization-scoped directory audit polling.

For a non-null message, it:

- Copies organization ID and organization name from the message.
- Copies the user ID from the message.
- Uses the message tenant ID when it is non-blank.
- Falls back to `TenantIdProvider` when the message does not contain a tenant ID.
- Writes the selected tenant ID back to the message.

It deliberately performs no machine or agent lookup because these events do not represent an agent-backed machine event.

## Data Flow Details

### Fleet Activity Flow

```mermaid
sequenceDiagram
    participant ActivityTopic as "Activity Topic"
    participant HostTopic as "Host Activity Topic"
    participant Stream as "Activity Enrichment Service"
    participant EventTopic as "Fleet Events Topic"

    ActivityTopic->>Stream: ActivityMessage keyed by activity ID
    HostTopic->>Stream: HostActivityMessage keyed by activity ID
    Stream->>Stream: Left join within five seconds
    Stream->>Stream: Copy host ID to hostId and agentId
    Stream->>Stream: Add message type and type ID headers
    Stream->>EventTopic: Enriched ActivityMessage
```

### Integrated Tool Flow

```mermaid
flowchart TD
    Message["Deserialized Debezium Message"] --> Tenant["Resolve Canonical Tenant"]
    Tenant --> Agent["Read Agent Identifier"]
    Agent --> Scoped["Tenant and Tool Scoped Cache Lookup"]
    Scoped --> Found{{"Machine Found?"}}
    Found -->|"Yes"| MachineData["Add Machine and Organization Context"]
    Found -->|"No"| MachineId["Fallback Machine ID Lookup"]
    MachineId --> MachineData
    MachineData --> User["Copy User ID"]
    User --> Result["IntegratedToolEnrichedData"]
```

## Null and Failure Behavior

The services favor partial enrichment over event loss:

- A null input message returns an empty enrichment result from both synchronous services.
- Missing activity payload data leaves the activity unchanged.
- Missing host activity data or a null host ID leaves the Fleet activity unchanged.
- A missing machine-cache entry does not fail integrated-tool enrichment; machine fields remain unset and a warning is logged when an agent ID was supplied.
- A missing organization-cache entry preserves machine fields without organization fields.
- A missing tenant value in a pre-enriched message is replaced by the tenant provider's value.

This behavior allows downstream processing to receive the original event even when auxiliary context is unavailable.

## Configuration and Dependencies

`ActivityEnrichmentService` depends on Kafka Streams, activity and host-activity serdes, and three topic properties:

- `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-activities.name`
- `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-host-activities.name`
- `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name`

The synchronous services depend on the stream service's enrichment contract and message models. Integrated-tool enrichment additionally uses the Redis-backed `MachineIdCacheService`, `TenantIdProvider`, and an optional `ClusterTenantIdResolver`; pre-enriched enrichment only requires `TenantIdProvider`.

## Operational Considerations

- The activity join window is fixed at five seconds and has no grace period. Event timing outside that window can produce an activity without host fields.
- Because the activity side is a left join, downstream consumers should tolerate events whose host or agent context is absent.
- Header classification is based on a fixed set of policy activity names. New policy activity names require an update to `POLICY_ACTIVITY_TYPES` if they should receive the policy message type.
- Shared-cluster deployments should provide `ClusterTenantIdResolver` to avoid ambiguous agent lookups and to canonicalize source-specific tenant identifiers.
- Cache freshness affects machine and organization enrichment but does not prevent the event from continuing through the pipeline.

## Source Files

- [`ActivityEnrichmentService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/ActivityEnrichmentService.java)
- [`IntegratedToolDataEnrichmentService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/IntegratedToolDataEnrichmentService.java)
- [`PreEnrichedDataEnrichmentService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/PreEnrichedDataEnrichmentService.java)
