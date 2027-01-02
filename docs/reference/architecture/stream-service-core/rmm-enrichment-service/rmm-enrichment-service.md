# Rmm Enrichment Service

The Rmm Enrichment Service enriches native OpenFrame RMM execution-result events before they are handled by the stream-processing pipeline. It resolves machine and organization context from the native RMM `agentId`, adds execution-origin metadata from RMM persistence, determines the script creation source, applies test-run visibility rules, and assigns the canonical tenant identifier.

The service is implemented in [`RmmEnrichmentService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/rmm/RmmEnrichmentService.java). It is a Spring service implementing the stream module's `DataEnrichmentService<DeserializedDebeziumMessage>` contract.

## Purpose and Scope

Rmm Enrichment Service handles native OpenFrame RMM events, including script execution results and the planned command execution result path. Its main distinction from the external integrated-tool enrichment path is machine identity resolution:

- Native RMM events carry the OpenFrame machine identifier directly in `agentId`.
- The service looks up the machine by that identifier without translating an external tool agent identifier through a tool connection.
- Organization information is obtained from the machine's cached organization reference.
- Execution metadata is resolved from script-execution and command-execution repositories.
- Test runs are hidden from the Loki event-log and Kafka Pinot destinations.

The service does not perform the execution itself and does not mutate the underlying RMM records. It enriches the in-flight message and returns a separate `IntegratedToolEnrichedData` value.

## Position in the Stream Pipeline

Rmm Enrichment Service belongs to the stream service's enrichment-services area and is selected by the `DataEnrichmentServiceType.RMM_RESULTS` type. The surrounding stream pipeline supplies a deserialized Debezium message and consumes the enriched context alongside the original event.

```mermaid
flowchart LR
    Debezium["Debezium RMM Event"] --> Deserialize["Event Deserialization"]
    Deserialize --> Select["Select RMM_RESULTS Enricher"]
    Select --> Enrichment["Rmm Enrichment Service"]
    Enrichment --> Context["IntegratedToolEnrichedData"]
    Enrichment --> Message["Updated DeserializedDebeziumMessage"]
    Context --> Handlers["Downstream Stream Handlers"]
    Message --> Handlers
```

The service shares the enriched-data contract with the external integrated-tool service. The related implementation is [`IntegratedToolDataEnrichmentService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/IntegratedToolDataEnrichmentService.java), but Rmm Enrichment Service adds RMM execution and script metadata and uses native machine identity semantics.

## Architecture Overview

The service is a coordination layer over four categories of dependency:

1. **Machine and organization cache** — resolves machine identity, hostname, nickname, and organization details.
2. **Tenant resolution** — chooses either the cluster tenant provider or the optional shared-cluster resolver.
3. **RMM repositories** — retrieves script execution, command execution, and script creation metadata.
4. **Event models** — reads event fields from `DeserializedDebeziumMessage` and writes enrichment fields to `IntegratedToolEnrichedData`.

```mermaid
flowchart TD
    Service["Rmm Enrichment Service"] --> Cache["MachineIdCacheService"]
    Cache --> Machine["CachedMachineInfo"]
    Cache --> Organization["CachedOrganizationInfo"]
    Service --> TenantProvider["TenantIdProvider"]
    Service --> TenantResolver["Optional ClusterTenantIdResolver"]
    Service --> ScriptExecutionRepo["ScriptExecutionRepository"]
    Service --> CommandExecutionRepo["CommandExecutionRepository"]
    Service --> ScriptRepo["ScriptRepository"]
    Service --> Input["DeserializedDebeziumMessage"]
    Service --> Output["IntegratedToolEnrichedData"]
```

## Constructor Dependencies

| Dependency | Role | Required behavior |
|---|---|---|
| `MachineIdCacheService` | Looks up a native machine and its organization | Required; missing records produce a warning and partial enrichment |
| `ClusterTenantIdResolver` | Maps a message tenant identifier to a canonical tenant in shared clusters | Optional; when absent, the service uses `TenantIdProvider` |
| `TenantIdProvider` | Supplies the tenant identifier for a tenant-specific cluster | Required fallback for tenant enrichment |
| `ScriptExecutionRepository` | Finds the script execution row by tenant and execution identifier | Required for execution origin and test-run metadata |
| `CommandExecutionRepository` | Fallback lookup for command execution test-run status | Required for command-result events when no script execution row exists |
| `ScriptRepository` | Resolves the script's creation source | Required when a script identifier is available |

The optional resolver is injected with `@Autowired(required = false)`. This allows the same service to operate in a tenant-specific cluster and in a shared cluster without requiring a resolver bean in every deployment.

## Enrichment Contract

The input model is [`DeserializedDebeziumMessage`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/model/fleet/debezium/DeserializedDebeziumMessage.java). The output model is [`IntegratedToolEnrichedData`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/model/fleet/debezium/IntegratedToolEnrichedData.java).

