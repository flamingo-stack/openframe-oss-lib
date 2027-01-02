# Stream Service Core

## Purpose

Stream Service Core is the event-processing library for OpenFrame. It consumes Kafka and Debezium events, deserializes source-specific payloads, enriches records with tenant and device context, routes events to destination handlers, and coordinates audit, RMM, software-inventory, and event-mapping workflows.

The module is published as `com.openframe.oss:openframe-stream-service-core` version `7.3.41`.

## Repository Structure

- **Path:** `openframe-stream-service-core/src/main/java/com/openframe/stream`
- **Components:** 51
- **Primary package:** `com.openframe.stream`

```text
openframe-stream-service-core/
└── src/main/java/com/openframe/stream/
    ├── audit-handling/
    ├── kafka-config/
    ├── event-deserializers/
    ├── message-handlers/
    ├── rmm-handlers/
    ├── software-handlers/
    ├── kafka-listener/
    ├── event-mapping/
    ├── fleet-models/
    ├── enrichment-services/
    ├── rmm-enrichment-service/
    └── utils/
```

## Architecture Overview

Stream Service Core uses a layered pipeline. Kafka listeners receive records, deserializers normalize source payloads, enrichment services add OpenFrame context, and handlers route the resulting events to Kafka, Loki, audit, persistence, or projection services.

```mermaid
flowchart LR
    Producers["Integrated Tool Producers"] --> Kafka["Kafka Topics"]
    Kafka --> Listener["Kafka Listener"]
    Listener --> Deserializers["Event Deserializers"]
    Deserializers --> Enrichment["Enrichment Services"]
    Enrichment --> Mapping["Event Mapping"]
    Mapping --> Handlers["Message Handlers"]
    Handlers --> Outputs["Kafka, Loki, Audit, and Domain Outputs"]
    Enrichment --> RmmHandlers["RMM Handlers"]
    RmmHandlers --> RmmOutputs["RMM Repositories and Metrics"]
    Enrichment --> SoftwareHandlers["Software Handlers"]
    SoftwareHandlers --> SoftwareOutputs["Software Inventory and Projections"]
```

## Core Components

| Component | Responsibility | Documentation |
| --- | --- | --- |
| Audit Handling | Adapts integrated-tool events to the stream audit pipeline and provides remote-session lookup contracts. | [Audit Handling](audit-handling/audit-handling.md) |
| Kafka Config | Configures Kafka headers, Kafka Streams, JSON serialization, and execution-outcome behavior. | [Kafka Config](kafka-config/kafka-config.md) |
| Event Deserializers | Converts heterogeneous Kafka records into `DeserializedDebeziumMessage` instances. | [Event Deserializers](event-deserializers/event-deserializers.md) |
| Message Handlers | Validates, maps, routes, and delivers Debezium-derived events to Kafka or Loki. | [Message Handlers](message-handlers/message-handlers.md) |
| RMM Handlers | Processes command and script execution results and updates RMM state, audit records, and metrics. | [RMM Handlers](rmm-handlers/rmm-handlers.md) |
| Software Handlers | Reconciles Fleet MDM software inventory changes with OpenFrame device software records. | [Software Handlers](software-handlers/software-handlers.md) |
| Kafka Listener | Provides the Spring Kafka entry point for tenant-cluster integrated-tool events. | [Kafka Listener](kafka-listener/kafka-listener.md) |
| Event Mapping | Normalizes source event names and Fleet activity identifiers into OpenFrame event types. | [Event Mapping](event-mapping/event-mapping.md) |
| Fleet Models | Defines typed fleet activity, host activity, policy membership, and Debezium message models. | [Fleet Models](fleet-models/fleet-models.md) |
| Enrichment Services | Adds tenant, organization, user, machine, host, and event context to incoming activity data. | [Enrichment Services](enrichment-services/enrichment-services.md) |
| RMM Enrichment Service | Enriches native RMM execution results with machine, organization, execution, and tenant context. | [RMM Enrichment Service](rmm-enrichment-service/rmm-enrichment-service.md) |
| Utils | Provides shared stream-processing helpers, including ISO 8601 timestamp conversion. | [Utils](utils/utils.md) |

## Data Flow

```mermaid
sequenceDiagram
    participant Producer as Event Producer
    participant Kafka as Kafka
    participant Listener as Kafka Listener
    participant Deserialize as Event Deserializers
    participant Enrich as Enrichment Services
    participant Handle as Message Handlers
    participant Output as Stream Outputs

    Producer->>Kafka: Publish source event
    Kafka->>Listener: Deliver record and message type
    Listener->>Deserialize: Select deserializer
    Deserialize-->>Listener: Return normalized event
    Listener->>Enrich: Add tenant and domain context
    Enrich->>Handle: Submit enriched event
    Handle->>Output: Publish, persist, audit, or project result
```

## Integration Boundaries

- **Kafka:** Receives integrated-tool and activity events through the Kafka listener and Kafka Streams configuration.
- **Debezium:** Supplies change-data-capture envelopes that are normalized into common stream messages.
- **Fleet MDM:** Provides activity, host, policy, and software inventory events.
- **RMM:** Supplies command and script execution results for downstream state reconciliation.
- **Loki and Kafka:** Receive processed log and event outputs through destination-specific handlers.
- **Audit Services:** Record integrated-tool activity and remote-session context when audit handling is enabled.

## Related Documentation

The component pages above provide the detailed contracts, processing behavior, and architecture for each area of Stream Service Core. Start with [Kafka Listener](kafka-listener/kafka-listener.md) and [Event Deserializers](event-deserializers/event-deserializers.md) to follow the inbound path, then review [Enrichment Services](enrichment-services/enrichment-services.md) and [Message Handlers](message-handlers/message-handlers.md) for downstream processing.