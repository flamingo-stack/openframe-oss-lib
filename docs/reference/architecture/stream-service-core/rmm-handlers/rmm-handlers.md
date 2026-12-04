# Rmm Handlers

The Rmm Handlers module is the result-processing boundary for remote management and monitoring (RMM) executions in the stream service. It consumes deserialized Debezium result events, correlates each event with a persisted command or script execution, classifies the agent outcome, stores terminal execution data, records metrics, and performs the additional state transitions required by scheduled script runs.

The module contains two Spring components:

- `CommandExecutionHandler` processes command result events and updates batch command history.
- `ScriptExecutionHandler` processes script result events, updates script history, aggregates scheduled runs, and closes device-online dispatch records.

Both handlers implement `MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData>` and therefore participate in the stream-service message-handler pipeline rather than exposing an HTTP endpoint.

## Module Location

The implementation is in the `openframe-stream-service-core` artifact:

- `openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm/CommandExecutionHandler.java`
- `openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm/ScriptExecutionHandler.java`

Source files: [CommandExecutionHandler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm/CommandExecutionHandler.java) and [ScriptExecutionHandler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/rmm/ScriptExecutionHandler.java).

## Purpose and Responsibilities

Rmm Handlers turn agent result payloads into durable execution outcomes. Their responsibilities are deliberately narrow:

1. Read the `after` record from a deserialized Debezium message.
2. Validate the correlation fields required to find the persisted execution.
3. Load the corresponding command or script execution through an RMM repository.
4. Reject duplicate or stale results that would overwrite a final outcome.
5. Classify exit code, timeout, and error information with `ExecutionOutcomeClassifier`.
6. Persist status, timestamps, output, failure reason, and execution metadata.
7. Record completion metrics through `RmmExecutionMetrics`.
8. Apply workflow-specific follow-up transitions for scheduled scripts.

The handlers do not dispatch commands, deserialize Kafka payloads, or define the execution-status policy. Those concerns belong to adjacent stream-service components and are injected into this module through repositories and services.

## Architecture Overview

```mermaid
flowchart LR
    Agent["RMM Agent"] --> ResultEvent["RMM Result Event"]
    ResultEvent --> Deserializer["Result Deserializer"]
    Deserializer --> Message["Deserialized Debezium Message"]
    Message --> Router["Message Handler Router"]
    Router --> CommandHandler["Command Execution Handler"]
    Router --> ScriptHandler["Script Execution Handler"]
    CommandHandler --> CommandRepo["Command Execution Repository"]
    ScriptHandler --> ScriptRepo["Script Execution Repository"]
    CommandHandler --> Classifier["Execution Outcome Classifier"]
    ScriptHandler --> Classifier
    CommandHandler --> Metrics["RMM Execution Metrics"]
    ScriptHandler --> Metrics
    ScriptHandler --> Aggregator["Schedule Script Execution Aggregator"]
    ScriptHandler --> DispatchRepo["Device Online Dispatch Repository"]
```

The deserializer and router select a handler using the handler's destination. The command and script paths share outcome classification, output handling, persistence, and metrics concepts, but use different repositories and correlation keys.

## Handler Registration

Both components are Spring `@Component` beans created with Lombok `@RequiredArgsConstructor` and instrumented with `@Slf4j`. They return the following routing metadata:

| Handler | Event handler type | Destination | Primary persisted record |
| --- | --- | --- | --- |
| `CommandExecutionHandler` | `EventHandlerType.COMMON_TYPE` | `Destination.MONGO_COMMAND_HISTORY` | `CommandExecution` |
| `ScriptExecutionHandler` | `EventHandlerType.COMMON_TYPE` | `Destination.MONGO_HISTORY` | `ScriptExecution` |

The destination separates command history from general RMM script history. Both handlers accept `IntegratedToolEnrichedData` as the extra parameter, although the current result-update logic primarily uses the Debezium message payload.

## Common Result Processing

Each handler follows the same defensive processing sequence:

1. Obtain `message.getPayload().getAfter()` when the message and payload are present.
2. Log and return when `after` is absent.
3. Read scalar fields through null-safe helper methods.
4. Validate the identifiers needed for repository lookup.
5. Find the persisted execution.
6. Log and return when the row is missing, which can occur when a result arrives before dispatch persistence or when the event is not tracked history.
7. Refuse to overwrite a final result.
8. Build an `AgentResultReport` and classify it.
9. Update and save the execution row.
10. Record completion metrics.

Missing fields are treated as an unprocessable result rather than as a failed execution. This prevents an incomplete event from corrupting execution history.

## Command Execution Handler

`CommandExecutionHandler` is the command counterpart of the script result handler. It updates a persisted `CommandExecution` row after a command result event is received.

### Correlation Strategy

The handler reads:

- `executionId`
- `machineId`

It looks up the row with `findByMachineIdAndExecutionId(machineId, executionId)`. The lookup intentionally does not include a tenant identifier. Command results are processed before tenant enrichment, and the lookup mirrors the command-result deserialization pipeline.

