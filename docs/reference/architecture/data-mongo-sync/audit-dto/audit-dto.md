# Audit Dto

The Audit Dto module provides MongoDB save-lifecycle logging for integrated tool-agent documents. Despite its module name, the supplied implementation is not a data-transfer object. It is a Spring Data MongoDB event listener that observes `IntegratedToolAgent` persistence events and records a compact audit-oriented summary before and after each save.

The module contains one supplied implementation:

- `IntegratedToolAgentChangeLogger` in `com.openframe.data.audit`

Its implementation is located in the `openframe-data-mongo-sync` library and is registered as a Spring component.

## Purpose and Scope

Audit Dto supports operational visibility into changes to `IntegratedToolAgent` documents. It logs the following information for both lifecycle phases:

- The save phase: `before` or `after`
- The agent identifier
- The MongoDB document version
- The agent version
- Whether the version is a release version
- A normalized publication state

The logger does not modify the document, reject a save, persist a separate audit record, or publish an event. Its responsibility is limited to observing save callbacks and writing structured information through the application logger.

## Architecture Overview

`IntegratedToolAgentChangeLogger` extends Spring Data MongoDB's `AbstractMongoEventListener` for the `IntegratedToolAgent` type. Spring discovers the class through `@Component` and invokes its callback methods during the MongoDB save lifecycle.

```mermaid
flowchart LR
    Application["Application or Repository"] --> MongoTemplate["Spring Data MongoDB"]
    MongoTemplate --> Before["BeforeSaveEvent<IntegratedToolAgent>"]
    Before --> Logger["IntegratedToolAgentChangeLogger"]
    MongoTemplate --> After["AfterSaveEvent<IntegratedToolAgent>"]
    After --> Logger
    Logger --> Formatter["Publication State Formatter"]
    Formatter --> Log["Application Log"]
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `IntegratedToolAgentChangeLogger` | Receives save callbacks and emits lifecycle log entries. |
| `BeforeSaveEvent<IntegratedToolAgent>` | Represents the pre-save callback payload consumed by the logger. |
| `AfterSaveEvent<IntegratedToolAgent>` | Represents the post-save callback payload consumed by the logger. |
| `IntegratedToolAgent` | Supplies identity, version, release, and publication fields for the log entry. |
| `PublishState` | Supplies publication status and publication-attempt count. |
| Spring Data MongoDB event infrastructure | Detects persistence callbacks and dispatches them to the listener. |

## Class Design

The implementation has two framework callbacks, one shared logging method, and one publication-state formatter.

```mermaid
classDiagram
    class AbstractMongoEventListener~IntegratedToolAgent~ {
        +onBeforeSave(BeforeSaveEvent)
        +onAfterSave(AfterSaveEvent)
    }
    class IntegratedToolAgentChangeLogger {
        +onBeforeSave(BeforeSaveEvent~IntegratedToolAgent~)
        +onAfterSave(AfterSaveEvent~IntegratedToolAgent~)
        -log(String, IntegratedToolAgent)
        -formatPublishState(PublishState) String
    }
    class IntegratedToolAgent {
        +getId() String
        +getDocumentVersion() Long
        +getVersion() String
        +isReleaseVersion() boolean
        +getPublishState() PublishState
    }
    class PublishState {
        +isPublished() boolean
        +getAttempts() int
    }
    AbstractMongoEventListener~IntegratedToolAgent~ <|-- IntegratedToolAgentChangeLogger
    IntegratedToolAgentChangeLogger --> IntegratedToolAgent
    IntegratedToolAgent --> PublishState
```

## Save Lifecycle

Both callbacks extract the event source as an `IntegratedToolAgent` and delegate to the same private `log` method. The only difference between the two paths is the phase label.

```mermaid
sequenceDiagram
    participant Persistence as Spring Data MongoDB
    participant Listener as IntegratedToolAgentChangeLogger
    participant Agent as IntegratedToolAgent
    participant Log as Application Logger
    Persistence->>Listener: onBeforeSave(BeforeSaveEvent)
    Listener->>Agent: Read audit fields
    Listener->>Listener: Format PublishState
    Listener->>Log: Write save-before entry
    Persistence->>Listener: onAfterSave(AfterSaveEvent)
    Listener->>Agent: Read audit fields
    Listener->>Listener: Format PublishState
    Listener->>Log: Write save-after entry
