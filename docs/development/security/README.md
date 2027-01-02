ic# Security

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is the shared library that backs authentication, authorization, encryption, and auditing for every OpenFrame tenant service. Because its Maven, npm, and Cargo artifacts are consumed directly by [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend), a security decision made here (a JWT claim, a permission name, a redirect rule) becomes the security posture of every downstream deployment. This document describes the authentication and authorization patterns, encryption and secrets handling, input-validation conventions, known vulnerability classes and their mitigations, and the review practices this repository follows.

> For the organization-wide disclosure process (how to report a vulnerability, supported versions, response timelines) see `SECURITY.md` at the repository root. This document covers engineering practice inside the codebase, not the disclosure program.

## How This Fits the Ecosystem

The library publishes dozens of Maven modules (`openframe-security-core`, `openframe-security-oauth`, `openframe-core-crypto`, `openframe-authorization-service-core`, `openframe-access`, `openframe-audit`, and others) consumed by OpenFrame OSS Tenant at a pinned version, plus the `@flamingo-stack/openframe-frontend-core` npm package and the `openframe_agent_lib` / `openframe_common` Rust crates consumed by OpenFrame OSS Frontend. Every public type in these modules is effectively a cross-repository contract: renaming a claim, relaxing a validator, or changing a default here changes behavior in services you cannot see from this repository alone.

```mermaid
flowchart LR
    Tenant["OpenFrame OSS Tenant"] -->|"maven 7.0.11"| Lib["OpenFrame OSS Library"]
    Frontend["OpenFrame OSS Frontend"] -->|"npm + cargo"| Lib
    Lib -->|"cargo 0.53.1"| Nats["NATS Rust Client"]
    Lib --> SecurityCore["openframe-security-core"]
    Lib --> SecurityOAuth["openframe-security-oauth"]
    Lib --> CoreCrypto["openframe-core-crypto"]
    Lib --> AuthzCore["openframe-authorization-service-core"]
    Lib --> Access["openframe-access"]
```

Index coverage for this ecosystem is **partial**: an empty consumer list for a given symbol does not prove nothing else depends on it. Before removing or renaming a public type, use the hub's `find_code_consumers` lookup rather than relying on silence in this document.

## Authentication And Authorization Patterns

### Two Cooperating Identity Layers

OpenFrame's identity model is split across two modules with distinct responsibilities:

- **`openframe-authorization-service-core`** is the OAuth 2.0 authorization server: it issues, refreshes, introspects, and revokes tokens, runs password and OIDC login (Google, Microsoft, Apple), resolves tenant identity before any security filter runs, and signs JWTs with tenant-specific keys.
- **`openframe-security-core`** is the resource-server side: it decodes gateway-verified JWTs, resolves the caller's `Access` (principal type, role, permission scope), enforces method-level and object-level authorization, and exposes the shared `Permissions` catalogue used by `@RequiresPermission` annotations.

Tenant resolution happens first and is storage-isolated per request. `TenantContextFilter` extracts the tenant from the path, a `tenant` query parameter, or the existing session, stores it in a request-scoped `ThreadLocal` (`TenantContext`), and **always clears it in a `finally` block** so no tenant identifier can leak into the next request handled by the same thread. `TenantFilterConfig` places this filter after Spring Session and before `ForwardedHeaderFilter`, and a tenant change invalidates the existing session unless the prior tenant was the `sso-onboarding` pseudo-tenant.

```mermaid
sequenceDiagram
    participant Client as Browser Or Mobile Client
    participant Gateway as Gateway
    participant AuthzServer as Authorization Server Core
    participant SecCore as Security Core
    participant Service as Tenant Service

    Client->>Gateway: Request with Authorization header
    Gateway->>AuthzServer: Resolve tenant, validate session or token
    AuthzServer-->>Gateway: Tenant-signed JWT
    Gateway->>SecCore: Forward gateway-verified JWT
    SecCore->>SecCore: Decode, map roles and scopes to Access
    SecCore->>Service: Authenticated principal with resolved Access
    Service-->>Client: Authorized response or AccessDeniedException
```

### Access Mode: `off`, `shadow`, `enforce`

`GatewayAuthSecurityConfig` reads `openframe.access.mode` and switches authorization behavior without redeploying the JWT contract:

| Mode | Behavior |
|---|---|
| `off` | Legacy `roles` claim maps straight to `ROLE_*`/bare authorities (`ADMIN`, `OWNER`, `AGENT`). |
| `shadow` | `TokenAccessResolver` computes the new `Access` model alongside legacy authorities, for observation only. |
| `enforce` | The resolved `Access` is authoritative; if the resolver bean is missing, startup fails rather than silently falling back to legacy authorization. |

When changing authorization logic in this repository, prefer adding to the `Permissions` catalogue (in `openframe-security-core`) and `LevelDependencies` (which enforces, for example, that "manage remote sessions" implies "view devices") over hand-rolling a new role check. `AccessRoleHierarchy.create()` encodes the implication rules (`MANAGE` implies `VIEW`, `OWNER` implies `ADMIN` and `OWNERSHIP_TRANSFER`) once, centrally.

### Customer/Tenant Scope Enforcement

Authorization in OpenFrame is not just role-based; it is also **customer-scoped**. `CallerCustomers.restriction()` computes which organizations a caller may act on, and `CustomerArguments` recursively walks GraphQL arguments looking for `organizationId`, `organizationIds`, `customerId`, `customerIds`, and `defaultOrganizationId` keys (including decoding Relay global IDs) to catch an out-of-scope target **before** a mutation runs. `CustomerScopeInstrumentation` wraps every non-trivial GraphQL data fetcher and throws Spring Security's `AccessDeniedException` if any argument names a customer the caller cannot see — this is a defense-in-depth layer on top of repository-level filtering, not a replacement for it.

When adding a new GraphQL mutation or REST endpoint that accepts an organization/customer identifier, follow the existing pattern: let the instrumentation or an explicit `CallerCustomers`/`CustomerArguments` check run before the write, rather than relying solely on the repository query to filter rows.

### OAuth BFF Flow And Redirect Safety

`openframe-security-oauth` implements the reactive backend-for-frontend (BFF) OAuth flow (`OAuthBffController`, routes under `/oauth`). Key patterns worth preserving when touching this module:

- **Redirects are treated as untrusted input.** `DefaultRedirectTargetResolver` only honors safe relative paths, exact matches in `openframe.gateway.redirect.allowed-uris`, localhost origins gated by `openframe.gateway.oauth.dev-ticket-enabled`, or same-origin absolute URLs reduced to their path and query. Everything else resolves to `/`. Do not add a broader prefix or host-suffix match — the allow-list is deliberately exact and case-sensitive.
- **Mobile token handoff never shares a browser cookie.** `InMemoryOAuthDevTicketStore` issues single-use, short-lived (120-second default) opaque UUID tickets; consumption removes the entry from the map **before** checking expiry, so a ticket cannot be replayed even across a race.
- **Refresh-token rejection does not clear cookies.** A `401` on `/oauth/refresh` with an invalid/rejected token preserves existing auth cookies, because a concurrent request may have already installed a newer rotated token; only an explicitly *missing* token or `/oauth/logout` clears cookies. If you change refresh handling, preserve this asymmetry — clearing cookies on every rejection can destroy a valid session created by a concurrent request.
- **Native Apple exchange discovers tenants from a verified identity token**, never from a client-supplied tenant ID alone when the tenant is ambiguous, and registration reuses the same authorization code used for discovery rather than consuming it twice.
- **Forwarded headers default to no-op.** `NoopForwardedHeadersContributor` is the default `ForwardedHeadersContributor` and deliberately contributes nothing; only a deployment-specific bean should add or trust `X-Forwarded-*`-style metadata, and any such bean must be idempotent.

### PKCE And Token Issuance

`PKCEUtils` in `openframe-security-core` generates the state, code verifier, and code challenge used in authorization-code flows: 128-bit random state, 256-bit random verifier, SHA-256 + unpadded Base64URL challenge. User access tokens carry `tenant_id`, `userId`, resolved role names, and an audit session claim; client-credentials tokens carry `tenant_id` and `token_use=internal-service` and are issued only when the client ID matches the service-client ID derived from the *current* tenant — this prevents one tenant's client credentials from minting a token signed with another tenant's key.

## Data Encryption And Secure Storage

### `openframe-core-crypto`

All at-rest encryption for tenant secrets flows through `openframe-core-crypto`'s `EncryptionConfiguration`, which builds an `EncryptionService` from Spring properties and supports two modes:

