# Api Dto Core

## Overview

The Api Dto Core module contains the small, shared Java data-transfer objects used by the OpenFrame API service for REST responses, GraphQL inputs, configuration workflows, and cross-cutting connection pagination. The classes are intentionally lightweight: they primarily define serialized data contracts, validation constraints, builder support, and state carried between controllers, data fetchers, services, and clients.

The module is part of the `com.openframe.oss:openframe-api-service-core` Maven artifact. It does not own persistence or business orchestration. Instead, it translates API-facing data into stable request and response shapes while reusing domain enums and shared GraphQL connection types from the surrounding API and data modules.

## Architectural Role

Api Dto Core sits at the boundary between API transports and application services. Controllers and GraphQL data fetchers populate these objects for clients, while service processors and configuration services consume request objects after validation. Domain-specific DTOs live in sibling API DTO modules; this module holds the broadly reused or top-level contracts.

```mermaid
flowchart LR
    Client["API Client"] --> Transport["REST Controllers and GraphQL Data Fetchers"]
    Transport --> Dto["Api Dto Core"]
    Dto --> Services["API Services and Processors"]
    Services --> Domain["Domain Models and Data Repositories"]
    Domain --> Services
    Services --> Dto
    Dto --> Transport
    Transport --> Client
```

### Contract Categories

| Category | Components | Purpose |
| --- | --- | --- |
| Agent and client responses | `AgentRegistrationSecretResponse`, `ClientConfigurationResponse` | Return registration-secret metadata and client version configuration. |
| API-key responses | `ApiKeyResponse` | Expose key metadata, usage counters, ownership context, and disabled state without exposing the secret. |
| Pagination | `CountedGenericConnection` | Extend the shared generic connection with a filtered result count. |
| Notification inputs | `NotificationTypeSettingInput` | Enable or disable a notification setting group. |
| SSO configuration | `SSOConfigRequest`, `SSOConfigStatusResponse`, `SSOProviderInfo` | Configure, summarize, and enumerate SSO providers. |
| SSO domain verification | `SSODomainVerifyRequest`, `SSODomainVerificationResponse` | Start domain verification and report DNS TXT-record requirements. |

## Data Flow

```mermaid
flowchart TD
    Request["Incoming API Request"] --> Validation["Jakarta Validation and Transport Binding"]
    Validation --> InputDto["Request DTO"]
    InputDto --> Service["Application Service"]
    Service --> DomainState["Domain or External State"]
    DomainState --> Service
    Service --> ResponseDto["Response DTO"]
    ResponseDto --> Serializer["JSON or GraphQL Serialization"]
    Serializer --> Consumer["API Consumer"]
```

Request DTOs use JavaBean accessors and, where appropriate, Lombok builders. Response DTOs expose values selected for clients rather than persistence documents. This separation is especially important for credentials: `ApiKeyResponse` describes an API key but intentionally contains no secret value.

## Component Reference

### AgentRegistrationSecretResponse

`AgentRegistrationSecretResponse` is an immutable-shaped response contract backed by Lombok `@Builder` and `@Getter`. It returns:

- `id`: the registration-secret identifier.
- `key`: the registration key value returned by the registration workflow.
- `createdAt`: creation time as an `Instant`.
- `active`: whether the secret is currently active.

The class is suited to one-way response construction. It does not define validation or mutation methods in its source contract.

### ApiKeyResponse

`ApiKeyResponse` represents API-key metadata without returning the key secret. Lombok `@Data` and `@Builder` provide accessors, value methods, and builder-based construction.

Its fields cover five concerns:

1. **Identity and description**: `id`, `name`, and `description`.
2. **Lifecycle**: `enabled`, `createdAt`, `updatedAt`, `expiresAt`, and `lastUsed`.
3. **Audit ownership**: `createdBy` and `updatedBy`, both user identifiers.
4. **Usage telemetry**: `totalRequests`, `successfulRequests`, and `failedRequests`.
5. **Effective authorization**: `roleId`, `customers`, and `disabledReason`.

`roleId` and `customers` may be null when the key inherits those values from its owner. `disabledReason` explains automatic invalidation, such as reduced owner access, owner removal, or expiration. That state is distinct from a manual disablement and is not expected to be reversible for the existing key.

The `disabledReason` field uses `ApiKeyDisabledReason` from the data-document model. The `customers` field uses the API-key customer contract from the surrounding API model. Consumers should therefore treat these fields as domain-linked values rather than arbitrary strings.

### ClientConfigurationResponse

`ClientConfigurationResponse` returns the client `version` used by an OpenFrame client-configuration endpoint. It supports no-argument and all-argument construction in addition to a builder, which makes it suitable for both framework binding and service-side response creation.

### CountedGenericConnection

`CountedGenericConnection<T extends GenericEdge>` extends the shared `GenericConnection<T>` abstraction and adds `filteredCount`.

The generic constraint ensures that each connection edge conforms to the API's generic edge contract. The inherited connection carries the normal page-oriented edge and page-info data; `filteredCount` communicates the number of records remaining after filters, which can differ from the number represented by the current page.

The class uses `@SuperBuilder`, allowing builder construction across the inheritance hierarchy, as well as no-argument and all-argument constructors. It is imported by multiple paging-oriented data fetcher tests, reflecting its role as a reusable GraphQL connection response shape.

