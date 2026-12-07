# Api Dto Oauth

The Api Dto Oauth module defines the Java data-transfer objects used by the API service's OAuth and social sign-in flows. It contains request models for exchanging authorization codes and response models for carrying authorization results and issued tokens.

The module is part of `openframe-api-service-core` and uses Lombok for boilerplate accessors and builders. Jackson annotations define the JSON names required by OAuth-style clients, including snake_case token and PKCE fields.

## Purpose and Scope

Api Dto Oauth is a boundary model layer rather than an authentication implementation. Its classes describe the data crossing API boundaries:

- `AuthorizationResponse` carries an authorization code, state value, and redirect URI.
- `GoogleTokenRequest` represents a Google token-exchange request.
- `SocialAuthRequest` represents a provider-neutral social-auth request with explicit JSON mappings for PKCE and redirect parameters.
- `TokenResponse` represents an access-token response with optional refresh-token and expiry metadata.

The module does not validate OAuth codes, call an identity provider, persist tokens, or enforce authorization. Those responsibilities belong to the API, security, and provider-service layers that consume these DTOs.

## Architecture Overview

The DTOs sit between HTTP or GraphQL serialization and OAuth-related application services. Incoming JSON is deserialized into request DTOs; successful provider or authorization processing is serialized from response DTOs.

```mermaid
flowchart LR
    Client["OAuth Client"] --> Transport["API Transport Layer"]
    Transport --> Requests["OAuth Request DTOs"]
    Requests --> Services["OAuth and Social Auth Services"]
    Services --> Responses["OAuth Response DTOs"]
    Responses --> Transport
    Transport --> Client

    Requests --> Google["GoogleTokenRequest"]
    Requests --> Social["SocialAuthRequest"]
    Responses --> Authorization["AuthorizationResponse"]
    Responses --> Token["TokenResponse"]
```

### Boundary Responsibilities

| Boundary | DTO role | Serialization concern |
| --- | --- | --- |
| Authorization result | `AuthorizationResponse` | Uses Java property names such as `redirectUri` unless an outer serializer configuration changes them. |
| Google token exchange | `GoogleTokenRequest` | Declares request fields directly as `code`, `code_verifier`, and `redirect_uri`. |
| Social authentication | `SocialAuthRequest` | Maps Java fields `codeVerifier` and `redirectUri` to `code_verifier` and `redirect_uri`. |
| Token result | `TokenResponse` | Maps Java fields to OAuth-compatible `access_token`, `refresh_token`, `token_type`, and `expires_in`. |

## Request Models

### Google Token Request

`GoogleTokenRequest` is a mutable request DTO with three fields:

- `code`: the authorization code returned by the provider.
- `code_verifier`: the PKCE verifier associated with the authorization request.
- `redirect_uri`: the redirect URI used during the exchange.

The Java field names already match the expected snake_case wire names. Lombok `@Data` supplies getters, setters, equality, hash-code, and string representation methods.

Source: [GoogleTokenRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/GoogleTokenRequest.java)

### Social Auth Request

`SocialAuthRequest` provides the same logical inputs as `GoogleTokenRequest`, but uses idiomatic camelCase Java names for two fields:

- `code`: the provider authorization code.
- `codeVerifier`: serialized as `code_verifier` through `@JsonProperty`.
- `redirectUri`: serialized as `redirect_uri` through `@JsonProperty`.

This model is suitable for provider-neutral social authentication APIs while preserving the snake_case contract expected by clients.

Source: [SocialAuthRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/SocialAuthRequest.java)

## Response Models

### Authorization Response

`AuthorizationResponse` is an immutable-by-convention response shape with Lombok-generated accessors and a builder. It contains:

- `code`: an authorization code or authorization result code.
- `state`: the state value used to correlate the authorization exchange.
- `redirectUri`: the URI associated with the next authorization step.

The class does not add JSON annotations, so its wire naming follows the active Jackson naming configuration or the Java property names. Callers should verify the API transport configuration before treating this response as a fixed external JSON contract.

