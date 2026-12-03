# Core Foundation

Core Foundation is the shared Java foundation published by OpenFrame OSS as `com.openframe.oss:openframe-core`. At version `7.3.41`, it provides small, dependency-light contracts and utilities used by the API, authorization, gateway, client, data, and event-processing modules.

The module is intentionally cross-cutting rather than service-specific. It standardizes client identity and version handling, email policy primitives, JSON behavior, pagination, log partitioning, REST client construction, text normalization, hashing, software metadata, and reusable tool-argument validation.

## Responsibilities

Core Foundation concentrates behavior that must remain consistent across multiple services:

- **Client compatibility:** identify client shells from request headers and origins, then compare client bundle versions safely.
- **Authentication flow constants:** keep SSO cookie names and download-attribution parameter names in one place.
- **Email policy support:** canonicalize addresses, expose blocklist extension points, and optionally check disposable domains through a bounded external client.
- **Serialization compatibility:** preserve selected Jackson 2 behavior when applications use Jackson 3 and when clients build their own `WebClient` or `RestClient` instances.
- **Operational utilities:** classify client disconnects, partition agent logs into stable Loki buckets, create package-search clients, and produce API-safe excerpts.
- **Common data and validation types:** represent paginated responses and compose declarative validation rules for tool arguments.

## Architecture Overview

Core Foundation is consumed as a library. Its static helpers and value types can be called directly, while its Spring Boot auto-configuration and conditional components are activated when the artifact is placed on an application classpath.

```mermaid
flowchart LR
    Consumers["OpenFrame Services"] --> Foundation["Core Foundation"]
    Foundation --> Client["Client Compatibility"]
    Foundation --> Email["Email Policy"]
    Foundation --> Json["Jackson Compatibility"]
    Foundation --> Ops["Operational Utilities"]
    Foundation --> Validation["Tool Validation"]
    Foundation --> Shared["Shared Constants and DTOs"]
    Email --> External["Optional Disposable Domain Service"]
    Json --> Spring["Spring Managed JsonMapper"]
    Json --> Http["WebClient and RestClient Codecs"]
    Ops --> Loki["Loki Agent Log Queries"]
```

The module does not own request controllers, persistence repositories, or messaging workflows. Those responsibilities remain in the service and data modules that consume these contracts.

## Package Areas

### Client Compatibility

The `com.openframe.core.clientversion` package handles client metadata at protocol boundaries.

- `AppOrigins` maps known application origins to `ClientKind` values. Null and unknown origins produce an empty `Optional`, allowing callers to distinguish an unsupported origin from a recognized mobile or desktop shell.
- `ClientIdentityParser` accepts the strict form `kind/shell-version bundle/bundle-version`. It trims the header, returns an unknown identity for malformed input, and replaces invalid version tokens with `ClientIdentity.UNKNOWN_VERSION`.
- `BundleVersions.isBelow` compares the first three numeric version segments. A version that does not match the numeric `major.minor.patch` prefix is treated as unknown and is never considered below the minimum. This fail-open behavior prevents an unrecognized client from being blocked accidentally.

```mermaid
flowchart TD
    Header["Client Identity Header"] --> Parse["ClientIdentityParser"]
    Parse --> Identity["Client Kind and Versions"]
    Identity --> Compare["BundleVersions"]
    Compare --> Decision{{"Known Version Below Minimum?"}}
    Decision -->|"yes"| Gate["Apply Compatibility Policy"]
    Decision -->|"no or unknown"| Allow["Do Not Block on Version"]
    Origin["Application Origin"] --> Origins["AppOrigins"]
    Origins --> Kind["Recognized Client Kind"]
```

### Constants

The `com.openframe.core.constants` package prevents protocol names from drifting between modules.

- `DownloadParams` defines the attribution cookie, download identifier, campaign parameters, click identifiers, visit timestamps, and the URL-related parameter subset exposed through `URLS`.
- `SsoFlowCookieNames` defines the signed invitation and login flow cookies and exposes both through `ALL`. The shared list is important because the authorization server writes and dispatches these cookies while the gateway clears them when a new login begins.

These constants are names and contracts, not request handlers. Callers remain responsible for parsing, signing, validating, and persisting their values.

### Email Policy

The `com.openframe.core.email` package supplies reusable building blocks for registration and invitation policies.

#### Canonicalization

