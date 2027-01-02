# Forwarded Headers

The Forwarded Headers module provides the extension point used to add proxy- or gateway-derived headers to outbound OAuth-related requests. Its default implementation, `NoopForwardedHeadersContributor`, intentionally makes no changes. This gives the security OAuth module a safe baseline while allowing an application to supply a deployment-specific contributor when forwarded headers are required.

The module is small, but it sits at an important trust boundary: forwarded headers can influence how downstream services reconstruct the original request, including its scheme, host, port, or client context. The default behavior therefore avoids trusting or synthesizing any such values unless an application explicitly configures an alternative implementation.

## Module Scope

Forwarded Headers contains one concrete component and relies on one contract:

- `ForwardedHeadersContributor` defines the outbound-header contribution operation.
- `NoopForwardedHeadersContributor` is the default Spring component and performs no work.

The contributor receives a mutable `HttpHeaders` instance and the current inbound `ServerHttpRequest`. The request may be `null`, so implementations must not assume that an inbound request is always available. The contract also requires implementations to be idempotent: repeating the contribution operation must not continually append or otherwise corrupt header values.

## Architecture Overview

The module uses dependency injection to separate the outbound-header policy from the code that creates or sends an outbound request. Applications can replace the default policy with a custom bean without changing the consuming OAuth flow.

```mermaid
flowchart LR
    InboundRequest["Inbound Server HTTP Request"] --> OAuthFlow["OAuth Outbound Request Flow"]
    OAuthFlow --> HeaderContract["Forwarded Headers Contributor"]
    HeaderContract --> HeaderSet["Mutable HTTP Headers"]
    HeaderSet --> Downstream["Downstream OAuth Service"]
    DefaultPolicy["Noop Forwarded Headers Contributor"] -.-> HeaderContract
    CustomPolicy["Application Forwarded Headers Contributor"] -.-> HeaderContract
```

At runtime, the consumer depends on the `ForwardedHeadersContributor` interface rather than on `NoopForwardedHeadersContributor`. Spring selects the default only when no other contributor is available.

## Core Components

### Forwarded Headers Contributor

`ForwardedHeadersContributor` is the module's extension contract. Its `contribute` operation has two inputs:

- `HttpHeaders headers`: mutable headers for the outbound request.
- `ServerHttpRequest request`: the current inbound request, which may be absent.

The interface documentation establishes two behavioral requirements:

1. Implementations should contribute headers to the outbound request.
2. Implementations should be idempotent.

The contract does not prescribe a specific header name, value format, proxy topology, or trust policy. Those decisions belong to the application or deployment-specific implementation.

### Noop Forwarded Headers Contributor

`NoopForwardedHeadersContributor` is a Spring-managed component implementing `ForwardedHeadersContributor`. Its `contribute` method has an empty body, so it leaves the supplied headers unchanged regardless of whether an inbound request is present.

The class is annotated with:

- `@Component`, making it eligible for component scanning.
- `@Primary`, making it the preferred candidate when it is registered.
- `@ConditionalOnMissingBean(value = ForwardedHeadersContributor.class, ignored = NoopForwardedHeadersContributor.class)`, making registration conditional on the absence of another contributor while ignoring the no-op bean itself.

Together, these annotations establish the default-and-override model. The no-op implementation is available for ordinary deployments, while a custom `ForwardedHeadersContributor` can provide explicit behavior when the application is behind a trusted reverse proxy or gateway.

## Bean Selection And Override Behavior

The bean-selection process is intentionally conservative:

```mermaid
flowchart TD
    Start["Application Context Starts"] --> Search["Search For Forwarded Headers Contributor"]
    Search --> Existing{{"Custom Contributor Present?"}}
    Existing -->|"Yes"| UseCustom["Use Application Contributor"]
    Existing -->|"No"| RegisterDefault["Register Noop Contributor"]
    RegisterDefault --> UseDefault["Outbound Headers Remain Unchanged"]
    UseCustom --> ApplyPolicy["Apply Deployment-Specific Header Policy"]
```

A custom implementation should be registered as a Spring bean implementing `ForwardedHeadersContributor`. The conditional annotation is designed to prevent the no-op implementation from competing with that custom policy. Because the no-op component is also marked primary, it remains a stable default in contexts where no override exists.

## Request And Header Flow

The normal execution path is intentionally simple:

```mermaid
sequenceDiagram
    participant OAuth as OAuth Flow
    participant Contributor as Forwarded Headers Contributor
    participant Headers as Outbound Headers
    participant Service as Downstream Service
    OAuth->>Headers: Create mutable headers
    OAuth->>Contributor: contribute(headers, request)
    alt Default contributor selected
        Contributor->>Headers: Make no changes
    else Custom contributor selected
        Contributor->>Headers: Add trusted forwarded metadata
    end
    OAuth->>Service: Send outbound request with resulting headers
```

The module does not itself construct the outbound request, inspect proxy configuration, or validate forwarded values. It only supplies the contribution point used by the surrounding OAuth implementation.

## Default Behavior

With the default contributor active:

- No forwarded header is added.
- Existing headers are not modified by this module.
- A `null` inbound request is accepted because the method performs no request access.
- Repeated calls have no effect, satisfying idempotency.
- The application does not implicitly trust headers supplied by an upstream proxy.

This is a fail-closed default for deployments where proxy topology and trusted-hop configuration are not known to the library.

## Customization Guidance

Use a custom contributor when the deployment requires outbound requests to preserve selected information from the original request. A custom implementation should:

1. Read only the request attributes that the deployment explicitly trusts.
2. Handle a `null` request without throwing an exception.
3. Set or replace values deterministically rather than appending duplicates on repeated calls.
4. Avoid forwarding user-controlled values unless they have been validated against the deployment's proxy and trust model.
5. Keep the policy narrow: contribute only the headers required by the downstream service.
6. Register the implementation as a Spring bean so it can replace the default contributor.

The module does not define a configuration property for enabling individual headers. Header policy is expressed through the selected implementation, which keeps security-sensitive trust decisions in application code rather than applying a universal default.

## Idempotency And Safety

Idempotency matters because an outbound request-building path may invoke the contributor more than once, for example during retries, request decoration, or layered client setup. An implementation is idempotent when applying it repeatedly produces the same effective header state as applying it once.

A safe implementation should distinguish between:

- **Replacement semantics**, where a controlled value is set for a header; and
- **Append semantics**, where multiple values are intentionally allowed by the protocol and the deployment policy.

Forwarded metadata is security-sensitive. A contributor should not blindly copy an inbound `Forwarded`, `X-Forwarded-For`, `X-Forwarded-Host`, `X-Forwarded-Port`, or `X-Forwarded-Proto` value merely because it exists. The correct behavior depends on which component is trusted to establish that value and whether the request has crossed a trusted proxy boundary.

## Integration Boundaries

Forwarded Headers belongs to the `security-oauth` area of OpenFrame OSS Library. Its immediate boundary is the OAuth request flow that invokes the contributor. It does not own:

- OAuth authorization-code processing.
- Redirect-target resolution.
- Development OAuth ticket storage.
- HTTP client construction.
- Reverse-proxy or ingress configuration.
- Downstream service authentication.

Those responsibilities remain with the surrounding OAuth components and the deployment platform. Forwarded Headers supplies only the header-policy seam needed by those components.

## Failure And Fallback Characteristics

The default contributor has no failure path because it does not inspect the request or mutate the header collection. This means an application can start without proxy-specific configuration and still obtain predictable outbound behavior.

A custom contributor introduces the relevant failure modes, including malformed request metadata, missing trusted-proxy context, and accidental header duplication. Such failures should be handled according to the surrounding OAuth flow's error policy. In particular, a custom implementation should not silently convert an untrusted or ambiguous request value into a trusted forwarded header.

## Testing Considerations

Tests for the module and its custom implementations should verify:

- The default contributor can be created by Spring component scanning.
- The default contributor leaves an initially empty header collection unchanged.
- The default contributor leaves pre-existing headers unchanged.
- Calling the default contributor with a `null` request does not fail.
- A custom contributor replaces the default when both are available under the intended application configuration.
- Custom contribution is idempotent when invoked repeatedly with the same request.
- Untrusted inbound forwarded values are not propagated without an explicit trust decision.

A focused test can use a mutable `HttpHeaders` instance and a mock or synthetic `ServerHttpRequest`. The no-op behavior does not require a real network connection.

## Source References

- [Noop Forwarded Headers Contributor](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-oauth/src/main/java/com/openframe/security/oauth/headers/NoopForwardedHeadersContributor.java)
- [OpenFrame OSS Library Repository](https://github.com/flamingo-stack/openframe-oss-lib)

## Summary

Forwarded Headers is a deliberately minimal extension module. `ForwardedHeadersContributor` defines an idempotent contract for decorating outbound headers, while `NoopForwardedHeadersContributor` supplies a safe no-op default through Spring Boot's conditional bean configuration. Deployments that need forwarded metadata can provide a custom contributor and keep the trust, validation, and idempotency policy close to their own proxy architecture.
