# Repository Email

## Overview

The Repository Email module provides Mongo-backed implementations of the email blocking policy sources used during account registration. It evaluates two independent deny-list dimensions:

- A canonical email address can be blocked directly.
- An email domain can be blocked for every address in that domain.

Both implementations are Spring components and delegate persistence to repository interfaces in the same `openframe-data-mongo-sync` artifact. Their failure policy is deliberately permissive: a Mongo data-access failure is logged and treated as “not blocked,” so an unavailable policy store does not independently prevent registration.

The module is part of the published Maven artifact `com.openframe.oss:openframe-data-mongo-sync` at version `7.3.41`.

## Module Responsibilities

Repository Email is intentionally narrow. It adapts the core email policy contracts to stored Mongo records without embedding registration orchestration, email parsing, or policy composition.

| Responsibility | Implementation |
|---|---|
| Address deny-list lookup | `StoredBlockedEmailAddressSource` |
| Domain deny-list lookup | `StoredBlockedEmailDomainSource` |
| Persistence access | `BlockedEmailAddressRepository` and `BlockedEmailDomainRepository` |
| Email canonicalization support | `EmailAddressCanonicalizer.domainOf`, used for safe address-domain logging |
| Error behavior | Catch `DataAccessException`, log a limited identifier, and return `false` |

## Architecture Overview

The core email package defines the policy-source contracts, while Repository Email supplies the persistence-backed adapters. A higher-level registration policy can query either source independently and combine the results with other policy sources.

```mermaid
flowchart LR
    RegistrationPolicy["Registration Policy"] --> AddressSource["Stored Blocked Email Address Source"]
    RegistrationPolicy --> DomainSource["Stored Blocked Email Domain Source"]
    AddressSource --> AddressContract["Blocked Email Address Source"]
    DomainSource --> DomainContract["Blocked Email Domain Source"]
    AddressSource --> AddressRepository["Blocked Email Address Repository"]
    DomainSource --> DomainRepository["Blocked Email Domain Repository"]
    AddressRepository --> Mongo["MongoDB"]
    DomainRepository --> Mongo
    AddressSource --> Canonicalizer["Email Address Canonicalizer"]
```

The source classes are located in the `openframe-data-mongo-sync` module:

- [`StoredBlockedEmailAddressSource`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/email/StoredBlockedEmailAddressSource.java)
- [`StoredBlockedEmailDomainSource`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/email/StoredBlockedEmailDomainSource.java)

The contracts and canonicalization utility are supplied by the sibling `openframe-core` package rather than reimplemented here. The module graph resolves them as `BlockedEmailAddressSource`, `BlockedEmailDomainSource`, and `EmailAddressCanonicalizer`.

## Address Blocking

`StoredBlockedEmailAddressSource` implements `BlockedEmailAddressSource` and accepts a canonical email address. It performs an identifier lookup through `BlockedEmailAddressRepository.existsById(canonicalAddress)`.

### Address Lookup Flow

```mermaid
flowchart TD
    AddressInput["Canonical Email Address"] --> AddressSource["Stored Blocked Email Address Source"]
    AddressSource --> AddressLookup["Repository existsById"]
    AddressLookup --> AddressDecision{{"Address Found?"}}
    AddressDecision -->|"Yes"| AddressBlocked["Return true: blocked"]
    AddressDecision -->|"No"| AddressAllowed["Return false: allowed"]
    AddressLookup --> AddressFailure{{"Data Access Error?"}}
    AddressFailure -->|"Yes"| AddressDomain["Extract Domain for Log"]
    AddressDomain --> AddressWarning["Log Warning Without Full Address"]
    AddressWarning --> AddressFailOpen["Return false: fail open"]
```

The implementation uses `EmailAddressCanonicalizer.domainOf` only when producing a warning. This limits the logged identifier to the address domain rather than logging the full email address. The lookup itself receives the already canonicalized address, so this component does not define normalization rules.

## Domain Blocking

`StoredBlockedEmailDomainSource` implements `BlockedEmailDomainSource` and accepts a domain value. It performs a direct lookup through `BlockedEmailDomainRepository.existsById(domain)`.

A stored domain entry takes effect on the next lookup because the source performs one repository read for each requested domain. No in-memory cache or refresh interval is introduced by this module.

### Domain Lookup Flow

```mermaid
flowchart TD
    DomainInput["Canonical Email Domain"] --> DomainSource["Stored Blocked Email Domain Source"]
    DomainSource --> DomainLookup["Repository existsById"]
    DomainLookup --> DomainDecision{{"Domain Found?"}}
    DomainDecision -->|"Yes"| DomainBlocked["Return true: blocked"]
    DomainDecision -->|"No"| DomainAllowed["Return false: allowed"]
    DomainLookup --> DomainFailure{{"Data Access Error?"}}
    DomainFailure -->|"Yes"| DomainWarning["Log Domain Lookup Warning"]
    DomainWarning --> DomainFailOpen["Return false: fail open"]
```

