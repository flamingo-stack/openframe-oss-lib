# Api Service Processor

The Api Service Processor module provides the default post-processing hooks used by the OpenFrame API service after selected user, invitation, agent-registration-secret, and single-sign-on configuration operations. Its implementations are deliberately lightweight: they satisfy extension interfaces, emit structured debug-level diagnostics, and allow downstream applications to replace the defaults with domain-specific behavior.

The module is part of the `openframe-api-service-core` Maven artifact, published as `com.openframe.oss:openframe-api-service-core` version `7.3.41` in the current repository snapshot.

## Purpose and Scope

Api Service Processor establishes safe default behavior for lifecycle events that may need side effects in a deployment-specific application. The four default processors cover:

- Agent registration secret generation and deactivation.
- Invitation creation and revocation.
- SSO configuration save, delete, and enablement toggles.
- User deletion, retrieval, and update events.

The defaults do not persist data, send notifications, call external services, or mutate the supplied domain objects. They only record debug messages. This makes the API service usable in OSS deployments while preserving stable extension points for applications that need additional processing.

## Architecture Overview

Each default class is a Spring component implementing a processor contract from the same API service package. Spring Boot's `@ConditionalOnMissingBean` ensures that a custom implementation takes precedence when an application supplies one for the corresponding contract.

```mermaid
flowchart TD
    ApiOperation["API Service Operation"] --> ProcessorContract["Processor Contract"]
    ProcessorContract --> AgentProcessor["Default Agent Registration Secret Processor"]
    ProcessorContract --> InvitationProcessor["Default Invitation Processor"]
    ProcessorContract --> SsoProcessor["Default SSO Config Processor"]
    ProcessorContract --> UserProcessor["Default User Processor"]
    AgentProcessor --> DebugLog["Debug-Level Diagnostic Log"]
    InvitationProcessor --> DebugLog
    SsoProcessor --> DebugLog
    UserProcessor --> DebugLog
    CustomBean["Application-Supplied Processor"] -.->|"Replaces default when present"| ProcessorContract
```

The processor classes are fallback adapters rather than orchestration services. The API controllers and application services remain responsible for the primary operation. Once an operation reaches a post-processing point, the applicable processor receives the resulting domain object or response and performs the default diagnostic action.

## Component Responsibilities

### Default Agent Registration Secret Processor

Source: [DefaultAgentRegistrationSecretProcessor.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultAgentRegistrationSecretProcessor.java)

`DefaultAgentRegistrationSecretProcessor` implements the default behavior for agent registration secret lifecycle events:

- `postProcessSecretGenerated(AgentRegistrationSecret secret, String decryptedKey)` logs the generated secret identifier.
- `postProcessSecretDeactivated(AgentRegistrationSecret secret)` logs the deactivated secret identifier.

The decrypted key is accepted by the contract but is not logged or otherwise processed by the default implementation. This is an important security property because secret material does not appear in the diagnostic message.

The bean is conditional on the absence of another `AgentRegistrationSecretProcessor`, so a deployment can add delivery, auditing, provisioning, or notification behavior without changing this library.

### Default Invitation Processor

Source: [DefaultInvitationProcessor.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultInvitationProcessor.java)

`DefaultInvitationProcessor` handles invitation lifecycle callbacks:

- `postProcessInvitationCreated(Invitation invitation)` logs the invitation identifier and recipient email.
- `postProcessInvitationRevoked(Invitation invitation)` logs the invitation identifier and recipient email.

The default processor does not send the invitation, change its status, or invoke an email provider. Those responsibilities can be added by registering an application-specific `InvitationProcessor` bean.

### Default SSO Config Processor

Source: [DefaultSSOConfigProcessor.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultSSOConfigProcessor.java)

`DefaultSSOConfigProcessor` provides callbacks for SSO configuration changes:

- `postProcessConfigSaved(SSOConfig config)` logs the provider and enabled state.
- `postProcessConfigDeleted(SSOConfig config)` logs the provider.
- `postProcessConfigToggled(SSOConfig config)` logs the provider and resulting enabled state.

The default behavior does not contact an identity provider, validate domains, or alter authentication configuration. It provides an observable no-op implementation for API service deployments that do not require extra SSO side effects.

### Default User Processor

Source: [DefaultUserProcessor.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultUserProcessor.java)

`DefaultUserProcessor` covers user mutation and retrieval callbacks:

- `postProcessUserDeleted(User user)` logs the deleted user identifier.
- `postProcessUserGet(UserPageResponse response)` logs the number of users in the returned page.
- `postProcessUserGet(UserResponse response)` logs the identifier of the returned user.
- `postProcessUserUpdated(User user)` logs the updated user identifier.

