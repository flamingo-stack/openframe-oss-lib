# Api Service Processor

The Api Service Processor module provides the default lifecycle hooks used by the API service after selected domain operations complete. It is intentionally small and extension-oriented: the module supplies Spring beans that log successful processing events, while deployments can replace those beans with implementations that perform tenant-specific, product-specific, or integration-specific work.

The module is part of the `com.openframe.oss:openframe-api-service-core` Maven artifact, published at version `7.3.41`. Its implementation classes are in the `com.openframe.api.service.processor` package.

## Purpose and Scope

Api Service Processor separates post-operation behavior from the controllers, data fetchers, and domain services that initiate an operation. The supplied implementations are safe defaults for OSS deployments because they do not mutate state or call external systems. They record concise debug messages and leave the primary operation's result unchanged.

The module currently covers four event families:

- Agent registration secret generation and deactivation.
- Invitation creation and revocation.
- SSO configuration save, deletion, and enablement toggling.
- User deletion, retrieval, and update.

These hooks are extension points rather than an independent workflow engine. The interfaces they implement define the contract; the default classes provide fallback behavior when an application has not supplied another bean.

## Architectural Position

Api Service Processor sits inside the API service core between API-facing orchestration and optional side effects. Controllers, GraphQL data fetchers, or API services can invoke processor contracts after completing their primary work. Spring resolves either an application-specific implementation or the matching default implementation.

```mermaid
flowchart LR
    ApiEntry["API Controllers and Data Fetchers"] --> DomainFlow["API Service Operation"]
    DomainFlow --> ProcessorContract["Processor Contract"]
    ProcessorContract --> CustomBean["Application-Specific Processor"]
    ProcessorContract -.-> DefaultBean["Default Processor"]
    DefaultBean --> DebugLog["Debug Log Only"]
    CustomBean --> SideEffects["Optional Integration or Side Effects"]
    DomainFlow --> ApiResult["API Result"]
```

The dotted edge represents conditional fallback: the default bean is selected only when no replacement implementation is available for the corresponding processor interface.

## Component Responsibilities

### Default Agent Registration Secret Processor

`DefaultAgentRegistrationSecretProcessor` implements the agent registration secret lifecycle hooks:

- `postProcessSecretGenerated(AgentRegistrationSecret secret, String decryptedKey)` logs the generated secret identifier.
- `postProcessSecretDeactivated(AgentRegistrationSecret secret)` logs the deactivated secret identifier.

The decrypted key is accepted by the contract but is not logged or persisted by the default implementation. This is an important security property: debug logging exposes only the secret identifier, not secret material.

The bean is registered with Spring as a component and is guarded by `@ConditionalOnMissingBean`. An application can provide another `AgentRegistrationSecretProcessor` to add delivery, auditing, notification, or provisioning behavior.

### Default Invitation Processor

`DefaultInvitationProcessor` implements invitation lifecycle hooks:

- `postProcessInvitationCreated(Invitation invitation)` logs the invitation identifier and email address.
- `postProcessInvitationRevoked(Invitation invitation)` logs the invitation identifier and email address.

The default behavior is observational only. It does not send mail, change invitation state, or retry failed work. Email delivery belongs to an overriding implementation or a separate notification integration.

### Default SSO Config Processor

`DefaultSSOConfigProcessor` implements SSO configuration hooks:

- `postProcessConfigSaved(SSOConfig config)` logs the provider and enabled state.
- `postProcessConfigDeleted(SSOConfig config)` logs the provider.
- `postProcessConfigToggled(SSOConfig config)` logs the provider and resulting enabled state.

The processor receives the domain `SSOConfig` object and reports state at the time of the callback. It does not validate provider settings, publish configuration changes, or initiate identity-provider operations.

### Default User Processor

`DefaultUserProcessor` implements user lifecycle and read hooks:

- `postProcessUserDeleted(User user)` logs the deleted user's identifier.
- `postProcessUserGet(UserPageResponse response)` logs the number of users returned in a page.
- `postProcessUserGet(UserResponse response)` logs the retrieved user's identifier.
- `postProcessUserUpdated(User user)` logs the updated user's identifier.

The overloaded `postProcessUserGet` methods distinguish a paginated collection response from a single-user response. The default implementation uses the page item's size for collection telemetry and the response identifier for an individual lookup.

## Lifecycle Flow

