# Utils Embed Authed Fetch

The Utils Embed Authed Fetch module provides the shared client-side request boundary for embedded OpenFrame surfaces. It wraps the browser `fetch` API with proxy authentication, host-supplied authentication adapters, same-origin protection, credential refresh, response hooks, and authenticated asset-loading helpers.

The module is part of the `frontend-core` artifact in OpenFrame OSS Library. Its primary exported contract is `EmbedAuthAdapter`; the module also exports the request wrapper and supporting functions used by embedded chat, ticket-center, search, upload, and media flows.

## Purpose And Scope

Embedded surfaces cannot assume one authentication model. A host may use proxy impersonation headers, cookies, a host-owned JWT, OAuth tokens, or a native shell whose gateway is necessarily cross-origin. Utils Embed Authed Fetch centralizes those differences while preserving a safe default:

- Proxy credentials are applied when available.
- Host adapter headers are applied after proxy headers and therefore take precedence.
- Requests default to `same-origin` credentials.
- Production cross-origin requests are rejected unless the adapter explicitly allowlists the destination.
- A registered refresh callback can recover once from an expired bearer token.
- Concurrent `401` responses share one refresh operation.
- Asset URLs can be resolved and classified for native or bearer-authenticated loading.

The wrapper is intended for routes that require bearer-act-as identity, including `/api/chat/*`, `/api/search`, and `/api/storage/generate-upload-url`. Routes that only require ordinary cookie authentication can continue to use browser `fetch` directly.

## Architectural Position

Utils Embed Authed Fetch sits between embedded UI code and browser networking. It composes three concerns: the default proxy-auth storage layer, the optional host adapter registry, and the browser request itself.

```mermaid
flowchart LR
    Surface["Embedded Surface"] --> Wrapper["Utils Embed Authed Fetch"]
    Wrapper --> Guard["Same-Origin Guard"]
    Wrapper --> Proxy["Proxy Auth Storage"]
    Wrapper --> Adapter["Registered Auth Adapter"]
    Wrapper --> Browser["Browser Fetch"]
    Adapter --> Headers["Headers And Credentials"]
    Adapter --> Refresh["Refresh And Retry"]
    Adapter --> Assets["Asset URL Resolution"]
    Browser --> Gateway["OpenFrame Gateway Or Same-Origin API"]
```

The module is published within `@flamingo-stack/openframe-frontend-core`, which is one of the library's published artifacts. The module itself is a frontend utility rather than a server endpoint or standalone service.

## Core Contract: Embed Auth Adapter

`EmbedAuthAdapter` is an optional host-owned integration point. A host registers one adapter with `setEmbedAuthAdapter` and clears it with `setEmbedAuthAdapter(null)` when the owning provider unmounts.

| Member | Role | Important behavior |
| --- | --- | --- |
| `getHeaders` | Supplies request headers | Called for every attempt so token rotation is observed. `undefined` values are removed before constructing `fetch` headers. |
| `credentials` | Selects the browser credential mode | Defaults to the caller's value or `same-origin`. Cross-origin cookie authentication generally requires `include`, CORS, and compatible `SameSite` configuration. |
| `refresh` | Recovers from an unauthorized response | Runs once for the first `401`; a truthy result causes one retry with freshly computed headers. |
| `beforeRequest` | Blocks a request before network access | Runs for the initial request and the retry. Rejections propagate and prevent the request. |
| `onResponse` | Observes or rejects responses | Runs for every response before refresh logic. A thrown error prevents refresh and retry. |
| `allowedOrigins` | Allows narrow cross-origin exceptions | Exact `URL.origin` values are accepted after the HTTP(S) check. Intended for native-shell gateway access. |
| `resolveAssetUrl` | Maps data asset paths to reachable URLs | Must return absolute URLs, preserve `data:` and `blob:` URLs, and be idempotent. |
| `hasCredential` | Reports whether header authentication is currently available | Enables `awaiting-credential` asset classification without forcing `getHeaders` to run for classification. |
| `subscribe` | Reports host-managed credential rotation | Returns an unsubscribe function and lets long-lived surfaces react immediately to new credentials. |

### Adapter Registration

Registration is module-level and shared through the adapter registry. The most recent non-null adapter replaces the previous adapter. In development, replacing an existing adapter emits a warning because multiple embedded runtime providers are usually a configuration error.

```typescript
setEmbedAuthAdapter({
  getHeaders: () => ({
    Authorization: accessToken ? `Bearer ${accessToken}` : undefined,
  }),
  credentials: 'include',
  refresh: refreshAccessToken,
});

// On provider teardown:
setEmbedAuthAdapter(null);
```

