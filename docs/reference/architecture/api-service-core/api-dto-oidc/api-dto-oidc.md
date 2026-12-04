# Api Dto Oidc

The Api Dto Oidc module defines the Java data-transfer objects used by the API service when exposing OpenID Connect metadata, returning authenticated user claims, and accepting the internal user data needed to construct a user-information response.

The module is intentionally limited to transport models. It does not perform token validation, discover an identity provider, issue tokens, or persist identity data. Those responsibilities belong to the surrounding API, security, and identity-provider integrations.

## Module Scope

Api Dto Oidc contains three DTOs in the `com.openframe.api.dto.oidc` package:

| DTO | Direction | Purpose |
| --- | --- | --- |
| `OpenIDConfiguration` | API response | Describes the OpenID Connect provider metadata and supported protocol capabilities. |
| `UserInfo` | API response | Represents standard user claims and an optional OIDC-compatible error response. |
| `UserInfoRequest` | Internal request model | Carries user identity attributes used while preparing user-information data. |

All three classes use Lombok `@Data` and `@Builder`. This supplies accessors, mutators, value-oriented utility methods, and fluent builder construction without hand-written boilerplate.

## Architecture Overview

Api Dto Oidc sits at the boundary between API/security services and JSON clients. The response DTOs preserve OIDC wire-format names through Jackson annotations, while `UserInfoRequest` uses Java-oriented property names for application-side input.

```mermaid
flowchart LR
    Client["OIDC Client"] --> Api["API Service"]
    Api --> Config["OpenIDConfiguration"]
    Api --> Request["UserInfoRequest"]
    Request --> Identity["Identity Resolution"]
    Identity --> Info["UserInfo"]
    Config --> Client
    Info --> Client
```

The module therefore supports two related flows:

1. **Provider metadata discovery**: the API serializes `OpenIDConfiguration` into an OIDC discovery document.
2. **User information retrieval**: application logic receives or assembles a `UserInfoRequest`, resolves the corresponding identity, and serializes `UserInfo` as the result.

The component source files are available in the repository:

