# Security Core

## Purpose

The Security Core module provides the shared authorization, authentication, JWT, OAuth, and PKCE primitives used by OpenFrame services. It is published as `com.openframe.oss:openframe-security-core` at version `7.3.41`.

The module has two complementary responsibilities:

- Establish the authenticated request context for services behind the gateway.
- Evaluate what the authenticated principal may do, where the principal may do it, and how refusals are represented to clients.

It also supplies reusable cryptographic helpers for RSA JWT keys and OAuth Proof Key for Code Exchange (PKCE) flows. The module does not expose a controller surface of its own. Instead, Spring Boot services import its configuration and use its types in filters, method-security annotations, authorization services, GraphQL resolvers, and asynchronous work.

## Architecture Overview

Security Core is organized around four layers: transport authentication, access resolution, authorization enforcement, and security utilities.

```mermaid
flowchart TD
    Request["HTTP Request"] --> GatewayConfig["Gateway Authentication Configuration"]
    GatewayConfig --> JwtDecoder["Gateway-Verified JWT Decoder"]
    JwtDecoder --> Authentication["Spring Authentication"]
    Authentication --> AccessResolver["Token Access Resolver"]
    AccessResolver --> HasAccess["Resolved Access"]
    HasAccess --> CustomerScope["Customer Scope"]
    HasAccess --> RoleHierarchy["Access Role Hierarchy"]
    RoleHierarchy --> MethodSecurity["Method Security and Access Checks"]
    CustomerScope --> ArgumentGuard["Customer Argument Guard"]
    MethodSecurity --> Denial["Explained or Permission-Aware Denial"]
    ArgumentGuard --> Denial
    JwtConfig["JWT Key Configuration"] --> JwtEncoder["JWT Encoder and Decoder"]
    JwtConfig --> JwtDecoder
    Pkce["PKCE Utilities"] --> OAuthFlow["OAuth Authorization Flow"]
```

### Runtime Boundaries

`GatewayAuthSecurityConfig` is the servlet entry point. It enables web security and method security, installs a resource-server JWT configuration, and imports `AccessSecurityConfiguration`. The HTTP chain permits requests at the request-matcher layer because authorization is delegated to authentication-aware method checks and service-specific access rules.

The access package then turns an authenticated principal into a resolved `Access` value. That value carries both the principal type and the role or permission scope. `CallerCustomers` and `CustomerArguments` apply the customer boundary independently of ordinary permission checks, preventing a caller with a valid permission from crossing an assigned customer scope.

## Authentication Configuration

### Gateway Authentication

`GatewayAuthSecurityConfig` configures services that receive gateway-verified tokens:

- Enables Spring Web Security and method security.
- Disables CSRF and CORS handling in this shared servlet configuration.
- Configures OAuth2 resource-server JWT authentication.
- Uses `GatewayVerifiedJwtDecoder` to validate the gateway-issued token.
- Maps standard scopes to `SCOPE_*` authorities.
- Maps the token's `roles` claim to bare authorities such as `ADMIN`, `OWNER`, and `AGENT`.
- Switches to an access-aware token converter when `openframe.access.mode` is `shadow` or `enforce`.
- Installs an access-aware authentication entry point and the shared role hierarchy.

The mode property has three operational states:

| Mode | Authentication behavior | Intended use |
|---|---|---|
| `off` | Uses the legacy JWT authority mapping. | Preserve existing token-role behavior. |
| `shadow` | Resolves access through `TokenAccessResolver` without making the new access model authoritative for enforcement. | Observe the future model while limiting behavior changes. |
| `enforce` | Uses resolved access and requires the resolver to be available. | Make catalogue permissions and scope authoritative. |

If a non-`off` mode is selected and the access resolver is unavailable, `authenticationConverter` obtains the resolver as a required dependency. This makes configuration failure visible at startup rather than silently falling back to legacy authorization.

### Access-Denied Observation

`AccessDeniedObserver` is a small extension point for services that need to observe `AccessDeniedException` instances. The interface separates denial observation from the security chain, allowing a service to record, transform, or audit denials without coupling the core module to a particular logging or audit implementation.

## Access Model

