# Audit Core

## Purpose

The Audit Core module provides the cross-cutting audit infrastructure for OpenFrame's servlet-based Spring applications. It turns annotated method calls and denied authorization attempts into structured audit entries, evaluates audit metadata from method arguments and return values, validates audit declarations at startup, and defines the target metadata used to compare and protect audited changes.

The module is published as `com.openframe.oss:openframe-audit` at version `7.3.41`. It is a library rather than a standalone service: applications activate it through Spring Boot auto-configuration and use its annotations, extension points, and target definitions while the persistence and audit document types come from the surrounding data and model libraries.

## Architectural Role

Audit Core sits between application services, Spring AOP and Security, and the audit data model. The normal path is method-oriented: a service marks a method as audited, the aspect builds an audit call, and the runner records success or failure after the method completes. Authorization failures use a separate observer path so rejected requests are recorded even when an audited method is never entered.

```mermaid
flowchart LR
    AppService["Application Service"] --> AuditedMethod["@Audited Method"]
    AuditedMethod --> Aspect["Audit Aspect"]
    Aspect --> Expressions["Audit Expressions"]
    Aspect --> Runner["Audited Method Runner"]
    Runner --> Recorder["Audit Recorder"]
    Recorder --> AuditModel["Audit Entry and Audit Documents"]
    Security["Spring Security"] --> DeniedAuditor["Access Denied Auditor"]
    DeniedAuditor --> Runner
    Targets["OSS Audit Targets"] --> Recorder
    Startup["Spring Startup"] --> MethodsCheck["Audited Methods Check"]
    MethodsCheck --> AuditedMethod
```

## Main Responsibilities

- Intercept methods annotated with `@Audited` at the highest Spring AOP precedence.
- Resolve the concrete method behind Spring proxies and bridge methods before reading audit metadata.
- Evaluate target identifiers, names, tenant and organization context, device context, conditions, and detail expressions.
- Delegate execution and duplicate prevention to the audited method runner and recording collaborators.
- Record denied servlet requests with the `AUTH_ACCESS_REFUSE` action and `REFUSED` outcome.
- Validate annotated methods after singleton initialization so invalid SpEL, unsupported method shapes, and unusable target declarations fail early.
- Supply built-in audit target definitions for OpenFrame entities, including display-name extraction, context identifiers, ignored fields, masked fields, and secret handling.
- Provide small extension contracts for failure-to-status mapping, custom audit reasons, audited work, and additional target providers.

## Component Groups

### Method Interception and Recording

`AuditAspect` is the runtime entry point for annotated methods. It obtains the invoked method from the join point, resolves the most specific implementation method, handles proxy and bridge-method cases, and reads the `Audited` annotation. It then constructs an `AuditCall` containing lazy pre-call and post-call expressions before handing execution to `AuditedMethodRunner`.

The aspect supports metadata derived from both arguments and the result. A target identifier can therefore be available before invocation for updates, or after invocation for operations whose identifier is created by the method. Conditions determine whether an event is recorded, while details and contextual identifiers are evaluated against the same argument and result model.

The runner and recorder are referenced by the supplied components but are not defined in the provided core-component set. Their responsibilities can be summarized from their call sites: the runner executes the work, handles audit outcomes and failure behavior, and prevents an exception from being recorded more than once; the recorder persists or dispatches the resulting `AuditEntry`.

### Authorization-Denial Auditing

`AccessDeniedAuditor` implements `AccessDeniedObserver` and covers the security failure path. When access is denied, it first asks `AuditedMethodRunner` whether the exception has already been recorded. If not, it builds an audit entry with:

- Action `AUTH_ACCESS_REFUSE`.
- Outcome `REFUSED`.
- The exception message as the reason.
- The current HTTP method and Spring's best-matching route pattern as the target identifier.

The observer reads the request from `RequestContextHolder` and therefore expects to run in a servlet request context. This path is intentionally separate from `AuditAspect`: authorization can fail before the target controller or service method is invoked.

### Startup Validation

`AuditedMethodsCheck` implements `SmartInitializingSingleton`. When `openframe.audit.enabled` is enabled, it scans bean definitions after singleton initialization and validates every discoverable `@Audited` method. It skips the check when auditing is disabled and avoids forcing non-singleton or lazy beans into creation merely for inspection.

The validator checks that:

- The method is interceptable and is not private, final, or static.
- The annotation is present directly on the method that the aspect will see.
- The bean is represented by a Spring AOP proxy when the bean is available.
- The method does not return a delayed or asynchronous result such as a `Future`, `CompletionStage`, reactive `Publisher`, `DeferredResult`, or streaming response.
- The method is not itself asynchronous through `@Async`.
- Exactly one effective target type exists, either explicitly or through the action's default.
- Detail declarations use the `key = expression` form and do not repeat keys.
- SpEL expressions parse successfully and reference method parameters or recognized built-in variables.
- `#result` is not used by a void method.
- A method parameter does not collide with reserved expression variables such as `#result` or `#root`.
- Update comparisons do not derive the target identifier only from `#result`, which would make pre-call comparison impossible.

