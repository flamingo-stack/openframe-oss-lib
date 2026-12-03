# Api Tenant

The Api Tenant module provides the HTTP-request boundary for tenant resolution in the OpenFrame API service. It contains one Spring component, `GatewayTenantDomainProvider`, which reads the tenant domain placed on the current request by the shared gateway and exposes it through the `RequestTenantDomainProvider` contract.

The module is intentionally small: it does not resolve hostnames, query tenant storage, or make network calls. Its responsibility is to safely bridge gateway metadata into application-level tenant resolution. The published Maven artifact that contains this code is `com.openframe.oss:openframe-api-service-core`, version `7.3.41`.

## Responsibilities

Api Tenant is responsible for:

- Reading the `X-Tenant-Domain` request header.
- Accessing request state through Spring's `RequestContextHolder`.
- Restricting header access to servlet-backed HTTP requests.
- Returning the result as `Optional<String>` through `RequestTenantDomainProvider`.
- Returning an empty result when no servlet request is active or when the header is absent.

Api Tenant is not responsible for:

- Authenticating the caller.
- Validating that a tenant record exists.
- Deriving a tenant domain from the `Host` header.
- Persisting tenant information.
- Handling scheduled jobs or NATS message consumers directly.

## Architecture Overview

`GatewayTenantDomainProvider` sits between the request context managed by Spring and the tenant service that consumes the provider abstraction. The shared gateway is the authority that resolves the incoming host and stamps the trusted tenant domain onto the request.

```mermaid
flowchart LR
    Client["HTTP Client"] --> Gateway["Shared Gateway"]
    Gateway -->|"X-Tenant-Domain"| Api["API Service"]
    Api --> Provider["GatewayTenantDomainProvider"]
    Provider --> Contract["RequestTenantDomainProvider"]
    Contract --> TenantService["Tenant Domain Service"]
    TenantService --> TenantRecord["Tenant Record"]
```

The provider is registered with Spring through `@Component`. Consumers depend on `RequestTenantDomainProvider`, rather than on the concrete provider, which keeps tenant resolution decoupled from the servlet request implementation.

## Core Component

### Gateway Tenant Domain Provider

`GatewayTenantDomainProvider` implements `RequestTenantDomainProvider` and exposes one operation:

```java
Optional<String> currentTenantDomain()
```

The implementation follows this sequence:

1. Obtain the current request attributes from `RequestContextHolder`.
2. Check whether the attributes are `ServletRequestAttributes`.
3. Return `Optional.empty()` when execution is outside a servlet request.
4. Read the `X-Tenant-Domain` header from the servlet request.
5. Wrap the header value with `Optional.ofNullable`, producing an empty result when the header is missing.

