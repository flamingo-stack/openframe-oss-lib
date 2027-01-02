# Api Tenant

The Api Tenant module provides request-scoped tenant-domain resolution for the API service. Its sole component, `GatewayTenantDomainProvider`, reads the tenant domain that the shared gateway places on an HTTP request and exposes it through the `RequestTenantDomainProvider` contract.

The module is intentionally small: it adapts servlet request context to the tenant-resolution service layer while remaining safe for execution outside an HTTP request, including scheduled jobs, NATS consumers, actuator probes, and local runs.

## Module Scope

| Area | Responsibility |
| --- | --- |
| Tenant resolution | Supplies the current tenant domain when the request was processed by the shared gateway |
| Request integration | Reads the gateway-generated `X-Tenant-Domain` HTTP header through Spring request context |
| Non-request behavior | Returns an empty result when no servlet request is available |
| Fallback cooperation | Allows the tenant service to resolve from the tenant record when the provider has no request value |

The module contains one core component:

- `GatewayTenantDomainProvider` — Spring component that implements `RequestTenantDomainProvider`.

## Architectural Position

Api Tenant sits between the HTTP boundary and the tenant service layer. The gateway owns tenant identification from the incoming host, while Api Tenant makes that result available to downstream tenant-aware services without coupling those services directly to servlet APIs.

```mermaid
flowchart LR
    Client["HTTP Client"] --> Gateway["Shared Gateway"]
    Gateway -->|"Resolve request Host"| TenantDomain["Tenant Domain"]
    Gateway -->|"Inject X-Tenant-Domain"| ApiService["API Service"]
    ApiService --> Provider["GatewayTenantDomainProvider"]
    Provider --> Contract["RequestTenantDomainProvider"]
    Contract --> TenantService["Tenant Domain Service"]
    TenantService --> TenantRecord["Tenant Record"]
```

### Boundary Responsibilities

1. The client sends a request with its normal HTTP host.
2. The shared gateway resolves that host against the tenant-domain mapping.
3. The gateway removes any inbound `X-Tenant-Domain` header and injects the value it resolved.
4. `GatewayTenantDomainProvider` reads the injected value from the current servlet request.
5. The tenant service consumes the provider contract and can use its own tenant-record fallback when the request has no gateway-derived value.

The header is treated as trustworthy within this design because the gateway strips the client-supplied header before adding its own value. Api Tenant does not independently trust arbitrary client input; it trusts the gateway-enforced request boundary described by the component contract.

## Component Design

### Gateway Tenant Domain Provider

`GatewayTenantDomainProvider` is a Spring `@Component` implementing `RequestTenantDomainProvider`.

Its public operation is:

- `currentTenantDomain()` — returns an `Optional<String>` containing the current request's tenant domain, or an empty optional when the current execution has no servlet request or the header is absent.

The provider uses the following Spring APIs:

- `RequestContextHolder.getRequestAttributes()` to obtain request-scoped attributes.
- `ServletRequestAttributes` to verify that the current context represents an HTTP servlet request.
- `HttpServletRequest.getHeader(...)` to read `X-Tenant-Domain`.

The header name is centralized in the package-private constant `TENANT_DOMAIN_HEADER`, reducing the risk of spelling differences between the provider and its tests or related code.

```mermaid
classDiagram
    class RequestTenantDomainProvider {
        <<interface>>
        +currentTenantDomain() Optional~String~
    }
    class GatewayTenantDomainProvider {
        -TENANT_DOMAIN_HEADER String
        +currentTenantDomain() Optional~String~
    }
    class RequestContextHolder {
        +getRequestAttributes() RequestAttributes
    }
    class ServletRequestAttributes {
        +getRequest() HttpServletRequest
    }
    class HttpServletRequest {
        +getHeader(name) String
    }
    GatewayTenantDomainProvider ..|> RequestTenantDomainProvider
    GatewayTenantDomainProvider ..> RequestContextHolder
    GatewayTenantDomainProvider ..> ServletRequestAttributes
    ServletRequestAttributes --> HttpServletRequest
```

## Resolution Algorithm

The provider follows a deliberately narrow decision path:

1. Read the current `RequestAttributes` from `RequestContextHolder`.
2. Check whether the attributes are a `ServletRequestAttributes` instance.
3. Return `Optional.empty()` if the execution is not associated with a servlet request.
4. Otherwise, read the `X-Tenant-Domain` header.
5. Convert the nullable header value into an `Optional` with `Optional.ofNullable(...)`.

```mermaid
flowchart TD
    Start["currentTenantDomain called"] --> Attributes["Read RequestAttributes"]
    Attributes --> ServletCheck{"Servlet request context?"}
    ServletCheck -->|"No"| EmptyContext["Return Optional.empty"]
    ServletCheck -->|"Yes"| ReadHeader["Read X-Tenant-Domain header"]
    ReadHeader --> HeaderCheck{"Header present?"}
    HeaderCheck -->|"No"| EmptyHeader["Return Optional.empty"]
    HeaderCheck -->|"Yes"| Domain["Return tenant domain"]
```

This algorithm avoids unsafe casts and avoids exposing `null` to callers. It also makes the provider usable in both web and non-web execution paths.

## Request Flow

The expected web request flow begins with tenant identification at the gateway and ends with tenant-aware service processing.

