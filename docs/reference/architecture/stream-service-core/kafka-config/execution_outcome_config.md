# Execution Outcome Config

The Execution Outcome Config module is a small Spring configuration component in Stream Service Core. It selects and registers the `ExecutionOutcomeClassifier` used by RMM script execution handling. The selection is controlled by the `openframe.rmm.execution.script-error-status.enabled` property, allowing deployments to opt into script-error status classification while preserving legacy behavior by default.

Source: [`ExecutionOutcomeConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/ExecutionOutcomeConfig.java)

For the surrounding Kafka configuration boundary, see [Kafka Config](kafka-config.md).

## Purpose and Scope

Execution Outcome Config owns one responsibility: choosing the classifier implementation mode during Spring application-context initialization. It does not execute scripts, consume Kafka records, persist outcomes, or define the classifier's classification algorithm. Instead, it exposes a Spring-managed `ExecutionOutcomeClassifier` whose constructor receives a boolean indicating whether script-error status behavior is enabled.

The module provides two conditionally defined bean methods:

- `scriptErrorOutcomeClassifier()` creates a classifier with script-error status behavior enabled.
- `legacyOutcomeClassifier()` creates a classifier with legacy behavior enabled.

Because the conditions are complementary, the application receives one classifier bean for either an explicitly enabled flag or every other supported state represented by the configuration.

## Position in the Stream Service Core

Execution Outcome Config is a child of the Kafka Config area within Stream Service Core. Its lifecycle is tied to Spring configuration rather than directly to Kafka Streams. Kafka listeners and RMM handlers can depend on the classifier abstraction without reading the feature flag themselves.

```mermaid
flowchart TD
    Properties["Application Properties"] --> Flag["Script Error Status Flag"]
    Flag --> Config["Execution Outcome Config"]
    Config --> Classifier["Execution Outcome Classifier"]
    Classifier --> Rmm["RMM Script Execution Handling"]
    StreamCore["Stream Service Core"] --> Config
    KafkaConfig["Kafka Config"] --> StreamCore
```

## Configuration Contract

The feature flag is declared as a constant in `ExecutionOutcomeConfig`:

| Property | Accepted value | Result |
| --- | --- | --- |
| `openframe.rmm.execution.script-error-status.enabled` | `true` | Registers `ExecutionOutcomeClassifier(true)` through `scriptErrorOutcomeClassifier()` |
| `openframe.rmm.execution.script-error-status.enabled` | `false` | Registers `ExecutionOutcomeClassifier(false)` through `legacyOutcomeClassifier()` |
| Property absent | No value | Registers `ExecutionOutcomeClassifier(false)` because the legacy bean uses `matchIfMissing = true` |

The configuration uses Spring Boot's `@ConditionalOnProperty` with `havingValue`. The enabled bean matches only the literal value `true`. The legacy bean matches only `false` and also matches when the property is absent. Therefore, the intended operating modes are explicit opt-in to the new behavior or default-compatible legacy behavior.

## Bean Definitions

### Script Error Outcome Classifier

`scriptErrorOutcomeClassifier()` is a Spring `@Bean` method guarded by the feature flag being `true`. When selected, it constructs `ExecutionOutcomeClassifier` with `true`.

This mode is the opt-in path for deployments that want script errors represented using the newer script-error status behavior implemented by the classifier.

### Legacy Outcome Classifier

`legacyOutcomeClassifier()` is guarded by the feature flag being `false` and uses `matchIfMissing = true`. When selected, it constructs `ExecutionOutcomeClassifier` with `false`.

This mode preserves the existing behavior when the flag is explicitly disabled or has not been configured. The default is therefore backward-compatible with deployments that predate the feature flag.

## Bean Selection Flow

The following flow describes selection at application startup. The property is evaluated while Spring creates the application context; it is not evaluated for each script execution.

```mermaid
flowchart TD
    Start["Create Spring Application Context"] --> Read["Read Feature Flag"]
    Read --> Decision{{"Flag Is true?"}}
    Decision -->|"Yes"| NewBean["Create Classifier with true"]
    Decision -->|"No or absent"| LegacyDecision{{"Flag Is false or absent?"}}
    LegacyDecision -->|"Yes"| LegacyBean["Create Classifier with false"]
    LegacyDecision -->|"No"| NoBean["No Matching Configuration Bean"]
    NewBean --> Inject["Inject Classifier into RMM Handling"]
    LegacyBean --> Inject
```

The `NoBean` branch represents values outside the explicit `true` and `false` cases. The source configuration does not define a fallback condition for arbitrary values, so such values should be treated as invalid configuration rather than as an undocumented mode.

## Component Interaction

Execution Outcome Config is a factory boundary. It knows how to select the mode, while `ExecutionOutcomeClassifier` owns the behavior that interprets execution outcomes. Downstream RMM code should depend on the classifier bean and should not duplicate the property name or conditional logic.

```mermaid
classDiagram
    class ExecutionOutcomeConfig {
        -SCRIPT_ERROR_STATUS_FLAG
        +scriptErrorOutcomeClassifier()
        +legacyOutcomeClassifier()
    }
    class ExecutionOutcomeClassifier {
        +ExecutionOutcomeClassifier(boolean scriptErrorStatusEnabled)
    }
    class RmmExecutionHandling {
        +classifyExecutionOutcome()
    }

    ExecutionOutcomeConfig ..> ExecutionOutcomeClassifier : creates one mode
    RmmExecutionHandling --> ExecutionOutcomeClassifier : consumes
```

## Runtime Sequence

The feature flag affects classifier construction before RMM execution handling begins. Once injected, the classifier is reused as a normal Spring bean by the consuming service components.

```mermaid
sequenceDiagram
    participant Spring as Spring Context
    participant Config as Execution Outcome Config
    participant Classifier as Execution Outcome Classifier
    participant Rmm as RMM Execution Handling

    Spring->>Config: Evaluate conditional bean definitions
    alt Flag is true
        Config->>Classifier: Construct with true
    else Flag is false or absent
        Config->>Classifier: Construct with false
    end
    Spring->>Rmm: Inject selected classifier
    Rmm->>Classifier: Classify script execution outcome
    Classifier-->>Rmm: Return execution outcome classification
```

## Operational Behavior

- The feature is opt-in. Leaving `openframe.rmm.execution.script-error-status.enabled` unset selects the legacy classifier mode.
- The property is evaluated during Spring bean creation. Changing it requires an application restart or application-context recreation before the selected classifier changes.
- The two bean methods are mutually exclusive for the documented `true`, `false`, and absent states, preventing duplicate `ExecutionOutcomeClassifier` beans in normal configurations.
- The module does not validate arbitrary property values beyond Spring's conditional matching. Operators should use `true` or `false` explicitly when configuring the flag.
- Consumers should inject the classifier abstraction rather than instantiate `ExecutionOutcomeClassifier` directly. This preserves centralized feature selection and makes the compatibility default consistent across the service.

## Dependency and Boundary Summary

| Dependency or consumer | Relationship |
| --- | --- |
| Spring Boot auto-configuration conditions | Evaluates the feature flag and selects the bean method |
| Spring application context | Manages the selected classifier lifecycle and dependency injection |
| `ExecutionOutcomeClassifier` | Receives the selected behavior mode through its boolean constructor argument |
| RMM script execution handling | Consumes the classifier to interpret execution outcomes |
| Kafka Config | Sibling configuration area; it does not provide the execution classifier |

Execution Outcome Config is intentionally independent of Kafka serialization and stream topology setup. The parent [Kafka Config](kafka-config.md) documents those neighboring responsibilities, including Kafka header conversion and Kafka Streams runtime configuration.

## Design Rationale

The configuration separates compatibility policy from execution logic:

1. A single property provides a deployment-level switch.
2. Spring conditions translate the switch into one application-wide classifier bean.
3. RMM handling consumes the classifier without knowing how the mode was selected.
4. The missing-property default keeps existing deployments on legacy behavior until they explicitly opt in.

This arrangement limits feature-flag branching to application startup and avoids repeated property checks in script execution paths.