Any problems are collected and reported together through an assertion after scanning. This makes configuration errors visible during startup instead of silently producing incomplete or empty audit records.

### Target Metadata

`AuditTargetProvider` is the extension point for target metadata. Its `targets()` method returns the target definitions known to an application. `OssAuditTargets` supplies the OpenFrame defaults for entities such as tickets, devices, users, organizations, tenants, scripts, operating-system updates, executions, knowledge-base content, API keys, integrated tools, invitations, OAuth clients, SSO configuration, tags, and time entries.

A target definition can provide:

- The audit target type and backing Java class.
- A display-name function for human-readable audit entries.
- A custom identifier field.
- Tenant, organization, or device context extraction.
- Fields to ignore during change comparison.
- Fields to mask before storing audit details.
- Secret-identifier behavior for sensitive target types.

The definitions deliberately exclude volatile operational fields and redact credentials or content that should not appear in audit records. For example, device telemetry and last-seen fields are ignored, user password hashes are masked, and integrated-tool credentials and connector data are masked.

### Credential Exposure Auditing

`ToolCredentialParts` contains focused helpers for auditing credential views without recording secret values. `views` creates a successful `TOOL_CREDENTIALS_VIEW` entry for each integrated tool for which one or more credential fields were sent. `sent` reports only field names, such as `username`, `password`, or `apiKey`, and accepts a predicate so callers can restrict the fields being considered.

A null credential object or blank credential values produce no reported fields. Consequently, the helper records that credential material was viewed, but does not copy the material into an audit event.

### Supporting Contracts and State

- `AuditFailureStatus` maps a thrown failure to an optional HTTP status code, allowing applications to customize failure classification.
- `AuditedWork` is a checked-exception-capable functional interface for passing work into audit execution utilities.
- `HasAuditReason` marks failures or domain objects that can provide a user-facing audit reason.
- `RecordedFailures` keeps weak-key references to exceptions and their causes. It prevents duplicate recording while allowing exception objects to be reclaimed when no longer reachable.
- `AuditAutoConfiguration` enables the module only for servlet web applications and component-scans the Audit Core package without recursively registering the auto-configuration class itself.

## Request And Method Flow

```mermaid
sequenceDiagram
    participant Caller as "Application Caller"
    participant Proxy as "Spring AOP Proxy"
    participant Aspect as "Audit Aspect"
    participant Runner as "Audited Method Runner"
    participant Target as "Target Method"
    participant Recorder as "Audit Recorder"

    Caller->>Proxy: Invoke annotated method
    Proxy->>Aspect: Create join point
    Aspect->>Aspect: Resolve method and audit metadata
    Aspect->>Runner: Build AuditCall and execute work
    Runner->>Target: Proceed with invocation
    Target-->>Runner: Return result or throw failure
    Runner->>Recorder: Record outcome and metadata
    Recorder-->>Caller: Return result or rethrow failure
```

For a result-dependent target identifier, the expression is evaluated after the target method returns. For a change comparison, the target provider supplies the entity identity and filtering rules so volatile fields do not create misleading audit changes. If the method fails, the runner and failure-status extension determine how the failure is represented; `AccessDeniedAuditor` separately handles authorization refusals.

## Authorization-Denial Flow

```mermaid
flowchart TD
    Request["Servlet Request"] --> Security["Spring Security Authorization"]
    Security --> Decision{{"Access Granted?"}}
    Decision -->|"Yes"| Controller["Controller or Service"]
    Decision -->|"No"| Denied["AccessDeniedException"]
    Denied --> Duplicate{{"Already Recorded?"}}
    Duplicate -->|"Yes"| Stop["Stop"]
    Duplicate -->|"No"| Endpoint["Resolve HTTP Method and Route Pattern"]
    Endpoint --> Refusal["Build Refused Audit Entry"]
    Refusal --> Record["Record Once"]
```

## Target Coverage

The built-in target catalog covers the following logical target types:

| Target Type | Backing Domain | Important Audit Policy |
| --- | --- | --- |
| Ticket | Ticket | Uses title or ticket number, preserves organization and device context, ignores selected activity fields |
| Device | Machine | Uses the machine identifier, preserves organization and device context, ignores telemetry and volatile state |
| User | User | Uses name or email, ignores synchronization and login timestamps, masks the password hash |
| Organization | Organization | Uses the organization identifier and organization name |
| Tenant | Tenant | Uses the tenant identifier and name |
| Script | Script | Uses the script name, ignores content hash, masks body and variable values |
| OS Update | OsUpdate | Uses the display name |
| OS Update Policy | OsUpdatePolicy | Uses the policy name and ignores the update timestamp |
| Script Schedule | ScheduleScript | Uses the schedule name, ignores run timestamps, masks custom parameters |
| Software Schedule | SoftwareSchedule | Uses the schedule name and ignores run timestamps |
| Execution | ScriptExecution or CommandExecution | Uses execution identity, preserves device context, masks output and error fields |
| Tag | Tag | Uses the tag key |
| Knowledge-Base Article or Folder | KnowledgeBaseItem | Uses the item name and masks content |
| Image | KnowledgeBaseImage | Uses the file name |
| Ticket Status | TicketStatusDefinition | Uses the status name |
| Time Entry | TimeEntry | Uses ticket title or ticket number and preserves organization context |
| API Key | ApiKey | Uses the key name and masks the hashed key |
| Integrated Tool | IntegratedTool | Uses the tool name and masks credentials and connector data |
| Invitation | Invitation | Uses the email and marks the identifier as secret |
| OAuth Client | OAuthClient | Uses the client identifier, preserves device context, and masks the client secret |
| SSO Configuration | SSOConfig | Uses the provider, uses provider as the identifier, and masks the client secret |

