# Execution Outcome Config

Execution Outcome Config selects the `ExecutionOutcomeClassifier` used by RMM execution handling. It is a Spring configuration component and does not execute scripts or process Kafka records.

Source: [ExecutionOutcomeConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/ExecutionOutcomeConfig.java)

## Bean Selection

The `openframe.rmm.execution.script-error-status.enabled` property selects one of two mutually exclusive beans:

| Property state | Bean | Classifier mode |
| --- | --- | --- |
| `true` | `scriptErrorOutcomeClassifier()` | `ExecutionOutcomeClassifier(true)` |
| `false` | `legacyOutcomeClassifier()` | `ExecutionOutcomeClassifier(false)` |
| absent | `legacyOutcomeClassifier()` | Legacy mode, because `matchIfMissing = true` |

The flag is evaluated while Spring creates the application context. Changing it requires an application restart or context recreation.

```mermaid
flowchart TD
    Properties["Application Properties"] --> Flag["Script Error Status Flag"]
    Flag --> Decision{{"Flag is true?"}}
    Decision -->|"Yes"| NewMode["Create New Classifier Mode"]
    Decision -->|"No or absent"| LegacyMode["Create Legacy Classifier Mode"]
    NewMode --> Rmm["RMM Execution Handling"]
    LegacyMode --> Rmm
```

## Boundary

Downstream RMM code should inject `ExecutionOutcomeClassifier` rather than duplicate the property name or instantiate the classifier directly. The default preserves legacy behavior for deployments that have not opted into script-error status classification.
