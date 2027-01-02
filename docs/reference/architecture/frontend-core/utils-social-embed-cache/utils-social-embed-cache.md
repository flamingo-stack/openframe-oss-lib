# Utils Social Embed Cache

The Utils Social Embed Cache module provides the shared client-side fetch layer for Reddit and Twitter embeds. It deliberately keeps only a per-page-load memory cache and delegates durable caching and authenticated upstream access to a caller-selected server proxy.

The module exposes a typed fetch contract, a singleton cache service, and a ready-to-use `socialCache` instance. Its effective request path is:

```text
Memory cache → Server proxy GET → Server cache or authenticated upstream
```

## Purpose and Scope

Utils Social Embed Cache standardizes embed loading across component instances while avoiding duplicate network requests during a page load. It is intentionally payload-agnostic: the module stores `unknown` values and relies on each embed client to validate its own Reddit or Twitter response shape.

The module is responsible for:

- Looking up validated payloads in a process-local, per-page-load memory cache.
- Deduplicating concurrent proxy requests for the same URL.
- Building a proxy request with the embed URL encoded as a query parameter.
- Applying a caller-provided type guard to proxy responses.
- Translating successful, unavailable, and failed requests into callback events.
- Sharing the cache implementation through a singleton.

The module is not responsible for:

- Persisting data beyond the current page load.
- Authenticating with Reddit, Twitter, or another upstream provider.
- Defining the response schema for either platform.
- Performing direct browser requests to social platforms.
- Refreshing stale entries or pushing cache data back to the server.

## Architecture Overview

The implementation has two module-level maps and one service facade. The maps are outside the class so all `SocialEmbedCache` instances and all component consumers in the page share the same state.

```mermaid
flowchart LR
    EmbedClient["Reddit or Twitter embed client"] -->|"FetchOptions"| SocialCache["socialCache singleton"]
    SocialCache -->|"validated lookup"| MemoryCache["dataCache: URL to unknown"]
    SocialCache -->|"shared concurrent GET"| Inflight["inflightRequests: URL to Promise"]
    SocialCache -->|"GET apiEndpoint?url=encoded URL"| Proxy["Caller-selected server proxy"]
    Proxy --> ServerCache["Durable server cache"]
    Proxy --> Upstream["Authenticated social upstream"]
    ServerCache --> Proxy
    Upstream --> Proxy
    Proxy --> SocialCache
    SocialCache -->|"onDataUpdate, onLoading, onError"| EmbedClient
```

### Runtime Boundaries

The browser-side cache is an optimization and deduplication layer. The server proxy is the authority for durable caching and authenticated upstream access. This separation is particularly important for providers that reject unauthenticated browser requests.

`apiEndpoint` is supplied on every call rather than hard-coded. An embedding application can therefore route the request through its own reverse proxy, such as a blog-specific Reddit proxy, without changing this module.

## Core Components

### `FetchOptions<TData>`

`FetchOptions<TData>` defines the complete input contract for `fetchWithHierarchy`:

| Field | Type | Role |
| --- | --- | --- |
| `platform` | `'reddit' \| 'twitter'` | Selects platform-specific logging and unavailable-content wording. |
| `url` | `string` | Original social post or tweet URL and the cache/deduplication key. |
| `apiEndpoint` | `string` | Server proxy route used for the GET request. |
| `dataValidator` | `(data: unknown) => data is TData` | Validates and narrows an unknown payload into the caller's expected type. |
| `onDataUpdate` | `(data: TData) => void` | Receives a validated payload. |
| `onError` | `(error: string) => void` | Receives a user-facing error message for unavailable or failed content. |
| `onLoading` | `(loading: boolean) => void` | Receives `false` when the operation completes or exits early. |

The generic parameter allows Reddit and Twitter clients to use different concrete response types while sharing the same cache and request implementation.

### `SocialEmbedCache`

`SocialEmbedCache` is the service facade. Its public methods are:

- `getInstance()`: Returns the one lazily constructed service instance.
- `getFromMemory(url)`: Reads a raw cached value and returns `null` when no entry exists.
- `setInMemory(url, data)`: Stores any payload under its URL key.
- `fetchWithHierarchy(options)`: Performs the memory lookup, proxy fetch, validation, callbacks, and error translation.

