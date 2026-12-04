# Shared Legal Media Onboarding Product Release

## Purpose

The Shared Legal Media Onboarding Product Release module is a reusable front-end surface library in `openframe-frontend-core`. It groups shared experiences that appear across legal-document pages, onboarding flows, media galleries, product-release catalogs, product-release detail pages, and roadmap views.

The module is deliberately host-agnostic. Its components own presentation, loading behavior, response decoding, pagination, navigation semantics, optimistic voting, and progressive disclosure. Hosts provide API endpoints, optional server-rendered data, route composition, and injectable renderers or sections where application-specific behavior is required.

The module publishes the following major capabilities:

- Markdown-backed legal-document discovery and rendering.
- Persistent onboarding walkthroughs with action, skip, completion, and restart behavior.
- Mixed image and video media galleries with keyboard-accessible image lightboxes.
- Responsive product-release cards, lists, detail pages, changelog sections, linked tasks, media, and related links.
- Roadmap lists with filters, quarter grouping, collapsible sections, optimistic votes, and single-task refreshes.
- Consistent loading scopes and skeletons that preserve the final layout and minimize content shift.

## Architectural Overview

The module is a client-side composition layer. It combines shared UI primitives with content-fetching hooks and domain types, while leaving the backing API and host navigation policy configurable.

```mermaid
flowchart TD
    Host["Host application"] --> Legal["Legal document surfaces"]
    Host --> Onboarding["Onboarding walkthrough"]
    Host --> Releases["Product release surfaces"]
    Host --> Roadmap["Roadmap surfaces"]
    Host --> SharedUI["Shared UI, markdown, loading, and media primitives"]

    Legal --> LegalAPI["Legal API endpoints"]
    Releases --> ReleaseAPI["Release and linked-task endpoints"]
    Roadmap --> RoadmapAPI["Roadmap and vote endpoints"]
    Onboarding --> BrowserState["Browser storage and completion checks"]
    Releases --> SharedUI
    Roadmap --> SharedUI
    Legal --> SharedUI
```

The module uses `contentFetch` for content requests so embedders can retain the platform's authentication and refresh behavior. Self-fetching views use `useSelfFetch` or local effect/state pairs, and server-provided payloads can seed the initial render to avoid a duplicate client request.

## Common Design Patterns

### Host Configuration and Dependency Boundaries

The components do not assume a particular application router, API host, markdown renderer, or data-fetching library. Endpoint props support reverse proxies and embedded deployments. Components such as `LegalDocumentPage` and `ReleaseDetailPage` accept renderer and section slots rather than importing host-specific implementations.

Navigation is similarly separated from rendering. Product-release cards accept either structural anchor props or a legacy click callback. Product-release and roadmap views use the runtime navigation helpers supplied by the host while preserving browser behavior for modifier clicks, middle clicks, and external targets.

### Loading Scope as a Layout Contract

`useLoadingScope` is the shared loading switch. When a page is inside a loading scope, content components render their own skeletons and do not initiate reads that require data not yet available. Loaded and loading branches intentionally share dimensions, fixed row counts, and reserved pagination space.

This pattern appears throughout the module:

- Legal pages show a markdown skeleton with a title row and first-fold sections.
- Release catalogs render a fixed number of card slots.
- Product-release cards preserve hero, changelog, and metadata-grid geometry.
- Media galleries preserve tile dimensions.
- Roadmaps preserve card counts and, when grouped, quarter-heading structure.
- Onboarding actions replace controls with skeletons while completion checks are pending.

### Defensive Boundary Decoding

Wire responses are treated as unknown data at the boundary. Legal-document hooks validate records, required strings, section entries, and metadata counts before exposing typed values. A sparse but usable document is normalized with derived defaults instead of allowing missing fields to become `undefined` or `NaN` downstream.

## Module Areas

### Legal Documents

The legal-document area consists of `useLegalDocs`, `useLegalDocuments`, and `LegalDocumentPage`.

