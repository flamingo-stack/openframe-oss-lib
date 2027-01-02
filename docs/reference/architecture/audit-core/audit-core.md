# Audit Core

Audit Core is the servlet-oriented Spring module that turns application activity, authorization failures, and execution outcomes into structured audit events. It combines annotation-driven interception, expression-based event construction, target metadata, failure de-duplication, and Kafka delivery with a resend fallback.

The module is published as `com.openframe.oss:openframe-audit` version `7.3.41`. It is consumed by OpenFrame services through the OpenFrame OSS Library distribution. Audit Core also works with the repository's Kafka, Mongo, security, data-model, and reactive audit modules; those integrations are described here only where they are visible from the supplied components.

## Purpose and Scope

Audit Core provides the application-facing mechanics for recording security-sensitive and operational changes:

- Intercepts methods annotated with `@Audited` and evaluates target, tenant, organization, device, condition, and detail expressions.
- Validates audited methods during Spring startup so methods that cannot be proxied or whose expressions cannot be evaluated fail fast.
- Records access-denied events once per failure and preserves the HTTP endpoint that was refused.
- Builds consistent entries for script and command execution completion, refusal, failure, and expiry.
- Registers OpenFrame target types with names, identifiers, contextual relationships, ignored fields, and masked fields.
- Publishes audit events to Kafka and retains retryable failures as unsent events.
- Provides small reusable contracts and helpers for audit reasons, audited work, person identifiers, schedule removals, and credential-view records.

Audit Core does not define the complete audit persistence model or query API. Those concerns are supplied by the data and API modules that provide types such as `AuditEntry`, `AuditEvent`, `AuditAction`, and `AuditTargetType`.

## Architecture Overview

```mermaid
flowchart TD
    Application["OpenFrame application"] -->|"calls @Audited method"| Proxy["Spring AOP proxy"]
    Proxy --> Aspect["AuditAspect"]
    Aspect --> Expressions["Audit expression evaluation"]
    Aspect --> Runner["Audited method runner"]
    Runner --> Event["Audit event and entry"]
    Security["Access denied observer"] --> Denied["AccessDeniedAuditor"]
    Denied --> Event
    Execution["Script or command lifecycle"] --> Builders["ExecutionAuditEntries"]
    Builders --> Event
    Targets["OssAuditTargets"] --> Event
    Event --> Producer["AuditKafkaProducer"]
    Producer --> Kafka["Kafka audit topic"]
    Producer --> Retry["Unsent audit event repository"]
    Retry --> Kafka
```

### Runtime Components

| Area | Primary components | Responsibility |
| --- | --- | --- |
| Spring activation | `AuditAutoConfiguration` | Scans the Audit Core package only for servlet web applications. |
| Method interception | `AuditAspect`, `AuditedWork` | Wraps `@Audited` methods and represents work that may throw. |
| Startup validation | `AuditedMethodsCheck` | Verifies proxying, annotations, return types, target types, parameter names, and SpEL expressions. |
| Access denial | `AccessDeniedAuditor`, `RecordedFailures`, `AuditFailureStatus` | Records refused access without duplicating failures and provides a status-mapping extension point. |
| Event construction | `ExecutionAuditEntries`, `HasAuditReason`, `NoAnswerReason` | Normalizes execution outcomes and reusable failure reasons. |
| Delivery | `AuditKafkaProducer` | Serializes and sends events, retaining retryable failures for resend. |
| Target metadata | `AuditTargetProvider`, `OssAuditTargets`, `AuditPersonIds` | Describes audit target identity, display names, context, and data protection rules. |
| Specialized entries | `ScheduleRemovals`, `ToolCredentialParts` | Creates audit records for schedule cleanup and credential-field disclosure. |

## Sub-Module Documentation

The supplied source is naturally divided into two areas. The [Audit Processing](audit-processing.md) documentation covers configuration, interception, validation, delivery, and event helpers. The [Audit Targets](audit-targets.md) documentation covers target registration and specialized target-related records.

## Annotation-Driven Audit Flow

`AuditAspect` has highest precedence and applies around methods carrying `@Audited`. It resolves the concrete method behind interfaces and proxies before reading the annotation. It then creates an `AuditCall` with deferred evaluators for the target ID, details, tenant, target name, organization, and device. This lets the runner evaluate values both before and after invocation when comparisons or result-based target IDs are required.

```mermaid
sequenceDiagram
    participant Caller
    participant Proxy as "Spring proxy"
    participant Aspect as "AuditAspect"
    participant Runner as "Audited method runner"
    participant Service
    participant Producer as "Audit producer"

    Caller->>Proxy: invoke annotated method
    Proxy->>Aspect: capture join point
    Aspect->>Runner: create AuditCall and run work
    Runner->>Service: proceed with method
    Service-->>Runner: result or failure
    Runner->>Runner: evaluate conditions and details
    Runner->>Producer: submit audit event
    Producer-->>Runner: accepted or retained for resend
    Runner-->>Caller: return result or propagate failure
```

Important annotation constraints are enforced by `AuditedMethodsCheck`:

- The method must be visible to Spring AOP and not be private, final, or static.
- The annotation must be present on the method that the aspect sees, rather than only inherited from an interface or override.
- The bean must be proxied.
- The method must not return asynchronous work that completes later, and it must not itself run under `@Async`, because the audit would otherwise be recorded at the wrong time or lose caller context.
- A target type must be explicit or supplied by the selected action.
- Detail expressions must parse, use known parameters or built-in variables, and use unique detail keys.
- `#result` cannot be used by a void method. For compared updates, the target ID should come from an argument rather than `#result` so the pre-call state remains available.