| Property | Default | Purpose |
|---|---|---|
| `security.encryption.kms-key-template` | empty | Selects Cloud KMS envelope encryption when set |
| `security.encryption.fake-kms.enabled` | `false` | In-memory KMS for local/test runs only |
| `security.encryption.required` | `false` | Fails startup unless a KMS key template is configured |
| `security.encryption.tink-write.enabled` | `false` | Enables envelope-encryption writes |
| `security.encryption.legacy-read.enabled` | `true` | Allows reading values encrypted under the legacy password/salt scheme during migration |
| `security.encryption.password` / `security.encryption.salt` | empty | Legacy key material, used only while legacy reads remain enabled |

The configuration **fails startup rather than silently downgrading** on several unsafe combinations: `required=true` without a KMS template, `tink-write.enabled=true` without a template, `fake-kms.enabled=true` together with `required=true`, and `legacy-read.enabled=false` while `tink-write.enabled=false` (which would leave the service unable to read old data or write new data). Preserve these fail-fast checks in any future change to `EncryptionConfiguration` — they exist specifically to prevent a production deployment from accidentally running on the fake KMS or an incomplete migration state.

`AesGcm` implements the low-level primitive: AES-256 keys (32 bytes, validated), AES/GCM/NoPadding, a fresh random 96-bit nonce per call prefixed to the ciphertext, a 128-bit authentication tag, and optional authenticated associated data. Decryption failures (including tag mismatch) and encryption failures are both surfaced as unchecked `EncryptionException` with distinct error codes (`ENCRYPTION_FAILED`, `DECRYPTION_FAILED`) rather than checked JCA exceptions. `FakeVersionedKms` (test/local only) models key rotation, version disabling, and simulated outages — it must never be wired into a production path, which is exactly what `security.encryption.required=true` blocks.

```text
Serialized ciphertext format:
[12-byte random nonce][AES-GCM ciphertext][16-byte authentication tag]
```

### Sensitive Fields Get Deliberate Redaction, Not Just Encryption

Several DTOs in `openframe-api-lib` show the pattern to follow when a field is sensitive but must still flow through normal API/DTO layers:

- `RecoveryKey` (MDM disk-encryption key) excludes the key value from `toString()`.
- `LockScreenMessageText` normalizes line endings, caps length at 240 code points, and rejects control/surrogate characters before the value ever reaches a managed device.
- `ScriptEnvVarMapper` enforces that a variable marked secret may omit its value only when a stored fallback exists, and its `mask()` method strips secret values from API responses while preserving variable names — the documented behavior is that **secret script variables are currently stored in plaintext** pending a dedicated secret-management implementation, so callers must rely on masking/redaction at the API, UI, log, and audit boundaries rather than assuming encryption-at-rest for that specific field.

When adding a new field that holds a credential, API key, or recovery material, follow this same pair of habits: (1) exclude it from `toString`/logging, and (2) push the client-facing redaction (masking) into the mapper layer rather than trusting every caller to remember not to print it.

### Session And OAuth Client Storage

`SessionConfig` in `openframe-authorization-service-core` backs Spring Session with Redis, namespaces keys through the shared Redis key builder, and uses **lenient** JDK deserialization so an obsolete session attribute is dropped instead of failing the whole session read — this avoids an outage on rolling deploys but means session attribute types must stay backward-compatible. `MongoAuthorizationMapper` persists `OAuth2Authorization` (codes, tokens, PKCE challenge, session ID) and normalizes both dotted and underscored PKCE key variants so stored authorizations remain valid across Spring Security version differences. The `ReactiveOAuthClientRepository` (`openframe-data-mongo-reactive`) stores `OAuthClient` documents with `clientSecret`, redirect URIs, grant types, scopes, and roles — the repository itself does **not** hash secrets, check `enabled`, or validate `refreshTokensNotBefore`; those checks belong to the calling authentication flow, and this document flags it so a new caller does not assume the repository enforces them.

## Input Validation And Sanitization

OpenFrame's API layer (`openframe-api-lib`, `openframe-api-service-core`) uses Jakarta Bean Validation consistently at the DTO boundary rather than validating deep inside services. Representative patterns to reuse:

- **Identifier patterns.** `RunCommandInput` and `CancelExecutionInput` constrain machine IDs to `^[A-Za-z0-9_-]+$` before they are used to build NATS subjects — this prevents subject-injection through a crafted machine ID.
- **Bounded fan-out.** `BatchRunCommandInput` and `BatchRunScriptInput` cap batch size at 100 machines; command timeouts are capped at 600 seconds; scheduling inputs require repeat intervals of at least 1,800 seconds, and `ScheduleGrid` requires alignment to 30-minute slots. These limits protect downstream repository writes and NATS publishes from unbounded work triggered by a single request.
- **Required presence vs. optional semantics.** `DeleteRoleInput.id`, `SetUserAccessInput.userId`/`roleId` use `@NotBlank`; `SetDefaultAccessInput.preset` uses `@NotNull`. `SetUserAccessInput.customers` is deliberately nullable with documented semantics (null means "every customer") — validation code must preserve that distinction rather than coercing null into an empty set, which would silently change behavior from "all customers" to "no customers."
- **Content sanitization beyond type checking.** `LockScreenMessageText` is the clearest example of semantic (not just syntactic) validation: it accepts Unicode text but rejects control characters and surrogate code points that could corrupt rendering on a managed device's lock screen.
- **Cursor opacity.** `CursorCodec` Base64-encodes cursor values so that pagination cursors are never constructed or parsed by the client as a structured query; `AuditEventCursors` and similar cursor types additionally reject a cursor whose encoded sort order doesn't match the current query, preventing pagination state from smuggling in changed query semantics.

When adding a new mutation input, check for an existing validator or pattern in `openframe-api-lib` (`ValidationPatterns`, `ContractPeriodValidator`) before writing a new one — the module already centralizes several reusable constraints.

## Common Security Vulnerabilities And Mitigations

| Vulnerability Class | Where It's Mitigated In This Repository |
|---|---|
| Open redirect | `DefaultRedirectTargetResolver` (`openframe-security-oauth`): exact allow-list, same-origin path reduction, explicit `/` fallback for anything else |
| Cross-tenant data leakage | `TenantContextFilter`'s `ThreadLocal` cleared in `finally`; `CallerCustomers`/`CustomerArguments` scope checks; `TenantJwtEncoder` resolving signing keys strictly per tenant |
| Token replay / reuse across sessions | `InMemoryOAuthDevTicketStore` single-use removal-before-check; PKCE verifier/challenge separation via `PKCEUtils`; native Apple registration reusing (not re-consuming) the authorization code |
| Privilege escalation via stale token claims | `LegacyRoles.of()` derives `ADMIN`/`OWNER`/`AGENT` from the **resolved** `Access` object in `enforce` mode rather than trusting a token's `roles` claim directly; API keys never receive legacy Admin/Owner authorities even with broad catalogue permissions |
| Ambiguous/forged Relay node authorization | `NodeAccess.canViewItem`/`canManageItem` is fail-closed: mismatched claimed-vs-stored node type, unresolved item, or unknown area all deny rather than default-allow |
| Subject/command injection via identifiers | Machine-ID regex validation (`^[A-Za-z0-9_-]+$`) before NATS subject construction |
| Sensitive data in logs or `toString` | `RecoveryKey` excludes its key field from `toString`; `ScriptEnvVarMapper.mask()` strips secret values before they reach API responses or logs |
| Disabled or compromised signing keys | `CompromisedJwtKey` fingerprints a public key's X.509 encoding (SHA-256) to detect a previously committed RSA key pair, including deriving the public part from alternate private-key encodings |
| Accidental fallback to weak/fake crypto in production | `EncryptionConfiguration`'s fail-fast property combinations (see Encryption section) |
| CSRF on protocol endpoints vs. browser endpoints | `AuthorizationServerConfig` explicitly disables CSRF only for OAuth/OIDC protocol endpoints, not across the whole application |
| Bearer token misuse on browser endpoints | The authorization server chain resolves bearer tokens **only** for the OIDC user-info endpoint, so a bearer token presented to an authorization endpoint cannot be interpreted as a browser sign-in |
| Unbounded batch operations | 100-machine caps on `BatchRunCommandInput`/`BatchRunScriptInput`; 600-second command timeout cap; 1,800-second minimum repeat interval |
| Session fixation across tenants | A tenant change invalidates the existing session (except from the `sso-onboarding` pseudo-tenant) |
| Throttling brute-force password attempts | `ThrottlingAuthenticationManager` and `LoginAttemptLimiter` wrap the DAO-based password manager in `SecurityConfig`, installed explicitly so password attempts cannot bypass failure limits through Spring Boot's default global manager wiring |

