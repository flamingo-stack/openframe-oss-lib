# Api Dto Oauth

The Api Dto Oauth module defines the request and response data-transfer objects used by OpenFrame OAuth and social sign-in flows. It provides a small serialization boundary between API clients, authorization providers, and service-layer code without implementing token exchange, provider integration, persistence, or access-control policy.

The module contains four Java DTOs in the `com.openframe.api.dto.oauth` package:

- `AuthorizationResponse` represents the authorization result returned to a client.
- `GoogleTokenRequest` represents a Google token-exchange request.
- `SocialAuthRequest` represents a provider-neutral social-authentication request.
- `TokenResponse` represents the tokens and lifetime returned after successful authentication.

All classes use Lombok to generate boilerplate accessors and, where indicated, builders. Jackson annotations define the JSON names required by OAuth-style clients.

## Module Position

Api Dto Oauth is a child of the API DTO area within the API Service Core library. It is a transport-model module: callers construct or deserialize its DTOs, while another API or security component performs the actual authorization-code exchange and authentication processing.

```mermaid
flowchart TD
    Client["OAuth Client"] -->|"authorization code or token request"| ApiLayer["API Service Core"]
    ApiLayer -->|"deserialize"| RequestDtos["GoogleTokenRequest or SocialAuthRequest"]
    RequestDtos --> AuthProvider["External Authorization Provider"]
    AuthProvider -->|"authorization result or tokens"| ResponseDtos["AuthorizationResponse or TokenResponse"]
    ResponseDtos -->|"serialize JSON"| Client
```

## Responsibilities and Boundaries

### Responsibilities

- Define the shape of OAuth authorization responses.
- Define the input needed for authorization-code token exchange.
- Preserve OAuth field names such as `code_verifier`, `redirect_uri`, `access_token`, and `expires_in` at the JSON boundary.
- Provide mutable JavaBean-style properties for framework binding.
- Provide builder support for `AuthorizationResponse` and `TokenResponse`.

### Non-Responsibilities

- Validating authorization codes, redirect URIs, or PKCE verifiers.
- Calling Google or another identity provider.
- Encrypting, storing, refreshing, or revoking tokens.
- Deciding whether a user or tenant is authorized.
- Defining HTTP routes or GraphQL operations.

Those concerns belong to the API, security, identity-provider, or persistence components that consume these DTOs. This module should remain stable as a contract layer and should not acquire provider-client behavior.

## Component Inventory

| Component | Direction | Primary Purpose | Construction Support |
| --- | --- | --- | --- |
| `AuthorizationResponse` | Response | Carries an authorization code, state value, and redirect URI | Lombok builder |
| `GoogleTokenRequest` | Request | Carries Google authorization-code exchange parameters | Default construction and setters through Lombok |
| `SocialAuthRequest` | Request | Carries provider-neutral social-authentication parameters | Default construction and setters through Lombok |
| `TokenResponse` | Response | Carries access and refresh tokens plus token metadata | Lombok builder |

## AuthorizationResponse

Source: [`AuthorizationResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/AuthorizationResponse.java)

`AuthorizationResponse` is a response DTO with three string properties:

| Property | JSON Name | Meaning |
| --- | --- | --- |
| `code` | `code` | Authorization code produced by the authorization step |
| `state` | `state` | Client-provided state value returned for correlation and CSRF protection |
| `redirectUri` | `redirectUri` | Redirect URI associated with the authorization result |

The class uses `@Data` and `@Builder`. Lombok therefore supplies accessors, mutators, equality methods, hash-code support, a string representation, and a builder. No Jackson property override is present, so the Java property name `redirectUri` is the natural JSON property name unless global mapper configuration changes it.

### Authorization Response Flow

```mermaid
sequenceDiagram
    participant Client as OAuth Client
    participant Api as API Service
    participant Provider as Authorization Provider
    Client->>Api: Start authorization
    Api->>Provider: Redirect or authorization request
    Provider-->>Api: code, state, redirectUri
    Api-->>Client: AuthorizationResponse
    Client->>Api: Submit authorization code for token exchange
```

## GoogleTokenRequest

Source: [`GoogleTokenRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/GoogleTokenRequest.java)

`GoogleTokenRequest` models the values needed to exchange a Google authorization code:

| Java Property | JSON Name | Meaning |
| --- | --- | --- |
| `code` | `code` | Authorization code issued by Google |
| `code_verifier` | `code_verifier` | PKCE verifier corresponding to the authorization request |
| `redirect_uri` | `redirect_uri` | Redirect URI used during the authorization flow |

The class declares the two snake-case fields directly. With `@Data`, Lombok generates accessors based on those Java names. Consumers should therefore treat `code_verifier` and `redirect_uri` as the established request contract rather than assuming camel-case request keys.

A representative JSON payload is:

```json
{
  "code": "authorization-code",
  "code_verifier": "pkce-verifier",
  "redirect_uri": "https://client.example/callback"
}
```

The values in this example are illustrative only; the DTO does not validate their format or authenticity.

## SocialAuthRequest

Source: [`SocialAuthRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/SocialAuthRequest.java)

`SocialAuthRequest` provides the provider-neutral equivalent of the Google request model:

| Java Property | JSON Name | Meaning |
| --- | --- | --- |
| `code` | `code` | Social-provider authorization code |
| `codeVerifier` | `code_verifier` | PKCE verifier |
| `redirectUri` | `redirect_uri` | Redirect URI used by the client |

Unlike `GoogleTokenRequest`, this class uses camel-case Java fields and explicit Jackson annotations to expose OAuth-compatible snake-case JSON names. This keeps Java naming conventions separate from the wire contract.

```mermaid
flowchart LR
    JsonInput["JSON request"] -->|"code_verifier"| Jackson["Jackson binding"]
    Jackson -->|"maps to codeVerifier"| SocialRequest["SocialAuthRequest"]
    SocialRequest --> AuthService["Social authentication service"]
    AuthService --> TokenResponse["TokenResponse"]
```

## TokenResponse

Source: [`TokenResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oauth/TokenResponse.java)

