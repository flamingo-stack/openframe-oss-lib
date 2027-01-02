# Api Service Core Services

## Purpose

The Api Service Core Services module contains the service-layer components that support domain validation, DNS-based domain verification, and single sign-on configuration management in the OpenFrame API Service Core library. It is a Spring-managed layer between API controllers or GraphQL data fetchers and infrastructure such as MongoDB repositories, encryption, audit logging, email-domain policy, and SSO processors.

The module is intentionally small but sits on a security-sensitive path. Its services determine whether SSO providers can be configured, whether users may be auto-provisioned from an email domain, how domain ownership is checked, and how the built-in OpenFrame password login is represented.

## Scope and Components

| Component | Role |
| --- | --- |
| `DefaultDomainExistenceValidator` | Provides the library default for domain-existence checks. It permits the library to operate without a SaaS-specific domain lookup implementation. |
| `JndiDomainTxtLookup` | Reads DNS TXT records through the JDK JNDI DNS provider and normalizes resolver output. |
| `SSOConfigService` | Creates, reads, updates, deletes, and toggles SSO configuration while enforcing domain, email-policy, Microsoft, encryption, audit, and post-processing rules. |

The source package is `com.openframe.api.service` in the `openframe-api-service-core` artifact. The published Maven artifact is `com.openframe.oss:openframe-api-service-core:7.3.41`.

## Architecture Overview

```mermaid
flowchart LR
    callers["API Controllers and Data Fetchers"] --> sso["SSOConfigService"]
    sso --> repository["SSOConfigRepository"]
    sso --> mapper["SSOConfigMapper"]
    sso --> encryption["EncryptionService"]
    sso --> validation["Domain Validation and Email Policy"]
    sso --> verification["SSO Domain Verification Service"]
    sso --> processor["SSO Config Processor"]
    sso --> audit["Audit Interceptor"]
    repository --> storage["SSO Configuration Storage"]
    verification --> lookup["DomainTxtLookup"]
    lookup --> jndi["JndiDomainTxtLookup"]
    jndi --> dns["DNS TXT Resolver"]
    validation --> existence["DomainExistenceValidator"]
    existence --> default_validator["DefaultDomainExistenceValidator"]
```

`SSOConfigService` is the orchestration point. The service does not perform DNS operations directly. Domain verification is delegated to `SSODomainVerificationService`, which can use the `DomainTxtLookup` abstraction and the default JNDI implementation supplied by this module. Similarly, domain-existence policy is abstracted behind `DomainExistenceValidator`, allowing a SaaS application to provide a stricter implementation without changing this library.

## Responsibilities

### SSO Configuration Lifecycle

`SSOConfigService` exposes the lifecycle operations used by login and administration surfaces:

- `getEnabledProviders()` returns enabled external providers and excludes the built-in OpenFrame provider.
- `getAvailableProviders()` returns the provider definitions supplied by `SSOProperties`.
- `getConfig(provider)` returns a complete editable response for an external provider, including a decrypted client secret, or a safe disabled default when no configuration exists.
- `upsertConfig(provider, request)` creates or updates a provider configuration and returns a `SavedConfig` record containing the response and a creation flag.
- `toggleEnabled(provider, enabled)` changes a provider's enabled state and reports whether the state changed.
- `deleteConfig(provider)` removes a provider configuration and invokes post-processing.

All repository writes are followed by the relevant `SSOConfigProcessor` callback. This keeps side effects such as cache updates, event publication, or provider-specific synchronization outside the core persistence method.

### Built-In OpenFrame Login

The built-in password login is stored differently from external identity providers. It has no client credentials and uses its configuration document as an enablement switch.

The service recognizes both provider identifiers:

- `openframe-sso`, the canonical provider identifier used by the stored configuration and discovery.
- `openframe`, an alias retained for clients that use the older identifier.

The built-in login is enabled by default when no toggle document exists. Toggling it creates the document on first use. Reading its configuration returns only the provider and enabled state, rather than external-provider credentials. Deletion returns a result that preserves the distinction between removing an external provider and removing the built-in login's toggle document.

