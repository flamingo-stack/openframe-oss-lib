# Authorization Service Core

The Authorization Service Core module is the multi-tenant authentication and OAuth 2.0 authorization layer for OpenFrame. It combines Spring Security, Spring Authorization Server, OIDC provider integrations, Redis-backed HTTP sessions, MongoDB-backed OAuth state, tenant-scoped signing keys, and registration flows for password, SSO, invitation, and native mobile clients.

The module is published as `com.openframe.oss:openframe-authorization-service-core` at version `7.3.41`. It is consumed by OpenFrame OSS Tenant, which pins the module at `7.0.11`.

## Responsibilities

The module is responsible for:

- Authenticating users with passwords or configured OIDC providers.
- Issuing, refreshing, revoking, and introspecting OAuth 2.0 and OpenID Connect tokens.
- Keeping authorization state tenant-aware from the incoming request through token issuance.
- Generating and persisting an RSA signing key for each active tenant.
- Serving tenant-specific JWKS and OpenID Connect metadata through Spring Authorization Server.
- Supporting Google, Microsoft, and Apple SSO with dynamically resolved client registrations.
- Supporting invitation acceptance, tenant registration, password reset, and email-less SSO signup.
- Supporting native Sign in with Apple discovery, registration, and custom token grants.
- Persisting sessions in Redis and OAuth authorizations and registered clients in MongoDB.
- Providing extension points for authorization-server customization and registration or user lifecycle processing.

## Architecture Overview

The module has two ordered Spring Security chains. The authorization-server chain handles OAuth endpoints and is evaluated first. The default chain handles the login page, password login, and external OIDC login.

```mermaid
flowchart LR
    Client["Web or Mobile Client"] --> TenantFilter["Tenant Filters"]
    TenantFilter --> Session["Redis Spring Session"]
    TenantFilter --> AuthChains["Ordered Security Chains"]
    AuthChains --> ASChain["Authorization Server Chain"]
    AuthChains --> LoginChain["Login and OIDC Chain"]
    ASChain --> Token["OAuth Tokens and OIDC"]
    LoginChain --> Password["Password Authentication"]
    LoginChain --> SSO["Google, Microsoft, or Apple SSO"]
    Token --> Keys["Tenant Signing Keys"]
    Token --> MongoAuth["Mongo OAuth Authorizations"]
    Password --> Users["Tenant User Services"]
    SSO --> Users
    SSO --> Registration["Tenant and Invitation Registration"]
    Keys --> MongoKeys["Mongo Tenant Keys"]
    Users --> MongoData["Mongo Auth Data"]
```

### Ordered Request Processing

Servlet filters establish tenant context before Spring Security runs:

1. Spring Session replaces the servlet container session with the Redis-backed session.
2. `TenantContextFilter` resolves a tenant from the path, query parameter, or session and stores it in both the session and a thread-local context.
3. `UnknownTenantFilter` runs immediately afterward to reject or handle unknown tenant requests according to the surrounding application configuration.
4. `TenantForwardedPrefixFilter` and `ForwardedHeaderFilter` normalize externally forwarded request information.
5. The appropriate security chain processes the request.
6. `TenantContextFilter` clears the thread-local tenant in a `finally` block.

The context cleanup is essential for servlet thread reuse. A request must never inherit a tenant from an earlier request handled by the same thread.

## Security Chains

### Authorization Server Chain

`AuthorizationServerConfig.authorizationServerSecurityFilterChain` is ordered at `1` and matches Spring Authorization Server endpoints. It configures:

- OAuth 2.0 authorization endpoints and OpenID Connect defaults.
- Multiple issuers, allowing tenant-specific issuer resolution.
- Native Apple and signup-ticket token grants.
- Audited token revocation.
- JWT resource-server validation on the authorization endpoints.
- CSRF exclusion for authorization-server endpoints, while the separate form-login chain retains targeted CSRF protection.
- A browser-only authentication entry point that redirects HTML page requests to sign-in while API-like requests receive an ordinary unauthorized response.
- `AuthorizationServerChainCustomizer` extension points, applied after the library defaults and before the chain is built.

The customizer is intentionally an interface applied only to this chain. A global `Customizer<HttpSecurity>` could unintentionally modify the login chain as well.

### Default Login and OIDC Chain

`SecurityConfig.defaultSecurityFilterChain` is ordered at `2`. It handles:

- The `/login` page and form login.
- Password login through the throttling `AuthenticationManager`.
- OIDC authorization-code login through a dynamically resolved `ClientRegistrationRepository`.
- Public authentication bootstrap routes, including tenant discovery, registration, password reset, SSO initiation, invitations, mobile policy, and discovery documents.
- CSRF protection specifically for `POST /login`.
- SSO-specific failure handling and error responses.

The form-login filter is explicitly post-processed to use the throttling authentication manager. Without this assignment, Spring Security could use a separate manager and bypass failed-login limits.

## Tenant Resolution and Isolation

### Tenant Context

`TenantContext` stores the current tenant ID in a `ThreadLocal`. `TenantContextFilter` resolves tenant identity only for relevant authentication and discovery paths, including:

- `/oauth2/*`
- `/.well-known/*`
- `/connect/*`
- `/login`
- `/userinfo`

Resolution precedence is path segment, `tenant` query parameter, and then the `TENANT_ID` session attribute. Excluded path contexts include `login`, `sso`, `sas`, `public`, and `.well-known` when they appear as candidate tenant segments.

A tenant change invalidates the existing session to prevent cross-tenant session reuse. The special onboarding pseudo-tenant `sso-onboarding` can transition to a real tenant while preserving the authentication context.

The filter does not create sessions by itself. Its request wrapper stamps the tenant only when downstream code creates a new session. This keeps public JWK and discovery requests stateless when possible.

### Dynamic Client Registration

`DynamicClientRegistrationRepository` resolves the tenant from `TenantContext` or the existing session, then delegates to `DynamicClientRegistrationService`. This prevents a provider registration such as `google` or `microsoft` from being globally pinned to the first tenant that used it.

If no tenant is available, or if a registration cannot be built, the repository returns `null`, allowing the OAuth flow to fail without exposing a registration belonging to another tenant.

## Password Authentication

Password authentication is built from three layers:

1. `UserDetailsService` checks that the tenant is active and that OpenFrame login is enabled.
2. It loads an active user by normalized email and tenant.
3. `BCryptPasswordEncoder` verifies the password through a `DaoAuthenticationProvider`.
4. `ThrottlingAuthenticationManager` applies failed-login limits around the password manager.

Users without a password hash cannot authenticate through the password path. This prevents SSO-provisioned users, whose password field may be empty, from accidentally receiving an effective empty password.

`AuthUserPrincipals` is the canonical conversion from an `AuthUser` to Spring Security authorities. Each role becomes a `ROLE_*` authority, so password login, registration login, and custom token grants share the same authorization model.

## OIDC and SSO

### Provider Registration Strategies

`BaseOidcClientRegistrationStrategy` builds a tenant-specific authorization-code registration from effective SSO configuration. It supplies the client ID, decrypted secret, redirect URI, scopes, authorization endpoint, token endpoint, user-info endpoint, and JWKS URI.

Provider-specific strategies add the provider rules:

- **Google** optionally pins the configured issuer URI.
- **Microsoft** permits issuer URLs matching the multi-tenant Microsoft v2 issuer pattern and adds custom validation for that pattern.
- **Apple** generates a short-lived client-secret JWT from the tenant's Apple configuration, uses `client_secret_post`, forces `response_mode=form_post`, and validates Apple's fixed issuer.

`SecurityConfig.ssoJwtDecoderFactory` caches decoders by registration ID, client ID, JWKS URI, and issuer. Including tenant-specific registration data in the cache key avoids reusing one tenant's client configuration for another tenant.

Every decoder applies the standard validator set, the OIDC ID-token validator, and any provider-specific validator supplied by the strategy.

### Email-less SSO Login

`SsoLoginController` starts a provider flow without requiring an email or tenant. The flow runs under the `sso-onboarding` pseudo-tenant. `LoginSsoHandler` then:

1. Validates the signed flow cookie and OAuth state.
2. Extracts the provider and the OIDC identity from the authenticated session.
3. Looks up a previously linked provider subject before trusting the email claim.
4. Requires provider-specific email trust for first-time email routing.
5. Resolves an existing account or auto-provisions a shared-domain account.
6. Sends an unknown identity to registration, or creates a server-side mobile signup ticket.
7. Links the provider subject only after tenant, provider, and account checks succeed.
8. Redirects through `/oauth/continue` with the resolved tenant.

A tenant with its own configured provider is not allowed to authenticate through the generic provider app. The user must use the tenant's configured SSO route instead.

### Invitation SSO