```mermaid
sequenceDiagram
    participant Client as HTTP Client
    participant Gateway as Shared Gateway
    participant Api as API Service
    participant Provider as GatewayTenantDomainProvider
    participant Service as Tenant Domain Service
    Client->>Gateway: Send request with Host
    Gateway->>Gateway: Resolve Host to tenant domain
    Gateway->>Gateway: Remove inbound X-Tenant-Domain
    Gateway->>Api: Forward request with gateway header
    Api->>Provider: Request currentTenantDomain
    Provider->>Provider: Read servlet request context
    Provider->>Provider: Read X-Tenant-Domain
    Provider-->>Service: Optional tenant domain
    Service-->>Api: Continue tenant-aware processing
    Api-->>Client: Return API response
```

## Non-HTTP Execution Flow

Api Tenant also participates in application paths that do not have a servlet request. This includes scheduled work, NATS consumers, actuator probes, and local executions that bypass the shared gateway.

```mermaid
flowchart TD
    Background["Background or local execution"] --> Provider["GatewayTenantDomainProvider"]
    Provider --> Context["RequestContextHolder"]
    Context --> RequestCheck{"Servlet request available?"}
    RequestCheck -->|"No"| Empty["Return Optional.empty"]
    Empty --> Fallback["Tenant service uses tenant-record fallback"]
    RequestCheck -->|"Yes"| Header["Read gateway header"]
```

Returning an empty optional is not an error by itself. It signals that this provider cannot derive a tenant from the current execution context, allowing the tenant service's fallback policy to apply.

## Security And Trust Model

The tenant domain is a security-sensitive routing value. The module relies on the following boundary assumptions:

- The shared gateway owns the mapping from request `Host` to `tenants.domain`.
- The shared gateway removes any inbound `X-Tenant-Domain` header before injecting its resolved value.
- The header value therefore represents the gateway's resolution rather than an arbitrary client assertion.
- Requests that do not pass through the gateway are not given special treatment by this provider; they produce an empty optional.
- Downstream tenant services remain responsible for applying tenant scope and validating the resolved domain against tenant data.

`GatewayTenantDomainProvider` does not parse, normalize, or look up domains. Keeping those responsibilities outside the adapter prevents duplicate tenant-resolution rules and preserves a single gateway-to-service contract.

## Configuration And Runtime Behavior

The component has no module-specific configuration properties, constructor arguments, or external clients. It is discovered through Spring component scanning and reads request state at call time rather than caching tenant data.

| Condition | Provider result | Expected consumer behavior |
| --- | --- | --- |
| Gateway request with `X-Tenant-Domain` | `Optional` containing the header value | Use the gateway-resolved tenant domain |
| Gateway request without the header | Empty `Optional` | Apply the tenant service fallback or reject according to service policy |
| Scheduled or asynchronous work | Empty `Optional` | Resolve from explicit context or tenant records |
| NATS consumer execution | Empty `Optional` | Do not assume servlet request state exists |
| Actuator probe or local request bypassing gateway | Usually empty `Optional` | Use non-gateway tenant resolution behavior |

Because the provider does not retain state, tenant values cannot leak between requests through provider fields. Each invocation observes only the current `RequestContextHolder` state.

## Error Handling And Edge Cases

- A non-servlet `RequestAttributes` implementation is handled as an absent request, not as a type error.
- A missing header is represented as `Optional.empty()`.
- A present header is returned as-is; validation and domain-record matching belong to the consuming tenant service.
- No exception is intentionally raised for background execution without request context.
- The provider does not attempt to create a request context for asynchronous work.

## Testing Considerations

Tests for this module should focus on the contract boundary rather than servlet implementation details alone. The important cases are:

1. A servlet request containing `X-Tenant-Domain` returns that exact value.
2. A servlet request without the header returns an empty optional.
3. No request attributes returns an empty optional.
4. Non-servlet request attributes return an empty optional.
5. Request state is cleared after each test so one test cannot influence another.
6. The provider does not retain a tenant value after the request context changes.

A useful test setup should install and remove request attributes around each case, then verify the optional result. This mirrors the production behavior in which the provider is evaluated per invocation.

## Integration With Api Service Core

Api Tenant is a focused adapter inside Api Service Core. The surrounding Api Service Core module contains the API configuration, controllers, GraphQL data fetchers, data loaders, DTOs, security helpers, and service implementations that consume tenant-aware behavior.

The provider should remain separate from:

- Controllers, which handle transport-level requests.
- Data fetchers, which resolve API query and mutation fields.
- Data loaders, which batch related entity lookups.
- Security helpers, which enforce authorization and access areas.
- Repository implementations, which persist tenant-scoped records.

This separation lets those layers depend on the `RequestTenantDomainProvider` abstraction instead of directly accessing `RequestContextHolder` or servlet APIs.

## Source Reference

The implementation is located at [`GatewayTenantDomainProvider.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/tenant/GatewayTenantDomainProvider.java).

## Summary

Api Tenant provides a small but important request-boundary integration. `GatewayTenantDomainProvider` reads the gateway-controlled `X-Tenant-Domain` header when a servlet request exists and returns an empty optional everywhere else. This design keeps tenant resolution explicit, prevents null propagation, supports background execution, and allows the tenant service to apply its documented record-based fallback behavior.
