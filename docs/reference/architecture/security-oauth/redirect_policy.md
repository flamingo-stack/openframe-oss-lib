# Redirect Policy

The Redirect Policy module provides the default redirect-target resolver for the OpenFrame OAuth security flow. It converts a requested redirect target, or the request `Referer` when no target is supplied, into a value that can be returned safely to the caller.

The resolver is designed for OSS deployments that do not install a tenant-aware redirect resolver. It permits safe relative paths, explicitly configured redirect URIs, optionally enabled localhost targets, and paths extracted from absolute URLs on the gateway's own origin. All other targets resolve to `/`.

## Purpose and Scope

Redirect handling sits at a security boundary: an OAuth flow may receive a target from a browser request, a native application, or a development environment. The Redirect Policy module applies a narrow allow-list rather than forwarding arbitrary URLs.

The module is implemented by `DefaultRedirectTargetResolver`, a Spring component that implements `RedirectTargetResolver`. Its responsibilities are to:

- Select the requested redirect target or fall back to the request `Referer`.
- Accept safe relative paths without changing them.
- Accept exact matches from the configured URI allow-list.
- Accept localhost origins only when development tickets are enabled.
- Reduce an absolute URL on the gateway's own origin to its path and query.
- Return `/` for missing, malformed, cross-origin, or otherwise unsafe targets.
- Report whether a target can receive a development OAuth ticket.

The `tenantId` and `userId` parameters are accepted because they are part of the resolver contract. The default implementation does not use them when resolving a target.

## Architectural Position

The Redirect Policy module belongs to the `security-oauth` area of the OpenFrame OSS Library. It is a fallback implementation: a more specific `RedirectTargetResolver` bean can replace it for deployments that need tenant-aware behavior.

```mermaid
flowchart LR
    OAuthFlow["OAuth Flow"] --> ResolverContract["RedirectTargetResolver"]
    ResolverContract --> DefaultResolver["Default Redirect Target Resolver"]
    DefaultResolver --> RequestData["Requested Target or Referer"]
    DefaultResolver --> GatewayOrigin["Gateway Request Origin"]
    DefaultResolver --> PolicyConfig["Redirect Policy Configuration"]
    DefaultResolver --> SafeTarget["Sanitized Redirect Target"]
    SafeTarget --> OAuthFlow
    TenantResolver["Tenant-aware Resolver"] -.->|"Replaces fallback when present"| ResolverContract
```

### Spring Bean Selection

`DefaultRedirectTargetResolver` is annotated with `@Component`, so Spring can discover it automatically. The `@ConditionalOnMissingBean` condition prevents it from being registered when another `RedirectTargetResolver` is already available, while ignoring the default class itself during the condition check.

This arrangement gives OSS deployments a secure default without preventing a product-specific or tenant-aware implementation from taking precedence.

## Resolution Flow

The public `resolve` method performs two operations: input selection and sanitization. The requested target has priority when it contains text. Otherwise, the first `Referer` header is used.

```mermaid
flowchart TD
    Start["Resolve redirect target"] --> Requested["Requested redirect contains text?"]
    Requested -->|"Yes"| SelectRequested["Use requested redirect"]
    Requested -->|"No"| Referer["Read first Referer header"]
    SelectRequested --> HasTarget["Target contains text?"]
    Referer --> HasTarget
    HasTarget -->|"No"| Root["Return /"]
    HasTarget -->|"Yes"| Given["Safe as given?"]
    Given -->|"Yes"| ReturnGiven["Return original target"]
    Given -->|"No"| SameOrigin["Absolute URL on same origin?"]
    SameOrigin -->|"Yes"| Extract["Extract path and query"]
    SameOrigin -->|"No"| Fallback["Return /"]
    Extract --> SafePath["Extracted path is safe?"]
    SafePath -->|"Yes"| ReturnPath["Return path and query"]
    SafePath -->|"No"| Fallback
```

The `tenantId` and `userId` values do not alter this flow in the default resolver. The request URI is used as the origin reference for same-origin conversion.