The domain source logs the requested domain when a data-access operation fails. Callers should therefore avoid passing sensitive or untrusted values as domains without applying the canonicalization expected by the core email policy contracts.

## Shared Failure Policy

Both sources catch Spring `DataAccessException` around the repository lookup. They then emit a warning and return `false`.

```mermaid
sequenceDiagram
    participant Policy as "Registration Policy"
    participant Source as "Repository Email Source"
    participant Store as "Mongo Repository"

    Policy->>Source: Check address or domain
    Source->>Store: existsById(identifier)
    alt identifier exists
        Store-->>Source: true
        Source-->>Policy: blocked
    else identifier does not exist
        Store-->>Source: false
        Source-->>Policy: allowed
    else datastore failure
        Store-->>Source: DataAccessException
        Source-->>Source: Log warning with limited identifier
        Source-->>Policy: allowed, fail open
    end
```

This is a policy decision, not an accidental consequence of exception handling:

- A successful match blocks the registration candidate.
- A successful miss allows this source to pass the candidate.
- A datastore failure also allows this source to pass the candidate.
- Other policy sources may still reject the registration.

The fail-open behavior prevents an outage in the blocked-email datastore from becoming an automatic registration outage. It also means operational monitoring is important: warning logs are the signal that deny-list enforcement may be temporarily incomplete.

## Dependency Injection And Lifecycle

Both classes use Lombok `@RequiredArgsConstructor` to require their repository dependency through constructor injection. Spring discovers each class through `@Component` and manages its lifecycle.

The effective dependency structure is:

```text
StoredBlockedEmailAddressSource
  -> BlockedEmailAddressRepository

StoredBlockedEmailDomainSource
  -> BlockedEmailDomainRepository

StoredBlockedEmailAddressSource
  -> BlockedEmailAddressSource
  -> EmailAddressCanonicalizer.domainOf (logging support)

StoredBlockedEmailDomainSource
  -> BlockedEmailDomainSource
```

The sources do not own transactions, create indexes, mutate deny-list records, or expose an HTTP endpoint. Those concerns belong to the surrounding data and service layers.

## Operational Considerations

### Logging

Address lookup failures log the domain derived from the canonical address and the exception message, rather than the complete address. Domain lookup failures log the requested domain. Logs should be treated as operational diagnostics and should not be considered a durable audit trail.

### Availability

Because failures return `false`, a healthy application can continue registration when MongoDB is unavailable. The trade-off is reduced enforcement of the stored deny lists during the failure window. Alerting should monitor the warning messages emitted by both sources.

### Consistency

Each check reads the repository at request time. Newly stored address or domain entries are therefore visible to subsequent lookups without a local cache invalidation step. The behavior depends on the consistency and availability characteristics of the configured MongoDB repository.

### Privacy

The address source intentionally derives only a domain for its failure log. Callers and operators should still review domain logging against their privacy requirements, especially where domains can identify customers or organizations.

## Component Reference

### `StoredBlockedEmailAddressSource`

- Implements `BlockedEmailAddressSource`.
- Accepts a canonical email address.
- Uses `BlockedEmailAddressRepository.existsById` for exact address membership.
- Returns `true` for a stored address and `false` for a missing address.
- On `DataAccessException`, logs the derived domain and returns `false`.

### `StoredBlockedEmailDomainSource`

- Implements `BlockedEmailDomainSource`.
- Accepts an email domain.
- Uses `BlockedEmailDomainRepository.existsById` for domain membership.
- Returns `true` for a stored domain and `false` for a missing domain.
- On `DataAccessException`, logs the domain and returns `false`.

## Testing And Extension Guidance

Tests for this module should focus on observable policy behavior rather than implementation details:

1. A repository hit returns `true` for the corresponding source.
2. A repository miss returns `false`.
3. A `DataAccessException` returns `false` and emits a warning.
4. Address failures do not log the complete email address.
5. Each source delegates to its own repository with the supplied identifier.

When adding another stored email policy source, implement the appropriate core contract, keep persistence behind a repository interface, preserve the documented fail-open behavior unless the policy explicitly changes, and avoid logging more email data than necessary. Any change to the public contracts or source semantics should be reviewed as a cross-module library change because `openframe-data-mongo-sync` is consumed by OpenFrame services.

## Summary

Repository Email is a small policy-adapter module with a clear boundary: it turns Mongo existence checks into address and domain blocking decisions. Its two Spring-managed sources are independent, request-time lookups with deliberate fail-open behavior and privacy-conscious warning logs. The surrounding registration workflow remains responsible for invoking these sources and combining their results with the rest of the email policy.