## Access-Denied Recording

`AccessDeniedAuditor` implements `AccessDeniedObserver`. When authorization rejects a request, it first checks whether the exception or one of its causes has already been recorded by the runner. If not, it creates an `AUTH_ACCESS_REFUSE` entry with `REFUSED` outcome, the exception message as the reason, and a target ID formed from the HTTP method and Spring's best matching route pattern. `recordOnce` prevents duplicate entries for the same endpoint and failure path.

`RecordedFailures` uses a weak-key Caffeine cache and stores every throwable in the exception chain. Weak keys avoid retaining application exceptions after request processing while still allowing wrapped exceptions to be recognized as already recorded.

## Execution Outcome Records

`ExecutionAuditEntries` translates `ScriptExecution` and `CommandExecution` state into entries with tenant ID, execution ID, exit code, and related script or execution IDs. Successful runs produce `EXECUTION_END` with a successful outcome. Cancelled runs and known failure reasons produce failed end records with human-readable reasons. Refused completion and expiry have dedicated helpers and outcomes.

The failure mapping includes agent timeout, missing user session, inability to launch, interruption, system script error, missing acknowledgement, missing agent result, and unknown failures. Script executions additionally retain either the related script ID or package execution ID, depending on whether a package name exists.

## Delivery and Failure Handling

`AuditKafkaProducer` implements `AuditEventProducer`. When enabled, it checks Kafka connectivity after singleton initialization without preventing application startup if Kafka is still connecting. Each event is mapped to its wire message, serialized as JSON, and sent using the event ID as the Kafka key.

Delivery has three outcomes:

1. Kafka accepts the send request and the producer returns success.
2. Kafka reports a retryable failure. The serialized message is saved as `UnsentAuditEvent` for later resend.
3. Kafka reports a permanent failure, or both Kafka and the repository fail. The event is logged as not stored and the producer reports failure.

The topic is configured through `openframe.audit.kafka.topic`; activation is controlled by `openframe.audit.enabled`. The producer's fallback depends on `UnsentAuditEventRepository` and therefore requires the corresponding data persistence configuration.

## Data Protection and Target Context

Audit target metadata supplies stable target IDs and display names while controlling what is compared or exposed. The OpenFrame target catalog covers tickets, devices, users, organizations, tenants, scripts, operating-system updates and policies, disk encryption settings, MDM profiles, script and software schedules, executions, tags, knowledge-base items and images, ticket statuses, time entries, roles, API keys, install codes, integrated tools, invitations, OAuth clients, and SSO configuration.

Target definitions can add tenant, organization, and device context; select a non-default ID field; ignore volatile fields; mask secrets or sensitive content; and mark secret identifiers. Examples include masking script bodies, tool credentials, OAuth client secrets, API key hashes, MDM payloads, and knowledge-base content. Volatile telemetry, timestamps, lease state, and derived status fields are ignored where appropriate to keep audit diffs meaningful.

## Specialized Helpers

- `ScheduleRemovals.of` creates successful removal entries for script and software schedules when a machine lifecycle change removes a device from schedules. The machine ID is stored in the `MACHINE_IDS` detail.
- `ToolCredentialParts.sent` reports only credential fields that are present and requested: username, password, or API key. `views` turns those disclosures into `TOOL_CREDENTIALS_VIEW` entries without storing credential values.
- `HasAuditReason` supplies a common `auditReason()` contract for domain failures.
- `NoAnswerReason.after` converts a timeout in seconds into a rounded-up minute message.
- `AuditFailureStatus` allows an integration to map a throwable to an HTTP status without coupling the core auditing pipeline to one exception hierarchy.
- `AuditPersonIds` allows a provider to expand one person identifier into all identifiers relevant to an audit query or record.

## Configuration and Operational Notes

Audit Core is auto-configured only in servlet web applications. Ensure the application has Spring AOP proxying, the audit data model and recorder services, Kafka configuration, and the unsent-event repository available before enabling it.

For reliable auditing:

- Compile Java sources with parameter metadata so SpEL expressions can resolve method arguments.
- Keep audited methods synchronous and externally invoked through their Spring proxy.
- Treat `openframe.audit.enabled` as an operational switch: disabling it also skips startup validation and Kafka readiness probing.
- Configure the audit topic and monitor logs for permanent Kafka rejection or fallback persistence failures.
- Review masked and ignored fields whenever target documents gain sensitive or volatile properties.
- Avoid using result-based IDs for compared updates; use a stable input identifier instead.

## Dependency Boundaries

```mermaid
flowchart LR
    AuditCore["Audit Core"] --> DataModel["Audit data model and repositories"]
    AuditCore --> Spring["Spring AOP and servlet context"]
    AuditCore --> KafkaApi["Spring Kafka"]
    AuditCore --> Security["Gateway access-denied observer"]
    AuditCore --> Caffeine["Caffeine failure cache"]
    DataModel --> Storage["Mongo-backed unsent event storage"]
    KafkaApi --> Kafka["Kafka audit topic"]
```

The module's public behavior is centered on the `openframe.audit` package and its `targets` package. Changes to audit actions, target semantics, event serialization, or resend behavior should be coordinated with the data, Kafka, stream-processing, and API consumers that read the resulting records.
