# Api Dto Oidc

The Api Dto Oidc module defines the Java data-transfer objects used to represent OpenID Connect discovery metadata, UserInfo data, and the internal input used to obtain UserInfo data. The module is part of the `openframe-api-service-core` artifact and contains three Lombok-backed DTOs in the `com.openframe.api.dto.oidc` package.

These classes provide a serialization boundary for OIDC-oriented API flows. They hold data and define JSON field names, but they do not perform authentication, token validation, persistence, authorization, or protocol negotiation.

## Module Scope

The Api Dto Oidc module contains three complementary models:

| Component | Direction | Purpose |
|---|---|---|
| `OpenIDConfiguration` | Service to OIDC client | Publishes provider discovery metadata and supported capabilities. |
| `UserInfoRequest` | Internal or service input | Carries the user attributes supplied when a UserInfo representation is assembled or requested. |
| `UserInfo` | Service to OIDC client | Represents standard user claims and optional OIDC-style error details. |

The classes are located under:

```text
openframe-api-service-core/src/main/java/com/openframe/api/dto/oidc/
```

## Architecture Overview

The module sits between OIDC-facing service logic and JSON serialization. Service or controller code creates the DTOs through Lombok-generated builders, and Jackson serializes their Java properties using the explicit OIDC names declared by `JsonProperty`.

```mermaid
flowchart LR
    OidcService["OIDC Service Logic"] -->|"builds"| Configuration["OpenIDConfiguration"]
    OidcService -->|"builds"| UserInfo["UserInfo"]
    OidcService -->|"accepts or assembles"| UserRequest["UserInfoRequest"]
    Configuration -->|"Jackson serialization"| DiscoveryJson["Discovery JSON"]
    UserInfo -->|"Jackson serialization"| UserInfoJson["UserInfo JSON"]
    UserRequest -->|"Java input object"| OidcService
```

The module does not define a service implementation or controller endpoint. Any HTTP routing, bearer-token handling, user lookup, or response status mapping belongs to the consuming service layer.

## Component Relationships

`OpenIDConfiguration` describes how a client can interact with an OpenID Provider. `UserInfoRequest` provides application-oriented user data for an OIDC flow, while `UserInfo` is the externally shaped result containing claims or an error response.

```mermaid
classDiagram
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
    class UserInfoRequest {
        +String userId
        +String email
        +String firstName
        +String lastName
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
    UserInfoRequest ..> UserInfo : supplies user attributes
    OpenIDConfiguration ..> UserInfo : describes provider capability
```

The relationships are data-flow relationships rather than Java inheritance relationships. All three classes are independent DTOs.

## OpenID Configuration

`OpenIDConfiguration` is a discovery document model. It uses Java property names internally and maps protocol-defined snake_case names at the JSON boundary.

### Provider Metadata

| Java property | JSON property | Meaning |
|---|---|---|
| `issuer` | `issuer` | Identifier of the OpenID Provider. |
| `authorizationEndpoint` | `authorization_endpoint` | Authorization endpoint advertised to clients. |
| `tokenEndpoint` | `token_endpoint` | Token endpoint advertised to clients. |
| `userinfoEndpoint` | `userinfo_endpoint` | UserInfo endpoint advertised to clients. |
| `jwksUri` | `jwks_uri` | URI for the provider's JSON Web Key Set. |

### Supported Capabilities

| Java property | JSON property | Value shape |
|---|---|---|
| `responseTypesSupported` | `response_types_supported` | List of supported response-type values. |
| `subjectTypesSupported` | `subject_types_supported` | List of supported subject identifier types. |
| `idTokenSigningAlgValuesSupported` | `id_token_signing_alg_values_supported` | List of supported ID token signing algorithms. |
| `scopesSupported` | `scopes_supported` | List of supported scopes. |
| `tokenEndpointAuthMethodsSupported` | `token_endpoint_auth_methods_supported` | List of supported token endpoint authentication methods. |
| `claimsSupported` | `claims_supported` | List of claims supported by the provider. |

Every capability collection is represented as `List<String>`. The DTO does not constrain the values in those lists, so protocol validation and provider-specific policy must be implemented by the consuming layer.

## UserInfo Request

`UserInfoRequest` is a compact input model with four fields:

| Property | Type | Role |
|---|---|---|
| `userId` | `String` | Application user identifier. |
| `email` | `String` | User email address. |
| `firstName` | `String` | User's given name in application terminology. |
| `lastName` | `String` | User's family name in application terminology. |

The request uses Java property names without explicit JSON annotations. Consequently, its serialized names follow the default Jackson naming behavior unless a consuming object mapper applies additional naming configuration.

`UserInfoRequest` is not itself an OIDC wire response. It is an application-facing input or intermediate representation that can be transformed into `UserInfo`.

## UserInfo Response

`UserInfo` represents claims returned by a UserInfo operation. It combines identity claims with optional error fields in one response model.

