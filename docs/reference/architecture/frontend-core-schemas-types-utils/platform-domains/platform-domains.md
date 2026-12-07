# Platform Domains

The Platform Domains module is the single source of truth for the URLs, hostnames, deployment origins, redirect targets, preview environments, and cookie scopes used by the frontend platform family. It is implemented in `openframe-frontend-core/src/platform-domains.ts` and exports the `PlatformDomainEntry` contract together with pure URL and hostname derivations.

The module is designed for shared use across browser code, Edge middleware, server-only cookie helpers, build configuration, and application services. Its central design rule is that consumers derive behavior from `PLATFORM_DOMAINS` rather than maintaining separate platform maps or URL-resolution rules.

[View the Platform Domains source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/platform-domains.ts)

## Responsibilities

Platform Domains provides six related capabilities:

1. **Platform registry** — associates each platform key with production, site, environment-variable, and alias metadata.
2. **URL resolution** — selects deploy overrides, production URLs, canonical record URLs, local development URLs, preview deployment URLs, and the current app origin.
3. **Hostname resolution** — maps absolute URLs and hostnames back to known platform keys.
4. **Cookie-domain derivation** — calculates registrable domains for cross-subdomain SSO while protecting local and preview environments.
5. **Redirect and host safety** — parses hosts consistently and rejects relative redirect targets that escape the current origin.
6. **Environment detection** — distinguishes local, production, Vercel preview, and deployment-specific origins.

## Architectural Overview

The registry is the only load-bearing platform configuration. Functions derive their results from it, with the exception of runtime deployment-origin and cookie behavior that necessarily reads browser or environment state.

```mermaid
flowchart TD
    Registry["PLATFORM_DOMAINS registry"] --> Overrides["Environment URL overrides"]
    Registry --> Production["Production URL resolver"]
    Registry --> Canonical["Canonical record URL resolver"]
    Registry --> Hosts["Reverse hostname resolver"]
    Registry --> Cookies["Production cookie base domains"]
    Production --> Hosts
    Production --> Cookies
    Runtime["Browser, request, and deployment runtime"] --> Deployment["Deployment origin resolver"]
    Runtime --> Preview["Preview and local predicates"]
    Runtime --> CookieRuntime["Page cookie-domain resolver"]
    Registry --> Deployment
    Registry --> CookieRuntime
    Hosts --> PlatformURL["URL-to-platform resolver"]
    HostPrimitives["Host and redirect primitives"] --> Hosts
    HostPrimitives --> CookieRuntime
```

## Registry Model

`PlatformDomainEntry` describes one row in `PLATFORM_DOMAINS`:

| Field | Meaning |
| --- | --- |
| `key` | A `PlatformName` value or the forward-only `openframe-dashboard` key. |
| `defaultUrl` | Canonical production URL and fallback when no deployment override is set. |
| `siteUrl` | Optional page-host URL. It is used by `getPlatformCanonicalUrl` when pages live on a host different from the product URL. |
| `envVar` | The corresponding `NEXT_PUBLIC_*_URL` override name. |
| `aliasHostnames` | Legacy or secondary hosts that reverse-resolve to the row, but are not canonical URLs. |
| `pseudo` | Marks a forward-only row that is excluded from reverse lookup and cookie-domain generation. |

The current registry includes the marketing, company, product, revenue, people, coding, and security hubs; OpenMSP; Flamingo; TMCG; MLG; OpenFrame; the OpenFrame dashboard pseudo-platform; and Universal.

### Ordering Invariants

Registry order is behavior, not presentation. Reverse resolution is first-wins:

- `flamingo` must precede `universal`, because both use `www.flamingo.run` and Flamingo owns the shared host.
- `flamingo.cx` and `www.flamingo.cx` resolve to `flamingo` through aliases.
- `openframe.ai`, `www.openframe.ai`, and `hub.openframe.ai` resolve to `openframe`.
- `openframe-dashboard` is intentionally forward-only and never claims a reverse-mapped host.

A module-load self-check logs an error if these invariants are violated. Compile-time checks additionally ensure that every registry key is valid and every `PlatformName` member has a registry row.

