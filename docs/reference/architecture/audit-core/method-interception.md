# Method Interception

The Method Interception module is the runtime interception and validation layer of the audit subsystem. It connects Spring AOP method advice with the audit execution pipeline, evaluates audit metadata around an annotated method invocation, and rejects invalid audit declarations during application startup.

The module is a child of [Audit Core](audit-core.md). Its four core components have distinct responsibilities:

- `AuditAspect` intercepts methods annotated with `@Audited` and builds an audit execution request.
- `AuditedMethodsCheck` validates every discoverable `@Audited` method after Spring singleton initialization.
- `AuditedWork` defines a small callback contract for work that may throw a checked exception.
- `RecordedFailures` remembers failures that have already been recorded, including their cause chain.

## Purpose And Scope

Method Interception addresses two complementary concerns:

1. **Runtime capture** — intercept an eligible Spring method, resolve its concrete implementation, evaluate SpEL-backed audit metadata, and delegate execution to `AuditedMethodRunner`.
2. **Configuration safety** — inspect audited methods before normal application use and fail startup when proxying, return types, target metadata, parameter names, or expressions would prevent a useful audit record.

The supplied components do not persist audit records directly. Persistence and audit target metadata belong to the surrounding Audit Core implementation. This module prepares and governs the interception boundary used by that implementation.

## Position In The Audit Subsystem

Method Interception sits below the audit package and works with types that are defined elsewhere in the same package or in the audit data model. `AuditAspect` supplies the runtime bridge, while `AuditedMethodsCheck` acts as a static-like verifier over the Spring bean factory.

```mermaid
flowchart TD
    Application["Application Service Method"] --> Annotation["@Audited Metadata"]
    Annotation --> Proxy["Spring AOP Proxy"]
    Proxy --> Aspect["AuditAspect"]
    Aspect --> Expressions["AuditExpressions"]
    Aspect --> Call["AuditCall"]
    Call --> Runner["AuditedMethodRunner"]
    Runner --> Target["Target Method Execution"]
    Runner --> AuditStore["Audit Recording Pipeline"]
    Startup["Spring Startup"] --> Checker["AuditedMethodsCheck"]
    Checker --> BeanFactory["ConfigurableListableBeanFactory"]
    Checker --> StartupDecision{{"Valid Audit Configuration?"}}
    StartupDecision -->|"Yes"| Ready["Application Ready"]
    StartupDecision -->|"No"| Failure["Startup Fails"]
```

## Runtime Architecture

### Audit Aspect

`AuditAspect` is a Spring `@Aspect` and `@Component`. Its advice has `HIGHEST_PRECEDENCE`, so it is intended to observe the invocation before lower-priority advice changes the call flow. The pointcut is annotation-based:

- It matches methods annotated with `com.openframe.audit.Audited`.
- It receives a `ProceedingJoinPoint`, allowing the runner to execute the original method exactly once through `joinPoint::proceed`.
- It delegates the complete lifecycle to `AuditedMethodRunner.run(...)` rather than recording before or after the method itself.

The aspect resolves the method in several steps. It starts with the method exposed by `MethodSignature`, obtains the most specific method for the target class using `AopUtils.getMostSpecificMethod`, and handles proxy or bridge-method cases with `BridgeMethodResolver`. It then retrieves the effective `@Audited` annotation with Spring's `AnnotationUtils`.

This resolution is important for interface-based proxies, inherited implementations, generic bridge methods, and target classes whose runtime type differs from the declared signature.

### Audit Call Construction

For each intercepted invocation, the aspect creates an `AuditCall` containing:

- The action from the `@Audited` annotation.
- A target type from the annotation when one is supplied; otherwise the action's default target type.
- A pre-invocation target identifier evaluator.
- A post-invocation target identifier evaluator.
- A flag indicating whether the target identifier reads from the result.
- A details evaluator for key/value detail expressions.
- Comparison and unchanged-record behavior.
- A condition evaluator that permits recording when no condition is present or when the condition evaluates to true.
- Evaluators for tenant, target name, organization, and device identifiers.
- The original invocation callback.

`AuditExpressions` performs the expression evaluation. The aspect supplies both method arguments and, when available, the method result so expressions can distinguish pre-call and post-call values. The target identifier is evaluated before and after execution because create and update operations can obtain or change identifying data at different points in the call.

