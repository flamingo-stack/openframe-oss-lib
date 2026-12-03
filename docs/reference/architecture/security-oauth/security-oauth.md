# Security Oauth

The Security Oauth module is the reactive OAuth back-end-for-frontend boundary for OpenFrame authentication. It coordinates browser redirects, OAuth callback completion, token refresh and revocation, native Apple sign-in, mobile signup handoff, and short-lived development or mobile tickets. The module centralizes redirect validation and cookie handling so access and refresh tokens are not normally exposed in browser URLs.

The published Maven artifact is `com.openframe.oss:openframe-security-oauth` at version `7.3.41`. It is consumed by OpenFrame OSS Tenant as `com.openframe.oss:openframe-security-oauth` version `7.0.11`, according to the repository ecosystem facts. The module uses the shared Security Core and authorization-service components at runtime rather than implementing an authorization server itself.

## Purpose and Scope

Security Oauth provides the HTTP-facing orchestration layer around an upstream OAuth and authorization service:

- Starts browser and mobile authorization flows with state and PKCE data supplied by `OAuthBffService`.
- Stores OAuth state in cookies and clears stale state before starting a new flow.
- Exchanges callback codes for OpenFrame access and refresh tokens.
- Writes authenticated tokens to cookies and, when explicitly enabled for development or mobile flows, response headers or one-time tickets.
- Refreshes, revokes, and clears sessions without destroying newer cookies after a concurrent refresh race.
- Supports native Sign in with Apple exchange and registration flows.
- Enforces redirect allow-list policy for native callbacks, signup handoffs, and join cancellation returns.
- Supplies extension points for forwarded headers and ticket storage through conditional Spring beans.

The module does not define the upstream identity-provider protocol implementation. That responsibility belongs to the injected `OAuthBffService` and the authorization-service integration. The module owns transport behavior, response construction, cookie choreography, and redirect safety.

## Architecture Overview

```mermaid
flowchart LR
    Client["Browser or Mobile Client"] --> Controller["OAuth Bff Controller"]
    Controller --> Resolver["Redirect Target Resolver"]
    Controller --> Cookies["Cookie Service"]
    Controller --> Bff["OAuth Bff Service"]
    Controller --> Tickets["OAuth Dev Ticket Store"]
    Controller --> Headers["Forwarded Headers Contributor"]
    Bff --> Authz["Authorization Service"]
    Bff --> Identity["External Identity Provider"]
    Bff --> Persistence["OAuth and User Persistence"]
    Controller --> Client
```

### Component Responsibilities

| Component | Responsibility | Default behavior |
| --- | --- | --- |
| `OAuthBffController` | Exposes the `/oauth` reactive endpoints and translates service results into redirects, cookies, headers, and status codes. | Enabled only when `openframe.gateway.oauth.enable=true`. |
| `DefaultRedirectTargetResolver` | Sanitizes requested redirect targets and applies same-origin, relative-path, exact allow-list, and development-localhost rules. | Used when no deployment-specific `RedirectTargetResolver` is supplied. |
| `InMemoryOAuthDevTicketStore` | Creates expiring, single-use opaque tickets that temporarily represent token responses. | Used when no deployment-specific `OAuthDevTicketStore` is supplied. |
| `NoopForwardedHeadersContributor` | Provides a safe default extension point for deployments that do not need forwarded-header mutation. | Primary fallback when no custom contributor exists. |
| `OAuthBffService` | Builds authorization redirects, validates callbacks, exchanges credentials, refreshes and revokes tokens, and completes signup operations. | Injected service; its implementation is outside the four components documented here. |
| `CookieService` | Adds and clears OAuth state, authentication, and stale-session cookies. | Injected shared security service. |

## Authorization Flow

The browser flow begins at `/oauth/login`. The controller clears stale authentication and OAuth state cookies, asks the service to build an authorization redirect, signs the returned state data, stores that state in a cookie, and returns HTTP `302` with the provider authorization URL. `/oauth/continue` performs the same initialization without clearing the established authentication session, which supports continuation after SSO finalization.