`hasEmbedAuthAdapter` allows sibling helpers to decide whether to route through the authenticated wrapper. `subscribeEmbedCredentialChange` observes the currently registered adapter, while `subscribeEmbedCredentialSource` also reacts when an adapter is registered, replaced, or cleared.

## Request Processing

`embedAuthedFetch` is a drop-in replacement for `fetch` with a synchronous URL guard followed by an asynchronous request pipeline.

```mermaid
flowchart TD
    Start["Call embedAuthedFetch"] --> Guard["Resolve And Validate URL"]
    Guard -->|"Invalid Or Forbidden"| Reject["Synchronous Error"]
    Guard -->|"Allowed"| Normalize["Normalize Headers"]
    Normalize --> Before["Run beforeRequest"]
    Before --> ProxyStep["Apply Proxy Authentication"]
    ProxyStep --> AdapterStep["Merge Adapter Headers"]
    AdapterStep --> Send["Send Browser Request"]
    Send --> ResponseHook["Run onResponse"]
    ResponseHook --> Status{{"Status Is 401?"}}
    Status -->|"No"| Return["Return Response"]
    Status -->|"Yes, First Attempt"| Refresh["Deduplicated Refresh"]
    Refresh -->|"False"| Return401["Return Original 401"]
    Refresh -->|"True"| Retry["Recompute Headers And Retry Once"]
    Retry --> ReturnRetry["Return Retry Response"]
```

### Header Merge Order

The implementation normalizes `RequestInit.headers` into a mutable record once. If the caller omits headers, it starts with `Content-Type: application/json`; passing an explicit empty header object opts out of that default.

Each attempt then applies layers in this order:

1. Caller-provided normalized headers.
2. Proxy authentication from `applyProxyAuth`, including the current proxy bearer and act-as values.
3. Adapter headers from `getHeaders`, which are the final values for duplicate names.
4. The selected `credentials` mode.

The base headers remain unchanged between attempts. This makes a refresh retry safe: proxy storage and adapter state are read again, allowing a rotated token to replace an expired one.

### URL Safety

The wrapper resolves every URL against `window.location.href`, including relative, absolute, protocol-relative, and whitespace-prefixed inputs. In a browser it:

- Allows only `http:` and `https:` destinations.
- Requires the destination origin to match the page origin.
- Accepts an exact adapter `allowedOrigins` match for an explicit native-shell exception.
- Allows other cross-origin destinations only outside production, with a development warning.
- Rejects malformed URLs before a request is sent.

During server-side rendering, the guard is skipped because browser session storage is unavailable and therefore cannot provide a bearer to leak. The wrapper remains a client utility because the source file declares client execution.

## Refresh And Retry Semantics

A registered adapter can provide `refresh` to implement token recovery. The sequence is deliberately bounded:

- The first response with status `401` invokes the adapter refresh path.
- Concurrent callers reuse the same promise stored on `globalThis`.
- A refresh result of `true` causes one identical request retry.
- The retry runs `beforeRequest`, recomputes proxy and adapter headers, and runs `onResponse` again.
- A `401` returned by the retry is surfaced without another refresh.
- A refresh failure is treated as `false`, and the original `401` is returned.
- Synchronous refresh exceptions and rejected refresh promises are converted to a failed refresh result.

The global in-flight slot is intentional. It preserves the single-refresh guarantee even when bundlers load more than one copy of the module. The slot is cleared after the refresh settles, allowing a later expiry cycle to refresh again.

`answeredAfterRefresh(response)` identifies a response returned by the post-refresh retry. This lets callers distinguish a retry response from a first-attempt response, especially when the retry itself is unauthorized.

## Response And Request Hooks

The hooks allow a host to enforce application-wide state transitions without embedding those decisions in the generic wrapper.

### Before Request

`beforeRequest` runs inside the returned promise, after the synchronous same-origin check. A thrown or rejected guard prevents network access. It runs again after a successful refresh, so a host can refuse the retry if its state changed during token recovery.

### On Response

`onResponse` receives every response, including the response from a retry. It runs before `401` self-healing. A thrown or rejected hook stops the request and prevents both refresh and retry. Hosts should inspect response bodies through `response.clone()` when they need to read content without consuming the caller's response.

This is useful for host-wide statuses such as a gateway response indicating that the client build must be upgraded. Such a response can be handled by the host without being misclassified as an authentication failure.

## Asset Authentication

Native browser asset mechanisms such as image elements, tracks, and CSS backgrounds cannot attach arbitrary authorization headers. The module therefore provides a separate asset policy.