| Output field | Source | When populated |
|---|---|---|
| `machineId` | `CachedMachineInfo.machineId` | A cached machine matches `message.agentId` |
| `hostname` | `CachedMachineInfo.hostname` | A cached machine matches `message.agentId` |
| `nickname` | `CachedMachineInfo.nickname` | A cached machine matches `message.agentId` |
| `organizationId` | `CachedOrganizationInfo.organizationId` | The machine has a resolvable organization |
| `organizationName` | `CachedOrganizationInfo.name` | The machine has a resolvable organization |
| `userId` | `ScriptExecution.initiatedBy` | A script execution row is found |
| `executionSource` | `ScriptExecution.source` | A script execution row is found; defaults to `MANUAL` when source is null |
| `scriptCreationSource` | `Script.creationSource` | A script is resolved; defaults to `MANUAL` when creation source is null |
| `tenantId` | `TenantIdProvider` or `ClusterTenantIdResolver` | Tenant enrichment always runs for a non-null message |

A missing lookup does not cause the whole enrichment operation to fail. The returned object may therefore contain only the fields that could be resolved.

## Main Processing Flow

`getExtraParams` creates an empty result first. A null message returns that empty result immediately. For a non-null message, processing occurs in three stages: machine enrichment, execution enrichment, and tenant enrichment.

```mermaid
flowchart TD
    Start["getExtraParams called"] --> IsNull{{"Message is null?"}}
    IsNull -->|"Yes"| Empty["Return empty enrichment"]
    IsNull -->|"No"| MachineStage["Resolve machine and organization"]
    MachineStage --> ExecutionStage["Resolve execution and script metadata"]
    ExecutionStage --> TenantStage["Resolve canonical tenant"]
    TenantStage --> Return["Return enriched data"]
```

The ordering is significant for the normal path: machine data is available before repository enrichment, while tenant resolution is applied last and also updates `message.tenantId`.

## Machine and Organization Enrichment

The machine stage reads `message.agentId` as the native OpenFrame machine identifier and calls `MachineIdCacheService.getMachineByMachineId`. If `agentId` is absent, the stage returns without changing the result. If the cache has no matching machine, the service logs a warning containing the unknown identifier and continues.

When a machine is found, the service copies its machine ID, hostname, and nickname. It then uses the machine's organization ID to retrieve cached organization information. Organization fields are copied only when that second cache lookup succeeds.

```mermaid
sequenceDiagram
    participant Event as "DeserializedDebeziumMessage"
    participant Service as "Rmm Enrichment Service"
    participant Cache as "MachineIdCacheService"
    participant Result as "IntegratedToolEnrichedData"
    Event->>Service: Read agentId
    Service->>Cache: getMachineByMachineId(agentId)
    Cache-->>Service: CachedMachineInfo or null
    alt machine found
        Service->>Result: Set machineId, hostname, nickname
        Service->>Cache: getOrganization(machine.organizationId)
        Cache-->>Service: CachedOrganizationInfo or null
        Service->>Result: Set organization fields when present
    else machine missing
        Service->>Service: Log warning and continue
    end
```

This direct lookup is the native RMM difference from external tool events. External events may require an agent-to-machine translation; native RMM events already identify the OpenFrame machine.

## Execution and Script Enrichment

Execution enrichment reads the Debezium `after` payload. The helper `afterOf` safely returns null when the message payload is absent. The `text` helper then extracts non-null, non-blank values for `tenantId`, `executionId`, and `scriptId`.

If either `tenantId` or `executionId` is missing, repository enrichment stops. Otherwise, the service performs these operations:

1. Find the script execution with `findFirstByTenantIdAndExecutionId`.
2. If found, copy the initiating user and execution source.
3. Determine whether the event is a test run.
4. Hide test-run events from the configured destinations.
5. Resolve the script identifier from the event, or fall back to the script execution row.
6. Find the script and copy its creation source.

```mermaid
flowchart TD
    Payload["Read payload.after"] --> Fields["Read tenantId and executionId"]
    Fields --> Identifiers{{"Both identifiers present?"}}
    Identifiers -->|"No"| Stop["Skip repository enrichment"]
    Identifiers -->|"Yes"| ExecutionLookup["Find ScriptExecution"]
    ExecutionLookup --> Found{{"ScriptExecution found?"}}
    Found -->|"Yes"| Stamp["Set userId and executionSource"]
    Found -->|"No"| TestFallback["Check CommandExecution"]
    Stamp --> TestCheck["Determine test-run status"]
    TestFallback --> TestCheck
    TestCheck --> Hidden{{"Test run?"}}
    Hidden -->|"Yes"| Exclude["Exclude Loki event log and Kafka Pinot"]
    Hidden -->|"No"| ScriptId["Resolve scriptId"]
    Exclude --> ScriptId
    ScriptId --> ScriptFound{{"scriptId available?"}}
    ScriptFound -->|"No"| Done["Finish execution enrichment"]
    ScriptFound -->|"Yes"| ScriptLookup["Find Script and copy creation source"]
    ScriptLookup --> Done
```

### Execution Origin

