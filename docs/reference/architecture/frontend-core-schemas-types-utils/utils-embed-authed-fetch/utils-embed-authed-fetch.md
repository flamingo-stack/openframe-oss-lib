# Utils Embed Authed Fetch

The Utils Embed Authed Fetch module provides the shared client-side request and asset-authentication boundary for embedded OpenFrame surfaces. Its primary export, `embedAuthedFetch`, is a drop-in replacement for `fetch` that combines proxy authentication, host-supplied authentication, same-origin protection, cookie credentials, response hooks, and one-time 401 recovery.

The module is implemented in [`embed-authed-fetch.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/embed-authed-fetch.ts). It is part of the frontend-core utility layer and is used by embedded experiences such as chat, ticket-center surfaces, and authenticated attachment or documentation requests.

## Purpose And Scope

Utils Embed Authed Fetch solves a common embedded-application problem: an embedded surface may run inside a host with a different authentication model and, in some cases, a different origin from the gateway it must call.

The module provides these capabilities:

- Adds storage-backed proxy authentication through `applyProxyAuth`.
- Allows a host to register an `EmbedAuthAdapter` for JWTs, cookies, OAuth tokens, signed credentials, or other host-owned authentication.
- Merges authentication headers on every attempt, including a retry after token refresh.
- Defaults requests to `credentials: 'same-origin'`, while allowing an adapter to select another mode.
- Rejects malformed, non-HTTP(S), and unauthorized cross-origin URLs in production.
- Permits exact adapter-declared origins for native-shell gateway calls.
- Deduplicates concurrent refresh operations across duplicate module copies through a `globalThis` slot.
- Gives hosts request and response lifecycle hooks.
- Classifies asset URLs as native, bearer-authenticated, or waiting for a credential.
- Lets hosts remap backend asset paths before the frontend loads them.

The module is deliberately a utility rather than a React hook. Adapter registration is module-level so plain functions and non-React consumers can share the same authentication policy.

## Position In The Frontend Architecture

The module sits between embedded UI surfaces and the browser networking layer. It depends on the application-origin utilities, the registered-adapter registry, and proxy-auth storage, while callers depend on its fetch and asset helpers.

```mermaid
flowchart LR
    Surface["Embedded Surface"] --> Fetch["Utils Embed Authed Fetch"]
    Host["Host Auth Provider"] --> Registry["Adapter Registry"]
    Registry --> Fetch
    Fetch --> Proxy["Proxy Auth Storage"]
    Fetch --> Origins["Application Origin Utilities"]
    Fetch --> Browser["Browser Fetch API"]
    Browser --> Gateway["Gateway Or API"]
    Fetch --> Assets["Authenticated Asset Loading"]
```

The module does not own login, logout, token issuance, redirects, or global update screens. Those responsibilities remain with the host authentication and application layers. The adapter communicates only the capabilities needed by the request boundary.

## Core Component

### Embed Auth Adapter

`EmbedAuthAdapter` is the single public type that describes host-owned authentication behavior.

| Member | Type | Purpose |
| --- | --- | --- |
| `getHeaders` | `() => Record<string, string \| undefined>` | Supplies current request headers. It is called per attempt so refreshed credentials are observed. Undefined values are removed before the request is sent. |
| `credentials` | `RequestCredentials` | Overrides the request credential mode. Use `'include'` when cross-origin cookies are intentionally required and the server supports CORS and `SameSite=None`. |
| `refresh` | `() => Promise<boolean>` | Attempts one credential refresh after a 401. Returning `true` permits one retry; returning `false`, throwing, or rejecting leaves the original 401 available to the caller. |
| `beforeRequest` | `() => void \| Promise<void>` | Runs before every initial request and retry. Throwing or rejecting prevents the network request. |
| `onResponse` | `(response: Response) => void \| Promise<void>` | Runs for every response before 401 recovery. Throwing or rejecting prevents refresh and retry. |
| `allowedOrigins` | `string[]` | Exact HTTP(S) origins that may receive adapter credentials despite being different from the page origin. |
| `resolveAssetUrl` | `(url: string) => string` | Converts host data paths into absolute asset URLs. It must preserve absolute, `data:`, and `blob:` URLs when appropriate. |
| `hasCredential` | `() => boolean` | Declares whether header authentication currently has a usable credential. It prevents native asset loads from racing ahead of credential arrival. |
| `subscribe` | `(listener: () => void) => () => void` | Notifies surfaces when the host rotates or obtains a credential. |

`getHeaders`, `hasCredential`, and `subscribe` are intentionally evaluated at runtime. This supports rotating tokens and native-shell authentication that becomes available after the surface mounts.

## Registration Lifecycle

Hosts register an adapter when the embedded runtime mounts and clear it when the runtime unmounts.

```typescript
import {
  setEmbedAuthAdapter,
  subscribeEmbedCredentialSource,
} from './embed-authed-fetch';

const adapter = {
  getHeaders: () => ({
    Authorization: accessToken ? `Bearer ${accessToken}` : undefined,
  }),
  credentials: 'include' as RequestCredentials,
};

setEmbedAuthAdapter(adapter);

const unsubscribe = subscribeEmbedCredentialSource(() => {
  // Reclassify or retry surfaces that were waiting for credentials.
});

// During host teardown:
unsubscribe();
setEmbedAuthAdapter(null);
```

There is one registered adapter slot. Registering a second non-null adapter replaces the previous adapter and emits a development warning. This is intended to expose duplicate provider mounts rather than silently combine competing authentication models.

### Registration Helpers

- `setEmbedAuthAdapter(adapter)` registers or clears the host adapter.
- `hasEmbedAuthAdapter()` reports whether a host has opted into adapter-based embedded authentication.
- `subscribeEmbedCredentialChange(listener)` subscribes to credential changes on the adapter present at subscription time.
- `subscribeEmbedCredentialSource(listener)` additionally tracks adapter registration, replacement, and clearing, so surfaces can mount before the host provider.

`subscribeEmbedCredentialChange` does not automatically follow an adapter registered later. `subscribeEmbedCredentialSource` is the appropriate helper for surfaces whose mount order is independent of the host provider.

## Request Processing

`embedAuthedFetch(url, init)` normalizes headers once, performs a synchronous URL guard, and then delegates to the asynchronous request path.

```mermaid
flowchart TD
    Start["embedAuthedFetch Called"] --> Guard["Validate URL Synchronously"]
    Guard -->|"Rejected"| GuardError["Throw Before Promise Creation"]
    Guard -->|"Accepted"| Normalize["Normalize Headers"]
    Normalize --> Before["Run beforeRequest"]
    Before --> Merge["Merge Proxy Auth"]
    Merge --> AdapterHeaders["Merge Adapter Headers"]
    AdapterHeaders --> Send["Send Browser Request"]
    Send --> ResponseHook["Run onResponse"]
    ResponseHook --> Status{"401 On First Attempt?"}
    Status -->|"No"| Return["Return Response"]
    Status -->|"Yes, No Refresh"| Return
    Status -->|"Yes, Refresh Available"| Refresh["Run Deduplicated Refresh"]
    Refresh -->|"False"| Return
    Refresh -->|"True"| Retry["Recompute Headers And Retry Once"]
    Retry --> RetryResponse["Return Retry Response"]
```

### Header Merge Order

The effective header order is:

1. Caller-provided headers are normalized from `Headers`, tuple arrays, or a record.
2. If no headers were supplied, the base contains `Content-Type: application/json`.
3. `applyProxyAuth` merges the storage-backed proxy credentials. Its proxy values take precedence over caller values for the proxy-controlled keys.
4. `getHeaders()` is evaluated, and defined adapter values are merged last. Adapter values therefore override both caller and proxy values.
5. The final headers are passed to `fetch`.

Headers are rebuilt for every attempt. A retry therefore sees both newly stored proxy credentials and a newly returned adapter token. The caller's normalized base headers are copied before each merge, so one attempt cannot mutate the next attempt's input.

### Credentials Behavior

The effective credential mode is selected as follows:

1. Use `adapter.credentials` when an adapter provides it.
2. Otherwise use `init.credentials` when the caller provides it.
3. Otherwise use `'same-origin'`.

The default preserves cookie-based proxy behavior. A host that intentionally sends cookies to a different gateway origin must opt into `'include'` and configure the corresponding server-side CORS and cookie policy.

## Origin And Scheme Protection

In a browser, the wrapper resolves every URL against `window.location.href`. This covers relative, absolute, protocol-relative, and whitespace-prefixed inputs consistently.

A request is allowed when:

- The resolved URL uses `http:` or `https:` and has the same origin as the page.
- Or the resolved HTTP(S) origin appears exactly in `allowedOrigins`.
- Or the build is non-production, where cross-origin requests are allowed as a development escape hatch and a warning is emitted.

A request is rejected when:

- URL parsing fails.
- The scheme is not HTTP(S), including `javascript:`, `data:`, or `blob:`.
- The origin is cross-origin in production and is not explicitly allowlisted.

The same-origin check runs synchronously before `embedAuthedFetch` creates its returned promise. This is important: a caller cannot accidentally schedule a request with bearer credentials and discover the cross-origin error only after asynchronous work begins.

Server-side rendering skips the browser check because browser session storage is unavailable there and the client-side bearer-leak scenario does not apply. The function is still marked `'use client'` because its normal execution path is browser-oriented.

## 401 Recovery And Concurrency

When an adapter supplies `refresh`, the first 401 response starts a refresh. If the refresh resolves to `true`, the wrapper retries the same request once. The retry runs `beforeRequest`, rebuilds proxy and adapter headers, and invokes `onResponse` again.

A retry response is not refreshed again. `answeredAfterRefresh(response)` identifies a response returned by the post-refresh attempt. This lets a caller distinguish a 401 caused by an expired credential from a 401 returned after a newly issued credential was already tried.

```mermaid
sequenceDiagram
    participant Surface as Embedded Surface
    participant Fetch as Fetch Wrapper
    participant Refresh as Host Refresh
    participant Gateway as Gateway
    Surface->>Fetch: Request with adapter
    Fetch->>Gateway: Request with current headers
    Gateway-->>Fetch: 401 Unauthorized
    Fetch->>Refresh: Refresh once
    Refresh-->>Fetch: true
    Fetch->>Gateway: Retry with recomputed headers
    Gateway-->>Fetch: Response
    Fetch-->>Surface: Return retry response
```

Concurrent 401 responses share one promise stored on `globalThis`. This design prevents a thundering herd even if bundling produces multiple copies of the utility module. The shared promise is cleared after it settles, allowing a later independent expiry to start another cycle. Refresh failures are treated as `false` and do not cause an automatic retry.

The adapter's `onResponse` hook runs before this recovery logic. A host can therefore claim a response such as an application-wide upgrade response by throwing from the hook; the wrapper will not interpret that response as an authentication failure or retry it.

## Asset Authentication

Native browser asset mechanisms such as an image element, a track element, or a CSS background cannot attach arbitrary authorization headers. The module exposes a separate policy for deciding how an asset should be loaded.

`resolveAssetUrl(url)` first gives the registered adapter an opportunity to map a backend path to the gateway or another host-specific location. If no adapter resolver exists, it returns the original URL.

`assetLoadMode(url)` returns one of three values:

| Mode | Meaning |
| --- | --- |
| `native` | Give the URL directly to the browser. This covers public or cookie-authenticated page-origin assets, non-HTTP(S) URLs, and hosts without an adapter. |
| `bearer` | Fetch the asset through `embedAuthedFetch`, then draw or expose the resulting data using the caller's asset pipeline. This is required when a header credential is available. |
| `awaiting-credential` | Do not issue a native request yet. The URL is on a sanctioned gateway origin, the host declares header authentication, and no credential is currently available. Wait for `subscribeEmbedCredentialSource`. |

The classification flow is:

```mermaid
flowchart TD
    Asset["Asset URL"] --> Browser["Browser Environment?"]
    Browser -->|"No"| Native["native"]
    Browser -->|"Yes"| Adapter["Adapter Registered?"]
    Adapter -->|"No"| Native
    Adapter -->|"Yes"| Resolve["Resolve URL And Origin"]
    Resolve --> Scheme{"HTTP(S) URL?"}
    Scheme -->|"No"| Native
    Scheme -->|"Yes"| CredentialModel{"hasCredential Declared?"}
    CredentialModel -->|"No"| HeaderNow{"Authorization Present?"}
    HeaderNow -->|"No"| Native
    HeaderNow -->|"Yes"| Bearer["bearer"]
    CredentialModel -->|"Yes"| CredentialNow{"Credential Available?"}
    CredentialNow -->|"Yes"| Bearer
    CredentialNow -->|"No"| PageOrigin{"Page Origin?"}
    PageOrigin -->|"Yes"| Native
    PageOrigin -->|"No"| Waiting["awaiting-credential"]
```

A host using `next/image` or another optimizer must allow any gateway origins returned by `resolveAssetUrl`. The resolver should be idempotent and should not rewrite data or blob URLs.

## Retryability Classification

`isRetryableStatus(status)` returns `true` for:

- Status codes from 500 through 599.
- `408 Request Timeout`.
- `429 Too Many Requests`.

This helper does not itself retry requests. It provides a shared classification for callers that implement surface-specific backoff or reconnect behavior. A 401 follows the separate adapter refresh contract and is not classified as generally retryable by this helper.

## Usage Guidance

Use `embedAuthedFetch` for client-side requests whose server contract requires the embedded bearer-act-as identity, including paths such as:

- `/api/chat/*`
- `/api/docs/chat/*`
- `/api/storage/generate-upload-url`

Continue using ordinary `fetch` for routes that do not need embedded bearer-act-as authentication, such as a host's ordinary profile request. This keeps the authentication boundary explicit and avoids attaching credentials where they are unnecessary.

A minimal request looks like this:

```typescript
const response = await embedAuthedFetch('/api/chat/messages', {
  method: 'POST',
  body: JSON.stringify({ message }),
});

if (!response.ok) {
  throw new Error(`Chat request failed with status ${response.status}`);
}
```

For a host-owned token, register an adapter rather than monkey-patching `window.fetch`:

```typescript
setEmbedAuthAdapter({
  getHeaders: () => {
    const token = readCurrentAccessToken();
    return token ? { Authorization: `Bearer ${token}` } : {};
  },
  credentials: 'include',
  refresh: async () => refreshAccessToken(),
});
```

## Operational Invariants

The implementation maintains several invariants that callers can rely on:

- A production request cannot send adapter credentials to an arbitrary cross-origin URL.
- A non-HTTP(S) URL is never accepted by the browser request path.
- Adapter headers are evaluated per request attempt, not cached at registration time.
- A refresh can produce at most one retry for a given request.
- Concurrent refresh-capable 401 responses share one in-flight refresh.
- A response hook can stop refresh and retry by throwing.
- A request guard can stop both the initial request and its retry.
- Clearing the adapter removes host-specific behavior and returns sibling helpers to their non-adapter path.
- Asset loading never assumes that a native element can carry custom authorization headers.

## Failure Handling And Boundaries

The module intentionally returns ordinary `Response` objects for HTTP failures, except when a guard, response hook, or URL validation rejects the operation. Callers decide whether to display an error, retry a server failure, redirect, or log out.

In particular:

- A failed refresh does not redirect or log out the user.
- A 401 after the one retry is returned to the caller.
- A thrown `beforeRequest` error rejects without reaching the network.
- A thrown `onResponse` error rejects without refresh or retry.
- A malformed or disallowed URL throws before request scheduling.
- Host-wide decisions, such as forcing an application update, belong in adapter hooks and host state rather than in this utility.

## Testing Considerations

Tests for this module should cover both synchronous and asynchronous behavior:

- Same-origin relative and absolute URLs.
- Protocol-relative, whitespace-prefixed, malformed, and non-HTTP(S) URLs.
- Production rejection versus development cross-origin behavior.
- Exact `allowedOrigins` matching.
- Header normalization from records, `Headers`, and tuple arrays.
- Caller, proxy, and adapter header precedence.
- Fresh headers after a successful refresh.
- One retry only, including a retry that also returns 401.
- Deduplication of concurrent refresh calls, including duplicate module copies when feasible.
- Hook ordering and hook failures.
- Adapter registration, replacement, clearing, and credential subscriptions.
- Native, bearer, and awaiting-credential asset modes.
- Preservation of `data:` and `blob:` asset URLs by host resolvers.

## Summary

Utils Embed Authed Fetch is the authentication and request-safety boundary for embedded frontend surfaces. It keeps the default proxy-auth flow simple for existing callers while providing an opt-in adapter for hosts with their own tokens, cookies, native shells, refresh behavior, and asset origins. Its most important design choices are per-attempt credential recomputation, strict production origin checks, host-controlled lifecycle hooks, and global refresh deduplication.