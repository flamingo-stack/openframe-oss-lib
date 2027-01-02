# Utils App Origins

The Utils App Origins module centralizes origin-aware URL decisions for the OpenFrame frontend. It determines which page and host-sanctioned origins belong to the application, which media URLs are safe for untrusted Markdown, and which URLs may receive authenticated requests.

The module is a utility within the `@flamingo-stack/openframe-frontend-core` package. Its implementation is in [`app-origins.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/app-origins.ts).

## Purpose And Scope

Utils App Origins provides a single, immutable-origin policy used by browser rendering, server rendering, hydration, embedded native shells, and media safety checks. Its responsibilities are to:

- Represent the page URL, host-approved origins, and optional public storage origin.
- Produce a stable origin snapshot suitable for `useSyncExternalStore`-style consumers.
- Resolve relative and absolute URLs against the application page.
- Recognize the application page origin even when a custom scheme makes `URL.origin` unusable.
- Reject non-HTTP(S) third-party URLs unless they are on the application page origin.
- Exclude application routes that fetch remote URLs from untrusted Markdown media decisions.
- Allow only the host's public storage object path as an additional storage location.
- Derive the effective third-party URL for blocked-media notices when proxy routes are nested.

It does not perform network requests, send bearer tokens, sanitize Markdown, or register an authentication adapter. Instead, it supplies the URL policy consumed by those layers.

## Architectural Position

The module sits between browser or server runtime state, the registered embed authentication adapter, and content-rendering policy. The adapter supplies `allowedOrigins`; Utils App Origins combines that list with the current page URL and optional storage origin.

```mermaid
flowchart LR
    Runtime["Browser Or Server Runtime"] --> Snapshot["App Origins Snapshot"]
    Registry["Embed Auth Adapter Registry"] --> Snapshot
    Snapshot --> Resolution["URL Resolution"]
    Snapshot --> Media["Untrusted Markdown Media Policy"]
    Resolution --> Auth["Authenticated Fetch Callers"]
    Resolution --> Notice["Blocked Media Notice URL"]
    Media --> Notice
```

The module is part of the frontend-core library rather than a host application. That placement is important because the component rendering untrusted Markdown may differ from the host that owns a URL-fetching route. Keeping route knowledge in one policy module prevents each host from making a different security decision.

## Core Data Model

### `AppOrigins`

`AppOrigins` is the immutable policy input used by the public functions:

| Property | Type | Meaning |
| --- | --- | --- |
| `pageUrl` | `string \| null` | The page root URL, such as `https://host/` or `capacitor://localhost/`. It is `null` during server rendering. |
| `allowedOrigins` | `readonly string[]` | Origins sanctioned by the registered host adapter. These are the destinations where authenticated host requests may be made. |
| `storageOrigin` | `string \| undefined` | The host's storage origin. Public files under the required storage path may be loaded, but this origin is deliberately not part of `allowedOrigins`. |

`storageOrigin` is separate from `allowedOrigins` because public storage media may be readable by anyone, while bearer credentials must never be sent there by this policy.

### Server Defaults

`SERVER_APP_ORIGINS` is the server and initial hydration answer:

- `pageUrl` is `null`.
- `allowedOrigins` is an empty frozen array.
- `storageOrigin` is absent.

For relative URL parsing only, the implementation uses `http://app.invalid/` as `SERVER_PAGE_URL`. This placeholder is not an allowed network destination; it gives relative URLs a deterministic base while ensuring that the server has no real page origin.

## Snapshot Lifecycle

`readAppOrigins` returns `SERVER_APP_ORIGINS` when there is no `window`. In a browser, it computes the page root from `window.location.href` using `new URL('/', ...)`. Only the scheme, host, and port are relevant to page-origin matching; query-string changes do not create new snapshots.

The current browser snapshot is replaced only when the page root changes or the registered adapter's ordered `allowedOrigins` list changes. When neither changes, the same object is returned. This referential stability prevents consumers from reprocessing content unnecessarily.

`subscribeAppOrigins` delegates to the registered adapter registry. Hosts must notify this subscription when an adapter is registered, replaced, or cleared, because each event can change the allowed-origin policy.

```mermaid
stateDiagram-v2
    [*] --> ServerSnapshot
    ServerSnapshot --> BrowserSnapshot: "window exists"
    BrowserSnapshot --> BrowserSnapshot: "page root and allowed origins unchanged"
    BrowserSnapshot --> UpdatedSnapshot: "page root or allowed origins changed"
    UpdatedSnapshot --> BrowserSnapshot: "next read"
    BrowserSnapshot --> ServerSnapshot: "server render or no window"
```

### Server And Hydration Behavior

The server's answer intentionally permits only relative URLs to resolve against the synthetic base. The first client snapshot has the same restrictive shape until the real page URL and registered adapter are available. Callers that render both server and client content should pass an explicit `AppOrigins` snapshot when they need a consistent decision during hydration.

## Origin Resolution

### Page-Origin Matching

`isPageOriginUrl` checks the target's protocol and `host` against the page URL. The comparison uses scheme and host rather than `URL.origin`, because browsers report `"null"` for some custom-scheme pages such as `capacitor://` and `tauri://`.

The comparison does not treat a same-host URL with a different scheme as same-origin. Ports are included in `URL.host`, so a different port is also rejected.

### `resolveAppOriginUrl`

`resolveAppOriginUrl` resolves a URL against the page root and returns a `URL` only when one of these conditions is true:

1. The resolved target is on the page's own scheme and host.
2. The target uses `http:` or `https:` and its exact `origin` appears in `allowedOrigins`.

Malformed URLs return `null`. Non-HTTP(S) targets outside the page origin also return `null`. This means a relative path can resolve to the application, an explicitly sanctioned HTTPS service can resolve successfully, and an arbitrary custom scheme or third-party URL cannot.

```mermaid
flowchart TD
    Input["Input URL"] --> Parse["Resolve Against Page Root"]
    Parse --> Valid{{"Parses Successfully?"}}
    Valid -->|"No"| Reject["Return null"]
    Valid -->|"Yes"| Page{{"Matches Page Scheme And Host?"}}
    Page -->|"Yes"| Accept["Return Target URL"]
    Page -->|"No"| Http{{"Uses HTTP Or HTTPS?"}}
    Http -->|"No"| Reject
    Http -->|"Yes"| Approved{{"Origin Is Allowed?"}}
    Approved -->|"Yes"| Accept
    Approved -->|"No"| Reject
```

## Media Safety Policy

### `isAppMediaUrl`

`isAppMediaUrl` allows untrusted Markdown to load a URL when either:

- The URL resolves to the application page or an allowed HTTP(S) origin and is not an application URL-fetcher route.
- The URL is a file in the host's public storage folder at `storageOrigin`.

A third-party URL is not accepted directly. A URL-fetcher route is also rejected even when the route itself is on an allowed application origin, because the route can make a server-side request to a destination supplied by the content author.

### URL-Fetcher Detection

The policy recognizes these path families at any segment boundary, case-insensitively:

- `api/image-proxy`
- `api/og-scraper`
- `api/blog/og-scraper`
- `api/og-placeholder`
- `api/video-poster`
- `_next/image`

Before matching, the pathname is percent-decoded and repeated forward or backward slashes are normalized to a single slash. A pathname that cannot be decoded is treated as a fetcher and therefore rejected. This fail-closed behavior avoids allowing a malformed path whose routing meaning is uncertain.

The module also identifies generated image paths matching `images/<name>.png` when the URL contains either a `src` or `domain` query parameter. Such images can cause a lookup outside the apparent page URL, so they receive the same protection as other URL fetchers.

### Public Storage Exception

The public-storage exception applies only when:

- `storageOrigin` is configured.
- The target's parsed origin exactly matches the configured storage origin.
- The pathname starts with `/storage/v1/object/public/`.

The URL is resolved before this check, so a `..` segment cannot escape the public storage folder after normalization. No other storage path is accepted, and public storage is never promoted into `allowedOrigins`.

```mermaid
flowchart TD
    MediaInput["Markdown Media URL"] --> Resolve["Resolve App Origin URL"]
    Resolve --> AppTarget{{"App Or Allowed Origin?"}}
    AppTarget -->|"Yes"| Fetcher{{"URL-Fetcher Path?"}}
    Fetcher -->|"Yes"| Block["Reject Media"]
    Fetcher -->|"No"| Allow["Allow Media"]
    AppTarget -->|"No"| Storage["Check Storage Origin And Public Path"]
    Storage --> Public{{"Public Storage File?"}}
    Public -->|"Yes"| Allow
    Public -->|"No"| Block
```

## Blocked-Media Diagnostics

`blockedMediaUrl` produces the HTTP(S) URL named in a blocked-media notice. It follows up to three nested application URL-fetcher hops. For each fetcher, it prefers the query parameters in this order:

1. `url` when present.
2. `src` when present.
3. `domain`, converted to `https://<domain>` when neither `url` nor `src` exists.

The implementation's selection expression gives `url` precedence over `src`, while `domain` is the fallback. If a hop cannot be resolved or has no inner destination, traversal stops. The final value is passed to `absoluteHttpUrl`, which resolves it against the page root and returns only an `http:` or `https:` URL.

The three-hop limit bounds work for deliberately nested proxy URLs and prevents unbounded query-chain traversal. Diagnostics do not authorize a request; they only identify the effective destination for user-facing messaging.

## Absolute URL Formatting

`absoluteHttpUrl` trims the input, resolves it against the configured page root or server placeholder, and returns the absolute URL only for HTTP(S). It returns `null` for malformed values and other schemes. This makes it suitable for notices that should name a network host without exposing or presenting unsupported schemes as web destinations.

## Typical Request Flow

The following sequence describes how a host and content renderer use the module. The registry and fetch implementation are outside this module; Utils App Origins consumes their state and returns policy decisions.

```mermaid
sequenceDiagram
    participant Host as "Embedded Host"
    participant Registry as "Adapter Registry"
    participant Origins as "Utils App Origins"
    participant Markdown as "Markdown Renderer"
    participant Fetch as "Authenticated Fetch"
    Host->>Registry: "Register adapter with allowed origins"
    Registry-->>Origins: "Notify subscribed listeners"
    Markdown->>Origins: "Read app origins snapshot"
    Markdown->>Origins: "Check media URL"
    Origins-->>Markdown: "Allow or reject media"
    Fetch->>Origins: "Resolve request URL"
    Origins-->>Fetch: "Return URL or null"
    Fetch->>Fetch: "Send bearer only after policy acceptance"
```

## Public API Reference

| Export | Role | Important Behavior |
| --- | --- | --- |
| `AppOrigins` | Policy data contract | Separates page, authenticated allowed origins, and public storage. |
| `SERVER_APP_ORIGINS` | Server-safe default | Has no page URL and no allowed origins. |
| `readAppOrigins` | Snapshot reader | Returns a stable browser snapshot or the server default. |
| `subscribeAppOrigins` | Change subscription | Relays registered-adapter changes. |
| `isPageOriginUrl` | Page-origin predicate | Compares protocol and host, including the custom-scheme case. |
| `resolveAppOriginUrl` | Safe resolver | Accepts the page origin or exact allowed HTTP(S) origins. |
| `isAppMediaUrl` | Media policy predicate | Rejects URL fetchers and permits only the public storage exception outside app origins. |
| `blockedMediaUrl` | Diagnostic resolver | Unwraps up to three fetcher hops and returns the effective HTTP(S) URL. |
| `absoluteHttpUrl` | Absolute formatter | Returns only an absolute HTTP(S) URL. |

## Security Invariants

Maintainers should preserve these invariants when changing the module:

- Never add `storageOrigin` to `allowedOrigins`; public readability does not imply permission to send a bearer token.
- Keep same-page matching based on protocol and host rather than `URL.origin`, so native-shell schemes continue to work.
- Keep non-page external targets restricted to HTTP(S) and exact allowed origins.
- Treat URL-fetcher routes as unsafe media sources even when the route is hosted by the application.
- Fail closed for malformed URL input and undecodable pathnames.
- Preserve segment-boundary matching so prefixed routes are protected without matching unrelated path fragments.
- Resolve storage URLs before checking the public prefix so traversal cannot escape the allowed folder.
- Keep the snapshot referentially stable when its meaningful inputs have not changed.
- Keep blocked-media unwrapping bounded and diagnostic-only.

## Testing And Maintenance Considerations

Tests should cover both server and browser execution, including mocked `window.location` objects that provide `href` without `origin`. They should also cover:

- Relative URLs with server and browser bases.
- `capacitor:` and `tauri:` page URLs.
- Scheme, host, and port mismatches.
- Exact allowed-origin matches and near misses.
- Adapter registration, replacement, and clearing.
- Percent-encoded, repeated-slash, and backslash URL-fetcher paths.
- Generated image paths with and without `src` or `domain` parameters.
- Public storage paths, traversal attempts, alternate storage paths, and different storage origins.
- Nested `url`, `src`, and `domain` fetcher parameters.
- More than three nested fetcher hops.
- Unsupported schemes, malformed URLs, and undecodable pathnames.

The most important integration property is consistency: the same `AppOrigins` snapshot should be passed to all decisions made during one render when a caller needs server, hydration, or content-processing results to agree.

## Runtime Integration

At runtime, Utils App Origins is consumed by frontend-core features that render or fetch content. Its main boundary is policy rather than transport:

1. The host registers authentication and allowed origins.
2. The utility observes that registration and creates a stable snapshot.
3. URL consumers resolve targets against that snapshot.
4. Media consumers apply the additional fetcher and public-storage rules.
5. Authenticated transport may proceed only for a URL accepted by the caller's origin policy.

This design keeps origin authorization, media safety, and diagnostic URL presentation aligned while leaving authentication transport and Markdown rendering to their respective modules.