```mermaid
flowchart LR
    Entry["Registry entry"] --> Resolved["Resolved production host"]
    Entry --> Default["Default host"]
    Entry --> Site["Optional site host"]
    Entry --> Alias["Alias hosts"]
    Resolved --> Reverse["First-wins reverse index"]
    Default --> Reverse
    Site --> Reverse
    Alias --> Reverse
    Pseudo["Pseudo entry"] -.->|"excluded"| Reverse
```

## Environment Override Safety

The `envVar` field identifies the override used for a row. `ENV_OVERRIDES` accesses each variable with a literal property name because Next.js build-time environment inlining requires literal keys. A bidirectional `satisfies` check makes the registry and override map fail compilation when either side is missing or stale.

`ensureScheme` normalizes an override before it is used:

- Full URLs such as `https://hub.openframe.ai` pass through unchanged.
- Bare hosts such as `hub.openframe.ai` become `https://hub.openframe.ai`.
- Protocol-relative values have leading slashes removed before the HTTPS scheme is added.
- Whitespace is trimmed.

This keeps values usable by `URL`, host parsing, cookie derivation, CSP construction, and link generation.

## URL Resolution

### Production URL

`getPlatformProductionUrl(platform)` returns the environment override for a known platform, or its `defaultUrl` when the override is absent. Unknown keys fall back to Flamingo. The result always has a scheme and therefore remains parseable even when a shared environment stores only a bare host.

### Canonical Record URL

`getPlatformCanonicalUrl(platform)` returns the registry's `siteUrl` when present, otherwise `defaultUrl`. It deliberately ignores environment overrides. Stored addresses and cross-service references should identify where a record lives in production, not a temporary preview or local deployment.

OpenFrame demonstrates the distinction: its product URL is `https://openframe.ai`, while page links use `https://hub.openframe.ai` through `siteUrl`.

### Platform URL

`getPlatformUrl(platform, options)` is the standard resolver for links to another platform:

- In a non-production process, the default `current` environment returns `NEXT_PUBLIC_DEV_URL`, or `http://localhost:3000`.
- In a production build, `current` returns the platform's production URL.
- `environment: 'production'` always returns the production URL, regardless of the current process.
- Trailing slashes are removed.
- The platform argument is required so a deployment origin is not confused with a platform URL.

### Deployment URL

`getDeploymentUrl({ platform, configuredUrl })` answers where the currently running application can be reached. Precedence is:

1. The browser page origin.
2. A supplied `configuredUrl`, such as a self-hosted application URL.
3. The immutable `VERCEL_URL` on a Vercel preview.
4. The platform production URL in production.
5. `NEXT_PUBLIC_DEV_URL`, or the configured `PORT` with a localhost fallback during development.

This resolver is intended for self-calls, rendered assets, provider callbacks, and other operations that must reach the running deployment rather than a platform's canonical production site.

```mermaid
flowchart TD
    Start["Resolve deployment URL"] --> Browser{{"Browser origin available?"}}
    Browser -->|"Yes"| BrowserOrigin["Use window.origin"]
    Browser -->|"No"| Configured{{"Configured URL supplied?"}}
    Configured -->|"Yes"| ConfiguredOrigin["Normalize configured URL"]
    Configured -->|"No"| Preview{{"Vercel preview deployment?"}}
    Preview -->|"Yes"| PreviewOrigin["Use immutable VERCEL_URL"]
    Preview -->|"No"| Production{{"Production environment?"}}
    Production -->|"Yes"| ProductionOrigin["Use platform production URL"]
    Production -->|"No"| Development["Use dev URL or localhost"]
```

## Hostname And Platform Resolution

The module centralizes host handling through these primitives:

- `hostOf(value)` parses a URL and returns a lowercased hostname without a port, or `null` when parsing fails.
- `expandWwwApex(host)` returns the `www` and apex pair for two-label domains. Multi-label and single-label hosts remain unchanged.
- `toRegistrableBaseDomain(host)` returns the final two labels, such as `flamingo.so`, for cookie-domain calculations.
- `aliasHostsOf(key)` returns the aliases owned by a registry entry.
- `getPlatformByHostname(hostname)` scans non-pseudo entries in registry order and returns the first matching platform key.
- `platformOfUrl(url)` parses an absolute URL and resolves its platform. Local URLs and third-party hosts return `null`.

