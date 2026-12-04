# Section Runtime

The Section Runtime module is the reusable rendering runtime for related-content rails in OpenFrame Frontend Core. It turns content references into grouped, responsive cards while keeping data fetching, server hydration, navigation policy, card selection, loading states, pagination, and host-specific integrations behind one component boundary.

The implementation is the `RelatedContentSection` component in `openframe-frontend-core/src/components/related-content/related-content-section.tsx`. It is a client-side module, but it supports server-rendered suggestions and first-page rows so the initial HTML can contain the same content that the browser would otherwise fetch.

## Purpose And Scope

Section Runtime is responsible for:

- Accepting curated references, server-generated suggestions, or author-scoped content.
- Fetching suggestion references and then fetching resolved rows one content type at a time.
- Grouping references by content type and preserving the reference-defined order.
- Selecting the correct card and skeleton through `RELATED_CARD_REGISTRY`.
- Applying per-type layout and card-size configuration from `CONTENT_REF_GROUPS`.
- Resolving links through either the stored reference URL or a host-provided URL resolver.
- Supporting same-tab and new-tab navigation through a render-prop link provider.
- Rendering stable loading states, pagination, empty states, and failure-tolerant groups.
- Allowing the host application to inject program configuration, Open Graph placeholders, product-release behavior, and the administrative campaign card.

It is not the server-side recommendation engine, a generic query-cache layer, or a replacement for the chat card dispatcher. The component deliberately uses `useSelfFetch` and deep card imports so embedders do not need a query provider and this bundle does not pull in the chat barrel's heavier dependencies.

## Architectural Overview

The runtime has three major stages: reference acquisition, row resolution, and presentation. Reference acquisition chooses one data mode. Row resolution makes one list request for each visible page of each content type. Presentation delegates each resolved row to the registry entry for its type.

```mermaid
flowchart LR
    Host["Embedding Host"] --> Section["Related Content Section"]
    Section --> Mode["Reference Acquisition"]
    Mode --> Controlled["Controlled References"]
    Mode --> Suggestion["Suggestion or Author Fetch"]
    Controlled --> Grouping["Type Grouping and Ordering"]
    Suggestion --> Grouping
    Grouping --> ListFetch["Per-Type List Fetch"]
    ListFetch --> Registry["Related Card Registry"]
    Registry --> Cards["Sized Content Cards"]
    Registry --> Skeletons["Type-Matched Skeletons"]
    Section --> Navigation["Link Provider and URL Resolver"]
    Section --> Loading["Loading Scope and Loading Region"]
```

### Component Relationships

- `RelatedContentSection` owns mode selection, global loading behavior, grouping, and rail composition.
- `ContentGroup` owns per-type pagination, list-row fetching, row-to-reference matching, and group layout.
- `CardForType` performs a pure registry lookup and passes normalized presentation props to the selected card.
- `RelatedContentSectionSkeleton` mirrors the loaded rail's title, group order, card count, group layout, and card skeletons.
- `RELATED_CARD_REGISTRY` owns the mapping from a content type to its card, skeleton, and row decoding behavior.
- `CONTENT_REF_GROUPS` owns ordering, list-versus-grid layout, and card size.
- `useSelfFetch` provides lightweight fetch state without React Query.
- `useChatRuntime`, `navLinkTarget`, and `newTabAnchorAttrs` determine navigation behavior in the default link provider.

## Data Modes

The modes have explicit precedence. A defined `contentRefs` value wins even when it is an empty array. If it is not supplied, `authorId` takes precedence over entity suggestions. An empty `includeTypes` array disables suggestion fetching and ignores hydrated suggestion references.

### Controlled Mode

Set `contentRefs` to render exactly the supplied references. No suggestion request is made. `excludeTypes` is still applied on the client, which makes controlled mode suitable for curated rails that need a final consumer-side type filter.

Controlled mode is useful when a server or editorial workflow has already selected the display order. The reference order is retained after rows are fetched; the list API's date ordering does not replace it.

### Suggestion Mode

Provide `entityType` and `entityId` to request suggestions from:

```text
{apiBaseUrl}/api/related-content?entityType={entityType}&entityId={entityId}
```

`minResults` maps to `count`. `sameTypeMinResults` maps to `sameTypeCount`, allowing the host entity's own type to receive a different fill target. `includeTypes` and `excludeTypes` are forwarded as type filters. The component does not reproduce the server's candidate-selection logic; it consumes the references returned by the service.

The response shape expected by the component is an object containing a `refs` array. Each reference may include a `reason`, but the reason is data-only and is not rendered by the section.

### Author Mode