The callback endpoint delegates code and state validation to `OAuthBffService`. On success, it optionally creates a one-time ticket for approved mobile or development targets, writes access and refresh cookies, clears the state cookie, and redirects the client. On failure, it redirects to the configured authentication error URL with an error reference. Failures represented by `AuthFlowException` preserve their `AuthErrorCode`; other failures use `SSO_LOGIN_FAILED`.

```mermaid
sequenceDiagram
    participant Client as "Client"
    participant Bff as "OAuth Bff Controller"
    participant Service as "OAuth Bff Service"
    participant Provider as "Identity Provider"
    participant Cookies as "Cookie Service"
    participant Tickets as "Dev Ticket Store"

    Client->>Bff: GET /oauth/login
    Bff->>Service: Build authorization redirect with state and PKCE
    Bff->>Cookies: Set state cookie and clear stale cookies
    Bff-->>Client: 302 to provider authorization URL
    Client->>Provider: Authenticate and consent
    Provider-->>Client: Redirect with code and state
    Client->>Bff: GET /oauth/callback
    Bff->>Service: Validate state and exchange code
    Service-->>Bff: Token response and redirect target
    Bff->>Tickets: Create one-time ticket when target is eligible
    Bff->>Cookies: Set auth cookies and clear state cookie
    Bff-->>Client: 302 to sanitized target
```

## HTTP Endpoints

