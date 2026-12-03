
# Security

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is the shared library foundation that most OpenFrame Java services, the frontend core package, and the Rust agent depend on. Because its Maven, npm, and Cargo artifacts are consumed directly by OpenFrame OSS Tenant and OpenFrame OSS Frontend, security defects here propagate to every downstream deployment. This document describes the authentication and authorization patterns, encryption and secrets handling, input-validation conventions, known vulnerability classes and their mitigations, and the review/testing expectations enforced on this repository.

> This repository is a **library**, not a deployed service. It does not run its own login page or expose its own network endpoints in production; the patterns below are primitives and auto-configurations that host services (notably [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant)) assemble into running authentication, authorization, and gateway chains.

## Architecture Context

```mermaid
flowchart LR
    Client["Client or Agent"] --> Gateway["Gateway Service Core"]
    Gateway --> AuthServer["Authorization Service Core"]
    Gateway --> ApiLib["Api Lib Core / Api Service Core"]
    AuthServer --> SecurityCore["Security Core (JWT, PKCE)"]
    AuthServer --> SecurityOAuth["Security OAuth (BFF)"]
    AuthServer --> Crypto["Core Crypto (AES-GCM / KMS)"]
    ApiLib --> Audit["Audit Core"]
    ApiLib --> Mongo["Data Mongo Sync / Common"]
    Crypto --> Mongo
```

Security-relevant modules published from this repository include `openframe-security-core`, `openframe-security-oauth`, `openframe-authorization-service-core`, `openframe-core-crypto`, and `openframe-audit`. Each is consumed as a pinned Maven dependency by OpenFrame OSS Tenant (version `7.0.11` in that repository, `7.3.41` as published here), so a change to any public class in these modules is a cross-repository compatibility change — see [`../../reference/architecture/ecosystem.md`](../../reference/architecture/ecosystem.md) for the full consumer list.

## Authentication And Authorization Patterns

### JWT Issuance And Verification (`openframe-security-core`)

`JwtConfig` binds `jwt.*` properties and parses RSA public/private key material; private keys must be supplied as PKCS#8 PEM (not PKCS#1). `JwtSecurityConfig` then exposes two Spring beans:

- `JwtEncoder` — a Nimbus `NimbusJwtEncoder` for services that issue signed tokens.
- `JwtDecoder` — a Nimbus `NimbusJwtDecoder` for services that only verify tokens.

Verifying-only deployments only need the public key; never distribute the private key to a verifier. See [`../../reference/architecture/security-core/security-core.md`](../../reference/architecture/security-core/security-core.md).

### Gateway Resource-Server Authentication

`GatewayAuthSecurityConfig` wires JWT resource-server authentication for gateway-facing services. It maps the token's `roles` claim to Spring Security authorities **without** the `ROLE_` prefix — a role value of `ADMIN` becomes the authority `ADMIN`, not `ROLE_ADMIN`. Any `@PreAuthorize`/`@Secured` expression added to a consuming service must match this no-prefix convention, or authorization checks will silently fail open or closed.

### Multi-Tenant OAuth 2.0 / OIDC (`openframe-authorization-service-core`)

This module assembles two ordered Spring Security chains on top of Security Core:

1. **Authorization Server chain** (order `1`) — OAuth2/OIDC endpoints, native Apple and signup-ticket grants, audited token revocation, and a browser-only authentication entry point.
2. **Default login/OIDC chain** (order `2`) — the `/login` page, password login via a throttling `AuthenticationManager`, and dynamically resolved OIDC client registrations for Google, Microsoft, and Apple SSO.

Tenant resolution happens before Spring Security runs: `TenantContextFilter` resolves the tenant from the path, `tenant` query parameter, or session, stores it in a `ThreadLocal`, and **always clears it in a `finally` block** so a servlet thread never leaks one tenant's context into the next request. A tenant switch invalidates the existing session to prevent cross-tenant session reuse.

> **Critical rule enforced on this repository (`OPENFRAM-002-12`):** custom Spring Security `AuthenticationProvider` implementations must **not** be registered as `@Bean`s. Doing so makes Spring Boot treat the custom provider as the *only* provider for the global `AuthenticationManager`, silently breaking the `DaoAuthenticationProvider` / `UserDetailsService` password-login path with `ProviderNotFoundException`. Custom grant providers (Apple-native, signup-ticket, etc.) must be constructed **inline** inside the `SecurityFilterChain` bean and wired directly through the DSL, e.g. `tokenEndpoint(...).authenticationProvider(...)`. See `AuthorizationServerConfig` in [`../../reference/architecture/authorization-service-core/authorization-service-core.md`](../../reference/architecture/authorization-service-core/authorization-service-core.md).

