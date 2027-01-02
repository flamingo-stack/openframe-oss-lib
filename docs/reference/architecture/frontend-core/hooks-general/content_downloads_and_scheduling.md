# Content Downloads And Scheduling

The Content Downloads And Scheduling module is a group of client-side React hooks in `openframe-frontend-core`. It supports authenticated and embedded content flows that need to retrieve server-owned content, discover a visitor's desktop installer, resolve media mirrors, generate cover-image URLs, and schedule or book meetings.

The module is located beneath the authenticated-media area of the frontend hooks tree. Its hooks deliberately keep presentation components thin: each hook owns transport, caching, loading behavior, cancellation, freshness, or mutation coordination, while callers render the resulting state.

## Module Scope

The module contains seven public component contracts:

| Component | Responsibility |
| --- | --- |
| `ClaudeMirrorState` | Describes whether a Claude artifact has a usable self-hosted mirror. |
| `UseCoverImageUrlArgs` | Defines the inputs for a generated cover-image URL. |
| `DownloadsState` | Represents the shared server response state for desktop and related downloads. |
| `UseDownloadsOptions` | Configures the downloads endpoint, SSR seed, and request enablement. |
| `VisitorDesktopDownload` | Describes the installer selected for the visitor's operating system. |
| `BookingResult` | Represents a successful or typed-failure meeting-booking result. |
| `UseSelfFetchResult` | Represents URL-keyed content, retry, loading, and not-found state. |

The implementation is in the following verified source files:

- [`use-claude-mirror-src.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-claude-mirror-src.ts)
- [`use-cover-image-url.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-cover-image-url.ts)
- [`use-downloads.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-downloads.ts)
- [`use-meeting-booking.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-meeting-booking.ts)
- [`use-self-fetch.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-self-fetch.ts)

## Architecture Overview

The hooks use three complementary data-access strategies:

1. **Small, derived values** use memoization or synchronous derivation. Cover-image URLs are derived from runtime endpoints and record metadata; the visitor installer is derived from visitor OS information and the downloads projection.
2. **Shared or volatile reads** use purpose-built stores. Downloads use one in-memory entry per endpoint, while meeting availability uses the host application's React Query client.
3. **URL-scoped content reads** use a lightweight effect-based fetcher. `useSelfFetch` avoids requiring a Query Client Provider and cancels stale requests when the URL changes.

```mermaid
flowchart TD
    Host["Embedded Host"] --> Runtime["Runtime Contexts and Proxy Endpoints"]
    Runtime --> Mirror["useClaudeMirrorSrc"]
    Runtime --> Cover["useCoverImageUrl"]
    Runtime --> Fetch["contentFetch"]
    Fetch --> Downloads["useDownloads"]
    Fetch --> Meetings["useMeetingBooking"]
    Fetch --> Self["useSelfFetch"]
    Visitor["Visitor OS"] --> Desktop["useVisitorDesktopDownload"]
    Downloads --> Desktop
    MeetingClient["Query Client Provider"] --> Meetings
    Scope["Loading Scope"] --> Downloads
    Scope --> Meetings
    Scope --> Self
    Mirror --> MediaView["Media or Embed View"]
    Cover --> ContentCard["Content Card"]
    Desktop --> DownloadButton["Download Button"]
    Meetings --> Scheduler["Meeting Scheduler"]
    Self --> ContentView["Content View"]
```

## Runtime Dependencies

### Host Runtime Contexts

`useClaudeMirrorSrc` reads `storageViewBaseUrl` from the endpoint runtime context. If the provider is absent, or the runtime does not expose a storage-view base URL, the hook reports `absent` and does not attempt a mirror request.

`useCoverImageUrl` reads endpoints from the chat runtime context and passes them to the shared `buildCoverImageUrl` utility. The hook itself does not construct the URL format.

### Host Proxy Transport

Downloads, meeting availability, meeting booking, and self-fetch content use `contentFetch`. This allows an embedding host to apply the host's proxy and embed-auth behavior consistently. The hooks do not assume that the browser can call the upstream content service directly.

### Loading Scope

Downloads, meeting availability, and self-fetch honor `useLoadingScope`. When a component is held by a loading scope, these hooks avoid initiating network work. This lets a parent loading surface control when child content begins fetching.

### React Query

`useMeetingBooking` requires a `QueryClientProvider` supplied by the host. The library does not create one. Availability reads use query caching because the cache makes previously visited months immediately available while still forcing a live revalidation.

## Data Flow

```mermaid
sequenceDiagram
    participant View as "Content View"
    participant Hook as "Module Hook"
    participant Proxy as "Host Content Proxy"
    participant Server as "Content Server"
    View->>Hook: Request content or derived resource
    Hook->>Hook: Apply loading scope and cache policy
    Hook->>Proxy: Send contentFetch request
    Proxy->>Server: Forward authenticated request
    Server-->>Proxy: Return JSON, media, or status
    Proxy-->>Hook: Return host response
    Hook->>Hook: Validate, derive, cache, or classify result
    Hook-->>View: Publish data and UI state
```

## Claude Mirror Resolution

### `ClaudeMirrorState`

`ClaudeMirrorState` contains:

- `src`: the self-hosted mirror URL, or `null` when none is available
- `status`: `absent`, `probing`, or `found`

`useClaudeMirrorSrc(url)` converts a Claude artifact URL into a candidate storage-view path using `toClaudeMirrorPath`. The hook returns `probing` immediately for a valid candidate, preventing a viewer from briefly rendering an empty fallback while the host performs its first lookup.

The probe uses a one-byte range request. A successful full response or `206 Partial Content` is treated as a found mirror. A missing proxy, unsuccessful response, or network error produces `absent`, allowing the caller's Claude-hosted fallback to remain active.

After a mirror is found, the hook performs one best-effort background revalidation. If the host reports that the artifact was re-published, the hook appends an encoded version query parameter to the mirror URL. This changes the resource identity and lets the embedded viewer load fresh bytes without making mirror freshness part of the visible component's responsibility.

The effect is cancellation-safe. A stale URL cannot publish a result after the caller changes to another artifact, and the state is keyed by the derived mirror path so an old artifact's mirror is not displayed for a new artifact.

```mermaid
flowchart TD
    Start["Claude Artifact URL"] --> Candidate["Derive Mirror Candidate"]
    Candidate --> HasMirror{{"Mirror Candidate Exists?"}}
    HasMirror -->|"No"| Absent["Status: absent"]
    HasMirror -->|"Yes"| Probe["Range Probe"]
    Probe --> ProbeOk{{"Response Is Usable?"}}
    ProbeOk -->|"No"| Fallback["Status: absent, keep Caller Fallback"]
    ProbeOk -->|"Yes"| Found["Status: found, Use Mirror"]
    Found --> Revalidate["Background Revalidation"]
    Revalidate --> Changed{{"Published Version Changed?"}}
    Changed -->|"No"| Stable["Keep Current Mirror"]
    Changed -->|"Yes"| Bust["Append Encoded Version Query"]
```

## Cover Image URL Derivation

### `UseCoverImageUrlArgs`

`UseCoverImageUrlArgs` accepts the record title, optional site identity, optional domain, an aspect of `wide` or `square`, and an `enabled` flag. `useCoverImageUrl` returns either a generated URL or `null`.

The hook returns `null` when disabled or when no title is available. Otherwise, it memoizes a call to `buildCoverImageUrl` using endpoints from the chat runtime. The generated image is associated with the record title, while `siteName` and `domain` provide branding metadata for sources other than the current site.

Because the result is derived rather than fetched by the hook, there is no loading or error state. A caller that needs to display a placeholder can use the absence of the returned URL as its rendering condition.

## Downloads And Visitor Installer Selection

### Shared Downloads Store

`useDownloads` reads a public `DownloadsPublic` projection from `DOWNLOADS_API_PATH` by default. An embedding host can provide a different endpoint through `UseDownloadsOptions`.

The module keeps one store entry per endpoint for the lifetime of the page. Each entry contains the latest state, an in-flight request, and subscribed listeners. Consequently, multiple download buttons on the same page share one request and one response. A request is not repeated after data has arrived unless `reload` is called or the store is reset for testing with `resetDownloadsStore`.

The hook supports these modes:

- **SSR-seeded mode:** `initialData` becomes the answer immediately and avoids an initial request.
- **Disabled mode:** `enabled: false` performs no request.
- **Loading-scope mode:** a held component does not request downloads.
- **Error mode:** the prior data is retained, if any, while `error` becomes `true`.
- **Reload mode:** `reload()` forces a request for the endpoint.

`isLoading` is also optimistic before the first enabled effect runs: an enabled caller with no data and no error is reported as loading rather than briefly appearing empty.

### Visitor Installer Selection

`useVisitorDesktopDownload` combines `useVisitorOs` with `useDownloads`. It does not report a known result until the visitor OS and the server response are both resolved, or the request has failed. Once known, it selects the first server entry that:

1. is a binary installer,
2. has a URL, and
3. matches the normalized desktop OS returned by `desktopOsOf`.

If no matching installer exists, `download` is `null` while `known` remains `true`. This distinguishes “the lookup is still pending” from “this visitor has no compatible installer.”

```mermaid
flowchart TD
    Button["Download Button"] --> VisitorOs["Resolve Visitor OS"]
    Button --> ServerList["Load Server Downloads Projection"]
    VisitorOs --> Ready{{"OS Known?"}}
    ServerList --> DataReady{{"Data or Error Known?"}}
    Ready -->|"No"| Unknown["known: false"]
    DataReady -->|"No"| Unknown
    Ready -->|"Yes"| Normalize["Normalize Desktop OS"]
    DataReady -->|"Yes"| Normalize
    Normalize --> Match["Find First Binary With URL"]
    Match --> Compatible{{"Matching Installer Exists?"}}
    Compatible -->|"Yes"| Offer["known: true, Return Installer"]
    Compatible -->|"No"| None["known: true, download: null"]
```

## Meeting Availability And Booking

### `BookingResult`

`BookingResult` is a non-throwing result contract. Successful calls return `ok: true` and a booking confirmation. Failed calls return `ok: false` with a typed `MeetingBookingErrorCode` when possible, plus an optional message.

### Availability Query

`useMeetingBooking` accepts a `meetingId`, an optional `apiBaseUrl`, and optional SSR availability for one meeting and month. Availability is fetched from the host proxy at `/api/meetings/availability` with the meeting identifier and month offset.

The exported `meetingAvailabilityKey` identifies a cache entry by API base URL, meeting ID, and month offset. Month navigation is clamped to the supported range. Changing the meeting ID resets the month offset to zero before the query for the new meeting is evaluated.

Availability uses a stale time of zero because the host serves live scheduling data. An SSR seed is used for first paint but is stamped as old, so it is revalidated immediately. The hook intentionally does not display a previous month's slots under a new month label; the calendar remains derivable from the selected month while the time column waits for the correct response.

The returned states distinguish:

- `isLoadingAvailability`: no data is available for the current month yet
- `isFetchingAvailability`: any request is in flight, including background revalidation
- `availabilityError`: the current query error message, if present

`refetchAvailability` invalidates the current month. It is intended for recovery after a slot is taken between display and submission, and it leaves existing data visible if invalidation fails.

### Booking Mutation

Booking is sent as a `POST` to `/api/meetings/book`. It is never retried. The hook converts transport failures and unknown server codes into `TEMPORARILY_UNAVAILABLE` rather than exposing rejected promises to the scheduler.

A submission token held in a ref closes the same-tick re-entry window that a mutation's pending flag alone cannot close. A second call returns a validation result whose message is `Already submitting`. The token is cleared only by the submission that owns it, preventing an older completion from unlocking a newer submission.

```mermaid
flowchart TD
    Calendar["Meeting Calendar"] --> Month["Select Month Offset"]
    Month --> QueryKey["Build Meeting and Month Query Key"]
    QueryKey --> Availability["Fetch Live Availability"]
    Availability --> Slots["Render Available Slots"]
    Slots --> Submit["Submit Booking Payload"]
    Submit --> Lock{{"Submission Already In Flight?"}}
    Lock -->|"Yes"| Reject["Return Validation Result"]
    Lock -->|"No"| Post["POST Booking Request"]
    Post --> Result{{"Booking Accepted?"}}
    Result -->|"Yes"| Confirmation["Return Confirmation"]
    Result -->|"No"| TypedError["Return Typed Error Code"]
    TypedError --> Refresh["Optionally Invalidate Current Month"]
```

## URL-Keyed Self Fetching

### `UseSelfFetchResult`

`useSelfFetch<T>` provides a dependency-light fetch loop for content views that do not require React Query. Its result includes:

- `data`: the most recent decoded value
- `dataUrl`: the URL that produced that value
- `setData`: an imperative state setter for local or optimistic updates
- `isLoading`: whether the active URL is loading
- `error`: whether a non-not-found request failed
- `notFound`: whether the server returned `404`
- `reload`: a force-refetch operation

The URL is the cache key. Callers should include all query parameters in the URL string. Passing `null` disables fetching. `initialData` hydrates the result and skips the first fetch for that URL, which supports server-rendered content without an immediate duplicate request.

When the URL changes, prior data remains available but `dataUrl` identifies its origin. Callers should compare `dataUrl` with the requested URL before trusting old data as the current record. An `AbortController` and cancellation flag prevent a stale response from overwriting a newer URL's result.

The optional `revalidateOnVisibleAfterMs` setting adds event-driven freshness. The hook listens for the document becoming visible and refetches only when the held data is older than the configured threshold. It does not use interval polling.

## State And Failure Semantics

| Situation | Hook behavior |
| --- | --- |
| Missing mirror configuration | Return `absent`; do not make a mirror request. |
| Mirror probe failure | Return `absent`; preserve the caller's fallback. |
| Mirror revalidation failure | Keep the currently displayed mirror. |
| Missing cover title or disabled cover generation | Return `null`. |
| Downloads request failure | Set `error`; retain prior download data. |
| Visitor OS unresolved | Return `known: false`. |
| No compatible installer | Return `known: true` and `download: null`. |
| Meeting booking transport failure | Return a typed temporary-unavailable result. |
| Duplicate booking submission | Return a validation result without posting again. |
| Self-fetch `404` | Set `notFound`; do not classify it as a generic error. |
| Self-fetch stale URL response | Abort or ignore the response. |

## Integration Guidance

### For Content Views

Use `useSelfFetch` when a view needs one URL-scoped JSON resource and the host should not have to provide React Query. Supply server-rendered data through `initialData` when available, and include every filter or pagination parameter in the URL.

### For Download Surfaces

Use `useDownloads` when a page may contain multiple download controls. Pass the same endpoint to all controls to share the request. Use `useVisitorDesktopDownload` when the UI should offer the first compatible binary installer automatically.

### For Embedded Media

Use `useClaudeMirrorSrc` as a transparent mirror leg rather than replacing the external fallback. Treat `probing` as a loading state and `absent` as a normal capability outcome, not necessarily as an application error.

### For Meeting Scheduling

Mount a `QueryClientProvider` in the host before using `useMeetingBooking`. Keep availability rendering separate from booking submission: availability can be revalidated or invalidated, while booking remains a non-retried mutation guarded against concurrent submissions.

### For Loading Scopes

Place these hooks inside the host's loading-scope conventions when a parent surface must control network timing. The hooks intentionally preserve seeded data where possible and avoid starting new work while held.

## Operational Invariants

- Server-owned download metadata is not duplicated in client constants; the server projection is authoritative.
- A downloads endpoint has at most one active request in the page-level store.
- A stale self-fetch response cannot replace data for a newer URL.
- Meeting POST requests are never automatically retried.
- A meeting booking lock belongs to a specific submission token.
- Mirror freshness is best-effort and must not remove an already visible mirror on failure.
- Derived cover-image URLs and visitor installer choices remain deterministic for their current inputs.

## Testing Considerations

Tests should cover both the returned state and request behavior:

- reset the downloads store with `resetDownloadsStore` between cases;
- verify that concurrent download consumers share one request;
- verify SSR download data avoids the initial request;
- test mirror `200`, `206`, missing, and revalidation-updated responses;
- verify a changed self-fetch URL aborts or ignores the previous request;
- verify `404` sets `notFound` separately from `error`;
- verify meeting month changes produce distinct query keys;
- verify a second booking call made before the first settles does not post;
- verify unknown booking codes become `TEMPORARILY_UNAVAILABLE`;
- verify disabled and loading-scope states do not initiate requests.

## Summary

Content Downloads And Scheduling centralizes the boundary between frontend content surfaces and host-provided services. It combines runtime-derived media URLs, shared download discovery, visitor-aware installer selection, live meeting scheduling, guarded booking mutations, and cancellation-safe content fetching. The result is a consistent set of hooks that preserve server authority, avoid duplicate work, handle embedded-host constraints, and expose explicit states for loading, fallback, freshness, and failure.