The processor contracts are intended to run after the owning API operation has produced the relevant domain object or response. The default implementations do not alter the result, so the normal API response path remains independent from logging.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Entry as "API Entry Point"
    participant Operation as "Domain Operation"
    participant Hook as "Processor Contract"
    participant Default as "Default Processor"
    participant Log as "Debug Logger"

    Client->>Entry: Request
    Entry->>Operation: Execute primary operation
    Operation-->>Entry: Domain object or API response
    Entry->>Hook: Invoke post-processing hook
    Hook->>Default: Resolve fallback bean when no override exists
    Default->>Log: Record non-sensitive lifecycle details
    Default-->>Entry: Return from hook
    Entry-->>Client: API response
```

A custom processor may add side effects at the hook boundary. Such work should preserve the primary operation's error and consistency expectations established by the owning API service.

## Spring Bean Selection and Customization

Each default processor has the same registration pattern:

1. `@Component` makes the class eligible for component scanning.
2. `@ConditionalOnMissingBean` checks whether an implementation of the corresponding processor interface already exists.
3. The `ignored` attribute excludes the default class itself from the condition, preventing the fallback bean from disqualifying itself.
4. If no application-specific implementation exists, Spring creates the default processor.

Conceptually, bean selection works as follows:

```mermaid
flowchart TD
    Start["API Service Starts"] --> Scan["Scan Processor Components"]
    Scan --> Existing{{"Custom Processor Exists?"}}
    Existing -->|"Yes"| UseCustom["Register Custom Implementation"]
    Existing -->|"No"| UseDefault["Register Matching Default Processor"]
    UseCustom --> Ready["Processor Contract Available"]
    UseDefault --> Ready
```

To customize behavior, provide a Spring bean implementing the relevant contract in the consuming application. The replacement can publish an event, invoke a notification service, write an audit record, or integrate with an external system. The custom implementation should avoid logging credentials, decrypted keys, tokens, or other sensitive values.

## Data and Security Considerations

The default processors receive domain objects from the API service core and read only the fields needed for debug messages:

| Processor | Input data used by the default implementation | Sensitive data handling |
| --- | --- | --- |
| Agent registration secret | Secret identifier | The decrypted key parameter is never logged |
| Invitation | Invitation identifier and email | Email is logged only at debug level |
| SSO configuration | Provider and enabled state | No credentials or provider secrets are logged |
| User | User identifier or page item count | No user profile fields are logged |

Debug logging may still be considered operational data. Production logging policies should determine whether debug output is enabled and how logs are retained.

## Failure and Transaction Boundaries

The supplied implementations contain no external calls, persistence operations, retries, or checked failure paths. Their practical effect is limited to debug logging. Consequently:

- They do not provide delivery guarantees for notifications or integrations.
- They do not replace audit persistence.
- They do not change transaction boundaries.
- They do not compensate for a failed primary operation.
- They do not retry post-processing work.

An overriding processor that performs external work should explicitly define whether failures block the API operation, occur asynchronously, or are captured for later retry. That policy belongs to the consuming application because the default module does not prescribe it.

## Integration With the API Service Core

Api Service Processor is a focused subpackage of the API service core. It complements, rather than replaces, the surrounding API layers:

- API controllers expose HTTP-oriented operations for users, invitations, SSO configuration, agent keys, and devices.
- GraphQL data fetchers coordinate query and mutation behavior.
- Data loaders optimize related-entity retrieval.
- DTOs define transport-facing request and response shapes.
- API service implementations perform domain orchestration.
- Api Service Processor provides post-operation extension points for selected workflows.

The processor classes depend on domain documents and response DTOs supplied by the API service core and its data modules. They do not own those models, persistence repositories, or transport schemas.

## Operational Guidance

### Logging

The classes use Lombok's `@Slf4j` logger and emit messages at debug level. Enable debug logging only when lifecycle tracing is needed, and avoid increasing log verbosity as a substitute for durable audit records.

### Extension Testing

A custom implementation should be tested at the contract boundary. Recommended checks include:

- The replacement bean is selected instead of the matching default bean.
- Each lifecycle event is forwarded exactly once.
- Null and partially populated domain objects are handled according to the consuming service's contract.
- External failures follow the intended synchronous or asynchronous policy.
- Secret material and authentication credentials never appear in logs.

### Compatibility

The processor classes are public Spring components in the `openframe-api-service-core` artifact. Consumers should treat the processor interfaces and method signatures as integration points. Changes to those contracts can affect downstream services that provide replacement beans.

## Source Components

The four implementation classes are maintained in the OpenFrame OSS Library repository:

- [`DefaultAgentRegistrationSecretProcessor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultAgentRegistrationSecretProcessor.java)
- [`DefaultInvitationProcessor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultInvitationProcessor.java)
- [`DefaultSSOConfigProcessor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultSSOConfigProcessor.java)
- [`DefaultUserProcessor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/processor/DefaultUserProcessor.java)

These links point to the verified source paths for the components documented here.