Production URLs, default URLs, optional site URLs, expanded apex/`www` variants, and aliases participate in reverse resolution. This allows a stored or incoming address to resolve consistently even when a deployment override changes the active host.

```mermaid
sequenceDiagram
    participant Consumer
    participant URLParser as "hostOf"
    participant Resolver as "getPlatformByHostname"
    participant Registry as "PLATFORM_DOMAINS"
    Consumer->>URLParser: Absolute URL or host
    URLParser-->>Consumer: Lowercased hostname
    Consumer->>Resolver: Hostname
    Resolver->>Registry: Scan entries in order
    Registry-->>Resolver: Resolved, default, site, or alias host
    Resolver-->>Consumer: Platform key or null
```

## Local, Preview, And Production Detection

`isLocalUrl` detects only exact local-machine hostnames: `localhost`, loopback IPv4 values, `0.0.0.0`, and `[::1]`. It does not treat lookalike public names such as `localhost.example.com` as local.

The module exposes two forms of preview detection:

- `isPreviewEnv()` checks `VERCEL_ENV === 'preview'`.
- `isPreviewHost(hostname)` checks the dot-bounded `*.vercel.app` suffix.

`isProductionEnv` checks only the Vercel production environment value. It does not classify a local production-mode process as a Vercel production deployment.

## Request Origins And Redirect Safety

`getRequestOrigin(headers, options)` derives the origin from the request's `host` header. It intentionally does not allow a client-controlled `x-forwarded-host` value to select the return destination. The protocol comes from the first `x-forwarded-proto` value, or defaults to HTTP for local hosts and HTTPS otherwise. If no host header exists, it falls back to `getDeploymentUrl`.

`resolveRedirectTarget(origin, target)` supports same-origin paths and explicit absolute HTTP(S) URLs. It rejects a relative target that resolves to another origin, including protocol-relative or backslash-based forms. Callers can therefore use it as the shared boundary for redirect handling without creating an open redirect through a malformed relative target.

## Cookie Domains And Cross-Subdomain SSO

`getPlatformBaseDomains()` derives the unique registrable domains of every non-pseudo platform's resolved production host. Both dotted and bare forms are returned, such as `.flamingo.so` and `flamingo.so`. Because each platform has a default URL, the normal production domain set remains available even when overrides are unset.

`getAllPlatformBaseDomains()` is the only intentionally non-pure export. It reads `window` and environment variables to preserve page-level cookie behavior:

1. Server execution returns an empty list.
2. Localhost and loopback pages return an empty list so cookies remain host-only.
3. Vercel previews return `.vercel.app` and `vercel.app` for compatibility with preview behavior, although cookie assignment is separately guarded.
4. Production pages return `getPlatformBaseDomains()`.

`isNonCookieableHost` identifies localhost, loopback, private IPv4 ranges, and Vercel hosts. These hosts must not receive a `Domain=` attribute. In particular, `vercel.app` is a public suffix, so browsers can silently drop cookies scoped to `.vercel.app`; preview cookies must remain host-only.

`matchCookieDomain(hostname, baseDomains)` returns a dotted cookie domain when the hostname is the base itself or a subdomain of one of the supplied bases. It returns `undefined` for unrelated hosts.

```mermaid
flowchart TD
    Page["Current page"] --> Local{{"Local or private host?"}}
    Local -->|"Yes"| HostOnly["Use host-only cookie"]
    Local -->|"No"| Vercel{{"Vercel preview host or env?"}}
    Vercel -->|"Yes"| PreviewCookie["Use host-only preview cookie"]
    Vercel -->|"No"| Bases["Derive production base domains"]
    Bases --> Match["Match current hostname"]
    Match --> Domain["Use dotted cookie domain for SSO"]
```

## API Reference