### Password Authentication

Password login is layered: `UserDetailsService` checks the tenant is active and login is enabled, loads the user by normalized email + tenant, `BCryptPasswordEncoder` verifies the hash through `DaoAuthenticationProvider`, and `ThrottlingAuthenticationManager` wraps the whole path to enforce failed-login limits. Users without a stored password hash (SSO-provisioned accounts) cannot authenticate through this path — this prevents an empty password hash from acting as an implicit bypass.

### PKCE and OAuth Constants (`openframe-security-core`)

`PKCEUtils` generates OAuth `state` (16 random bytes, Base64URL) and PKCE code verifiers (32 random bytes, Base64URL), and derives the `S256` code challenge via SHA-256. `SecurityConstants` centralizes OAuth parameter and header names (`access_token`, `refresh_token`, `Access-Token`, `Refresh-Token`) to avoid string drift between controllers, clients, and filters. Callers must always validate the returned `state` before continuing a flow and send the verifier only to the token endpoint.

### Backend-for-Frontend OAuth (`openframe-security-oauth`)

`OAuthBffController` (active only when `openframe.gateway.oauth.enable=true`) keeps access and refresh tokens out of browser redirect URLs by default:

- Successful callbacks write tokens to cookies via `CookieService`, not to the URL.
- Development/mobile token handoff uses short-lived, single-use opaque tickets (`InMemoryOAuthDevTicketStore`, default TTL 120s) rather than exposing tokens directly, and only for targets explicitly approved by `DefaultRedirectTargetResolver`.
- `DefaultRedirectTargetResolver` enforces redirect safety: same-origin reduction, safe relative paths, **exact** allow-list matches from `openframe.gateway.redirect.allowed-uris` (not prefix matches), and a localhost carve-out only when dev tickets are enabled. Unsafe targets fall back to `/`.
- A failed token refresh returns `401` **without** clearing auth cookies — this is deliberate, to avoid a losing request in a refresh-token-rotation race clearing the session established by the winning request. Only explicit logout clears cookies.

Treat `openframe.gateway.redirect.allowed-uris` as a security boundary: an empty value allows no exact external redirect URI.

### Audit Of Authorization Failures (`openframe-audit`)

`AccessDeniedAuditor` observes `AccessDeniedException` via the `AccessDeniedObserver` contract and records a `REFUSED` / `AUTH_ACCESS_REFUSE` audit entry, deduplicated against the method-level audit pipeline via `AuditedMethodRunner.alreadyRecorded`. It targets the HTTP method plus the **matched Spring MVC route pattern** (e.g. `GET /api/devices/{id}`), not the raw request URI, which avoids leaking path-embedded identifiers into audit targets while still giving a route-level identity. This auditor only activates for servlet web applications (`AuditAutoConfiguration`), so reactive services must supply their own equivalent.

### Tenant Isolation At The Data Layer

**Rule enforced on this repository (`OPENFRAM-002-6`):** every MongoDB `@Document` class under a `document` package that holds per-tenant data must implement the `TenantScoped` marker interface. This is how `TenantAwareMongoTemplate` enforces tenant isolation at the repository layer. A document that stores a `tenantId` field but does **not** implement `TenantScoped` bypasses that isolation check entirely — this is a correctness and security defect, not a style issue, and should be treated as a blocking review finding.

## Data Encryption And Secure Storage

### AES-256-GCM And KMS Envelope Encryption (`openframe-core-crypto`)

`EncryptionConfiguration` selects one of three modes at startup, validated before the Spring context is usable so misconfiguration fails fast rather than surfacing mid-request:

| Mode | When selected | Notes |
|---|---|---|
| Legacy | No `security.encryption.kms-key-template` configured | Uses `security.encryption.password` / `security.encryption.salt`. Compatibility path only; should not be the default for new deployments. |
| KMS-backed | `security.encryption.kms-key-template` set | Uses a Spring `KmsClient` or a `GcpKmsClient` built from default Google Cloud credentials. Supports per-tenant key selection. |
| Fake KMS | `security.encryption.fake-kms.enabled=true` | In-memory `FakeKmsClient` for local development and tests only. |

Startup fails when any of these are true: `security.encryption.required=true` with no key template; `security.encryption.tink-write.enabled=true` with no key template; fake KMS combined with `security.encryption.required=true`; or `security.encryption.legacy-read.enabled=false` combined with `security.encryption.tink-write.enabled=false` (an unmigratable state).

