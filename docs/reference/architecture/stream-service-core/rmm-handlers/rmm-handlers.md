# Rmm Handlers

## Overview

The Rmm Handlers module applies device execution results to persisted Remote Monitoring and Management (RMM) records. It belongs to the stream-processing layer and consumes deserialized Debezium messages representing agent results. The module contains two Spring components:

- `CommandExecutionHandler` settles tracked ad-hoc command executions.
- `ScriptExecutionHandler` settles saved script executions, aggregates scheduled runs, and completes device-online dispatch bookkeeping.

Both handlers correlate an incoming result with a persisted execution, classify the result into a domain status, store bounded output, record an audit event, and publish completion metrics. They deliberately ignore malformed, unmatched, or already-final records so that out-of-order delivery and duplicate events do not overwrite established state.

## Architectural Context

Rmm Handlers sits between the stream message and the RMM persistence and observability services. The enclosing stream service supplies the `MessageHandler` contract and the deserialized Debezium payload. RMM repositories provide correlation and persistence, while shared outcome, audit, and metrics services perform consistent post-processing.

```mermaid
flowchart LR
    Debezium["Deserialized Debezium Message"] --> Handler{"RMM Result Handler"}
    Handler --> Command["Command Execution Handler"]
    Handler --> Script["Script Execution Handler"]
    Command --> CommandRepo["Command Execution Repository"]
    Script --> ScriptRepo["Script Execution Repository"]
    Script --> DispatchRepo["Device Online Dispatch Repository"]
    Script --> Aggregator["Schedule Script Execution Aggregator"]
    Command --> Classifier["Execution Outcome Classifier"]
    Script --> Classifier
    Command --> Audit["Stream Audit"]
    Script --> Audit
    Command --> Metrics["RMM Execution Metrics"]
    Script --> Metrics
```

The handlers expose the common event-handler type and route results to different Mongo destinations:

| Handler | Event handler type | Destination | Correlation key |
| --- | --- | --- | --- |
| `CommandExecutionHandler` | `COMMON_TYPE` | `MONGO_COMMAND_HISTORY` | `machineId` plus `executionId` |
| `ScriptExecutionHandler` | `COMMON_TYPE` | `MONGO_HISTORY` | `machineId` plus `executionId` plus `scriptId` |

## Result Processing Lifecycle

The processing sequence is intentionally defensive. A result must contain the fields required for correlation before repository access occurs. Once a row is found, the handler rejects final state, classifies the agent report, writes the terminal data, and emits audit and metric side effects.

```mermaid
flowchart TD
    Start["Receive Debezium Result"] --> After{"Payload After Present?"}
    After -->|"No"| Drop["Log Warning and Stop"]
    After -->|"Yes"| Keys["Read Correlation Fields"]
    Keys --> Valid{"Required Keys Present?"}
    Valid -->|"No"| Invalid["Log Warning and Stop"]
    Valid -->|"Yes"| Find["Find Persisted Execution"]
    Find --> Found{"Matching Row Found?"}
    Found -->|"No"| Unmatched["Log Warning and Stop"]
    Found -->|"Yes"| Final{"Row Already Final?"}
    Final -->|"Yes"| Duplicate["Refuse Overwrite"]
    Final -->|"No"| Classify["Classify Agent Result"]
    Classify --> Store["Store Status, Metadata, and Bounded Output"]
    Store --> SideEffects["Record Audit and Completion Metrics"]
    SideEffects --> End["Processing Complete"]
```

## Shared Processing Semantics

### Payload Validation

Both handlers read `payload.after` from the deserialized Debezium message. A missing `after` node is treated as an unusable result and does not trigger a repository update. Required identifiers are read as nullable values and rejected when missing or blank.

`CommandExecutionHandler` requires `executionId` and `machineId`. `ScriptExecutionHandler` additionally requires `scriptId`. The extra script identifier is important because one scheduled run may reuse an `executionId` across multiple scripts; the three-part key prevents one script result from settling another script row.

### Outcome Classification

The handlers create an `AgentResultReport` from the result fields:

- `exitCode`
- `timedOut`
- `error`
- `failureReason`
- `cancelled`

