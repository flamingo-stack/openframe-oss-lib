# Rmm Enrichment Service

The Rmm Enrichment Service enriches native OpenFrame RMM execution-result events before they are routed to downstream event destinations. It implements the stream service's `DataEnrichmentService` contract and adds machine, organization, execution-origin, script-origin, tenant, and visibility metadata to a `DeserializedDebeziumMessage`.

Native RMM events identify the OpenFrame machine directly through `agentId`. Unlike external integrated-tool events, this path does not translate an external tool identifier through a tool connection. The service resolves the machine by its own identifier, then performs the same organization and tenant enrichment expected by the broader stream-processing pipeline.

## Responsibilities

The Rmm Enrichment Service has five primary responsibilities:

- Return an empty enrichment object for a null message.
- Resolve machine and organization metadata from the native RMM `agentId`.
- Resolve execution metadata from the Debezium `after` payload and RMM repositories.
- Hide test-run events from Loki event logging and Kafka Pinot destinations.
- Resolve and stamp the effective tenant identifier on both the enrichment object and the message.

The service is classified as `DataEnrichmentServiceType.RMM_RESULTS`.

## Position in the Stream Pipeline

The service is part of the stream service's enrichment layer. Deserialization produces a `DeserializedDebeziumMessage`; an enrichment coordinator can select this implementation by its `RMM_RESULTS` type and pass the returned `IntegratedToolEnrichedData` to downstream event mapping, handling, or publication logic.

```mermaid
flowchart LR
    DebeziumEvent["Debezium RMM Event"] --> Deserializer["Event Deserializer"]
    Deserializer --> Message["Deserialized Debezium Message"]
    Message --> Selector["Enrichment Service Selector"]
    Selector --> RmmService["Rmm Enrichment Service"]
    RmmService --> EnrichedData["Integrated Tool Enriched Data"]
    EnrichedData --> Handlers["Stream Handlers"]
    Message --> Handlers
    Handlers --> Destinations["Event Destinations"]
```

## Architecture Overview

The service is a Spring-managed singleton with constructor-injected collaborators. `ClusterTenantIdResolver` is optional because clustered deployments may provide it while simpler deployments can rely on `TenantIdProvider`.

```mermaid
flowchart TD
    Service["Rmm Enrichment Service"] --> MachineCache["Machine Id Cache Service"]
    Service --> TenantResolver["Cluster Tenant Id Resolver"]
    Service --> TenantProvider["Tenant Id Provider"]
    Service --> ScriptExecutionRepo["Script Execution Repository"]
    Service --> CommandExecutionRepo["Command Execution Repository"]
    Service --> ScriptRepo["Script Repository"]
    Service --> Enriched["Integrated Tool Enriched Data"]
    MachineCache --> Machine["Cached Machine Info"]
    MachineCache --> Organization["Cached Organization Info"]
    ScriptExecutionRepo --> ScriptExecution["Script Execution"]
    CommandExecutionRepo --> CommandExecution["Command Execution"]
    ScriptRepo --> Script["Script"]
```

## Collaborator Roles

### Machine Id Cache Service

`MachineIdCacheService` resolves a native machine from the event's `agentId`. When the machine exists, the service copies the machine identifier, hostname, and nickname into the enrichment result. It then uses the machine's organization identifier to retrieve cached organization data and copies the organization identifier and name when available.

An unknown machine does not fail processing. The service logs a warning and leaves machine and organization fields unset.

### Cluster Tenant Id Resolver

When present, `ClusterTenantIdResolver` determines the effective tenant from the tenant value already carried by the message. The resolved value is written to both the enrichment result and the message.

The resolver is injected with `@Autowired(required = false)`, so its absence is an intentional supported configuration state.

### Tenant Id Provider

When no cluster resolver is available, `TenantIdProvider` supplies the current tenant context. That value is also copied into the message so later processing stages see the same tenant identity.

### Script Execution Repository

`ScriptExecutionRepository` resolves a script execution by tenant and execution identifier. A matching execution contributes:

- `initiatedBy` to `userId`.
- `source` to `executionSource`.
- The execution's script identifier when the event does not provide one.
- The execution's test-run flag for destination filtering.