The private `fetchFromProxy` method owns request construction, response classification, validation, and in-flight request sharing.

### `socialCache`

`socialCache` is the exported result of `SocialEmbedCache.getInstance()`. Consumers normally use this value instead of constructing the class directly.

## Request and Data Flow

A request begins with a URL and a caller-defined validator. The validator is used both for memory hits and for network results, which prevents an entry of an unexpected shape from being delivered to a client.

```mermaid
sequenceDiagram
    participant Embed as Embed client
    participant Cache as SocialEmbedCache
    participant Memory as Memory cache
    participant Proxy as Server proxy
    participant Provider as Social provider

    Embed->>Cache: fetchWithHierarchy(options)
    Cache->>Memory: get URL
    alt Cached value passes validator
        Memory-->>Cache: Valid payload
        Cache-->>Embed: onDataUpdate(payload)
        Cache-->>Embed: onLoading(false)
    else Cache miss or invalid cached value
        Cache->>Proxy: GET apiEndpoint?url=encoded URL
        Proxy->>Provider: Authenticated upstream fetch when needed
        Provider-->>Proxy: Embed payload
        Proxy-->>Cache: 2xx JSON, 404, or failure
        alt 2xx and payload passes validator
            Cache->>Memory: Store payload by URL
            Cache-->>Embed: onDataUpdate(payload)
            Cache-->>Embed: onLoading(false)
        else Structured 404
            Cache-->>Embed: onError(unavailable message)
            Cache-->>Embed: onLoading(false)
        else Other failure or invalid shape
            Cache-->>Embed: onError(generic load message)
            Cache-->>Embed: onLoading(false)
        end
    end
```

## Memory Cache Behavior

`dataCache` is a module-level `Map<string, unknown>`. Its characteristics are:

- **Scope:** The current JavaScript page load. There is no persistence mechanism.
- **Key:** The original `url` string.
- **Value:** An opaque `unknown` payload.
- **Validation:** Performed by the caller's `dataValidator` before a hit is accepted.
- **Sharing:** Shared across all embed component instances that import this module.
- **Eviction:** No explicit expiration, size limit, or invalidation API is implemented.

A cached value is not returned merely because it exists. `fetchWithHierarchy` first passes it through `dataValidator`. If validation fails, the method treats the entry as unusable and proceeds to the proxy.

Because the key is only the social URL, callers should use a stable canonical URL when they want reliable cache and deduplication behavior. The cache does not distinguish platform, proxy endpoint, or response-version metadata.

## In-Flight Request Deduplication

`inflightRequests` is another module-level map, keyed by URL. It prevents a set of embeds mounted at the same time from issuing repeated GET requests before the first request has populated `dataCache`.

The process is:

1. `fetchFromProxy` checks for an existing promise under the URL.
2. If one exists, the caller waits for that promise and runs its own validator against the shared result.
3. If none exists, the method creates one request and stores a tracked promise.
4. A `finally` handler deletes the URL entry whether the request resolves or rejects.
5. Each caller receives either a validated payload, `null` for a 404, or the propagated failure.

The shared promise is intentionally typed as an opaque payload at the map boundary. This preserves the payload-agnostic design and avoids asserting that a Reddit-shaped result is also a Twitter-shaped result.

```mermaid
stateDiagram-v2
    [*] --> NotTracked
    NotTracked --> InFlight: First request for URL
    InFlight --> NotTracked: Resolve or reject, finally deletes entry
    InFlight --> InFlight: Concurrent caller shares promise
    NotTracked --> MemoryHit: Existing value passes caller validator
    MemoryHit --> [*]: Update data and stop loading
    NotTracked --> InFlight: Cache miss or invalid cached value
```

## Response and Error Semantics

The proxy response is classified as follows:

| Condition | `fetchFromProxy` result | `fetchWithHierarchy` behavior |
| --- | --- | --- |
 | HTTP success and payload passes `dataValidator` | `TData` | Cache the payload, call `onDataUpdate`, then `onLoading(false)`. |
 | HTTP `404` | `null` | Call `onError` with a platform-specific unavailable-content message, then stop loading. |
 | HTTP success but payload fails validation | Throws an invalid-shape error | Log the proxy failure and call `onError` with a generic platform message. |
 | Any non-404 HTTP failure | Throws with the status | Log the proxy failure and call `onError` with a generic platform message. |
 | Network, timeout, JSON, or other request failure | Throws | Log the proxy failure and call `onError` with a generic platform message. |