```

### Before-Save Processing

The `onBeforeSave` callback:

1. Reads the source object from the `BeforeSaveEvent`.
2. Passes the source and the phase value `before` to the shared logger.
3. Emits a log entry before the save operation completes.

The callback does not alter the source object or the event document.

### After-Save Processing

The `onAfterSave` callback:

1. Reads the source object from the `AfterSaveEvent`.
2. Passes the source and the phase value `after` to the shared logger.
3. Emits a log entry after the save operation has completed according to the Spring Data event lifecycle.

The callback does not perform a second persistence operation.

## Log Entry Construction

The shared `log` method extracts these values from `IntegratedToolAgent`:

| Log field | Source | Meaning |
| --- | --- | --- |
| `phase` | Callback argument | `before` or `after`, identifying the lifecycle point. |
| `id` | `getId()` | Identifier of the integrated tool-agent document. |
| `v` | `getDocumentVersion()` | Document-level version value. |
| `agentVersion` | `getVersion()` | Agent version value. |
| `release` | `isReleaseVersion()` | Whether the agent version is marked as a release. |
| `publish` | `formatPublishState(getPublishState())` | Normalized publication state. |

The emitted message template is:

```text
save-{phase} id={id} v={documentVersion} agentVersion={version} release={releaseVersion} publish={publishState}
```

The logger uses the Lombok-generated SLF4J logger and writes at info level. The values are passed as logging arguments rather than assembled into the message before the logging call.

## Publication-State Formatting

`formatPublishState` converts the optional `PublishState` object into a small set of log-friendly values.

```mermaid
flowchart TD
    Start["Read PublishState"] --> Exists{{"State exists?"}}
    Exists -->|"No"| None["none"]
    Exists -->|"Yes"| Published{{"isPublished() is true?"}}
    Published -->|"Yes"| PublishedState["published"]
    Published -->|"No"| Attempts{{"Attempts equal zero?"}}
    Attempts -->|"Yes"| Pending["pending"]
    Attempts -->|"No"| PendingAttempts["pending(attempts=N)"]
```

The exact mapping is:

| Condition | Formatted value |
| --- | --- |
| `PublishState` is `null` | `none` |
| `isPublished()` returns `true` | `published` |
| Not published and `getAttempts()` returns `0` | `pending` |
| Not published and attempts are greater than `0` | `pending(attempts=N)` |

Published state takes precedence over the attempt count. Therefore, a published state is logged as `published` even if its attempt count is nonzero.

## Runtime Integration

The class is annotated with `@Component`, so it participates in component scanning when the containing application scans the package. It also extends the typed MongoDB event-listener base class with `IntegratedToolAgent`, restricting the listener's intended event type to that document model.

```mermaid
flowchart TD
    Scan["Spring Component Scan"] --> Bean["IntegratedToolAgentChangeLogger Bean"]
    Bean --> Registration["MongoDB Event Listener Registration"]
    Save["IntegratedToolAgent Save"] --> Registration
    Registration --> Callbacks["Before-Save or After-Save Callback"]
    Callbacks --> Info["Info-Level Audit Log"]
```

The module therefore depends on the host application's existing Spring and Spring Data MongoDB configuration. No standalone configuration, public endpoint, scheduled job, or explicit initialization routine is present in the supplied implementation.

## Data and Side Effects

### Read Data

For each callback, the logger reads:

- The integrated tool-agent identifier
- The document version
- The agent version
- The release-version flag
- The optional publication state
- The publication flag and attempt count when publication state exists

### Side Effects

The only visible side effect is an info-level log entry. The implementation does not:

- Change fields on `IntegratedToolAgent`
- Change the MongoDB event payload
- Write an audit collection
- Trigger another save
- Throw an application-defined exception
- Send a message to Kafka, NATS, or another transport

Because both callbacks share the same extraction logic, the before-save and after-save entries have the same field shape and differ primarily by the `phase` value and by any state differences observable between the two lifecycle points.

## Operational Interpretation

A pair of entries can be used to correlate the lifecycle of a save operation by document identifier and version fields:

```text
save-before id=agent-123 v=8 agentVersion=2.4.0 release=true publish=pending
save-after id=agent-123 v=8 agentVersion=2.4.0 release=true publish=published
```

The example illustrates the log format and lifecycle distinction. The actual values depend on the document being saved and the state exposed by the model at each callback.

When diagnosing an integrated tool-agent save, operators should compare:

1. The `id` value to identify the document.
2. The `v` value to identify the document version observed by the callbacks.
3. The `agentVersion` and `release` values to identify the agent release metadata.
4. The `publish` value to determine whether publication is absent, pending, or complete.
5. The `phase` value to determine whether the entry was generated before or after saving.

## Error and Null Behavior

The formatter explicitly handles a missing `PublishState` by returning `none`. Other model fields are read directly from `IntegratedToolAgent`; their nullability and validity are governed by that model and are not validated by this listener.

The supplied implementation does not catch exceptions around field access or logging. If the event source is unexpectedly unavailable or a model accessor fails, exception behavior is consequently determined by the event infrastructure and the underlying model implementation.

## Boundaries and Non-Responsibilities

Audit Dto is an observability adapter around MongoDB save events, not a complete audit-history subsystem. It does not retain historical snapshots, calculate field-level diffs, identify the user responsible for a change, or enforce authorization. Those concerns are outside the behavior shown by the supplied component.

The module is also distinct from the broader audit infrastructure in the repository. The provided class belongs to the MongoDB synchronization library and focuses specifically on `IntegratedToolAgent` save logging.

## Source Location

The implementation is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/audit/IntegratedToolAgentChangeLogger.java`

The implementation is part of the published `com.openframe.oss:openframe-data-mongo-sync` Maven artifact, version `7.3.41` in the repository's generated ecosystem metadata.