`TokenResponse` models the token result returned after a successful authorization-code exchange:

| Java Property | JSON Name | Java Type | Meaning |
| --- | --- | --- | --- |
| `accessToken` | `access_token` | `String` | Access token used for authenticated API calls |
| `refreshToken` | `refresh_token` | `String` | Token used to obtain a replacement access token, when supported |
| `tokenType` | `token_type` | `String` | Token scheme, commonly `Bearer` |
| `expiresIn` | `expires_in` | `int` | Access-token lifetime, normally expressed in seconds |

The class uses `@JsonProperty` on every OAuth wire property and uses `@Data` plus `@Builder`. The explicit annotations ensure that Java callers can use `accessToken`, `refreshToken`, `tokenType`, and `expiresIn` while clients receive the conventional snake-case names.

```json
{
  "access_token": "access-token",
  "refresh_token": "refresh-token",
  "token_type": "Bearer",
  "expires_in": 3600
}
```

The DTO does not distinguish an absent refresh token from an empty string, and its primitive `expiresIn` defaults to `0` when not populated. Service-layer code must apply provider-specific requirements and error handling.

## Data Flow and Serialization Contract

```mermaid
flowchart TD
    Authorization["Authorization response"] --> AuthDto["AuthorizationResponse"]
    AuthDto --> Code["Authorization code"]
    Code --> ProviderRequest["GoogleTokenRequest or SocialAuthRequest"]
    ProviderRequest --> Provider["OAuth provider"]
    Provider --> TokenDto["TokenResponse"]
    TokenDto --> AccessToken["access_token"]
    TokenDto --> RefreshToken["refresh_token"]
    TokenDto --> TokenMetadata["token_type and expires_in"]
```

The two request DTOs represent closely related contracts but differ in intended use:

- `GoogleTokenRequest` encodes snake-case names directly in its Java fields.
- `SocialAuthRequest` keeps idiomatic camel-case Java fields and maps them to snake-case JSON with Jackson.

The response DTOs follow the same broader flow but are not symmetrical in naming:

- `AuthorizationResponse` exposes `redirectUri` without an explicit snake-case annotation.
- `TokenResponse` explicitly maps all OAuth token metadata to snake-case names.

This distinction matters when changing fields or configuring Jackson naming strategies. A global naming strategy can interact differently with explicitly annotated properties and unannotated properties.

## Typical Processing Sequence

```mermaid
sequenceDiagram
    participant User as User Agent
    participant Api as API Service
    participant IdP as Identity Provider
    participant Client as OAuth Client
    User->>Api: Request social authorization
    Api-->>User: Authorization redirect
    User->>IdP: Authenticate and approve
    IdP-->>Client: Authorization code and state
    Client->>Api: SocialAuthRequest
    Api->>IdP: Exchange code and PKCE verifier
    IdP-->>Api: Provider token result
    Api-->>Client: TokenResponse
    Client->>Api: Authenticated request with access token
```

`Api Dto Oauth` participates only at the DTO boundaries shown in this sequence. Redirect handling, state verification, PKCE validation, provider communication, and token storage are outside the module's implementation.

## Usage Guidance

### Request Binding

When binding incoming JSON, use the wire names defined by the DTO:

- Send `code_verifier`, not `codeVerifier`.
- Send `redirect_uri`, not `redirectUri`.
- Send `code` for the authorization code.

The explicit annotations on `SocialAuthRequest` and `TokenResponse` are part of the public contract. Do not remove them unless the API serialization contract is intentionally changing.

### Response Construction

Use the generated builders for response creation when assembling values in service code. Builders make the mapping from provider results to API responses explicit and reduce constructor-order mistakes. For example:

```java
TokenResponse response = TokenResponse.builder()
    .accessToken(providerAccessToken)
    .refreshToken(providerRefreshToken)
    .tokenType(providerTokenType)
    .expiresIn(providerExpiresIn)
    .build();
```

The variables in this example represent values obtained and validated by the surrounding service; the DTO itself performs no secret-management or validation.

### Security Considerations

- Treat authorization codes, access tokens, refresh tokens, and PKCE verifiers as sensitive data.
- Avoid logging DTO instances because Lombok-generated `toString()` methods include field values.
- Validate `state` before accepting an authorization response.
- Validate that the redirect URI matches the one registered for the client and authorization request.
- Enforce token expiry and provider-specific response requirements outside this module.
- Consider redaction before serializing or recording failures involving these DTOs.

## Extension Considerations

When adding or changing a DTO property:

1. Decide whether it is an internal Java property or a public JSON property.
2. Preserve established OAuth wire names unless a versioned contract change is intended.
3. Add or update `@JsonProperty` when Java and JSON names differ.
4. Consider whether the property may be absent, and use a nullable type where `0` or an empty value would be ambiguous.
5. Review generated `toString()` behavior for secrets.
6. Update API consumers and serialization tests in the component that owns the endpoint.

## Summary

Api Dto Oauth is a focused contract module for authorization-code and token exchanges. `AuthorizationResponse` carries the authorization result, `GoogleTokenRequest` and `SocialAuthRequest` carry exchange inputs, and `TokenResponse` carries token output. Lombok supplies the JavaBean and builder boilerplate, while Jackson annotations preserve OAuth-compatible JSON names. Authentication behavior remains deliberately outside the module, allowing the DTOs to be reused by API and security services without coupling them to a specific provider implementation.
