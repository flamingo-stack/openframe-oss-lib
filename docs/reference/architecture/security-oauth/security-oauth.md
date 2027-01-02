# Security Oauth

The Security Oauth module provides the reactive OAuth back-channel-for-frontend (BFF) boundary for OpenFrame. It starts authorization-code and PKCE flows, protects state with short-lived cookies, exchanges and refreshes tokens through the OAuth service layer, clears sessions on logout, and supports native Apple sign-in and mobile signup handoffs.

The module is published as the Maven artifact `com.openframe.oss:openframe-security-oauth` at version `7.3.41`. It is consumed by the OpenFrame OSS Tenant application as part of its authentication and tenant-aware service stack.

## Purpose and Scope

Security Oauth owns HTTP orchestration and redirect safety rather than the upstream identity-provider implementation. Its controller delegates token and identity operations to `OAuthBffService`, while this module decides how browser cookies, mobile headers, one-time tickets, callback redirects, and error responses are assembled.

The module is enabled only when `openframe.gateway.oauth.enable=true`. Deployments can replace the default redirect resolver and in-memory development-ticket store with application-specific beans.

## Architecture Overview

```mermaid
flowchart LR
    Browser["Browser or WebView"] --> Controller["OAuth BFF Controller"]
    Mobile["Native Mobile App"] --> Controller
    Controller --> State["State Cookie and PKCE Flow"]
    Controller --> Service["OAuth BFF Service"]
    Service --> Identity["Identity Provider"]
    Service --> AuthServer["OpenFrame Authorization Server"]
    Controller --> Redirect["Redirect Target Resolver"]
    Controller --> Tickets["Single-Use Dev Ticket Store"]
    Controller --> Cookies["Cookie Service"]
    AuthServer --> Controller
    Controller --> Browser
    Controller --> Mobile
```

## Component Responsibilities

### OAuth BFF Controller

`OAuthBffController` exposes the `/oauth` reactive endpoints. It is responsible for request validation, response status selection, cookie and header composition, safe redirect handoffs, and translation of service exceptions into client-visible outcomes.

The controller supports these flows:

- **Browser login:** `GET /oauth/login` clears stale authentication state, asks the service to construct an authorization redirect, stores a signed state token in a short-lived cookie, and returns a `302` response.
- **Authenticated continuation:** `GET /oauth/continue` starts a new authorization flow without clearing established authentication cookies. This is used when an already authenticated principal needs to continue an SSO-related flow.
- **Callback completion:** `GET /oauth/callback` delegates code and state validation and then redirects either to the resolved application target or to the configured error URL.
- **Refresh:** `POST /oauth/refresh` accepts the refresh token from the cookie or, for mobile clients, the `Refresh-Token` request header. Successful rotation writes new auth cookies and optionally returns access and refresh headers.
- **Logout:** `GET /oauth/logout` revokes the refresh token when available and always clears authentication cookies.
- **Native Apple exchange:** `POST /oauth/apple/native-exchange` verifies or discovers the tenant and exchanges the Apple identity token and authorization code. An unknown identity returns `409` with `registration_required` so the app can switch to signup.
- **Native Apple registration:** `POST /oauth/apple/native-register` creates the tenant from validated signup data and immediately reuses the same authorization code for sign-in.
- **Mobile signup completion:** `POST /oauth/login/sso/complete` completes a server-side signup ticket and returns a one-time development ticket rather than placing tokens in a WebView response body.
- **Ticket exchange:** `GET /oauth/dev-exchange` consumes a one-time ticket and returns tokens through response headers.
- **Redirect allow-list hops:** `GET /oauth/signup-continue` and `GET /oauth/join-return` enforce redirect policy before sending signup or cancellation results to a native application.

### Redirect Target Resolver

`DefaultRedirectTargetResolver` applies the OSS redirect policy when no tenant-aware implementation is supplied. It accepts safe relative paths, exact entries in `openframe.gateway.redirect.allowed-uris`, and localhost origins only when development tickets are enabled. An absolute URL on the gateway's own origin is reduced to its path and query; an invalid or cross-origin target falls back to `/`.

The resolver also determines whether a target may receive a development ticket. This is a separate decision from ordinary redirect sanitization because a token-bearing handoff requires a stricter allow-list.

### Development Ticket Store

`InMemoryOAuthDevTicketStore` stores token responses under random UUIDs in a concurrent map. Tickets are single-use: consumption removes the entry before checking expiry. Entries are evicted lazily when a new ticket is created, and the configured default lifetime is 120 seconds.

The bean is conditional, so a distributed implementation can replace it when multiple gateway instances must share mobile handoff state. The in-memory implementation is appropriate only when the deployment's flow remains instance-local or a sticky routing strategy is guaranteed.

### Forwarded Headers Contributor

`NoopForwardedHeadersContributor` is the primary fallback implementation of `ForwardedHeadersContributor`. It intentionally contributes no headers and is active only when an application has not supplied a deployment-specific contributor. A proxy-aware application can provide another bean to preserve or reconstruct forwarded request metadata without changing the OAuth controller.

