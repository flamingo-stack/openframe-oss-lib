# Api Dto

The Api Dto module contains the request, response, filter, pagination, and integration models used by the OpenFrame API service. It is implemented in the `openframe-api-service-core` Maven artifact and forms the typed boundary between API adapters, GraphQL resolvers, REST controllers, application services, and persistence-facing components.

The module is primarily a model layer. Most classes are Lombok-backed data carriers with builders, accessors, constructors, validation annotations, or generic connection semantics. They do not own transport orchestration or persistence behavior.

## Module Scope

The Api Dto module has two layers:

- **Common DTOs** in `com.openframe.api.dto`, covering API keys, agent registration secrets, client configuration, notification preferences, SSO configuration, and generic counted connections.
- **Domain DTO packages** below `com.openframe.api.dto`, covering assignment, audit, device, force actions, invitations, knowledge base operations, notifications, OAuth, OIDC, organizations, package search, RMM operating-system updates, time tracking, tools, software updates, and users.

The current module contains 9 common DTO components and 17 domain DTO child areas. The child documentation generated for this module is linked below.

## Architecture Overview

```mermaid
flowchart LR
    Client["API Client"] --> Controller["REST Controller or GraphQL Resolver"]
    Controller --> RequestDto["Request and Filter DTOs"]
    RequestDto --> Service["Application Service"]
    Service --> ResponseDto["Response DTOs"]
    ResponseDto --> Controller
    Service --> Connection["Generic Connection DTOs"]
    Connection --> Client

    subgraph api_dto["Api Dto Module"]
        RequestDto
        ResponseDto
        Connection
    end
```

DTOs are assembled by the API service layer and exposed through the `openframe-api-service-core` artifact. The published library is consumed by OpenFrame services, including the OpenFrame OSS Tenant application, which pins the related Maven libraries independently of this source snapshot.

## Common DTOs

### Agent Registration Secret Response

`AgentRegistrationSecretResponse` represents an agent registration secret returned by the API. It contains an identifier, the key value, creation time, and an `active` flag. The class uses a builder and read-only Lombok accessors. It is intended for response serialization rather than request validation.

[View AgentRegistrationSecretResponse source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/AgentRegistrationSecretResponse.java)

### Api Key Response

`ApiKeyResponse` exposes API-key metadata without a dedicated secret field. It includes identity and descriptive fields, enablement, creation and update audit data, last-use and expiry timestamps, and request outcome counters.

The response deliberately models operational statistics separately from key identity. Callers can therefore display lifecycle and usage information without expecting the secret to be returned in the same response.

[View ApiKeyResponse source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/ApiKeyResponse.java)

### Client Configuration Response

`ClientConfigurationResponse` carries the client version returned by configuration endpoints. It supports no-argument and all-argument construction in addition to a builder, which makes it usable by both serialization frameworks and service code.

[View ClientConfigurationResponse source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/ClientConfigurationResponse.java)

### Counted Generic Connection

`CountedGenericConnection<T>` extends the generic connection model with `filteredCount`. It preserves the standard `edges` and `pageInfo` fields inherited from `GenericConnection<T>` while adding the number of records remaining after filtering.

The type parameter is constrained to `GenericEdge`, keeping the connection compatible with cursor-based GraphQL-style results. In conceptual form:

```java
class CountedGenericConnection<T extends GenericEdge> extends GenericConnection<T> {
    private int filteredCount;
}
```

### Notification Type Setting Input

`NotificationTypeSettingInput` is an input model containing a notification setting group and an enablement flag. The group is represented by `NotificationSettingGroup`, whose known values include ticket, customer-reply, administrator-reply, Mingo-message, approval, and insight notification categories.

Because the group is an enum rather than a free-form string, API consumers receive a constrained set of notification preference targets.

[View NotificationTypeSettingInput source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/NotificationTypeSettingInput.java)

### SSO Configuration Request

`SSOConfigRequest` represents submitted identity-provider configuration. `clientId` and `clientSecret` are required with Jakarta Validation `@NotBlank` constraints. Optional fields control automatic user provisioning, Microsoft tenant selection, and the list of whitelisted email domains.

When `autoProvisionUsers` is enabled, the allowed-domain list can restrict which identities may be provisioned. The DTO only carries the input contract; enforcement belongs to the API service and SSO processing layers.

[View SSOConfigRequest source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/SSOConfigRequest.java)

### SSO Configuration Response

`SSOConfigResponse` returns persisted or effective SSO configuration, including provider identity, client credentials, provisioning behavior, Microsoft tenant ID, enablement, and allowed domains. It is builder-based and data-accessor based.