### Dependency-Level Mitigations

The parent `pom.xml` pins several transitive dependencies specifically to close known CVEs rather than trusting the Spring Boot BOM's default versions — read the inline comments in `pom.xml` before bumping any of these:

- `jackson-bom`/`jackson-2-bom` pinned to versions with HIGH/CRITICAL CVE fixes, deliberately staying on the BOM's 3.1/2.21 minor line because a newer Jackson minor rejects a type-id/type-property overlap used by the chat `MessageData` model.
- `com.google.guava:guava` pinned to `33.7.2-jre` because Tink's default pulls a version affected by a guava CVE.
- `org.bouncycastle:bcprov-lts8on`, `org.apache.thrift:libthrift`, `org.asynchttpclient:async-http-client`, `org.lz4:lz4-java`, `at.yawk.lz4:lz4-java`, and `org.xerial.snappy:snappy-java` are all pinned past HIGH CVEs present in the versions their parent libraries (jnats, pinot-java-client, kafka-clients) would otherwise bring transitively.
- `io.nats:jnats` is pinned **above** the version `nats-spring-cloud-stream-binder` brings, specifically for `Options.Builder.tokenSupplier`.

When Renovate (configured in `renovate.json`) opens a dependency update, check whether it touches one of these pinned, CVE-motivated versions — the automerge rule in `renovate.json` only fires for the `openframe-oss-lib` revision itself, not for these security-motivated pins, so a human still reviews them.

## Security Testing And Code Review Guidelines

### What To Test For Each Security-Sensitive Change

- **Crypto changes (`openframe-core-crypto`):** round-trip encryption with random nonces, rejection of non-32-byte keys, rejection of truncated ciphertext, authentication failure when ciphertext or associated data changes, startup failure for each invalid property combination listed above, and — using `FakeVersionedKms` — rotation, version disabling, and simulated KMS unavailability with assertions on `wrapCalls`/`unwrapCalls`.
- **OAuth/redirect changes (`openframe-security-oauth`):** every resolver branch (safe relative path, exact allow-list, localhost-gated, same-origin absolute URL, cross-origin rejection, malformed URI), ticket single-use and expiry boundaries (`currentTime >= expiresAt` is expired), and that the default `NoopForwardedHeadersContributor`/`DefaultRedirectTargetResolver` remain replaceable via `@ConditionalOnMissingBean` without breaking when an application supplies its own bean.
- **Access/authorization changes (`openframe-security-core`, `api-security`):** fail-closed behavior for unknown Relay node types, mismatched claimed-vs-stored assignment types, and customer-scope violations in nested GraphQL arguments (including decoded Relay global IDs). ArchUnit is available in this repository (`archunit-junit5`, pinned in the parent POM) for architecture rules such as `AccessArchitectureRules` in a consuming service's own test suite.
- **DTO/validation changes (`openframe-api-lib`):** boundary values for every `@NotBlank`/`@NotNull`/regex constraint, and explicitly that a nullable field's documented "absent means X" semantics survive serialization round-trips (the `customers: null` → "every customer" case is the sharpest example — a test that silently treats null as "no customers" would be a regression that's easy to miss).

### Review Habits Specific To This Repository

- Treat every public type in a published module (see the artifact table in the Ecosystem section) as a cross-repository API. Before renaming or removing a method, field, or bean name, check who consumes it — `find_code_consumers` against the hub's code graph is the authoritative source, not a grep of this repository alone, because OpenFrame OSS Tenant and OpenFrame OSS Frontend consume these artifacts from their own repositories.
- Prefer extending an existing extension point (`ForwardedHeadersContributor`, `OAuthDevTicketStore`, `RedirectTargetResolver`, `AuthorizationServerChainCustomizer`) over adding a parallel security chain or a second competing bean of the same responsibility.
- When a module's documentation states a known limitation (for example, that secret script variables are stored in plaintext pending a dedicated secret-management implementation), treat that limitation as the current contract, not as something to "fix" unilaterally in an unrelated change — coordinate the fix with the consuming services instead.
- No active repository-specific review rules are currently published for this repository's Java sources beyond the organization defaults; still follow the fail-fast and fail-closed patterns demonstrated throughout `openframe-core-crypto` and `openframe-security-core` as the house style.