| Export | Purpose |
| --- | --- |
| `PlatformDomainEntry` | Registry row contract. |
| `PlatformDomainKey` | Platform key union, including `openframe-dashboard`. |
| `PLATFORM_DOMAINS` | Read-only platform registry. |
| `byKey` | Finds a registry row by key. |
| `ensureScheme` | Normalizes a URL or bare host to a scheme-bearing URL. |
| `getPlatformProductionUrl` | Resolves an override-backed production URL. |
| `getPlatformCanonicalUrl` | Resolves the environment-independent canonical page URL. |
| `getPlatformUrl` | Resolves a platform URL for current or production context. |
| `getDeploymentUrl` | Resolves the origin of the running application. |
| `isLocalUrl` | Tests whether a URL points to the local machine. |
| `getRequestOrigin` | Derives an origin from request headers and deployment context. |
| `resolveRedirectTarget` | Resolves safe redirects and rejects cross-origin relative targets. |
| `hostOf` | Parses a lowercased, port-free hostname. |
| `expandWwwApex` | Expands a two-label host to apex and `www` forms. |
| `toRegistrableBaseDomain` | Extracts the final two labels of a hostname. |
| `aliasHostsOf` | Reads aliases for one registry key. |
| `getPlatformByHostname` | Reverse-resolves a hostname to a platform key. |
| `platformOfUrl` | Resolves the platform represented by an absolute URL. |
| `isPreviewEnv` | Detects a Vercel preview environment variable. |
| `isProductionEnv` | Detects a Vercel production environment variable. |
| `isPreviewHost` | Detects a `*.vercel.app` hostname. |
| `getPlatformBaseDomains` | Derives production registrable cookie domains. |
| `getAllPlatformBaseDomains` | Derives page-specific cookie domains. |
| `isNonCookieableHost` | Identifies hosts that must use host-only cookies. |
| `matchCookieDomain` | Matches a host against base domains for cookie assignment. |

## Integration Guidance

Use the module according to the intent of the operation:

- Use `getPlatformUrl` for links from one platform to another.
- Use `getPlatformCanonicalUrl` for durable addresses stored in records or sent to other services.
- Use `getDeploymentUrl` for callbacks, self-references, and resources served by the current deployment.
- Use `platformOfUrl` when a stored absolute address determines the target platform.
- Use `getRequestOrigin` for server request return URLs instead of trusting forwarded-host input.
- Use `resolveRedirectTarget` before redirecting to a caller-provided target.
- Use `getAllPlatformBaseDomains`, `isNonCookieableHost`, and `matchCookieDomain` for cookie-domain decisions rather than implementing another host loop.
- Use `ensureScheme` whenever a configured URL may be a bare host.

Do not reorder `PLATFORM_DOMAINS`, add a platform without updating `PlatformName`, or add an environment variable to one side of the registry/override pair only. A platform URL should not be inferred from a deployment's own origin, and a preview URL should not become a stored canonical address.

## Failure Modes And Guarantees

The implementation is defensive at boundaries:

- Unknown platform keys fall back to Flamingo for URL-producing functions.
- Malformed URL strings produce `null` from `hostOf` and `isLocalUrl` returns `false`.
- Local hosts do not participate in platform reverse resolution because one local origin can represent multiple platforms.
- Pseudo-platforms can generate forward URLs but cannot claim hosts or cookie domains.
- Missing environment overrides do not remove default production hosts from reverse lookup or cookie derivation.
- Redirect targets that escape the supplied origin throw instead of being silently accepted.
- Registry and environment-key drift fails at compile time, while ordering drift is reported by the module-load self-check.

## Module Fit

Platform Domains is a shared frontend-core utility rather than an endpoint or persistence module. It supplies common identity and origin semantics to navigation, authentication, cookie handling, server callbacks, middleware, and platform-aware UI code. Its dependency surface is intentionally small: it imports only the `PlatformName` type from the frontend type layer and uses standard URL, environment, and browser primitives.

Because the module contains no React, styling, Node built-ins, `server-only` marker, or client directive, it can be imported by Edge middleware, client providers, server-only modules, and build configuration without introducing a runtime-boundary violation.