The shared `ExecutionOutcomeClassifier` converts that report into an `ExecutionOutcome`, including the resulting `ExecutionStatus` and normalized failure reason. Script executions also pass whether the row is system-owned. A script is considered system-owned when its source is system-owned or when it has a software action attached. Command executions are classified as non-system-owned.

### Terminal State Protection

The handlers are safe against duplicate and late events:

- Command rows may be updated while `QUEUED` or `RUNNING`, and may also be updated for a non-final terminal state according to `ExecutionStatus.isFinal` and its failure reason.
- Script rows are rejected whenever `ExecutionStatus.isFinal` returns true.
- A rejected result is logged and produces no persistence, audit, or completion metric side effect.

This prevents a watchdog, cancellation path, or earlier duplicate frame from being overwritten by a later device result.

### Output Bounding

Standard output and standard error are converted to UTF-8 bytes and bounded by the maximum output size defined by the target document (`CommandExecution.MAX_OUTPUT_BYTES` or `ScriptExecution.MAX_OUTPUT_BYTES`). The stored value is accompanied by a boolean truncation marker. Null output remains null with a null marker, while output within the limit is stored unchanged and marked as not truncated.

The byte-oriented limit protects persistence from oversized agent responses. Decoding the bounded bytes with UTF-8 preserves valid leading code points and applies the runtime decoder's replacement behavior if a multi-byte sequence is cut at the boundary.

### Completion Side Effects

After saving the updated row, each handler:

1. Records the run end through `StreamAudit`.
2. Records a completion metric through `RmmExecutionMetrics`.
3. Logs the state transition and key result metadata.

The metric dimensions differ by execution kind. Commands report the classified outcome and dispatch time. Scripts additionally report execution source and package manager.

## Command Execution Handler

`CommandExecutionHandler` applies a device result to an ad-hoc `CommandExecution` record. It looks up the row with `CommandExecutionRepository.findByMachineIdAndExecutionId`, then updates the status, failure reason, timestamps, exit information, timeout flag, error, and bounded standard streams.

The handler uses `Destination.MONGO_COMMAND_HISTORY`, which identifies command history as the intended downstream destination. If no matching row exists, the result is logged as either an early result that arrived before dispatch persistence or an untracked batch command; it is not inserted speculatively.

### Command State Transition

```mermaid
stateDiagram-v2
    [*] --> Queued
    Queued --> Running
    Queued --> Terminal: "Agent result"
    Running --> Terminal: "Agent result"
    Terminal --> Terminal: "Duplicate or late result rejected"
    Queued --> Terminal: "Watchdog or cancellation"
    Running --> Terminal: "Watchdog or cancellation"
```

The handler sets `statusChangedAt` and `finishedAt` to the current instant when it accepts a result. It preserves the repository row as the source of dispatch metadata, including `dispatchedAt`, which is passed to completion metrics.

## Script Execution Handler

`ScriptExecutionHandler` applies a device result to a `ScriptExecution` record. It uses the exact compound lookup `machineId`, `executionId`, and `scriptId` through `ScriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptId`.

After accepting and saving the result, the handler performs two script-specific operations:

1. If the execution has a `scheduleId`, it invokes `ScheduleScriptExecutionAggregator.aggregate` with the tenant and execution identifiers. This allows a schedule-level result to be recomputed after an individual script completes.
2. It checks `DeviceOnlineDispatchRepository` for the matching tenant, machine, and schedule. When the dispatch is currently `DISPATCHED`, it changes it to `PROCESSED`. Missing rows and rows in another state are left unchanged.

A script without a schedule identifier is not treated as a device-online dispatch. This keeps ad-hoc and non-scheduled script executions from changing dispatch bookkeeping.

