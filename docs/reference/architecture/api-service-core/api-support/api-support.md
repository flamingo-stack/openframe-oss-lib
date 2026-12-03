# Api Support

Api Support is a small authentication boundary inside the Api Service Core module. It provides null-safe, reusable accessors for the authenticated principal supplied to GraphQL data fetchers. The support class converts missing or unusable authentication claims into a consistent `UnauthorizedException`, allowing callers to obtain the tenant or user identity without repeating authorization checks.

The module contains one public utility class:

- `CurrentPrincipalSupport` in `com.openframe.api.support`

Source: [CurrentPrincipalSupport.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/support/CurrentPrincipalSupport.java)

## Purpose And Scope

Api Support sits between request authentication and application operations that need an authenticated identity. It does not authenticate requests, parse tokens, load users, or apply organization-level permissions. Instead, it validates the minimum principal claims required by a caller and returns the validated identifier.

Its responsibilities are:

- Safely handling a `null` `AuthPrincipal`.
- Rejecting missing or blank tenant identifiers.
- Rejecting missing or blank user identifiers.
- Preventing machine principals from being treated as human users.
- Raising the shared `UnauthorizedException` with an operation-specific message.
- Returning the validated identifier so downstream services can use it directly.

Its non-responsibilities are equally important:

- It does not create or modify an `AuthPrincipal`.
- It does not distinguish authentication from authorization beyond the human-versus-agent check.
- It does not query tenant, user, or agent repositories.
- It does not perform token refresh, session management, or permission evaluation.

## Position In The Api Service Core

Api Support is consumed by request-facing code in Api Service Core, particularly GraphQL data fetchers and service operations that receive an authentication principal. The principal is injected upstream through the security integration, while Api Support provides a common validation point before identity-dependent work begins.

```mermaid
flowchart LR
    Request["Authenticated Request"] --> Security["Security Authentication"]
    Security --> Principal["AuthPrincipal"]
    Principal --> Fetcher["GraphQL Data Fetcher"]
    Fetcher --> Support["CurrentPrincipalSupport"]
    Support --> Identity["Validated Tenant Or User Identity"]
    Identity --> Service["Domain Service Or Repository"]
    Support --> Unauthorized["UnauthorizedException"]
```

The surrounding Api Service Core module contains controllers, data fetchers, data loaders, DTOs, relay support, and domain services. Api Support is intentionally narrower than those areas: it provides identity preconditions that those components can share without duplicating null and blank-value handling.

## Component Inventory

### CurrentPrincipalSupport

`CurrentPrincipalSupport` is a `final` class with a private constructor and static methods. This design makes it a stateless utility rather than an injectable service. It has no fields, no lifecycle, and no external configuration.

| Method | Input | Successful result | Failure condition |
| --- | --- | --- | --- |
| `requireTenantId` | `AuthPrincipal`, possibly `null` | Non-blank tenant identifier | Principal is absent, or tenant identifier is absent or blank |
| `requireUserId` | `AuthPrincipal`, possibly `null` | Non-blank user identifier | Principal is absent, or user identifier is absent or blank |
| `requireHumanUserId` | `AuthPrincipal`, possibly `null` | Non-blank user identifier for a non-agent | Principal is an agent, absent, or has no usable user identifier |

The class imports three shared concepts:

- `AuthPrincipal`, which carries the authenticated identity and claims.
- `ActorType`, which identifies whether the principal represents an agent or another actor category.
- `UnauthorizedException`, which communicates an authentication failure to the caller.

## Authentication Contract

Api Support assumes that authentication has already produced an `AuthPrincipal` or supplied `null` when no principal is available. It treats the following values as invalid:

- A `null` principal.
- A `null` tenant identifier.
- An empty tenant identifier.
- A whitespace-only tenant identifier.
- A `null` user identifier.
- An empty user identifier.
- A whitespace-only user identifier.

The implementation uses `String.isBlank()`, so whitespace is rejected as well as an empty string. It returns the original non-blank value rather than normalizing or transforming it.

```mermaid
flowchart TD
    Start["Principal Received"] --> TenantCheck{"Tenant Required?"}
    TenantCheck -->|"Yes"| TenantValue["Read tenantId"]
    TenantValue --> TenantValid{"Non-Blank?"}
    TenantValid -->|"Yes"| TenantReturn["Return tenantId"]
    TenantValid -->|"No"| TenantError["Throw UnauthorizedException"]
    TenantCheck -->|"No"| UserCheck{"User Required?"}
    UserCheck --> UserValue["Read userId"]
    UserValue --> UserValid{"Non-Blank?"}
    UserValid -->|"Yes"| UserReturn["Return userId"]
    UserValid -->|"No"| UserError["Throw UnauthorizedException"]
```

