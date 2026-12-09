# Authorization And Configuration

The Authorization And Configuration module provides the authorization-related portion of the OpenFrame audit integration. It connects Spring Boot web applications to the audit subsystem, records denied requests, and defines extension contracts for translating failures and application-specific audit reasons into audit records.

The module is part of the `openframe-audit` library and contains four core components:

- `AccessDeniedAuditor` observes authorization failures and records a refused audit event.
- `AuditAutoConfiguration` enables the audit component scan for servlet-based web applications.
- `AuditFailureStatus` defines a contract for mapping a failure to an HTTP status.
- `HasAuditReason` defines a contract for obtaining a stable audit reason from an object.

This module does not implement authentication or authorization policy evaluation. Instead, it observes the result of authorization processing and supplies audit configuration and contracts used by the wider audit subsystem.

## Responsibilities

The module has four related responsibilities:

1. **Authorization failure observation**: Receive an `AccessDeniedException` through the `AccessDeniedObserver` integration point.
2. **Duplicate prevention**: Avoid recording a denial when the audited method pipeline has already recorded the same failure.
3. **Request context enrichment**: Identify the denied operation from the current servlet request method and Spring MVC route pattern.
4. **Spring Boot integration and extension contracts**: Auto-register audit components in servlet applications and provide small interfaces for failure status and audit-reason resolution.

## Architecture Overview

The runtime path is centered on `AccessDeniedAuditor`. Spring Security reports a denied operation through `AccessDeniedObserver`; the auditor checks the audited-method state and, when necessary, sends an `AuditEntry` to `AuditRecorder`.

```mermaid
flowchart LR
    Security["Spring Security"] -->|"AccessDeniedException"| Observer["AccessDeniedObserver"]
    Observer --> Auditor["AccessDeniedAuditor"]
    Auditor --> Runner["AuditedMethodRunner"]
    Auditor --> Request["Servlet Request Context"]
    Auditor --> Recorder["AuditRecorder"]
    Recorder --> Entry["AuditEntry"]
    Entry --> Store["Audit Subsystem"]
    Auto["AuditAutoConfiguration"] --> Scan["Audit Component Scan"]
    Scan --> Auditor
```

`AuditAutoConfiguration` is the bootstrap boundary. It is loaded as Spring Boot auto-configuration only for servlet web applications, then scans the package containing the audit components. The configuration excludes itself from the scan to prevent self-registration through component scanning.

## Components

### Access Denied Auditor

`AccessDeniedAuditor` is a Spring component that implements `AccessDeniedObserver`. Its `onAccessDenied` method performs the following sequence:

1. Receives an `AccessDeniedException`.
2. Asks `AuditedMethodRunner` whether the exception has already been recorded.
3. Returns immediately when the exception is already represented in the audit stream.
4. Resolves the current endpoint from the servlet request context.
5. Builds an `AuditEntry` with authorization-refusal metadata.
6. Records the entry once through `AuditRecorder`.

The emitted entry uses the following values from the audit model:

| Field | Value | Meaning |
| --- | --- | --- |
| Action | `AUTH_ACCESS_REFUSE` | The request was refused by authorization checks. |
| Outcome | `REFUSED` | The operation did not succeed because access was denied. |
| Reason | `AccessDeniedException.getMessage()` | The failure message supplied by the exception. |
| Target identifier | Current endpoint | The HTTP method and matched Spring MVC route pattern. |

The endpoint is formed as `HTTP_METHOD` followed by the value of Spring MVC's `BEST_MATCHING_PATTERN_ATTRIBUTE`, for example, `GET /api/devices/{id}` when that route pattern is available. The implementation deliberately uses the matched pattern rather than a potentially identifier-bearing request URI, which gives the audit target a route-level identity.

The call to `recordOnce` provides a second layer of idempotency at the recorder boundary. Together with the `alreadyRecorded` check, this prevents duplicate authorization-refusal entries when the same denial travels through both method-level auditing and request-level access-denied handling.

Source: [AccessDeniedAuditor.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AccessDeniedAuditor.java)

