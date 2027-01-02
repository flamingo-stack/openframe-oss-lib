# Audit Processing

The Audit Processing module provides the runtime orchestration for recording security, business, and execution audit events in OpenFrame. It combines Spring AOP interception, expression-based metadata extraction, target comparison, request and actor context propagation, failure handling, duplicate suppression, and Kafka delivery.

The module is a child of Audit Core and is implemented in the `openframe-audit` library. It is enabled as a servlet-only Spring Boot auto-configuration and is designed to be consumed by service modules that annotate operations with `@Audited` or invoke the programmatic runner directly.

## Responsibilities

Audit Processing is responsible for:

- Discovering and intercepting methods annotated with `@Audited`.
- Resolving target identifiers, tenant identifiers, names, organization identifiers, device identifiers, and arbitrary details from method arguments or return values.
- Loading target snapshots before and after a change and calculating meaningful field changes.
- Creating audit entries for successful calls, refusals, failures, access denials, execution completion, and execution expiry.
- Propagating actor, request, tenant, parent-event, and root-event context through nested work.
- Suppressing duplicate sensitive reads and repeated failures where the audit policy requires it.
- Validating audited methods during application startup.
- Publishing audit events to Kafka and persisting events that need a later resend.

The module does not define the complete audit persistence model or target catalog. Those concerns are supplied by the data and audit-target infrastructure used by the library, including the sibling audit-targets module and the data repositories consumed by the implementation.

## Module Boundary

The principal runtime path is:

```mermaid
flowchart LR
    Application["Application Service"] --> Annotation["@Audited Method"]
    Annotation --> Aspect["Audit Aspect"]
    Aspect --> Runner["Audited Method Runner"]
    Runner --> Recorder["Audit Recorder"]
    Recorder --> Writer["Audit Event Writer"]
    Writer --> Kafka["Kafka Audit Topic"]
    Writer --> Mongo["Audit Persistence and Resend Storage"]
    Targets["Audit Target Providers"] --> Runner
    Security["Spring Security and HTTP Request"] --> Recorder
```

The implementation shown in this module is therefore an orchestration layer. It uses target providers to interpret target identifiers, a writer to persist or route events, and data-layer repositories for target and unsent-event access.

## Spring Boot Initialization

`AuditAutoConfiguration` is an `@AutoConfiguration` guarded by `@ConditionalOnWebApplication` for servlet applications. It component-scans the package containing the audit implementation while excluding the auto-configuration class itself.

This initialization makes the following responsibilities available as Spring beans:

- `AuditAspect` for annotation-driven interception.
- `AuditedMethodRunner` for execution and event construction.
- `AuditRecorder` for context-aware recording.
- `AuditExpressions` for Spring Expression Language evaluation.
- `AuditedMethodsCheck` for startup validation.
- `AccessDeniedAuditor` for security-denial events.
- `AuditKafkaProducer` as an `AuditEventProducer` implementation.

Reactive-only applications are outside this auto-configuration's activation condition. The separate Audit Reactive module is represented elsewhere in the module tree.

## Annotation-Driven Processing

### Interception

`AuditAspect` runs at the highest precedence around methods carrying `@Audited`. It resolves the concrete implementation method, including Spring proxy and bridge-method cases, and reads the annotation from that method.

The aspect translates annotation values into an `AuditCall`:

- `action` selects the audit action and its default target type.
- `targetType` optionally overrides the action's target type.
- `targetId` identifies the target, using method arguments or `#result` when required.
- `details` provides additional SpEL-derived fields.
- `compare` controls before-and-after target comparison.
- `storeIfUnchanged` controls whether a successful no-op is retained.
- `storeIf` conditionally stores successful events.
- Tenant, target-name, organization, and device expressions provide metadata not available from the loaded target.

The aspect then delegates all execution semantics to `AuditedMethodRunner`, keeping interception focused on method discovery and annotation translation.

