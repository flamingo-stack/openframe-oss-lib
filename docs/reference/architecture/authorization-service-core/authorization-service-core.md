# Authorization Service Core

## Purpose

The Authorization Service Core module is the multi-tenant authentication and OAuth 2.0 authorization-server foundation for OpenFrame. It combines Spring Authorization Server, Spring Security form login, tenant-aware OIDC integrations, Redis-backed HTTP sessions, Mongo-backed OAuth state, and application-specific registration flows.

The module is published as `com.openframe.oss:openframe-authorization-service-core` version `7.3.41`. It is consumed by the OpenFrame OSS Tenant service, where it runs as part of the authorization service rather than as a standalone identity provider.

The module is responsible for:

- Issuing, refreshing, introspecting, and revoking OAuth tokens through Spring Authorization Server.
- Signing JWTs with keys associated with the resolved tenant.
- Supporting password login and external OIDC login through Google, Microsoft, and Apple strategies.
- Resolving tenant identity before security processing and preserving it across redirects and sessions.
- Registering tenants and users, accepting invitations, and completing SSO onboarding.
- Supporting native Sign in with Apple and mobile SSO continuation.
- Persisting registered clients, authorization grants, PKCE state, and tokens in MongoDB.
- Storing servlet sessions in Redis so login flows survive restarts and multiple replicas.
- Applying audit, throttling, email trust, account status, and provider-specific security policies.

## Architectural Position

Authorization Service Core is the identity boundary for the OpenFrame platform. Other application services rely on the tokens it issues and on claims such as `tenant_id`, `userId`, `roles`, and the audit session identifier.

The module integrates with several library areas represented in the supplied module tree:

- `data-mongo-common` supplies authentication, tenant, user, invitation, SSO, OAuth, and Apple-token documents.
- `data-mongo-reactive` and `data-mongo-sync` supply repositories and persistence infrastructure.
- `data-redis` supplies Redis key construction and cache/session configuration.
- `core` supplies email policy, validation annotations, client-version properties, redirect-related constants, and shared utilities.
- `core-crypto` supplies the broader encryption and key-management configuration used by the application.
- `security-core` supplies shared JWT, PKCE, access, and security primitives used by neighboring services.
- `audit-core` and `audit-reactive` supply audit abstractions used by authentication and authorization flows.

```mermaid
flowchart LR
    Client["Browser or Mobile Client"] --> TenantFilter["Tenant Resolution Filters"]
    TenantFilter --> SecurityChains["Spring Security Chains"]
    SecurityChains --> Password["Password Authentication"]
    SecurityChains --> OIDC["OIDC Provider Login"]
    SecurityChains --> AuthServer["OAuth Authorization Server"]
    Password --> UserService["User and Tenant Services"]
    OIDC --> UserService
    AuthServer --> TokenIssuer["Tenant JWT and Refresh Token Issuer"]
    TokenIssuer --> MongoAuth["Mongo OAuth Authorization Store"]
    TokenIssuer --> TenantKeys["Tenant Signing Keys"]
    SecurityChains --> RedisSession["Redis Spring Session"]
    UserService --> MongoData["Mongo Authentication Data"]
```

## Runtime Layers

### Tenant Resolution Layer

`TenantContextFilter` extracts the tenant from supported path forms, the `tenant` query parameter, or the existing HTTP session. It stores the result in `TenantContext`, a request-thread `ThreadLocal`, and stamps newly created sessions with `TENANT_ID`. The filter clears the thread-local value in a `finally` block to prevent tenant leakage between requests.

`TenantFilterConfig` places the tenant-related filters relative to Spring Session:

1. Spring Session replaces the servlet container session with the Redis-backed session.
2. `TenantContextFilter` reads and writes the tenant session attribute.
3. The unknown-tenant and forwarded-prefix filters process tenant-aware routing.
4. `ForwardedHeaderFilter` applies trusted forwarding metadata.

A tenant change invalidates an existing session unless the old tenant is the onboarding pseudo-tenant `sso-onboarding`. This prevents an authenticated session for one tenant from being reused for another while preserving the controlled transition from SSO onboarding to the newly created tenant.

### Security Chain Layer

The module defines two ordered security chains:

- `AuthorizationServerConfig` defines the order-one chain for OAuth and OpenID Connect endpoints.
- `SecurityConfig` defines the order-two chain for the login page, form login, and OIDC client login.

