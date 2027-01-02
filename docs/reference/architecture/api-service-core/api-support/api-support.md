# Api Support

The Api Support module provides null-safe authorization helpers for API and GraphQL code that receives the current authenticated principal. It centralizes the checks needed to obtain a tenant identifier, a user identifier, or a human-only user identifier from an `AuthPrincipal`.

The module contains one utility class, `CurrentPrincipalSupport`. Its methods convert a possibly absent or incomplete principal into a validated identifier, or fail immediately with `UnauthorizedException`.

## Purpose and Scope

Api Support addresses a narrow but important boundary in the API service:

- It accepts the `AuthPrincipal` resolved for the current request.
- It validates the claims required by downstream operations.
- It distinguishes human users from agent or machine principals when an operation is user-only.
- It provides consistent unauthorized error messages.
- It keeps individual GraphQL data fetchers from duplicating null, blank-value, and actor-type checks.

The module does not authenticate requests, create principals, load users, or authorize access to a particular resource. Those responsibilities remain with the surrounding API, security, and service layers. Api Support only extracts and validates the identity information already present in the principal.

## Module Structure

Api Support has a deliberately small surface area:

| Component | Responsibility |
| --- | --- |
| `CurrentPrincipalSupport` | Static, null-safe accessors for tenant and user identity claims |

The implementation is located at `openframe-api-service-core/src/main/java/com/openframe/api/support/CurrentPrincipalSupport.java`.

## Architecture Overview

The class sits between request authentication and API business logic. GraphQL data fetchers receive the principal through the authentication-principal mechanism, then call the appropriate helper before passing an identifier to a service or repository.

```mermaid
flowchart LR
    Request["Authenticated API Request"] --> Security["Authentication Layer"]
    Security --> Principal["AuthPrincipal"]
    Principal --> Fetcher["GraphQL Data Fetcher"]
    Fetcher --> Support["CurrentPrincipalSupport"]
    Support --> Identity["Validated Tenant or User Identifier"]
    Support --> Failure["UnauthorizedException"]
    Identity --> Service["API Service or Data Access"]
```

### Dependency Relationships

Api Support has two direct code dependencies:

| Dependency | Use in Api Support |
| --- | --- |
| `AuthPrincipal` | Supplies the tenant identifier, user identifier, and actor type |
| `ActorType` | Identifies agent principals so human-only operations can reject them |
| `UnauthorizedException` | Signals that a required identity claim is absent, blank, or not permitted |

`AuthPrincipal` and `ActorType` are provided by the security authentication layer. `UnauthorizedException` is provided by the core exception layer. Api Support does not depend on a database, messaging system, network client, or mutable application state.

```mermaid
flowchart TD
    AuthPrincipal["AuthPrincipal"] --> CurrentPrincipalSupport["CurrentPrincipalSupport"]
    ActorType["ActorType"] --> CurrentPrincipalSupport
    UnauthorizedException["UnauthorizedException"] --> CurrentPrincipalSupport
    CurrentPrincipalSupport --> ApiFetchers["API Data Fetchers"]
```

## `CurrentPrincipalSupport`

`CurrentPrincipalSupport` is a `final` utility class with a private constructor. All behavior is exposed through static methods, so callers do not create or inject an instance.

The class provides three accessors:

1. `requireTenantId(AuthPrincipal principal)`
2. `requireUserId(AuthPrincipal principal)`
3. `requireHumanUserId(AuthPrincipal principal)`

Each method returns a non-blank `String` when validation succeeds. Each method throws `UnauthorizedException` when the request cannot provide the identity required by the operation.

### `requireTenantId`

`requireTenantId` obtains the tenant claim from `AuthPrincipal.getTenantId()`.

Validation behavior:

- A `null` principal is rejected.
- A `null` tenant identifier is rejected.
- A blank tenant identifier is rejected.
- A non-blank tenant identifier is returned unchanged.

Failure message:

```text
No authenticated tenant in the request
```

This method is appropriate when a service operation must be scoped to the current tenant and should never continue without that scope.

### `requireUserId`

`requireUserId` obtains the user identifier from `AuthPrincipal.getId()`.

Validation behavior:

- A `null` principal is rejected.
- A `null` user identifier is rejected.
- A blank user identifier is rejected.
- A non-blank user identifier is returned unchanged.

Failure message:

```text
No authenticated user in the request
```

The method validates that an identifier exists, but it does not inspect the actor type. An agent principal can therefore satisfy `requireUserId` if its identifier is present. Use `requireHumanUserId` when the operation must be performed by a person.

### `requireHumanUserId`

`requireHumanUserId` protects operations that require a human user rather than an automated agent.

Its behavior is ordered as follows:

1. If a principal exists and its actor type is `ActorType.AGENT`, throw `UnauthorizedException`.
2. Otherwise, delegate to `requireUserId`.
3. Return the non-blank user identifier when the delegated validation succeeds.

Failure message for an agent principal:

```text
This operation is available to users only, not agents
```

A `null` principal or a principal without an identifier is handled by the delegated `requireUserId` validation. This keeps missing-user behavior consistent across both user accessors.

## Validation Flow

The accessors use a fail-fast strategy. They do not return `null`, optional values, or sentinel values to callers. This allows downstream code to use the returned identifier directly after the helper returns.

