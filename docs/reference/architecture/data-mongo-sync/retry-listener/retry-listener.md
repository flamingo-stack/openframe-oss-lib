# Retry Listener

The Retry Listener module provides focused observability for retryable MongoDB data-access failures. It contains the Spring-managed `OptimisticLockingRetryListener`, which records retry attempts, successful recovery, and exhausted retries without logging unrelated exceptions.

The implementation is part of the `data-mongo-sync` area of OpenFrame OSS Library and is published through the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact at version `7.3.41`.

Source: [OptimisticLockingRetryListener.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/retry/OptimisticLockingRetryListener.java)

## Purpose and Scope

Retry Listener sits at the boundary between Spring Retry execution and application logging. It does not perform retries, change retry policies, persist data, or recover failed operations. Instead, Spring Retry invokes it during the lifecycle of a retry operation, and the listener emits structured, severity-appropriate log messages for two retryable failure classes:

- `OptimisticLockingFailureException`, representing an optimistic-concurrency conflict.
- `TransientDataAccessResourceException`, representing a transient data-access resource failure.

All other throwable types are ignored by the listener. This keeps retry-related alerts actionable and prevents the listener from classifying unrelated failures as lost updates.

## Module Position

Retry Listener is a small child module under the synchronous MongoDB data layer. Its direct implementation depends on Spring Retry, Spring's data-access exception hierarchy, Lombok logging, and Spring component discovery. The surrounding repository and service layers supply the retryable operations and retry policy; those layers are outside the provided component and are therefore not described as part of this module's implementation.

```mermaid
flowchart LR
    RetryPolicy["Spring Retry Policy"] --> RetryExecution["Retry Execution"]
    RetryExecution --> RetryListener["OptimisticLockingRetryListener"]
    RetryListener --> LogOutput["Application Logs"]
    RetryExecution --> MongoOperation["Synchronous MongoDB Operation"]
    MongoOperation --> RetryExecution
```

## Architecture Overview

The module has one production component:

| Component | Role |
| --- | --- |
| `OptimisticLockingRetryListener` | Implements Spring Retry's `RetryListener` callbacks and logs only recognized retry events. |

The class is annotated with `@Component("optimisticLockingRetryListener")`, so Spring registers it as a bean with a stable explicit bean name. It is also annotated with Lombok's `@Slf4j`, which supplies the class logger used for warning, informational, and error messages.

```mermaid
classDiagram
    class RetryListener {
        <<interface>>
        +onError(context, callback, throwable)
        +close(context, callback, throwable)
    }

    class OptimisticLockingRetryListener {
        -METHOD_NAME_KEY: String
        -UPDATE_NOT_SAVED_MARKER: String
        +onError(context, callback, throwable)
        +close(context, callback, throwable)
        -isRetried(throwable): boolean
    }

    RetryListener <|.. OptimisticLockingRetryListener
```

## Retry Lifecycle

Spring Retry invokes `onError` after a failed attempt and invokes `close` when the retry operation finishes. The listener uses the retry context in both callbacks:

- `context.getRetryCount()` supplies the number used in log messages.
- The `context.name` attribute identifies the operation or method being retried.
- The final `throwable` passed to `close` distinguishes success from exhaustion.

The implementation reads the operation name with `String.valueOf(...)`. Consequently, a missing context attribute is rendered as the text `null` rather than causing another exception while logging.

```mermaid
sequenceDiagram
    participant Operation as Mongo Operation
    participant Retry as Spring Retry
    participant Listener as Retry Listener
    participant Logs as Application Logs

    Retry->>Operation: Execute attempt
    Operation-->>Retry: Retryable data-access failure
    Retry->>Listener: onError(context, callback, throwable)
    Listener->>Listener: Check recognized exception type
    Listener-->>Logs: Warn with attempt and method
    Retry->>Operation: Execute next attempt
    alt Operation succeeds
        Operation-->>Retry: Result
        Retry->>Listener: close(context, callback, null)
        Listener-->>Logs: Info with retry count
    else Retryable failure remains
        Operation-->>Retry: Final retryable failure
        Retry->>Listener: close(context, callback, throwable)
        Listener-->>Logs: Error with stable alert marker
    end
```

## Error Classification

The private `isRetried` helper is the single classification point. It returns `true` only for the two supported exception types:

```java
private static boolean isRetried(Throwable throwable) {
    return throwable instanceof OptimisticLockingFailureException
        || throwable instanceof TransientDataAccessResourceException;
}
```

This exact-type check also applies to subclasses through Java's `instanceof` semantics. The listener does not inspect exception messages, unwrap causes, or classify arbitrary transient exceptions.

### Optimistic Locking Failures

An `OptimisticLockingFailureException` indicates that an update could not be applied because the version or concurrency state no longer matched the expected value. The listener reports each retry attempt and reports an exhausted operation as an update that was not saved.

### Transient Data-Access Resource Failures

A `TransientDataAccessResourceException` indicates a temporary data-access resource problem. The listener gives it the same retry observability treatment as an optimistic-locking conflict because the operation is being retried by the same retry mechanism.

### Non-Retryable Failures