## Configuration And Activation

`AuditAutoConfiguration` is a Spring Boot auto-configuration guarded by `ConditionalOnWebApplication` with servlet type. When active, it component-scans the package containing the audit implementation. Applications therefore need a servlet-based Spring context and the module's normal audit property configuration.

The startup validator reads `openframe.audit.enabled`. When this property is false, declaration checks are skipped. When true, invalid audit declarations fail initialization with a combined diagnostic message. The supplied components do not define a default value for this property, so applications should configure it explicitly according to their deployment profile.

## Extension Points

### Adding A Target

Implement `AuditTargetProvider` and return an `AuditTarget` definition for each additional domain type. Follow the existing catalog's data-minimization pattern: define a stable identifier and display name, add context extractors where applicable, ignore volatile fields, and mask secrets or large sensitive values.

### Mapping Failure Statuses

Implement `AuditFailureStatus` when an application needs to map domain failures to HTTP status codes used in audit outcomes or response-aware recording. Return an empty `Optional` when a failure has no specialized status mapping.

### Supplying Audit Reasons

Implement `HasAuditReason` on exceptions or domain failures that need a stable, domain-specific reason rather than a raw exception message.

### Recording Credential Views

Use `ToolCredentialParts.sent` when a caller knows which credential fields were requested, and use `ToolCredentialParts.views` when recording the set of non-empty fields sent for multiple integrated tools. Neither helper should be changed to include credential values.

## Operational Considerations

- Keep audited methods synchronous through completion. Auditing an asynchronous return value records at the wrong lifecycle point, which is why startup validation rejects common asynchronous wrappers.
- Put `@Audited` directly on the concrete method intercepted by Spring AOP. An annotation inherited from an interface or overridden method is not sufficient for the aspect's method lookup.
- Ensure audited beans are eligible for Spring proxying and avoid private, final, or static audited methods.
- Use an argument-derived identifier for compared updates so the runner can load or compare the existing entity before invocation.
- Treat target masks and ignored fields as part of the security boundary. Adding a new domain property may require updating the target definition before that property is exposed in audit details.
- Preserve the duplicate-prevention path for access-denied exceptions. A security observer and an audited method can see related failures, and recording the same exception twice would produce misleading history.
- Keep request-context assumptions in mind when customizing denied-access handling. `AccessDeniedAuditor` is designed for servlet requests and uses the current `HttpServletRequest`.

## Relationship To Surrounding Modules

Audit Core consumes audit document and model types from the data layer, including `AuditEntry`, `AuditAction`, `AuditOutcome`, `AuditKind`, and `AuditTargetType`. It also integrates with the gateway security observer contract for authorization failures. API, management, client, and other service modules can use its annotation-driven interception without duplicating recording logic; their entity classes become auditable through the target catalog or an additional provider.

The repository publishes Audit Core as part of the OpenFrame OSS Library Maven artifacts. The repository ecosystem identifies OpenFrame OSS Tenant as a downstream consumer of `com.openframe.oss:openframe-audit`-adjacent library modules; consumers should treat public audit annotations, provider contracts, and target behavior as compatibility-sensitive APIs.

## Detailed Submodule Documentation

The implementation is further organized into the following generated submodule references:

- [Method Interception](method-interception.md) — runtime interception, expression validation, execution coordination, and duplicate-failure state.
- [Authorization and Configuration](authorization-and-configuration.md) — servlet auto-configuration, denied-access auditing, failure status mapping, and audit-reason contracts.
- [Target Metadata](target-metadata.md) — target-provider extension points, OpenFrame target definitions, and credential-view auditing.

## Core Components

- `AccessDeniedAuditor` — records refused servlet authorization requests.
- `AuditAspect` — intercepts `@Audited` methods and creates audit calls.
- `AuditAutoConfiguration` — activates component scanning in servlet applications.
- `AuditFailureStatus` — maps failures to optional HTTP status codes.
- `AuditedMethodsCheck` — validates audited declarations during startup.
- `AuditedWork` — represents checked-exception-capable audited work.
- `HasAuditReason` — supplies domain-specific audit reasons.
- `RecordedFailures` — weakly tracks failures already recorded.
- `AuditTargetProvider` — extension contract for target metadata.
- `OssAuditTargets` — registers OpenFrame's built-in target definitions.
- `ToolCredentialParts` — records credential-field views without secret values.
