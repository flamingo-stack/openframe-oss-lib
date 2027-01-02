# Api Dto Oidc

## Overview

The Api Dto Oidc module defines the Java data-transfer objects used to represent OpenID Connect discovery metadata, authenticated-user information, and the internal user-information request model in the OpenFrame API service. It is a contract-focused module: the classes do not perform authentication, token validation, persistence, or HTTP transport themselves.

The module belongs to the `com.openframe.api.dto.oidc` package in the `openframe-api-service-core` artifact. Its three DTOs provide the boundary between OIDC-facing payloads and the service components that consume or produce those payloads:

- `OpenIDConfiguration` models provider discovery metadata.
- `UserInfo` models an OIDC UserInfo response, including optional error details.
- `UserInfoRequest` carries the application-level identity fields needed when requesting or assembling user information.

Source files:

- [`OpenIDConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/OpenIDConfiguration.java)
- [`UserInfo.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/UserInfo.java)
- [`UserInfoRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/UserInfoRequest.java)

## Module Role

Api Dto Oidc is a serialization boundary rather than a standalone runtime service. Lombok generates the ordinary DTO mechanics, while Jackson annotations define the external JSON names and omission behavior. A controller, service, or security integration outside this module is responsible for obtaining OIDC data and deciding how it is used.

```mermaid
flowchart LR
    OidcProvider["OIDC Provider"] -->|"discovery JSON"| Configuration["OpenIDConfiguration"]
    OidcProvider -->|"UserInfo JSON"| UserInfoModel["UserInfo"]
    ApiService["API Service"] -->|"identity input"| UserRequest["UserInfoRequest"]
    Configuration -->|"provider metadata"| OidcIntegration["OIDC Integration"]
    UserInfoModel -->|"claims or error"| OidcIntegration
    UserRequest -->|"user lookup or mapping"| OidcIntegration
```

## Architecture Overview

The module has one package and three independent DTO types. There is no inheritance relationship or shared base type between them.

```mermaid
classDiagram
    namespace com_openframe_api_dto_oidc {
        class OpenIDConfiguration {
            +String issuer
            +String authorizationEndpoint
            +String tokenEndpoint
            +String userinfoEndpoint
            +String jwksUri
            +List~String~ responseTypesSupported
            +List~String~ subjectTypesSupported
            +List~String~ idTokenSigningAlgValuesSupported
            +List~String~ scopesSupported
            +List~String~ tokenEndpointAuthMethodsSupported
            +List~String~ claimsSupported
        }
        class UserInfo {
            +String sub
            +String name
            +String email
            +String givenName
            +String familyName
            +Boolean emailVerified
            +String error
            +String errorDescription
        }
        class UserInfoRequest {
            +String userId
            +String email
            +String firstName
            +String lastName
        }
    }
```

### Component Responsibilities

| Component | Responsibility | External JSON behavior |
| --- | --- | --- |
| `OpenIDConfiguration` | Represents an OpenID Provider configuration document and its supported capabilities. | Java camelCase properties are mapped to OIDC snake_case names where required. |
| `UserInfo` | Represents successful user claims or an error response from a UserInfo operation. | Optional `null` properties are omitted from serialized JSON. Claim names such as `given_name` and `email_verified` use OIDC names. |
| `UserInfoRequest` | Carries application-side identity values for a user-information operation. | No explicit Jackson renaming or null-exclusion policy is declared in the class. |

## OpenID Configuration

`OpenIDConfiguration` is a discovery-document DTO. It contains the provider issuer and endpoint locations, followed by lists describing supported protocol features.

### Endpoint Fields

- `issuer` identifies the OpenID Provider.
- `authorizationEndpoint` is serialized as `authorization_endpoint`.
- `tokenEndpoint` is serialized as `token_endpoint`.
- `userinfoEndpoint` is serialized as `userinfo_endpoint`.
- `jwksUri` is serialized as `jwks_uri` and identifies the JSON Web Key Set location used by OIDC integrations.

### Capability Fields

- `responseTypesSupported` is serialized as `response_types_supported`.
- `subjectTypesSupported` is serialized as `subject_types_supported`.
- `idTokenSigningAlgValuesSupported` is serialized as `id_token_signing_alg_values_supported`.
- `scopesSupported` is serialized as `scopes_supported`.
- `tokenEndpointAuthMethodsSupported` is serialized as `token_endpoint_auth_methods_supported`.
- `claimsSupported` is serialized as `claims_supported`.

Every capability collection is represented as `List<String>`. The DTO does not validate values, normalize URLs, or enforce that any particular capability is present.

### Discovery Serialization Example

The following illustrates the JSON shape implied by the annotations. It is an example contract shape, not a hard-coded response.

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

## User Information Models

### UserInfo

`UserInfo` models the claims returned by an OIDC UserInfo endpoint. The `sub` field is the subject identifier and is the stable identity anchor in the OIDC response. The remaining claim fields support common profile and email data:

- `name` contains the display name.
- `email` contains the email address.
- `givenName` is serialized as `given_name`.
- `familyName` is serialized as `family_name`.
- `emailVerified` is serialized as `email_verified`.

The class also supports protocol-level error information through `error` and `errorDescription`. `errorDescription` is serialized as `error_description`.

`@JsonInclude(JsonInclude.Include.NON_NULL)` applies to the entire class. Consequently, absent claims and absent error fields are omitted during serialization rather than emitted as JSON `null` values. This is especially useful because a successful response and an error response can use the same DTO without producing a large set of empty properties.

### UserInfoRequest

`UserInfoRequest` is an internal request model with four application-oriented fields:

- `userId`
- `email`
- `firstName`
- `lastName`

Unlike `UserInfo`, it has no explicit `@JsonProperty` annotations. Its Java property names therefore remain unchanged under the default Jackson naming strategy. It also does not declare class-level null exclusion.

## Data Flow

The expected conceptual flow separates provider metadata, provider claims, and application-side identity mapping.

```mermaid
flowchart TD
    Discovery["Provider discovery response"] --> Configuration["OpenIDConfiguration"]
    Configuration --> ClientSetup["OIDC client setup"]
    AccessToken["Access token"] --> UserInfoCall["UserInfo request"]
    UserInfoCall --> ProviderClaims["Provider claims response"]
    ProviderClaims --> UserInfoModel["UserInfo"]
    UserInfoModel --> IdentityMapping["Application identity mapping"]
    IdentityInput["Application user identity"] --> UserInfoRequestModel["UserInfoRequest"]
    UserInfoRequestModel --> IdentityMapping
    IdentityMapping --> ApplicationUser["Application user context"]
```

The DTO layer does not define the transport steps shown in the diagram. It only supplies the typed shapes passed between those steps and the surrounding API, security, or service code.

## Serialization And Construction

All three classes use Lombok `@Data` and `@Builder`:

- `@Data` supplies accessors, mutators, `equals`, `hashCode`, and `toString` behavior generated by Lombok.
- `@Builder` provides fluent builder-based construction.
- The classes declare no explicit constructors, validation methods, or custom serializers.

A representative construction pattern is:

```java
OpenIDConfiguration configuration = OpenIDConfiguration.builder()
    .issuer("https://identity.example.test")
    .authorizationEndpoint("https://identity.example.test/authorize")
    .tokenEndpoint("https://identity.example.test/token")
    .userinfoEndpoint("https://identity.example.test/userinfo")
    .jwksUri("https://identity.example.test/.well-known/jwks.json")
    .scopesSupported(List.of("openid", "profile", "email"))
    .build();

UserInfo userInfo = UserInfo.builder()
    .sub("provider-subject-123")
    .email("user@example.test")
    .emailVerified(Boolean.TRUE)
    .build();
```

The example requires the standard Java collection import:

```java
import java.util.List;
```

## Error Representation

`UserInfo` can carry either claims or an error payload. Consumers should treat the presence of `error` as a failure signal and use `errorDescription` for diagnostic context when available. Because null properties are excluded, a successful serialized response normally contains only populated claims, while an error response normally contains only its populated error fields.

```json
{
  "error": "invalid_token",
  "error_description": "The access token is expired"
}
```

The DTO does not map error values to exceptions or HTTP status codes. That policy belongs to the caller.

## Integration Boundaries

Api Dto Oidc is used alongside the broader API service and security layers, but the supplied module contents do not establish a direct dependency on a particular controller or service. The following boundaries are therefore intentional:

1. An OIDC client or provider adapter supplies discovery data to `OpenIDConfiguration`.
2. An OIDC client or user-information adapter supplies claims or errors to `UserInfo`.
3. An application service may use `UserInfoRequest` to pass normalized identity values into a lookup or mapping operation.
4. Authentication, authorization, persistence, network I/O, and validation remain outside these DTOs.

## Maintenance Guidance

When extending this module:

- Preserve the OIDC wire names in `@JsonProperty` annotations when Java naming differs from the protocol name.
- Add `@JsonInclude` deliberately when introducing optional response fields, because `UserInfo` currently omits null properties while `OpenIDConfiguration` and `UserInfoRequest` do not declare the same policy.
- Keep protocol claims in `UserInfo` distinct from application-only fields in `UserInfoRequest` unless a deliberate contract change is required.
- Treat changes to field names, annotations, or null behavior as API contract changes and verify both serialization and deserialization.
- Keep validation and provider-specific policy in service or integration components rather than embedding it in these transport models.

## Summary

Api Dto Oidc provides three small, builder-friendly contracts for OpenID Connect integration. `OpenIDConfiguration` describes provider discovery capabilities, `UserInfo` represents user claims and protocol errors with sparse JSON output, and `UserInfoRequest` carries application-side identity input. Together they keep OIDC payload representation explicit while leaving transport, security policy, and business behavior to the surrounding OpenFrame API service.