### Audit Auto Configuration

`AuditAutoConfiguration` is a Spring Boot `@AutoConfiguration` restricted to servlet web applications through `@ConditionalOnWebApplication` with `SERVLET` type.

Its component scan uses `AuditAutoConfiguration.class` as the package anchor. The scan discovers the audit components in the same package while excluding the auto-configuration class itself. This arrangement keeps consumers from requiring explicit component-scan declarations for the audit package.

The configuration is intentionally not activated for non-servlet applications. Reactive or non-web applications therefore do not receive this servlet request based authorization observer from this configuration class.

Source: [AuditAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditAutoConfiguration.java)

### Audit Failure Status

`AuditFailureStatus` is a functional extension contract for converting a `Throwable` into an optional `HttpStatusCode`:

```java
Optional<HttpStatusCode> statusOf(Throwable failure);
```

The optional result allows an implementation to distinguish between failures it understands and failures for which it has no status mapping. The interface itself does not define precedence, default statuses, logging, or exception handling. Those policies remain with the consuming audit or web layer.

Source: [AuditFailureStatus.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/AuditFailureStatus.java)

### Has Audit Reason

`HasAuditReason` is a small domain contract for objects that can expose a reason suitable for audit use:

```java
String auditReason();
```

Implementations can provide a normalized or domain-specific explanation without requiring the audit code to know the object's concrete type. The interface does not prescribe whether the result is user-facing, localized, nullable, or unique. Callers should therefore define those expectations at the integration boundary.

Source: [HasAuditReason.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit/src/main/java/com/openframe/audit/HasAuditReason.java)

## Authorization Denial Flow

The following flow describes the concrete behavior implemented by `AccessDeniedAuditor`.

```mermaid
flowchart TD
    Start["Authorization denial received"] --> Duplicate{"Already recorded?"}
    Duplicate -->|"Yes"| Stop["Return without recording"]
    Duplicate -->|"No"| Context["Read current servlet request"]
    Context --> Endpoint["Build method and matched route pattern"]
    Endpoint --> Build["Build refused AuditEntry"]
    Build --> Once["Call recordOnce"]
    Once --> Complete["Audit refusal recorded"]
```

The request-context lookup uses `RequestContextHolder.currentRequestAttributes()`, casts the attributes to `ServletRequestAttributes`, and obtains the current `HttpServletRequest`. It then combines `request.getMethod()` with `HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE`.

Because the implementation requires a current servlet request, `AccessDeniedAuditor` is intended for the servlet web execution path enabled by `AuditAutoConfiguration`. The auto-configuration condition and the request-context dependency should be considered together when embedding the library.

## Component Interaction

```mermaid
sequenceDiagram
    participant Sec as Spring Security
    participant Obs as AccessDeniedObserver
    participant Aud as AccessDeniedAuditor
    participant Run as AuditedMethodRunner
    participant Req as RequestContextHolder
    participant Rec as AuditRecorder

    Sec->>Obs: Publish access denied exception
    Obs->>Aud: onAccessDenied(exception)
    Aud->>Run: alreadyRecorded(exception)
    alt Denial already recorded
        Run-->>Aud: true
        Aud-->>Obs: Return
    else Denial not recorded
        Run-->>Aud: false
        Aud->>Req: Read current servlet request
        Req-->>Aud: HTTP method and route pattern
        Aud->>Rec: recordOnce(refused entry, endpoint)
        Rec-->>Aud: Complete recording
        Aud-->>Obs: Return
    end
```

## Configuration And Lifecycle

### Startup

1. Spring Boot evaluates `AuditAutoConfiguration`.
2. The servlet-web condition is checked.
3. If the application is servlet-based, the audit package is component-scanned.
4. `AccessDeniedAuditor` becomes available as a Spring-managed component.
5. The observer can then participate in the application's access-denied notification path.

### Request Time

1. An authorization check rejects a request.
2. The rejection is delivered to the `AccessDeniedObserver` contract.
3. `AccessDeniedAuditor` checks whether another audited path already handled the exception.
4. The current request supplies the endpoint target.
5. `AuditRecorder` receives a refusal entry through its idempotent recording operation.

