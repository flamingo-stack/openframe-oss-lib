# Utils App Origins

The Utils App Origins module defines the browser and server-side URL trust boundary for OpenFrame frontend content. It identifies the app's page origin, incorporates origins sanctioned by a registered host authentication adapter, and provides shared helpers for resolving URLs, classifying media, and producing safe URLs for user-facing notices.

The module is intentionally small but security-sensitive. It is used where untrusted markdown or embedded content might otherwise cause requests to arbitrary destinations, or where an authenticated request could accidentally send a bearer token to an untrusted origin.

## Module Scope

The module is located in `openframe-frontend-core/src/utils/app-origins.ts` and exposes:

- `AppOrigins`, the immutable-shaped snapshot contract for the current page and host-approved origins.
- `SERVER_APP_ORIGINS`, the server-rendering and initial hydration answer.
- `readAppOrigins()`, which reads or refreshes the current client-side snapshot.
- `subscribeAppOrigins`, which forwards adapter registration changes to subscribers.
- `isPageOriginUrl()`, which checks whether a URL belongs to the page's scheme and host.
- `resolveAppOriginUrl()`, which resolves a relative or absolute URL only when it belongs to the app or an approved HTTP(S) origin.
- `isAppMediaUrl()`, which applies the additional URL-fetcher restriction for untrusted media.
- `blockedMediaUrl()`, which reports the effective destination behind app-owned proxy routes.
- `absoluteHttpUrl()`, which converts a URL into an absolute HTTP(S) URL for notices.

## Architectural Role

Utils App Origins sits between URL-producing frontend features and the host authentication adapter registry. It does not perform network requests and does not itself send credentials. Instead, it supplies the policy decisions consumed by markdown rendering, embedded media handling, and authenticated fetch code.

```mermaid
flowchart LR
    Content["Untrusted Markdown or Embedded Content"] --> Policy["Utils App Origins"]
    Adapter["Registered Embed Auth Adapter"] --> Policy
    Browser["Browser Page Location"] --> Policy
    Policy --> Media["Media Allowance Decision"]
    Policy --> Fetch["Authenticated Fetch Origin Decision"]
    Policy --> Notice["Blocked URL Notice"]
    Server["Server Rendering"] --> Policy
```

The host adapter contributes `allowedOrigins`. The page itself is always considered separately, using its scheme and host rather than relying on `URL.origin`. This distinction supports native shells whose page URL may use `capacitor:` or `tauri:` and for which `URL.origin` can be `"null"`.

## Origin Model

### App Origins Snapshot

`AppOrigins` contains two values:

| Field | Meaning |
| --- | --- |
| `pageUrl` | The page root URL, such as `https://host/` or `capacitor://localhost/`; `null` during server rendering. |
| `allowedOrigins` | HTTP(S) origins explicitly sanctioned by the registered host adapter. |

The page URL is normalized to the root path with `new URL('/', window.location.href)`. This prevents query-string or route changes from producing a new origin snapshot and causing consumers such as markdown renderers to repeat expensive work.

The page's own origin is not stored in `allowedOrigins`. It is checked with scheme-and-host comparison by `isOnPage()`. Approved external origins are checked by exact `target.origin` membership.

```mermaid
flowchart TD
    Input["Candidate URL"] --> Resolve["Resolve Against Page Root"]
    Resolve --> PageCheck{{"Same Scheme and Host?"}}
    PageCheck -->|"Yes"| PageAllowed["App Page Origin"]
    PageCheck -->|"No"| SchemeCheck{{"HTTP or HTTPS?"}}
    SchemeCheck -->|"No"| Reject["Reject"]
    SchemeCheck -->|"Yes"| AdapterCheck{{"Exact Match in allowedOrigins?"}}
    AdapterCheck -->|"Yes"| Approved["Approved Host Origin"]
    AdapterCheck -->|"No"| Reject
```

### Server-Side Defaults

On the server, there is no browser page. `readAppOrigins()` therefore returns `SERVER_APP_ORIGINS`, whose `pageUrl` is `null` and whose approved-origin list is empty. Relative URL resolution still works predictably because the module uses the internal sentinel base `http://app.invalid/`; only relative URLs resolve to that synthetic page origin, and external origins are not approved by default.

This default is also the first answer used by a hydrating client. Consumers can therefore render with a deterministic server answer before the browser has supplied its actual location and adapter state.