```mermaid
flowchart TD
    Start["Receive AuthPrincipal"] --> TenantOrUser{{"Which identity is required?"}}
    TenantOrUser -->|"Tenant"| TenantClaim["Read tenant identifier"]
    TenantOrUser -->|"User"| UserClaim["Read principal identifier"]
    TenantOrUser -->|"Human user"| ActorCheck{{"Is actor type AGENT?"}}
    ActorCheck -->|"Yes"| AgentFailure["Throw UnauthorizedException"]
    ActorCheck -->|"No"| UserClaim
    TenantClaim --> TenantValid{{"Identifier is non-blank?"}}
    UserClaim --> UserValid{{"Identifier is non-blank?"}}
    TenantValid -->|"Yes"| TenantReturn["Return tenant identifier"]
    TenantValid -->|"No"| TenantFailure["Throw UnauthorizedException"]
    UserValid -->|"Yes"| UserReturn["Return user identifier"]
    UserValid -->|"No"| UserFailure["Throw UnauthorizedException"]
```

## Request Interaction

The intended interaction is simple: a data fetcher receives the current principal, selects the narrowest identity requirement for its operation, and passes the returned identifier to the next layer.

```mermaid
sequenceDiagram
    participant Request as API Request
    participant Fetcher as GraphQL Data Fetcher
    participant Support as CurrentPrincipalSupport
    participant Service as API Service

    Request->>Fetcher: Inject AuthPrincipal
    Fetcher->>Support: Call required identity accessor
    alt Principal claim is valid
        Support-->>Fetcher: Return validated identifier
        Fetcher->>Service: Pass identifier to operation
        Service-->>Fetcher: Return operation result
        Fetcher-->>Request: Return API response
    else Principal is absent or invalid
        Support-->>Fetcher: Throw UnauthorizedException
        Fetcher-->>Request: Return unauthorized failure
    end
```

## Choosing an Accessor

| Operation requirement | Accessor | Agent principal allowed? | Missing identity behavior |
| --- | --- | --- | --- |
| Tenant-scoped operation | `requireTenantId` | Not evaluated by this helper | Throws `UnauthorizedException` |
| Any principal with an identifier | `requireUserId` | Yes, if the identifier is present | Throws `UnauthorizedException` |
| Human-only operation | `requireHumanUserId` | No | Throws `UnauthorizedException` |

Use the most restrictive accessor that matches the operation:

- Choose `requireTenantId` for tenant scoping.
- Choose `requireUserId` when the operation needs the principal identifier but does not impose a human-only restriction.
- Choose `requireHumanUserId` for actions where an agent identifier must not be treated as a person identifier, such as user-owned or user-device operations.

## Error Semantics

Api Support represents all failed identity requirements as `UnauthorizedException`. There are three distinct failure cases:

| Condition | Method or methods | Message |
| --- | --- | --- |
| Principal is absent or has no tenant claim | `requireTenantId` | `No authenticated tenant in the request` |
| Principal is absent or has no user identifier | `requireUserId`, `requireHumanUserId` | `No authenticated user in the request` |
| Principal represents an agent during a human-only operation | `requireHumanUserId` | `This operation is available to users only, not agents` |

The implementation treats both `null` and blank strings as missing identity claims. It does not trim or transform a non-blank identifier before returning it.

## Security Considerations

Api Support is a claim-validation boundary, not a complete authorization mechanism.

### What It Guarantees

- A successful tenant lookup returns a non-blank tenant claim.
- A successful user lookup returns a non-blank principal identifier.
- A successful human-user lookup excludes principals whose actor type is `AGENT`.
- Missing identity information fails before the caller proceeds with the operation.

### What It Does Not Guarantee

- The principal was authenticated by Api Support.
- The caller has permission to access a particular resource.
- The user belongs to the tenant in the way required by a business rule beyond the supplied claims.
- The identifier refers to an existing database record.
- An operation is safe for every non-agent actor type.

Callers must continue to apply resource-level access checks and business authorization after obtaining the identifier. Api Support should not be used as a replacement for the API security layer or domain authorization rules.

## Operational Characteristics

`CurrentPrincipalSupport` is stateless and deterministic:

- It performs only in-memory claim reads and comparisons.
- It has no external I/O.
- It does not cache identity data.
- It is safe to call from concurrent request handling because it stores no mutable state.
- Its methods fail immediately when the required identity is unavailable.

These characteristics make the class suitable for use in high-frequency data-fetcher paths without introducing a service or repository lookup.

## Maintenance Guidance

When extending Api Support:

1. Keep accessors focused on identity presence and actor classification.
2. Preserve fail-fast behavior for required claims.
3. Use `UnauthorizedException` for missing or disallowed request identity.
4. Avoid adding database or network access to this utility class.
5. Add a distinct accessor only when a recurring identity requirement cannot be expressed clearly with the existing methods.
6. Keep human-only checks explicit so callers do not accidentally accept agent principals for user operations.

When changing an error message or actor-type rule, review all API data-fetcher call sites that use the affected accessor because the helper defines their shared failure behavior.

## Summary

Api Support is the API service's small identity-access boundary. `CurrentPrincipalSupport` turns an injected `AuthPrincipal` into a validated tenant or user identifier and consistently rejects missing claims. Its human-only accessor additionally prevents agent principals from entering operations that require a real user. The class is intentionally stateless and leaves authentication, resource authorization, persistence, and business rules to the surrounding layers.
