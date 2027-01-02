# Audit Reactive

## Overview

The Audit Reactive module is the Spring Boot integration layer that enables audit support in reactive web applications. Its current implementation has two responsibilities:

- Register reactive audit components only when the application is a reactive web application.
- Resolve the Kafka topic used for audit publication from the `openframe.audit.kafka.topic` configuration property.

The module is intentionally small. It supplies the reactive application wiring and topic selection boundary, while audit event creation, audit semantics, Kafka publishing, and downstream storage remain in collaborating modules such as Audit Core, Data Kafka, and the services that emit audited work.

The module is published as the Maven artifact `com.openframe.oss:openframe-audit-reactive:7.3.41`.

## Architecture Overview

```mermaid
flowchart TD
    Application["Reactive Spring Boot Application"] --> AutoConfiguration["Reactive Audit Auto-Configuration"]
    AutoConfiguration -->|"Reactive web application only"| ComponentScan["Component Scan"]
    ComponentScan --> TopicResolver["Default Audit Topic Resolver"]
    Configuration["openframe.audit.kafka.topic"] --> TopicResolver
    RequestContext["Reactor Context View"] --> TopicResolver
    TopicResolver --> AuditPipeline["Audit Publishing Pipeline"]
    AuditPipeline --> KafkaTopic["Configured Kafka Audit Topic"]
```

`ReactiveAuditAutoConfiguration` is the entry point. When Spring Boot evaluates the auto-configuration in a reactive web application, it scans the package containing the module's reactive components. The scan excludes the auto-configuration class itself to avoid recursively rediscovering it.

`DefaultAuditTopicResolver` is the topic-selection adapter. It implements `AuditTopicResolver` and returns the configured topic for every invocation. Although the resolver receives a Reactor `ContextView`, the default implementation does not currently use request-context values, so topic selection is application-wide rather than request- or tenant-specific.

## Component Responsibilities

### Reactive Audit Auto-Configuration

**Class:** `ReactiveAuditAutoConfiguration`

**Source:** [ReactiveAuditAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit-reactive/src/main/java/com/openframe/audit/reactive/ReactiveAuditAutoConfiguration.java)

This class is annotated with `@AutoConfiguration`, allowing Spring Boot to discover it through the module's auto-configuration metadata. Its behavior is constrained by `@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)`, which prevents the reactive components from being activated in servlet-only applications.

The class also declares a component scan rooted at its own package. The scan excludes `ReactiveAuditAutoConfiguration` itself because Spring Boot is already processing that class as auto-configuration. The result is a focused registration boundary for components in `com.openframe.audit.reactive`, including the default topic resolver.

### Default Audit Topic Resolver

**Class:** `DefaultAuditTopicResolver`

**Source:** [DefaultAuditTopicResolver.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-audit-reactive/src/main/java/com/openframe/audit/reactive/DefaultAuditTopicResolver.java)

This class is a Spring `@Component` and implements `AuditTopicResolver`. Lombok's `@RequiredArgsConstructor` supplies constructor-based injection for the final `topic` field, while `@Value("${openframe.audit.kafka.topic}")` binds the field to the application property.

Its `topicOf(ContextView requestContext)` method returns the configured topic without inspecting `requestContext`. The method therefore provides a stable topic-resolution policy that can be used by reactive audit code without coupling the caller to Spring configuration details.

## Startup And Runtime Flow

```mermaid
sequenceDiagram
    participant Boot as "Spring Boot"
    participant Config as "Reactive Audit Auto-Configuration"
    participant Resolver as "Default Audit Topic Resolver"
    participant Pipeline as "Audit Publishing Pipeline"
    participant Kafka as "Kafka"

    Boot->>Config: Evaluate auto-configuration
    Config->>Config: Check for reactive web application
    Config->>Resolver: Discover component in reactive package
    Boot->>Resolver: Inject openframe.audit.kafka.topic
    Pipeline->>Resolver: topicOf(requestContext)
    Resolver-->>Pipeline: Return configured topic
    Pipeline->>Kafka: Publish audit event to topic
```

### Startup Behavior

1. Spring Boot discovers `ReactiveAuditAutoConfiguration`.
2. The reactive web application condition is evaluated.
3. If the condition matches, the package scan registers `DefaultAuditTopicResolver`.
4. Spring resolves `openframe.audit.kafka.topic` and injects its value into the resolver.
5. If the application is not reactive, this module's auto-configuration does not activate.

### Request-Time Behavior

1. A reactive audit publisher or related service calls `topicOf` with the current Reactor context.
2. `DefaultAuditTopicResolver` returns the configured topic.
3. The caller uses that topic when handing the audit event to the Kafka publishing pipeline.

