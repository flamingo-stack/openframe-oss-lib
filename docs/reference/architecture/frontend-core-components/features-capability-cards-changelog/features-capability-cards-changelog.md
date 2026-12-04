# Features Capability Cards Changelog

The Features Capability Cards Changelog module is a reusable frontend feature slice in the OpenFrame frontend component library. It combines capability discovery, responsive product-screen cards, media caption URL derivation, full-card interaction primitives, horizontal card-strip behavior, changelog editing, and ClickUp roadmap-task linking.

The module is published as part of `@flamingo-stack/openframe-frontend-core` and is intended to be composed by host applications. Hosts provide content, routing, runtime endpoints, rendered product screens, labels, and persistence callbacks; the module supplies consistent interaction, accessibility, loading, and responsive behavior.

## Purpose And Scope

The module addresses three related presentation problems:

- **Capability discovery:** present a set of product jobs with explanatory copy, highlights, examples, and an associated product screen.
- **Content-rich card surfaces:** make media and entity cards consistently clickable, caption-aware, horizontally navigable, and safe to duplicate in marquees.
- **Release and roadmap authoring:** edit categorized changelog entries and maintain linked ClickUp task identifiers.

The implementation is primarily presentational. It does not own API fetching, URL-hash routing, release persistence, task lookup, or product-screen rendering. Those responsibilities remain with the embedding application.

## Architecture Overview

```mermaid
flowchart TD
    Host["Host Application"] --> Explorer["Capability Explorer"]
    Host --> Strip["Cards Strip"]
    Host --> Changelog["Changelog Managers"]
    Host --> Tasks["ClickUp Tasks Manager"]
    Explorer --> Screens["Host Rendered Product Screens"]
    Explorer --> CardLayer["Card Hit Layer"]
    Strip --> CardLayer
    Strip --> Captions["Caption URL Utilities"]
    Changelog --> ReleaseTypes["Product Release Types"]
    Tasks --> ArrayManager["Array Entry Manager"]
```

The module is implemented in `openframe-frontend-core`, whose source is assembled into the published frontend-core package. The six source files represented here are grouped into the following documentation areas:

- [Capability Explorer](features-capability-cards-changelog/capability-explorer/capability-explorer.md) — responsive capability presentation, examples, loading states, and keyboard behavior.
- [Media Card Infrastructure](features-capability-cards-changelog/media-card-infrastructure/media-card-infrastructure.md) — caption URLs, full-card hit targets, and the reusable horizontal strip engine.
- [Changelog And Roadmap](features-capability-cards-changelog/changelog-and-roadmap/changelog-and-roadmap.md) — release-note editing, categorized sections, and ClickUp task links.

## Component Inventory

| Source area | Public components and types | Primary responsibility |
|---|---|---|
| `capability-explorer.tsx` | `CapabilityExplorer`, `CapabilityExplorerItem`, `CapabilityExampleParty`, `CapabilityExplorerLabels`, `CapabilityExplorerProps` | Display capability jobs as a desktop tablist or mobile carousel. |
| `captions-url.ts` | `getCaptionsUrl`, `buildCaptionsUrl`, `rebaseCaptionsUrl`, `getEntityCaptionUrls`, `getEntityCaptionUrlsById`, `captionsEntityTypeForDocType`, `CaptionSrtFields`, `CaptionsEndpoints`, `EntityCaptionUrls` | Derive stable, endpoint-aware caption track URLs. |
| `card-hit-layer.tsx` | `CardHitLayer`, `CardHitLayerProps` | Provide one accessible, full-bleed anchor or button over a card. |
| `cards-strip.tsx` | `CardsStrip`, `CardsStripProps`, `CardStripRenderCtx`, `STRIP_CELL_MAX_WIDTH` | Render organic children or render-prop cards in a navigable, optionally auto-scrolling strip. |
| `changelog-manager.tsx` | `ChangelogManager`, `ChangelogTagOption` | Add, edit, expand, tag, toggle visibility, and remove changelog entries. |
| `changelog-sections-manager.tsx` | `ChangelogSectionsManager`, `ChangelogSectionsManagerProps` | Compose four standard changelog categories. |
| `clickup-tasks-manager.tsx` | `ClickUpTasksManager`, `ClickUpTaskLink`, `ClickUpTasksManagerProps` | Manage ordered ClickUp task IDs through the shared array-entry editor. |