```mermaid
flowchart TD
    request["Provider Request"] --> check{{"Built-In OpenFrame Login?"}}
    check -->|"Yes"| builtin["Read or Create Toggle Document"]
    check -->|"No"| external["Read External Provider Document"]
    builtin --> default_enabled["No Document Means Enabled"]
    builtin --> toggle["Persist Enabled State"]
    external --> response["Map Provider Configuration"]
    default_enabled --> response
    toggle --> response
```

### Validation and Normalization

Before creating or updating a configuration, `validateAutoProvision` applies the following rules:

1. Allowed domains are normalized by removing null values, trimming whitespace, removing blank entries, lowercasing with `Locale.ROOT`, and removing duplicates.
2. Generic public-domain restrictions are checked through `DomainValidationService`.
3. The configured email-domain policy is enforced through `EmailDomainPolicy`.
4. When domain verification is not required, domain existence is validated immediately.
5. Auto-provisioning requires at least one allowed domain.
6. Microsoft auto-provisioning requires `msTenantId`, which restricts that mode to single-tenant Microsoft applications.
7. The normalized domain list is written back to the request before mapping and persistence.

When domain verification is enabled, a newly supplied domain is tracked as pending instead of being treated as active immediately. This prevents an unverified domain from granting auto-provisioning rights before ownership has been proven.

```mermaid
flowchart TD
    input["SSO Configuration Request"] --> normalize["Normalize Allowed Domains"]
    normalize --> public_domain["Validate Public-Domain Rules"]
    public_domain --> email_policy["Apply Email-Domain Policy"]
    email_policy --> verification{{"Domain Verification Required?"}}
    verification -->|"No"| existence_check["Validate Domain Existence"]
    verification -->|"Yes"| pending["Track Domains for Verification"]
    existence_check --> auto_provision{{"Auto-Provision Enabled?"}}
    pending --> auto_provision
    auto_provision -->|"No"| save["Map and Persist Configuration"]
    auto_provision -->|"Yes"| domain_count{{"At Least One Domain?"}}
    domain_count -->|"No"| reject["Reject Request"]
    domain_count -->|"Yes"| microsoft{{"Microsoft Provider?"}}
    microsoft -->|"No"| save
    microsoft -->|"Yes"| tenant{{"Microsoft Tenant ID Present?"}}
    tenant -->|"Yes"| save
    tenant -->|"No"| reject
```

## Domain Existence Fallback

`DefaultDomainExistenceValidator` is a conditional Spring component. It is registered only when another `DomainExistenceValidator` is not already present, and it is excluded from replacement matching so that the default does not compete with itself.

Its `anyExists` method always returns `false`. This is deliberate library behavior: the open-source library does not block configuration merely because it cannot provide a SaaS-specific domain existence service. A consuming SaaS application can override the abstraction with an implementation that queries its own tenant or domain registry.

This fallback must not be interpreted as DNS ownership verification. Existence validation and ownership verification are separate concerns:

- Existence validation asks whether a domain is known or available to the application policy.
- Ownership verification proves control of a domain through the verification flow and TXT records.

## DNS TXT Lookup

`JndiDomainTxtLookup` implements the `DomainTxtLookup` abstraction using `InitialDirContext` and the JDK DNS context factory, `com.sun.jndi.dns.DnsContextFactory`.

For each lookup, it:

1. Builds a JNDI environment with the configured initial timeout from `SsoDomainVerificationProperties`.
2. Sets the DNS retry count to one.
3. Requests TXT attributes for the supplied DNS name.
4. Converts all returned attribute values to strings.
5. Removes resolver-added quote characters and the quote separator used for split TXT values.
6. Closes the directory context in a `finally` block.
7. Returns an empty list when there is no TXT attribute or when JNDI raises a `NamingException`.

A missing record and a lookup failure are intentionally represented identically to the caller: both mean that no usable verification value was found. The component logs the lookup failure at informational level with the requested name and exception message.

