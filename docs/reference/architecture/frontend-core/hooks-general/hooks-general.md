# Hooks General

## Purpose

The Hooks General module is the shared React hook layer for cross-cutting frontend behavior in `openframe-frontend-core`. It provides reusable stateful primitives for authenticated media, public content reads, form workflows, browser interaction, downloads, theming, navigation, scheduling, and user feedback.

The module is intentionally host-aware. Network operations use endpoint values and `contentFetch`, while embedded applications can provide authentication, proxy paths, runtime configuration, and navigation behavior through the surrounding runtime contexts. Hooks that depend on React Query consume the host's existing `QueryClientProvider`; they do not create a provider themselves.

## Scope and Design Principles

- **Client-safe behavior:** Browser-only work is isolated to effects, external-store subscriptions, or client-marked modules so server rendering remains deterministic.
- **Host-provided endpoints:** API paths are either public defaults or supplied by endpoint runtime context, allowing the same library code to run in the hub and embedded hosts.
- **Shared work:** Module-level stores deduplicate requests, cache blob URLs, share observers, and notify all mounted consumers when external state changes.
- **Explicit failure semantics:** Hooks distinguish transient failures, authentication failures, missing records, unavailable assets, and permanent validation failures so callers can choose an appropriate recovery UI.
- **Lifecycle safety:** Abort controllers, cancellation flags, reference counts, object-URL revocation, visibility listeners, and Strict Mode identity checks prevent stale updates and browser-resource leaks.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["React Components"] --> GeneralHooks["Hooks General"]
    GeneralHooks --> Runtime["Runtime Contexts"]
    GeneralHooks --> Transport["Content and Authenticated Fetch"]
    GeneralHooks --> Browser["Browser APIs"]
    GeneralHooks --> SharedState["Shared Stores and Caches"]
    Runtime --> Endpoints["Endpoint and Navigation Configuration"]
    Transport --> Services["Host APIs and Proxies"]
    Browser --> Media["Blob URLs, Clipboard, Media Queries, Intersection Observer"]
    SharedState --> Consistency["Deduplication, Retry, Cleanup, and Synchronization"]
```

## Sub-Module Guide

The detailed documentation is divided by responsibility. Each child page links to a generated detailed reference for its core components:

- [Authenticated Media](hooks_general/authenticated_media/authenticated_media.md) covers authenticated image loading, batch image fetching, asset URL resolution, identity icons, image fallback, and cache lifecycle.
- [Content, Downloads, and Scheduling](hooks_general/content_downloads_and_scheduling/content_downloads_and_scheduling.md) covers server-backed content reads, desktop downloads, meeting availability and booking, Claude artifact mirrors, and cover image URLs.
- [Forms and User Feedback](hooks_general/forms_and_user_feedback/forms_and_user_feedback.md) covers contact workflows, clipboard operations, toast delivery, form rescue, and rescued React Hook Form integration.
- [Interaction, Navigation, and Presentation](hooks_general/interaction_navigation_and_presentation/interaction_navigation_and_presentation.md) covers interactive state, dynamic theming, viewport gating, scenario playback, and hash navigation.

## How the Hooks Fit Together

```mermaid
flowchart LR
    Page["Page or Feature"] --> Runtime["Runtime Providers"]
    Runtime --> FetchHooks["Fetch and Query Hooks"]
    Runtime --> FormHooks["Form and Submission Hooks"]
    Runtime --> ViewHooks["View and Interaction Hooks"]
    FetchHooks --> SharedCache["Shared Request or Blob Cache"]
    FormHooks --> Endpoint["Host Endpoint"]
    ViewHooks --> BrowserState["Browser State"]
    SharedCache --> Page
    Endpoint --> Page
    BrowserState --> Page