The source is available in [`GatewayTenantDomainProvider.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/tenant/GatewayTenantDomainProvider.java).

## Request Resolution Flow

```mermaid
sequenceDiagram
    participant Client as HTTP Client
    participant Gateway as Shared Gateway
    participant Request as API Request Context
    participant Provider as GatewayTenantDomainProvider
    participant Service as Tenant Domain Service

    Client->>Gateway: Send request with host
    Gateway->>Gateway: Resolve host to tenant domain
    Gateway->>Request: Inject X-Tenant-Domain
    Request->>Provider: currentTenantDomain()
    Provider->>Request: Read servlet request attributes
    Request-->>Provider: Header value or missing value
    Provider-->>Service: Optional tenant domain
```

The gateway's header-handling contract is important. According to the provider's implementation contract, the shared gateway removes any inbound value for this header before injecting its own value. This prevents a client from selecting an arbitrary tenant by supplying the header directly.

## Execution Contexts

The provider behaves differently depending on where application code runs.

```mermaid
flowchart TD
    Start["Tenant domain requested"] --> Attributes["Read current request attributes"]
    Attributes --> Servlet{{"Servlet request available?"}}
    Servlet -->|"Yes"| Header["Read X-Tenant-Domain"]
    Servlet -->|"No"| Empty["Return Optional.empty()"]
    Header --> Present{{"Header present?"}}
    Present -->|"Yes"| Domain["Return tenant domain"]
    Present -->|"No"| Empty
```

### HTTP Requests Through the Gateway

For a normal API request that passed through the shared gateway, the provider returns the gateway-resolved tenant domain. The application can then use the domain to locate or validate the corresponding tenant record.

### Requests Without the Gateway

Actuator probes, local runs, and other requests that did not pass through the gateway may not contain the header. The provider returns an empty `Optional` rather than guessing a tenant.

### Scheduled Work and NATS Consumers

Scheduled jobs and NATS consumers do not have servlet request attributes. The provider therefore returns an empty `Optional` in those contexts. The surrounding tenant-resolution flow must use its non-request fallback, such as the tenant record or job-specific context, where applicable.

## Dependency Relationships

The module has a narrow dependency surface:

| Dependency | Role |
| --- | --- |
| `RequestTenantDomainProvider` | Application-facing abstraction implemented by the provider |
| `RequestContextHolder` | Spring access point for the current request context |
| `ServletRequestAttributes` | Servlet-specific request adapter used to read headers |
| `@Component` | Registers the provider as a Spring-managed bean |
| `Optional` | Represents a present or absent tenant domain without returning `null` |

```mermaid
flowchart TD
    Spring["Spring Web Request Context"] --> RequestContext["RequestContextHolder"]
    RequestContext --> ServletAttributes["ServletRequestAttributes"]
    ServletAttributes --> Provider["GatewayTenantDomainProvider"]
    Provider --> Interface["RequestTenantDomainProvider"]
    Interface --> Consumers["Tenant Resolution Consumers"]
```

The provider does not directly depend on a repository, database client, gateway client, or tenant configuration store. Those concerns belong to the consumers of the provider contract and the broader API service layers.

## Security Boundary

The tenant header is treated as gateway-derived metadata, not as user-controlled input. The trust model depends on the shared gateway performing both operations consistently:

1. Remove an incoming `X-Tenant-Domain` header.
2. Resolve the request host against the gateway's tenant-domain configuration.
3. Inject the resolved value into the forwarded request.

Api Tenant itself does not authenticate the gateway or independently verify the header. Deployments must therefore preserve the network boundary that prevents clients from bypassing the gateway and sending requests directly to the API service with a forged header.

An absent header is handled safely: the provider returns an empty `Optional`, allowing the caller to apply its documented fallback or reject the request according to the surrounding security policy.

## Error And Absence Handling

The implementation uses absence rather than exceptions for expected context gaps:

- No request attributes: `Optional.empty()`.
- Request attributes are not servlet attributes: `Optional.empty()`.
- Servlet request exists but the header is absent: `Optional.empty()`.
- Header exists: `Optional` containing the header value.

No tenant lookup occurs inside the provider, so storage failures and tenant-record validation errors are outside this module's responsibility.

## Integration Considerations

When integrating Api Tenant into an API service:

- Ensure the provider's Spring component scan includes `com.openframe.api.tenant`.
- Inject `RequestTenantDomainProvider` rather than coupling consumers to `GatewayTenantDomainProvider`.
- Preserve the gateway's header sanitization and injection behavior.
- Treat an empty result as a meaningful state, especially for local, probe, scheduled, and message-driven execution.
- Keep tenant-record lookup and authorization checks in the appropriate service layer.
- Do not use the provider as a replacement for authentication or authorization.

## Testing Guidance

Tests for this module should cover the observable contract of `currentTenantDomain()`:

| Scenario | Expected result |
| --- | --- |
| Servlet request with `X-Tenant-Domain` | `Optional` containing the header value |
| Servlet request without the header | `Optional.empty()` |
| No request context | `Optional.empty()` |
| Non-servlet request attributes | `Optional.empty()` |

A focused test can set and clear the request context around each case. Tests should also verify cleanup so one test's request attributes cannot leak into another test or into unrelated execution.

## Operational Notes

Api Tenant has no scheduled work, persistent state, background thread, or outbound network operation. Its runtime behavior is limited to reading request-scoped state. Observability for tenant-resolution failures should therefore be implemented by the consuming service, which has the context needed to decide whether an absent domain is expected or should be rejected.

## Summary

Api Tenant is a small adapter with a precise boundary: it exposes the shared gateway's resolved tenant domain to the API service when a servlet request is available. It returns an empty result outside that context, leaving fallback resolution and tenant authorization to higher-level services. This design keeps gateway trust handling, request access, tenant lookup, and authorization separate while supporting both HTTP and non-HTTP execution paths.
