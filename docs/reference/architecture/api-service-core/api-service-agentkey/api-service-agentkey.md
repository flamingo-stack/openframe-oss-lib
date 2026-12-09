# Api Service Agentkey

The Api Service Agentkey module provides a uniform service boundary for reading and rotating credentials used by agents. It supports registration keys, which are used during agent enrollment, and log keys, which agents send to the logs gateway.

The module contains three components. `AgentKeyProvider` defines the Strategy contract, while `RegistrationAgentKeyProvider` and `LogAgentKeyProvider` adapt the corresponding key-management services to that contract.

## Module Position

Api Service Agentkey is a child module of `api-service-core` in the `openframe-api-service-core` Maven artifact. The artifact is published as `com.openframe.oss:openframe-api-service-core` at version `7.3.41` in the repository ecosystem metadata.

The module does not own key persistence or generation. It delegates those responsibilities to domain services and exposes the common `AgentKeyResponse` model to callers.

## Architecture Overview

A caller selects a provider by its `AgentKeyType`, then uses the same `current()` and `rotate()` operations for either credential family.

```mermaid
flowchart TD
    Caller["API Service Caller"] --> Provider["AgentKeyProvider"]
    Provider --> Registration["RegistrationAgentKeyProvider"]
    Provider --> Log["LogAgentKeyProvider"]
    Registration --> SecretService["AgentRegistrationSecretService"]
    Log --> LogService["AgentLogKeyService"]
    SecretService --> RegistrationResponse["AgentRegistrationSecretResponse"]
    RegistrationResponse --> CommonResponse["AgentKeyResponse"]
    LogService --> CommonResponse
    CommonResponse --> Caller
```

### Provider Selection

| Provider | Key type | Delegated service | Current operation | Rotation operation |
| --- | --- | --- | --- | --- |
| `RegistrationAgentKeyProvider` | `REGISTRATION` | `AgentRegistrationSecretService` | Reads the active registration secret | Generates a new registration secret |
| `LogAgentKeyProvider` | `LOG` | `AgentLogKeyService` | Reads the newest log key | Rotates the log key |

The `type()` method is the discriminator that allows higher-level code to route a request without duplicating key-specific branching.

## Key Lifecycle Flow

Both strategies return an `AgentKeyResponse`, but rotation semantics are delegated to their respective services.

```mermaid
sequenceDiagram
    participant Client as "API Caller"
    participant Provider as "AgentKeyProvider"
    participant Service as "Key Management Service"
    participant Audit as "Audit Interceptor"
    Client->>Provider: current()
    Provider->>Service: Read active or current key
    Service-->>Provider: Key data
    Provider-->>Client: AgentKeyResponse
    Client->>Provider: rotate()
    Provider->>Service: Rotate or generate key
    Service-->>Provider: New key data
    Provider-->>Client: AgentKeyResponse
    Provider->>Audit: Record rotation when configured
```

## Core Components

### AgentKeyProvider

`AgentKeyProvider` is the common interface for agent-key strategies. It defines:

- `type()`: identifies the supported `AgentKeyType`.
- `current()`: returns the key currently used for the provider's purpose.
- `rotate()`: creates or activates a new key and returns it.

The interface documents a compatibility rule: after rotation, the new key is the one newly connecting agents must present, while agents that are already registered continue to work. Storage, expiration, transport, and persistence remain responsibilities of the delegated service.

### RegistrationAgentKeyProvider

`RegistrationAgentKeyProvider` adapts `AgentRegistrationSecretService` to the common provider contract. It is a Spring `Component` with constructor injection supplied by Lombok's `RequiredArgsConstructor`.

#### Current Registration Key

`current()` calls `secretService.getActiveSecret()`. The returned `AgentRegistrationSecretResponse` is converted to `AgentKeyResponse` using:

- `secret.getKey()` as the credential value.
- `secret.getCreatedAt()` as the creation timestamp.

This keeps callers independent of the registration-specific DTO.

#### Registration Key Rotation

`rotate()` calls `secretService.generateNewSecret()` and applies the same conversion. Rotation deliberately goes through `AgentRegistrationSecretService`, which the source documentation identifies as the path that deactivates the old key and allows processor hooks to run. Callers should therefore use the provider rather than creating or deactivating registration secrets directly.

