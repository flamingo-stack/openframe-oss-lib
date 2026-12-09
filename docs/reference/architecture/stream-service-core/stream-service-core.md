# Stream Service Core

## Overview

Stream Service Core is the Java library that provides OpenFrame’s event-processing pipeline for Kafka and Debezium data. Published as `com.openframe.oss:openframe-stream-service-core` version `7.3.41`, it receives tenant-cluster events, converts provider-specific payloads into normalized models, enriches them with OpenFrame context, and routes them to handlers and downstream destinations.

The module is located at:

`openframe-stream-service-core/src/main/java/com/openframe/stream`

It contains 48 indexed components organized into Kafka configuration, deserialization, enrichment, event mapping, message handling, RMM processing, software reconciliation, fleet models, and supporting utilities.

## Architecture Overview

```mermaid
flowchart LR
    Kafka[\"Kafka and Debezium Events\"] --> Listener[\"Kafka Listener\"]
    Listener --> Deserializers[\"Event Deserializers\"]
    Deserializers --> Enrichment[\"Enrichment Services\"]
    Enrichment --> Mapping[\"Event Mapping\"]
    Mapping --> Handlers[\"Message Handlers\"]
    Handlers --> KafkaOut[\"Kafka Destinations\"]
    Handlers --> Loki[\"Loki Event Storage\"]
    Handlers --> Rmm[\"RMM Handlers\"]
    Handlers --> Software[\"Software Handlers\"]
    Models[\"Fleet Models\"] --> Deserializers
    Models --> Enrichment
    Config[\"Kafka Config\"] --> Listener
    Config --> KafkaOut
    Util[\"Util\"] --> Deserializers
    Util --> Handlers
```

The processing boundary is intentionally separated into stages:

1. **Kafka Listener** receives records and identifies their message types.
2. **Event Deserializers** convert provider-specific payloads into `DeserializedDebeziumMessage`.
3. **Enrichment Services** add tenant, organization, machine, host, and execution context.
4. **Event Mapping** translates provider event names into canonical `UnifiedEventType` values.
5. **Message Handlers** validate, transform, route, publish, and persist events.
6. **Specialized Handlers** process RMM execution results and Fleet software changes.

## Data Flow

```mermaid
sequenceDiagram
    participant Kafka as Kafka
    participant Listener as Kafka Listener
    participant Processor as Stream Processor
    participant Enricher as Enrichment Service
    participant Handler as Message Handler
    participant Destination as Event Destination

    Kafka->>Listener: Debezium record and message type
    Listener->>Processor: CommonDebeziumMessage
    Processor->>Processor: Select deserializer
    Processor->>Enricher: Deserialized event
    Enricher-->>Processor: Integrated tool context
    Processor->>Handler: Enriched event
    Handler->>Destination: Publish or persist result
```

## Core Components Documentation

### Kafka Config

Provides Spring configuration for Kafka Streams, JSON serializers and deserializers, Kafka header conversion, and execution-outcome classification. It supplies runtime beans used by the listener and stream-processing components rather than defining business handlers.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/config`

### Kafka Listener

Acts as the Kafka ingress boundary for integrated-tool Debezium events. It subscribes to configured topics, reads the message-type header, and delegates records to `GenericJsonMessageProcessor`.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/listener`

### Event Deserializers

Normalize Fleet MDM, RMM, operating-system update, remote-session, identity, SaaS audit, and access-change events into the shared `DeserializedDebeziumMessage` representation.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/deserializer`

### Enrichment Services

Add tenant, organization, machine, host, execution, and event context. The services support both Kafka Streams enrichment and synchronous enrichment of deserialized Debezium messages.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/enrichment`

### RMM Enrichment Service

Handles native OpenFrame RMM result events. It resolves machines and organizations from `agentId`, adds execution metadata, applies tenant context, and suppresses test-run events from selected destinations.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/enrichment/rmm`

### Event Mapping

Maps provider-specific event identifiers to canonical `UnifiedEventType` values and supplies human-readable Fleet activity descriptions.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/mapping`

### Message Handlers

Provides the common dispatch and delivery boundary for Debezium-derived events. Handlers validate messages, interpret Debezium operations, transform records, publish Kafka events, and persist tool-event logs to Loki.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/handler`

### RMM Handlers

Processes command and script execution results, correlates them with persisted executions, classifies outcomes, updates execution history, records metrics, and completes scheduled-run state transitions.

Core components include `CommandExecutionHandler` and `ScriptExecutionHandler`.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm`

### Software Handlers

Reconciles Fleet host-software events into tenant- and machine-scoped `DeviceSoftware` records. `DeviceSoftwareHandler` performs filtering, deduplication, resolution, transformation, and authoritative host-level reconciliation.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software`

### Fleet Models

Defines typed data contracts for Fleet activity, host-activity relationships, and policy-membership records. These models are used by deserializers, enrichment services, mapping, and handlers.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/model/fleet`

### Util

Contains shared stream-processing utilities. `TimestampParser` defensively converts ISO 8601 timestamps from CDC events into epoch milliseconds without interrupting processing when input is malformed.

Path: `openframe-stream-service-core/src/main/java/com/openframe/stream/util`

## Module Boundaries

Stream Service Core owns event ingestion, normalization, enrichment, routing, and specialized stream handlers. It does not own the external Kafka broker, persistence implementations, or service-specific APIs. Those concerns are supplied by surrounding OpenFrame libraries and services that consume the normalized events.