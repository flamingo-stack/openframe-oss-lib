# Api Service Agentkey

## Purpose

The Api Service Agentkey module provides a uniform service boundary for reading and rotating the credentials used by OpenFrame agents. It supports two key families:

- **Registration keys**, used when an agent first registers.
- **Log keys**, used by agents when sending logs to the logs gateway.

The module is part of the `com.openframe.oss:openframe-api-service-core` artifact, published at version `7.3.41`. It does not store keys directly. Instead, each provider delegates to the service responsible for its key lifecycle and converts the result into the common `AgentKeyResponse` type.

## Scope and Responsibilities

The Api Service Agentkey module has three core components:

| Component | Responsibility |
| --- | --- |
| `AgentKeyProvider` | Defines the common contract for identifying, reading, and rotating one key family. |
| `LogAgentKeyProvider` | Adapts `AgentLogKeyService` for the log-agent key and records audit events for viewing and rotation. |
| `RegistrationAgentKeyProvider` | Adapts `AgentRegistrationSecretService` for the registration key and maps registration-secret responses into `AgentKeyResponse`. |

The module intentionally keeps key-specific behavior behind provider implementations. Callers can select a provider by its `AgentKeyType` without depending on the storage or rotation details of either key family.

## Architecture Overview

```mermaid
flowchart LR
    Caller["API Service Caller"] --> Provider["AgentKeyProvider"]
    Provider --> Type["AgentKeyType"]
    Provider --> LogProvider["LogAgentKeyProvider"]
    Provider --> RegistrationProvider["RegistrationAgentKeyProvider"]
    LogProvider --> LogService["AgentLogKeyService"]
    RegistrationProvider --> SecretService["AgentRegistrationSecretService"]
    LogService --> LogResponse["AgentKeyResponse"]
    SecretService --> SecretResponse["AgentRegistrationSecretResponse"]
    SecretResponse --> Mapping["Response Mapping"]
    Mapping --> RegistrationResponse["AgentKeyResponse"]
    LogProvider --> Audit["Audit Events"]
```

`AgentKeyProvider` is the module's abstraction point. `LogAgentKeyProvider` and `RegistrationAgentKeyProvider` are Spring-managed components that implement the abstraction and delegate lifecycle operations to their respective services.

## Provider Contract

The `AgentKeyProvider` interface defines three operations:

- `type()` identifies the key family handled by the provider.
- `current()` returns the currently active key and its creation metadata.
- `rotate()` creates or activates the next key and returns it.

The interface documentation establishes an important lifecycle expectation: after rotation, the new key is the key agents must present, while already registered agents continue to work. The concrete key service determines how that compatibility is implemented.

## Log Agent Key Provider

`LogAgentKeyProvider` handles `AgentKeyType.LOG` and delegates to `AgentLogKeyService` from the `openframe-agent-key` library.

### Current Key

`current()` calls `AgentLogKeyService.current()`. The result is already an `AgentKeyResponse`, so the provider passes it through unchanged. The operation is annotated with the `AGENT_LOG_KEY_VIEW` audit action.

### Rotation

`rotate()` calls `AgentLogKeyService.rotate()` and returns the resulting `AgentKeyResponse`. The operation is annotated with `AGENT_LOG_KEY_ROTATE`. The audit annotation sets `compare = false`, which is appropriate for a rotation operation where the returned secret should not be compared or exposed through ordinary audit-diff behavior.

The provider's class documentation states that the newest log key is current. Rotation therefore adds a new key and causes the logs gateway to stop accepting the previous key.

## Registration Agent Key Provider

`RegistrationAgentKeyProvider` handles `AgentKeyType.REGISTRATION` and delegates to `AgentRegistrationSecretService` in the Api Service Core module.

### Current Key

`current()` obtains the active registration secret with `secretService.getActiveSecret()`. The returned `AgentRegistrationSecretResponse` is converted to an `AgentKeyResponse` by copying:

- `secret.getKey()` into the response key.
- `secret.getCreatedAt()` into the response creation timestamp.

### Rotation