```mermaid
flowchart LR
    Provider["RegistrationAgentKeyProvider"] --> Service["AgentRegistrationSecretService"]
    Service --> Secret["AgentRegistrationSecretResponse"]
    Secret --> Convert["toResponse conversion"]
    Convert --> Response["AgentKeyResponse"]
```

### LogAgentKeyProvider

`LogAgentKeyProvider` adapts `AgentLogKeyService` to the common provider contract. It is a Spring `Component` with constructor injection.

#### Current Log Key

`current()` delegates directly to `logKeyService.current()`. The newest key is treated as the current key returned to the caller.

#### Log Key Rotation

`rotate()` delegates directly to `logKeyService.rotate()`. The source documentation states that rotation adds a key and causes the logs gateway to stop accepting the previous key. The returned response contains the new key that agents must use for subsequent log delivery.

#### Audit Events

The provider applies audit annotations to both operations:

- `current()` records `AGENT_LOG_KEY_VIEW`.
- `rotate()` records `AGENT_LOG_KEY_ROTATE` and disables comparison with `compare = false`.

This makes log-key access and rotation observable without adding audit code to the provider methods themselves. No audit annotations are present on the registration provider in the supplied components; its delegated service and processor path remain responsible for registration-secret lifecycle hooks.

## Operational Semantics

### Reading a Key

A `current()` call is a read-only delegation. The provider does not transform log-key responses and only transforms registration-secret responses into the shared response type.

### Rotating a Key

A `rotate()` call is not a local mutation. It delegates to the domain service so that key activation, old-key handling, and lifecycle hooks occur in one place. The caller should use the returned response as the credential for new agent activity.

### Compatibility During Rotation

The interface contract distinguishes newly presented credentials from already registered agents. Registration-secret rotation deactivates the previous registration secret. Log-key rotation causes the gateway to stop accepting the previous log key. The exact persistence and validation behavior is outside the three supplied provider classes.

## Dependency Boundaries

The module depends on these contracts shown in the supplied source:

| Dependency | Use |
| --- | --- |
| `AgentKeyResponse` | Common response returned by both providers |
| `AgentKeyType` | Provider discriminator returned by `type()` |
| `AgentLogKeyService` | Reads and rotates log keys |
| `AgentRegistrationSecretService` | Reads active registration secrets and generates new secrets |
| `AgentRegistrationSecretResponse` | Registration-specific response converted to `AgentKeyResponse` |
| Audit annotations and actions | Records log-key view and rotation events |
| Spring and Lombok | Component registration and constructor injection |

This boundary is useful for testing: provider tests can verify delegation, response conversion, type discrimination, and audit metadata without reproducing the underlying key stores.

## Extension Guidance

To add another agent-key purpose:

1. Add a value to `AgentKeyType`.
2. Implement `AgentKeyProvider` in the `com.openframe.api.service.agentkey` package.
3. Delegate reads and rotation to the domain service that owns that key lifecycle.
4. Return `AgentKeyResponse`, converting any purpose-specific DTO at the provider boundary.
5. Add audit coverage when the key can be viewed or rotated.
6. Ensure provider selection handles the new type without changing existing provider semantics.

The implementation should remain an adapter. Key generation, storage, revocation, and validation should stay in the delegated service rather than being duplicated in the API service layer.

## Testing Considerations

Recommended behavior coverage includes:

- Each provider returns the correct `AgentKeyType`.
- `RegistrationAgentKeyProvider.current()` calls `getActiveSecret()` and maps key and creation time.
- `RegistrationAgentKeyProvider.rotate()` calls `generateNewSecret()` and maps the generated response.
- `LogAgentKeyProvider.current()` delegates to `current()` on `AgentLogKeyService`.
- `LogAgentKeyProvider.rotate()` delegates to `rotate()` on `AgentLogKeyService`.
- Delegated service failures are propagated according to the surrounding service-layer error policy.
- Log-key methods retain their expected audit actions and rotation comparison setting.

## Summary

Api Service Agentkey is a narrow but important orchestration boundary. It standardizes access to registration and log credentials, preserves the lifecycle rules owned by their domain services, converts registration-specific data into a shared response, and adds audit metadata for sensitive log-key operations. Its strategy-based design allows additional key types to be introduced without changing callers that depend on the `AgentKeyProvider` contract.