`InvitationRegistrationController` starts invitation acceptance, while `InviteSsoHandler` owns the callback. The flow cookie carries the signed invitation context and redirect information. For a new member, the callback can pause at `SsoJoinController` so the user can confirm the identity and accept terms before account creation.

The invitation ID is also written to the session and compared during completion. This binds the final registration to the session that began the invitation flow and prevents a stolen or stale cookie from completing a different invitation.

## Native Apple Authentication

`AppleNativeDiscoveryController` supports mobile clients that authenticate with Apple natively:

- `POST /oauth/apple/native/discover` verifies a fresh Apple identity token and resolves an existing user or returns `registration_required`.
- `POST /oauth/apple/native/register` verifies the identity, prevents duplicate Apple links and active email accounts, and creates a tenant registration.

The native token endpoint uses a custom Apple grant converter and provider configured by `AuthorizationServerConfig`. The grant uses the same token generator, authorization persistence, claims, and refresh behavior as standard OAuth grants.

`AppleUserParam` handles Apple's one-time `user` form parameter for first-login names. It accepts that fallback only for Apple callbacks and never treats the request parameter as a general-purpose name source.

`AppleTokenRevocationScheduler` periodically finds tokens belonging to deleted or missing users, revokes them with Apple, and removes successful entries. Failed revocations remain available for a later retry.

## OAuth Token Issuance

### Tenant-keyed JWTs

`AuthorizationServerConfig.jwkSource` resolves the current tenant and asks `TenantKeyService` for its active RSA key. A key is created only after the tenant service confirms that the tenant exists. Unknown tenant IDs therefore cannot cause signing-key creation through the public JWKS path.

`TenantKeyService`:

- Generates RSA key pairs with `RsaAuthenticationKeyPairGenerator`.
- Encodes keys as PKCS#8 private PEM and X.509 public PEM through `PemUtil`.
- Encrypts private PEM using the tenant-specific `TENANT_SIGNING_KEY` encryption context.
- Stores the public key, encrypted private key, key ID, and active state in MongoDB.
- Handles concurrent first-use creation by recovering from a duplicate-key race and reading the already stored key.

The resulting `JwtEncoder` and `JwtDecoder` are backed by the tenant's key source. The JWKS response exposes the selected tenant key through the standard Spring Authorization Server machinery.

### Claims

`tokenCustomizer` adds custom claims to access tokens:

- `tenant_id`
- `userId`
- Effective role names
- The audit session claim when an authorization is available

On refresh-token access-token generation, it also attempts to update the user's last-login timestamp. A failure to update that timestamp is logged without preventing token issuance.

### Custom Grants

`AbstractTokenMintingGrantProvider` centralizes the tail of custom grant processing:

1. Start an audited sign-in scope.
2. Resolve and authenticate the user in the concrete provider.
3. Build a principal with canonical `AuthUserPrincipals` authorities.
4. Generate the access token and optional refresh token with the shared generator.
5. Persist the authorization.
6. Return an `OAuth2AccessTokenAuthenticationToken`.

Keeping this path shared ensures Apple-native and signup-ticket grants receive the same claims, token persistence, refresh semantics, and audit behavior as built-in grants.

The concrete grant providers are deliberately constructed inline in `AuthorizationServerConfig`. Publishing them as Spring `AuthenticationProvider` beans would allow Spring Boot to select one as the global provider and break password authentication.

## OAuth Persistence

### Registered Clients

`MongoRegisteredClientRepository` adapts Spring Authorization Server's `RegisteredClient` to the Mongo `MongoRegisteredClient` document. It persists:

- Client identifiers and secrets.
- Client authentication methods and grant types.
- Redirect URIs and scopes.
- PKCE and consent settings.
- Access-token and refresh-token lifetimes.
- Refresh-token reuse policy.

Reads reconstruct Spring `ClientSettings` and `TokenSettings`, preserving the authorization server's runtime behavior across restarts.

### Authorizations and PKCE

`MongoAuthorizationMapper` converts between `OAuth2Authorization` and `MongoOAuth2Authorization`. It persists authorization requests, authorization codes, access tokens, refresh tokens, metadata, session identifiers, and state.

PKCE values receive special handling because persistence can represent dotted and underscored property names differently. The mapper normalizes both forms while saving and restores the values into authorization request attributes and authorization-code metadata while loading.

Stored authorization expiration is updated from token expiration data, allowing expired OAuth records to be managed with a meaningful TTL.

