# Oauth Bff Flow

The Oauth Bff Flow module is the reactive HTTP boundary for browser, mobile, and native Apple authentication. It exposes the `/oauth` routes, coordinates authorization-code and refresh-token operations through the Oauth BFF service, manages authentication cookies, and applies redirect policy before returning users or tokens to a client.

The module is implemented by `OAuthBffController` in the `openframe-security-oauth` library. It is enabled only when `openframe.gateway.oauth.enable` is `true`.

## Purpose And Responsibilities

Oauth Bff Flow concentrates client-facing authentication orchestration in one Spring WebFlux controller. Its responsibilities are:

- Starting browser and mobile authorization-code flows.
- Persisting and clearing short-lived OAuth state in cookies.
- Handling the authorization-server callback and converting failures into an error redirect.
- Refreshing and revoking tokens using either secure cookies or mobile headers.
- Completing native Sign in with Apple exchange and registration flows.
- Passing mobile login and signup results through opaque, one-time development tickets.
- Enforcing redirect allow-list checks before app-controlled data is appended to a redirect URI.
- Returning authentication cookies and, where appropriate, access and refresh token headers.

The controller does not implement provider exchange, tenant lookup, token rotation, or tenant registration itself. Those operations are delegated to `OAuthBffService`. Cookie formatting is delegated to `CookieService`; ticket lifecycle is delegated to `OAuthDevTicketStore`; and redirect validation is delegated to `RedirectTargetResolver`.

## Runtime Architecture

```mermaid
flowchart LR
    Browser["Browser Client"] --> Controller["Oauth Bff Flow Controller"]
    Mobile["Mobile Client"] --> Controller
    Apple["Native Apple Client"] --> Controller
    Controller --> BffService["Oauth BFF Service"]
    Controller --> CookieService["Cookie Service"]
    Controller --> TicketStore["Development Ticket Store"]
    Controller --> RedirectResolver["Redirect Target Resolver"]
    BffService --> AuthorizationServer["Authorization Server"]
    BffService --> TenantData["Tenant And Token Data"]
    Controller --> ClientRedirect["Client Redirect Or HTTP Response"]
```

### Activation And Construction

`OAuthBffController` is a required-arguments Spring component with the `/oauth` request prefix. It is conditionally registered by the following property:

```yaml
openframe:
  gateway:
    oauth:
      enable: true
```

The controller receives four collaborators:

| Collaborator | Role in Oauth Bff Flow |
| --- | --- |
| `OAuthBffService` | Builds authorization redirects, processes callbacks, refreshes and revokes tokens, and performs Apple and signup operations. |
| `OAuthDevTicketStore` | Creates and consumes opaque one-time tickets used to transfer tokens to mobile clients. |
| `CookieService` | Adds and clears authentication, state, and stale OAuth cookies. |
| `RedirectTargetResolver` | Determines whether a redirect URI is allowed and whether it can receive a development ticket. |

## Configuration Surface

The controller reads the following configuration values:

| Property | Default | Effect |
| --- | --- | --- |
| `openframe.gateway.oauth.enable` | No default | Must be `true` for the controller to be registered. |
| `openframe.gateway.oauth.state-cookie-ttl-seconds` | `180` | Lifetime of the state cookie created during login and continue flows. |
| `openframe.gateway.oauth.dev-ticket-enabled` | `false` | Enables development-ticket exchange independently of mobile authentication. |
| `openframe.gateway.oauth.mobile-auth-enabled` | `true` | Enables mobile-specific authentication, Apple routes, signup completion, and mobile auth behavior. |
| `openframe.auth.error-url` | Required | Destination for callback failures, with an error reference appended. |
| `openframe.gateway.oauth.signup-continue-page` | `/auth/sso-continue` | Fallback when a signup handoff target is not allow-listed. |
| `openframe.gateway.oauth.join-cancel-page` | `/auth/login` | Fallback when a mobile join-return target is not allow-listed. |

The controller also depends on the redirect allow-list used by `RedirectTargetResolver`. The exact property that configures that resolver is outside the supplied component.

## Endpoint Inventory

All routes below are relative to `/oauth`.

