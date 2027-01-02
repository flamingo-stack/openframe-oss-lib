# Types Auth

The Types Auth module defines the frontend authentication contract for OpenFrame applications. It provides the shared TypeScript types used to represent authentication state, authenticated users, supported single sign-on providers, and the claims carried by JSON Web Tokens.

The module is intentionally declarative: it contains no authentication transport, token verification, persistence, or UI logic. Instead, it gives authentication providers and consumers a consistent type boundary.

## Purpose and Scope

Types Auth standardizes four related concerns:

- Authentication lifecycle state through `AuthStatus`.
- The signed-in user shape through `AuthUser`.
- Supported SSO entry points through `SSOProvider`.
- The provider-facing context contract through `AuthContextType`.
- The decoded token contract through `JWTClaims`.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is located at `src/types/auth.ts`.

## Architecture Overview

Types Auth sits between authentication implementations and the rest of the frontend. Implementations supply the behavior represented by `AuthContextType`; application components consume that contract without depending on the implementation details of an identity provider.

```mermaid
flowchart LR
    AuthProvider["Authentication Provider"] -->|"implements"| AuthContext["AuthContextType"]
    AuthContext -->|"exposes"| AuthConsumer["Frontend Consumer"]
    TokenDecoder["JWT Decoder"] -->|"produces"| JWTClaims["JWTClaims"]
    JWTClaims -->|"supports identity data"| AuthProvider
    SSOButtons["SSO Controls"] -->|"selects"| SSOProvider["SSOProvider"]
    SSOProvider -->|"starts sign-in"| AuthContext
```

The module does not prescribe whether the provider uses cookies, browser storage, an external SDK, or a backend session. Those decisions remain behind the typed context boundary.

## Core Type Model

### Auth Status

`AuthStatus` is a string-literal union with three lifecycle states:

- `loading`: authentication state is being resolved.
- `authenticated`: a valid signed-in user is available.
- `unauthenticated`: no signed-in user is available.

The status is deliberately separate from `isLoading`. This supports consumers that need both a semantic state and a simple loading flag while authentication is being initialized or refreshed.

### SSO Provider

`SSOProvider` restricts SSO initiation to the providers currently supported by the frontend contract:

- `google`
- `slack`
- `microsoft`

Because the type is a literal union, provider-selection controls can reject unsupported values at compile time. Adding a provider is a public contract change and requires updating both this type and the implementation that handles the provider.

### Auth User

`AuthUser` represents the identity exposed to authenticated UI code:

| Field | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable user identifier. |
| `email` | `string` | Yes | User email address. |
| `name` | `string` | Yes | Display name. |
| `avatar_url` | `string` | No | Optional avatar URL. |
| `provider` | `string` | Yes | Identity provider associated with the user. |

The `provider` field is intentionally broader than `SSOProvider`. It can describe identities produced by providers beyond the SSO initiation options, or preserve provider values received from an external identity system. Consumers should not assume that every `AuthUser.provider` value can be passed back to `signInWithSSO`.

### Auth Context Type

`AuthContextType` is the primary integration contract. It groups the current user, lifecycle state, and authentication commands:

| Field | Type | Description |
| --- | --- | --- |
| `user` | `AuthUser \| null` | The current authenticated user, or `null` when no user is available. |
| `status` | `AuthStatus` | Semantic authentication lifecycle state. |
| `isLoading` | `boolean` | Whether authentication work is currently in progress. |
| `signInWithSSO` | `(provider: SSOProvider) => Promise<void>` | Starts authentication with a supported SSO provider. |
| `signOut` | `() => Promise<void>` | Ends the current authenticated session. |

The nullable `user` field is important during both unauthenticated and loading states. Consumers should use `status` and `user` together rather than treating a non-null user as the only source of truth for access decisions.

### JWT Claims

`JWTClaims` describes the standard identity and validation metadata expected after decoding a JSON Web Token:

| Field | Type | Description |
| --- | --- | --- |
| `sub` | `string` | Subject identifier for the token. |
| `email` | `string` | Email associated with the token subject. |
| `aud` | `string` | Intended audience. |
| `exp` | `number` | Expiration time, represented as a numeric timestamp. |
| `iat` | `number` | Issued-at time, represented as a numeric timestamp. |
| `iss` | `string` | Issuer identifier. |
| Additional claims | `unknown` | Provider- or application-specific values accessed by key. |

The index signature permits custom claims while retaining a safe default of `unknown`. Code that reads a custom claim must narrow or validate it at the point of use rather than assuming its runtime type.

## Component Relationships

The two exported core components have different responsibilities:

- `AuthContextType` models the live session interface used by React providers and consumers.
- `JWTClaims` models token data used while establishing or validating identity.

A typical implementation may decode claims, map them into an `AuthUser`, and publish that user through an authentication context. Types Auth defines the shapes at both ends but does not perform the mapping.

```mermaid
flowchart TD
    Token["Encoded JWT"] --> Decoder["Token Decoder"]
    Decoder --> Claims["JWTClaims"]
    Claims --> Mapper["Identity Mapper"]
    Mapper --> User["AuthUser"]
    User --> Context["AuthContextType.user"]
    Context --> State["AuthStatus and isLoading"]
    State --> UI["Application UI"]
```

## Authentication State Flow

Authentication consumers should treat initialization as an asynchronous state transition. The provider begins in a loading condition, resolves the existing session, and then publishes either an authenticated or unauthenticated state.

```mermaid
stateDiagram-v2
    [*] --> Loading
    Loading --> Authenticated: "Session resolved"
    Loading --> Unauthenticated: "No valid session"
    Authenticated --> Loading: "Session refresh"
    Unauthenticated --> Loading: "Sign-in started"
    Loading --> Authenticated: "SSO succeeds"
    Loading --> Unauthenticated: "SSO fails or is cancelled"
    Authenticated --> Unauthenticated: "Sign-out succeeds"
```

The diagram describes the contract-level lifecycle. A concrete provider may use different internal states for errors, redirects, or retries, but it should expose the supported states consistently through `AuthContextType`.

## Sign-In and Sign-Out Interaction

`signInWithSSO` and `signOut` both return `Promise<void>`, which communicates that callers must handle them as asynchronous commands. The contract does not define a return payload or error class. Implementations may update context state, redirect the browser, or surface failures through their own error-handling strategy.

```mermaid
sequenceDiagram
    participant User as "User"
    participant UI as "Authentication UI"
    participant Context as "Auth Context"
    participant Identity as "Identity Provider"
    User->>UI: "Choose an SSO provider"
    UI->>Context: "signInWithSSO(provider)"
    Context->>Identity: "Start authentication"
    Identity-->>Context: "Return session or failure"
    Context-->>UI: "Update status and user"
    User->>UI: "Request sign-out"
    UI->>Context: "signOut()"
    Context-->>UI: "Clear session and publish unauthenticated state"
```

## Consumer Guidance

### Rendering Based on State

Consumers should use `status` for semantic branching and `isLoading` for progress indicators. A common policy is:

1. Render a loading state while `isLoading` is `true` or `status` is `loading`.
2. Render authenticated content only when `status` is `authenticated` and `user` is non-null.
3. Render sign-in or public content when `status` is `unauthenticated`.

The type contract does not enforce the relationship between `status` and `user`, so providers should keep those values coherent and consumers should use defensive checks at trust boundaries.

### Invoking SSO

Pass only values from `SSOProvider` to `signInWithSSO`. Do not cast arbitrary strings to the union simply to bypass compile-time validation. If provider names originate from configuration or an API, validate them before invoking the context command.

### Handling JWT Custom Claims

The `JWTClaims` index signature returns `unknown` for custom values. Narrow values explicitly before using them for authorization, routing, or display:

```typescript
function hasOrganizationClaim(
  claims: JWTClaims,
): claims is JWTClaims & { organization_id: string } {
  return (
    typeof claims.organization_id === 'string' &&
    claims.organization_id.length > 0
  );
}

function getOrganizationId(claims: JWTClaims): string | null {
  return hasOrganizationClaim(claims) ? claims.organization_id : null;
}
```

This pattern prevents unvalidated token data from being treated as a trusted string. Authorization decisions should still be enforced by the backend; frontend claims are suitable for client behavior and presentation, not as the sole security boundary.

## Design Decisions

### Explicit Lifecycle States

The three-value `AuthStatus` union provides predictable exhaustive branching and avoids the ambiguity of a single nullable user field during startup.

### Separate Loading Flag

`isLoading` gives components a direct indicator for spinners and disabled controls without requiring every consumer to interpret the semantic status value.

### Narrow Provider Input

`SSOProvider` makes supported sign-in routes explicit and prevents accidental calls with arbitrary provider names.

### Extensible Token Claims

The `JWTClaims` index signature accommodates application-specific claims without making the standard claims optional. The `unknown` value type intentionally requires consumers to validate custom data.

### Promise-Based Commands

Authentication and sign-out can involve redirects, network calls, storage updates, and session cleanup. Returning `Promise<void>` reflects that work may complete asynchronously while keeping the context API independent from a particular response format.

## Error and Edge-Case Considerations

Types Auth does not define an error model. Implementations and consumers should account for the following cases:

- SSO initiation can fail before a provider redirects the user.
- The identity provider can return an expired, malformed, or audience-mismatched token.
- A session can disappear while the application is running.
- `user` can be `null` while authentication is loading.
- Optional `avatar_url` may be absent or unusable.
- Custom JWT claims may be missing or have an unexpected runtime type.
- `signOut` can fail to complete remote session cleanup.

When a provider encounters an error, it should leave the context in a coherent state and expose error details through a separate mechanism rather than widening this foundational type without a deliberate API decision.

## Security Considerations

- Treat decoded `JWTClaims` as input that must be validated, not as proof of authorization in the browser.
- Verify token signature, issuer, audience, expiration, and any required custom claims in the trusted authentication layer.
- Avoid exposing sensitive token contents through logs or UI state.
- Do not use `AuthUser.email` or `AuthUser.provider` as a substitute for server-side permission checks.
- Narrow custom claims before using them in application logic.
- Keep sign-out behavior responsible for clearing all relevant client-visible session state.

## Testing Considerations

Tests around consumers of Types Auth should cover the contract states and command boundaries:

- Loading state with a `null` user.
- Authenticated state with a complete `AuthUser`.
- Unauthenticated state after sign-out.
- Each supported `SSOProvider` value.
- Rejected or failed asynchronous sign-in and sign-out operations.
- Missing optional `avatar_url`.
- Valid and invalid custom JWT claim shapes.
- Expired or otherwise invalid token metadata at the authentication implementation boundary.

The module itself contains type declarations rather than executable behavior, so most verification belongs in provider implementations and components that consume the types.

## Public API Summary

| Export | Kind | Role |
| --- | --- | --- |
| `AuthStatus` | Type alias | Authentication lifecycle states. |
| `SSOProvider` | Type alias | Supported SSO provider identifiers. |
| `AuthUser` | Interface | Frontend representation of the current user. |
| `AuthContextType` | Interface | Context state and authentication commands. |
| `JWTClaims` | Interface | Standard and extensible decoded JWT claims. |

`AuthContextType` and `JWTClaims` are the core components identified for this module. The supporting `AuthStatus`, `SSOProvider`, and `AuthUser` declarations form the data model required to use those contracts correctly.

## Summary

Types Auth is the shared authentication vocabulary for the frontend package. It separates identity data from authentication behavior, models asynchronous session state explicitly, constrains SSO provider selection, and keeps custom token claims extensible but type-safe. Authentication implementations can evolve independently as long as they continue to satisfy `AuthContextType` and produce data compatible with `JWTClaims` and `AuthUser`.