### Expression Evaluation

`AuditExpressions` evaluates Spring Expression Language expressions against method arguments and the result. Expressions can refer to discovered parameter names and the built-in variables `#result`, `#root`, and `#this`.

Expression evaluation supports:

- Target identifiers derived from arguments or return values.
- Conditional storage rules.
- Tenant and related-resource metadata.
- Detail values declared by audit annotations.
- Conversion of relay identifiers to raw identifiers through `RelayIdCodec`.

Parsed expressions are cached in a concurrent map. Empty expressions evaluate to no value. Expressions that require `#result` are skipped when no result exists, while invalid expressions and missing variables are detected during startup where possible.

## Execution Lifecycle

The following flow describes a normal annotated call:

```mermaid
sequenceDiagram
    participant Client as Application Caller
    participant Aspect as Audit Aspect
    participant Runner as Audited Method Runner
    participant Target as Target Repository
    participant Work as Audited Method
    participant Recorder as Audit Recorder
    participant Writer as Audit Event Writer

    Client->>Aspect: Invoke annotated method
    Aspect->>Runner: Build AuditCall and run work
    Runner->>Target: Resolve and load target before call
    Runner->>Recorder: Resolve actor and request context
    Runner->>Work: Execute inside declared audit context
    Work-->>Runner: Return result or throw failure
    Runner->>Target: Load target after call when required
    Runner->>Runner: Calculate outcome, details, and changes
    Runner->>Recorder: Record event with parent event id
    Recorder->>Writer: Write event and related context
    Writer-->>Recorder: Report storage result
    Recorder-->>Runner: Return recording result
    Runner-->>Client: Return result or rethrow failure
```

### Successful Calls

For a successful call, the runner:

1. Resolves the target type and identifier.
2. Loads a pre-call target when comparison is enabled for a change action.
3. Creates an event identifier and declares it as the current parent event.
4. Executes the method inside the current audit context.
5. Evaluates the action outcome from the returned value.
6. Applies `storeIf` and no-change rules.
7. Loads the post-call target when needed.
8. Calculates changed fields while omitting technical and configured ignored fields.
9. Adds target metadata, details, and optional child actions.
10. Stores the event and marks a sensitive-read key as recorded when applicable.

A successful change with no meaningful changes is normally omitted. An event that has child events is retained so that the parent-child audit chain remains intact.

### Failures and Refusals

When the audited method throws, the runner reads the post-call state where possible, resolves the failure outcome and reason through `AuditOutcomeResolver`, and stores the failure before rethrowing it. If another writer already persisted the failure through optimistic locking, change calculation is skipped to avoid producing a misleading duplicate change set.

`HasAuditReason` allows an exception to supply a stable audit reason. Otherwise, the exception type is used for repeated-refusal keys. `AuditFailureStatus` provides an extension point for mapping failures to HTTP status codes.

`runOrRecover` temporarily holds failure-recording actions. If the caller successfully recovers from the exception, the held failure is discarded. If recovery does not occur, the failure is stored and propagated.

### Access Denials

`AccessDeniedAuditor` observes Spring Security access-denied exceptions. It first checks `AuditedMethodRunner.alreadyRecorded` to avoid a second event when the intercepted method already recorded the same failure. Otherwise it records an `AUTH_ACCESS_REFUSE` event with outcome `REFUSED`, the exception message as the reason, and the current HTTP method plus the best matching endpoint pattern as the target identifier.

## Audit Context And Event Relationships

`AuditRecorder` maintains the declared context in a thread-local scope. Outside an explicitly declared context, it derives an actor from the current request and security state:

- An agent principal becomes an agent actor.
- A user JWT becomes a user actor.
- An API-key header becomes an API-key actor when the key can be resolved.
- Requests without an identifiable actor use the system actor.

The context also carries request metadata such as IP address, user agent, request ID, session identity, tenant, and parent-event information.