The controller is mounted at `/oauth`. Exact availability also depends on the feature properties described in [Configuration](#configuration).

| Method and path | Purpose | Success behavior | Important failure behavior |
| --- | --- | --- | --- |
| `GET /oauth/login` | Starts a provider login flow. | `302` to the provider, with state cookie management. | Service or redirect construction errors are propagated through the reactive pipeline. |
| `GET /oauth/continue` | Starts an authorization flow without clearing the active session. | `302` to the provider with a new state cookie. | Same service-level behavior as login. |
| `GET /oauth/callback` | Completes browser OAuth authorization. | `302` to the sanitized target, auth cookies, and cleared state cookie. | `302` to `openframe.auth.error-url` with an error reference. |
| `POST /oauth/refresh` | Rotates or refreshes tokens from a cookie or refresh-token header. | `204`, with replacement cookies and optional headers. | `401` for a missing or invalid token, upstream status for a typed upstream failure, or `502` for an unexpected failure. Cookies are preserved for rejected refresh tokens. |
| `GET /oauth/logout` | Revokes the refresh token and clears auth cookies. | `204` with clear-cookie headers. | Revocation errors follow the reactive service pipeline. |
| `POST /oauth/apple/native-exchange` | Exchanges a verified native Apple credential for OpenFrame tokens. | `204` with auth cookies and token headers. | `404` when mobile auth is disabled, `400` for missing fields, `409` when registration is required, or `401` for other failures. |
| `POST /oauth/apple/native-register` | Registers a tenant from a native Apple identity and immediately exchanges the same authorization code. | `204` with auth cookies and token headers. | `404` when disabled, `400` for invalid registration input or domain/account errors, or `401` for other failures. |
| `GET /oauth/signup-continue` | Performs the allow-list hop for a mobile signup ticket. | `302` to the approved target with the signup ticket, or the configured web continuation page. | Unsafe targets never receive the ticket. |
| `GET /oauth/join-return` | Returns from the mobile consent page. | `302` to an approved target, optionally carrying an encoded error reason. | Unsafe targets fall back to the configured login page. |
| `POST /oauth/login/sso/complete` | Completes mobile signup using a server-side signup ticket. | `200` with a one-time `devTicket`. | `404` when disabled, `400` for invalid input or domain errors, or `401` for other failures. |
| `GET /oauth/dev-exchange` | Exchanges a one-time ticket for token headers. | `204` with access and refresh token headers. | `404` when the feature is unavailable, the ticket is unknown, or the ticket has expired. |

## Token and Cookie Handling

### Browser Tokens

Successful browser callbacks call `CookieService.addAuthCookies` with the access and refresh tokens. The callback also clears the OAuth state cookie corresponding to the returned state value. This keeps tokens out of the browser redirect URL while preserving the correlation material only for the lifetime of the flow.

### Refresh Sources

`POST /oauth/refresh` first looks for the refresh token cookie. If the cookie is absent, it reads the refresh token from the request header identified by `REFRESH_TOKEN_HEADER`. A tenant ID selects the public refresh path; without one, the service performs token-to-tenant lookup.

A missing token returns `401` and clears auth cookies. An invalid or rejected token returns a plain `401` without clearing cookies. This distinction is intentional: with refresh-token rotation, two refresh requests can race, and clearing cookies in the losing response could erase the newer session established by the winning request. Explicit logout remains the operation that clears an established session.

### Development and Mobile Token Handoff

When enabled, the controller can put token values in `ACCESS_TOKEN_HEADER` and `REFRESH_TOKEN_HEADER`, but only for development or mobile paths. For browser redirects, it prefers an opaque ticket:

1. The callback creates a ticket only when the target is permitted to receive one.
2. The client follows the redirect with the ticket.
3. `GET /oauth/dev-exchange` consumes the ticket once and returns token headers.
4. A second exchange or an expired ticket returns `404`.

This design limits the time and number of opportunities for a redirect target to obtain token material.

## Redirect Safety

`DefaultRedirectTargetResolver` applies the following policy:

1. Use `redirectTo` when supplied, otherwise use the request `Referer`.
2. Accept safe relative paths.
3. Accept exact strings from `openframe.gateway.redirect.allowed-uris`.
4. When development tickets are enabled, accept localhost origins for development handoff.
5. Convert an absolute URL on the gateway's own origin to its path and query, provided the resulting path remains safe.
6. Fall back to `/` for missing, malformed, cross-origin, or unsafe targets.

The resolver uses exact allow-list matching rather than prefix matching. The signup and join-return endpoints call the same allow-list decision before forwarding a ticket or an error value. Unsafe signup targets fall back to `openframe.gateway.oauth.signup-continue-page`; unsafe join targets fall back to `openframe.gateway.oauth.join-cancel-page`.

```mermaid
flowchart TD
    Start["Requested redirect target"] --> Present{{"Target present?"}}
    Present -->|"No"| Referer["Use request Referer"]
    Present -->|"Yes"| Candidate["Use redirectTo"]
    Referer --> Safe["Apply redirect policy"]
    Candidate --> Safe
    Safe --> Relative{{"Safe relative path?"}}
    Relative -->|"Yes"| Accept["Accept target"]
    Relative -->|"No"| AllowList{{"Exact allow-listed URI?"}}
    AllowList -->|"Yes"| Accept
    AllowList -->|"No"| Localhost{{"Development localhost?"}}
    Localhost -->|"Yes"| Accept
    Localhost -->|"No"| SameOrigin{{"Same-origin absolute URL?"}}
    SameOrigin -->|"Yes"| Path["Reduce to safe path and query"]
    SameOrigin -->|"No"| Root["Use root path"]
    Path --> Accept
```

## Native Apple Flows

Native exchange accepts an identity token, authorization code, optional tenant ID, nonce, and optional profile names. If a tenant ID is omitted, the service discovers the tenant from the verified identity token. This supports Apple relay addresses, which may not be known to the client during email-based discovery.

If the identity is valid but has no account, the exchange reports `registration_required` with HTTP `409`. Native registration then creates the tenant from the verified identity and client-supplied organization data and immediately reuses the same authorization code for exchange. Discovery does not spend that code, so authorization-code replay protection remains effective.

The mobile feature flag gates both Apple endpoints. Input validation occurs before service calls, and service failures are intentionally mapped to compact client-facing status responses rather than leaking upstream details.

## Signup and Consent Handoffs

The mobile signup flow keeps the pending identity server-side. The authorization service sends the browser or sheet to `/oauth/signup-continue`, where the controller validates the requested native target before attaching the opaque signup ticket. The client later posts the ticket and organization details to `/oauth/login/sso/complete`. On success, the controller creates a `devTicket`; the existing `/oauth/dev-exchange` path completes token delivery.

The `/oauth/join-return` endpoint applies the same target policy to consent cancellation and expiration. An optional reason is encoded as an `error` query parameter only after the target passes the exact allow-list check. This lets native clients distinguish user cancellation from an expired handoff without allowing an arbitrary redirect.

## Extensibility and Spring Conditions

The module is designed for deployment-specific overrides:

- `OAuthBffController` is conditional on `openframe.gateway.oauth.enable=true`.
- `DefaultRedirectTargetResolver` is active only when another `RedirectTargetResolver` is not present.
- `InMemoryOAuthDevTicketStore` is active only when another `OAuthDevTicketStore` is not present.
- `NoopForwardedHeadersContributor` is primary only when no custom `ForwardedHeadersContributor` is present.

A production deployment that runs multiple instances should provide a shared `OAuthDevTicketStore` when one-time tickets can be created on one instance and consumed on another. The in-memory implementation is process-local and is best suited to single-instance, development, or explicitly sticky deployments.

## Configuration

The controller and default implementations read these properties:

| Property | Default | Effect |
| --- | --- | --- |
| `openframe.gateway.oauth.enable` | No default | Enables the controller when set to `true`. |
| `openframe.gateway.oauth.state-cookie-ttl-seconds` | `180` | Lifetime of the OAuth state cookie. |
| `openframe.gateway.oauth.dev-ticket-enabled` | `false` | Enables development ticket behavior and localhost ticket targets. |
| `openframe.gateway.oauth.dev-ticket-ttl-seconds` | `120` | Lifetime of in-memory one-time tickets. |
| `openframe.gateway.oauth.mobile-auth-enabled` | `true` | Enables mobile auth and native Apple endpoints. |
| `openframe.gateway.oauth.signup-continue-page` | `/auth/sso-continue` | Fallback for unsafe signup handoff targets. |
| `openframe.gateway.oauth.join-cancel-page` | `/auth/login` | Fallback for unsafe join-return targets. |
| `openframe.gateway.redirect.allowed-uris` | Empty | Comma-separated exact redirect URI allow-list. An empty value allows no exact external URI. |
| `openframe.auth.error-url` | Required by the controller | Destination for browser callback errors. |

Property names and defaults shown here are taken from the provided component implementations. Provider URLs, client credentials, token endpoints, and authorization-server behavior are configured by the injected OAuth and authorization-service layers.

## Error Semantics and Observability

Callback failures are logged with the exception and redirected to the configured error URL with a stable error-code reference. Refresh failures distinguish invalid credentials, typed upstream failures, and unexpected failures to preserve useful HTTP semantics while avoiding accidental cookie deletion. Mobile signup and Apple failures log a warning and return a constrained status or error body.

The controller uses reactive `Mono` pipelines throughout. Ticket creation, token exchange, revocation, and refresh therefore remain non-blocking at the HTTP boundary. The in-memory ticket store uses `ConcurrentHashMap`, removes expired entries when new tickets are created, and removes a ticket before checking expiry during consumption, which guarantees single-use behavior even when the ticket is stale.

## Security Considerations

- Keep OAuth state cookies short-lived and ensure the state value is validated by the service before code exchange.
- Configure exact native callback URIs in `openframe.gateway.redirect.allowed-uris`; do not rely on broad origins.
- Keep development tickets disabled in deployments that do not require them.
- Use a shared ticket store for horizontally scaled deployments.
- Treat token response headers as a mobile or development compatibility mechanism, not as the default browser transport.
- Preserve cookies on rejected refresh responses unless the request has no token at all; this avoids refresh-race session loss.
- Keep the default no-op forwarded-header contributor only when the surrounding deployment does not require trusted proxy metadata.
- Ensure the configured authentication error URL is trusted because callback failures redirect there.

## Source Components

The documented implementation is available in the repository:

- [`OAuthBffController`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-oauth/src/main/java/com/openframe/security/oauth/controller/OAuthBffController.java)
- [`DefaultRedirectTargetResolver`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-oauth/src/main/java/com/openframe/security/oauth/service/redirect/DefaultRedirectTargetResolver.java)
- [`InMemoryOAuthDevTicketStore`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-oauth/src/main/java/com/openframe/security/oauth/service/InMemoryOAuthDevTicketStore.java)
- [`NoopForwardedHeadersContributor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-oauth/src/main/java/com/openframe/security/oauth/headers/NoopForwardedHeadersContributor.java)

The module also relies on shared `Security Core`, authorization-service, cookie, exception, and OAuth service contracts represented in the supplied module tree. Refer to the platform's service configuration documentation for deployment-specific provider credentials and infrastructure settings.