The handler requires both identifiers to be non-null and non-blank. If either is missing, it logs a warning and stops without changing persistence.

### Result Fields

The handler copies these values from the event's `after` object:

| Event field | Stored meaning |
| --- | --- |
| `exitCode` | Agent process exit code |
| `executionTimeMs` | Agent-reported execution duration |
| `timedOut` | Whether the agent timed out |
| `stdout` | Standard output, subject to byte truncation |
| `stderr` | Standard error, subject to byte truncation |
| `error` | Error detail |
| `failureReason` | Agent-provided failure reason used during classification |

It sets the new status and failure reason from `ExecutionOutcome`, updates `statusChangedAt` and `finishedAt` to the current time, and stores all available execution metadata.

### Terminal-State Protection

The command handler accepts a row when its status is `RUNNING`. It also permits a non-final terminal status, allowing a watchdog or an intermediate state to be replaced by the authoritative agent result. A status that is already final is protected from overwrite. This makes duplicate result delivery and watchdog races safe: the first final result wins.

### Output Truncation

Command output is encoded as UTF-8 and limited to `CommandExecution.MAX_OUTPUT_BYTES`. The handler stores both the retained value and a Boolean truncation marker for standard output and standard error. Values within the limit are retained unchanged and marked `false`; null values remain null with a null marker.

The implementation slices the UTF-8 byte array before decoding, so the resulting string can contain a replacement character if a multibyte sequence ends at the limit. The persisted byte bound is prioritized over preserving the final Unicode code point.

### Completion Metrics

After saving, the handler calls `recordCommandCompleted` with the classified outcome, dispatch time, and completion time. Metrics are therefore emitted only after the execution row has been updated successfully.

## Script Execution Handler

`ScriptExecutionHandler` updates a `ScriptExecution` row for an RMM script result. In addition to recording the result, it coordinates schedule-level aggregation and device-online dispatch completion.

### Correlation Strategy

The handler requires three identifiers:

- `executionId`
- `machineId`
- `scriptId`

It calls `findByMachineIdAndExecutionIdAndScriptId(machineId, executionId, scriptId)`. The script identifier is essential because one scheduled run can share an execution identifier across multiple scripts. Using only execution and machine identifiers could select more than one row.

### Result Persistence

The script handler stores the same result fields as the command handler and applies the same UTF-8 output limit, but uses `ScriptExecution.MAX_OUTPUT_BYTES`. It calls `recordScriptCompleted` with additional script context:

- The classified outcome
- The execution source
- The package manager
- The dispatch timestamp
- The completion timestamp

### System-Owned Execution Classification

Before classifying the result, the handler determines whether the execution is system-owned. An execution is treated as system-owned when its source reports `isSystemOwned()` or when it has a software action. That Boolean is passed to `ExecutionOutcomeClassifier`, allowing system-managed scripts to follow the classifier's system-specific policy.

### Schedule Aggregation

After a matching script row is found and processed, the handler checks `scheduleId`. When present, it calls `ScheduleScriptExecutionAggregator.aggregate(tenantId, executionId)`. This consolidates the results of scripts belonging to the same scheduled run after an individual script result has been persisted.

A script without a schedule identifier does not trigger aggregation.

### Device-Online Dispatch Completion

The handler also checks whether the script belongs to a device-online dispatch. When `scheduleId` is present, it searches for a matching record by tenant, machine, and schedule:

`findByTenantIdAndMachineIdAndScheduleId(tenantId, machineId, scheduleId)`

If the record exists and is `DISPATCHED`, it changes the status to `PROCESSED` and saves it. Other statuses are left unchanged, and a missing record is treated as a no-op. This preserves idempotency and prevents a late result from moving an already-advanced dispatch backward.

## Script Result Flow

```mermaid
flowchart TD
    Start["Receive Script Result"] --> Payload{"Payload after present?"}
    Payload -->|"No"| Ignore["Log and ignore"]
    Payload -->|"Yes"| Keys["Read executionId, machineId, scriptId"]
    Keys --> Valid{"All correlation keys valid?"}
    Valid -->|"No"| Ignore
    Valid -->|"Yes"| Find["Find ScriptExecution row"]
    Find --> Exists{"Matching row found?"}
    Exists -->|"No"| Missing["Log missing row"]
    Exists -->|"Yes"| Final{"Already final?"}
    Final -->|"Yes"| Protected["Refuse overwrite"]
    Final -->|"No"| Classify["Classify agent result"]
    Classify --> Save["Persist terminal result"]
    Save --> Metrics["Record script completion metrics"]
    Metrics --> Schedule{"Has scheduleId?"}
    Schedule -->|"No"| Done["Complete"]
    Schedule -->|"Yes"| Aggregate["Aggregate scheduled run"]
    Aggregate --> Dispatch["Mark dispatched device-online row processed"]
    Dispatch --> Done
```