`AuthorizationServerChainCustomizer` is a deliberately narrow extension point. Applications can customize the authorization-server chain after the module's settings have been applied without creating a competing chain or accidentally applying authorization-server settings to the login chain.

### Persistence Layer

`MongoRegisteredClientRepository` maps Spring `RegisteredClient` objects to Mongo documents. It preserves client authentication methods, grant types, redirect URIs, scopes, PKCE requirements, consent requirements, token lifetimes, and refresh-token reuse behavior.

`MongoAuthorizationMapper` serializes and restores `OAuth2Authorization` objects. In addition to access and refresh tokens, it preserves authorization requests, authorization codes, session identifiers, and PKCE challenge metadata. The mapper normalizes both dotted and underscored PKCE keys so persisted authorizations remain usable across Spring Security representation differences.

`SessionConfig` configures Spring Session with Redis. It keeps the `JSESSIONID` name and path stable, namespaces session keys through the OpenFrame Redis key builder, and uses lenient JDK deserialization so an obsolete session attribute is discarded instead of failing the entire request.

## OAuth Authorization Server

`AuthorizationServerConfig` builds the order-one security chain around `OAuth2AuthorizationServerConfigurer` and enables OIDC. Multiple issuers are allowed because the issuer and signing keys are tenant-specific.

The chain:

- Requires authentication for authorization-server endpoints.
- Ignores CSRF for those protocol endpoints.
- Disables CORS at this layer.
- Redirects browser page requests to the provider-aware sign-in entry point.
- Returns a plain authentication failure for API-like requests rather than creating a login session.
- Resolves bearer tokens only for the OIDC user-info endpoint. A bearer token presented to an authorization endpoint must not be interpreted as a browser sign-in.
- Applies ordered `AuthorizationServerChainCustomizer` instances before the chain is built.

### Token Generation

The explicit `tokenGenerator` bean mirrors Spring Authorization Server's standard composition:

1. `JwtGenerator` creates tenant-signed JWT access tokens and applies the JWT customizer.
2. `OAuth2AccessTokenGenerator` supplies non-JWT access-token behavior where applicable.
3. `OAuth2RefreshTokenGenerator` creates refresh tokens.

User access tokens include the tenant identifier, user identifier, effective role names, and the audit session claim. Refresh-token use attempts to update the user's last-login timestamp without making token issuance fail if that update is unavailable.

Client-credentials tokens contain `tenant_id` and `token_use=internal-service`. They are issued only when the client identifier matches the service-client identifier derived from the current tenant. This prevents a client belonging to one tenant from obtaining a token signed with another tenant's key.

### Tenant Signing Keys

`jwtEncoder` delegates to `TenantJwtEncoder`, which selects signing material from the current tenant. `jwkSource` publishes only the resolved tenant's public keys and rejects requests without a tenant identifier. `SigningKey` represents a tenant key that signs RS256 input, while `SigningConfiguration` conditionally creates a Cloud KMS signing client when KMS signing is enabled or a valid key template is present.

`PemUtil` parses and emits PKCS#8 private-key and X.509 public-key PEM values. `RsaAuthenticationKeyPairGenerator` creates RSA key pairs using configured algorithm, key size, and secure-random settings and assigns a generated `kid-` identifier.

## Authentication Modes

### Password Login

`UserDetailsService` performs tenant-aware user lookup and rejects login before the lookup result can reveal account details when the tenant is inactive or OpenFrame password login is disabled. Users without a usable password hash are rejected, preventing an SSO-provisioned account from accidentally accepting an empty or placeholder password.

`PasswordEncoder` uses BCrypt. `authenticationManager` wraps a DAO-based password manager with `ThrottlingAuthenticationManager` and `LoginAttemptLimiter`. `SecurityConfig` explicitly installs that manager into the form-login filter so password attempts cannot bypass the failure limits through Spring Boot's global manager wiring.

`AuthSuccessHandler` delegates to the SSO flow handler, records login metrics, updates last-login state, and marks an email verified only when the provider's trust policy allows it. Password failures are audited and are either converted into a structured authorization-flow error or redirected to `/login?error` for invalid credentials.

### OIDC Login

`SecurityConfig` configures the OIDC client login path and uses `DynamicClientRegistrationRepository` to build a client registration for the current tenant at request time. Registration lookup first checks `TenantContext`, then falls back to the tenant stored in the HTTP session.