### NotificationTypeSettingInput

`NotificationTypeSettingInput` is a mutable request/input object with:

- `group`: a `NotificationSettingGroup` domain enum identifying the notification category.
- `enabled`: the requested enabled state.

The class uses a no-argument constructor and an all-argument constructor for GraphQL or JSON binding. The enum preserves a controlled set of supported notification groups instead of accepting an unconstrained text value.

### SSOConfigRequest

`SSOConfigRequest` carries identity-provider configuration submitted by an administrator. It uses `@NotBlank` on both required credentials:

- `clientId`: required provider client identifier.
- `clientSecret`: required provider client secret.

Optional fields control provisioning behavior:

- `autoProvisionUsers`: whether authenticated users can be created automatically.
- `msTenantId`: provider-specific Microsoft tenant identifier.
- `allowedDomains`: email domains permitted for automatic provisioning.

Validation rejects blank client credentials with explicit messages. The domain allowlist is especially important when automatic provisioning is enabled because it constrains which authenticated identities may become users.

```mermaid
flowchart TD
    Admin["Administrator"] --> Configure["Submit SSO Configuration"]
    Configure --> Credentials{{"Credentials valid?"}}
    Credentials -->|"No"| Error["Validation error"]
    Credentials -->|"Yes"| Provisioning{{"Auto-provision enabled?"}}
    Provisioning -->|"No"| Existing["Allow existing users"]
    Provisioning -->|"Yes"| DomainCheck["Check allowed email domains"]
    DomainCheck --> SsoService["SSO Configuration Service"]
    Existing --> SsoService
    SsoService --> Stored["Persist provider configuration"]
```

### SSOConfigStatusResponse

`SSOConfigStatusResponse` summarizes the currently configured provider without returning its secret. It contains:

- `enabled`: whether SSO is active.
- `provider`: provider identifier.
- `clientId`: public client identifier.

The response is intended for status views and administrative clients. It deliberately omits `clientSecret` and provisioning details.

### SSODomainVerificationResponse

`SSODomainVerificationResponse` reports the verification state of one allowed domain. It includes:

- `domain`: the domain being checked.
- `status`: an `SSODomainVerificationStatus` value.
- `txtRecordName`: DNS TXT record name required while verification is pending.
- `txtRecordValue`: DNS TXT record value required while verification is pending.

Both TXT fields become null after successful verification. This makes the response useful for an administrator-facing workflow: display the DNS instructions while pending, then show only the resulting status after the record is detected.

### SSODomainVerifyRequest

`SSODomainVerifyRequest` starts or retries verification for one domain. Its `domain` field is required and annotated with `@NotBlank`, producing the message `Domain cannot be empty` for invalid input. It supports builder, no-argument, and all-argument construction.

### SSOProviderInfo

`SSOProviderInfo` is a compact provider catalog item with:

- `provider`: the provider's stable identifier.
- `displayName`: the user-facing provider name.

It is appropriate for discovery or provider-selection responses and does not contain provider credentials.

## Serialization and Validation Conventions

- Java `Instant` values represent timestamps for registration secrets and API-key lifecycle events. The enclosing API serialization configuration determines their wire representation.
- Lombok annotations generate the accessors and constructors used by API binding and service code; the DTO sources remain intentionally declarative.
- `@NotBlank` is used for required textual request values where an empty or whitespace-only value is invalid.
- Nullable fields communicate optional configuration, inherited authorization, or state-dependent response data. In particular, null does not necessarily mean an error for `roleId`, `customers`, or verified-domain TXT fields.
- Domain enums such as `ApiKeyDisabledReason`, `NotificationSettingGroup`, and `SSODomainVerificationStatus` preserve a finite vocabulary at the API boundary.

## Relationship to Neighboring API Modules

Api Dto Core is the top-level DTO group inside `openframe-api-service-core`. More specialized request and filter contracts are organized in sibling groups such as access, device, invitation, knowledge base, OAuth, organization, time tracking, and user DTOs. Controllers and data fetchers are separate sibling groups that use these DTO contracts to expose HTTP and GraphQL behavior.

The module should remain focused on transport contracts. Persistence mappings belong to data modules, authorization decisions belong to API security and service layers, and endpoint orchestration belongs to controllers or processors. When a new DTO is specific to one domain, placing it in that domain's DTO group avoids expanding the shared surface unnecessarily.

## Maintenance Considerations

1. Treat field names and nullability as public API contract. Changes can affect REST clients, GraphQL schemas, generated client models, and downstream OpenFrame services.
2. Never add secrets to response DTOs. `ApiKeyResponse` demonstrates the intended separation between credential metadata and credential material.
3. Preserve validation messages when clients or tests depend on them, or document any intentional change as an API contract change.
4. Keep domain enum fields aligned with the corresponding data-document model so serialization remains predictable.
5. For pagination changes, consider both inherited `GenericConnection` semantics and the meaning of `filteredCount`; the latter describes the filtered population, not merely the current page size.

## Published Artifact

The module is delivered within Maven artifact `com.openframe.oss:openframe-api-service-core`, version `7.3.41` in the indexed repository state. The artifact is consumed by OpenFrame OSS Tenant, so changes to these DTOs should be reviewed as cross-repository API contract changes.