The request uses `AbortSignal.timeout(15_000)`, so a request that exceeds 15 seconds follows the ordinary failure path. A successful response is decoded with `response.json()` before validation.

The two user-facing error forms are:

- Structured 404: `This Reddit post could not be loaded.` or `This tweet could not be loaded.`
- Other failures: `Unable to load reddit content` or `Unable to load twitter content`

The service always calls `onLoading(false)` after a proxy attempt, including when validation fails or the request throws. A valid memory hit also calls `onLoading(false)` immediately and does not contact the proxy.

## Proxy Request Contract

For a source URL `url` and endpoint `apiEndpoint`, the request is:

```text
GET {apiEndpoint}?url={encodeURIComponent(url)}
```

The module expects the proxy to return:

- A successful JSON payload matching the caller's `dataValidator`.
- HTTP `404` when the social content is unavailable in the proxy's structured sense.
- Another failure status for operational errors, which the client reports as a generic load failure.

Authentication headers, upstream credentials, database access, durable cache policy, and provider-specific parsing belong to the server proxy. They are deliberately outside this browser module.

## Integration Pattern

A platform-specific embed client supplies its response type and guard, then delegates loading to the shared instance. The following is illustrative TypeScript showing the contract without assuming a particular provider payload shape:

```typescript
interface EmbedPayload {
  title: string;
  html: string;
}

const isEmbedPayload = (value: unknown): value is EmbedPayload => {
  if (!value || typeof value !== 'object') return false;
  const candidate = value as Record<string, unknown>;
  return typeof candidate.title === 'string' && typeof candidate.html === 'string';
};

await socialCache.fetchWithHierarchy<EmbedPayload>({
  platform: 'reddit',
  url: postUrl,
  apiEndpoint: '/content/api/blog/reddit-proxy',
  dataValidator: isEmbedPayload,
  onDataUpdate: payload => renderEmbed(payload),
  onError: message => showEmbedError(message),
  onLoading: loading => setEmbedLoading(loading),
});
```

The validator should be strict enough to protect the consuming component, because the cache service intentionally does not know the payload's schema. Consumers should also ensure that `apiEndpoint` points to a route that actually implements the proxy contract.

## Operational Considerations

### URL Canonicalization

The URL is used as both the memory key and the in-flight deduplication key. Small textual differences, such as tracking parameters or equivalent URL forms, create separate entries and requests. Canonicalization should therefore happen before calling the service if the application treats those URLs as the same resource.

### Multiple Endpoints for One URL

The in-flight map is keyed only by `url`, not by `apiEndpoint`. If concurrent callers use different endpoints for the same URL, the first request wins for that in-flight period and later callers share its result. Applications should use one consistent endpoint per URL during a page load.

### Multiple Validators for One URL

Concurrent callers each re-run their own validator on the shared result. A caller whose validator rejects the shared payload receives `null` from `fetchFromProxy`, which then becomes the standard unavailable-content error in `fetchWithHierarchy`; the rejected caller does not overwrite the shared memory entry.

### Cache Lifetime and Memory Use

There is no invalidation or limit in this module. Long-lived single-page sessions that load many unique embed URLs can retain those payloads until the page is unloaded. If bounded retention or explicit refresh is required, it must be introduced as a deliberate change to the cache contract rather than assumed to exist.

### Failure Visibility

Operational failures are logged with the platform and URL, while callers receive short user-facing messages. The logged URL may contain identifying or tracking information, so applications should consider their normal client logging and privacy policies when selecting URLs and log collection settings.

## Design Constraints and Non-Goals

The implementation intentionally does not reintroduce the former multi-stage client hierarchy. In particular, it does not perform cache-only preflight calls, direct browser fetches, client-to-server POST cache pushes, or background refreshes. Keeping the client path to memory lookup followed by one proxy GET makes the server proxy the single authority for upstream access and durable cache behavior.

## Source Reference

The implementation is in [`social-embed-cache.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/social-embed-cache.ts) in the OpenFrame frontend core package.