## Snapshot Lifecycle

`readAppOrigins()` has separate server and browser paths:

1. On the server, return `SERVER_APP_ORIGINS` without accessing `window`.
2. In a browser, derive the page root from `window.location.href`.
3. If the location is malformed, fall back to `SERVER_APP_ORIGINS`.
4. Read `allowedOrigins` from the registered embed authentication adapter.
5. Reuse the existing snapshot when the page root and ordered origin list have not changed.
6. Create a new snapshot only when either value changes.

The snapshot is stable by identity until a meaningful change occurs. That makes it suitable for external-store consumers such as `useSyncExternalStore`, while avoiding updates for changes that do not affect origin policy.

```mermaid
sequenceDiagram
    participant Consumer as "URL Policy Consumer"
    participant Origins as "Utils App Origins"
    participant Registry as "Adapter Registry"
    participant Browser as "Browser Location"
    Consumer->>Origins: readAppOrigins()
    alt server rendering
        Origins-->>Consumer: SERVER_APP_ORIGINS
    else browser rendering
        Origins->>Browser: Read location.href
        Origins->>Registry: Read registered allowedOrigins
        Registry-->>Origins: Approved origin list
        Origins-->>Consumer: Stable AppOrigins snapshot
    end
    Registry-->>Origins: Adapter registration change
    Origins-->>Consumer: subscription notification
```

`subscribeAppOrigins` is an alias of `subscribeRegisteredAdapter`. Registering, replacing, or clearing an adapter can change the approved-origin list, so subscribers must re-read the snapshot after notification rather than retaining an old policy indefinitely.

## URL Resolution And Validation

### `isPageOriginUrl()`

`isPageOriginUrl(target, origins)` answers whether a parsed `URL` belongs to the page's own scheme and host. It deliberately compares:

- `target.protocol`
- `target.host`

This is more reliable than comparing `URL.origin` for custom native schemes. The optional `origins` argument allows callers to evaluate against a previously captured snapshot, which is important when a render must remain consistent while hydration is in progress.

### `resolveAppOriginUrl()`

`resolveAppOriginUrl(url, origins)` performs the common resolution and trust check:

1. Parse the configured page root, using `SERVER_PAGE_URL` when `pageUrl` is `null`.
2. Resolve `url` against that page root, supporting relative URLs.
3. Accept URLs on the page's scheme and host.
4. For other destinations, accept only `http:` or `https:` URLs.
5. Accept an external HTTP(S) URL only when its exact serialized origin appears in `allowedOrigins`.
6. Return `null` for malformed URLs, unsupported schemes, or unapproved origins.

The function returns a parsed `URL` rather than a boolean so callers can inspect the normalized pathname, origin, and query parameters without repeating parsing.

## Media Safety Policy

`isAppMediaUrl()` applies two conditions:

1. The URL must pass `resolveAppOriginUrl()`.
2. The resolved pathname must not identify an app-owned URL fetcher.

The second condition addresses a subtle distinction: a request can appear to target the app while the app route fetches a URL supplied through a query parameter. Such a route can still cause a third-party request, so it is not safe for untrusted markdown media merely because its outer URL is same-origin.

The fetcher path matcher recognizes these route families at any path-segment boundary:

- `api/image-proxy`
- `api/og-scraper` and `api/blog/og-scraper`
- `api/og-placeholder`
- `api/video-poster`
- `_next/image`

Before matching, the pathname is percent-decoded and repeated forward or backslashes are treated as one slash. A decoding failure is treated conservatively as a fetcher path and therefore fails the media check.

```mermaid
flowchart TD
    Media["Media URL"] --> ResolveMedia["resolveAppOriginUrl"]
    ResolveMedia -->|"No URL"| Deny["Deny Media"]
    ResolveMedia -->|"Resolved URL"| Path["Normalize and Decode Path"]
    Path --> Fetcher{{"URL Fetcher Path?"}}
    Fetcher -->|"Yes"| Deny
    Fetcher -->|"No"| Allow["Allow App Media"]
```

This policy prevents untrusted markdown from turning a proxy, scraper, image optimizer, or poster endpoint into an indirect server-side or browser-side request to an arbitrary destination.

## Blocked URL Reporting

`blockedMediaUrl()` creates the URL shown in a blocked-media notice. It starts with the supplied value and follows up to three layers of app-owned URL fetchers. At each layer it reads an inner destination from the `url` or `src` query parameter.