Nested audited calls are linked through parent event IDs. `runInContext` temporarily applies a context and restores the previous one after completion. `wrapInCurrentContext` captures the current context for work that will execute on another thread. `declareParent` additionally asks the writer to track child events for a parent operation.

```mermaid
flowchart TD
    Request["HTTP Request"] --> Context["Audit Context"]
    Context --> Actor["Actor and Tenant"]
    Context --> RequestInfo["Request Metadata"]
    Context --> Parent["Parent Event Id"]
    Parent --> ChildCall["Nested Audited Call"]
    ChildCall --> ChildEvent["Child Audit Event"]
    Parent --> ParentEvent["Parent Audit Event"]
    ChildEvent --> ParentEvent
```

`AuditRecorder.runAsSystemJob` adds a job key for background work. Repeated failures for the same action and job key are recorded once until the failure is resolved or a successful execution clears the unresolved-failure state.

## Change Detection And Data Protection

`AuditedMethodRunner` compares serialized target documents when a change action requests comparison. The comparison:

- Ignores technical fields such as `_id`, `updatedAt`, `statusChangedAt`, `lastModifiedBy`, and `updatedBy`.
- Ignores fields declared by the target provider.
- Recursively compares maps and lists.
- Represents configured sensitive fields as `[changed]` rather than exposing values.
- Hides configured nested secrets inside maps and lists.
- Supports target-provided display values for fields that should be shown in a safe form.

This allows audit records to explain what changed without disclosing credentials or other protected values. The audit-targets module supplies target-specific providers and sensitive-field policies; Audit Processing applies those policies while constructing the event.

## Sensitive Reads And Duplicate Suppression

Sensitive-read actions can be stored once per hour for the same action, target type, target identifier, actor, and detail set. The key is built from those values and is tracked by `AuditRecorder`.

Other duplicate-control mechanisms include:

- `recordOnce`, which suppresses equivalent events within a configured one-hour window unless the event has children.
- `RecordedFailures`, which uses weak throwable keys to prevent an access-denied observer or another catch path from recording an already-recorded exception again.
- Unresolved-failure tracking for system jobs, which stores each outcome once per action and job key until the failure resolves.
- Held failures in `runOrRecover`, which prevents recording failures that the caller successfully handles.

## Execution Audit Entries

`ExecutionAuditEntries` creates consistent entries for script and command runs. It supports completed, failed, refused, and expired execution states.

For successful runs, it produces `EXECUTION_END` with a success outcome. For unsuccessful runs, it maps execution state and failure reason to a stable human-readable reason, including cases such as agent timeout, missing user session, launch failure, interruption, and missing agent acknowledgement.

Execution details include the exit code and related identifiers:

- Script runs without a package reference include script IDs.
- Packaged script runs include execution IDs.
- Command runs include the execution exit code without script-specific related IDs.

The generated entry carries the run ID as the target ID and the run tenant as the tenant ID. Expiry events use `EXECUTION_EXPIRE` with a failure outcome.

## Kafka Delivery And Resend

`AuditKafkaProducer` implements `AuditEventProducer` using a Spring `KafkaTemplate`. It maps an `AuditEvent` to its Kafka message representation, serializes it as JSON, and sends it to the topic configured by `openframe.audit.kafka.topic`, keyed by the event ID.

When delivery fails:

1. Permanent Kafka failures are logged and rejected.
2. Retryable failures are saved as `UnsentAuditEvent` records through `UnsentAuditEventRepository`.
3. Failures to save the resend record are logged as a loss at both Kafka and Mongo storage paths.

At startup, the producer checks Kafka partitions when `openframe.audit.enabled` is true. A connection failure during startup is logged as a delayed connection rather than preventing the application from starting.