- [`OpenIDConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/OpenIDConfiguration.java)
- [`UserInfo.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/UserInfo.java)
- [`UserInfoRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/UserInfoRequest.java)

## OpenID Configuration

`OpenIDConfiguration` models the provider metadata needed by an OIDC client to understand how to authenticate and obtain claims.

### Endpoint Properties

- `issuer`: Identifier of the OpenID provider.
- `authorizationEndpoint`: Serialized as `authorization_endpoint`; the endpoint used to begin authorization.
- `tokenEndpoint`: Serialized as `token_endpoint`; the endpoint used to exchange authorization data for tokens.
- `userinfoEndpoint`: Serialized as `userinfo_endpoint`; the endpoint used to retrieve user claims.
- `jwksUri`: Serialized as `jwks_uri`; the location of the provider's JSON Web Key Set.

### Capability Properties

The capability collections describe what the provider supports:

- `responseTypesSupported` → `response_types_supported`
- `subjectTypesSupported` → `subject_types_supported`
- `idTokenSigningAlgValuesSupported` → `id_token_signing_alg_values_supported`
- `scopesSupported` → `scopes_supported`
- `tokenEndpointAuthMethodsSupported` → `token_endpoint_auth_methods_supported`
- `claimsSupported` → `claims_supported`

Every capability is represented as a `List<String>`. The DTO does not validate whether a value is an OIDC-standard value, so validation and provider-specific policy must be handled by the producing service.

### Serialization Shape

Java camelCase names are mapped to the snake_case names expected by OIDC clients. For example:

```json
{
  "issuer": "https://identity.example.test",
  "authorization_endpoint": "https://identity.example.test/authorize",
  "token_endpoint": "https://identity.example.test/token",
  "userinfo_endpoint": "https://identity.example.test/userinfo",
  "jwks_uri": "https://identity.example.test/.well-known/jwks.json",
  "response_types_supported": ["code"],
  "subject_types_supported": ["public"],
  "id_token_signing_alg_values_supported": ["RS256"],
  "scopes_supported": ["openid", "profile", "email"],
  "token_endpoint_auth_methods_supported": ["client_secret_basic"],
  "claims_supported": ["sub", "name", "email"]
}
```

The example illustrates the wire names rather than prescribing a fixed provider configuration. The DTO itself does not provide defaults.

## User Info

`UserInfo` models the response returned from an OIDC user-information operation. It contains both identity claims and an optional error representation so the same transport type can describe successful and unsuccessful outcomes.

### Identity Claims

- `sub`: Stable subject identifier for the authenticated user.
- `name`: Display name.
- `email`: Email address.
- `givenName`: Serialized as `given_name`.
- `familyName`: Serialized as `family_name`.
- `emailVerified`: Serialized as `email_verified` and represented as `Boolean`, allowing an absent value to remain distinct from `false`.

### Error Claims

- `error`: Error code or category.
- `errorDescription`: Serialized as `error_description`; human-readable error detail.

`@JsonInclude(JsonInclude.Include.NON_NULL)` suppresses fields whose values are `null`. Successful responses can therefore omit error properties, and error responses can omit unavailable identity properties. This keeps the JSON response compact while preserving the distinction between a supplied value and an absent optional claim.

```mermaid
flowchart TD
    Start["User information request"] --> Resolve["Resolve authenticated identity"]
    Resolve --> Valid{{"Identity available?"}}
    Valid -->|"yes"| Claims["Build UserInfo with claims"]
    Valid -->|"no"| Error["Build UserInfo with error fields"]
    Claims --> Serialize["Serialize non-null properties"]
    Error --> Serialize
    Serialize --> Response["Return JSON response"]
```

## User Info Request

`UserInfoRequest` is the application-side input model for user-information processing. It contains:

- `userId`: Application user identifier.
- `email`: Email address associated with the user.
- `firstName`: Given name in application naming.
- `lastName`: Family name in application naming.

Unlike `UserInfo`, this class has no Jackson property-name overrides and no non-null inclusion rule. Its field names therefore remain Java-style unless a surrounding serializer or controller applies additional configuration.

The model is deliberately separate from `UserInfo`: a request can use application identifiers such as `userId`, while an OIDC response exposes the protocol-oriented `sub` claim. Keeping these models separate prevents internal input naming from being coupled to the external claim contract.

## Data Flow and Transformation

```mermaid
sequenceDiagram
    participant Client as "OIDC Client"
    participant API as "API Service"
    participant Builder as "DTO Builder"
    participant Identity as "Identity Source"

    Client->>API: Request provider metadata
    API->>Builder: Build OpenIDConfiguration
    Builder-->>API: Metadata DTO
    API-->>Client: OIDC discovery JSON
    Client->>API: Request user information
    API->>Identity: Resolve user attributes
    Identity-->>API: UserInfoRequest data
    API->>Builder: Build UserInfo
    Builder-->>API: Claims or error DTO
    API-->>Client: User information JSON
```

The builders supplied by Lombok are the construction mechanism implied by the DTO annotations. The module does not define the orchestration represented in the diagram; controllers, services, or security adapters consuming these DTOs provide that behavior.

## Design Characteristics

### Protocol Boundary

`OpenIDConfiguration` and `UserInfo` are shaped around OIDC vocabulary and JSON naming conventions. Jackson annotations are part of their public contract, not merely implementation details.

### Nullable Optional Claims

`UserInfo` uses nullable fields and excludes null values during serialization. Consumers should not assume that every claim is present, even for a successful response.

### No Embedded Validation

The classes contain no validation annotations, custom constructors, or protocol enforcement logic. Required-field checks, supported-value checks, authorization checks, and error mapping belong to the service layer.

### Builder-Based Construction

`@Builder` supports explicit construction of partial responses and makes it practical for service code to populate only the claims available from the identity source.

## Integration Considerations

When changing this module:

1. Preserve the JSON names of OIDC-standard properties unless the external contract is intentionally versioned.
2. Treat changes to `UserInfo` claims as client-facing API changes.
3. Keep `UserInfoRequest` separate from `UserInfo` when internal identifiers differ from OIDC claims.
4. Verify null handling for both success and error responses.
5. Ensure protocol validation and authorization remain in the consuming service rather than being assumed from DTO construction.

## Summary

Api Dto Oidc provides the transport vocabulary for OpenID Connect integration in the API service. `OpenIDConfiguration` describes provider capabilities, `UserInfoRequest` carries application-side identity inputs, and `UserInfo` exposes claims or an optional error response. Jackson annotations define the external wire format, while Lombok keeps the models concise and builder-friendly.
