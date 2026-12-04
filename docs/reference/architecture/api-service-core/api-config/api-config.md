# Api Config

The Api Config module provides the Spring Boot and Netflix DGS configuration that supports the OpenFrame API service. It establishes application-wide beans, MVC and GraphQL argument resolution, custom GraphQL scalars, OAuth client initialization, outbound HTTP access, and gateway-backed security.

The module is part of the `openframe-api-service-core` Maven artifact. Its configuration is consumed by the API controllers, GraphQL data fetchers, service layer, and data repositories that run in the same Spring application context.

## Responsibilities

Api Config has six primary responsibilities:

- Register shared application beans, including password encoding and `RestTemplate`.
- Bridge authenticated principals into both Spring MVC controllers and DGS GraphQL data fetchers.
- Register GraphQL scalars for dates, instants, JSON values, and 64-bit integers.
- Create or reconcile the default OAuth client when the application starts.
- Import gateway authentication and security configuration.
- Provide the integration boundary between API startup and audit-aware persistence.

## Architecture Overview

The module is configuration-oriented rather than request-oriented. Most classes are discovered by Spring through `@Configuration` or `@Component`; DGS discovers the scalar and GraphQL argument resolver components when it builds the GraphQL runtime.

```mermaid
flowchart TD
    Application["Spring Boot API Application"] --> Config["Api Config Module"]
    Config --> Beans["Application Beans"]
    Config --> Security["Gateway Security"]
    Config --> MVC["Spring MVC Argument Resolution"]
    Config --> GraphQL["DGS GraphQL Runtime"]
    Config --> Startup["Startup Initialization"]
    Beans --> Password["BCrypt Password Encoder"]
    Beans --> HTTP["RestTemplate"]
    Security --> Principal["Authenticated Principal"]
    MVC --> Principal
    GraphQL --> Principal
    GraphQL --> Scalars["Date, Instant, JSON, Long"]
    Startup --> OAuth["Default OAuth Client"]
    OAuth --> Repository["OAuth Client Repository"]
    OAuth --> Audit["Audit Runner"]
```

## Component Groups

### Application Beans

- [`ApiApplicationConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/ApiApplicationConfig.java) registers a `PasswordEncoder` backed by `BCryptPasswordEncoder`. Services can inject the interface without coupling themselves to a concrete hashing implementation.
- [`RestTemplateConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/RestTemplateConfig.java) exposes a default Spring `RestTemplate` for synchronous outbound HTTP calls.

### Authentication And Security

- [`SecurityConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/SecurityConfig.java) imports `GatewayAuthSecurityConfig`, delegating gateway authentication setup to the gateway-auth library.
- [`AuthenticationConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/AuthenticationConfig.java) registers the MVC `AuthPrincipalArgumentResolver`. REST handlers can therefore declare an `@AuthenticationPrincipal AuthPrincipal` parameter.
- [`DgsAuthPrincipalArgumentResolver`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DgsAuthPrincipalArgumentResolver.java) provides the equivalent behavior for DGS data fetchers. It reads the current Spring Security context and converts a JWT into the shared `AuthPrincipal` type.

### GraphQL Scalars

The scalar components define the wire-level conversion rules used by the GraphQL schema:

- [`DateScalarConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DateScalarConfig.java) maps `yyyy-MM-dd` strings to `LocalDate` and rejects invalid formats.
- [`InstantScalarConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/InstantScalarConfig.java) maps ISO-8601 strings to `Instant` values and serializes them with `Instant.toString()`.
- [`JsonScalarConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/JsonScalarConfig.java) passes already-coerced JSON-compatible values through unchanged. It intentionally rejects GraphQL AST literals as arguments.
- [`LongScalarConfig`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/LongScalarConfig.java) supports 64-bit values, including numeric and string input, for values such as large file sizes.

### Startup Data Initialization

[`DataInitializer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/config/DataInitializer.java) contributes a `CommandLineRunner` that reconciles the configured default OAuth client after the application starts. It reads the client identifier and secret from the Spring environment, looks up the client by identifier, and then either updates the secret or creates the client.

The initialization is audit-aware. Creation and secret changes run through `AuditedMethodRunner` with the `PLATFORM_OAUTH_CLIENT_REGISTER` action, so the resulting data mutation is represented in the platform audit stream.

## Request And Authentication Flow

REST and GraphQL requests use separate framework extension points but converge on the same principal model.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Gateway as "Gateway Security"
    participant Context as "Security Context"
    participant Resolver as "MVC or DGS Resolver"
    participant Handler as "Controller or Data Fetcher"

    Client->>Gateway: Send request with bearer token
    Gateway->>Context: Store JWT authentication
    Context->>Resolver: Resolve authenticated parameter
    Resolver->>Resolver: Convert JWT to AuthPrincipal
    Resolver->>Handler: Supply AuthPrincipal or null
    Handler->>Client: Return API response