The low-level primitive, `AesGcm`, is fixed: 256-bit keys (exactly 32 raw bytes), `AES/GCM/NoPadding`, a fresh random 96-bit nonce per call, and a 128-bit authentication tag. Serialized output is `[12-byte nonce][ciphertext + 16-byte tag]`. Treat this layout as a compatibility contract — do not change it without a coordinated migration. See [`../../reference/architecture/core-crypto/core-crypto.md`](../../reference/architecture/core-crypto/core-crypto.md).

Guidance for consuming services:

- Use KMS-backed mode in production; reserve `fake-kms.enabled=true` for local/test profiles only.
- Set `security.encryption.required=true` anywhere a silent fallback to legacy mode is unacceptable.
- Never reuse an AES-GCM nonce with the same key — `AesGcm` already generates a fresh nonce per call; do not replace that behavior.
- Keep `security.encryption.password`, `security.encryption.salt`, and the KMS key template out of source control.

### Tenant Signing Keys

`TenantKeyService` (authorization-service-core) generates one RSA key pair per tenant, encodes it as PKCS#8/X.509 PEM, **encrypts the private PEM** using the tenant-specific `TENANT_SIGNING_KEY` encryption context (via Core Crypto), and stores public key, encrypted private key, key ID, and active flag in MongoDB. A key is only created after the tenant service confirms the tenant exists — unknown tenant IDs cannot trigger key creation through the public JWKS endpoint. Concurrent first-use key creation recovers from duplicate-key races rather than creating two active keys.

### Session Storage

`SessionConfig` backs Spring Session with Redis rather than in-memory Tomcat sessions, since the session carries authentication-critical state (OAuth authorization requests, Spring Security context, CSRF tokens, the resolved tenant ID, invitation-flow state). A lenient JDK serializer discards an individual session attribute that fails to deserialize (e.g., after a Spring Security upgrade) rather than failing the whole session — affected users re-authenticate instead of hitting a server error.

### Secrets In RMM Script Environment Variables

`ScriptEnvVarMapper` (api-lib-core) enforces that non-secret environment variables must carry a value, while a variable marked secret may omit its value only when a matching stored value already exists; otherwise the request is rejected. Its `mask` operation strips secret values from API responses while preserving names and the secret marker. **Storage for these values is currently plaintext** — the source documents this explicitly and requires UI, log, and audit paths to redact them until a dedicated secret-management backend replaces this storage.

## Environment Variables And Secrets Management

- Backend modules bind secrets (JWT keys, encryption password/salt, KMS key templates, OAuth client secrets) through Spring `@ConfigurationProperties` (e.g. `jwt.*`, `security.encryption.*`, `openframe.gateway.oauth.*`) — never hardcode these values in source or commit them to the repository.
- The React embedding example (`react-embedding-example/.env.example`) demonstrates the split this library expects consumers to follow:
  - **Server-only variables** (`HUB_ORIGIN`, `ANTHROPIC_API_KEY`, `HUB_MCP_API_KEY`) are read only in server code (the proxy and agent loop) and must never be exposed to the browser.
  - **`VITE_`-prefixed variables** (`VITE_HUB_ORIGIN`) are the only ones bundled into client code, by Vite convention — any secret accidentally given a `VITE_` prefix would ship to the browser.
  - Credentials for the example app are explicitly **not** environment variables: the file documents that a platform API key and act-as email are entered through the app's `/debug` page and stored in the browser's `localStorage`, attached client-side by every surface. Treat this as an explicit exception scoped to that example app only — production services must not adopt localStorage-stored platform API keys.
- `AesGcm`/`EncryptionConfiguration` properties (`security.encryption.password`, `security.encryption.salt`, `security.encryption.kms-key-template`) are exactly the kind of values that belong in a secret manager or sealed configuration, never in `application.yml` committed to source control.
- Do not invent or document default credentials. If a setup step requires a username, password, or key and this repository's material does not specify one, state "Refer to your environment configuration" rather than fabricating a value.

## Input Validation And Sanitization

### Bean Validation At The API Boundary (`openframe-api-lib`)

Api Lib Core applies Bean Validation constraints at DTO boundaries consistently across GraphQL and REST:

- Machine identifiers for RMM commands must match `^[A-Za-z0-9_-]+$` before being used to construct NATS subjects — this prevents subject-injection via a crafted machine ID.
- Batch command and batch script inputs are capped at 100 machines; software bundle submissions are capped at 50 packages — both bound fan-out and prevent denial-of-service via oversized requests.
- Command timeouts must be positive and no greater than 600 seconds.
- Schedule start times must fall on `xx:00` or `xx:30`, and repeat intervals must be positive multiples of 1,800 seconds (`ScheduleGrid`).