## Capability And Card Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant Explorer as "Capability Explorer"
    participant Screen as "Screen Renderer"
    participant Strip as "Cards Strip"
    participant Caption as "Caption Utilities"

    Host->>Explorer: Provide items, labels, activeId, and callbacks
    Explorer->>Screen: Render active item with compact flag
    Screen-->>Explorer: Return product-screen React node
    Explorer-->>Host: Emit selected item through onActiveChange
    Host->>Strip: Provide cards or renderCard function
    Strip->>Caption: Resolve caption URLs when a card requests them
    Caption-->>Strip: Return main and highlight track URLs
```

## Capability Explorer Behavior

`CapabilityExplorer` chooses its layout from the content breakpoint:

- At large widths, it renders a vertical `role="tablist"` beside a fixed-height `role="tabpanel"`.
- At smaller widths, it renders equal-height carousel cards through `SnapCarousel`.
- During loading, it renders both responsive skeleton forms so the loaded layout does not cause a visible structural jump.
- An empty item list renders nothing.
- The host controls selection using `activeId` and `onActiveChange`; the component does not claim the host's section anchor ID.

The desktop list supports Arrow Up, Arrow Down, Home, and End navigation. The selected tab receives the active tab stop, while other tabs use roving focus. The panel references the selected tab with `aria-labelledby` and keeps the product screen below the explanatory content.

## Media Card Behavior

Caption helpers support same-origin and proxied hosts. A caption URL is generated only when SRT content is available, and the SRT length plus leading content is included as a cache-busting version. Identity-only URLs are available for lightweight cards that do not hydrate SRT fields.

`CardHitLayer` separates the invisible interactive surface from visible card chrome. This prevents an anchor from collapsing to the dimensions of its label and lets hosts control stacking, pointer gating, pointer-down media shutdown, and decorative marquee clones.

`CardsStrip` supports two mutually exclusive input modes:

1. **Render-prop mode:** the host supplies items, keys, and a card renderer receiving `CardStripRenderCtx`.
2. **Children mode:** the host supplies an array of card elements; managed cells add width, focus behavior, clone accessibility, and activation handling.

When content overflows, the strip can show chevrons, edge fades, touch scrolling, and a two-copy marquee. Reduced motion, tab visibility, near-viewport state, card hover, and manual interaction all participate in autoplay control.

## Changelog And Roadmap Behavior

`ChangelogSectionsManager` is a controlled composition of four `ChangelogManager` instances: Features Added, Bugs Fixed, Improvements, and Breaking Changes. Each manager reports complete updated arrays through its callback, allowing the host to persist or enrich entries.

`ChangelogManager` supports initial and synchronized expand-all behavior, title and description customization, optional tags, and optional public/internal visibility. New entries are expanded immediately. Removing an entry also adjusts expanded indices so later rows retain the correct state.

`ClickUpTasksManager` is a domain-specific adapter around `ArrayEntryManager`. It stores task IDs, supplies a roadmap-oriented empty state and placeholder, and allows a host to replace the default row label with hydrated task title or status content.

## Loading, Accessibility, And Stability Contracts

- Loading states are explicit and use the shared loading scope and skeleton primitives.
- Interactive icon-only controls receive accessible labels or titles from the component's props and context.
- Duplicated strip cards are kept out of the accessibility tree and tab order without disabling pointer interaction on visible clones.
- Fixed panel and card dimensions keep capability content stable while switching jobs or replacing skeletons with loaded content.
- Host callbacks are the source of truth for active capability selection and all changelog or task mutations.
- Caption URL construction is centralized so callers do not hand-build main and highlight track variants inconsistently.

## Integration Guidance

1. Define capability items with stable IDs and provide a `renderScreen` implementation.
2. Keep `activeId` synchronized with the host's URL or section state when deep linking is required.
3. Pass localized labels to capability and carousel controls rather than relying on defaults.
4. Use `getEntityCaptionUrls` when entity rows contain SRT fields, or `getEntityCaptionUrlsById` for lightweight card hydration.
5. In children mode, pass an array of cards rather than one fragment so each card becomes an independently managed strip cell.
6. Treat changelog and task managers as controlled editors: update the parent array in every `onChange` callback.
7. Use `showVisibilityToggle` and `tagOptions` only for surfaces whose persistence model supports those fields.

## Package And Repository Context

The module is part of the published Maven and npm-oriented OpenFrame OSS Library ecosystem. The frontend implementation is consumed through `@flamingo-stack/openframe-frontend-core` version `0.0.108` in this repository's published artifact set. The repository's generated ecosystem data identifies OpenFrame OSS Frontend as a downstream consumer of the frontend-core package.

For implementation details, use the linked sub-module documents above. They describe the provided contracts without duplicating host-specific API, routing, or persistence behavior. The child documents were generated for the capability, media-card, and changelog-and-roadmap boundaries represented by this module.
