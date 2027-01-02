# Api Dto Oauth

The Api Dto Oauth module defines the request and response data-transfer objects used by the OpenFrame API's social authentication and OAuth token flows. It provides a small, serialization-focused contract between API clients, authentication services, and external identity providers.

The module belongs to the `openframe-api-service-core` Maven artifact and uses Lombok for generated accessors and builders. Jackson annotations preserve the field names expected by OAuth-compatible HTTP payloads, especially names containing underscores.

## Purpose and Scope

Api Dto Oauth covers four related payloads:

- `AuthorizationResponse` carries an authorization code, state value, and redirect URI after an authorization step.
- `GoogleTokenRequest` models the request sent to exchange a Google authorization code for tokens.
- `SocialAuthRequest` models a provider-neutral social-authentication request received by the API.
- `TokenResponse` carries access and refresh tokens together with token type and expiration metadata.

These classes are plain DTOs. They do not authenticate users, validate authorization codes, call an identity provider, persist tokens, or enforce authorization policy. Those responsibilities belong to the API and security services that consume these contracts.

## Architecture Overview

The module sits at the boundary between HTTP or provider payloads and the authentication workflow. Request DTOs enter the API, while response DTOs leave an authorization or token-exchange operation.

```mermaid
flowchart LR
    Client["API Client"] -->|"authorization or social-auth request"| RequestDtos["Request DTOs"]
    RequestDtos --> AuthFlow["Authentication Workflow"]
    AuthFlow --> Provider["External Identity Provider"]
    Provider --> AuthFlow
    AuthFlow --> ResponseDtos["Response DTOs"]
    ResponseDtos -->|"authorization or token response"| Client
```

### Data Flow

The expected flow is:

1. A client begins an authorization flow and supplies provider-specific or social-authentication input.
2. The API binds incoming JSON to `GoogleTokenRequest` or `SocialAuthRequest`.
3. The authentication workflow uses the code, PKCE verifier, and redirect URI to communicate with the identity provider.
4. The workflow maps the result to `AuthorizationResponse` or `TokenResponse`.
5. Jackson serializes response properties using the external names declared by the DTOs.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant API as "OpenFrame API"
    participant Provider as "Identity Provider"

    Client->>API: Submit social-auth or token request
    API->>API: Bind request DTO and process authentication
    API->>Provider: Exchange authorization code
    Provider-->>API: Return authorization or token data
    API-->>Client: Serialize response DTO
