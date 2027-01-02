# Api Config

## Overview

The Api Config module provides the Spring and GraphQL configuration that bootstraps the API service. It establishes password hashing, authentication argument resolution, OAuth client initialization, custom GraphQL scalar behavior, outbound HTTP access, and gateway-backed security.

The module is intentionally configuration-focused. It does not expose business endpoints itself. Instead, it supplies shared infrastructure used by the API controllers, GraphQL data fetchers, API services, and security components in the surrounding API service core.

## Responsibilities

- Register a BCrypt password encoder for password hashing.
- Add an MVC argument resolver for authenticated REST controller methods.
- Propagate JWT-derived principals into asynchronous DGS GraphQL execution.
- Create or update the default OAuth client during application startup.
- Define GraphQL scalars for dates, instants, JSON values, and 64-bit integers.
- Provide a shared Spring `RestTemplate` bean for outbound HTTP calls.
- Import the gateway authentication security configuration.

## Module Architecture

```mermaid
flowchart TD
    Application["API Service Application"] --> SpringContext["Spring Application Context"]
    SpringContext --> ApiBeans["Api Config Beans"]
    ApiBeans --> Password["Password Encoder"]
    ApiBeans --> MvcAuth["MVC Authentication Resolver"]
    ApiBeans --> GraphqlAuth["DGS Principal Resolver"]
    ApiBeans --> OAuthInit["OAuth Client Initializer"]
    ApiBeans --> Scalars["GraphQL Scalars"]
    ApiBeans --> HttpClient["RestTemplate"]
    ApiBeans --> GatewaySecurity["Gateway Authentication Security"]
    OAuthInit --> OAuthRepository["OAuth Client Repository"]
    OAuthInit --> Audit["API Service Audit"]
    MvcAuth --> RestControllers["REST Controllers"]
    GraphqlAuth --> DataFetchers["GraphQL Data Fetchers"]
    Scalars --> GraphqlSchema["GraphQL Schema"]
    GatewaySecurity --> RequestSecurity["Request Authentication"]
```

The configuration classes are discovered by Spring through `@Configuration` or `@Component`. DGS discovers the scalar and GraphQL argument resolver components, while Spring MVC discovers the REST argument resolver through `WebMvcConfigurer`.

## Configuration Components

| Component | Role | Lifecycle or Integration Point |
| --- | --- | --- |
| `ApiApplicationConfig` | Creates the application password encoder. | Spring bean registration |
| `AuthenticationConfig` | Registers the REST authentication principal resolver. | Spring MVC startup |
| `DataInitializer` | Synchronizes the configured default OAuth client. | `CommandLineRunner` at startup |
| `DateScalarConfig` | Converts GraphQL `Date` values to and from `LocalDate`. | DGS scalar registration |
| `DgsAuthPrincipalArgumentResolver` | Carries a JWT-derived `AuthPrincipal` through GraphQL context. | DGS request contribution and argument resolution |
| `InstantScalarConfig` | Converts GraphQL `Instant` values to and from ISO-8601 text. | DGS scalar registration |
| `JsonScalarConfig` | Passes through JSON-compatible runtime values. | DGS scalar registration |
| `LongScalarConfig` | Supports 64-bit integer values in GraphQL. | DGS scalar registration |
| `RestTemplateConfig` | Creates a default Spring `RestTemplate`. | Spring bean registration |
| `SecurityConfig` | Imports gateway authentication security. | Spring security configuration |

## Application Beans

### Password Encoding

`ApiApplicationConfig` registers a `PasswordEncoder` backed by `BCryptPasswordEncoder`. Components that inject Spring's `PasswordEncoder` therefore receive a one-way BCrypt implementation rather than handling hashing directly.

This bean is suitable for credential and secret comparisons that require password-style hashing. Callers should use the `PasswordEncoder` abstraction and should not depend on the concrete BCrypt implementation.

Source: [ApiApplicationConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/ApiApplicationConfig.java)

### REST Template

`RestTemplateConfig` exposes a default `RestTemplate` as a singleton Spring bean. API services can inject the bean for synchronous outbound HTTP calls, including calls to external package, identity, or platform services.

The configuration does not add custom interceptors, message converters, timeouts, or error handlers. Those concerns remain the responsibility of the consuming service or a more specialized client configuration.

Source: [RestTemplateConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/RestTemplateConfig.java)

## Authentication And Security

### REST Principal Resolution

`AuthenticationConfig` implements `WebMvcConfigurer` and adds `AuthPrincipalArgumentResolver` to the MVC resolver list. This enables REST handler methods to declare an `AuthPrincipal` parameter annotated with Spring Security's `@AuthenticationPrincipal` annotation.

The resolver is supplied by the shared security authentication library. Api Config only registers it with MVC; authentication setup and the principal model are supplied by the imported security components.

Source: [AuthenticationConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/AuthenticationConfig.java)

### GraphQL Principal Propagation

`DgsAuthPrincipalArgumentResolver` bridges Spring Security and Netflix DGS:

1. DGS begins processing a request.
2. The component reads the authentication from `SecurityContextHolder`.
3. If the authentication is a `JwtAuthenticationToken`, its token is converted to an `AuthPrincipal`.
4. The principal is stored in the GraphQL context under a private key.
5. A data fetcher parameter annotated with `@AuthenticationPrincipal` and typed as `AuthPrincipal` is resolved from that context.

The context handoff is important for asynchronous GraphQL execution. It avoids relying on the originating thread's security context when a data fetcher is later invoked.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Spring as "Spring Security"
    participant Dgs as "DGS Request Pipeline"
    participant Resolver as "DGS Principal Resolver"
    participant Fetcher as "GraphQL Data Fetcher"

    Client->>Spring: Send authenticated request
    Spring->>Dgs: Continue with JWT authentication
    Dgs->>Resolver: Contribute GraphQL context
    Resolver->>Resolver: Convert JWT to AuthPrincipal
    Resolver-->>Dgs: Store principal in context
    Dgs->>Fetcher: Resolve annotated principal argument
    Fetcher-->>Client: Return authorized GraphQL result
```

If the current authentication is not a `JwtAuthenticationToken`, the resolver does not place a principal in the GraphQL context. A data fetcher that requires an authenticated principal must therefore be protected by the broader security configuration and should not assume that the context entry is always present.

Source: [DgsAuthPrincipalArgumentResolver.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DgsAuthPrincipalArgumentResolver.java)

### Gateway Security Import

`SecurityConfig` imports `GatewayAuthSecurityConfig`. This keeps gateway authentication policy in the gateway authentication library while making it active in the API service application context.

Api Config does not duplicate the gateway security rules. Changes to authentication behavior should therefore be evaluated together with the imported gateway authentication configuration.

Source: [SecurityConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/SecurityConfig.java)

## OAuth Client Initialization

`DataInitializer` declares a `CommandLineRunner` that synchronizes the default OAuth client when the application starts. It reads these environment-backed Spring properties:

| Property | Purpose | Required Value |
| --- | --- | --- |
| `oauth.client.default.id` | Client identifier to create or locate. | A stable client ID |
| `oauth.client.default.secret` | Client secret to create or replace. | A configured secret |

The startup behavior is:

```mermaid
flowchart TD
    Startup["Application Startup"] --> ReadProperties["Read OAuth Client Properties"]
    ReadProperties --> FindClient["Find Client By Client ID"]
    FindClient --> Exists{{"Client Exists?"}}
    Exists -->|"No"| CreateClient["Create Default OAuth Client"]
    Exists -->|"Yes"| CompareSecret["Compare Stored Secret"]
    CompareSecret --> SameSecret{{"Secret Matches?"}}
    SameSecret -->|"Yes"| NoChange["Leave Client Unchanged"]
    SameSecret -->|"No"| AuditUpdate["Audit Secret Update"]
    AuditUpdate --> SaveSecret["Save New Secret"]
    CreateClient --> AuditCreate["Audit Client Creation"]
    AuditCreate --> SaveClient["Save New Client"]
```

When a client is created, the initializer assigns:

- Grant types: `password` and `refresh_token`
- Scopes: `read` and `write`

When a matching client exists, the initializer avoids a write if the stored secret already matches. If it differs, the update is wrapped by `ApiServiceAudit` before the repository saves the new secret. Creation is also audited before persistence.

The initializer logs the client ID and the configured secret length for diagnostics. It does not log the secret value. Operators should still treat the configured property as sensitive and provide it through a protected configuration mechanism.

Source: [DataInitializer.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DataInitializer.java)

## GraphQL Scalar Configuration

Api Config registers four custom DGS scalars. Each scalar implements GraphQL's serialization, variable parsing, and literal parsing paths, so behavior is consistent for response values, variables, and inline arguments where supported.

### Date

`DateScalarConfig` registers the `Date` scalar for `LocalDate` values.

- Serialization format: `yyyy-MM-dd`
- Accepted variable input: string in `yyyy-MM-dd` format
- Accepted inline literal: GraphQL `StringValue` in `yyyy-MM-dd` format
- Invalid values: rejected with a GraphQL coercion exception

The scalar represents a calendar date without a time zone.

### Instant

`InstantScalarConfig` registers the `Instant` scalar for Java `Instant` values.

- Serialization: `Instant.toString()`
- Accepted variable input: ISO-8601 instant string
- Accepted inline literal: GraphQL `StringValue` containing an ISO-8601 instant
- Invalid values or non-string literals: rejected with a GraphQL coercion exception

The scalar represents an absolute point in time and should be used instead of `Date` when time-zone-independent timestamps are required.

### JSON

`JsonScalarConfig` registers the `JSON` scalar as a pass-through value:

- Serialization returns the supplied runtime value unchanged.
- Variable parsing returns the supplied variable unchanged.
- Inline JSON literals are rejected explicitly.

This means JSON values are expected to arrive as variables or as values already produced by the application. The scalar does not parse arbitrary inline GraphQL object literals.

### Long

`LongScalarConfig` registers the `Long` scalar for 64-bit integer values, including values such as file sizes that can exceed GraphQL's standard 32-bit `Int` range.

- Serialization accepts `Long` and other `Number` implementations.
- Variable parsing accepts `Long`, other numbers, and numeric strings.
- Inline literal parsing accepts GraphQL integer literals and numeric string literals.
- Invalid numeric input is rejected with a coercion exception.

The scalar converts accepted numeric values using Java `long` conversion. Callers should provide values within the valid 64-bit range.

### Scalar Behavior Matrix

| Scalar | Java Type | Response Format | Variable Input | Inline Literal |
| --- | --- | --- | --- | --- |
| `Date` | `LocalDate` | `yyyy-MM-dd` string | Formatted string | Formatted string |
| `Instant` | `Instant` | ISO-8601 string | ISO-8601 string | ISO-8601 string |
| `JSON` | `Object` | Unchanged | Unchanged | Not supported |
| `Long` | `Long` | 64-bit number | Number or numeric string | Integer or numeric string |

```mermaid
flowchart LR
    GraphqlRequest["GraphQL Request"] --> ScalarSelection["Select Scalar"]
    ScalarSelection --> DateScalar["Date"]
    ScalarSelection --> InstantScalar["Instant"]
    ScalarSelection --> JsonScalar["JSON"]
    ScalarSelection --> LongScalar["Long"]
    DateScalar --> DateValue["LocalDate"]
    InstantScalar --> InstantValue["Instant"]
    JsonScalar --> JsonValue["Object"]
    LongScalar --> LongValue["Long"]