The decoder factory caches decoders by registration ID, client ID, JWK URI, and issuer. This is important because provider registration IDs such as `google` and `microsoft` are reused across tenants; caching by registration ID alone could pin one tenant's client configuration to a process.

Every provider receives the standard OIDC validator set, including audience validation. Provider strategies add issuer validation where needed:

- `GoogleClientRegistrationStrategy` pins Google's configured issuer.
- `MicrosoftClientRegistrationStrategy` accepts the Microsoft multi-tenant issuer pattern and rejects unrelated issuers.
- `AppleClientRegistrationStrategy` pins Apple's issuer, uses `client_secret_post`, and requests `response_mode=form_post`.

`BaseOidcClientRegistrationStrategy` centralizes authorization-code registration construction, provider properties, scopes, redirect URI, endpoints, and decrypted client-secret retrieval.

### SSO Routing and Trust

`LoginSsoHandler` owns email-less SSO callbacks. It resolves a previously linked provider subject before considering the email claim. For a first association, it requires a provider-specific email trust signal and rejects unverified routing. It also prevents the generic provider from becoming a side door when a tenant has configured its own provider application.

`InviteSsoHandler` owns invitation callbacks. It validates the signed flow cookie, requires an OIDC identity, and either creates the invited user or sends a new member through the optional consent gate. The invitation identifier is bound to the session before the consent page is shown and checked again when the user completes the flow.

`SsoJoinController` is the final consent gate for new SSO users. It reads identity from the authenticated SAS session, not from client-supplied fields, requires terms acceptance, creates or provisions the user, binds the session principal, records the audit event, and redirects through `/oauth/continue`.

## Tenant And Registration Flows

### Tenant Discovery

`TenantDiscoveryController` exposes three read-only discovery operations:

| Route | Purpose |
| --- | --- |
| `GET /tenant/discover?email=...` | Finds tenant and authentication-provider information for an existing email. |
| `GET /tenant/email-available?email=...` | Checks global active-email uniqueness and the configured email-domain policy. |
| `GET /tenant/email-domain-allowed?email=...` | Evaluates only the email-domain policy. |

Email values are normalized to lowercase before service calls. The availability endpoint checks local uniqueness before invoking an external disposable-domain check.

### Password Registration

`TenantRegistrationController` validates a `TenantRegistrationRequest`, delegates tenant creation to `TenantRegistrationService`, and signs the new owner into the authorization-server session through `RegistrationSessionLogin`. The DTO combines `CoreUserRequest` with validated email, tenant name, tenant domain, optional preview-environment information, and attribution data.

`CoreUserRequest` enforces nonblank, Unicode-aware first and last names and a password with minimum length, upper-case, lower-case, digit, and special-character requirements. The `emailPreVerified` flag is ignored during normal JSON binding and is reserved for trusted SSO or verification flows.

### SSO Registration

`SsoLoginController` starts email-less SSO with `GET /oauth/login/sso`. The flow uses a short-lived signed `of_sso_login` cookie and either:

- Completes registration from the authenticated browser session.
- Creates an opaque server-side signup ticket for mobile, because the mobile app cannot receive the browser's auth cookies.

`SsoLoginController` also exposes pending-identity and completion operations for browser and mobile signup. Client input supplies organization details; identity, email, verification state, and provider subject come from the trusted SSO session or server-side ticket.

`AppleNativeDiscoveryController` supports native Apple clients that need tenant discovery before token exchange. It verifies a fresh Apple identity token, resolves a linked account or normalized email, rejects inactive tenants, and provides a registration path for a verified identity with no email-enumeration route. It intentionally does not redeem the single-use authorization code during registration; the subsequent native grant performs the exchange and replay protection.

### Invitation Registration

`InvitationRegistrationController` provides password-based invitation acceptance at `POST /invitations/accept` and starts SSO invitation acceptance at `GET /invitations/accept/sso`. The SSO route clears stale authentication state, creates a signed flow payload, writes the flow cookie, and redirects to the provider authorization route.

`SsoDiscoveryController` reports effective providers for an invitation or default providers for registration. Invitation provider lookup validates that the invitation is still acceptable before returning the tenant's providers.

## Custom OAuth Grants