### Shutdown

The provided components do not define custom shutdown behavior, resource ownership, or persistence flushing. Those concerns belong to the surrounding Spring application and the audit recorder implementation.

## Data And Error Semantics

### Audit Action And Outcome

Authorization failures are represented with the audit model's `AUTH_ACCESS_REFUSE` action and `REFUSED` outcome. These constants distinguish an access-control refusal from general application failure or successful authorization.

### Reason Propagation

`AccessDeniedAuditor` copies the exception message into the audit entry's reason field. Since the source is an exception message, applications should avoid placing secrets or sensitive request data in access-denied exception messages.

`HasAuditReason` provides a separate, explicit mechanism for domain objects to supply audit reasons. It does not replace exception-message propagation in `AccessDeniedAuditor`.

### Missing Request Context

The concrete implementation expects a servlet request to be bound to the current thread. The provided code does not define a fallback endpoint when request attributes are unavailable. Consumers running the observer outside a servlet request should account for that execution constraint rather than assuming an endpoint can always be resolved.

### Failure Status Mapping

`AuditFailureStatus.statusOf` returns `Optional<HttpStatusCode>`, so callers must handle an empty result. The interface does not mandate a particular mapping for `AccessDeniedException` or any other exception type.

## Integration Boundaries

The module relies on the following contracts and framework services:

| Boundary | Role in this module |
| --- | --- |
| `AccessDeniedObserver` | Delivers authorization-denial notifications to `AccessDeniedAuditor`. |
| `AccessDeniedException` | Carries the denied-operation failure and reason message. |
| `AuditRecorder` | Persists or forwards the constructed audit entry and enforces recording semantics. |
| `AuditedMethodRunner` | Indicates whether the denial has already been recorded by an audited method path. |
| `AuditEntry` | Carries action, outcome, reason, and target metadata. |
| Spring `RequestContextHolder` | Provides access to the current servlet request. |
| Spring MVC `HandlerMapping` | Supplies the best matching route pattern. |
| Spring Boot auto-configuration | Activates the component scan in servlet applications. |

The implementations of `AuditRecorder` and `AuditedMethodRunner` belong to the broader audit and method-interception design. They are intentionally treated here as integration contracts because their implementations are not among this module's four supplied core components.

## Operational Considerations

- **Servlet-only activation**: This configuration does not activate the observer for reactive web applications.
- **Route-level targeting**: Audit targets use the HTTP method and matched route pattern, not necessarily the raw request URI.
- **Duplicate protection**: Both the runner check and recorder method communicate an expectation of at-most-once recording for a denial.
- **Message hygiene**: Exception messages become audit reasons and should be safe for audit storage.
- **Optional status results**: Consumers of `AuditFailureStatus` must handle an absent status mapping.
- **Request binding**: Endpoint extraction depends on a request being available through Spring's request context.

## Testing Focus

Tests for this module should verify behavior at the integration boundaries rather than only object construction:

1. A new access denial creates an `AuditEntry` with `AUTH_ACCESS_REFUSE` and `REFUSED`.
2. The exception message is copied to the entry reason.
3. The target identifier combines the request method and best matching route pattern.
4. An already-recorded denial does not call `AuditRecorder`.
5. The recorder receives the endpoint as the idempotency or target key passed to `recordOnce`.
6. `AuditAutoConfiguration` activates for servlet applications and does not activate for non-servlet applications.
7. Implementations of `AuditFailureStatus` correctly represent both mapped and unmapped failures.
8. Implementations of `HasAuditReason` expose the expected domain-specific reason.

## Summary

Authorization And Configuration is the audit integration boundary for servlet authorization failures. Its central component, `AccessDeniedAuditor`, converts an access-denied notification into a deduplicated refused audit entry enriched with the current HTTP method and route pattern. `AuditAutoConfiguration` makes that behavior available automatically in servlet applications, while `AuditFailureStatus` and `HasAuditReason` provide focused contracts for failure-to-status and domain-to-reason translation.