A null execution source is represented as `MANUAL`.

### Command Execution Repository

`CommandExecutionRepository` is used as a fallback when a matching script execution cannot be found. This allows command-result events to retain test-run filtering behavior even when their execution record is represented by `CommandExecution` rather than `ScriptExecution`.

### Script Repository

`ScriptRepository` resolves the script by tenant and script identifier. Its creation source is copied to `scriptCreationSource`. A missing creation source is represented as `MANUAL`.

## Enrichment Result

The result type, `IntegratedToolEnrichedData`, contains the following fields:

| Field | Source | Behavior |
| --- | --- | --- |
| `machineId` | Cached machine | Set when `agentId` resolves to a machine. |
| `hostname` | Cached machine | Set with machine metadata. |
| `nickname` | Cached machine | Set with machine metadata. |
| `organizationId` | Cached organization | Set when the machine's organization is cached. |
| `organizationName` | Cached organization | Set when organization data is available. |
| `userId` | Script execution | Set from `initiatedBy`. |
| `executionSource` | Script execution | Uses the stored source or `MANUAL`. |
| `scriptCreationSource` | Script | Uses the stored creation source or `MANUAL`. |
| `tenantId` | Cluster resolver or tenant provider | Always set when tenant resolution supplies a value. |

Unset or unavailable values remain null. The service does not synthesize machine, organization, user, or script metadata when its source data is unavailable.

## Machine And Organization Enrichment

Native RMM events provide the OpenFrame machine identifier in `agentId`. The lookup is intentionally direct:

```mermaid
sequenceDiagram
    participant Message as Debezium Message
    participant Service as Rmm Enrichment Service
    participant Cache as Machine Id Cache Service
    participant Result as Enriched Data
    Message->>Service: Read agentId
    Service->>Cache: Find machine by machineId
    alt machine found
        Cache-->>Service: Cached machine info
        Service->>Result: Set machineId, hostname, nickname
        Service->>Cache: Find organization by organizationId
        alt organization found
            Cache-->>Service: Cached organization info
            Service->>Result: Set organizationId and organizationName
        else organization missing
            Cache-->>Service: No organization
        end
    else machine missing
        Cache-->>Service: No machine
        Service->>Service: Log warning and continue
    end
```

If `agentId` is null, machine enrichment returns immediately. This means a malformed or partial event can still receive execution and tenant enrichment.

## Execution And Script Enrichment

Execution enrichment reads three fields from the Debezium `after` object:

- `tenantId`
- `executionId`
- `scriptId`

The helper used to read these fields treats a missing node, JSON null, and blank text as absent. Execution processing stops when either `tenantId` or `executionId` is absent.

```mermaid
flowchart TD
    Start["Read Debezium After Payload"] --> Required{{"Tenant And Execution Id Present?"}}
    Required -->|"No"| Skip["Skip Execution Enrichment"]
    Required -->|"Yes"| FindScriptExecution["Find Script Execution"]
    FindScriptExecution --> Found{{"Script Execution Found?"}}
    Found -->|"Yes"| Stamp["Stamp User And Execution Source"]
    Found -->|"No"| TestFallback["Check Command Execution"]
    Stamp --> TestCheck["Determine Test Run"]
    TestFallback --> TestCheck
    TestCheck --> Hidden{{"Test Run?"}}
    Hidden -->|"Yes"| Exclude["Exclude Loki And Kafka Pinot"]
    Hidden -->|"No"| ScriptId["Resolve Script Id"]
    Exclude --> ScriptId
    ScriptId --> ScriptPresent{{"Script Id Present?"}}
    ScriptPresent -->|"No"| Complete["Complete Execution Enrichment"]
    ScriptPresent -->|"Yes"| FindScript["Find Script By Tenant And Id"]
    FindScript --> Creation["Set Script Creation Source"]
    Creation --> Complete
```

The event's `scriptId` takes precedence. If it is absent, the service uses the script identifier from the resolved `ScriptExecution`. If no script identifier is available, script lookup is skipped.

A repository or mapping failure in this phase is caught and logged with the tenant and execution identifiers. The service then returns the enrichment accumulated up to that point rather than failing the whole event flow.

## Test-Run Destination Filtering