`useLegalDocuments` reads the legal-document hub, normally from `GET /api/legal`. It accepts an alternate endpoint and an `enabled` flag. Each valid row requires a non-empty `docType` and `title`; optional summary, route, source, version, and effective-date values are normalized. The `published` flag is only true when the server explicitly returns `true`.

`useLegalDocs` reads one document from `GET /api/legal/<docType>` by default. It supports:

- `initialData` for SSR or RSC hydration.
- Alternate endpoint paths for reverse-proxy embedders.
- A `refetch` operation.
- Monotonic request identifiers so stale responses cannot overwrite a newer document.
- Render-time reset behavior when `docType`, endpoint, or initial data changes.
- A loading-scope short circuit.
- A 404 interpretation of “not published yet,” which yields an empty state rather than an error.

`LegalDocumentPage` provides the complete document experience. It resolves the title from explicit props, fetched data, or the hub list; derives a shared version/effective-date subtitle; displays source synchronization metadata; renders loading, error, empty, and content states; and optionally renders a back button and FAQ region. The default renderer is rich markdown, but a host can provide a plain or specialized renderer.

```mermaid
sequenceDiagram
    participant Browser
    participant Page as "LegalDocumentPage"
    participant List as "Legal document list"
    participant Doc as "Legal document endpoint"
    participant Renderer as "Markdown renderer"

    Browser->>Page: Mount with docType
    Page->>List: Read list when documentsEndpoint is configured
    Page->>Doc: GET document endpoint
    Doc-->>Page: Document, 404, or error
    Page->>Page: Normalize payload and derive title and stamp
    Page->>Renderer: Render content and section metadata
    Renderer-->>Browser: Legal document view
```

### Onboarding

`OnboardingWalkthrough` orchestrates a sequence of `OnboardingStepCard` instances. Each step has an identifier, title, description, action icon, action text, completion text, action callback, optional completion check, and optional skip callback.

The walkthrough stores completion, skipped, dismissed, and update state through `useOnboardingState`. It can also accept externally computed completion status. A guarded synchronization effect marks externally completed steps once, while refs prevent duplicate updates and action races. Per-step action handlers prevent concurrent execution for the same step.

A successful step action is followed by one of three paths:

1. The step is already complete and no further write is needed.
2. The Knowledge Base step is marked complete directly.
3. A configured `checkComplete` function is called, and the step is marked complete only when verification succeeds.

`OnboardingStepCard` owns processing state for its action button. It renders the appropriate action controls, completed badge, skipped badge, or completion-check skeleton. Event propagation is stopped so card-level interaction cannot accidentally trigger from an action.

Dismissal supports two outcomes: the component can render nothing, or it can call `renderDismissed` with a restart callback. Restart clears the local walkthrough state and shows the steps again.

### Media Gallery

`MediaGalleryStrip` is a read-only horizontal strip with 240 by 200 pixel tiles. Items whose media type is `video` or `demo` render an inline `Video`; all other items render an image tile that opens `ImageGalleryModal`.

The component filters image items into a separate gallery array. When an image tile is activated, its lightbox index is calculated by ranking only preceding image items, so video tiles do not create an index mismatch. Image tiles are buttons with accessible labels and keyboard activation. Stable item IDs are preferred as React keys, with the item index as a fallback.

In a loading scope, an empty strip renders four gallery-sized skeleton tiles. With no items outside loading, the strip renders nothing.

### Product Release Catalog

`ProductReleasesView` is a self-contained paginated list. Its defaults are:

- List endpoint: `/api/releases`.
- Page size: five releases.
- Search parameter: `search`.
- Status parameter: `release_status`.
- Page parameter: `page`.
- Detail base path: `/releases`.

The view reads filter and page values from the URL, folds them into the request key, fetches the corresponding page, and maintains stable card slots during loading. It supports SSR hydration through `initialData`, custom card-property derivation through `buildCardProps`, and host-specific detail URL composition through the chat runtime.

Each row is isolated in `ReleaseRow` so hooks are called at a component boundary rather than inside the parent map. The row builds a content URL, resolves same-origin or cross-origin navigation, and passes anchor props to `ProductReleaseCard`.