```

## Component Responsibilities

### Authorization Response

`AuthorizationResponse` is a response model for an authorization result. It contains:

- `code`: the authorization code returned by the authorization step.
- `state`: the state value used to correlate the request and response.
- `redirectUri`: the redirect target associated with the authorization flow.

The class uses Lombok `@Data` and `@Builder`. Lombok therefore supplies accessors, equality and string methods, and a builder at compile time. No Jackson renaming annotation is present on `redirectUri`, so its serialized property name follows the Java field name unless an application-wide naming strategy changes it.

### Google Token Request

`GoogleTokenRequest` models a Google-specific token exchange request. It contains:

- `code`: the authorization code to exchange.
- `code_verifier`: the PKCE code verifier, represented by the Java field `code_verifier`.
- `redirect_uri`: the redirect URI used for the exchange.

The class uses Lombok `@Data`. Because the two underscored fields are declared with those exact names, their Java and default Jackson property names are already aligned with the provider payload.

### Social Auth Request

`SocialAuthRequest` is the provider-neutral request model for social authentication. It contains:

- `code`: the authorization code.
- `codeVerifier`: the PKCE verifier, serialized and deserialized as `code_verifier` through `@JsonProperty`.
- `redirectUri`: the redirect URI, serialized and deserialized as `redirect_uri` through `@JsonProperty`.

This class keeps idiomatic camelCase names inside Java while preserving the snake_case wire contract expected by OAuth clients and providers.

### Token Response

`TokenResponse` represents the result of a token exchange. It contains:

- `accessToken`, exposed as `access_token`.
- `refreshToken`, exposed as `refresh_token`.
- `tokenType`, exposed as `token_type`.
- `expiresIn`, exposed as `expires_in` and stored as a primitive `int`.

The class uses Lombok `@Data` and `@Builder`, and each response property has an explicit Jackson `@JsonProperty` mapping. The primitive `int` means an absent value is represented in Java by `0`; callers should treat that as a contract detail when handling incomplete provider responses.

## Serialization Contract

The DTOs expose two naming styles because they serve different boundaries:

| DTO | Java property | Wire property | Direction |
| --- | --- | --- | --- |
| `AuthorizationResponse` | `code` | `code` | Response |
| `AuthorizationResponse` | `state` | `state` | Response |
| `AuthorizationResponse` | `redirectUri` | `redirectUri` by default | Response |
| `GoogleTokenRequest` | `code_verifier` | `code_verifier` | Request |
| `GoogleTokenRequest` | `redirect_uri` | `redirect_uri` | Request |
| `SocialAuthRequest` | `codeVerifier` | `code_verifier` | Request |
| `SocialAuthRequest` | `redirectUri` | `redirect_uri` | Request |
| `TokenResponse` | `accessToken` | `access_token` | Response |
| `TokenResponse` | `refreshToken` | `refresh_token` | Response |
| `TokenResponse` | `tokenType` | `token_type` | Response |
| `TokenResponse` | `expiresIn` | `expires_in` | Response |

The difference between `GoogleTokenRequest` and `SocialAuthRequest` is intentional at the Java-model level: the former declares provider-style field names directly, while the latter uses Java naming conventions and annotations to produce the same external names.

## Relationship to the API Service

Api Dto Oauth is one of the DTO groups inside `openframe-api-service-core`. The surrounding API service contains configuration, controllers, data fetchers, services, and security components. The current module contributes only the payload types needed by authentication-related endpoints and service calls.

```mermaid
flowchart TD
    Config["API Configuration"] --> ApiLayer["API Controllers and Services"]
    ApiLayer --> OAuthDtos["Api Dto Oauth"]
    OAuthDtos --> Wire["JSON OAuth Contract"]
    ApiLayer --> Security["Authentication and Security Services"]
    Security --> OAuthDtos
```

The DTOs should remain independent of persistence, provider clients, and security decisions. This keeps the wire contract reusable and makes provider integration logic testable outside the data model.

## Usage Guidance

- Treat authorization codes, PKCE verifiers, access tokens, and refresh tokens as sensitive values. Do not log DTO instances in production without removing secrets.
- Preserve the annotated snake_case property names when changing token or social-authentication payloads; clients and external providers depend on them.
- Prefer `TokenResponse.builder()` and `AuthorizationResponse.builder()` when constructing immutable-in-intent response payloads, while remembering that Lombok `@Data` still makes the generated properties mutable.
- Validate required fields and provider-specific constraints in the consuming API or service layer rather than adding workflow behavior to these DTOs.
- Add serialization tests when changing a field name, a Jackson annotation, or the application-wide naming strategy.

## Component Inventory

| Component | Package | Role |
| --- | --- | --- |
| `AuthorizationResponse` | `com.openframe.api.dto.oauth` | Authorization result payload |
| `GoogleTokenRequest` | `com.openframe.api.dto.oauth` | Google token-exchange request |
| `SocialAuthRequest` | `com.openframe.api.dto.oauth` | Provider-neutral social-authentication request |
| `TokenResponse` | `com.openframe.api.dto.oauth` | OAuth token result payload |

## Summary

Api Dto Oauth is a focused contract layer for authorization-code, social-authentication, and token-exchange messages. Its primary design concerns are payload shape, Lombok-generated DTO behavior, and reliable Jackson naming at the API boundary. Authentication behavior remains outside the module, allowing the DTOs to be shared by the service and transport layers without coupling them to a particular provider implementation.