| Method | Route | Primary Use | Success Behavior |
| --- | --- | --- | --- |
| `GET` | `/login` | Start browser or mobile authorization | Returns `302 Found` to the provider and sets an OAuth state cookie. |
| `GET` | `/continue` | Start authorization without clearing the current auth session | Returns `302 Found` to the provider and sets an OAuth state cookie. |
| `GET` | `/callback` | Finish the authorization-code flow | Redirects to the resolved client target, or to the configured error URL on failure. |
| `POST` | `/refresh` | Refresh access and refresh tokens | Returns `204 No Content` with cookies and optional token headers. |
| `GET` | `/logout` | Revoke the refresh token and clear auth cookies | Returns `204 No Content` with clearing cookies. |
| `POST` | `/apple/native-exchange` | Exchange native Apple credentials | Returns `204 No Content` with cookies and token headers, `409` for registration-required, or an error status. |
| `POST` | `/apple/native-register` | Register a tenant from a native Apple identity and sign in | Returns `204 No Content` with cookies and token headers. |
| `GET` | `/signup-continue` | Validate and forward a signup handoff ticket | Returns `302 Found` to an allow-listed target or web continuation page. |
| `GET` | `/join-return` | Return from the mobile consent page | Returns `302 Found` to an allow-listed target, optionally carrying an error reason. |
| `POST` | `/login/sso/complete` | Complete mobile signup from a server-side ticket | Returns a JSON object containing a development ticket. |
| `GET` | `/dev-exchange` | Exchange a one-time ticket for token headers | Returns `204 No Content` with access and refresh token headers. |

## Browser Login Flow

The login endpoint clears stale session material before starting a new authorization attempt. It clears SAS cookies, removes stale OAuth state cookies, and asks `OAuthBffService` to build an authorization redirect. The service receives the tenant, optional redirect target, optional provider, and a mobile-auth flag gated by `mobileAuthEnabled`.

The returned authorization data includes a state value and provider URL. The controller signs the state data into a state JWT, stores it in a state cookie for the configured TTL, and responds with a `302 Found` and `Location` header.

```mermaid
sequenceDiagram
    participant Client as Browser Client
    participant Controller as Oauth Bff Flow
    participant Service as Oauth BFF Service
    participant Provider as Authorization Server

    Client->>Controller: GET /oauth/login
    Controller->>Controller: Clear auth and stale state cookies
    Controller->>Service: Build authorization redirect
    Service-->>Controller: State data and provider URL
    Controller->>Controller: Build state JWT and state cookie
    Controller-->>Client: 302 Found with Location and state cookie
    Client->>Provider: Follow authorization URL
```

The `/continue` endpoint follows the same redirect construction path but intentionally does not clear established authentication cookies. This supports a continuation flow after SSO finalization when an authenticated principal already exists.

## Callback Processing

The callback accepts `code` and `state`, then delegates the exchange and validation to `OAuthBffService.handleCallback`. On success, the controller determines whether the result should be delivered through a development ticket or browser cookies.

The result carries the redirect target, tokens, and mobile-auth indication. A development ticket is appended only when ticket issuance is enabled and `RedirectTargetResolver.canReceiveDevTicket` approves the target. For a mobile handoff, the browser receives no authentication cookies; the app obtains tokens through `/oauth/dev-exchange`. This prevents the browser and app from sharing a rotated refresh token.

For a browser flow, the controller sets authentication cookies on the redirect response and clears the matching OAuth state cookie. If the callback fails, the controller maps `AuthFlowException` to its contained `AuthErrorCode`; all other failures become `SSO_LOGIN_FAILED`. It then redirects to `openframe.auth.error-url` with a `ref` query parameter.

```mermaid
flowchart TD
    Callback["Authorization Callback"] --> Handle["Handle Code And State"]
    Handle --> Valid{{"Callback Succeeds?"}}
    Valid -->|"No"| ErrorCode["Resolve Auth Error Code"]
    ErrorCode --> ErrorRedirect["Redirect To Configured Error URL"]
    Valid -->|"Yes"| Target["Resolve Safe Redirect Target"]
    Target --> Ticket{{"Ticket Allowed And Enabled?"}}
    Ticket -->|"Yes"| CreateTicket["Create One-Time Development Ticket"]
    CreateTicket --> AppRedirect["Redirect With Ticket"]
    Ticket -->|"No"| BrowserCookies["Set Auth Cookies And Clear State"]
    BrowserCookies --> BrowserRedirect["Redirect To Client"]
```