Provide `authorId` to request all published content associated with an author. Author mode takes precedence over `entityType` and `entityId`, and it does not send a count parameter. Each returned content type is still grouped and paginated independently in the rail.

### SSR-Hydrated Mode

`initialItems` supplies the first suggestion response, while `initialRows` supplies the first resolved list page for each type. These inputs let a server page render meaningful cards immediately and let the first client request skip data already read by the server.

The hydration contract is intentionally split:

1. `initialItems` hydrates the reference request.
2. `initialRows[type]` hydrates the first list request for that type.
3. Later group pages are fetched normally.
4. A group without an `initialRows` entry falls back to its client fetch.

## Request And Rendering Flow

```mermaid
sequenceDiagram
    participant Host as Host Page
    participant Rail as Section Runtime
    participant Suggest as Related Content API
    participant List as Type List API
    participant Registry as Card Registry

    Host->>Rail: Provide props and optional SSR data
    Rail->>Rail: Select controlled, author, or suggestion mode
    alt Controlled references
        Rail->>Rail: Use contentRefs without suggestion fetch
    else Author or suggestion mode
        Rail->>Suggest: Fetch references and optional filters
        Suggest-->>Rail: Return refs with optional reasons
    end
    Rail->>Rail: Exclude types, group refs, and order groups
    loop Each visible type page
        Rail->>List: Fetch rows for only the page ids
        List-->>Rail: Return rows or an error state
        Rail->>Registry: Select card and skeleton by type
        Registry-->>Rail: Render sized card for each matched row
    end
    Rail-->>Host: Render grouped rail with loading and pagination state
```

### Reference Ordering

The runtime groups references by their `type`, then orders groups with `orderContentRefTypes`. Registered types use the canonical group order; unknown types are appended. When `entityType` is available, the canonical matching type is moved to the front. Within a group, references remain in their original order.

The same canonicalization is used when comparing aliases for same-type skeleton counts and group ordering. This prevents server-provided aliases from creating duplicate or incorrectly ordered groups.

### Row Matching

A list response is indexed by `extractItemId`. The component then walks the reference list and looks up each row by the reference id. This preserves recommendation or editorial order even when the list endpoint returns rows sorted differently. If a row cannot be matched, it is omitted from the current page.

A missing row does not invalidate the whole rail. If all rows on a page are missing and there is no pagination control, the group and its heading disappear. If pagination exists, the controls remain so the user is not stranded on an otherwise empty page.

## Layout And Card Dispatch

Each group reads its configuration from `CONTENT_REF_GROUPS`:

- `layout: list` renders a vertical stack.
- Grid groups use the host `columns` value, either two or three desktop columns.
- `gridSize` selects the card size, with the registry translating `lg` to the legacy `default` size where necessary.
- Unknown types fall back to a grid configuration with the default card size.

The registry is the single dispatch point for library-owned types. Each entry pairs a row-aware card renderer with its matching skeleton. `CardForType` keeps the fetched row as `unknown` until the selected registry entry performs the type-specific handoff, so the component does not claim that all content rows share one shape.

`marketing_campaign` is intentionally outside the library registry. Its card and skeleton are supplied through `AdminCampaignCardSlot`. Without that host injection, the type renders nothing rather than attempting to access an administrative card that is unavailable to ordinary embeds.

```mermaid
flowchart TD
    Type["Content Type"] --> Campaign{{"Administrative Campaign?"}}
    Campaign -->|"Yes"| HostSlot["Host Campaign Card Slot"]
    Campaign -->|"No"| Lookup["RELATED_CARD_REGISTRY Lookup"]
    Lookup --> Found{{"Registry Entry Found?"}}
    Found -->|"Yes"| Entry["Typed Card and Skeleton Entry"]
    Found -->|"No"| Omit["Omit Unsupported Card"]
    HostSlot --> Render["Render Card or Skeleton"]
    Entry --> Render
```

## Loading, Errors, And Empty States

Section Runtime uses several loading layers without requiring a query client:

- The suggestion or author request controls the rail-level loading state.
- `useLoadingScope` allows the section to render a complete rail skeleton while its surrounding record is still loading.
- Each `ContentGroup` reports its own list-page loading state through `onLoadingChange`.
- The outer `LoadingRegion` announces one combined loading state for the rail rather than announcing every group independently.
- Skeletons use the same card registry and group layout as the resolved content to minimize layout shift.

A failed or rejected list request is treated as an empty page by `useGroupItems`. The group can disappear if it has no usable rows, while other groups continue to render. The implementation intentionally does not retry, refetch on focus, or share a cross-mount cache.

When no visible references exist:

- The default behavior returns no shell once loading is complete.
- `showWhenEmpty` keeps the title and renders either `emptyState` or `emptyStateText`.
- During an unresolved suggestion or author request, the component renders a skeleton rail rather than collapsing the page.
- `includeTypes: []` disables suggestion work and prevents stale hydrated references from appearing.

## Navigation And Host Integration

The default `DefaultLinkPropsProvider` reads the active chat runtime and applies `navLinkTarget` plus `newTabAnchorAttrs`. It passes either a resolved anchor-prop bundle or `null` to the card. A card can therefore remain in non-anchor mode when no URL is available.

Hosts can replace the default behavior with a module-scope `LinkProvider`. A host may also replace `resolveHref` to recompute URLs for a deployment environment, such as converting stored platform URLs to local development URLs. These concerns remain outside `CardForType`, which is deliberately hook-free and presentation-focused.

The `extras` bundle is shared with the chat dispatcher and may provide:

- Program configuration required by program-specific groups.
- A branded Open Graph placeholder URL for rows without featured images.
- Product-release card property overrides.

The optional `adminCampaignCard` injects both the campaign card and its size-aware skeleton. The component uses `any` only at this host-owned seam because the library cannot name the host application's campaign row type.

## Public Props

| Prop | Role |
| --- | --- |
| `contentRefs` | Controlled references; defined empty arrays intentionally disable suggestion fetching. |
| `entityType`, `entityId` | Entity scope for suggestion mode. |
| `authorId` | Author scope; takes precedence over entity suggestions. |
| `minResults` | Per-type suggestion fill target for non-host types. |
| `sameTypeMinResults` | Suggestion fill target for the host's canonical type. |
| `initialItems` | SSR-hydrated suggestion response. |
| `initialRows` | SSR-hydrated first list page, keyed by type. |
| `includeTypes` | Server-forwarded suggestion allow-list; an empty array disables participation. |
| `excludeTypes` | Type exclusions, applied in every mode. |
| `apiBaseUrl` | Prefix for suggestion and default list requests. |
| `title` | Rail title; defaults to `Related Content`. |
| `columns` | Grid density, either two or three columns. |
| `resolveHref` | Host URL recomposition hook. |
| `buildListUrl` | Host list-URL builder override. |
| `LinkProvider` | Host navigation-policy provider. |
| `extras` | Shared card-dispatch integrations. |
| `adminCampaignCard` | Optional administrative campaign renderer pair. |
| `showWhenEmpty` | Keeps a visible shell when no references resolve. |
| `emptyStateText`, `emptyState` | Default or custom empty-state content. |

## Pagination Behavior

Pagination is local to each content type. `GROUP_PAGE_SIZE` determines the number of references in a page. When a group has more than one page:

1. The first page is fetched using only its page ids.
2. A later page makes its own list request.
3. Previously fetched pages remain in a URL-keyed in-memory map.
4. Returning to a fetched page renders from that map without another request.
5. A change to the reference id set resets the page to one.

The initial server rows seed only the first page URL. They do not suppress requests for later pages or for a changed reference set.

## Integration Guidance

Use controlled mode when the caller owns selection and order. Use suggestion mode when the server should choose related references. Use author mode for a profile's complete published inventory. For server-rendered pages, provide both `initialItems` and the matching `initialRows` when possible; providing only references still leaves one browser request per group for the first page.

When adding a fetch-mode content type, update both dispatchers that intentionally operate at different sizes:

- The related-content `RELATED_CARD_REGISTRY` for this rail's sized cards and skeletons.
- The chat-side `CHAT_CARD_REGISTRY` for compact chat cards.

Also update the shared content-reference group configuration and the list-URL and row-extraction utilities used by the registry entry. Keep host-only types behind an injection slot instead of adding application-specific row types to the library.

## Operational Invariants

- A defined `contentRefs` value always wins over every fetch mode.
- An empty `includeTypes` array means no suggestion candidates participate.
- Excluded types must not consume suggestion fill slots because exclusions are forwarded to the server.
- Group headings are rendered inside groups, so an empty or unsupported group does not leave an orphaned heading.
- The card and skeleton for a registered type come from the same registry entry.
- Reference order, not list-endpoint sort order, determines card order.
- The default path has no React Query dependency and requires no `QueryClientProvider`.
- Hooks run before the component's early returns, preserving hook-order correctness across loading and empty transitions.

## Source And Maintenance Notes

The implementation source is available at [`related-content-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/related-content/related-content-section.tsx).

When changing this module, verify controlled, suggestion, author, and SSR-hydrated flows separately. Pay particular attention to URL stability, reference-set changes, empty `includeTypes`, missing rows, group pagination, and the interaction between the host link provider and card anchor props. Changes to public props, registry contracts, or shared content-reference types can affect every application embedding the published frontend library.