## Redirect Acceptance Policy

The policy is evaluated in this order:

1. If the selected target is blank, return `/`.
2. If the target is already a safe relative path, return it unchanged.
3. If the target exactly matches one configured allow-listed URI, return it unchanged.
4. If development tickets are enabled and the target is a localhost origin, return it unchanged.
5. If the target is an absolute URL with the same scheme, host, and effective port as the current request, extract its raw path and query.
6. Return `/` when none of the preceding rules succeeds.

`isSafeRelativePath` and `isLocalhostOrigin` are supplied by the `RedirectTargetResolver` contract. The default resolver delegates to those shared predicates rather than reimplementing their syntax rules.

### Behavior Matrix

| Input category | Required condition | Result |
| --- | --- | --- |
| Blank requested target and blank `Referer` | No usable target exists | `/` |
| Safe relative path | Shared relative-path predicate accepts it | Original target |
| Exact configured URI | The complete string equals an allow-list entry after entry trimming | Original target |
| Localhost absolute URI | Development tickets are enabled and the shared localhost predicate accepts it | Original target |
| Same-origin absolute URI | Scheme, host, and effective port match the request | Raw path plus optional query, if that result is safe |
| Cross-origin absolute URI | Origin differs from the request | `/` |
| Malformed URI | URI parsing fails | `/` |
| Unsafe extracted path | Shared relative-path predicate rejects the extracted value | `/` |

The allow-list comparison is exact and case-sensitive for the complete URI string. Configuration entries are trimmed before comparison, but the candidate URI is not normalized before it is compared.

## Same-Origin URL Handling

An absolute URL from the gateway's own origin is not returned as an absolute redirect. Instead, the resolver extracts:

- `getRawPath()`, or `/` when the URL has no path.
- The raw query, appended with `?` when one is present.

The extracted value must still pass the safe-relative-path predicate. This preserves useful in-application navigation while preventing an absolute URL from bypassing the relative-path safety check.

Origin comparison uses:

- Case-insensitive scheme comparison.
- Case-insensitive host comparison.
- Effective port comparison.

When an explicit port is absent, `https` uses port `443` and `http` uses port `80`. Other schemes retain an effective port of `-1` when no explicit port is present. A scheme, host, or effective-port mismatch causes the target to be rejected.

```mermaid
sequenceDiagram
    participant Client as "OAuth Client"
    participant Resolver as "Default Redirect Target Resolver"
    participant Request as "Server HTTP Request"
    Client->>Resolver: "resolve target"
    Resolver->>Request: "Read request URI and Referer"
    Resolver->>Resolver: "Check relative path, allow-list, and localhost rules"
    alt "Absolute URL is same-origin"
        Resolver->>Resolver: "Extract raw path and query"
        Resolver-->>Client: "Safe relative path"
    else "Target is accepted as given"
        Resolver-->>Client: "Configured or safe target"
    else "Target is rejected"
        Resolver-->>Client: "/"
    end
```

## Configuration

The resolver reads two Spring properties using `@Value`:

| Property | Default | Meaning |
| --- | --- | --- |
| `openframe.gateway.redirect.allowed-uris` | Empty string | Comma-separated exact redirect URIs. An empty value means no URI is allow-listed. |
| `openframe.gateway.oauth.dev-ticket-enabled` | `false` | Enables localhost targets for development-ticket flows when set to `true`. |

A conceptual configuration example is shown below. The values are examples of the property format, not a prescribed deployment configuration.

```yaml
openframe:
  gateway:
    redirect:
      allowed-uris: "myapp://oauth/callback,https://native.example.test/oauth/callback"
    oauth:
      dev-ticket-enabled: false
```

Allow-list entries are split on commas and individually trimmed. The resolver does not parse, canonicalize, deduplicate, or pattern-match those entries. Consequently, each intended callback must be represented by the exact URI string that the OAuth client supplies.

## Development Ticket Eligibility

The `canReceiveDevTicket` method uses a narrower, explicit eligibility check than general redirect resolution:

- An exact allow-listed URI is eligible regardless of whether development tickets are enabled.
- A localhost URI is eligible only when `openframe.gateway.oauth.dev-ticket-enabled` is `true`.
- Other safe relative paths are not eligible solely because they are safe redirect targets.

This distinction prevents general navigational paths from being treated as development-ticket destinations.

```mermaid
flowchart TD
    TicketTarget["Development ticket target"] --> AllowList["Exact allow-listed URI?"]
    AllowList -->|"Yes"| Eligible["Eligible"]
    AllowList -->|"No"| Localhost["Localhost origin and dev tickets enabled?"]
    Localhost -->|"Yes"| Eligible
    Localhost -->|"No"| NotEligible["Not eligible"]
```

## Security Properties

### Open-Redirect Resistance

Cross-origin absolute URLs are not forwarded. A same-origin absolute URL is converted to a relative path, and the converted value must pass the relative-path safety predicate. These controls reduce the opportunity to use the OAuth flow as an open redirect.

### Explicit Native Callback Support

Native application callbacks can be admitted through `openframe.gateway.redirect.allowed-uris`. Because matching is exact, a deployment can authorize only the callback strings it intends to support.

### Development Isolation

Localhost support is disabled by default and is gated by `openframe.gateway.oauth.dev-ticket-enabled`. Production deployments should keep this setting disabled unless localhost redirects are an intentional part of the environment.

### Safe Fallback

Missing, malformed, cross-origin, and rejected values all converge on `/`. The fallback is deterministic and does not expose the untrusted input to the caller.

## Component Responsibilities

### `DefaultRedirectTargetResolver`

The class owns the default policy and exposes three public behaviors through `RedirectTargetResolver`:

- `resolve(...)` selects and sanitizes a target, returning it as a Reactor `Mono<String>`.
- `canReceiveDevTicket(...)` determines whether a target is suitable for a development ticket.
- `isAllowedRedirectUri(...)` checks exact membership in the configured comma-separated allow-list.

Its private helpers divide the policy into focused operations:

- `sanitize(...)` applies the top-level fallback policy.
- `isHonoredAsGiven(...)` combines relative-path, allow-list, and localhost checks.
- `isDevLocalhost(...)` applies the development-ticket feature flag.
- `sameOriginPath(...)` parses an absolute target and extracts a safe path and query.
- `isSameOrigin(...)` compares scheme, host, and effective port.
- `effectivePort(...)` supplies default HTTP and HTTPS ports.

## Runtime Dependencies

The implementation relies on the following runtime and framework facilities:

- Spring dependency injection for `@Value` configuration.
- Spring component scanning through `@Component`.
- Spring conditional bean registration through `@ConditionalOnMissingBean`.
- Spring WebFlux's `ServerHttpRequest` for the request URI and `Referer` header.
- Reactor's `Mono` for the resolver's asynchronous contract.
- Java `URI` parsing for same-origin URL handling.
- Shared `RedirectTargetResolver` predicates for relative-path and localhost validation.

The module does not perform database access, network calls, tenant lookup, or user lookup. Its decision is calculated from the supplied target, request metadata, and two configuration properties.

## Operational Guidance

- Configure native callback URIs as complete, exact values in `openframe.gateway.redirect.allowed-uris`.
- Keep the allow-list empty when no external callback is required.
- Keep `openframe.gateway.oauth.dev-ticket-enabled` set to `false` outside development environments.
- Treat a result of `/` as an intentional policy fallback, not as evidence that the original target was malformed in every case. Cross-origin and non-allow-listed targets also produce `/`.
- When a custom tenant-aware resolver is introduced, verify that Spring selects it instead of the default fallback component.

## Summary

The Redirect Policy module provides a conservative default for OAuth redirect handling in OSS deployments. It prioritizes safe in-application paths, supports explicitly authorized callback URIs, limits localhost behavior to development-ticket mode, converts same-origin absolute URLs into safe relative destinations, and falls back to `/` for everything else. Its conditional bean registration preserves an extension point for deployments that need tenant-aware redirect decisions.
