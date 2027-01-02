# Core

The Core module is the shared Java foundation for OpenFrame services. It provides small, reusable policies and infrastructure contracts rather than a single runtime workflow. The module centralizes request-independent behavior that must remain consistent across APIs, background jobs, gateways, data adapters, and client-facing services.

Its main responsibilities are:

- Marking trusted, caller-independent work as a system job.
- Identifying client applications and comparing client bundle versions.
- Defining shared cookie, download, and attribution parameter names.
- Canonicalizing and screening email addresses and domains.
- Preserving Jackson 2-compatible JSON behavior during the Jackson 3 migration.
- Providing stable pagination, package-search HTTP clients, and client-disconnect classification.
- Supporting secure invitation tokens and SHA-256 hashing.
- Normalizing software names and versions.
- Converting rich text into bounded plain-text excerpts.
- Providing reusable tool-argument predicates, normalization patterns, and diagnostics.
- Partitioning agent logs into stable Loki query buckets.

The module is published as `com.openframe.oss:openframe-core` at version `7.3.41`.

## Architecture Overview

Core is deliberately organized around stateless utilities, immutable value models, extension interfaces, and Spring Boot auto-configuration. Most utility classes are safe to call directly. The email and JSON areas additionally integrate with Spring through conditional components and auto-configuration.

```mermaid
flowchart TD
    Consumers["OpenFrame Services"] --> Policies["Shared Policies"]
    Consumers --> Utilities["Stateless Utilities"]
    Consumers --> Json["JSON Compatibility"]
    Consumers --> Http["HTTP Client Factories"]
    Consumers --> Validation["Tool Argument Validation"]
    Policies --> Email["Email Domain Policy"]
    Policies --> Identity["Client Identity and Versions"]
    Utilities --> Security["Tokens and Hashing"]
    Utilities --> Logs["Log Bucketing"]
    Json --> SpringJson["Spring Managed JsonMapper"]
    Json --> PartnerClients["WebClient and RestClient"]
    Http --> PartnerClients
    Validation --> ToolSchemas["Tool Argument Schemas"]
```

### Design Principles

- **Centralized contracts:** Names, parsing rules, and compatibility behavior live in one module so independently deployed services do not drift.
- **Fail-open external checks:** Optional email-domain sources and the disposable-domain service cannot reject a registration merely because an auxiliary dependency is unavailable.
- **Fail-closed access boundaries:** `SystemJob` is an explicit escape hatch for customer filtering and must not wrap work performed on behalf of a person or API key.
- **Stable cross-language algorithms:** Agent-log bucketing uses CRC32 rather than a language-specific hash function.
- **Bounded input handling:** Rich-text sanitization, excerpts, token formats, and client-version parsing all impose explicit limits or validation rules.
- **Compatibility at integration points:** Manually created HTTP clients must opt into the same JSON settings as the Spring-managed mapper.

## Runtime Relationships

The following flow shows how common consumers use the module. Core does not own the surrounding controllers or repositories; it supplies the shared behavior they invoke.

```mermaid
flowchart LR
    Request["Incoming Request"] --> ClientIdentity["Client Identity Parser"]
    ClientIdentity --> VersionPolicy["Bundle Version Comparison"]
    Request --> EmailInput["Email Input"]
    EmailInput --> Canonicalizer["Email Canonicalizer"]
    Canonicalizer --> DomainPolicy["Configured and External Domain Checks"]
    Request --> AccessContext["Access Context"]
    AccessContext --> SystemJob["System Job Marker"]
    Service["OpenFrame Service"] --> RestFactory["Package Search Rest Client"]
    RestFactory --> JsonCompatibility["Jackson 2 Compatibility"]
    Service --> PlainText["Plain Text Sanitizer"]
    Service --> LogBucket["Agent Log Bucket"]
```

## System Job Access Context

`SystemJob` marks the current thread as executing work owned by the system, such as a scheduler, message consumer, startup task, or deliberately cross-customer operation. It uses a thread-local nesting depth:

- `run` executes a `Runnable` under the marker.
- `call` executes a supplier and returns its result.
- `isRunning` reports whether the current thread is inside at least one system job.
- Nested calls restore the outer depth.
- The marker is removed when the outermost call completes, including exceptional completion.

With access enforcement enabled, customer-scoped data access can be refused when no person, API key, or device is present. A system job explicitly identifies work that is not caller-owned. It must never be used to elevate a person's access or return unfiltered customer data to a caller.

## Client Identity and Version Policies

### Application Origins

`AppOrigins.kindOf` maps known embedded-client origins to a `ClientKind`:

- `capacitor://localhost` identifies iOS.
- `https://localhost` identifies Android.
- `tauri://localhost` and `http://tauri.localhost` identify the desktop client.
- Null and unknown origins return an empty result.

### Client Identity Headers