### Resolved Access

`HasAccess` marks an authentication object that carries a resolved `Access`. Code that needs the access decision can depend on this interface rather than on a particular authentication implementation.

The resolved access is used by:

- `LegacyRoles` to derive compatibility authorities.
- `CallerCustomers` to determine the caller's customer boundary.
- Access checks and method-security expressions to evaluate catalogue permissions.
- Service code that needs to distinguish staff, Mingo, device, API-key, or other principal types.

### Catalogue Permissions

`Permissions` is the stable constant catalogue used by authorization annotations such as `@RequiresPermission`. Permissions are grouped by area and level, including devices, remote sessions, software, scripts, monitoring, tickets, time entries, knowledge base, customers, cloud tenants, users and roles, API keys, settings, audit log, billing, and Mingo.

Most areas expose `VIEW` and `MANAGE`. `OWNERSHIP_TRANSFER` is intentionally separate: ownership transfer belongs to the Owner and is not implied by the general Admin permissions.

### Role Hierarchy

`AccessRoleHierarchy.create()` builds a hierarchy without a `ROLE_` prefix. It preserves legacy behavior while allowing catalogue permissions to be used consistently:

- A area's `MANAGE` permission implies its `VIEW` permission when both levels exist.
- `OWNER` implies `ADMIN` and `OWNERSHIP_TRANSFER`.
- `ADMIN` implies `STAFF` and the highest catalogue permission for every area.
- `AGENT` implies the device principal authority.

`AccessSecurityConfiguration` publishes this hierarchy as a Spring `RoleHierarchy` and publishes an `AccessCheck` that authorization beans can use for object-specific permission selection.

```mermaid
flowchart LR
    Owner["OWNER"] --> Admin["ADMIN"]
    Owner --> Transfer["OWNERSHIP_TRANSFER"]
    Admin --> Staff["STAFF"]
    Admin --> Highest["Highest Permission per Area"]
    Manage["AREA_MANAGE"] --> View["AREA_VIEW"]
    Agent["AGENT"] --> DevicePrincipal["DEVICE Principal"]
```

### Legacy Role Compatibility

`LegacyRoles.of()` derives `ADMIN`, `OWNER`, and `AGENT` from resolved access rather than trusting a token's role claim when access enforcement is active:

- Staff and Mingo principals with Owner or Admin access receive `ADMIN`.
- A staff principal with Owner access receives `OWNER`.
- A device receives `AGENT`.
- API keys do not receive legacy Admin or Owner authorities, even if their access role has broad catalogue permissions.

This prevents stale or edited token claims from granting legacy roles that are not supported by the resolved access.

## Access Dependencies

`LevelDependencies` describes permissions that require a related area to be available. For example, managing script runs requires device view access because scripts operate on devices. The declared dependencies are:

| Requested access | Required access |
|---|---|
| Script runs manage | Devices view |
| Software manage | Devices view |
| Monitoring manage | Devices view |
| Remote sessions view | Devices view |
| Unattended access manage | Remote sessions manage |
| Cloud tenants manage | Customers view |

`unmet()` reports dependencies that a proposed access-level map violates. `raiseRequired()` repeatedly raises required areas until all dependencies are satisfied. Repetition matters because one adjustment can introduce another dependency, as in unattended access requiring remote sessions, which in turn requires devices.

```mermaid
flowchart TD
    Unattended["Unattended Access Manage"] --> RemoteManage["Remote Sessions Manage"]
    RemoteManage --> RemoteView["Remote Sessions View"]
    RemoteView --> DevicesView["Devices View"]
    ScriptManage["Script Runs Manage"] --> DevicesView
    SoftwareManage["Software Manage"] --> DevicesView
    MonitoringManage["Monitoring Manage"] --> DevicesView
    CloudManage["Cloud Tenants Manage"] --> CustomersView["Customers View"]
```

## Customer Scope Enforcement

### Request Scope

`CallerCustomers.restriction()` returns the organization identifiers available to the current caller. It returns no restriction when:

- A system job is running.
- The authentication does not implement `HasAccess`.
- The resolved role scope covers every customer.
- The caller is a principal type that is not customer-limited.