### Search Input Sanitization (`openframe-data-mongo-sync`)

The RMM policy repository layer treats all free-text search as a **literal substring**, not a regular expression: implementations call `Pattern.quote` before building case-insensitive MongoDB regex queries, which prevents a user-supplied search string containing regex metacharacters from altering query semantics or causing a regex-based denial of service. Apply the same `Pattern.quote` pattern to any new free-text search feature added against MongoDB in this repository.

### Cursor And Pagination Safety

`CursorCodec` (api-lib-core) makes pagination cursors opaque to API clients by Base64-encoding UTF-8 internal values, and returns `null` safely for empty, malformed, or invalid input rather than throwing. The RMM policy repositories go further and raise `InvalidCursorException` on invalid cursor syntax, invalid object identifiers, invalid timestamps, or an incompatible cursor shape — never silently falling back to a different (and potentially unintended) page. When adding a new paginated API, keep cursors opaque to the client and fail closed on malformed input rather than guessing intent.

### LogQL Safety

The Loki data module has a documented safety boundary for constructing LogQL queries from user input — see [`../../reference/architecture/data-loki/logql-safety.md`](../../reference/architecture/data-loki/logql-safety.md). Any new feature that builds a LogQL query from request parameters should route through the same safety helpers rather than concatenating strings directly.

## Common Security Vulnerabilities And Mitigations

| Vulnerability class | Where it applies in this repository | Mitigation already in place |
|---|---|---|
| NATS subject injection | RMM command dispatch (api-lib-core) | Machine ID regex `^[A-Za-z0-9_-]+$` enforced before subject construction |
| ReDoS / regex injection via search | MongoDB free-text search (rmm-policy-repository) | `Pattern.quote` applied before building case-insensitive regex queries |
| Cross-tenant data leakage | Any Mongo `@Document` with per-tenant data | `TenantScoped` interface + `TenantAwareMongoTemplate` (enforced by rule `OPENFRAM-002-6`); `TenantContextFilter` clears thread-local tenant in `finally` |
| Authentication bypass via bean misregistration | Custom OAuth grant providers | Inline construction inside the security filter chain, never as a `@Bean` (enforced by rule `OPENFRAM-002-12`) |
| Token leakage via browser redirect URLs | OAuth BFF callback (security-oauth) | Tokens delivered via cookies; dev/mobile handoff via single-use, short-TTL opaque tickets |
| Open redirect | OAuth BFF redirect handling | `DefaultRedirectTargetResolver` exact allow-list + same-origin reduction + safe-relative-path checks, fallback to `/` |
| Session fixation across tenants | Authorization-service-core tenant filter chain | Session invalidated on tenant change |
| Nonce reuse in AES-GCM | Core Crypto | Fresh `SecureRandom` 96-bit nonce generated per encryption call, never caller-supplied |
| Silent fallback to weak crypto mode | Core Crypto configuration | Startup fails fast on invalid required/fake-KMS/Tink-write/legacy-read combinations |
| Plaintext secret exposure in RMM scripts | `ScriptEnvVarMapper` | Required redaction/masking at API, log, and audit layers (documented as an explicit interim limitation) |
| Dependency CVEs in transitive libraries | Root `pom.xml` dependency management | Explicit version overrides for `bcprov-lts8on`, `tink`, `guava`, `libthrift`, `async-http-client`, `lz4-java`, `snappy-java`, and the Jackson 2/3 BOMs — see the `<!-- Security overrides ... -->` comments in `pom.xml` |

### Dependency And CVE Management