## Session Management

`SessionConfig` configures Spring Session to use Redis rather than Tomcat memory. The session contains authentication-critical state such as:

- OAuth authorization requests.
- Saved `/oauth2/authorize` requests.
- The Spring Security context.
- CSRF tokens.
- The resolved tenant ID.
- Invitation-flow state.

The module keeps the cookie name as `JSESSIONID` and pins the cookie path to the servlet context path. Redis keys use the OpenFrame tenant-key namespace, with a `shared` fallback for deployments without a configured Redis tenant ID.

A lenient JDK serializer discards an individual session attribute that can no longer deserialize, such as after a Spring Security serialization change. The user is required to begin a fresh login rather than receiving a server error for the entire request.

## HTTP Endpoints

The following routes are exposed by the provided controllers. Authentication and authorization for each route are determined by the two security chains and by the service validations behind the controller.

| Route | Method | Purpose |
|---|---:|---|
| `/login` | GET | Render the password login page and initialize the CSRF token. |
| `/` | GET | Render the authorization service index page. |
| `/tenant/discover` | GET | Resolve the tenant and available authentication options for an email. |
| `/tenant/email-available` | GET | Check global active-email availability and email-domain policy. |
| `/tenant/email-domain-allowed` | GET | Evaluate only the email-domain policy. |
| `/oauth/register` | POST | Register a tenant and sign in its owner to the auth-server session. |
| `/oauth/login/sso` | GET | Start email-less SSO. |
| `/oauth/login/sso/pending` | GET | Return the authenticated or ticket-backed pending SSO identity. |
| `/oauth/login/sso/complete` | GET | Complete browser-based SSO tenant registration. |
| `/oauth/login/sso/complete` | POST | Complete mobile SSO registration using a server-side signup ticket. |
| `/oauth/join/pending` | GET | Return the identity and invitation details awaiting SSO consent. |
| `/oauth/join/complete` | GET | Accept terms and create the invitation or shared-domain account. |
| `/oauth/apple/native/discover` | POST | Resolve a tenant from a verified native Apple identity. |
| `/oauth/apple/native/register` | POST | Register a tenant from a verified native Apple identity. |
| `/invitations/accept` | POST | Register by password invitation. |
| `/invitations/accept/sso` | GET | Start SSO invitation acceptance. |
| `/password-reset/request` | POST | Create a password-reset token. |
| `/password-reset/confirm` | POST | Set a new password from a reset token. |
| `/sso/providers/invite` | GET | List providers available for an invitation's tenant. |
| `/sso/providers/registration` | GET | List default providers available for registration. |
| `/mobile/version-policy` | GET | Return enabled mobile version policy with a five-minute public cache. |

Spring Authorization Server additionally exposes its configured OAuth and OpenID Connect endpoints, including authorization, token, revocation, discovery, JWKS, and user-info endpoints as configured by the framework.

## Request and Authentication Flows

### Password Login

```mermaid
sequenceDiagram
    participant Browser
    participant Filters as "Tenant and Session Filters"
    participant Login as "Login Security Chain"
    participant Manager as "Throttling Authentication Manager"
    participant User as "User Service"
    participant Session as "Redis Session"

    Browser->>Filters: GET /login with tenant
    Filters->>Session: Resolve or create tenant session
    Filters->>Login: Render login page and CSRF token
    Browser->>Login: POST /login with credentials
    Login->>Manager: Authenticate username and password
    Manager->>User: Validate active tenant and password hash
    User-->>Manager: Authenticated AuthUser principal
    Manager-->>Login: Authentication success
    Login->>Session: Save security context
    Login-->>Browser: Continue to saved request
```

### SSO Login and Tenant Selection

```mermaid
flowchart TD
    Start["Start Email-less SSO"] --> Cookie["Issue Signed Flow Cookie"]
    Cookie --> Provider["OIDC Provider Authentication"]
    Provider --> Callback["Validate OAuth State and Identity"]
    Callback --> Link{"Existing Subject Link?"}
    Link -->|"Yes"| Account["Resolve Linked Account"]
    Link -->|"No"| Trust["Validate Email Trust"]
    Trust --> Existing{"Existing Email Account?"}
    Existing -->|"Yes"| Account
    Existing -->|"No"| Domain{"Shared Domain Auto-Provision?"}
    Domain -->|"Yes"| Provision["Provision or Request Consent"]
    Domain -->|"No"| Register["Continue to Tenant Registration"]
    Provision --> Continue["Redirect to OAuth Continue"]
    Account --> Tenant["Validate Tenant and Provider"]
    Tenant --> Continue
    Register --> Continue
```

