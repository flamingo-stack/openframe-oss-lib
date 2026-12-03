# Utils Social Embed Cache

The Utils Social Embed Cache module provides the shared client-side fetch layer for Reddit and Twitter embeds in the OpenFrame frontend. It combines a per-page memory cache with in-flight request deduplication and a server proxy request. The proxy remains responsible for durable caching and authenticated upstream access; this module does not fetch social platforms directly or maintain a persistent client cache.

The implementation is located in [`openframe-frontend-core/src/utils/social-embed-cache.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/social-embed-cache.ts) and is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose And Scope

Utils Social Embed Cache standardizes how social embed clients retrieve content:

1. Check the shared in-memory cache for the current page load.
2. If no valid payload is present, request the caller-provided proxy endpoint.
3. Deduplicate concurrent requests for the same source URL.
4. Validate payloads through the caller's type guard.
5. Deliver data, loading-state, and user-facing error updates through callbacks.

The module deliberately does not implement platform-specific payload schemas. Reddit and Twitter clients provide their own validators and choose the proxy route through `apiEndpoint`.

## Architecture Overview

```mermaid
flowchart LR
    EmbedClient["Reddit or Twitter Embed Client"] --> Cache["SocialEmbedCache Singleton"]
    Cache --> Memory["Per-Page Memory Cache"]
    Cache --> Inflight["In-Flight Request Map"]
    Cache --> Proxy["Caller-Provided Proxy Endpoint"]
    Proxy --> Durable["Server Durable Cache"]
    Proxy --> Upstream["Authenticated Social Platform Fetch"]
    Cache --> Validator["Caller Data Validator"]
    Validator --> EmbedClient
```

The singleton exposes one shared cache service to all component instances. The underlying maps are module-scoped, so separate instances cannot accidentally create separate caches within the same JavaScript page context.

## Core Components

### Fetch Options

`FetchOptions<TData>` describes one embed request. Its generic parameter represents the concrete payload shape expected by the calling embed client.

| Field | Type | Description |
| --- | --- | --- |
| `platform` | `'reddit' \| 'twitter'` | Identifies the platform for logging and user-facing error text. |
| `url` | `string` | Source social URL and cache/deduplication key. |
| `apiEndpoint` | `string` | Proxy route used to retrieve the content. The route is supplied per call so an embedder can use its own reverse proxy. |
| `dataValidator` | `(data: unknown) => data is TData` | Runtime type guard for proxy and memory-cache payloads. |
| `onDataUpdate` | `(data: TData) => void` | Receives a validated payload. |
| `onError` | `(error: string) => void` | Receives a user-facing error message. |
| `onLoading` | `(loading: boolean) => void` | Receives the terminal loading state after a cache hit or request attempt. |

The validator is required because the cache stores `unknown` values and can be shared by callers with different concrete payload types.

### Social Embed Cache

`SocialEmbedCache` is a singleton service with the following public operations:

| Operation | Behavior |
| --- | --- |
| `getInstance()` | Lazily creates and returns the process-wide `SocialEmbedCache` instance. |
| `getFromMemory(url)` | Returns the raw cached value for `url`, or `null` when no value exists. |
| `setInMemory(url, data)` | Stores any value under `url` without validating or transforming it. |
| `fetchWithHierarchy(options)` | Executes the memory-to-proxy retrieval flow and reports results through callbacks. |

The exported `socialCache` constant is the eagerly obtained singleton instance and is the normal entry point for consumers.

## Request Flow

```mermaid
flowchart TD
    Start["fetchWithHierarchy called"] --> MemoryLookup["Read memory cache by URL"]
    MemoryLookup --> ValidMemory{{"Cached payload validates?"}}
    ValidMemory -->|"Yes"| CachedData["onDataUpdate cached data"]
    CachedData --> LoadingDone["onLoading false"]
    ValidMemory -->|"No"| ProxyRequest["GET proxy endpoint with encoded URL"]
    ProxyRequest --> ResponseCheck{{"Response status"}}
    ResponseCheck -->|"2xx"| BodyParse["Parse JSON and validate payload"]
    BodyParse --> PayloadValid{{"Payload validates?"}}
    PayloadValid -->|"Yes"| StoreData["Store and publish data"]
    StoreData --> LoadingDone
    PayloadValid -->|"No"| Failure["Report load failure"]
    ResponseCheck -->|"404"| Unavailable["Report content unavailable"]
    ResponseCheck -->|"Other error"| Failure
    ProxyRequest -->|"Network or timeout error"| Failure
    Unavailable --> LoadingDone
    Failure --> LoadingDone
```

A successful memory hit avoids the network entirely. A successful proxy response is stored under the source URL before it is published to the caller. A structured `404` is treated differently from other failures because it means the proxy responded that the content itself is unavailable.

## Cache And Deduplication Model

### Memory Cache

The module-level `dataCache` map provides a per-page-load cache:

- The key is the exact `url` string supplied by the caller.
- Values are stored as `unknown` and are not normalized.
- A read returns `null` for a missing entry.
- The caller's `dataValidator` decides whether a cached value is usable.
- There is no expiration, eviction, persistence, or invalidation API.

Because the cache is payload-agnostic, callers should use stable URL representations. Two semantically equivalent URLs with different string forms are treated as different entries.

### In-Flight Requests

The module-level `inflightRequests` map prevents duplicate proxy requests while a request is pending:

- The source URL is the deduplication key.
- The first caller creates the request and stores its tracked promise.
- Later callers reuse that promise rather than issuing another `fetch`.
- Each caller re-runs its own `dataValidator` against the shared result.
- The map entry is removed in `finally`, whether the request resolves or rejects.
- All sharers observe the same rejection when the request fails.

The `apiEndpoint` is not part of the deduplication key. Concurrent callers for the same URL therefore share the first request's route. Consumers should consistently use the same proxy route for a given URL during a page load.

```mermaid
sequenceDiagram
    participant First as First Embed
    participant Second as Second Embed
    participant Cache as SocialEmbedCache
    participant Proxy as Proxy Endpoint

    First->>Cache: fetchWithHierarchy(url)
    Cache->>Proxy: GET encoded URL
    Second->>Cache: fetchWithHierarchy(same URL)
    Cache-->>Second: Share tracked promise
    Proxy-->>Cache: Valid JSON payload
    Cache-->>First: Validated data
    Cache-->>Second: Revalidated data
    Cache->>Cache: Remove in-flight entry
```

## Proxy Contract

For a request with source URL `url` and endpoint `apiEndpoint`, the module performs a `GET` request equivalent to:

```text
apiEndpoint?url=encoded-source-url
```

The URL is encoded with `encodeURIComponent`, and the request uses `AbortSignal.timeout(15_000)`, imposing a 15-second client-side timeout.

The response contract is:

| Response | Module behavior |
| --- | --- |
| Successful response | Parse JSON, validate it, and return the payload. |
| Successful response with invalid shape | Throw an invalid-data error. |
| `404` | Return `null`, meaning the content is unavailable. |
| Any other non-success status | Throw an error containing the status code. |
| Network failure or timeout | Propagate the rejection to `fetchWithHierarchy`. |

The proxy is the authority for durable caching and authenticated upstream access. The client module should not be extended with direct Reddit or Twitter fetches, client-to-server cache pushes, background refreshes, or cache-only preflight requests.

## Error And Loading Semantics

`fetchWithHierarchy` uses the following callback behavior:

- Valid memory hit: calls `onDataUpdate`, then `onLoading(false)`, and returns.
- Valid proxy payload: stores it, calls `onDataUpdate`, then `onLoading(false)`.
- Proxy `404`: calls `onError` with either `This Reddit post could not be loaded.` or `This tweet could not be loaded.`, then calls `onLoading(false)`.
- Other proxy, validation, network, or timeout failure: logs the failure, calls `onError` with `Unable to load reddit content` or `Unable to load twitter content`, then calls `onLoading(false)`.

The method does not call `onLoading(true)`. Consumers should set the initial loading state before invoking it and use the callback to mark the operation complete. The method also does not throw errors to its caller after entering its `try` block; failures are converted into callbacks. The lower-level `fetchFromProxy` method does throw, but it is private.

## Type Validation Boundary

The cache intentionally has no knowledge of Reddit or Twitter response structures. `dataValidator` is the boundary between untrusted `unknown` data and typed application state:

1. A memory value is accepted only when the current caller's validator returns `true`.
2. A successful proxy JSON body is accepted only when the validator returns `true`.
3. A shared in-flight result is validated again for every caller.
4. An invalid proxy body causes the originating request to fail.
5. A later caller receiving an already-shared result maps a validator mismatch to `null`.

This design prevents a type assertion in the cache from making malformed or unrelated payloads appear valid.

## Typical Usage Pattern

The following example shows the intended integration pattern without assuming a particular platform payload shape:

```typescript
const loadEmbed = async () => {
  setLoading(true);

  await socialCache.fetchWithHierarchy<EmbedPayload>({
    platform: 'reddit',
    url: sourceUrl,
    apiEndpoint: '/content/api/blog/reddit-proxy',
    dataValidator: isEmbedPayload,
    onDataUpdate: setEmbedData,
    onError: setEmbedError,
    onLoading: setLoading,
  });
};
```

A consumer should provide a stable source URL, a route that accepts the documented query parameter, and a validator matching the proxy's response shape.

## Integration Guidance

### Choosing A Cache Key

Use the canonical source URL used by the embed client. Do not use a display title, component identifier, or a URL with transient query parameters unless those parameters identify distinct content.

### Choosing A Proxy Endpoint

Pass the route that owns the relevant server-side proxy behavior. Since the endpoint is supplied per call, the utility can be reused by applications with different reverse-proxy layouts. Avoid changing the endpoint between concurrent consumers of the same URL.

### Managing Component Lifetimes

The utility does not cancel an individual subscriber's interest in a shared request. A component that unmounts should ensure its callback handling is safe for its framework lifecycle. The underlying request remains shared until it completes, times out, or fails.

### Handling Errors In The UI

Treat the structured unavailable-content message as a content-state outcome. Treat the generic load-failure message as an infrastructure, network, timeout, or payload-validation outcome. Consumers may present these differently while keeping the utility's platform-specific wording.

## Security And Reliability Considerations

- The source URL is placed in a query parameter only after URL encoding.
- Authentication to Reddit or Twitter belongs to the server proxy, not the browser utility.
- The utility trusts only payloads accepted by the caller's runtime validator.
- The 15-second timeout limits how long a pending request occupies the in-flight map.
- There is no persistent browser storage, reducing the risk of retaining social payloads across sessions.
- Cache entries live for the page lifetime and can retain payloads until the page is discarded.
- Logging includes the platform and source URL when a proxy request fails; callers should consider whether URLs can contain sensitive query data.

## Extension Constraints

Changes to this module should preserve the simplified retrieval contract:

- Keep the flow as memory cache followed by proxy request.
- Keep the server proxy as the authority for durable caching and authenticated upstream access.
- Preserve per-caller runtime validation.
- Preserve request sharing for concurrent calls with the same URL.
- Ensure in-flight entries are removed on both success and failure.
- Avoid reintroducing direct browser social-platform fetches or client-side cache synchronization.

## Testing Considerations

A focused test suite should cover:

1. A valid memory hit invokes `onDataUpdate` without calling `fetch`.
2. An invalid memory value falls through to the proxy.
3. A successful proxy response is validated, cached, and published.
4. An invalid successful response reports a generic load failure.
5. A `404` reports the platform-specific unavailable-content message.
6. Other HTTP statuses report a generic load failure.
7. Network failures and timeout rejections report a generic load failure.
8. Concurrent calls for one URL issue one `fetch` request.
9. Every concurrent caller receives data accepted by its own validator.
10. The in-flight entry is removed after both fulfillment and rejection.
11. The request uses the caller's endpoint and an encoded `url` query parameter.
12. Loading completion is reported with `onLoading(false)` in every terminal path.

## Summary

Utils Social Embed Cache is a deliberately small coordination layer rather than a social-platform client. It provides page-local reuse, concurrent request deduplication, runtime payload validation, and consistent callback-based state reporting. Durable caching, authentication, and upstream platform interaction remain behind the caller-selected server proxy.