```

Sources: [DateScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DateScalarConfig.java), [InstantScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/InstantScalarConfig.java), [JsonScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/JsonScalarConfig.java), and [LongScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/LongScalarConfig.java)

## Runtime Integration

Api Config sits at the boundary between the API service core and shared infrastructure:

- API controllers consume MVC authentication resolution and the shared `RestTemplate`.
- GraphQL data fetchers consume DGS scalar registration and principal resolution.
- Authentication and authorization depend on the gateway security import and shared `AuthPrincipal` types.
- OAuth flows consume the client created or synchronized by `DataInitializer`.
- API services that persist or audit OAuth state use the repository and audit abstractions injected into the initializer.

```mermaid
flowchart TD
    ApiConfig["Api Config"] --> Controllers["API Controllers"]
    ApiConfig --> Fetchers["GraphQL Data Fetchers"]
    ApiConfig --> Services["API Services"]
    Controllers --> AuthPrincipal["Authenticated Principal"]
    Fetchers --> AuthPrincipal
    Services --> OAuthState["OAuth Client State"]
    ApiConfig --> SharedSecurity["Shared Security Libraries"]
    ApiConfig --> SharedData["Shared Data Repositories"]
    ApiConfig --> Dgs["Netflix DGS"]
    ApiConfig --> Spring["Spring Framework"]
```

## Operational Considerations

### Startup Ordering

The OAuth initializer runs as a Spring `CommandLineRunner`. Application startup therefore depends on the availability of the OAuth client repository and its backing data store. A failure in repository access can prevent normal startup or leave OAuth client state unsynchronized, depending on the surrounding Spring error handling.

### Secret Management

Provide `oauth.client.default.secret` through a secret-management mechanism rather than committing it to source control. The initializer updates the persisted secret when the configured value changes, so rotating the property changes the default client's stored credential on the next startup.

### GraphQL Input Validation

Date and instant inputs are deliberately strict. Clients must send correctly formatted strings. JSON inline literals are deliberately unsupported, so clients should use GraphQL variables for structured JSON values.

### Security Context Boundaries

The DGS resolver copies only JWT-based authentication into GraphQL context. Code that relies on `@AuthenticationPrincipal AuthPrincipal` should be covered by authentication and authorization tests for both authenticated and unauthenticated requests.

## Testing Guidance

Tests for Api Config should verify behavior at the integration boundaries rather than only bean existence:

- Confirm that the password encoder can encode and match a password.
- Confirm that MVC registers the authentication principal resolver.
- Confirm that a JWT authentication produces a GraphQL `AuthPrincipal` context value.
- Confirm that a non-JWT authentication does not produce a GraphQL principal value.
- Confirm that OAuth client creation assigns the expected grant types and scopes.
- Confirm that an unchanged OAuth client is not unnecessarily saved.
- Confirm that a changed OAuth secret is audited and persisted.
- Confirm valid and invalid values for every custom scalar across serialization, variables, and literals.
- Confirm that `JSON` inline literals are rejected.
- Confirm that large `Long` values round-trip without 32-bit truncation.
- Confirm that the shared `RestTemplate` is available in the application context.
- Confirm that gateway authentication configuration is imported.

## Source Files

- [ApiApplicationConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/ApiApplicationConfig.java)
- [AuthenticationConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/AuthenticationConfig.java)
- [DataInitializer.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DataInitializer.java)
- [DateScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DateScalarConfig.java)
- [DgsAuthPrincipalArgumentResolver.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DgsAuthPrincipalArgumentResolver.java)
- [InstantScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/InstantScalarConfig.java)
- [JsonScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/JsonScalarConfig.java)
- [LongScalarConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/LongScalarConfig.java)
- [RestTemplateConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/RestTemplateConfig.java)
- [SecurityConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/SecurityConfig.java)