Source: [AuthorizationResponse.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/AuthorizationResponse.java)

### Token Response

`TokenResponse` is a builder-based response DTO for OAuth token material. Its Java properties and JSON names are:

| Java property | JSON property | Type | Meaning |
| --- | --- | --- | --- |
| `accessToken` | `access_token` | `String` | Access credential returned to the client. |
| `refreshToken` | `refresh_token` | `String` | Credential used to obtain a later access token, when supported. |
| `tokenType` | `token_type` | `String` | Token scheme, commonly `Bearer`. |
| `expiresIn` | `expires_in` | `int` | Token lifetime expressed in seconds or provider-defined units. |

`@JsonProperty` makes the OAuth wire names explicit. The primitive `int` means an absent `expires_in` value is represented in Java as `0`; callers should distinguish that default from a provider response that explicitly reports zero.

Source: [TokenResponse.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/TokenResponse.java)

## Data Flow

The typical exchange represented by this module is an authorization-code flow with PKCE. The DTOs only model the boundaries; provider calls and validation are implemented elsewhere.

```mermaid
sequenceDiagram
    participant Client as "OAuth Client"
    participant API as "API Service"
    participant Provider as "Identity Provider"

    Client->>API: Submit SocialAuthRequest or GoogleTokenRequest
    API->>Provider: Exchange code and code_verifier
    Provider-->>API: Provider token result
    API-->>Client: TokenResponse
    Client->>API: Begin authorization request
    API-->>Client: AuthorizationResponse with code and state
```

## Serialization and Compatibility

### Naming Rules

The module contains two naming strategies:

1. `GoogleTokenRequest` declares snake_case Java fields directly.
2. `SocialAuthRequest` uses camelCase Java fields and annotates the serialized names.
3. `TokenResponse` explicitly annotates every OAuth-standard snake_case output field.
4. `AuthorizationResponse` has no field-level naming annotations.

When adding fields, preserve the established external contract. Prefer explicit `@JsonProperty` annotations for names required by an OAuth provider or client, especially when the Java property name differs from the wire name.

### Lombok Behavior

`@Data` generates accessors and common object methods for all four DTOs. `@Builder` is present on `AuthorizationResponse` and `TokenResponse`, allowing response construction without exposing a required constructor contract in the source. Request DTOs are mutable and are intended to be populated by the serialization framework.

## Integration with the Wider Library

The module belongs to the API service portion of the OpenFrame OSS Library. The surrounding module tree includes API configuration, controllers, security OAuth, and identity-provider configuration components. Those neighboring modules provide the likely integration points for transport, authentication, and provider configuration, while Api Dto Oauth remains focused on exchange data shapes.

The library publishes `com.openframe.oss:openframe-api-service-core` at version `7.3.41` according to the repository ecosystem metadata. Downstream services should consume DTOs through the published artifact rather than copying these classes, because field names and serialization annotations are part of the API contract.

## Extension Guidelines

When extending Api Dto Oauth:

- Keep provider-specific request fields in a dedicated request DTO when their contract differs materially from social authentication.
- Use explicit Jackson annotations for externally mandated names.
- Avoid placing provider calls, token validation, secrets, or persistence logic in DTOs.
- Prefer nullable wrapper types when absence must be distinguished from a primitive default such as `expiresIn == 0`.
- Preserve backward-compatible JSON names unless a coordinated API change is intended.
- Add serialization tests for every new or renamed field, including both request deserialization and response serialization.

## Component Reference

| Component | Responsibility |
| --- | --- |
| `AuthorizationResponse` | Authorization result payload with code, state, and redirect URI. |
| `GoogleTokenRequest` | Google token-exchange request using snake_case field names. |
| `SocialAuthRequest` | Provider-neutral social-auth request with explicit Jackson mappings. |
| `TokenResponse` | OAuth token response with explicit standard wire names. |