The presence of `clientSecret` in this response model means endpoint implementations must decide whether and how the value is masked before serialization. The DTO itself does not perform redaction.

[View SSOConfigResponse source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/SSOConfigResponse.java)

### SSO Configuration Status Response

`SSOConfigStatusResponse` is a compact status projection containing whether SSO is enabled, the provider, and the client ID. It is suitable for status or discovery flows that do not require the full configuration payload.

[View SSOConfigStatusResponse source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/SSOConfigStatusResponse.java)

### SSO Provider Info

`SSOProviderInfo` pairs a provider identifier with a display name. It separates a stable provider value used by clients and services from human-readable presentation text.

[View SSOProviderInfo source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/SSOProviderInfo.java)

## Generic Connection Contract

The common connection types support cursor-oriented collection responses:

```mermaid
flowchart TD
    Edge["Generic Edge"] --> Node["Domain Node"]
    Edge --> Cursor["Cursor"]
    Edge --> Connection["Generic Connection"]
    PageInfo["Page Info"] --> Connection
    Connection --> Counted["Counted Generic Connection"]
    Counted --> FilteredCount["Filtered Count"]
```

`GenericEdge` contains a node and cursor. `GenericConnection` groups edges with page information. `CountedGenericConnection` adds a filtered result count for interfaces that need both cursor pagination and post-filter totals.

## Domain DTO Areas

The following child files were generated from the module tree. Each page documents the components assigned to that DTO area.

| Domain area | Documentation |
|---|---|
| Assignment | [Api Dto Assignment](api_dto_assignment.md) |
| Audit | [Api Dto Audit](api_dto_audit.md) |
| Device | [Api Dto Device](api_dto_device.md) |
| Force requests | [Api Dto Force Request](api_dto_force_request.md) |
| Force responses | [Api Dto Force Response](api_dto_force_response.md) |
| Invitations | [Api Dto Invitation](api_dto_invitation.md) |
| Knowledge base | [Api Dto Knowledgebase](api_dto_knowledgebase.md) |
| Notifications | [Api Dto Notification](api_dto_notification.md) |
| OAuth | [Api Dto Oauth](api_dto_oauth.md) |
| OIDC | [Api Dto Oidc](api_dto_oidc.md) |
| Organizations | [Api Dto Organization](api_dto_organization.md) |
| Package search | [Api Dto Packagesearch](api_dto_packagesearch.md) |
| RMM operating-system updates | [Api Dto Rmm Osupdate](api_dto_rmm_osupdate.md) |
| Time tracking | [Api Dto Timetracking](api_dto_timetracking.md) |
| Tools | [Api Dto Tool](api_dto_tool.md) |
| Software updates | [Api Dto Update](api_dto_update.md) |
| Users | [Api Dto User](api_dto_user.md) |

## Request and Response Flow

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Endpoint as "API Endpoint"
    participant Validator as "Validation Layer"
    participant Service as "Application Service"
    participant Dto as "Response DTO"

    Client->>Endpoint: Submit request or query
    Endpoint->>Validator: Validate DTO fields
    Validator-->>Endpoint: Validated input
    Endpoint->>Service: Pass typed input
    Service-->>Endpoint: Domain result
    Endpoint->>Dto: Map result to response DTO
    Dto-->>Client: Serialize response
```

## Design Considerations

- **DTOs are boundary contracts.** Changes to field names, types, nullability, or enum values can affect REST clients, GraphQL schemas, and downstream applications.
- **Secrets require endpoint-level handling.** `ApiKeyResponse` documents a response without a secret, while `SSOConfigResponse` contains a client-secret field. Serialization and controller code must apply the appropriate exposure policy.
- **Validation is selective.** The SSO request explicitly requires client credentials; most other models rely on endpoint or service-level validation.
- **Lombok defines the Java surface.** Builders, generated accessors, and generated constructors are part of how callers instantiate and serialize these models.
- **Pagination is generic.** Connection DTOs should be reused for cursor-based collections rather than introducing one-off edge and page wrappers.

## Module Relationships

Api Dto is part of `openframe-api-service-core`, which is published as `com.openframe.oss:openframe-api-service-core` at version `7.3.41` in the repository ecosystem snapshot. It is consumed alongside other OpenFrame libraries by the OpenFrame OSS Tenant application.

The DTO layer is adjacent to, but distinct from, API configuration, controllers, data fetchers, data loaders, relay support, and service processors. Those areas construct, validate, resolve, or consume the models documented here; the DTOs themselves should remain focused on transport shape and boundary semantics.