## Refresh And Logout Semantics

### Refresh

`POST /oauth/refresh` accepts a tenant identifier optionally. The refresh token is read from the `REFRESH_TOKEN` cookie first. If that cookie is absent, the controller reads the `REFRESH_TOKEN_HEADER` request header, which supports mobile clients.

The controller selects the service operation as follows:

- With `tenantId`, call `refreshTokensPublic`.
- Without `tenantId`, call `refreshTokensByLookup`.

Token headers are included when development tickets are enabled, or when the request used the mobile header and mobile authentication is enabled. Successful responses set authentication cookies and return `204 No Content`.

A missing token returns `401` and clears auth cookies. An invalid or rejected refresh token returns `401` without clearing cookies. Preserving cookies is deliberate: with refresh-token rotation, a concurrent request may contain an older token after another request has already installed a newer one. Clearing cookies in the losing response could destroy the valid session created by the winning response.

Upstream refresh failures retain their HTTP status through `RefreshUpstreamException`. Unexpected failures become `502 Bad Gateway`.

### Logout

`GET /oauth/logout` always prepares clearing authentication cookies. It takes the refresh token from the cookie when available, otherwise from the mobile refresh-token header. It then revokes the token through the tenant-specific or lookup-based service operation and returns `204 No Content` with clearing headers.

## Native Apple Flows

Native Apple routes are unavailable with `mobileAuthEnabled=false`, in which case they return `404`.

### Native Exchange

`POST /oauth/apple/native-exchange` requires an identity token and authorization code. A tenant identifier is optional:

- If supplied, the controller exchanges credentials for that tenant.
- If absent, the service discovers the tenant from the verified Apple identity token. This supports relay addresses created by Apple's Hide My Email feature.

If the identity has no account, the service raises `AppleNativeRegistrationRequiredException`, and the controller returns `409` with `registration_required`. Successful exchanges return `204 No Content`, authentication cookies, and token headers. Validation failures return `400`; other exchange failures return `401`.

### Native Registration

`POST /oauth/apple/native-register` requires identity token, authorization code, tenant name, and tenant domain. The service creates the tenant from the verified identity and supplied organization data, then performs the regular exchange using the same authorization code. This preserves authorization-code replay protection because discovery does not consume the code before registration.

A `BadRequestException` returns `400` with the service error message. Other failures return `401`. Successful registration uses the same cookie and token-header response shape as native exchange.

```mermaid
sequenceDiagram
    participant App as Native Apple App
    participant Controller as Oauth Bff Flow
    participant Service as Oauth BFF Service
    participant Apple as Apple Identity

    App->>Controller: POST /oauth/apple/native-exchange
    Controller->>Service: Discover tenant when tenantId is absent
    Service->>Apple: Verify identity token
    Apple-->>Service: Verified identity
    Service-->>Controller: Tenant or registration required
    alt Account exists
        Controller->>Service: Exchange identity and authorization code
        Service-->>Controller: OpenFrame tokens
        Controller-->>App: 204 with cookies and token headers
    else Account missing
        Controller-->>App: 409 registration_required
    end
```

## Mobile Signup And Ticket Handoffs

The mobile flow avoids placing tokens in a WebView response. Instead, the server stores the pending identity behind an opaque ticket and the controller later returns a one-time development ticket.

`GET /oauth/signup-continue` is an allow-list hop. It appends `signupTicket` only when the requested redirect is approved. Otherwise, it falls back to `signupContinuePage` and does not forward the ticket to an untrusted target.

`GET /oauth/join-return` applies the same redirect policy for the final consent-page return. An optional reason is encoded as an `error` query parameter only for an allow-listed target. An unapproved target falls back to `joinCancelPage`.

`POST /oauth/login/sso/complete` validates the submitted ticket, tenant name, and tenant domain. It asks the service to complete signup, creates a development ticket from the resulting tokens, and returns it in a JSON response. The mobile client can then use `/oauth/dev-exchange`.