`ScriptExecution.initiatedBy` becomes `userId`. Its `source` becomes `executionSource`. A null execution source is normalized to `ExecutionSource.MANUAL`, so the output does not lose the semantic default when older or incomplete records omit the source.

### Script Creation Origin

The event's `scriptId` takes precedence. If the event does not contain one but a script execution was found, the service uses `ScriptExecution.scriptId`. The script's `creationSource` becomes `scriptCreationSource`, with `ScriptCreationSource.MANUAL` as the null default.

### Test-Run Visibility

The service treats a script execution row as the primary source of test-run status. If that row is unavailable, it queries `CommandExecutionRepository` using the same tenant and execution identifiers. For a test run, it sets `message.excludedDestinations` to:

- `Destination.LOKI_EVENT_LOG`
- `Destination.KAFKA_PINOT`

This changes downstream destination handling without discarding the event from the entire stream.

## Tenant Resolution

Tenant handling supports two deployment modes:

- **Tenant-specific cluster:** when no `ClusterTenantIdResolver` is available, `TenantIdProvider.getTenantId()` supplies the tenant.
- **Shared cluster:** when the resolver is available, `resolveTenantId(message.getTenantId())` converts the event's cluster-scoped tenant value into the canonical tenant identifier.

In both modes, the resolved value is written to the output and back to `message.tenantId`.

```mermaid
flowchart TD
    TenantStart["Tenant enrichment"] --> Resolver{{"ClusterTenantIdResolver available?"}}
    Resolver -->|"No"| Provider["TenantIdProvider.getTenantId()"]
    Resolver -->|"Yes"| Shared["Resolve message.tenantId"]
    Provider --> SetTenant["Set enriched tenantId"]
    Shared --> SetTenant
    SetTenant --> UpdateMessage["Set message.tenantId"]
```

## Error and Null Handling

The implementation is intentionally tolerant of incomplete event data:

- A null message returns an empty `IntegratedToolEnrichedData` instance.
- A missing `agentId` skips machine lookup.
- An unknown machine produces a warning and leaves machine and organization fields unset.
- A missing payload, `tenantId`, or `executionId` skips execution lookup.
- A missing execution can still be followed by a command-execution test-run lookup.
- A missing `scriptId` ends script-source enrichment after the test-run decision.
- Exceptions during execution and script repository resolution are caught, logged with tenant and execution identifiers, and do not prevent tenant enrichment from running.

The machine cache calls and tenant provider are outside the execution repository `try` block, so deployment configuration and cache failures follow the surrounding stream service's error behavior rather than being silently converted into partial execution metadata.

## Data and Ownership Boundaries

Rmm Enrichment Service reads data across stream and data layers but keeps ownership clear:

```mermaid
flowchart LR
    EventModel["Stream Event Models"] --> Service["Rmm Enrichment Service"]
    MachineCache["Redis Machine and Organization Cache"] --> Service
    ExecutionStore["RMM Execution Repositories"] --> Service
    ScriptStore["RMM Script Repository"] --> Service
    Service --> EnrichedModel["IntegratedToolEnrichedData"]
    Service --> EventMutation["Excluded Destinations and Tenant on Message"]
```

The service owns orchestration and normalization. The cache and repositories remain responsible for persistence access, while downstream handlers remain responsible for consuming the enriched result and honoring excluded destinations.

## Operational Considerations

### Observability

A warning is emitted when an event references an unknown native machine. A second warning is emitted when execution or script-origin resolution fails, including the tenant and execution identifiers and the original exception. These logs are the primary indicators of cache drift, stale event references, or repository availability problems.

### Partial Enrichment

Consumers should treat enrichment fields as optional. A valid event can lack machine, organization, execution, or script metadata because the referenced record may not yet be available, may have been removed, or may not apply to the event variant.

### Test Data Routing

Test runs remain available to the processing pipeline but are excluded from the Loki event-log and Kafka Pinot destinations. Any downstream component that introduces additional destinations should preserve the meaning of `excludedDestinations` rather than interpreting it as a global event skip.

## Extension Points

The class is structured for adding further native RMM event types without changing the core enrichment contract:

- Add event-specific identifier extraction in the execution stage.
- Extend test-run fallback logic when a new execution record type is introduced.
- Add fields to `IntegratedToolEnrichedData` when downstream consumers need more context.
- Keep native machine lookup by OpenFrame machine ID unless the event schema changes.
- Preserve tenant normalization and message mutation so shared-cluster routing remains consistent.

The service currently reports `DataEnrichmentServiceType.RMM_RESULTS`, which is the integration point for selecting this implementation for RMM result events.

## Source References

- [RmmEnrichmentService.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/rmm/RmmEnrichmentService.java)
- [IntegratedToolDataEnrichmentService.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/service/IntegratedToolDataEnrichmentService.java)
- [DeserializedDebeziumMessage.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/model/fleet/debezium/DeserializedDebeziumMessage.java)
- [IntegratedToolEnrichedData.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/model/fleet/debezium/IntegratedToolEnrichedData.java)
