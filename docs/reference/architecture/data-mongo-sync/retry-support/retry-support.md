# Retry Support

The Retry Support module provides observability for retryable MongoDB data-access operations that encounter optimistic-locking conflicts or transient data-access resource failures. Its only documented component is `OptimisticLockingRetryListener`, a Spring-managed `RetryListener` that records retry attempts, successful recovery, and exhausted retries without changing retry behavior.

The module belongs to the `openframe-data-mongo-sync` artifact and is published as `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41` in the current repository ecosystem metadata.

## Purpose

Retry Support addresses a narrow operational concern: making background update conflicts visible while preserving the retry mechanism's normal control flow. The listener:

- Observes retry lifecycle callbacks supplied by Spring Retry.
- Logs only two exception categories as retry-related:
  - `OptimisticLockingFailureException`
  - `TransientDataAccessResourceException`
- Identifies the operation through the `context.name` retry-context attribute.
- Logs failed retry attempts at warning level.
- Logs successful recovery at info level.
- Logs an exhausted retry at error level with the stable marker `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED`.
- Ignores non-retryable exceptions in `onError` and `close`.

The listener does not perform the retry, alter retry counts, persist failed updates, or rethrow exceptions. It is an observer attached to the retry lifecycle.

## Component Overview

`OptimisticLockingRetryListener` is a Spring `@Component` with the explicit bean name `optimisticLockingRetryListener`. It implements `RetryListener`, so Spring Retry can invoke it during retry execution.

| Element | Role |
| --- | --- |
| `OptimisticLockingRetryListener` | Receives retry lifecycle callbacks and emits structured log messages. |
| `RetryContext` | Supplies the retry count and the operation name attribute. |
| `RetryCallback` | Represents the operation being retried; the listener does not invoke it directly. |
| `OptimisticLockingFailureException` | Indicates an optimistic-locking conflict that should be observed as retryable. |
| `TransientDataAccessResourceException` | Indicates a transient data-access failure that should be observed as retryable. |
| `UPDATE_NOT_SAVED_MARKER` | Stable alert text for an exhausted optimistic-locking retry. |

## Architecture

The module sits between Spring Retry's lifecycle and the application logging system. The retry executor remains responsible for invoking the operation and deciding whether another attempt is possible. Retry Support only classifies callback failures and reports the resulting lifecycle events.

```mermaid
flowchart LR
    RetryExecutor["Spring Retry Executor"] -->|"lifecycle callbacks"| Listener["OptimisticLockingRetryListener"]
    RetryExecutor -->|"invokes"| Operation["MongoDB Update Operation"]
    Listener -->|"reads retry count and context.name"| Context["RetryContext"]
    Listener -->|"writes warnings, info, and errors"| Logs["Application Logs"]
    Operation -->|"data-access outcome"| RetryExecutor
```

## Dependencies

The implementation has the following direct dependencies:

- Spring Retry's `RetryListener`, `RetryCallback`, and `RetryContext` contracts.
- Spring DAO exception types for optimistic-locking and transient resource failures.
- Spring's component-scanning support through `@Component`.
- Lombok's `@Slf4j` annotation for the class logger.

The listener also depends on the retry context convention that stores an operation name under `context.name`. If that attribute is absent, `String.valueOf(...)` produces the literal value `null` in the log message; the listener does not infer a method name from the callback.

```mermaid
flowchart TD
    SpringRetry["Spring Retry APIs"] --> Listener["OptimisticLockingRetryListener"]
    SpringDao["Spring DAO Exceptions"] --> Listener
    SpringContext["Spring Component Scanning"] --> Listener
    Lombok["Lombok Logging"] --> Listener
    Listener --> LogBackend["Configured Logging Backend"]
```

## Retry Lifecycle

The listener participates in two callback phases:

1. `onError` runs after a failed retry attempt. It first checks whether the throwable is one of the two recognized retryable types. If not, it returns without logging.
2. `close` runs when retry processing finishes. With no retries, it returns immediately. After at least one retry, it logs either successful recovery or an exhausted retry, but only when the final throwable is recognized as retryable.

```mermaid
flowchart TD
    Start["Retry Processing Starts"] --> Failure["An Attempt Fails"]
    Failure --> Retryable{{"Recognized Retryable Exception?"}}
    Retryable -->|"No"| Ignore["No Listener Log"]
    Retryable -->|"Yes"| Warn["Log OLE Retry Attempt at Warn"]
    Warn --> More["Retry Executor Continues or Finishes"]
    More --> Finished["Retry Lifecycle Closes"]
    Finished --> Count{{"Any Retries Recorded?"}}
    Count -->|"No"| CloseQuietly["Return Without Logging"]
    Count -->|"Yes"| Outcome{{"Final Throwable Is Null?"}}
    Outcome -->|"Yes"| Success["Log Recovery at Info"]
    Outcome -->|"No"| ExhaustedType{{"Final Throwable Is Recognized?"}}
    ExhaustedType -->|"No"| CloseQuietly
    ExhaustedType -->|"Yes"| Exhausted["Log Update Not Saved at Error"]
```