## Method Behavior

### Requiring A Tenant Identifier

`requireTenantId(AuthPrincipal principal)` reads the tenant claim only when the principal is non-null. It throws `UnauthorizedException` with the message `No authenticated tenant in the request` when no usable tenant claim is present.

A successful call establishes that the caller supplied a tenant-scoped identity. It does not establish that the tenant exists, that the caller belongs to the tenant, or that the caller has permission to perform a particular operation. Those checks remain the responsibility of downstream services and authorization components.

### Requiring A User Identifier

`requireUserId(AuthPrincipal principal)` reads the principal identifier only when the principal is non-null. It throws `UnauthorizedException` with the message `No authenticated user in the request` when the principal or its identifier is unusable.

The method treats `AuthPrincipal.getId()` as the current actor identifier. For a machine principal, that identifier may represent a machine rather than a human, which is why human-only operations should use `requireHumanUserId` instead.

### Requiring A Human User Identifier

`requireHumanUserId(AuthPrincipal principal)` first checks whether the principal has actor type `ActorType.AGENT`. If so, it immediately throws `UnauthorizedException` with the message `This operation is available to users only, not agents`.

For every other actor type, including a `null` principal, it delegates to `requireUserId`. This preserves the standard missing-user validation and avoids maintaining two implementations of the user-identifier rule.

```mermaid
sequenceDiagram
    participant Fetcher as GraphQL Data Fetcher
    participant Support as CurrentPrincipalSupport
    participant Principal as AuthPrincipal
    participant Service as Domain Service

    Fetcher->>Support: requireHumanUserId(principal)
    alt principal is an agent
        Support->>Principal: getActorType()
        Principal-->>Support: AGENT
        Support-->>Fetcher: UnauthorizedException
    else principal is not an agent
        Support->>Support: requireUserId(principal)
        Support->>Principal: getId()
        Principal-->>Support: non-blank userId
        Support-->>Fetcher: userId
        Fetcher->>Service: perform operation for userId
    end
```

## Failure And Success Paths

The methods are deliberately fail-fast. They do not return `null`, an optional value, or a fallback identity. A caller that receives a return value can therefore pass it to an identity-dependent operation without adding another missing-value branch.

| Scenario | `requireTenantId` | `requireUserId` | `requireHumanUserId` |
| --- | --- | --- | --- |
| `principal == null` | Throws missing-tenant error | Throws missing-user error | Throws missing-user error through delegation |
| Missing tenant claim | Throws missing-tenant error | Not evaluated | Not evaluated |
| Missing user identifier | Not evaluated | Throws missing-user error | Throws missing-user error through delegation |
| Blank claim | Throws the corresponding missing-claim error | Throws the corresponding missing-claim error | Throws the missing-user error when the user identifier is blank |
| Actor type is `AGENT` | Returns tenant if valid | Returns identifier if valid | Throws human-only error |
| Non-agent with valid claim | Returns tenant if valid | Returns identifier if valid | Returns user identifier |

The exception type is the common contract for callers and the surrounding API error handling. Since the support class only raises `UnauthorizedException`, it does not decide how the API transport serializes the error or which HTTP or GraphQL response shape is ultimately returned.

## Data Flow

The typical identity flow is:

1. Authentication infrastructure establishes an `AuthPrincipal`.
2. A GraphQL data fetcher receives the principal through the authentication-principal injection mechanism.
3. The fetcher calls the accessor matching the operation's identity requirement.
4. Api Support validates presence, non-blank content, and, where required, actor type.
5. The accessor returns a tenant or user identifier to the caller.
6. The caller uses that identifier to scope a service operation, repository lookup, or audit action.
7. If validation fails, `UnauthorizedException` stops the operation before identity-dependent work begins.