`EmailAddressCanonicalizer` normalizes a mailbox to a stable comparison form:

1. Trim and lowercase with `Locale.ROOT`.
2. Remove a plus tag from the local part when one exists.
3. Normalize `gmail.com` and `googlemail.com` to `gmail.com`.
4. Remove dots from Gmail local parts, except when removing them would leave an empty local part.
5. Preserve the local part and lowercase domain for other providers.

`isAddress` performs a deliberately small structural check for a non-empty local and domain portion. `canonicalAddress` throws `IllegalArgumentException` for invalid input, while `domainOf` returns a canonical domain or null.

#### Block Sources and Disposable Checks

`BlockedEmailAddressSource` and `BlockedEmailDomainSource` are extension points for externally maintained deny lists. Implementations are expected to fail open: an unavailable source returns `false` rather than preventing registration or invitation.

Disposable-domain checking is conditional:

- When `openframe.email-domain-policy.disposable-check.enabled` is true or absent, `DisposableDomainClientConfig` creates a declarative HTTP client and `KickboxDisposableDomainChecker` performs the check.
- Connect and read timeouts both use `openframe.email-domain-policy.disposable-check.timeout-ms`.
- A timeout, non-success response, malformed response, DNS failure, or other exception is logged and treated as not disposable.
- When the property is false, `NoopDisposableDomainChecker` is created instead and always returns false.

```mermaid
flowchart TD
    Address["Submitted Email Address"] --> Canonicalize["Canonicalize Address and Domain"]
    Canonicalize --> AddressSource["Blocked Address Sources"]
    Canonicalize --> DomainSource["Blocked Domain Sources"]
    Canonicalize --> Disposable["Disposable Domain Checker"]
    Disposable --> Enabled{{"External Check Enabled?"}}
    Enabled -->|"yes"| Kickbox["Bounded External Check"]
    Enabled -->|"no"| Noop["Noop Checker"]
    AddressSource --> Policy["Registration or Invitation Policy"]
    DomainSource --> Policy
    Kickbox --> Policy
    Noop --> Policy
```

### Jackson Compatibility

`Jackson2Compatibility` centralizes mapper settings needed during the Jackson 2 to Jackson 3 transition:

- null or missing primitive values retain Jackson 2-compatible default handling;
- no-argument constructors are preferred through `PreferNoArgsConstructorIntrospector`;
- declaration order is preserved instead of alphabetically sorting properties;
- constructors of any visibility can be used for binding;
- enum serialization and deserialization use `name()` rather than `toString()`.

`Jackson2CompatibilityAutoConfiguration` applies these settings to Spring Boot's managed `JsonMapper` with highest precedence, while still allowing a later explicit Spring Boot setting to win where documented. Applications that build clients manually should use `Jackson2Compatibility.webClientCodecs` or `Jackson2Compatibility.restClientConverters`; otherwise those clients retain their own defaults.

### Logs, Pagination, and REST Clients

#### Agent Log Buckets

`AgentLogBucket` deterministically maps a machine identifier to one of 16 buckets using CRC32 over UTF-8 bytes. The resulting bucket label is stable and language-independent. Blank or null machine identifiers map to bucket 0. Writers and readers must use the same algorithm and `BUCKET_COUNT`; changing either before old data expires makes existing logs unreachable.

The bucket is intended as a Loki stream label, reducing the amount of a tenant's log stream that must be fetched before filtering by per-line machine metadata without creating a high-cardinality label for every machine.

#### Page Responses

`PageResponse<T>` is a Lombok-backed generic response model containing items, page number, page size, total element count, total page count, and a `hasNext` flag. It supports no-argument construction, all-argument construction, getters and setters, and a super-builder.

#### Package Search REST Clients

`PackageSearchRestClientFactory.create` builds a synchronous Spring `RestClient` with:

- the supplied base URL;
- the supplied connect and read timeout;
- the identifying `OpenFrame-PackageSearch/1.0` user agent;
- the shared Jackson compatibility converters.

The factory standardizes outbound package-search traffic without prescribing the upstream API shape.

### Text and Utility Functions

The `com.openframe.core.util` package contains focused helpers:

- `ClientDisconnectClassifier` unwraps Reactor errors and walks their cause chain. It recognizes Netty aborts, closed channels, premature closes, and common disconnect messages such as broken pipes and connection resets. Recognized disconnects can be handled as expected peer behavior rather than server faults.
- `PlainText` removes supported HTML and Markdown constructs, collapses whitespace, and returns null for empty results. Its excerpt functions preserve Unicode code points, avoid cutting inside words where possible, remove trailing punctuation, and support both character and UTF-8 byte budgets.
- `Sha256.hex` returns the lowercase hexadecimal SHA-256 digest of a UTF-8 string.
- `SlugUtil.toSlug` creates lowercase hyphen-oriented slugs and uses `org` as the fallback input for null values.
- `SoftwareNames` rejects invisible values, installer placeholders, and GUID-only names, then falls back to a bundle identifier or `Unnamed software`.
- `SoftwareVersions.compare` compares dot-separated numeric prefixes segment by segment, so numeric ordering takes precedence over lexicographic ordering.
- `Strings.lowerTrimmed` trims and lowercases text or returns null when Spring's `hasText` check fails.

### Validation

`ValidEmailValidator` implements the project-specific `ValidEmail` constraint by compiling the annotation's configured regular expression and applying it to the complete value. Null values are invalid for this validator.

The tool validation types separate reusable predicates from diagnostics:

- `ToolArgumentCondition` models value, field, collection, conditional, and runtime-only checks.
- `ToolArgumentConditions` provides factories for common conditions such as non-null, has-text, maximum matching counts, runtime predicates, and rules.
- `ToolArgumentRule.Single` reports one violation when its condition fails.
- `ToolArgumentRule.Each` evaluates collection items individually and reports one diagnostic for each failing item, optionally guarded by another condition.
- `ToolArgumentValuePatterns` caches compiled regular expressions and provides text matching primitives, including the environment-entry format.
- `ToolArgumentNormalizationPatterns` derives regular expressions that accept trimmed and case-normalized representations of existing enum values and supported character classes.

```mermaid
flowchart LR
    Argument["Tool Argument"] --> Condition["Composable Conditions"]
    Condition --> Field["Field and Collection Checks"]
    Condition --> Value["Value and Pattern Checks"]
    Condition --> Guard["Conditional Checks"]
    Field --> Rule["Tool Argument Rule"]
    Value --> Rule
    Guard --> Rule
    Rule --> Violations["Constraint Violations"]
```

## Runtime Integration

Core Foundation is used at several system boundaries:

1. **HTTP ingress:** client headers, origins, email values, and SSO cookie names are interpreted using shared contracts.
2. **HTTP egress:** package-search and disposable-domain clients use bounded timeouts and compatible JSON codecs.
3. **Serialization:** Spring-managed and manually constructed mappers use the same compatibility policy.
4. **Streaming and logging:** disconnect classification and stable agent-log bucketing keep reactive behavior and Loki queries consistent.
5. **API responses:** shared pagination and plain-text utilities keep response shapes and notification excerpts predictable.
6. **Tool execution:** reusable conditions and rules allow tool schemas to validate arguments without coupling validation logic to a particular argument DTO.

## Failure And Compatibility Policies

Several design choices are intentionally conservative:

- Unknown client versions are not considered below a minimum.
- Unknown application origins are returned as empty rather than guessed.
- External email checks fail open.
- Blocklist source failures must fail open.
- Client disconnect exceptions are distinguishable from application failures.
- Log bucket parameters are fixed for the lifetime of stored data.
- JSON compatibility is applied consistently to Spring and manually built HTTP clients.

These policies reduce accidental user blocking and cross-service protocol drift, but they also mean callers must explicitly add stricter enforcement where a fail-closed policy is required.

## Published Artifact And Consumers

The repository publishes Core Foundation as `com.openframe.oss:openframe-core:7.3.41`. The artifact is part of the OpenFrame OSS Library Maven surface and is consumed by the OpenFrame OSS Tenant at its declared Maven dependency version. The repository also publishes related NATS Rust and frontend artifacts, but those are separate library surfaces from Core Foundation.

## Source Files

The implementation is in the `openframe-core` source tree:

- [Client compatibility sources](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-core/src/main/java/com/openframe/core/clientversion)
- [Email policy sources](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-core/src/main/java/com/openframe/core/email)
- [Jackson compatibility sources](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-core/src/main/java/com/openframe/core/jackson)
- [Operational utility sources](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-core/src/main/java/com/openframe/core/util)
- [Validation sources](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-core/src/main/java/com/openframe/core/validation)