## Command Result Flow

```mermaid
sequenceDiagram
    participant Event as "Result Event"
    participant Handler as "Command Execution Handler"
    participant Repo as "Command Execution Repository"
    participant Classifier as "Outcome Classifier"
    participant Metrics as "RMM Execution Metrics"

    Event->>Handler: Result with executionId and machineId
    Handler->>Repo: Find command history row
    Repo-->>Handler: Matching CommandExecution
    Handler->>Handler: Reject final row or read result fields
    Handler->>Classifier: Classify AgentResultReport
    Classifier-->>Handler: ExecutionOutcome
    Handler->>Repo: Save terminal result and output
    Handler->>Metrics: Record command completion
```

## Error Handling and Idempotency

The handlers use logging and early returns for malformed or uncorrelated events. They do not throw for the expected absence cases below:

- No Debezium `after` payload
- Missing correlation identifiers
- No matching persisted execution
- A result that arrives before dispatch persistence
- A duplicate result for an already-final execution
- A missing device-online dispatch record

State protection is handled at the row level. Script executions reject rows for which `ExecutionStatus.isFinal(failureReason)` is true. Command executions use `isOpen` so that a non-final intermediate state can still be replaced by an authoritative result while a final state remains immutable.

The application should still provide the appropriate repository transaction and concurrency guarantees. The handler's checks prevent ordinary duplicate overwrites, but concurrent consumers should rely on the persistence layer's update semantics when multiple result or watchdog operations race.

## Dependencies and Collaborating Components

| Collaborator | Used by | Role |
| --- | --- | --- |
| `CommandExecutionRepository` | Command handler | Finds and saves command history rows |
| `ScriptExecutionRepository` | Script handler | Finds and saves script execution rows |
| `DeviceOnlineDispatchRepository` | Script handler | Advances eligible device-online dispatches to `PROCESSED` |
| `ExecutionOutcomeClassifier` | Both handlers | Converts agent result data into status and failure reason |
| `RmmExecutionMetrics` | Both handlers | Records completed command or script executions |
| `ScheduleScriptExecutionAggregator` | Script handler | Aggregates script results for a scheduled run |
| `MessageHandler` | Both handlers | Defines the stream message-handler contract |
| `DeserializedDebeziumMessage` | Both handlers | Supplies the change-event payload |
| `IntegratedToolEnrichedData` | Both handlers | Supplies the handler's enrichment context type |
| `CommandExecution`, `ScriptExecution` | Respective handlers | Persistence models and output-size limits |
| `ExecutionStatus` | Both handlers | Represents lifecycle and terminal-state rules |
| `AgentResultReport` and `ExecutionOutcome` | Both handlers | Classifier input and result representation |

These collaborators are supplied by the broader `openframe-stream-service-core` and its data/repository dependencies. Rmm Handlers coordinates them but does not own their schemas, routing, deserialization, or status-classification policy.

## Operational Considerations

### Observability

Logs include execution and machine identifiers where available, the old and new status during transitions, failure reason, exit code, and timeout state. Missing-row warnings distinguish an event-ordering or tracking issue from a malformed result.

Completion metrics are emitted after persistence. Consumers should therefore treat the metric as evidence that the handler completed its save path, not merely that an event was received.

### Event Ordering

A result can arrive before its dispatch row has been persisted. In that case the handler logs a warning and does not retry within the component. Reliable processing therefore depends on the surrounding event pipeline, persistence ordering, or an external replay mechanism.

### Payload Size

Standard output and standard error are bounded independently. The original full output is not retained by these handlers after truncation. The corresponding truncation flags must be inspected by callers that need to distinguish complete output from a bounded diagnostic excerpt.

### Tenant Context

Script correlation and device-online dispatch updates use tenant context from the persisted script row. Command correlation deliberately omits tenant context because the command result path is processed before tenant enrichment. This distinction is part of the current event contract and should be preserved when modifying lookup keys.

## Extension Guidelines

When adding another RMM result handler or changing an existing one:

1. Preserve destination-based routing and return the correct `EventHandlerType`.
2. Validate every field required for an unambiguous repository lookup.
3. Define explicit behavior for missing rows and duplicate results.
4. Reuse `ExecutionOutcomeClassifier` rather than duplicating status policy.
5. Apply the execution model's output-size limit and persist truncation metadata.
6. Save the execution before recording completion metrics.
7. Keep schedule and dispatch side effects idempotent.
8. Add tests for malformed payloads, missing rows, duplicate results, output truncation, timeout classification, and concurrent terminal-state races.

## Summary

Rmm Handlers provide the durable completion path for RMM commands and scripts. `CommandExecutionHandler` updates batch command history using machine and execution identifiers. `ScriptExecutionHandler` uses the more specific machine, execution, and script key, then coordinates schedule aggregation and device-online dispatch completion. Shared classification, bounded output persistence, terminal-state protection, and metrics make both paths consistent while preserving the different lifecycle rules of commands and scripts.