`ProductReleaseCard` has two densities:

- `lg`: a rich catalog card with cover, version, title, summary, changelog counts, type, status, release date, author, and optional view count.
- `sm`: a compact phrasing-content card for chat and other tight surfaces, with a 56 pixel cover, one-line title, version, date, and summary.

The card chooses anchors over legacy click callbacks when both are provided. The loaded card and `ProductReleaseCardSkeleton` preserve the same major geometry, including the fixed four-cell large-card metadata grid and compact-card row heights.

```mermaid
flowchart LR
    URL["Search, status, and page URL"] --> View["ProductReleasesView"]
    View --> Fetch["useSelfFetch release page"]
    Fetch --> Slots["Stable release slots"]
    Slots --> Card["ProductReleaseCard"]
    Card --> Detail["Release detail route"]
    View --> Pager["Unified pagination"]
    View --> Empty["Filtered or unfiltered empty state"]
```

### Product Release Detail

`ReleaseDetailPage` reads one release from `/api/releases/<slug>` unless a non-null `initialData` value is supplied. A missing slug without seed data does not fetch and resolves to the not-found state. The page supports standalone-shell and host-layout modes.

The detail page composes the following content regions:

- Title, version subtitle, and configurable back navigation.
- Product tags with a capped loading shape.
- Release type, status, date, and author metadata.
- Shared media gallery for release images and clips.
- Summary and markdown release content.
- Full video, highlight video, YouTube, video-bite, and caption support.
- Breaking-change warning.
- Progressive-disclosure changelog sections for features, bugs, and improvements.
- Optional roadmap tasks loaded from a configurable task endpoint.
- Optional delivery tasks loaded from a configurable delivery endpoint.
- GitHub, knowledge-base, migration-guide, and documentation links.
- A host-provided related-content slot below the article body.

Roadmap and delivery reads are gated by the presence of linked tasks and the corresponding injected section component. Each effect guards writes after cleanup so a superseded release cannot paint tasks belonging to an earlier release. Delivery payloads are normalized so missing `completed` or `inProgress` arrays do not break rendering.

`MarkdownRenderer`, `RoadmapSection`, `DeliverySection`, and `VideoDisplaySection` are injectable. This lets the library supply a useful default while allowing hosts to add application-specific styling, data, or media behavior.

### Roadmap

`RoadmapView` is the self-fetching full-page roadmap surface. It reads search and status parameters, adds them to the list endpoint, supports SSR hydration, displays data synchronization metadata, and delegates rendering to `RoadmapGrid`.

`RoadmapGrid` is also usable as a controlled grid for related-content rails. It supports:

- Flat mode for compact or pre-filtered lists.
- Quarter-grouped mode for full roadmap pages.
- Chronological quarter ordering with Backlog last.
- Status ordering inside each quarter: complete, working, review, to-do, then other statuses.
- Filter-aware expansion of all quarters.
- Default expansion of current and future quarters plus a configurable recent-past window.
- One shared voting state across all quarter groups.
- Optional vote controls for read-only surfaces.
- Loading skeletons for both flat and grouped layouts.
- Single-task refresh and parent-list patching after a successful vote.

`useRoadmapVoting` stores one vote per task in local storage. Repeating the same vote removes it; switching directions removes the previous direction before adding the new one. Updates are optimistic and revert when the vote request fails. The hook sends humanity signals with each request and supports endpoint and storage-key overrides.

```mermaid
sequenceDiagram
    participant User
    participant Grid as "RoadmapGrid"
    participant Votes as "useRoadmapVoting"
    participant VoteAPI as "Vote endpoint"
    participant TaskAPI as "Task refresh endpoint"
    participant Parent as "RoadmapView state"

    User->>Grid: Select up or down vote
    Grid->>Votes: Toggle task vote
    Votes->>Votes: Update local state optimistically
    Votes->>VoteAPI: POST vote action
    VoteAPI-->>Votes: Success or failure
    Votes-->>Grid: Vote result
    Grid->>TaskAPI: Refresh one task after success
    TaskAPI-->>Grid: Updated roadmap item
    Grid->>Parent: Patch updated item
```