```mermaid
sequenceDiagram
    participant Client as "Caller"
    participant Proxy as "Spring Proxy"
    participant Aspect as "AuditAspect"
    participant Expr as "AuditExpressions"
    participant Runner as "AuditedMethodRunner"
    participant Target as "Target Method"
    Client->>Proxy: "Invoke @Audited method"
    Proxy->>Aspect: "ProceedingJoinPoint"
    Aspect->>Aspect: "Resolve concrete method and annotation"
    Aspect->>Expr: "Build expression evaluators"
    Aspect->>Runner: "run(AuditCall, proceed)"
    Runner->>Target: "Proceed with original invocation"
    Target-->>Runner: "Return result or throw"
    Runner->>Expr: "Evaluate result-dependent metadata"
    Runner-->>Aspect: "Return result or propagate failure"
    Aspect-->>Proxy: "Return result or propagate failure"
    Proxy-->>Client: "Invocation outcome"
```

## Startup Validation

`AuditedMethodsCheck` implements `SmartInitializingSingleton`, so its validation runs after Spring has instantiated regular singleton beans. If `openframe.audit.enabled` is false, the check returns without inspecting beans. When enabled, it scans bean definitions, identifies audited methods, accumulates all problems, and throws an assertion failure containing every reported problem if the list is not empty.

The checker avoids forcing creation of lazy or non-singleton beans. It can still inspect their bean types, but it passes a null bean instance to the method checks when creating the bean would be inappropriate. For already-created beans, it verifies that the bean is an AOP proxy.

```mermaid
flowchart LR
    Begin["After Singleton Initialization"] --> Enabled{{"Audit Enabled?"}}
    Enabled -->|"No"| Skip["Skip Validation"]
    Enabled -->|"Yes"| Beans["Inspect Bean Definitions"]
    Beans --> Type["Resolve User Type"]
    Type --> Methods["Find @Audited Methods"]
    Methods --> Rules["Check Proxying, Metadata, Types, and Expressions"]
    Rules --> Problems{{"Problems Found?"}}
    Problems -->|"No"| Log["Log Checked Method Count"]
    Problems -->|"Yes"| Abort["Throw Startup Assertion Failure"]
```

### Bean And Proxy Resolution

The checker removes Spring proxy interfaces such as `SpringProxy`, `Advised`, and `DecoratingProxy` when identifying the user class behind a JDK proxy. If exactly one non-framework interface remains, that interface is used as the inspection type; otherwise the proxy type is retained. For non-proxy types, Spring's `ClassUtils.getUserClass` removes common enhancement details.

Audited methods are discovered with `ReflectionUtils.getUniqueDeclaredMethods`. Bridge methods are excluded, and `AnnotationUtils.findAnnotation` supports Spring's annotation lookup behavior. Runtime interception is stricter than annotation discovery: the annotation must be present directly on the method because an annotation inherited from an interface or overridden declaration is not necessarily visible to the pointcut at the method execution boundary.

## Validation Rules

The checker reports configuration problems instead of silently allowing audit events to disappear.

### Method Interceptability

An audited method is rejected when it is:

- `private`, `final`, or `static`, because the configured Spring proxy cannot intercept it in the expected way.
- On a bean that is not an AOP proxy, because calls to that bean do not pass through `AuditAspect`.
- Annotated only through an interface or overridden method, because the aspect requires the annotation on the method it observes.
- Annotated with `@Async`, or declared on a class carrying `@Async`, because execution moves to another thread and caller identity is no longer preserved at the audited boundary.

### Return Timing

The checker rejects methods that return work that completes asynchronously. It recursively examines generic type arguments up to three levels and recognizes common asynchronous types, including `Future`, `CompletionStage`, `Callable`, reactive `Publisher`, `DeferredResult`, `WebAsyncTask`, `ResponseBodyEmitter`, and `StreamingResponseBody`.

The reason is temporal: recording immediately around the method invocation would capture the creation of an asynchronous handle rather than the eventual work and result. The recommended boundary is the synchronous method that initiates the operation or another method that completes it synchronously.

### Target Type And Action Metadata

An audited method must have a target type either directly in its annotation or through the action's default target type. More than one explicit target type is reported because only the first target type is used by `AuditAspect`.

For non-void methods, a target identifier expression that reads `#result` is checked carefully. It cannot also read an argument, because that makes the source of identity ambiguous. For compared change actions, reading the identifier only from `#result` is rejected because the pre-call record cannot be located before the update and the change comparison would lose the intended record.

### Detail Definitions

Each detail must contain a non-empty key and expression separated by the audit detail separator. Repeated keys are reported because only the last value would survive in the resulting detail collection.

### SpEL Expressions And Parameters

The checker parses every non-empty audit expression with `SpelExpressionParser`. It verifies that:

- Every referenced variable is a method parameter or an allowed built-in audit variable.
- `#result` is not used by a method that returns `void` or `Void`.
- Parameter names are available in the compiled class, because expression evaluation depends on them.
- A method parameter is not named `result` or `root` when the corresponding names are reserved by the audit expression model.

Expressions are collected from target ID, condition, tenant ID, target name, organization ID, device ID, and the expression portion of each detail declaration.

## Failure Handling

`RecordedFailures` is a package-private utility backed by a Caffeine cache with weak keys. Its two operations are:

- `add(Throwable failure)` — records the failure and every throwable in its cause chain.
- `contains(Throwable failure)` — returns true when the failure or any throwable in its cause chain has previously been recorded.

Weak keys prevent the cache from retaining exception objects indefinitely. The utility stores only a boolean marker; it does not provide durable audit storage or a cross-process deduplication guarantee. Its intended role is local in-process coordination for the surrounding audit runner, especially when a failure can pass through multiple handling layers.

```mermaid
flowchart TD
    Error["Throwable Raised"] --> Causes["Enumerate Throwable Cause Chain"]
    Causes --> Cache["Weak-Key Caffeine Cache"]
    Cache --> Mark["Failure Marked Recorded"]
    Later["Later Failure Handling"] --> Lookup["Check Failure And Causes"]
    Lookup --> Known{{"Already Recorded?"}}
    Known -->|"Yes"| Avoid["Avoid Duplicate Handling"]
    Known -->|"No"| Record["Record Failure And Mark It"]
```

## Audited Work Contract

`AuditedWork<R, E extends Throwable>` is a functional interface with one method, `R run() throws E`. It provides a generic callback shape for code that needs to execute auditable work while preserving the result type and checked-exception flexibility.

The interface does not itself add interception, metadata, persistence, or failure caching. Those behaviors are supplied by the caller, normally the surrounding audit execution components. Its value is composability: code can pass a unit of work without forcing it into a specific exception type or return representation.

## End-To-End Processing

The complete lifecycle can be summarized as follows:

1. Spring discovers a bean method carrying `@Audited`.
2. When audit is enabled, `AuditedMethodsCheck` verifies that the method can be proxied and that its metadata and expressions are internally consistent.
3. Spring creates an AOP proxy for an eligible bean.
4. A caller invokes the proxied method.
5. `AuditAspect` resolves the concrete method and effective annotation.
6. The aspect creates lazy evaluators for identifiers, conditions, details, and contextual IDs.
7. `AuditedMethodRunner` receives the `AuditCall` and the original proceed callback.
8. The runner executes the method and coordinates audit recording around the result or failure.
9. `RecordedFailures` can identify failures already handled in the current process.
10. The original return value or exception is propagated back to the caller.

## Operational Considerations

- Keep audited methods proxy-compatible. Public, non-final, non-static methods on Spring-managed proxied beans are the safest boundary.
- Place `@Audited` directly on the method that the proxy intercepts rather than relying on interface inheritance.
- Avoid annotating methods that return deferred or streaming work. Audit the synchronous completion boundary instead.
- Compile classes with method parameter names available when audit expressions reference arguments.
- Use one target type and unique detail keys per audited method.
- Treat `#result` as available only after successful method completion and never use it for a void method.
- Keep audit expressions aligned with the method signature; startup validation intentionally fails fast when an expression references a missing parameter.
- Remember that `RecordedFailures` is an in-memory helper. It does not replace durable audit persistence or coordinate deduplication across application instances.

## Component Responsibilities

| Component | Responsibility | Lifecycle |
| --- | --- | --- |
| `AuditAspect` | Intercepts `@Audited` methods and constructs `AuditCall` instances | Invocation time |
| `AuditedMethodsCheck` | Validates proxy compatibility, metadata, return timing, and expressions | Application startup |
| `AuditedWork` | Represents executable work with a result and throwable type | Caller-defined |
| `RecordedFailures` | Tracks failures and their causes that have already been recorded | In-process runtime |

## Boundaries And Related Modules

Method Interception intentionally focuses on the method boundary. It relies on the parent Audit Core layer for annotation definitions, expression evaluation, audit call execution, target resolution, action semantics, and persistence integration. See [Audit Core](audit-core.md) for the parent module's broader audit responsibilities.

The module tree also contains a sibling authorization and configuration area and a sibling target metadata area under Audit Core. Those areas are separate from the interception mechanics described here; this document references them only as surrounding responsibilities and does not duplicate their implementation details.