## Error Classification

The private `isRetried` method defines the module's complete classification boundary. A throwable is considered retry-related when it is an instance of either:

```java
OptimisticLockingFailureException
TransientDataAccessResourceException
```

This is an `instanceof` check, so subclasses of either exception are also recognized. All other throwable types are outside the listener's logging policy. In particular, the listener does not log every exception passed by Spring Retry, which prevents unrelated failures from being mislabeled as optimistic-locking retry events.

## Logging Behavior

### Failed Retry Attempts

For each recognized failure, `onError` reads `context.getRetryCount()` and `context.getAttribute("context.name")`, then writes a warning:

```text
OLE retry attempt {attempt} on {method} failed: {throwable}
```

The throwable is rendered with `toString()`, rather than logging the full stack trace. The attempt value comes directly from the retry context.

### Successful Recovery

When `close` receives a `null` throwable after one or more retries, the listener records recovery at info level:

```text
OLE retry succeeded on {method} after {attempts} retry(ies)
```

This indicates that the retry lifecycle finished without a final throwable. It does not claim that the first attempt succeeded; the message is emitted only when the retry count is nonzero.

### Exhausted Retry

When retries occurred and the final throwable is recognized as retryable, `close` records an error with the stable marker:

```text
OPTIMISTIC_LOCK_UPDATE_NOT_SAVED OLE retry exhausted on {method} after {attempts} retry(ies), update not saved: {throwable}
```

`UPDATE_NOT_SAVED_MARKER` is intentionally separate from the human-readable message so alerting can match stable text even if surrounding wording changes.

### Non-Retryable Final Failures

If `close` receives a non-null throwable that is not one of the recognized exception types, it emits no close log. This behavior is deliberate: the class comment states that a retry-exhausted alert is intended to represent a lost background update, not an unrelated exception.

## Data Flow

The listener consumes only retry metadata and the final throwable. It does not receive or inspect the MongoDB document, update payload, tenant identifier, or persistence result.

```mermaid
sequenceDiagram
    participant Executor as Spring Retry Executor
    participant Listener as Retry Listener
    participant Context as Retry Context
    participant Logs as Application Logs
    Executor->>Listener: onError(context, callback, throwable)
    Listener->>Context: Read retry count
    Listener->>Context: Read context.name
    alt Throwable is retryable
        Listener->>Logs: Write warning for failed attempt
    else Throwable is not retryable
        Listener-->>Executor: Return without logging
    end
    Executor->>Listener: close(context, callback, final throwable)
    alt No retries occurred
        Listener-->>Executor: Return without logging
    else Retry succeeded
        Listener->>Logs: Write recovery at info level
    else Retry exhausted with retryable throwable
        Listener->>Logs: Write stable update-not-saved marker at error level
    else Other final throwable
        Listener-->>Executor: Return without logging
    end
```

## Operational Interpretation

Operators can interpret the messages as follows:

- A warning means one recognized retry attempt failed, but the retry lifecycle may still recover.
- An info message means the operation eventually completed after at least one retry.
- An error containing `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED` means the retry lifecycle ended with a recognized retryable failure and the update was not saved according to the listener's operational contract.
- The absence of a listener message does not prove that an operation succeeded. It can mean no retry occurred, the failure was not one of the recognized types, or the required retry context path was not reached.

## Integration Notes

The class is registered automatically as the bean `optimisticLockingRetryListener` through Spring component scanning. A retry configuration must include or otherwise discover this listener for its callbacks to be invoked; this class itself does not define retry policies, backoff intervals, maximum attempts, transaction boundaries, or MongoDB write behavior.

The listener is therefore reusable across retryable update operations, provided those operations use Spring Retry and populate the conventional `context.name` attribute when an informative operation name is desired.

## Source Reference

- [OptimisticLockingRetryListener.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/retry/OptimisticLockingRetryListener.java)

## Maintenance Considerations

When changing this module:

- Preserve `OPTIMISTIC_LOCK_UPDATE_NOT_SAVED` unless all alerting and log-processing consumers are updated together.
- Keep exception classification aligned with the retry policies that protect MongoDB updates.
- Treat changes to log wording as an operational compatibility change because warning, info, and error messages may be parsed or monitored.
- Preserve the no-op behavior for unrelated exceptions so the listener does not misclassify failures.
- Validate retry-count semantics against the Spring Retry version used by the consuming artifact before changing attempt-related messages.