### OAuth Token Issuance

```mermaid
flowchart LR
    Request["Token Request"] --> Client["Resolve Registered Client"]
    Client --> Grant["Standard or Custom Grant"]
    Grant --> User["Resolve AuthUser"]
    User --> Key["Resolve Active Tenant RSA Key"]
    Key --> Claims["Add Tenant, User, Roles, and Audit Claims"]
    Claims --> Tokens["Generate Access and Refresh Tokens"]
    Tokens --> Persist["Persist OAuth Authorization in Mongo"]
    Persist --> Response["Return Token Response"]
```

## Data and Configuration Contracts

### Core DTOs

- `CoreUserRequest` defines validated names, password strength, and an internal SSO picture URL.
- `TenantRegistrationRequest` adds email, tenant name, tenant domain, optional preview-environment number, attribution, and an internal email-preverified flag.
- `PasswordResetDtos.ResetRequest` validates the reset email.
- `PasswordResetDtos.ResetConfirm` validates a reset token and a strong replacement password.
- `SsoLoginInitRequest` carries provider, optional redirect target, and mobile-flow state.
- `SsoInvitationAcceptRequest` carries invitation, provider, optional tenant switch, redirect, and mobile-flow state.
- `TenantDiscoveryResponse` reports tenant identity and the distinction between OpenFrame login and custom providers.
- `TenantAvailabilityResponse` represents availability and optional suggested URLs.

Values such as `emailPreVerified`, generated passwords for SSO users, and server-side signup-ticket identity are not trusted from ordinary client JSON. They are populated only by the corresponding trusted flow.

### Extension Points

The module supplies conditional defaults that applications can replace:

- `DefaultRegistrationProcessor` for tenant, invitation, and auto-provision lifecycle hooks.
- `DefaultUserDeactivationProcessor` for deactivation side effects.
- `DefaultUserEmailVerifiedProcessor` for verified-email side effects.
- `NoopGlobalDomainPolicyLookup` when no application-specific shared-domain lookup is installed.
- `AuthorizationServerChainCustomizer` for authorization-server-only security customization.

## Security Invariants

The implementation relies on the following invariants:

- Every tenant-sensitive key, client registration, user lookup, and token claim is resolved in tenant context.
- Tenant context is cleared after every request.
- Unknown tenants cannot create signing keys through JWKS access.
- Private tenant signing keys are encrypted at rest with a tenant-specific encryption context.
- Password login refuses users without a password hash.
- Failed password attempts pass through the throttling manager.
- OIDC decoder caches include tenant-varying registration properties.
- Provider subject links are preferred over mutable email claims.
- First-time email routing requires provider trust checks.
- Generic provider login is refused when a tenant has its own provider configuration.
- SSO flow cookies are signed, short-lived, and cleared or replaced as flows begin and end.
- Invitation completion is bound to the invitation ID stored in the authenticated session.
- Native mobile signup identity is held server-side behind an opaque ticket.
- OAuth custom grants use the same token generator and persistence path as standard grants.
- PKCE metadata survives Mongo serialization and deserialization.
- Session state is shared through Redis so login flows work across replicas.

## Related Source Files

The following source links are verified paths in this repository and provide the implementation details summarized above:

- [Authorization server configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/config/AuthorizationServerConfig.java)
- [Default security configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/config/SecurityConfig.java)
- [Tenant context filter](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/config/tenant/TenantContextFilter.java)
- [Session configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/config/SessionConfig.java)
- [Dynamic client registration repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/config/DynamicClientRegistrationRepository.java)
- [Tenant key service](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/keys/TenantKeyService.java)
- [Mongo registered-client repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/repository/MongoRegisteredClientRepository.java)
- [SSO login handler](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/security/flow/LoginSsoHandler.java)
- [Invitation SSO handler](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/security/flow/InviteSsoHandler.java)
- [Custom grant token-minting base](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/security/grant/AbstractTokenMintingGrantProvider.java)
- [OAuth authorization mapper](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/service/auth/MongoAuthorizationMapper.java)
- [Tenant discovery controller](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/controller/TenantDiscoveryController.java)
- [Native Apple controller](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-authorization-service-core/src/main/java/com/openframe/authz/controller/AppleNativeDiscoveryController.java)