## Data and State Flow

### Server-Provided Initial Data

All self-fetching content surfaces accept pre-fetched data where appropriate. Initial data suppresses the first client read and allows the host to render content immediately. Subsequent filter, route, or endpoint changes establish a new fetch key and load the new content.

### Request Freshness

The legal-document hook uses an incrementing request identifier. The release detail page uses cancellation guards for linked task requests. The onboarding walkthrough uses refs for in-flight actions and completion synchronization. These mechanisms ensure that a late response cannot overwrite state belonging to a newer route, endpoint, or user action.

### Empty and Error Semantics

The module distinguishes unavailable content from failed requests:

- A legal-document 404 means the document is not published and renders an empty state.
- A malformed legal document without content becomes an error.
- Release list failures render a retryable load error.
- An empty release list renders either a filtered empty state or an unfiltered availability message.
- A missing release renders “Release Not Found.”
- An empty roadmap renders a roadmap-specific empty state.
- Failed roadmap votes revert the optimistic local state.

## Public Configuration Surface

| Surface | Default | Main extension points |
|---|---|---|
| Legal document list | `/api/legal` | `apiEndpoint`, `enabled` |
| Legal document page | `/api/legal/<docType>` | `apiEndpoint`, `documentsEndpoint`, `MarkdownRenderer`, `backButton`, `shell` |
| Release list | `/api/releases` | `endpoint`, `initialData`, `itemsPerPage`, `basePath`, `buildCardProps`, URL parameter names |
| Release detail | `/api/releases/<slug>` | `endpoint`, `initialData`, renderers, linked-task endpoints, `relatedContent`, `shell` |
| Roadmap list | `/api/roadmap` | `endpoint`, `initialItems`, filter parameter names, voting options |
| Roadmap vote | `/api/roadmap/vote` | `voteApiEndpoint`, `storageKey` |
| Roadmap task refresh | `/api/roadmap/<taskId>` | `buildRefreshUrl` |
| Media gallery | None | `items`, `className` |
| Onboarding | Browser storage | `steps`, `storageKey`, completion status, dismissed renderer |

## Accessibility and Interaction Notes

- Image gallery tiles are real buttons with labels and keyboard activation.
- Compact release cards preserve phrasing-content markup so they can safely appear inside markdown paragraphs.
- Onboarding action controls stop propagation and expose disabled processing states.
- Roadmap cards expose stable anchor IDs for same-page navigation and deep links.
- Back buttons can be disabled in embed mode when the host owns navigation chrome.
- Loading regions announce reads where the parent does not already own the announcement.
- External release links use explicit new-tab targets and safe relationship values.

## Operational Considerations

### Endpoint Authentication

Use the module's content-fetch path rather than replacing it with an unrelated fetcher. `contentFetch` carries the embed authentication contract, including bearer credentials and refresh handling where configured by the host.

### Reverse Proxies

Embedded hosts should pass proxied paths through endpoint props. The legal-document, release, roadmap, and voting surfaces do not infer proxy paths from the browser location.

### Layout Stability

When adding fields or changing card composition, update both the loaded and skeleton branches. The release card, release list, media strip, roadmap grid, and legal page intentionally reserve dimensions based on the data they will display. Conditional markup that changes the number of metadata cells or list slots can reintroduce layout shift.

### Public API Compatibility

The exported prop interfaces and type shapes are consumed by host applications and published package consumers. Changes to public symbols, anchor behavior, endpoint defaults, or wire-shape assumptions should be treated as cross-repository changes and validated against downstream integrations.

## Summary

The Shared Legal Media Onboarding Product Release module provides a coordinated set of reusable content surfaces rather than a single page. Its core responsibilities are to turn host-configured endpoints and domain data into accessible, navigable, layout-stable experiences; to isolate application-specific behavior behind explicit props; and to protect UI state from stale requests, duplicate actions, and partial responses. Legal content, onboarding, media, releases, and roadmap features can therefore be embedded independently while sharing the same loading, navigation, and content-rendering conventions.