For any other throwable, `onError` returns immediately. In `close`, a non-null throwable that is not one of the recognized retryable types also produces no log entry. This is intentional: the listener is not a general exception logger.

## Logging Behavior

### Per-Attempt Warning

`onError` logs a warning only when the failed throwable is recognized by `isRetried`:

- Level: `WARN`
- Content: retry attempt number, method name, and `throwable.toString()`
- Timing: after each retryable failed attempt

The attempt number comes from `context.getRetryCount()`. The listener does not add a stack trace, so the warning remains concise and suitable for high-volume retry diagnostics.

### Successful Completion

`close` returns without logging when `context.getRetryCount()` is zero. If at least one retry occurred and the final throwable is `null`, it logs an informational recovery message:

- Level: `INFO`
- Meaning: the operation eventually succeeded
- Content: method name and number of retries

### Exhausted Retry

If at least one retry occurred and the final throwable is recognized as retryable, `close` logs an error indicating that the update was not saved:

- Level: `ERROR`
- Stable marker: `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED`
- Content: method name, retry count, and `throwable.toString()`

The stable marker is deliberately separate from the human-readable message. Consumers of logs can alert on the marker even if explanatory text changes later.

## Process Flow

```mermaid
flowchart TD
    Start["Retry callback begins"] --> ErrorCheck{{"Is the throwable retryable?"}}
    ErrorCheck -->|"No"| Ignore["Return without logging"]
    ErrorCheck -->|"Yes"| Count["Read retry count and context.name"]
    Count --> Warn["Log WARN for failed attempt"]
    Warn --> Close["Retry operation closes"]
    Close --> HasRetries{{"Were retries attempted?"}}
    HasRetries -->|"No"| Done["Return without logging"]
    HasRetries -->|"Yes"| FinalResult{{"Is the final throwable null?"}}
    FinalResult -->|"Yes"| Success["Log INFO for recovered operation"]
    FinalResult -->|"No, retryable"| Exhausted["Log ERROR with stable marker"]
    FinalResult -->|"No, other throwable"| Done
```

## Callback Semantics

### `onError`

The generic method signature is:

```java
public <T, E extends Throwable> void onError(
    RetryContext context,
    RetryCallback<T, E> callback,
    Throwable throwable)
```

The callback argument is accepted to satisfy the Spring Retry contract but is not inspected. The method performs these steps:

1. Classify the throwable with `isRetried`.
2. Return immediately for an unrecognized throwable.
3. Read the retry count from the context.
4. Read `context.name` and convert it to text.
5. Emit a warning describing the failed retry attempt.

### `close`

The generic method signature is:

```java
public <T, E extends Throwable> void close(
    RetryContext context,
    RetryCallback<T, E> callback,
    Throwable throwable)
```

The callback is not inspected here either. The method performs these steps:

1. Read the retry count.
2. Return when no retry occurred.
3. Read the operation name from `context.name`.
4. Log success when the final throwable is `null`.
5. Log exhausted retry only when the final throwable remains retryable.
6. Ignore any other final throwable.

## Configuration and Integration Considerations

The provided component contains no retry policy configuration. In particular, it does not define maximum attempts, backoff, exception inclusion rules, transaction boundaries, or MongoDB repository behavior. Those settings must be supplied by the retry-enabled application configuration or operation invoking Spring Retry.

For the listener to participate in a Spring application:

1. Component scanning must include the `com.openframe.data.retry` package.
2. Spring Retry must invoke the listener as part of the retry interceptor or template configuration.
3. Retry contexts should populate `context.name` when operation-level names are desired in logs.
4. Log collection should preserve the literal `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED` marker for alerting and search.

The explicit bean name `optimisticLockingRetryListener` can be used when a retry configuration refers to the listener by name.

## Operational Guidance

Use the log levels as follows:

- `WARN` indicates an individual retryable failure that may recover.
- `INFO` indicates that an operation recovered after one or more retries.
- `ERROR` together with `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED` indicates that the retry sequence ended with a recognized retryable failure and the update was not saved.

A high volume of warnings without errors may indicate temporary contention or resource instability that is recovering successfully. Errors carrying the stable marker indicate failed background updates and should be investigated for persistent concurrency conflicts, transaction behavior, or unavailable data resources.

## Invariants and Maintenance Notes

The implementation maintains several important invariants:

- No retry count means no lifecycle log is emitted from `close`.
- An `onError` warning is emitted only for the two recognized retryable exception classes.
- A successful retry sequence is logged only after at least one retry.
- The exhausted-update alert marker remains stable: `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED`.
- The listener never claims that an update was lost for an unrelated exception.
- The listener logs `throwable.toString()` rather than assuming that an exception message is non-null.

Changes to exception classification or the stable marker can affect alerting, dashboards, and incident response. Treat those changes as compatibility-sensitive even though the class has a small API surface.

## Limitations of This Documentation

The supplied module input includes one production class and no test components, retry policy definitions, repository callers, or application-specific logging configuration. Therefore, this document describes the listener's confirmed behavior and integration contract, but does not claim a specific retry count, backoff schedule, caller, or test strategy.