After unwrapping, it calls `absoluteHttpUrl()` so the notice names an absolute HTTP(S) destination when possible. If the input is malformed, uses an unsupported scheme, or cannot be resolved to HTTP(S), the result is `null`.

The three-hop limit prevents unbounded nested proxy traversal while covering the expected chain of a frontend route, a hub route, and the ultimate media URL.

```mermaid
flowchart LR
    Outer["Outer Media URL"] --> Inspect["Resolve and Inspect Path"]
    Inspect --> Wrapped{{"App Fetcher with url or src?"}}
    Wrapped -->|"Yes, up to three hops"| Inner["Inner Destination"]
    Inner --> Inspect
    Wrapped -->|"No"| Absolute["absoluteHttpUrl"]
    Absolute --> Notice["Effective URL for Notice"]
```

## Function Reference

| Function or constant | Responsibility | Important behavior |
| --- | --- | --- |
| `SERVER_APP_ORIGINS` | Server and initial hydration policy | No page URL and no approved external origins; frozen at the top level and for the origin list. |
| `readAppOrigins()` | Read current policy | Server-safe, location-rooted, adapter-aware, and identity-stable until policy changes. |
| `subscribeAppOrigins` | Observe adapter changes | Notifies consumers when adapter registration can alter approved origins. |
| `isPageOriginUrl()` | Test page ownership | Compares protocol and host, including custom native schemes. |
| `resolveAppOriginUrl()` | Resolve and authorize a URL | Allows page URLs, exact approved HTTP(S) origins, and no other schemes. |
| `isAppMediaUrl()` | Authorize untrusted media | Rejects malformed, unapproved, unsupported, and URL-fetcher paths. |
| `blockedMediaUrl()` | Unwrap blocked media destinations | Follows `url` or `src` through at most three recognized fetcher layers. |
| `absoluteHttpUrl()` | Normalize notice URLs | Returns an absolute HTTP(S) URL or `null`. |

## Integration Guidance

### Choosing A Snapshot

Use the default `origins` argument when making a one-off decision against the current policy. Pass an explicit `AppOrigins` snapshot when multiple decisions must remain consistent during one render or hydration pass.

### Handling Re-Registration

Consumers that cache policy-dependent output should subscribe through `subscribeAppOrigins` and re-read `readAppOrigins()` after notification. Do not assume that the approved-origin list is static for the lifetime of the page; a native shell or embed host may register, replace, or clear its adapter.

### Distinguishing Media From Authenticated Fetches

`isAppMediaUrl()` is specifically for untrusted media loading. It is stricter than a basic same-origin test because app-owned proxy routes can fetch remote targets. Authenticated fetch code should use the same origin policy and must not send bearer credentials to a URL that is not on the page or in the adapter's approved-origin list.

### Preserving Server And Client Agreement

Server-rendered content should evaluate against the server snapshot. During hydration, callers that need stable output should retain that snapshot until the client policy is intentionally adopted. This avoids producing different decisions solely because the browser has a more complete location and adapter context.

## Security Invariants

- Server execution never reads `window`.
- Relative URLs resolve against the app page; they are not automatically external requests.
- The page origin is checked by scheme and host, not by `URL.origin`.
- External origins require exact membership in `allowedOrigins`.
- Non-HTTP(S) external URLs are rejected.
- Malformed URL input fails closed.
- URL-fetcher paths are excluded from untrusted media approval.
- Encoded, repeated-slash, and backslash path variants are normalized before fetcher matching.
- Nested fetcher destinations are bounded when producing blocked-media notices.
- The module makes policy decisions only; it does not perform a fetch or expose credentials.

## Maintenance Considerations

When adding a server route that fetches a URL supplied through a query string, add its path pattern to `URL_FETCHER_PATH_RE`. The route must be recognized at segment boundaries and should be evaluated after decoding and slash normalization, as existing routes are.

When changing adapter registration behavior, preserve the subscription contract: adapter changes must cause `subscribeAppOrigins` listeners to re-read the snapshot. When changing URL policy, test both server and browser execution, including custom schemes, malformed locations, exact origin matching, nested fetchers, and encoded paths.

## Source Location

The implementation is in [`openframe-frontend-core/src/utils/app-origins.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/app-origins.ts) in the [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib).