`ClientIdentityParser.parse` accepts a compact header with the shape `kind/shellVersion bundle/bundleVersion`. It trims the header, resolves the client kind, and sanitizes each version against a conservative alphanumeric, dot, and hyphen pattern. Invalid or missing input becomes an unknown identity rather than an exception.

### Bundle Version Comparison

`BundleVersions.isBelow` compares the first three numeric segments of semantic-looking versions. If either side cannot be parsed, it returns `false`, ensuring an unknown client is not blocked by a minimum-version gate. This behavior is intentionally different from strict version validation: the policy protects availability when client metadata is absent or malformed.

## Shared Constants

`DownloadParams` is the single source for download identifiers, attribution parameters, campaign identifiers, referrer fields, and visit timestamps. Its `URLS` list identifies the URL-valued fields that are treated together.

`SsoFlowCookieNames` centralizes the signed SSO flow cookies `of_sso_invite` and `of_sso_login`, as well as the `ALL` list. The authorization server and gateway BFF can therefore write, dispatch, and clear the same cookie set without maintaining independent copies.

## Email Policy Building Blocks

### Canonicalization

`EmailAddressCanonicalizer` gives each mailbox a stable representation:

1. Trim and lowercase the address.
2. Remove a plus tag from the local part.
3. Normalize `googlemail.com` to `gmail.com`.
4. Remove dots from non-empty Gmail local parts.
5. Preserve non-Gmail local parts apart from plus-tag removal.

`canonicalAddress` rejects values without a local part and domain by throwing `BadRequestException`. `domainOf` and `canonicalDomain` provide safe domain extraction and lowercase trimming for policy lookups.

### Block Sources and Disposable Checks

`BlockedEmailAddressSource` and `BlockedEmailDomainSource` are extension points for data-backed block lists. Implementations must return `false` when they cannot answer, so a datastore failure does not prevent registration or invitation.

`DisposableDomainClientConfig` creates a declarative HTTP client only when the disposable-domain check is enabled. Connect and read timeouts are both taken from the configured timeout. `KickboxDisposableDomainChecker` calls the external service and treats timeouts, transport errors, non-2xx responses, and malformed results as not disposable. `NoopDisposableDomainChecker` supplies the disabled-mode behavior and always returns `false`.

The intended policy order is:

```mermaid
flowchart TD
    Email["Submitted Email"] --> Canonical["Canonicalize Address and Domain"]
    Canonical --> AddressSource["Blocked Address Sources"]
    AddressSource --> DomainSource["Blocked Domain Sources"]
    DomainSource --> Configured["Configured Domain Blocklist"]
    Configured --> Disposable["Disposable Domain Checker"]
    Disposable --> Decision{{"Blocked?"}}
    Decision -->|"No"| Allow["Allow Registration or Invitation"]
    Decision -->|"Yes"| Reject["Reject Address"]
    Disposable -->|"External Failure"| Allow
```

## JSON Compatibility

`Jackson2Compatibility` keeps payload behavior stable while the platform moves to Jackson 3. The shared builder customization:

- Allows null or missing primitive values to use primitive defaults.
- Prefers no-argument constructors where available.
- Preserves declaration order instead of alphabetically sorting properties.
- Allows constructors of any visibility to bind.
- Reads and writes enum names rather than `toString()` values.

`Jackson2CompatibilityAutoConfiguration` applies these settings to Spring Boot's managed `JsonMapper` with highest precedence, while still allowing an explicit Spring property to override the primitive-null behavior later in the customization chain.

Manually created clients do not automatically inherit the Spring mapper. `webClientCodecs` installs compatible Jackson codecs for `WebClient`, and `restClientConverters` registers compatible converters for `RestClient`.

## HTTP Client Support

`PackageSearchRestClientFactory.create` builds a bounded `RestClient` for package-catalog providers. It configures connect and read timeouts from the supplied `Duration`, applies the identifying user agent `OpenFrame-PackageSearch/1.0`, and uses the shared JSON compatibility converters.

`DisposableDomainClientConfig` follows the same timeout and converter pattern for the disposable-domain service, but uses the policy-specific base URL and conditional bean lifecycle.

## Logging and Connection Utilities

### Agent Log Buckets

`AgentLogBucket` assigns a machine identifier to one of 16 stable buckets using UTF-8 CRC32. `label` returns the bucket as a string for a Loki label. Null identifiers map to bucket zero. The bucket count is part of the persisted query contract: changing it before old data expires makes existing logs unreachable through the new bucket calculation.

The bucket reduces Loki index fan-out without adding high-cardinality `machine_id` labels. Writers and readers must use this exact implementation and retain matching golden tests.

### Client Disconnect Classification

`ClientDisconnectClassifier.isClientDisconnect` unwraps Reactor exceptions and walks the cause chain while tracking object identity to avoid cycles. It recognizes Reactor Netty aborted and premature-close exceptions, closed channels, and common I/O messages such as broken pipes and connection resets. Services can use this result to avoid treating a browser navigation, agent reconnect, or load-balancer timeout as an application fault.

### Client IP Selection