| Java property | JSON property | Type | Description |
|---|---|---|---|
| `sub` | `sub` | `String` | Subject identifier for the authenticated user. |
| `name` | `name` | `String` | Display or full name. |
| `email` | `email` | `String` | User email address. |
| `givenName` | `given_name` | `String` | Given name. |
| `familyName` | `family_name` | `String` | Family name. |
| `emailVerified` | `email_verified` | `Boolean` | Whether the email address has been verified. |
| `error` | `error` | `String` | Optional error code or identifier. |
| `errorDescription` | `error_description` | `String` | Optional human-readable error description. |

The `@JsonInclude(JsonInclude.Include.NON_NULL)` annotation prevents null properties from being emitted during Jackson serialization. This is especially important for the optional error fields: successful responses can omit error properties, and error responses can omit claims that are unavailable.

## Serialization Behavior

The DTOs rely on Jackson and Lombok:

- `@Data` generates accessors, mutators, `equals`, `hashCode`, and `toString` methods.
- `@Builder` provides a fluent builder for constructing each DTO.
- `@JsonProperty` maps Java camelCase names to OIDC-defined snake_case JSON names where required.
- `@JsonInclude(JsonInclude.Include.NON_NULL)` on `UserInfo` suppresses null-valued properties in serialized output.

The resulting serialization path is:

```mermaid
flowchart TD
    Input["OIDC or application input"] --> Builder["Lombok builder"]
    Builder --> Dto["DTO instance"]
    Dto --> Jackson["Jackson object mapper"]
    Jackson --> Names["Explicit OIDC JSON names"]
    Names --> Payload["Serialized JSON payload"]
    Dto --> Omit["UserInfo null-property filtering"]
    Omit --> Payload
```

For `OpenIDConfiguration`, annotated fields retain their protocol names regardless of their Java camelCase names. For `UserInfo`, the same applies to `givenName`, `familyName`, `emailVerified`, and `errorDescription`. `UserInfoRequest` has no field-level OIDC name mapping.

## Typical Processing Flow

The classes support a service flow in which provider metadata is exposed, user input is resolved, and a response is serialized. The exact endpoint and authentication flow are outside this module.

```mermaid
sequenceDiagram
    participant Client
    participant OidcService
    participant UserStore
    participant Jackson
    Client->>OidcService: Request provider metadata
    OidcService->>Jackson: Serialize OpenIDConfiguration
    Jackson-->>Client: Discovery JSON
    Client->>OidcService: Request UserInfo
    OidcService->>UserStore: Resolve application user
    UserStore-->>OidcService: User attributes
    OidcService->>OidcService: Build UserInfoRequest and UserInfo
    OidcService->>Jackson: Serialize UserInfo
    Jackson-->>Client: Claims or non-null error fields
```

The `UserStore` and `OidcService` participants represent consumers of the DTO module, not components defined here.

## Construction and Usage Pattern

The following example illustrates the available builder-based construction pattern. It is representative Java usage and does not define an endpoint.

```java
OpenIDConfiguration configuration = OpenIDConfiguration.builder()
        .issuer(issuer)
        .authorizationEndpoint(authorizationEndpoint)
        .tokenEndpoint(tokenEndpoint)
        .userinfoEndpoint(userinfoEndpoint)
        .jwksUri(jwksUri)
        .responseTypesSupported(responseTypesSupported)
        .scopesSupported(scopesSupported)
        .build();

UserInfo userInfo = UserInfo.builder()
        .sub(userId)
        .email(email)
        .givenName(firstName)
        .familyName(lastName)
        .emailVerified(emailVerified)
        .build();
```

Because `@Data` also generates setters, consumers can mutate instances after construction. Builders are generally clearer for assembling complete response objects, while setters can be useful for deserialization or incremental mapping.

## Validation And Error Modeling

No Bean Validation annotations, custom constructors, or protocol checks appear in the module. In particular:

- Required-field validation is not enforced by these classes.
- URI syntax is not validated for endpoint properties.
- Supported-value lists are not checked against an OIDC registry.
- `UserInfo` error fields do not automatically produce an HTTP error status.
- The DTOs do not verify tokens or establish the authenticated subject.

Consumers should validate inputs and determine HTTP status behavior before serialization. When an error is represented through `UserInfo`, the non-null error properties are emitted while null properties remain omitted.

## Maintenance Considerations

When changing this module, preserve the distinction between Java naming and OIDC wire naming. Renaming an annotated Java field without deliberately preserving its `JsonProperty` value can change the public JSON contract. Changes to the published fields may also affect clients consuming the `openframe-api-service-core` artifact.

The module currently has no local persistence, messaging, caching, or external service dependency. Its runtime behavior is determined primarily by the consuming API service and the configured Jackson object mapper.

## Summary

Api Dto Oidc is a focused serialization model for OIDC discovery and UserInfo data. `OpenIDConfiguration` exposes provider capabilities, `UserInfoRequest` carries application user attributes, and `UserInfo` represents claims or optional error details. Lombok supplies the object-model conveniences, while Jackson annotations preserve the OIDC JSON contract at the API boundary.