Test runs are hidden from two destinations:

- `Destination.LOKI_EVENT_LOG`
- `Destination.KAFKA_PINOT`

The service sets these destinations on the source `DeserializedDebeziumMessage` through `setExcludedDestinations`. It does not remove the event from processing entirely; other handlers or destinations can continue to process it.

The test-run decision follows this order:

1. If a `ScriptExecution` was found, use `ScriptExecution.isTestRun()`.
2. Otherwise, query `CommandExecutionRepository` by tenant and execution identifier.
3. If no command execution is found, treat the event as a normal run.

## Tenant Resolution

Tenant enrichment is independent of machine and execution enrichment. It supports two deployment modes:

```mermaid
flowchart TD
    TenantStart["Start Tenant Enrichment"] --> ResolverAvailable{{"Cluster Resolver Available?"}}
    ResolverAvailable -->|"Yes"| ResolveCluster["Resolve From Message Tenant"]
    ResolverAvailable -->|"No"| ResolveCurrent["Read Tenant Provider Context"]
    ResolveCluster --> SetTenant["Set Enriched Tenant Id"]
    ResolveCurrent --> SetTenant
    SetTenant --> CopyMessage["Copy Tenant Id To Message"]
    CopyMessage --> TenantDone["Tenant Enrichment Complete"]
```

With a cluster resolver, the service calls `resolveTenantId(message.getTenantId())`. Without one, it calls `tenantIdProvider.getTenantId()`. In both cases, the resulting value is copied to `message.tenantId` to keep the mutable event and returned metadata consistent.

## Public Contract

The implementation exposes two contract methods:

### `getExtraParams(DeserializedDebeziumMessage message)`

Creates an empty `IntegratedToolEnrichedData`, enriches it from machine, execution, and tenant sources, and returns it. A null message returns the empty object without dereferencing the message.

### `getType()`

Returns `DataEnrichmentServiceType.RMM_RESULTS`, allowing the stream pipeline to select this service for native RMM result events.

## Processing Characteristics

### Best-Effort Enrichment

Missing cache entries, absent payload fields, missing repository records, and absent optional collaborators do not automatically reject an event. The service preserves partial enrichment and lets downstream processing continue.

### Direct Native Machine Identity

The service uses `agentId` as the OpenFrame machine identifier. It does not use the external-tool `ToolConnection.agentToolId` mapping required by external integrations.

### Mutable Message Metadata

In addition to returning enrichment data, the service mutates the source message for tenant propagation and, for test runs, destination exclusion. Consumers should therefore treat the input message as an enriched processing context after invocation.

### Repository Access During Enrichment

A single event can require cache access for machine and organization data, a script-execution lookup, an optional command-execution fallback, and a script lookup. Deployments should account for these calls when sizing repository and cache capacity.

## Failure And Edge-Case Behavior

| Condition | Result |
| --- | --- |
| Message is null | Return an empty enrichment object. |
| `agentId` is absent | Skip machine and organization enrichment. |
| Machine is not cached | Log a warning and continue without machine fields. |
| Organization is not cached | Keep machine fields and leave organization fields unset. |
| `after` payload is absent | Skip execution and script lookup. |
| Tenant or execution identifier is blank | Skip execution enrichment. |
| Script execution is absent | Check command execution for test-run status. |
| Script identifier is absent | Skip script creation-source lookup. |
| Repository lookup throws | Log a warning and preserve prior enrichment. |
| Cluster resolver is absent | Use the tenant provider. |
| Test run is detected | Exclude Loki event log and Kafka Pinot destinations. |

## Operational Considerations

- Monitor warnings for `Native RMM event references unknown machineId`, which indicate stale cache data, delayed machine synchronization, or an invalid event identifier.
- Monitor `Failed to resolve the run origin` warnings for repository availability, tenant mismatches, malformed execution records, or inconsistent script references.
- Ensure the tenant context is available when the cluster resolver is not configured.
- Keep machine and organization cache data synchronized with the identifiers emitted by native RMM agents.
- Preserve the `after` payload fields required for execution enrichment when configuring Debezium publication or event transformation.

## Source Location

The implementation is located in [`RmmEnrichmentService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/rmm/RmmEnrichmentService.java).