`GET /oauth/dev-exchange` is enabled when either development tickets or mobile authentication is enabled. It consumes the submitted ticket exactly once. A valid ticket produces `204 No Content` with access and refresh token headers; an unknown or already-consumed ticket produces `404`.

```mermaid
flowchart LR
    WebView["Mobile WebView"] --> Continue["Signup Continue Hop"]
    Continue --> Allow{{"Redirect Allow-Listed?"}}
    Allow -->|"Yes"| App["Native App Target"]
    Allow -->|"No"| WebPage["Web Continuation Page"]
    App --> Complete["POST SSO Signup Complete"]
    Complete --> Service["Complete Signup In Service"]
    Service --> Ticket["Create One-Time Dev Ticket"]
    Ticket --> Exchange["GET Dev Exchange"]
    Exchange --> Tokens["Token Headers And Cookies"]
```

## Security And Redirect Policy

Oauth Bff Flow has several security boundaries:

- OAuth state is signed and stored in a short-lived cookie to bind the callback to the initiated flow.
- Stale state cookies are removed before starting login or continue flows.
- Redirect targets are checked by `RedirectTargetResolver` before tickets or error parameters are appended.
- Development tickets are opaque and consumed through a dedicated exchange endpoint rather than returning tokens in a browser redirect.
- Mobile browser sessions avoid receiving auth cookies when tokens are handed to the app through a ticket.
- Refresh-token rejection does not clear cookies, preventing a stale concurrent refresh from invalidating a newer session.
- Explicit logout is the operation that revokes the refresh token and clears an established session.
- Native Apple registration uses verified identity data and the same authorization code for the subsequent exchange.

The controller URL-encodes values appended to `signupTicket` and `error` query parameters. It uses `302 Found` for redirects and `204 No Content` for token-setting responses, keeping token payloads out of response bodies in the normal success paths.

## Error Behavior

| Condition | Response |
| --- | --- |
| OAuth callback raises `AuthFlowException` | Redirect to configured error URL with the exception's error-code reference. |
| OAuth callback raises another exception | Redirect with `SSO_LOGIN_FAILED`. |
| Refresh token is missing | `401`; auth cookies are cleared. |
| Refresh token is rejected | `401`; existing cookies are preserved. |
| Refresh provider fails with a known upstream error | The status carried by `RefreshUpstreamException`. |
| Unexpected refresh error | `502 Bad Gateway`. |
| Mobile Apple identity has no account | `409` with `registration_required`. |
| Native request is incomplete | `400`. |
| Mobile authentication is disabled | `404` for mobile-only routes. |
| Signup or registration service rejects client data | `400` with an error message where explicitly supported. |
| Development ticket is missing or consumed | `404`. |
| Redirect target is not allow-listed | Redirect to the configured web fallback. |

## Reactive Processing Model

Every endpoint returns a Reactor `Mono`. The controller composes asynchronous service operations with `map`, `flatMap`, `then`, `switchIfEmpty`, and typed `onErrorResume` branches. This keeps network operations, token exchange, revocation, and ticket storage non-blocking while allowing endpoint-specific response mapping.

The controller performs lightweight request validation and response construction. Business operations remain in the service layer, which makes the controller the policy and protocol adapter between HTTP clients and the authentication domain.

## Operational Considerations

When diagnosing an authentication issue, inspect the flow in this order:

1. Confirm `openframe.gateway.oauth.enable` is enabled.
2. Confirm the relevant mobile, development-ticket, and state-cookie settings.
3. Check whether the client supplied the refresh token as a cookie or mobile header.
4. Check the redirect allow-list decision for the requested target.
5. Inspect callback and refresh logs, which include failure categories and upstream reasons without changing the response contract.
6. For mobile handoffs, verify that the development ticket is consumed only once and that the target is permitted to receive it.

The most important deployment invariant is that browser and mobile clients must not concurrently own the same rotating refresh token. The callback logic avoids that condition by transferring mobile tokens through a one-time ticket and withholding browser auth cookies for the handed-off mobile flow.

## Source Component

The implementation documented here is `OAuthBffController` in the `com.openframe.security.oauth.controller` package. It is part of the `openframe-security-oauth` library and is the HTTP entry point for the Oauth Bff Flow module.