```mermaid
flowchart TD
    Auth["Authentication Infrastructure"] --> Inject["Injected AuthPrincipal"]
    Inject --> Caller["Fetcher Or Service Caller"]
    Caller --> TenantMethod["requireTenantId"]
    Caller --> UserMethod["requireUserId"]
    Caller --> HumanMethod["requireHumanUserId"]
    TenantMethod --> TenantId["Tenant Scope"]
    UserMethod --> UserId["Actor Scope"]
    HumanMethod --> HumanId["Human User Scope"]
    TenantId --> Operation["Identity-Dependent Operation"]
    UserId --> Operation
    HumanId --> Operation
    TenantMethod --> Failure["UnauthorizedException"]
    UserMethod --> Failure
    HumanMethod --> Failure
```

## Design Characteristics

### Stateless And Deterministic

The class has no mutable state and depends only on the supplied principal. The same principal produces the same result or exception, which makes the behavior straightforward to test and safe to use from concurrent request handling.

### Null-Safe Boundary

The caller does not need to dereference the principal before invoking the helper. Each accessor checks for a `null` principal before reading claims, preventing a `NullPointerException` from obscuring the authentication failure.

### Explicit Identity Semantics

The separate human-user method makes the distinction between an actor identifier and a person identifier visible at the call site. This is important for operations such as push-device management where an agent identifier represents a machine, not a human account.

### Delegated Validation

`requireHumanUserId` delegates ordinary user validation to `requireUserId` after applying the actor-type restriction. This keeps missing-user behavior consistent and limits the special-case logic to the rule that is unique to human-only operations.

### No Authorization Overreach

A valid claim is necessary but not sufficient for access. Callers must still apply domain authorization, ownership, tenant membership, role checks, or resource existence checks as appropriate. Api Support should not be used as a replacement for those policies.

## Usage Guidance

Use the accessor that matches the minimum identity needed by the operation:

- Use `requireTenantId` when the operation must be scoped to a tenant.
- Use `requireUserId` when any authenticated actor identifier is acceptable.
- Use `requireHumanUserId` when the operation is explicitly for a person and must reject agent principals.

Call the accessor near the beginning of the operation, before loading or mutating tenant-owned data. Pass the returned value downstream rather than passing an unchecked principal or re-reading the claim in multiple places.

```java
String tenantId = CurrentPrincipalSupport.requireTenantId(principal);
String userId = CurrentPrincipalSupport.requireHumanUserId(principal);
return service.performOperation(tenantId, userId);
```

The example illustrates the intended pattern: resolve identity once, then pass validated values to the domain operation. The exact service and operation names depend on the caller and are not defined by Api Support.

## Testing Considerations

Tests for Api Support should cover both the claim validation rules and the actor distinction. The important cases are:

- A `null` principal for each accessor.
- A principal with a `null` tenant identifier.
- A principal with an empty or whitespace-only tenant identifier.
- A principal with a `null` user identifier.
- A principal with an empty or whitespace-only user identifier.
- A valid tenant identifier returned unchanged.
- A valid user identifier returned unchanged.
- An agent principal rejected by `requireHumanUserId`.
- A non-agent principal accepted by `requireHumanUserId` when its identifier is valid.
- The exact `UnauthorizedException` category and message for each failure path.

Because the class is static and has no infrastructure dependencies, these tests can remain focused unit tests. They do not require a database, GraphQL runtime, web server, or authentication provider.

## Operational And Security Notes

Api Support provides a security boundary for missing identity claims, but it cannot validate claims that are already incorrect or malicious. Trust in the principal, token signature validation, claim construction, and actor classification must be established by the authentication and security layers before this module is called.

The methods return identifiers for use by downstream code. Callers should preserve tenant scoping when accessing data and should avoid logging raw authentication data or sensitive tokens. The exception messages are intentionally concise and identify the missing authentication requirement without exposing token contents.

## Package And Delivery Context

Api Support is part of the `openframe-api-service-core` library published by OpenFrame OSS Library. The repository publishes this Maven artifact at version `7.3.41` in the documented ecosystem snapshot. The module is therefore library code: applications consume its behavior through the Api Service Core dependency rather than starting Api Support independently.

Its runtime collaborators are supplied by the broader platform:

- The security layer supplies `AuthPrincipal` and `ActorType`.
- The shared exception layer supplies `UnauthorizedException`.
- Api Service Core callers supply the operation context and enforce domain-specific authorization.

## Summary

Api Support centralizes three small but important identity checks: tenant presence, user presence, and human-only access. `CurrentPrincipalSupport` is stateless, null-safe, and fail-fast. It ensures that downstream Api Service Core code receives a usable identity or a consistent unauthorized failure, while leaving authentication, authorization policy, persistence, and transport error mapping to their respective layers.