```mermaid
sequenceDiagram
    participant Verification as "SSO Domain Verification"
    participant Lookup as "JndiDomainTxtLookup"
    participant Jndi as "JDK JNDI DNS"
    participant Resolver as "DNS Resolver"

    Verification->>Lookup: Request TXT records for domain
    Lookup->>Jndi: Create DNS context with timeout
    Jndi->>Resolver: Query TXT attributes
    Resolver-->>Jndi: TXT values or lookup failure
    Jndi-->>Lookup: Attributes or NamingException
    Lookup->>Lookup: Remove quotes and join split values
    Lookup-->>Verification: Normalized records or empty list
```

## SSO Configuration Data Flow

The service keeps sensitive and policy-sensitive operations in a defined order:

1. The caller supplies a provider identifier and validated request object.
2. `SSOConfigService` normalizes and validates domain-related fields.
3. `SSOConfigMapper` maps the request to an entity or updates an existing entity.
4. `EncryptionService` protects client secrets during mapping and decrypts them only when an administrator requests an editable response.
5. `SSOConfigRepository` persists the configuration.
6. `SSODomainVerificationService` tracks domain changes and adds verification details to responses.
7. `SSOConfigProcessor` receives a post-save, post-toggle, or post-delete callback.
8. The `@Audited` annotation records the relevant configuration changes for `upsertConfig`.

The audit expression deliberately records selected settings only for newly created configurations. On updates, the expression omits those values from the change details, while the service still persists the updated configuration.

## Integration Boundaries

| Boundary | Contract or collaborator | Why it matters |
| --- | --- | --- |
| Persistence | `SSOConfigRepository` | Stores provider settings and the built-in login toggle. |
| Mapping | `SSOConfigMapper` | Converts request and entity models and handles client-secret encryption integration. |
| Secret protection | `EncryptionService` | Prevents client secrets from being stored or exposed as plaintext by default. |
| Provider metadata | `SSOProperties` | Supplies the list of providers available to administrative and login clients. |
| Domain policy | `DomainValidationService`, `EmailDomainPolicy` | Prevents invalid or disallowed domains from enabling auto-provisioning. |
| Ownership verification | `SSODomainVerificationService`, `DomainTxtLookup` | Tracks pending domains and verifies control using DNS TXT records. |
| Side effects | `SSOConfigProcessor` | Handles post-persistence behavior without coupling it to repository operations. |
| Audit | `@Audited` and audit detail keys | Captures configuration changes for operational accountability. |

## Failure and Edge-Case Behavior

- A missing external-provider configuration returns a non-null response with disabled status and empty credential fields.
- A missing external-provider document makes `toggleEnabled` return `false` and performs no write.
- A missing provider document makes `deleteConfig` return `false`.
- A missing built-in login document is interpreted as enabled.
- DNS names with no TXT record return an empty list rather than throwing to the caller.
- JNDI naming failures are logged and converted to an empty record list.
- Null, blank, duplicated, or differently cased allowed domains are normalized before validation and persistence.
- Auto-provisioning without domains is rejected with a bad-request error.
- Microsoft auto-provisioning without a tenant ID is rejected with a bad-request error.

## Extension Guidance

Consumers that need stricter tenant-specific behavior should replace the conditional `DefaultDomainExistenceValidator` with their own `DomainExistenceValidator` bean. DNS behavior can similarly be replaced at the `DomainTxtLookup` abstraction when an application needs a different resolver, caching strategy, or observability policy.

When extending `SSOConfigService` integrations, preserve these invariants:

- Never bypass client-secret encryption when mapping a request to persistence.
- Keep the OpenFrame provider alias behavior consistent until all clients use the canonical identifier.
- Continue to normalize domains before applying policy checks.
- Treat verified-domain state as distinct from domain existence.
- Invoke the matching `SSOConfigProcessor` callback after each successful mutation.
- Retain audit coverage for configuration changes.

## Source Components

The documented components are defined in the following repository paths:

- `openframe-api-service-core/src/main/java/com/openframe/api/service/DefaultDomainExistenceValidator.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/JndiDomainTxtLookup.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/SSOConfigService.java`