The overloaded retrieval callbacks distinguish collection responses from single-user responses. Neither method changes pagination, user data, or response contents.

## Event Flow

The general lifecycle is consistent across all four processors: an API operation completes, the service invokes a contract callback, and the default implementation records a diagnostic message. A custom bean can replace the final step with deployment-specific side effects.

```mermaid
sequenceDiagram
    participant Caller as "API Caller"
    participant Service as "API Service Operation"
    participant Contract as "Processor Contract"
    participant Default as "Default Processor"
    participant Log as "Debug Logger"

    Caller->>Service: Submit operation
    Service->>Service: Complete primary persistence or lookup
    Service->>Contract: Invoke post-processing callback
    Contract->>Default: Dispatch to fallback bean
    Default->>Log: Record identifier, state, or count
    Log-->>Service: Diagnostic event accepted
    Service-->>Caller: Return operation result
```

## Spring Bean Selection

All four classes use the same registration pattern:

1. `@Component` makes the default class eligible for component scanning.
2. `@ConditionalOnMissingBean` activates it only when the corresponding processor interface has no other implementation.
3. The `ignored` attribute excludes the default class itself from the condition, preventing the bean from disqualifying its own registration.
4. An application-provided implementation therefore becomes the active processor without requiring changes to the library source.

```mermaid
flowchart TD
    Scan["Spring Component Scan"] --> HasCustom{{"Custom Processor Bean Present?"}}
    HasCustom -->|"Yes"| Custom["Use Application Processor"]
    HasCustom -->|"No"| Default["Register Default Processor"]
    Custom --> Callback["Invoke Post-Processing Callback"]
    Default --> Callback
    Callback --> Outcome["Complete Callback Handling"]
```

## Extension Model

The module is designed for replacement, not subclass-based customization. A consuming application should implement the relevant processor interface and register it as a Spring bean. The custom implementation can then add behavior such as:

- Publishing an audit event.
- Sending an invitation or account notification.
- Synchronizing user or SSO state with an external system.
- Provisioning or revoking agent credentials.
- Emitting metrics or integration events.

Custom implementations should preserve the callback contract and avoid logging sensitive values. In particular, the agent registration secret callback receives a decrypted key, but the default implementation intentionally ignores it in its log output.

## Logging Behavior

The implementations use Lombok's `@Slf4j` logger and emit messages at debug level. The logged fields are intentionally minimal:

| Processor | Callback information logged |
| --- | --- |
| Agent registration secret | Secret identifier and lifecycle event |
| Invitation | Invitation identifier, email, and lifecycle event |
| SSO configuration | Provider, enabled state where applicable, and lifecycle event |
| User | User identifier or returned-page item count |

Because the messages are debug-level diagnostics, normal production logging configurations may omit them. Enabling debug logging for the processor package can help diagnose callback invocation without changing application behavior.

## Data and Side-Effect Boundaries

Api Service Processor does not define repositories, controllers, transport endpoints, or persistence models. It consumes objects produced by the API service and observes their lifecycle transitions through processor interfaces.

```mermaid
flowchart LR
    Domain["API Domain Objects"] --> Callback["Processor Callback"]
    Callback --> DefaultBehavior["Default Diagnostic Behavior"]
    Callback -.-> CustomBehavior["Optional Custom Side Effects"]
    DefaultBehavior --> NoMutation["No Persistence or Object Mutation"]
    CustomBehavior --> AppPolicy["Application-Owned Policy"]
```

This boundary keeps the library defaults predictable. The callback objects are read for identifiers, status, provider names, email addresses, or collection counts, while the default implementations do not modify them.

## Operational Considerations

### Observability

Use debug logging for troubleshooting callback execution. The default messages identify the relevant lifecycle event without exposing the decrypted agent key.

### Replacement Safety

When introducing a custom processor, verify that exactly one intended implementation is available to Spring. The conditional defaults are designed to disappear when a replacement bean exists.

### Failure Policy

The default implementations contain no external calls or checked failure paths. A custom implementation that performs network, messaging, or persistence work should define an explicit failure policy so that post-processing failures do not unintentionally change the result of the primary API operation.

### Sensitive Data

Do not log decrypted agent keys or other credentials from custom implementations. Follow the default implementation's identifier-only logging approach unless a stricter security policy applies.

## Summary

Api Service Processor supplies four conditional Spring fallback beans for API lifecycle callbacks. Its implementation is intentionally narrow: it provides no-op post-processing with useful debug diagnostics, keeps secret material out of logs, and gives OSS and downstream deployments a stable replacement point for application-specific behavior.