```mermaid
flowchart TD
    Asset["Asset URL"] --> Resolve["resolveAssetUrl"]
    Resolve --> Mode["assetLoadMode"]
    Mode --> Native["native: Let Browser Load"]
    Mode --> Bearer["bearer: Fetch With Auth And Draw Blob"]
    Mode --> Waiting["awaiting-credential: Wait For Credential Change"]
    Waiting --> Subscribe["subscribeEmbedCredentialSource"]
    Subscribe --> Mode
```

`resolveAssetUrl` runs first when an adapter supplies it. `assetLoadMode` then classifies the resolved URL:

| Mode | Meaning |
| --- | --- |
| `native` | The browser can load the URL directly, such as a cookie-auth page-origin asset, a public third-party asset, a non-HTTP(S) URL, or a URL when no adapter is registered. |
| `bearer` | The asset must be fetched through the authenticated wrapper and converted to a drawable response, because the host has a usable header credential. |
| `awaiting-credential` | The target is an allowlisted gateway origin, the adapter declares header authentication, and no credential is available yet. The caller should wait for credential-source notification rather than trigger a guaranteed unauthorized native load. |

For adapters without `hasCredential`, classification checks whether `getHeaders()` currently returns an `Authorization` value. Adapters with `hasCredential` avoid invoking a potentially stateful header provider merely to classify an asset.

## Retryable Status Helper

`isRetryableStatus` returns `true` for server failures and selected transient statuses:

- Any status greater than or equal to `500`.
- `408 Request Timeout`.
- `429 Too Many Requests`.

It does not classify `401` as retryable. Unauthorized recovery is a separate, adapter-controlled refresh flow with a strict one-retry limit.

## Integration Guidance

Use Utils Embed Authed Fetch when a client-side embedded surface needs the bearer-act-as identity or a host-specific authentication model.

```typescript
const response = await embedAuthedFetch('/api/chat/messages', {
  method: 'POST',
  body: JSON.stringify({ message }),
});

if (!response.ok) {
  throw new Error(`Chat request failed with status ${response.status}`);
}
```

Recommended integration sequence:

1. Register the host adapter before the embedded surface mounts.
2. Provide `getHeaders` as a per-request, side-effect-free view of current credentials.
3. Provide `credentials: 'include'` only when cross-origin cookies are part of the host's design.
4. Provide `refresh` when the host can renew an expired credential safely.
5. Use `allowedOrigins` only for exact, trusted HTTP(S) gateway origins.
6. Use `resolveAssetUrl` when backend paths in host data are not directly reachable from the page origin.
7. Subscribe to credential changes for long-lived media or request surfaces.
8. Clear the adapter during provider teardown.

## Operational And Security Considerations

- Treat `getHeaders` output as sensitive. Do not log bearer values.
- Keep `allowedOrigins` short and exact; it is an explicit exception to the normal same-origin boundary.
- Do not use the development cross-origin escape hatch as a production integration strategy. Production should use a same-origin proxy or an explicitly sanctioned adapter origin.
- Ensure cross-origin cookie authentication is configured consistently with CORS and `SameSite=None` requirements.
- Keep `refresh` idempotent and side-effect-light. Logout and redirect decisions belong to the host authentication layer.
- Avoid registering multiple non-null adapters at the same time. The latest registration wins, and a development warning identifies the conflict.
- Use `onResponse` for host-wide response policies before attempting to interpret a response as an authentication failure.
- Remember that native asset loads cannot carry custom headers; use bearer mode for protected media.

## Component Summary

| Component | Responsibility |
| --- | --- |
| `EmbedAuthAdapter` | Defines host authentication, refresh, response, origin, asset, and credential-change capabilities. |
| `setEmbedAuthAdapter` | Registers or clears the host adapter. |
| `hasEmbedAuthAdapter` | Reports whether a host adapter is active. |
| `subscribeEmbedCredentialChange` | Subscribes to credential changes from the adapter currently registered. |
| `subscribeEmbedCredentialSource` | Tracks adapter registration changes as well as credential changes. |
| `isRetryableStatus` | Identifies transient server, timeout, and rate-limit responses. |
| `assetLoadMode` | Chooses native, bearer, or waiting asset loading behavior. |
| `resolveAssetUrl` | Applies the host's optional asset URL mapping. |
| `embedAuthedFetch` | Validates, authenticates, sends, observes, refreshes, and optionally retries a request. |
| `answeredAfterRefresh` | Identifies responses produced by the single post-refresh retry. |

## Source Location

The implementation is in `openframe-frontend-core/src/utils/embed-authed-fetch.ts`. The module depends on the neighboring application-origin, adapter-registry, and proxy-auth storage utilities in the same frontend-core library. Their internal contracts are intentionally composed here rather than duplicated in embedded surfaces.