`rotate()` calls `secretService.generateNewSecret()` and applies the same response mapping. Delegating rotation to `AgentRegistrationSecretService` is significant because it deactivates the old key and preserves the processor hooks associated with registration-secret generation.

## Key Lifecycle Flow

```mermaid
flowchart TD
    Start["Key Operation"] --> Select["Select Provider by Key Type"]
    Select --> IsLog{{"Log Key?"}}
    IsLog -->|"Yes"| LogProvider["LogAgentKeyProvider"]
    IsLog -->|"No"| RegistrationProvider["RegistrationAgentKeyProvider"]
    LogProvider --> LogOperation{{"Read or Rotate"}}
    LogOperation -->|"Read"| LogCurrent["AgentLogKeyService.current()"]
    LogOperation -->|"Rotate"| LogRotate["AgentLogKeyService.rotate()"]
    RegistrationProvider --> RegistrationOperation{{"Read or Rotate"}}
    RegistrationOperation -->|"Read"| RegistrationCurrent["getActiveSecret()"]
    RegistrationOperation -->|"Rotate"| RegistrationRotate["generateNewSecret()"]
    RegistrationCurrent --> Map["Map Secret to AgentKeyResponse"]
    RegistrationRotate --> Map
    LogCurrent --> Return["Return AgentKeyResponse"]
    LogRotate --> Return
    Map --> Return
```

## Dependency Boundaries

The module has a small dependency surface:

| Dependency | Used By | Role |
| --- | --- | --- |
| `AgentKeyResponse` | Both providers | Common response containing the key and creation metadata. |
| `AgentLogKeyService` | `LogAgentKeyProvider` | Owns current-key lookup and log-key rotation. |
| `AgentRegistrationSecretService` | `RegistrationAgentKeyProvider` | Owns active-secret lookup, new-secret generation, deactivation, and related processor hooks. |
| `AgentRegistrationSecretResponse` | `RegistrationAgentKeyProvider` | Source DTO for registration-key response mapping. |
| `@Audited` and `AuditAction` | `LogAgentKeyProvider` | Records log-key viewing and rotation actions. |
| Spring `@Component` and Lombok `@RequiredArgsConstructor` | Both concrete providers | Registers providers with Spring and generates constructor injection. |

The providers do not access repositories, persistence objects, or transport layers directly. This keeps persistence and key policy in the dedicated services and makes the provider layer suitable for use by higher-level API orchestration.

## Security and Operational Considerations

- Treat every returned `AgentKeyResponse` as sensitive because it contains an agent credential.
- Registration-key rotation must continue to use `AgentRegistrationSecretService`; bypassing it could skip old-key deactivation or processor hooks.
- Log-key reads and rotations are explicitly audited. Any new key family should define equivalent audit behavior where key access is security-sensitive.
- Rotation changes the credential accepted by downstream agent or gateway authentication. Operators should coordinate rotation with agent rollout and recovery procedures.
- The provider interface does not define persistence, expiration, or revocation semantics. Those behaviors belong to the delegated key services.

## Extension Guidance

To add another agent-key family:

1. Add the key value to `AgentKeyType`.
2. Implement `AgentKeyProvider` in the `com.openframe.api.service.agentkey` package.
3. Inject the service that owns the new key's lifecycle rather than accessing storage directly.
4. Return `AgentKeyResponse` consistently, mapping any service-specific response DTO as needed.
5. Register the implementation as a Spring component if it is selected through dependency injection.
6. Add audit actions for viewing and rotating the key when the key is security-sensitive.
7. Verify that the provider-selection logic recognizes the new `AgentKeyType`.

## Source Files

- [`AgentKeyProvider.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/agentkey/AgentKeyProvider.java)
- [`LogAgentKeyProvider.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/agentkey/LogAgentKeyProvider.java)
- [`RegistrationAgentKeyProvider.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/agentkey/RegistrationAgentKeyProvider.java)

## Summary

The Api Service Agentkey module is a thin, explicit adapter layer for agent credential management. Its interface standardizes key lookup and rotation, while the concrete providers preserve the distinct semantics of log-key and registration-key lifecycles. Delegation keeps key storage, deactivation, processor hooks, and audit behavior in the services that own those responsibilities.