Customer-limited people, Mingo acting for a person, and customer-scoped API keys can produce a restriction. Devices, Fae, system jobs, and unauthenticated work are not restricted by this helper.

`CallerCustomers.narrow()` converts an optional requested customer filter into a safe filter. An empty or null request means the caller's whole allowed set. A non-empty request is intersected with that set. If the intersection is empty, the method returns the sentinel `__no_customer__`, preventing an empty filter from being interpreted by downstream queries as access to every customer.

`requireEveryCustomer()` rejects operations that modify a tenant-wide setting when the caller is customer-limited. `asSystem()` explicitly executes work as a system job, which is appropriate for trusted background operations that must see every customer.

### Argument Scope

`CustomerArguments` is a backstop for operations whose arguments name a customer directly but whose target record does not carry a customer filter. It recursively walks maps and collections and recognizes these keys:

- `organizationId`
- `organizationIds`
- `customerId`
- `customerIds`
- `defaultOrganizationId`

Relay global IDs of type `Organization` are decoded to their raw organization IDs. Other global-ID types remain unchanged and therefore cannot accidentally match a customer restriction. `outsideScope()` returns the customer IDs named by an operation that are not in the caller's allowed set.

### Temporary Scope Expansion

`CallerCustomers.allowing()` adds one organization to the current thread's temporary scope for the duration of a single operation and restores the previous scope in a `finally` block. This supports the write that creates a customer and then needs to address the newly created customer without widening the caller's permanent assignment.

`personId()` identifies the person behind a limited request when the principal is an `AuthPrincipal` or JWT. `limitedPersonId()` excludes API keys because a key's scope must not be treated as its owner's scope.

## Asynchronous Security Context Propagation

`SecurityContextExecutors` provides executors that copy the submitting thread's Spring Security context to worker tasks. This is important for DataLoaders, filter services, and other asynchronous operations because a worker thread otherwise has no authentication and would skip customer restrictions or execute Mingo work as an anonymous caller.

Use `commonPool()` instead of a bare asynchronous submission to the common fork-join pool. For a custom executor, wrap it with `propagating(executor)`.

## Authorization Denials

### Permission Extraction

`DeniedPermission` extracts a single catalogue permission from an `AuthorizationDeniedException` when the denied expression is exactly one `hasAuthority` or `hasAnyAuthority` expression naming one catalogue permission. It deliberately returns no permission for compound expressions, grant rules, or expressions containing multiple meaningful permissions.

This allows REST and GraphQL layers to tell a client which permission was missing without exposing the complete authorization expression.

### Explained Denials

`ExplainedAccessDenial` defines a richer denial contract for rules such as `SELF` or `OWNER`. Implementations provide:

- An `ErrorCode` for the protocol-level error.
- A client-facing message.
- A machine-readable reason.

Callers can therefore distinguish a missing permission from a valid permission that fails an object-specific grant rule.

## JWT Key Management

### Encoder and Decoder Configuration

`JwtSecurityConfig` creates Nimbus `JwtEncoder` and `JwtDecoder` beans from `JwtConfig` RSA keys. The encoder uses a JWK set containing the configured public and private key. The decoder validates tokens with the configured public key.

The configuration keeps key parsing and Spring bean setup separate: `JwtConfig` supplies key material, while this module adapts that material to Spring Security's OAuth2 JWT interfaces.

### PEM Conversion

`RsaPems` converts RSA public and private keys between Java key objects and PEM text:

- Public keys use X.509 encoded key material and `PUBLIC KEY` PEM markers.
- Private keys use PKCS#8 encoded key material and `PRIVATE KEY` PEM markers.
- PEM output is Base64 MIME encoded at 64 characters per line.
- Invalid or mismatched PEM input raises an `IllegalArgumentException` identifying the expected key kind.

`CompromisedJwtKey` detects a previously committed RSA key pair by fingerprinting the public key's X.509 encoding with SHA-256. For private CRT keys, it derives the public part before comparison, so alternate private-key encodings of the same compromised key are still detected.

## OAuth and PKCE Utilities

`SecurityConstants` centralizes the parameter and header names used by the OAuth token exchange surface:

- `authorization`
- `access_token`
- `refresh_token`
- `Access-Token`
- `Refresh-Token`

`PKCEUtils` provides secure OAuth flow values:

- `generateState()` creates a 128-bit random Base64URL state value for CSRF protection.
- `generateCodeVerifier()` creates a 256-bit random Base64URL code verifier.
- `generateCodeChallenge()` hashes a verifier with SHA-256 and encodes the result as unpadded Base64URL.
- `urlEncode()` applies UTF-8 URL encoding.

The verifier must remain with the client or flow initiator, while the challenge is sent to the authorization server and the verifier is supplied during token exchange.

```mermaid
sequenceDiagram
    participant Client as "OAuth Client"
    participant Browser as "Browser"
    participant Auth as "Authorization Server"
    participant Token as "Token Endpoint"

    Client->>Client: Generate state and code verifier
    Client->>Client: Hash verifier into code challenge
    Client->>Browser: Redirect with state and code challenge
    Browser->>Auth: Authorize request
    Auth-->>Browser: Authorization code
    Browser-->>Client: Return code and state
    Client->>Client: Verify returned state
    Client->>Token: Exchange code and code verifier
    Token-->>Client: Access token and refresh token
```

## Component Responsibilities

| Component | Responsibility |
|---|---|
| `GatewayAuthSecurityConfig` | Configure servlet JWT authentication, method security, and access-mode switching. |
| `AccessSecurityConfiguration` | Publish the shared role hierarchy and access checker. |
| `AccessRoleHierarchy` | Preserve legacy implications and connect Manage permissions to View permissions. |
| `AccessModeEnforceCondition` | Activate beans only when access mode is `enforce`. |
| `HasAccess` | Mark authentication objects that carry resolved access. |
| `LegacyRoles` | Derive compatibility authorities from resolved access. |
| `Permissions` | Provide stable catalogue permission names for annotations and checks. |
| `LevelDependencies` | Validate and normalize related permission levels. |
| `CallerCustomers` | Compute, narrow, and temporarily extend customer scope. |
| `CustomerArguments` | Find customer IDs in nested operation arguments and detect out-of-scope targets. |
| `SecurityContextExecutors` | Propagate Spring Security context into asynchronous tasks. |
| `DeniedPermission` | Extract one missing catalogue permission from a denied expression. |
| `ExplainedAccessDenial` | Represent denials with an error code, message, and reason. |
| `JwtSecurityConfig` | Create Nimbus JWT encoder and decoder beans. |
| `RsaPems` | Parse and serialize RSA keys as PEM. |
| `CompromisedJwtKey` | Detect a known compromised RSA JWT key pair. |
| `SecurityConstants` | Centralize OAuth token parameter and header names. |
| `PKCEUtils` | Generate OAuth state, verifier, challenge, and encoded values. |
| `AccessDeniedObserver` | Provide an extension point for observing access-denied events. |

## Integration Notes

The module is consumed by OpenFrame service artifacts, including the API, authorization, gateway, external API, management, stream, and test service cores. The ecosystem snapshot records OpenFrame OSS Tenant as a downstream consumer of `com.openframe.oss:openframe-security-core` at version `7.0.11`; the published version for this repository is `7.3.41`.

Because this artifact contains public authorization contracts, changes to permission names, principal derivation, customer-scope semantics, JWT key handling, or denial formats should be treated as cross-service API changes. In particular, removing or renaming a permission can break method-security annotations and client-facing authorization errors in downstream services.

## Source Files

The implementation is contained in the `openframe-security-core` source tree:

- [GatewayAuthSecurityConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/gatewayauth/GatewayAuthSecurityConfig.java)
- [AccessSecurityConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/access/AccessSecurityConfiguration.java)
- [CallerCustomers.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/access/CallerCustomers.java)
- [CustomerArguments.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/access/CustomerArguments.java)
- [LevelDependencies.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/access/LevelDependencies.java)
- [RsaPems.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/jwt/RsaPems.java)
- [PKCEUtils.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-security-core/src/main/java/com/openframe/security/pkce/PKCEUtils.java)
