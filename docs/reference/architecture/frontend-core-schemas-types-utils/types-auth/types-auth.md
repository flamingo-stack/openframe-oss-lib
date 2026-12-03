# Types Auth

The Types Auth module defines the shared TypeScript contracts for authentication state, signed-in users, single sign-on providers, and JSON Web Token claims in the OpenFrame frontend core library. It is a type-only boundary: it does not perform authentication, persist sessions, decode tokens, or communicate with an identity provider.

The module is implemented in [`openframe-frontend-core/src/types/auth.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/auth.ts).

## Purpose and Scope

Types Auth gives authentication-aware components a consistent vocabulary for:

- Representing the current authentication lifecycle with `AuthStatus`.
- Describing the signed-in user with `AuthUser`.
- Identifying supported SSO providers with `SSOProvider`.
- Exposing authentication state and actions through `AuthContextType`.
- Representing standard and application-specific JWT claims with `JWTClaims`.
- Distinguishing regular users from super administrators with `UserRole`.

The module intentionally separates **state and contract definitions** from authentication implementation. A provider, context implementation, API client, or route guard can consume these types without coupling the type layer to a particular authentication SDK.

## Module Contents

| Type | Category | Responsibility |
| --- | --- | --- |
| `UserRole` | String union | Restricts application roles to `user` and `super_admin`. |
| `AuthStatus` | String union | Describes whether authentication is loading, established, or absent. |
| `SSOProvider` | String union | Restricts SSO sign-in requests to Google, Slack, or Microsoft. |
| `AuthUser` | Interface | Describes the application-level identity of the current user. |
| `AuthContextType` | Interface | Defines the state and operations exposed by an authentication context. |
| `JWTClaims` | Interface | Models required JWT metadata and permits additional claims. |

## Architecture Overview

Types Auth sits at the shared type boundary between authentication infrastructure and frontend consumers. Authentication implementations provide values that satisfy the contracts, while UI and application code reads the state or invokes the declared actions.

```mermaid
flowchart LR
    IdentityProvider["Identity Provider"] --> AuthImplementation["Authentication Implementation"]
    AuthImplementation --> AuthContext["Auth Context"]
    AuthContext --> AuthContextType["AuthContextType"]
    AuthContextType --> AuthConsumer["Frontend Consumer"]
    AuthImplementation --> JWTClaims["JWTClaims"]
    JWTClaims --> AuthUser["AuthUser"]
    AuthUser --> AuthContext
```

The diagram represents type relationships rather than runtime calls. `AuthContextType` describes the context surface, `JWTClaims` describes token data at the security boundary, and `AuthUser` describes the normalized user object exposed to application code.

## Type Relationships

```mermaid
classDiagram
    class AuthUser {
        +string id
        +string email
        +string name
        +string avatar_url
        +UserRole role
        +string provider
    }

    class AuthContextType {
        +AuthUser user
        +AuthStatus status
        +boolean isLoading
        +boolean isSuperAdmin
        +signInWithSSO(provider) Promise~void~
        +signOut() Promise~void~
    }

    class JWTClaims {
        +string sub
        +string email
        +UserRole user_role
        +string aud
        +number exp
        +number iat
        +string iss
        +unknown customClaims
    }

    class UserRole {
        <<enumeration>>
        user
        super_admin
    }

    class AuthStatus {
        <<enumeration>>
        loading
        authenticated
        unauthenticated
    }

    class SSOProvider {
        <<enumeration>>
        google
        slack
        microsoft
    }

    AuthContextType --> AuthUser : exposes
    AuthContextType --> AuthStatus : reports
    AuthContextType --> SSOProvider : accepts
    AuthUser --> UserRole : contains
    JWTClaims --> UserRole : may contain
```

## Authentication State Model

`AuthStatus` represents the coarse-grained lifecycle of authentication:

- `loading` means the application is still determining whether a session exists.
- `authenticated` means a valid application user is available or has been established.
- `unauthenticated` means no authenticated session is available.

`isLoading` is also exposed on `AuthContextType`. Consumers should use the status and loading flag according to the context implementation's contract. The types do not enforce whether `isLoading` is equivalent to `status === 'loading'`, so the implementation remains responsible for keeping the values coherent.

```mermaid
stateDiagram-v2
    [*] --> loading
    loading --> authenticated: session accepted
    loading --> unauthenticated: no valid session
    unauthenticated --> loading: sign-in started
    authenticated --> loading: session refresh or transition
    authenticated --> unauthenticated: sign-out or session expiry
```

## Auth User Contract

`AuthUser` is the normalized identity exposed to the frontend. It contains the following fields:

- `id`: Required application user identifier.
- `email`: Required email address associated with the identity.
- `name`: Required display name.
- `avatar_url`: Optional avatar URL. Consumers must handle the absence of an avatar.
- `role`: Required application role constrained by `UserRole`.
- `provider`: Required provider identifier as a string.

The `provider` field is intentionally broader than `SSOProvider`. This allows the normalized user model to represent identities from providers or authentication paths that are not currently accepted by the `signInWithSSO` action. Code that needs to make provider-specific decisions should validate or narrow this value at the point of use.

## Authentication Context Contract

`AuthContextType` defines the state and actions an authentication context makes available to consumers:

| Member | Type | Meaning |
| --- | --- | --- |
| `user` | `AuthUser \| null` | Current normalized user, or `null` when no user is available. |
| `status` | `AuthStatus` | Current authentication lifecycle state. |
| `isLoading` | `boolean` | Whether authentication work is in progress. |
| `isSuperAdmin` | `boolean` | Convenience flag for super-administrator checks. |
| `signInWithSSO` | `(provider: SSOProvider) => Promise<void>` | Starts SSO authentication for a supported provider. |
| `signOut` | `() => Promise<void>` | Ends the current authenticated session. |

The asynchronous action signatures communicate that sign-in and sign-out may involve network requests, redirects, SDK operations, or session persistence. The module does not prescribe how failures are represented; implementations may surface errors through rejected promises or an adjacent error state.

## SSO Provider Contract

`SSOProvider` currently permits three provider values:

| Value | Intended meaning |
| --- | --- |
| `google` | Google-based single sign-on. |
| `slack` | Slack-based single sign-on. |
| `microsoft` | Microsoft-based single sign-on. |

Because this is a closed string union, adding a provider is a contract change. Implementations, provider selectors, tests, and any exhaustive conditionals should be updated together when the union changes.

## JWT Claims Contract

`JWTClaims` describes the token claims that authentication code can rely on after decoding or validating a JWT:

| Claim | Type | Required | Meaning |
| --- | --- | --- | --- |
| `sub` | `string` | Yes | Subject identifier for the token. |
| `email` | `string` | Yes | Email associated with the token subject. |
| `user_role` | `UserRole` | No | Application role carried as a custom claim. |
| `aud` | `string` | Yes | Intended token audience. |
| `exp` | `number` | Yes | Expiration time, conventionally represented as a numeric timestamp. |
| `iat` | `number` | Yes | Issued-at time, conventionally represented as a numeric timestamp. |
| `iss` | `string` | Yes | Token issuer. |
| Additional properties | `unknown` | No | Provider- or application-specific custom claims. |

The index signature permits claims that are not part of the shared contract. Those values are typed as `unknown`, which requires consumers to validate and narrow them before use. The source comment explicitly directs consumers to narrow custom claims at the point of use.

A decoded object satisfying this interface is not, by itself, proof that a token is trustworthy. Signature verification, issuer and audience checks, expiration handling, and authorization decisions belong to the authentication implementation.

## Data Flow

```mermaid
sequenceDiagram
    participant Provider as Identity Provider
    participant Auth as Authentication Implementation
    participant Context as Auth Context
    participant UI as Frontend Consumer

    UI->>Context: Read authentication state
    Context-->>UI: AuthContextType
    UI->>Context: signInWithSSO(provider)
    Context->>Auth: Start provider flow
    Auth->>Provider: Authenticate user
    Provider-->>Auth: Identity and token
    Auth->>Auth: Validate JWTClaims and normalize AuthUser
    Auth-->>Context: Update user and status
    Context-->>UI: authenticated state
```

This flow shows the intended division of responsibility:

1. A consumer reads the context contract.
2. A consumer requests SSO through the typed action.
3. The implementation performs the provider interaction.
4. The implementation validates token data and maps it to `AuthUser`.
5. The context publishes the resulting state.

## Usage Patterns

### Reading Authentication State

A context consumer can use the shared contract to branch on status and safely handle the nullable user value:

```typescript
function getGreeting(auth: AuthContextType): string {
  if (auth.status === 'loading') {
    return 'Loading session';
  }

  if (auth.user === null) {
    return 'Sign in required';
  }

  return `Welcome, ${auth.user.name}`;
}
```

### Starting SSO

The provider argument is checked at compile time against the supported SSO values:

```typescript
async function startMicrosoftSignIn(auth: AuthContextType): Promise<void> {
  await auth.signInWithSSO('microsoft');
}
```

### Narrowing Custom Claims

Custom claims should be checked before use because `JWTClaims` exposes them as `unknown`:

```typescript
function getTenantId(claims: JWTClaims): string | null {
  const tenantId = claims.tenant_id;

  return typeof tenantId === 'string' ? tenantId : null;
}
```

These examples illustrate the contracts only. They do not prescribe a specific context library, token decoder, routing strategy, or persistence mechanism.

## Security and Validation Considerations

- Treat decoded JWT data as untrusted until signature and claim validation has completed.
- Validate `exp`, `iat`, `iss`, and `aud` according to the identity provider's security requirements.
- Do not authorize privileged operations solely from the client-side `isSuperAdmin` flag or `user_role` claim.
- Narrow every custom claim before using it as a URL, identifier, permission, or configuration value.
- Handle `user === null` for every unauthenticated or transitional state.
- Treat `avatar_url` as optional and avoid rendering assumptions that it is always present.
- Keep the SSO provider union and provider implementation in sync when adding or removing identity providers.

## Extension Guidelines

When changing this module:

1. Determine whether the change is a type-only refinement or a runtime contract change.
2. Update every authentication context implementation that satisfies `AuthContextType`.
3. Update UI consumers that use exhaustive checks over `AuthStatus`, `UserRole`, or `SSOProvider`.
4. Add validation for new JWT claims rather than widening existing claims to `any`.
5. Preserve nullable and optional semantics unless the authentication lifecycle guarantees have changed.
6. Add or update tests in the consuming authentication and UI modules; Types Auth itself contains declarations and no executable behavior.

## Integration Boundary

Types Auth belongs to the `frontend-core-schemas-types-utils` area of the OpenFrame OSS Library and is consumed as a shared frontend contract. It is adjacent to, but independent from, authentication features and backend security modules in the broader module tree. Those modules may implement authentication or authorization behavior, but Types Auth only defines the shapes exchanged at the frontend boundary.

## Summary

Types Auth provides six small, focused contracts that make authentication state predictable across the frontend:

- `AuthUser` is the normalized application identity.
- `AuthContextType` is the context state and action surface.
- `JWTClaims` is the validated-token shape with safely typed extension points.
- `AuthStatus` models authentication lifecycle state.
- `UserRole` models application roles.
- `SSOProvider` models supported SSO entry points.

Together, these declarations establish a stable boundary between authentication implementations and the components that consume authentication state, while leaving verification, persistence, provider integration, and authorization enforcement to the appropriate runtime layers.