```

## Request and Cache Lifecycle

Most data-facing hooks follow one of three patterns:

1. **Shared external store:** `useDownloads`, `useAuthedAsset`, and `useNearViewport` maintain module-level entries and notify mounted consumers. This avoids duplicate work when many controls request the same resource.
2. **React Query:** `useAgentIdentities` and `useMeetingBooking` use the host's query client for request deduplication, cancellation, retry, and cache ownership. Availability and identity reads define their own retry and freshness policies.
3. **Component-local fetch:** `useSelfFetch`, `useAuthenticatedImage`, and `useBatchImages` keep deliberately lightweight local state. They use URL keys, cancellation or deduplication, and cleanup without requiring a query provider.

```mermaid
sequenceDiagram
    participant Component as "React Component"
    participant Hook as "Hook"
    participant Runtime as "Runtime or Endpoint Context"
    participant Transport as "Content Fetch"
    participant Server as "Host API"
    Component->>Hook: Render with URL or options
    Hook->>Runtime: Resolve endpoint and auth policy
    Hook->>Transport: Start or join request
    Transport->>Server: Send request through host boundary
    Server-->>Transport: Response or failure
    Transport-->>Hook: Data, blob, or classified error
    Hook-->>Component: Stable state and recovery controls
```

## Public Surface Summary

| Capability | Representative exports | Primary responsibility |
|---|---|---|
| Authenticated media | `useAuthedAsset`, `useAuthenticatedImage`, `useBatchImages` | Resolve protected assets, fetch blobs, deduplicate work, and revoke resources |
| Agent identity data | `useAgentIdentities` | Load server-owned agent icons and retry only when recovery is plausible |
| Content reads | `useSelfFetch`, `useDownloads` | Fetch configured content without forcing every host to install the same data layer |
| Scheduling | `useMeetingBooking` | Cache month availability and serialize booking submissions |
| Forms | `useFormRescue`, `useRescuedForm`, `useContactSubmission` | Persist progress, restore drafts, submit messages, and expose success state |
| Browser interaction | `useInteractiveState`, `useNearViewport`, `useScrollToHash` | Normalize interaction, visibility gating, and deep-link scrolling |
| Presentation | `useDynamicTheming`, `useDynamicThemeContext`, `useScenarioPlayer` | Supply theme state and deterministic scripted presentation behavior |
| Feedback | `useCopyToClipboard`, `useToast` | Provide consistent clipboard results and notifications |

## Operational Considerations

### Authentication and Embedding

Authenticated asset hooks distinguish native browser loading from bearer-authenticated loading. When a native subresource cannot carry an authorization header, the hook fetches the resource through the host authentication adapter and exposes a blob URL. Hosts should register their adapter and clear the authenticated asset cache when a session ends.

Endpoint-dependent hooks should be mounted beneath the appropriate runtime providers. A missing required provider is surfaced by the corresponding required-runtime hook rather than silently guessing an endpoint.

### SSR and Hydration

Several hooks provide server-friendly initial behavior:

- `useDownloads` accepts server-provided `initialData` and avoids an unnecessary first request.
- `useMeetingBooking` seeds exactly one availability month and immediately treats it as stale for live revalidation.
- `useSelfFetch` preserves server-rendered data for its exact URL and uses a client fetch only when the URL changes or a caller explicitly reloads.
- `useAuthedAsset` renders native URLs on the server and switches to authenticated blob handling after hydration.

### Resource Cleanup

Blob URLs are revoked after their reference-counted lifetime, image caches periodically evict unused entries, in-flight fetches are fenced against cache generations or aborted on stale URLs, and observers are detached on unmount. These rules are important for long-lived desktop shells and pages with virtualized or media-heavy lists.

### Error Recovery

The hooks expose recovery actions instead of hiding failures:

- `reload` is available for self-fetched content and downloads.
- Meeting booking returns typed result codes and does not retry POST requests.
- Image and asset hooks expose fallback or failed states for rendering placeholders.
- Form hooks keep rescue saves fire-and-forget so a failed draft save cannot block the primary submission.
- Toast and contact hooks preserve server-provided failure messages where available.

## Integration Checklist

1. Mount endpoint, chat, and authentication runtime providers before using hooks that require them.
2. Provide a `QueryClientProvider` before using query-backed hooks.
3. Configure image fetching once when using the legacy authenticated image or batch-image APIs.
4. Use the returned cleanup or completion methods for object URLs, rescued forms, and session transitions.
5. Treat `dataUrl`, loading flags, and status fields as part of the contract; do not assume data belongs to the latest URL without checking.
6. Keep host-specific routing and API paths in runtime configuration rather than duplicating them in components.

## Module Boundaries

Hooks General is a consumer-facing orchestration layer. It does not own server persistence, authentication credentials, endpoint deployment, or UI rendering. It delegates those responsibilities to runtime contexts, utility transport functions, React Query, and presentational components while standardizing the state and lifecycle contracts consumed by the rest of `openframe-frontend-core`.