The root `pom.xml` pins several transitive dependencies above the versions supplied by the Spring Boot BOM or by `pinot-java-client`/`kafka-clients`, specifically to close HIGH/CRITICAL CVEs flagged by Trivy (for example, Tink's transitive `guava` 33.5.0 is overridden for CVE-2026-102554, and the Jackson BOM is pinned to 3.1.7/2.21.7 because Jackson 3.2 rejects the chat `MessageData` type-id/type-property overlap). `renovate.json` automerges only `pom.xml` `<revision>` bumps for `com.openframe.oss:openframe-oss-lib` itself; it does **not** automerge arbitrary third-party dependency bumps (`enabledManagers` is restricted to `regex`, and the catch-all `packageRules` entry disables everything else). When bumping a pinned CVE-override version in `pom.xml`, do so as a deliberate, reviewed change — Renovate will not do it for you.

## Security Testing And Code Review Guidelines

### Active Automated Review Rules

Two organization rules are currently enforced on this repository and will fail CI review if violated:

1. **`OPENFRAM-002-12`** — Custom Spring Security `AuthenticationProvider` implementations must not be registered as `@Bean`s (applies to `**/*Config.java`, `**/*SecurityConfig.java`, `**/*AuthenticationProvider.java`). Wire custom providers inline in the `SecurityFilterChain` DSL instead.
2. **`OPENFRAM-002-6`** — Every MongoDB document under `**/document/**/*.java` that stores per-tenant data must implement `TenantScoped` (applies even if the document already has a `tenantId` field).

Before writing or changing anything in `*SecurityConfig.java`, `*AuthenticationProvider.java`, or a `document` package, check the active rule set for the files you are touching (the hub's rule-lookup tooling scopes rules to the exact paths you are editing) rather than assuming the two rules above are exhaustive — new rules can be added over time.

### Review Focus Areas Derived From This Codebase

- **Authorization chain ordering**: verify a new `SecurityFilterChain` bean does not reorder or conflict with the existing authorization-server (order `1`) and login/OIDC (order `2`) chains in authorization-service-core.
- **Thread-local cleanup**: any new filter that sets `ThreadLocal` tenant or principal context must clear it in a `finally` block, following `TenantContextFilter`'s pattern, to avoid leaking context across pooled servlet threads.
- **Audit idempotency**: new audit-emitting code paths should check `AuditedMethodRunner.alreadyRecorded`-style idempotency, mirroring `AccessDeniedAuditor`, to avoid duplicate audit entries for the same denial.
- **Redirect and cursor inputs**: treat any new redirect target or pagination cursor as attacker-controlled; validate with exact allow-lists and fail closed (`InvalidCursorException`-style) rather than best-effort parsing.
- **Exception messages in audit entries**: `AccessDeniedAuditor` copies `AccessDeniedException.getMessage()` directly into the audit reason — new exception types feeding into audit paths must avoid embedding secrets or raw request data in their messages.

### Testing Expectations

- Encryption configuration changes should be covered by tests asserting the startup-validation matrix in `EncryptionConfiguration` (each rejected combination of `required`/`fake-kms`/`tink-write`/`legacy-read` should fail fast).
- New Bean Validation constraints on API DTOs (regex patterns, batch-size caps, timeout bounds) should have both a passing and a rejecting test case, mirroring the existing machine-ID regex and 100-machine batch cap in api-lib-core.
- Authorization-denial paths should be tested for both the "already recorded" short-circuit and the full audit-entry construction, as described for `AccessDeniedAuditor` in [`../../reference/architecture/audit-core/authorization-and-configuration.md`](../../reference/architecture/audit-core/authorization-and-configuration.md).
- Tenant-repository tests should assert that documents implementing `TenantScoped` are rejected or filtered correctly when a mismatched `tenantId` is supplied, and that a new document type intended to be tenant-scoped actually implements the interface.
- Redirect-resolution tests should include at least one external, non-allow-listed absolute URL to confirm the resolver falls back to `/` rather than redirecting there.

For the general test layout, runner commands, and `mvn`/package-level test conventions used across this repository's modules, see [`../testing/README.md`](../testing/README.md). For the broader contribution and review workflow, see [`../contributing/guidelines.md`](../contributing/guidelines.md).

## Summary Checklist

- [ ] New `AuthenticationProvider` implementations are wired inline, never as a `@Bean`.
- [ ] New per-tenant Mongo documents implement `TenantScoped`.
- [ ] New free-text Mongo search uses `Pattern.quote` before building a regex.
- [ ] New redirect targets are checked against an exact allow-list, never a prefix match.
- [ ] New pagination cursors are opaque and fail closed on malformed input.
- [ ] New secrets are bound through Spring configuration properties or a secret manager, never hardcoded.
- [ ] Browser-bundled frontend variables are explicitly prefixed (e.g. `VITE_`) and reviewed for accidental secret exposure.
- [ ] New or bumped dependencies with known CVEs get an explicit version override in `pom.xml`, not a silent BOM upgrade.
- [ ] Encryption mode changes go through `EncryptionConfiguration`'s validated startup path, not a bypass.

This document reflects the security primitives and conventions present in the `openframe-oss-lib` source and architecture references. Consuming services (notably [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant)) are responsible for assembling these primitives into a complete, deployed security posture, including network-level controls, secret storage backends, and operational monitoring that are out of scope for a library repository.