```mermaid
flowchart TD
    ScriptResult["Script Result"] --> ScriptLookup["Find by Machine, Execution, and Script"]
    ScriptLookup --> Apply["Apply Classified Outcome"]
    Apply --> Save["Save Script Execution"]
    Save --> Scheduled{"Schedule Identifier Present?"}
    Scheduled -->|"Yes"| Aggregate["Aggregate Scheduled Run"]
    Scheduled -->|"No"| DispatchCheck["Skip Device Online Dispatch Update"]
    Aggregate --> DispatchCheck
    DispatchCheck --> DispatchFound{"Dispatch Is DISPATCHED?"}
    DispatchFound -->|"Yes"| Processed["Mark Dispatch PROCESSED"]
    DispatchFound -->|"No"| Preserve["Leave Dispatch Unchanged"]
    Processed --> Complete["Audit and Metrics"]
    Preserve --> Complete
    Complete --> End["Complete"]
```

## Data Contract

The handlers consume result fields from `payload.after`. Fields are optional at the parsing layer unless they are required for correlation.

| Field | Type | Use |
| --- | --- | --- |
| `executionId` | String | Identifies the execution instance. Required by both handlers. |
| `machineId` | String | Identifies the device that ran the work. Required by both handlers. |
| `scriptId` | String | Identifies a script within a scheduled execution. Required by the script handler. |
| `exitCode` | Integer | Agent process exit code used in classification and history. |
| `executionTimeMs` | Long | Device-reported execution duration. |
| `timedOut` | Boolean | Indicates timeout and contributes to outcome classification. |
| `cancelled` | Boolean | Indicates cancellation and contributes to outcome classification. |
| `stdout` | String | Standard output, stored subject to the document byte limit. |
| `stderr` | String | Standard error, stored subject to the document byte limit. |
| `error` | String | Error detail supplied by the agent or transport. |
| `failureReason` | String | Agent-provided failure reason used by outcome classification. |

Absent optional values remain null in the persisted row. The `cancelled` flag is read with a false default when the JSON field is absent, while the other optional fields use nullable conversion helpers.

## Dependencies and Responsibilities

| Dependency | Responsibility in Rmm Handlers |
| --- | --- |
| `MessageHandler` | Defines the stream handler contract and handler metadata methods. |
| `DeserializedDebeziumMessage` | Provides the Debezium payload and its `after` document. |
| `IntegratedToolEnrichedData` | Carries the common enrichment parameter accepted by the handler contract. |
| Command or script repository | Finds the correlated row and persists the accepted terminal result. |
| `ExecutionOutcomeClassifier` | Normalizes agent result fields into an execution outcome. |
| `StreamAudit` | Records completion of the execution in the stream audit trail. |
| `RmmExecutionMetrics` | Records command or script completion telemetry. |
| `ScheduleScriptExecutionAggregator` | Recomputes scheduled-run state after a script result. |
| Device-online dispatch repository | Marks a completed scheduled device-online dispatch as processed. |

The handlers do not create missing execution rows, infer identifiers, or retry repository operations locally. Those concerns remain with dispatch persistence, stream delivery, and the surrounding service infrastructure.

## Operational Behavior

### Expected Logs

Useful warning logs identify malformed payloads, missing correlation fields, unmatched rows, and attempted overwrites of final state. Informational logs identify accepted result events and state transitions. Script processing also logs schedule aggregation and successful device-online dispatch completion.

### Ordering and Idempotency

Result events can arrive before their dispatch record is committed, or more than once. An unmatched result is therefore logged and discarded rather than treated as a new execution. A final-state guard provides idempotent behavior for duplicate or late events once the first result has been persisted.

The script handler's aggregation and device-online update occur after the script row is saved. The dispatch update is conditional on the current `DISPATCHED` state, preventing repeated results from repeatedly changing an already processed dispatch.

### Data Safety

The output limits prevent unbounded agent output from being written to Mongo history documents. The truncation flags make loss of output explicit to downstream readers. Terminal-state checks protect historical status and failure information from stale device events.

## Source Components

- [`CommandExecutionHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm/CommandExecutionHandler.java)
- [`ScriptExecutionHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm/ScriptExecutionHandler.java)

## Summary

Rmm Handlers is the result-application boundary for RMM command and script execution events. It combines strict correlation, shared outcome classification, terminal-state protection, bounded output persistence, audit recording, metrics, scheduled-run aggregation, and device-online dispatch completion. Together, these behaviors make the stream consumer resilient to malformed messages, duplicate delivery, late results, and oversized agent output while keeping command and script history consistent.