The resolver does not mutate the Reactor context, perform I/O, inspect authentication state, or derive a topic from tenant data.

## Configuration Contract

The module requires the following property when its resolver is instantiated:

```yaml
openframe:
  audit:
    kafka:
      topic: openframe.audit
```

The value is treated as an opaque topic name and returned as-is. Topic creation, Kafka broker connectivity, serialization, retries, and delivery guarantees are outside the two components in this module.

If `openframe.audit.kafka.topic` is missing or cannot be resolved, Spring configuration binding may fail while creating `DefaultAuditTopicResolver`. Applications should define the property in the active configuration profile before enabling reactive audit support.

## Reactive Application Boundary

The module is enabled by application type rather than by an explicit feature flag:

- **Reactive web application:** The auto-configuration is eligible and the resolver is component-scanned.
- **Servlet web application:** The conditional auto-configuration does not apply.
- **Non-web application:** The reactive web condition does not apply.

This boundary prevents reactive audit infrastructure from being installed accidentally in applications whose execution model is not based on Spring WebFlux.

## Context And Multi-Tenancy Considerations

The `AuditTopicResolver` contract accepts a `ContextView`, which leaves room for implementations that need request metadata. The default implementation deliberately ignores that parameter and always returns one configured topic.

Consequently, this module does not provide:

- Per-tenant topic routing.
- Per-request topic overrides.
- Topic selection based on authentication or authorization context.
- Fallback topic selection when configuration is absent.

If an application requires contextual routing, it should provide an alternative `AuditTopicResolver` implementation and ensure bean selection is unambiguous. Any such extension should preserve the reactive, non-blocking execution model.

## Integration Boundaries

The module sits between reactive Spring Boot startup and the broader audit pipeline:

| Boundary | Responsibility | Audit Reactive Responsibility |
|---|---|---|
| Spring Boot | Discover and conditionally activate infrastructure | Supplies auto-configuration and component scanning |
| Reactive request processing | Carry request context through Reactor | Accepts `ContextView` through the resolver contract |
| Audit Core | Define audit concepts and audited execution behavior | Provides topic resolution only; it does not define audit semantics |
| Data Kafka | Configure Kafka integration and transport concerns | Supplies the configured destination to the caller |
| Kafka | Deliver audit records | Not managed directly by this module |

These boundaries keep topic selection independent from event construction and transport implementation.

## Operational Characteristics

### Non-Blocking Behavior

`topicOf` is a pure in-memory lookup. It performs no network access, blocking operation, or asynchronous scheduling. It is safe to call from a reactive execution path.

### Configuration Stability

The topic is injected during bean creation and stored in the resolver. Calls to `topicOf` return the same configured value for the lifetime of the bean unless the application rebuilds its context.

### Failure Modes

- **Missing property:** Bean creation can fail because the required placeholder cannot be resolved.
- **Incorrect topic name:** The resolver returns the value, but Kafka publication or broker-side validation may fail elsewhere.
- **Wrong application type:** In a servlet or non-web application, the reactive auto-configuration is intentionally inactive.
- **Competing resolver bean:** A consuming application that registers another `AuditTopicResolver` may need explicit bean-selection configuration.

## Testing Guidance

Tests for the module should focus on the small set of observable contracts:

1. Construct `DefaultAuditTopicResolver` with a known topic and verify that `topicOf` returns it.
2. Pass different `ContextView` instances and verify that the default resolver returns the same topic for each one.
3. Start a reactive application context and verify that the resolver bean is available when `openframe.audit.kafka.topic` is configured.
4. Start a servlet or non-web context and verify that this reactive auto-configuration does not register its components.
5. Verify that a missing topic property produces a clear context-startup failure rather than silently selecting an unintended destination.

The module itself does not require an embedded Kafka broker to test topic resolution or conditional bean registration. Transport tests belong at the integration boundary that consumes the resolved topic.

## Extension Points

The principal extension point is `AuditTopicResolver`. The default implementation is appropriate when all audit records for an application share one Kafka topic. A custom implementation can use the supplied `ContextView` to read established request metadata, provided that it remains deterministic, non-blocking, and compatible with the consuming audit pipeline.

When replacing the default resolver, maintain these expectations:

- Return a valid Kafka topic name.
- Avoid blocking calls in `topicOf`.
- Keep contextual routing explicit and testable.
- Define bean precedence if both the default and custom implementations are present.

## Summary

Audit Reactive provides a narrow but important integration surface for reactive OpenFrame services. `ReactiveAuditAutoConfiguration` activates the package only for reactive web applications, and `DefaultAuditTopicResolver` converts the `openframe.audit.kafka.topic` property into the topic used by the audit pipeline. The implementation is context-aware at the API boundary but intentionally application-wide in its default routing policy.