## Environment Variables And Secrets Management

### Spring Configuration Properties (Backend Modules)

Backend security behavior is controlled entirely through Spring properties, never hardcoded values. The properties referenced throughout this document — `security.encryption.*`, `openframe.access.mode`, `openframe.gateway.oauth.*`, `openframe.gateway.redirect.allowed-uris`, `openframe.auth.error-url` — are read via `@Value` or `@ConfigurationProperties` in the respective module and must be supplied by the consuming service's own configuration (for example, OpenFrame OSS Tenant). This library does not ship default production secrets; where a property has a code-level default (such as `dev-ticket-ttl-seconds` defaulting to 120 seconds, or `legacy-read.enabled` defaulting to `true`), that default is documented per-property in this repository's reference architecture docs, and deployments should override it deliberately rather than relying on the default in production.

### Frontend `.env` Pattern

`react-embedding-example/.env.example` demonstrates the convention this repository follows for separating server-only from browser-bundled configuration:

```bash
# Server-only — never shipped to the browser
HUB_ORIGIN=http://localhost:3000
ANTHROPIC_API_KEY=
MINGO_MODEL=claude-opus-5-5
HUB_MCP_API_KEY=

# Client — VITE_-prefixed vars ARE bundled into the browser
VITE_HUB_ORIGIN=http://localhost:3000
```

The convention is explicit in the file's own comments: only `VITE_`-prefixed variables are bundled into client code by Vite; everything else (API keys, the hub origin used by the server proxy) stays server-side. Follow this same prefix discipline for any new frontend environment variable — an unprefixed variable that should stay server-only must never be renamed to start with `VITE_` without a deliberate security review, since doing so would ship it to the browser bundle.

Also note from the same file: this example app does **not** put API credentials in environment variables at all. Instead, a platform API key and act-as email are entered through the app's `/debug` page and stored in the browser's `localStorage`, attached client-side by every surface. Do not introduce a `.env`-based credential for this flow; it would duplicate and potentially desynchronize the existing localStorage-based mechanism.

### General Secrets Hygiene

- Never commit a default credential, sample password, or API key into this repository's source, tests, or documentation. Refer to your environment configuration for real values.
- Treat `ANTHROPIC_API_KEY`, `HUB_MCP_API_KEY`, `clientSecret` (in `OAuthClient` documents), refresh tokens, and recovery keys as secrets: they must not appear in logs, `toString()` output, or error messages.
- Renovate (`renovate.json`) is scoped narrowly in this repository: all package rules are disabled by default except the regex manager that bumps the `openframe-oss-lib` `<revision>` tag in `pom.xml`, and even that automerge is restricted to the GitHub Packages registry (`maven.pkg.github.com`). This means dependency bumps that touch security-relevant transitive pins (see the CVE table above) require manual review — the automation intentionally does not touch them.
- For local development, `clients/openframe-client/scripts/setup_dev_init_config.sh` and the Rust CLI modules under `clients/openframe-client/src/cli/` (`auth.rs`, `install.rs`, `permissions.rs`, `restart.rs`, `uninstall.rs`) handle agent credential/configuration setup; they are scoped to the OpenFrame client agent and should be reviewed with the same secret-handling care as the backend modules (the `auth.rs` CLI path explicitly calls `ensure_key_accepted` before ever persisting a registration key to disk).

## Where To Go Next

For the architecture each module implements in more depth, see the reference documentation: [Security Core](../../reference/architecture/security-core/security-core.md), [Security OAuth](../../reference/architecture/security-oauth/security-oauth.md), [Core Crypto](../../reference/architecture/core-crypto/core-crypto.md), [Authorization Service Core](../../reference/architecture/authorization-service-core/authorization-service-core.md), and [API Security](../../reference/architecture/api-service-core/api-security/api-security.md). For how these modules fit the rest of the platform, see the [architecture overview](../architecture/README.md) and the [ecosystem reference](../../reference/architecture/ecosystem.md). For running tests locally, see the [testing guide](../testing/README.md) and [local development setup](../setup/local-development.md).
