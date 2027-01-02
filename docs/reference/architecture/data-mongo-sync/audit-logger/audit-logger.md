# Audit Logger

The Audit Logger module records the lifecycle of `IntegratedToolAgent` MongoDB saves. It is implemented as a Spring-managed MongoDB event listener that emits structured log messages immediately before and immediately after an agent document is saved.

The module is a child of the synchronous MongoDB data layer and is published as part of `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41`. Its implementation is intentionally narrow: it observes save events, extracts document and publication metadata, formats the publication state, and writes an informational log entry. It does not alter the document, block persistence, or write a separate audit collection.

## Purpose And Scope

Audit Logger provides operational visibility into changes to integrated tool agents. Each save produces two log records when both lifecycle callbacks are delivered:

- A `before` record from `onBeforeSave`.
- An `after` record from `onAfterSave`.

The log records identify the agent and capture the following values:

| Field | Source | Meaning |
| --- | --- | --- |
| `phase` | Listener callback | Whether the message was emitted before or after the save. |
| `id` | `IntegratedToolAgent.getId()` | The agent identifier. |
| `v` | `IntegratedToolAgent.getDocumentVersion()` | The document version associated with the event. |
| `agentVersion` | `IntegratedToolAgent.getVersion()` | The agent's application or integration version. |
| `release` | `IntegratedToolAgent.isReleaseVersion()` | Whether the agent version is marked as a release. |
| `publish` | `PublishState` formatting | Publication status, including retry attempts when pending. |

The emitted message follows this shape:

```text
save-{phase} id={id} v={documentVersion} agentVersion={version} release={releaseVersion} publish={publishState}
```

## Module Location And Ownership

The implementation belongs to the `openframe-data-mongo-sync` library module:

- Package: `com.openframe.data.audit`
- Class: `IntegratedToolAgentChangeLogger`
- Source file: [`IntegratedToolAgentChangeLogger.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/audit/IntegratedToolAgentChangeLogger.java)
- Published artifact: `com.openframe.oss:openframe-data-mongo-sync:7.3.41`

The `audit-logger` grouping contains one core component. The broader `audit-core` and `audit-reactive` modules are separate module-tree entries and are not required by the supplied implementation to understand this listener.

## Architecture Overview

Audit Logger sits at the boundary between Spring Data MongoDB persistence events and the application logging system. `IntegratedToolAgent` is the observed domain type; `PublishState` supplies publication information used only for log formatting.

```mermaid
flowchart LR
    Application["Application Save Operation"] --> MongoTemplate["Spring Data MongoDB"]
    MongoTemplate --> BeforeEvent["BeforeSaveEvent<IntegratedToolAgent>"]
    MongoTemplate --> AfterEvent["AfterSaveEvent<IntegratedToolAgent>"]
    BeforeEvent --> Logger["IntegratedToolAgentChangeLogger"]
    AfterEvent --> Logger
    Logger --> Agent["IntegratedToolAgent Metadata"]
    Logger --> PublishState["PublishState Formatting"]
    Logger --> Slf4j["SLF4J INFO Log"]
```

### Component Responsibilities

| Component | Responsibility in Audit Logger |
| --- | --- |
| `IntegratedToolAgentChangeLogger` | Receives MongoDB save events and emits diagnostic log entries. |
| `AbstractMongoEventListener<IntegratedToolAgent>` | Provides the Spring Data MongoDB listener contract for the observed entity type. |
| `BeforeSaveEvent<IntegratedToolAgent>` | Carries the agent before persistence. |
| `AfterSaveEvent<IntegratedToolAgent>` | Carries the agent after persistence processing. |
| `IntegratedToolAgent` | Supplies identity, version, release, and publication metadata. |
| `PublishState` | Supplies publication and attempt information. |
| SLF4J through Lombok `@Slf4j` | Provides the logger used for the `INFO` messages. |

## Save Event Flow

The listener uses the event source for both callbacks. The callback does not inspect or modify the MongoDB document directly; it delegates to a common private method with a phase label.

```mermaid
sequenceDiagram
    participant Caller as Application Code
    participant Mongo as Spring Data MongoDB
    participant Listener as Audit Logger
    participant Agent as Integrated Tool Agent
    participant Log as SLF4J Logger

    Caller->>Mongo: Save IntegratedToolAgent
    Mongo->>Listener: BeforeSaveEvent
    Listener->>Agent: Read metadata
    Listener->>Log: INFO save-before
    Mongo->>Mongo: Persist document
    Mongo->>Listener: AfterSaveEvent
    Listener->>Agent: Read metadata
    Listener->>Log: INFO save-after
    Mongo-->>Caller: Save result
```

The diagram describes the listener contract represented by the supplied class. The exact ordering and delivery of framework events remain subject to the configured Spring Data MongoDB persistence flow.

## Callback Behavior

### Before-Save Processing

`onBeforeSave` receives a `BeforeSaveEvent<IntegratedToolAgent>`, obtains the event source, and invokes the common logging method with the phase value `before`.

This callback is observational. It does not:

- Change fields on the agent.
- Change the MongoDB document or collection.
- Reject the save.
- Retry the operation.
- Persist a separate audit record.

### After-Save Processing

`onAfterSave` receives an `AfterSaveEvent<IntegratedToolAgent>`, obtains the event source, and invokes the same logging method with the phase value `after`.

The callback logs the metadata exposed by the event source. It should therefore be interpreted as a persistence lifecycle observation rather than an immutable historical audit record. The implementation does not include a database transaction identifier, actor identity, request identifier, or complete before-and-after field diff.

## Publication-State Formatting

The private `formatPublishState` method normalizes the nullable `PublishState` value into a compact log field.

```mermaid
flowchart TD
    Start["Receive PublishState"] --> HasState{{"PublishState Present?"}}
    HasState -->|"No"| None["Return none"]
    HasState -->|"Yes"| IsPublished{{"Published?"}}
    IsPublished -->|"Yes"| Published["Return published"]
    IsPublished -->|"No"| Attempts["Read attempt count"]
    Attempts --> HasAttempts{{"Attempts Equal Zero?"}}
    HasAttempts -->|"Yes"| Pending["Return pending"]
    HasAttempts -->|"No"| Retried["Return pending(attempts=N)"]
```

The resulting values are:

| Condition | Logged value |
| --- | --- |
| `PublishState` is `null` | `none` |
| `PublishState.isPublished()` is `true` | `published` |
| Not published and `getAttempts()` is `0` | `pending` |
| Not published and `getAttempts()` is greater than `0` | `pending(attempts=N)` |

The formatter deliberately distinguishes an absent publication state from a pending state. It also exposes the attempt count only when at least one attempt has occurred.

## Logging Contract

The class is annotated with Lombok `@Slf4j`, which supplies the logger used by the implementation. The listener writes at `INFO` level with a stable message prefix:

- `save-before` identifies a pre-save observation.
- `save-after` identifies a post-save observation.

Because the values are embedded in the message rather than passed as separate structured logging arguments, log ingestion systems should parse the stable key-value segments if searchable fields are required. The implementation does not configure appenders, destinations, retention, redaction, sampling, or correlation fields.

Example output shape:

```text
save-before id=agent-123 v=7 agentVersion=2.4.1 release=true publish=pending(attempts=2)
save-after id=agent-123 v=7 agentVersion=2.4.1 release=true publish=pending(attempts=2)
```

The example illustrates the format only. Actual identifiers and versions come from the saved `IntegratedToolAgent` instance.

## Dependencies And Integration Points

### Spring Data MongoDB

`IntegratedToolAgentChangeLogger` extends `AbstractMongoEventListener<IntegratedToolAgent>`. This binds the listener to Spring Data MongoDB lifecycle events for the `IntegratedToolAgent` type. The class is also annotated with `@Component`, allowing component scanning to register it as an application bean.

The listener therefore depends on the surrounding application to provide:

1. Spring component scanning that discovers the class.
2. Spring Data MongoDB event publication.
3. A configured logging implementation behind SLF4J.

### Domain Model

The listener reads these `IntegratedToolAgent` properties:

- `id`
- `documentVersion`
- `version`
- `releaseVersion`
- `publishState`

The supplied implementation does not reveal the persistence mapping, collection name, indexes, or ownership model for the domain object. Those concerns remain outside this module's responsibility.

### Publication Model

`PublishState` is used as a read-only value object by the formatter. Audit Logger relies on three operations:

- `isPublished()`
- `getAttempts()`
- Null handling performed by the formatter before either operation is called

## Runtime Characteristics

- **Registration:** Automatic through `@Component` and the Spring application context.
- **Observed type:** `IntegratedToolAgent` only.
- **Event phases:** Before save and after save.
- **Log level:** `INFO`.
- **Persistence side effects:** None in the listener code.
- **Failure behavior:** No explicit exception handling is present. Exceptions raised while reading event-source properties or writing through the logger are not handled by this class.
- **Concurrency:** No mutable state is maintained by the listener, so the class itself has no per-event state to coordinate between callbacks.
- **Idempotency:** Logging is observational and does not make a save operation idempotent or deduplicate repeated events.

## Operational Guidance

When diagnosing an integrated tool agent save, search for the agent identifier and compare adjacent `save-before` and `save-after` entries. The `v`, `agentVersion`, `release`, and `publish` fields provide a compact view of the object's version and publication state at each observed phase.

A missing `save-after` entry should not be treated by this class alone as proof that MongoDB rejected the write. Possible explanations include event configuration, logging configuration, application termination, or an exception elsewhere in the save flow. Likewise, the presence of a `save-after` log is a lifecycle signal from Spring Data rather than an independently verified audit record.

For production log collection, retain the complete message prefix and key names. If identifiers or publication metadata are sensitive in a particular deployment, apply the organization's logging and retention controls outside this class; the supplied implementation contains no redaction or filtering layer.

## Testing Considerations

Tests were not included in the supplied core components. A focused test suite for this module should verify:

1. `onBeforeSave` logs the `before` phase.
2. `onAfterSave` logs the `after` phase.
3. Null publication state formats as `none`.
4. A published state formats as `published`.
5. An unpublished state with zero attempts formats as `pending`.
6. An unpublished state with nonzero attempts includes the attempt count.
7. The listener does not mutate the event source.

Tests should assert the semantic message fields rather than depend on logger implementation details. Integration coverage can additionally confirm that Spring discovers the `@Component` and publishes the expected MongoDB lifecycle events.

## Summary

Audit Logger is a small, synchronous MongoDB lifecycle observer for `IntegratedToolAgent`. Its central design is a shared formatter and logging path used by both save callbacks. By recording the agent identity, version metadata, release marker, and normalized publication state at the `before` and `after` phases, it gives operators a lightweight view of persistence activity without introducing a second audit store or changing the save operation.