```

### MVC Resolution

`AuthenticationConfig` adds `AuthPrincipalArgumentResolver` to the Spring MVC resolver list. This supports REST controller method parameters annotated with `@AuthenticationPrincipal` and typed as `AuthPrincipal`.

### GraphQL Resolution

DGS invokes `DgsAuthPrincipalArgumentResolver` for parameters that satisfy both conditions:

1. The parameter has `@AuthenticationPrincipal`.
2. The parameter type is assignable to `AuthPrincipal`.

When the current authentication is a `JwtAuthenticationToken`, the resolver calls `AuthPrincipal.fromJwt(...)`. For unauthenticated requests or authentication types that are not JWT-based, it returns `null`. GraphQL data fetchers are responsible for applying the appropriate authorization or unauthenticated-request behavior.

## GraphQL Scalar Behavior

All four scalar classes are registered with DGS using `@DgsScalar` and exposed as Spring components. They implement the three GraphQL coercion operations: serialization of resolver results, parsing variable values, and parsing inline literals.

| Scalar | Java Type | Serialization | Variable Input | Literal Input |
| --- | --- | --- | --- | --- |
| `Date` | `LocalDate` | `yyyy-MM-dd` | String in `yyyy-MM-dd` format | String literal in `yyyy-MM-dd` format |
| `Instant` | `Instant` | ISO-8601 via `Instant.toString()` | ISO-8601 string | ISO-8601 string literal |
| `JSON` | `Object` | Pass-through | Pass-through | Rejected |
| `Long` | `Long` | Long or any `Number` converted to long | Long, `Number`, or numeric string | GraphQL integer or numeric string |

Invalid inputs produce the corresponding GraphQL coercion exception. This causes schema-bound validation failures to be reported at the GraphQL boundary instead of leaking parsing errors into application services.

### Date And Instant Validation

`DateScalarConfig` uses a fixed `DateTimeFormatter` with the `yyyy-MM-dd` pattern. Both variables and literals must be strings that can be parsed as `LocalDate` using that formatter.

`InstantScalarConfig` delegates parsing to `Instant.parse`, which requires an ISO-8601 instant representation. Serialization returns the canonical Java instant string.

### JSON Input Limitation

`JsonScalarConfig` accepts values that have already been coerced by the GraphQL runtime, but its `parseLiteral` implementation always throws `CoercingParseLiteralException`. Callers should provide JSON through variables rather than inline GraphQL literals.

### Long Conversion

`LongScalarConfig` accepts more than GraphQL's normal 32-bit integer range. Numeric values are converted using `Number.longValue()`, while strings are parsed with `Long.parseLong`. Inline integer and string literals are supported. Inputs outside the Java `long` range or with invalid numeric syntax are rejected.

## OAuth Client Initialization Flow

At startup, `DataInitializer` reads:

- `oauth.client.default.id`
- `oauth.client.default.secret`

It then follows an idempotent reconciliation path:

```mermaid
flowchart TD
    Start["Application Startup"] --> Read["Read OAuth Client Properties"]
    Read --> Lookup["Find Client by Client ID"]
    Lookup --> Exists{{"Client Exists?"}}
    Exists -->|"No"| Create["Create Client with Password and Refresh Token Grants"]
    Exists -->|"Yes"| Compare["Compare Stored and Configured Secret"]
    Compare --> Same{{"Secret Matches?"}}
    Same -->|"Yes"| Noop["Log Existing Correct Configuration"]
    Same -->|"No"| Update["Update Client Secret"]
    Create --> Audit["Run Audited Persistence"]
    Update --> Audit
    Audit --> Complete["Initialization Complete"]
    Noop --> Complete
```

New clients receive the `password` and `refresh_token` grant types and `read` and `write` scopes. Existing clients are not rewritten when the configured secret is unchanged. When a secret changes, only the secret is updated.

The initializer logs the client identifier and the secret length for diagnostics, but does not log the secret value itself. The configured secret is nevertheless security-sensitive and should be supplied through protected environment or secret-management configuration.

## Dependency Boundaries

Api Config coordinates several libraries and modules without owning their implementations:

- Spring Boot and Spring MVC provide configuration discovery, bean lifecycle management, command-line startup hooks, and argument resolution.
- Spring Security provides the security context, `AuthenticationPrincipal`, and JWT authentication types.
- The OpenFrame security library supplies `AuthPrincipal` and the MVC authentication resolver.
- The gateway-auth library supplies `GatewayAuthSecurityConfig`, imported by `SecurityConfig`.
- Netflix DGS and GraphQL Java provide scalar registration, coercion contracts, and data-fetching integration.
- OpenFrame audit components provide `AuditCall` and `AuditedMethodRunner`.
- OpenFrame data components provide `OAuthClient`, `OAuthClientRepository`, and the OAuth audit action.

The module does not define REST endpoints, GraphQL data fetchers, persistence repositories, or security policy rules itself. Those concerns are implemented by neighboring components in `openframe-api-service-core` and the libraries imported above.

## Operational Considerations

### Configuration

The default OAuth client properties must be available when the application starts. Missing values can result in an invalid client initialization attempt, so deployment configuration should validate both properties before startup.

### Security

Use the gateway security configuration as the source of authentication behavior. Do not bypass the security context by constructing principals in controllers or data fetchers. GraphQL handlers should account for the resolver's nullable result for unauthenticated or non-JWT requests.

### Compatibility

Changes to scalar names or coercion rules affect the GraphQL schema contract. In particular, clients using inline JSON literals will not work with the current `JSON` scalar behavior, and clients must preserve the documented date, instant, and long formats.

### Testing Focus

Tests for this module should cover:

- BCrypt encoder bean availability and password verification.
- MVC and DGS principal resolution for JWT and unauthenticated contexts.
- Valid and invalid values for every GraphQL scalar operation.
- OAuth client creation, no-op reconciliation, and secret update paths.
- Audit invocation for OAuth client creation and secret changes.
- Registration of the gateway security configuration and `RestTemplate` bean.

## Summary

Api Config is the API service's framework integration layer. It makes security principals available consistently across REST and GraphQL, defines the scalar formats used at the GraphQL boundary, supplies shared infrastructure beans, and performs audited OAuth client bootstrapping. Its behavior is concentrated at application startup and request-framework boundaries, allowing controllers, data fetchers, and services to use stable application-level contracts.