The authorization server registers custom token-endpoint converters and providers for native Apple exchange and signup-ticket exchange. Both use the same minting path through `AbstractTokenMintingGrantProvider`:

1. Authenticate and audit the custom credential.
2. Resolve the user and authenticated OAuth client.
3. Build a user principal with the same `ROLE_*` authorities used by password login.
4. Generate an access token and, when allowed by the registered client, a refresh token.
5. Persist the authorization through `OAuth2AuthorizationService`.
6. Return the standard `OAuth2AccessTokenAuthenticationToken` response.

Keeping this tail shared ensures custom grants receive the same claims, refresh behavior, persistence semantics, and audit lifecycle as built-in grants. Custom authentication providers are constructed inline rather than exposed as Spring beans to avoid changing Spring Boot's global password-authentication manager composition.

## SSO Flow State And Cookies

`SsoCookiePayload` defines the common signed payload shape containing OAuth state and expiry. `SsoRegistrationConstants` defines the onboarding pseudo-tenant, invitation-session binding attribute, ten-minute flow-cookie lifetime, and provider authorization path.

`AuthStateUtils` prevents abandoned flow cookies from competing with new flows, clears all flow cookies on failure, and invalidates the HTTP session when a complete authentication reset is required. `Redirects` centralizes absolute redirects and the `/oauth/continue` BFF hop used after a tenant has been selected.

The principal flow is:

```mermaid
sequenceDiagram
    participant Browser
    participant Auth as "Authorization Service"
    participant IdP as "OIDC Provider"
    participant Store as "Redis and Mongo"

    Browser->>Auth: Start login or invitation flow
    Auth->>Store: Store session and signed flow state
    Auth-->>Browser: Redirect to provider
    Browser->>IdP: Authenticate
    IdP-->>Browser: Redirect or form_post callback
    Browser->>Auth: OIDC callback with provider response
    Auth->>Store: Load session, flow cookie, and tenant registration
    Auth->>Auth: Validate state, issuer, audience, trust, and account status
    Auth->>Store: Persist principal, authorization, and audit state
    Auth-->>Browser: Redirect to consent, continuation, or client callback
```

## Apple Integration

`AppleSSOProperties` models the fixed Apple issuer and supports either a configured `.p8` private key or Cloud KMS signing. With KMS enabled, the private-key property is ignored and the configured KMS key version is used for ES256 client-secret signing.

`AppleClientRegistrationStrategy` creates a request-time client secret, uses Apple's required client authentication method, and adds form-post response mode. `AppleUserParam` handles Apple's one-time `user` form parameter for first-login names, and only applies that untrusted fallback to Apple callbacks.

`AppleTokenRevocationScheduler` periodically revokes stored Apple tokens belonging to deleted or missing users. Failed revocations remain stored for a later retry, which allows account deletion and Apple revocation to be decoupled without losing compliance work.

## Operational Endpoints And Policies

### Login And Public Endpoints

`LoginController` renders `/login` and the root page. It eagerly initializes the CSRF token when rendering the login form so the session cookie can be emitted before the response is committed. It optionally exposes password-reset and reCAPTCHA configuration to the view.

`PasswordResetController` exposes:

- `POST /password-reset/request`, returning `202 Accepted` after requesting a reset token.
- `POST /password-reset/confirm`, returning `204 No Content` after changing the password.

`ResetTokenUtil` creates 32-byte cryptographically secure URL-safe reset tokens. Password reset DTOs apply email and password validation before the service layer is called.

`MobileVersionPolicyController` serves `GET /mobile/version-policy` when the policy is enabled, with public caching for five minutes. It returns the minimum bundle version and platform-specific latest versions and store URLs.

### Extension Processors

The module provides conditional no-op processors so applications can add behavior without replacing core registration or user-state services:

- `DefaultRegistrationProcessor` supports pre- and post-registration hooks for tenant, invitation, and auto-provisioning flows.
- `DefaultUserDeactivationProcessor` is called after user deactivation.
- `DefaultUserEmailVerifiedProcessor` is called after email verification.
- `NoopGlobalDomainPolicyLookup` provides an empty global-domain policy when no application-specific lookup is configured.

Applications can provide their own bean to replace each conditional default.

## Security Invariants

The following invariants are central to the module's design:

1. **Tenant isolation:** tenant context is resolved before security processing, stored in the session when appropriate, and cleared from the thread after every request.
2. **Session isolation:** changing tenants invalidates a normal existing session; only the controlled onboarding transition preserves it.
3. **Key isolation:** JWT signing and JWK publication use the current tenant's key set.
4. **Service-token isolation:** client-credentials tokens are issued only to the current tenant's own service client.
5. **OIDC audience validation:** every provider validates that the ID token was minted for the dynamically resolved client.
6. **Provider issuer validation:** Google and Apple use fixed issuer validation, while Microsoft uses a constrained multi-tenant issuer pattern.
7. **SSO subject precedence:** a previously linked provider subject takes precedence over a mutable email claim.
8. **Email trust before routing:** first-time email-based account routing requires provider-specific trust evidence.
9. **Password safety:** users without a password hash cannot authenticate through password login.
10. **Flow binding:** signed flow cookies, OAuth state, session bindings, and short expiries prevent stale or cross-flow completion.
11. **PKCE preservation:** Mongo persistence retains PKCE challenge data through authorization-code storage and restoration.
12. **Consistent principals:** password login, SSO, registration, and custom grants use the same role-to-authority mapping.
13. **Audit consistency:** successful and failed authentication paths record provider, account, session, and refusal context through the shared audit abstractions.

## Component Inventory

### Configuration

- `AuthorizationServerConfig`: OAuth and OIDC server chain, token generation, JWT encoder and decoder, claims, password authentication, and service-token policy.
- `AuthorizationServerChainCustomizer`: ordered customization hook for the authorization-server chain.
- `SecurityConfig`: login chain, CSRF scope, form login, OIDC login, failure handlers, and per-registration JWT decoder factory.
- `DynamicClientRegistrationRepository`: tenant-aware request-time OIDC client lookup.
- `SessionConfig`: Redis session repository, cookie identity, key namespace, and tolerant deserialization.
- `TenantFilterConfig`: ordering for tenant and forwarded-header filters.
- `TenantContext`: request-thread tenant holder.
- `TenantContextFilter`: tenant extraction, session stamping, tenant switching, and cleanup.
- `AppleSSOProperties`: Apple configuration, native client IDs, and KMS settings.

### Controllers And DTOs

- Login, password reset, tenant discovery, tenant registration, invitation registration, SSO discovery, SSO login, SSO join, Apple native discovery, and mobile version policy controllers expose the public authentication and onboarding surface.
- `CoreUserRequest`, `TenantRegistrationRequest`, `PasswordResetDtos`, `SsoLoginInitRequest`, `SsoInvitationAcceptRequest`, `TenantDiscoveryResponse`, and `TenantAvailabilityResponse` define validated transport contracts.

### Security And Flow Handlers

- `AuthSuccessHandler`: shared success processing and last-login updates.
- `LoginSsoHandler`: email-less SSO callback routing and account linking.
- `InviteSsoHandler`: invitation callback completion and optional consent gate.
- `AbstractTokenMintingGrantProvider`: shared custom-grant token minting.
- `AuthUserPrincipals`, `SsoAuthentication`, and `OidcUserUtils`: canonical principal, authentication, email, name, and picture handling.
- `AuthStateUtils`, `SsoRegistrationConstants`, and `Redirects`: flow-state lifecycle and continuation redirects.

### Keys, Persistence, And Support Utilities

- `PemUtil`, `RsaAuthenticationKeyPairGenerator`, `SigningConfiguration`, and `SigningKey`: RSA and KMS signing support.
- `MongoRegisteredClientRepository` and `MongoAuthorizationMapper`: Mongo persistence adapters for OAuth clients and grants.
- `ResetTokenUtil`: secure password-reset token generation.
- `ClientIp`, `DownloadCookieReader`, and `RecaptchaSessionCookie`: request metadata, attribution, and password-login telemetry support.
- `AppleKmsConfiguration` and `AppleTokenRevocationScheduler`: Apple-specific key management and token lifecycle operations.

## Published Contract

The module's public contract includes its Spring beans, security filter chains, OAuth endpoints, tenant-aware login routes, registration DTOs, JWT claims, custom grant behavior, and extension interfaces. The published Maven artifact is version `7.3.41` in the current repository snapshot.

Because OpenFrame OSS Tenant consumes this artifact, changes to public authentication routes, token claims, grant types, signing behavior, session semantics, or extension interfaces should be treated as cross-service compatibility changes.