`ClientIps.of` prefers a non-blank edge-provided client IP after trimming it. If that value is absent, it falls back to the socket address.

## Security Utilities

`InvitationAcceptToken.generate` creates a 32-byte cryptographically random URL-safe token without padding. `InvitationAcceptToken.hash` stores the SHA-256 hexadecimal digest rather than the raw token. Possession of the invitation email is therefore required to accept an invitation, while the visible invitation identifier is not sufficient.

`Sha256` exposes UTF-8 SHA-256 bytes and hexadecimal output. It fails fast with `IllegalStateException` if the required algorithm is unavailable.

## Text, Software, and Pagination Utilities

### Plain Text

`PlainText.sanitize` removes selected HTML and Markdown constructs, preserves meaningful alternate or link text, collapses whitespace, and returns null for blank output. It limits markup input to 4,000 characters with a code-point-safe cut.

`sanitizeAndExcerpt` combines sanitization and excerpting. Character excerpts reserve space for an ellipsis, avoid splitting surrogate pairs, back off from the middle of a word, and remove trailing punctuation. Byte excerpts use UTF-8 byte budgets and the same boundary behavior. These methods are intended for one-line notification titles, push messages, and other bounded summaries.

### Software Names and Versions

`SoftwareNames` removes invisible edge characters, rejects installer placeholders and GUID-only values, and falls back from a display name to a bundle identifier or `Unnamed software`.

`SoftwareVersions.compareBySegments` compares numeric leading portions of dot-separated segments, so version ordering is numeric rather than lexicographic. `compare` uses the original string as a deterministic tie-breaker.

`SlugUtil.toSlug` creates lowercase, hyphen-separated slugs and uses `org` when the input is null. `Strings.lowerTrimmed` provides a common lowercase-and-trim operation that returns null for blank input.

### Pagination

`PageResponse<T>` is a generic transport model containing items, page and size values, total element and page counts, and a `hasNext` flag. Lombok supplies constructors, accessors, equality, and builder support for service and API DTO assembly.

## Validation Toolkit

The tool validation package separates reusable predicates from tool-specific argument classes and serialized schema concerns.

### Conditions

`ToolArgumentCondition` provides composable predicates:

- `Value` handles non-null, text, trimmed-text, and regular-expression checks.
- `Field` projects a property before evaluating a nested condition.
- `When` makes a consequence conditional.
- `CollectionItems` evaluates all or any collection elements.
- `CountMatching` limits the number of matching elements.
- `RuntimeOnly` wraps a Java predicate that should not be represented in a serialized schema.

`ToolArgumentConditions` supplies factory methods for the common forms and creates `ToolArgumentRule.Single` diagnostics.

### Rules and Diagnostics

`ToolArgumentRule.Single` returns one configured violation when its condition fails. `ToolArgumentRule.Each` evaluates collection items under an optional guard and returns one violation for every failing item. This preserves repeated-item diagnostics instead of collapsing all failures into one boolean.

### Pattern Normalization

`ToolArgumentNormalizationPatterns` projects trim and case normalization into regular expressions. It can produce uppercase enum patterns and expand eligible anchored character-class expressions into lowercase-compatible alternatives. Unsupported expressions return an empty result rather than being rewritten unsafely.

`ToolArgumentValuePatterns` caches compiled regular expressions and defines the environment-entry pattern used by tool arguments. Non-string values fail text predicates rather than being coerced implicitly.

`ValidEmailValidator` is a Jakarta Bean Validation adapter that compiles the regular expression declared by `@ValidEmail` and rejects null or non-matching values.

## Operational Guidance

- Use `SystemJob` only for work with no caller or for intentionally cross-customer internal processing.
- Treat unknown client versions as allowed unless a separate policy explicitly requires a known version.
- Keep `AgentLogBucket.BUCKET_COUNT` stable until all data written with the old value has expired.
- Use `Jackson2Compatibility.webClientCodecs` and `Jackson2Compatibility.restClientConverters` for manually built HTTP clients.
- Store invitation-token hashes, never invitation tokens.
- Preserve the fail-open behavior of external disposable-domain and block-source integrations.
- Keep client and server plain-text sanitization rules synchronized when notification rendering changes.
- Add golden tests when changing any value that crosses a service boundary, including cookie names, attribution keys, log-bucket values, and JSON serialization behavior.

## Module Boundaries

The Core module is consumed by the other OpenFrame libraries published from this repository. It does not replace specialized modules:

- Access and authorization modules own authorization flows and role resolution.
- Data modules own MongoDB, Redis, Kafka, NATS, Loki, and Pinot integration.
- API service modules own controllers, GraphQL data fetchers, and application orchestration.
- Security modules own authentication and permission enforcement.
- Client, gateway, notification, and delivery modules own their respective transport workflows.

Core should remain focused on shared, low-level contracts. New functionality belongs here when multiple modules require the same deterministic policy or compatibility behavior and when placing it in a higher-level service would create duplication or a dependency cycle.