## Authentication Flow

```mermaid
sequenceDiagram
    participant Client as "Browser or App"
    participant Bff as "OAuth BFF"
    participant Idp as "Identity Provider"
    participant Auth as "OpenFrame Authorization Server"
    participant Store as "Ticket Store"

    Client->>Bff: GET /oauth/login
    Bff->>Bff: Build state and PKCE authorization request
    Bff-->>Client: 302 redirect and state cookie
    Client->>Idp: Authorize user
    Idp-->>Bff: GET /oauth/callback with code and state
    Bff->>Auth: Validate state and exchange code
    Auth-->>Bff: Access and refresh tokens
    alt Native mobile handoff
        Bff->>Store: Create single-use dev ticket
        Store-->>Bff: Opaque ticket
        Bff-->>Client: 302 redirect with devTicket
        Client->>Bff: GET /oauth/dev-exchange
        Bff->>Store: Consume ticket
        Store-->>Bff: Tokens
        Bff-->>Client: 204 with token headers
    else Browser session
        Bff-->>Client: 302 redirect with auth cookies
    end
```

## Token and Cookie Semantics

The browser flow uses HTTP cookies for access and refresh tokens. State cookies are short-lived and are cleared after callback handling. Login also clears stale OAuth state and SAS cookies before starting a new browser flow.

Refresh behavior deliberately preserves cookies for an invalid or concurrently rotated refresh token. A plain `401` does not clear the browser's current cookies because another concurrent request may already have installed a newer rotated token. Cookies are cleared for an explicitly missing token and by logout. Upstream refresh failures return the upstream status when available; unexpected failures return `502 Bad Gateway`.

Mobile flows can receive `Access-Token` and `Refresh-Token` headers. The controller avoids placing the same rotating refresh token in both a browser session and a native app session when a mobile redirect can receive a development ticket.

## Redirect Security

Redirects are treated as untrusted input. The default policy applies these rules:

1. Safe relative paths are retained.
2. Exact allow-listed URIs are retained, including native application callback URIs.
3. Same-origin absolute URLs are reduced to a safe path and query.
4. Localhost absolute URLs are accepted only when development tickets are enabled.
5. Other absolute URLs, malformed values, and cross-origin URLs become `/`.

The signup and join-return endpoints apply the allow-list again at the final handoff. A rejected signup target falls back to `/auth/sso-continue`; a rejected join cancellation target falls back to `/auth/login`.

## Error Handling

Callback failures are logged and redirected to `openframe.auth.error-url` with an error reference. Typed `AuthFlowException` values preserve their `AuthErrorCode`; all other callback failures use `SSO_LOGIN_FAILED`.

Native Apple exchange distinguishes registration-required identities (`409`) from authentication failures (`401`). Validation failures for missing request fields return `400`, while disabled mobile authentication returns `404`. Signup domain and account conflicts are returned as structured `400` errors.

## Configuration

| Property | Default | Role |
|---|---:|---|
| `openframe.gateway.oauth.enable` | disabled | Enables the OAuth BFF controller. |
| `openframe.gateway.oauth.state-cookie-ttl-seconds` | `180` | Lifetime of the OAuth state cookie. |
| `openframe.gateway.oauth.dev-ticket-enabled` | `false` | Enables development-ticket redirects and exchange. |
| `openframe.gateway.oauth.dev-ticket-ttl-seconds` | `120` | Lifetime of an in-memory mobile handoff ticket. |
| `openframe.gateway.oauth.mobile-auth-enabled` | `true` | Enables native mobile endpoints and mobile token behavior. |
| `openframe.gateway.oauth.signup-continue-page` | `/auth/sso-continue` | Fallback for an unsafe signup handoff. |
| `openframe.gateway.oauth.join-cancel-page` | `/auth/login` | Fallback for an unsafe mobile cancellation handoff. |
| `openframe.gateway.redirect.allowed-uris` | empty | Comma-separated exact redirect allow-list. |
| `openframe.auth.error-url` | required | Browser destination for callback errors. |

## Extension Points and Deployment Notes

- Replace `RedirectTargetResolver` for tenant-aware redirect rules or deployment-specific policy.
- Replace `OAuthDevTicketStore` with a shared, expiring store for horizontally scaled gateways.
- Replace `ForwardedHeadersContributor` when proxy headers must be included in downstream OAuth requests.
- Keep development tickets opaque, short-lived, and single-use. They are bearer capabilities that lead to token delivery.
- Configure native callback URIs as exact allow-list entries; do not rely on broad host or prefix matching.
- Treat `openframe-security-core` as the neighboring security foundation for constants, PKCE utilities, JWT security, and access policy. The Security Oauth module focuses on BFF flow orchestration and does not replace those controls.

## Related Module Documentation

Detailed documentation for the module's focused areas is maintained in the following generated files:

- [OAuth BFF Flow](oauth_bff_flow.md)
- [Redirect Policy](redirect_policy.md)
- [Development Tickets](development_tickets.md)
- [Forwarded Headers](forwarded_headers.md)