```mermaid
flowchart TD
    Event["Audit Event"] --> Mapper["Audit Event Message Mapper"]
    Mapper --> Json["JSON Message"]
    Json --> Send["Kafka Send"]
    Send --> Accepted["Accepted"]
    Send --> Failure{{"Permanent Failure?"}}
    Failure -->|"Yes"| Lost["Log Rejection"]
    Failure -->|"No"| Resend["Save Unsent Audit Event"]
    Resend --> ResendOk["Available for Resend"]
    Resend --> ResendFailed["Log Kafka and Mongo Failure"]
```

## Startup Validation

`AuditedMethodsCheck` runs after singleton initialization when auditing is enabled. It inspects Spring bean definitions and validates methods carrying `@Audited`, including methods exposed through proxies.

Validation detects conditions that could make an audit annotation ineffective or misleading:

- Private, final, or static methods that Spring AOP cannot intercept.
- An annotation inherited from an interface or overridden method rather than declared on the method being intercepted.
- Beans that are not Spring AOP proxies.
- Asynchronous return types whose work completes after the method returns.
- Methods or classes using `@Async`, which would lose the originating caller context.
- Missing target types.
- Multiple target types when only one is used.
- Empty or duplicate detail definitions.
- Methods compiled without parameter names.
- Expressions that do not parse or reference unknown parameters.
- Use of `#result` on void methods.
- Target IDs that combine `#result` with an argument.
- Change updates that derive their target ID from `#result`, which would prevent reading the original record before the call.

If any problems are found, startup fails with a combined diagnostic message. This makes annotation configuration errors visible before audit records are silently omitted or malformed.

## Programmatic API

Although annotation-based interception is the primary integration path, `AuditedMethodRunner` also exposes direct execution helpers for code that cannot use `@Audited`:

- `run` executes work and records an event using an action, target, and optional details.
- `runWithoutResult` adapts void work to the same lifecycle.
- `runWhenChanged` stores a successful event only when the supplied operation reports a change, while still storing refusals and failures.
- `runOrRecover` supports recoverable failures.

`AuditedWork` is the checked-exception-capable functional interface used by context and runner methods. `HasAuditReason` and `NoAnswerReason` provide small conventions for stable failure explanations.

## Configuration Surface

The core configuration keys visible in this module are:

- `openframe.audit.enabled`: Enables audit processing, startup validation, event recording, and Kafka readiness checks.
- `openframe.audit.kafka.topic`: Selects the Kafka topic used by `AuditKafkaProducer`.

The module also relies on the configured Spring Security, Kafka, target repository, audit writer, and audit data components supplied by the surrounding OpenFrame libraries. Deployment-specific connection and resend policies should be documented with the service that assembles this library.

## Operational Considerations

- Disablement is fail-closed for recording: when auditing is disabled, audited work still executes but no audit event is written.
- Kafka outages do not necessarily block the audited business operation. Retryable messages are kept for resend when the unsent-event repository is available.
- Target-loading and expression failures are logged and generally result in partial metadata rather than aborting the business operation.
- Failure events are deliberately recorded before the original exception is rethrown.
- Thread-local context must be explicitly wrapped for work moved to another thread.
- Methods returning asynchronous results or annotated with `@Async` should be audited at the synchronous boundary that schedules or initiates the work.
- Sensitive fields should be declared by the relevant audit target provider so change records do not expose secrets.

## Source References

The implementation sources for this module are available in the repository:

- [AuditAspect.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditAspect.java)
- [AuditAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditAutoConfiguration.java)
- [AuditedMethodsCheck.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditedMethodsCheck.java)
- [AuditedMethodRunner.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditedMethodRunner.java)
- [AuditRecorder.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditRecorder.java)
- [AuditKafkaProducer.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditKafkaProducer.java)
- [AccessDeniedAuditor.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AccessDeniedAuditor.java)
- [ExecutionAuditEntries.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/ExecutionAuditEntries.java)

The module publishes as `com.openframe.oss:openframe-audit` at version `7.3.41` according to the repository ecosystem metadata.
