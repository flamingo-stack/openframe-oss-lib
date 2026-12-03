# Media Card Infrastructure

The Media Card Infrastructure module provides the shared client-side primitives used by media cards and horizontal card strips in the OpenFrame frontend component library. It separates three concerns that must remain consistent across card surfaces:

- Caption URL derivation for native video subtitle tracks.
- Full-card interaction layers for links, buttons, overlays, and marquee clones.
- A reusable card-strip engine for responsive layout, overflow navigation, auto-scrolling, cloning, accessibility, and viewport-aware mounting.

The module is implemented in the frontend component library and is consumed by higher-level feature cards such as video bites, walkthrough media, releases, guides, webinars, podcasts, and other video-bearing content surfaces. The supplied implementation has no server-side persistence or media transport of its own. It produces URLs and interaction behavior that hosts connect to their existing API routes, runtime endpoints, and card components.

## Module Scope

The module consists of three public component groups:

| Area | Source | Public Contract | Responsibility |
| --- | --- | --- | --- |
| Caption URLs | `openframe-frontend-core/src/components/features/captions-url.ts` | `CaptionSrtFields`, `CaptionsEndpoints`, `EntityCaptionUrls` | Derives main and highlight subtitle URLs and rebases them for embedders. |
| Card hit layer | `openframe-frontend-core/src/components/features/card-hit-layer.tsx` | `CardHitLayerProps` | Supplies a contentless, full-bleed anchor or button over a card. |
| Card strips | `openframe-frontend-core/src/components/features/cards-strip.tsx` | `CardStripRenderCtx` and `CardsStripProps` | Owns responsive strips, optional marquee behavior, navigation, clone handling, and mount gating. |

The module intentionally does not define individual media-card visuals. A host card supplies its own artwork, player, labels, controls, and card-specific accessibility treatment. The infrastructure supplies the shared geometry and behavior around it.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host Media Card"] --> Captions["Caption URL Utilities"]
    Host --> HitLayer["Card Hit Layer"]
    Host --> Strip["Cards Strip Engine"]
    Captions --> Runtime["Runtime Endpoints"]
    Captions --> CaptionRoute["Captions API Route"]
    Strip --> Hooks["Viewport and Marquee Hooks"]
    Strip --> DesignSystem["Buttons and Layout Primitives"]
    HitLayer --> Navigation["Link or Button Interaction"]
```

## Runtime Responsibilities

The Media Card Infrastructure module is a client-side foundation for video-bearing cards and horizontal card strips. It does not store media or implement a server API. Instead, it standardizes caption URL construction, full-card interaction, responsive strip layout, marquee behavior, accessibility, and deferred mounting.

The module has three public areas:

| Area | Source | Public Contract | Responsibility |
| --- | --- | --- | --- |
| Caption URLs | `openframe-frontend-core/src/components/features/captions-url.ts` | `CaptionSrtFields`, `CaptionsEndpoints`, `EntityCaptionUrls` | Builds and rebases main and highlight caption URLs. |
| Card hit layer | `openframe-frontend-core/src/components/features/card-hit-layer.tsx` | `CardHitLayerProps` | Provides a full-bleed link or button without changing card layout. |
| Card strips | `openframe-frontend-core/src/components/features/cards-strip.tsx` | `CardStripRenderCtx`, `CardsStripProps` | Coordinates layout, overflow, auto-scroll, clones, navigation, and mount gates. |

Higher-level media cards own their visual content, player controls, labels, and overlays. This module owns the shared behavior around those cards.

## Component Relationships

```mermaid
flowchart TD
    Entity["Video Entity"] --> Fields["Caption SRT Fields"]
    Fields --> EntityUrls["getEntityCaptionUrls"]
    EntityUrls --> MainTrack["Main Track URL"]
    EntityUrls --> HighlightTrack["Highlight Track URL"]
    Input["Items or Children"] --> Strip["CardsStrip"]
    Strip --> Cell["Managed Cell"]
    Strip --> Context["CardStripRenderCtx"]
    Context --> Card["Host Media Card"]
    Card --> Hit["CardHitLayer"]
    Strip --> Clone["Optional Clone Copy"]
    Clone --> CloneA11y["Clone Accessibility Rules"]
```

### Caption URL Responsibilities

Caption utilities target the route `/api/captions/{entityType}/{entityId}`. Same-origin hosts use that relative path. Embedded or reverse-proxied hosts provide `endpoints.captionsUrlPrefix`, such as `/content/api/captions`.

`captionsEntityTypeForDocType` centralizes the only documented naming exception: chat document type `podcast` maps to route entity type `podcast_episode`. Other document types pass through unchanged.

### Card Interaction Responsibilities

`CardHitLayer` is a contentless, absolute-positioned anchor or button. Visible titles and controls remain separate elements above it. This prevents an interactive element from becoming content-sized and leaving most of the card unclickable.

The host supplies stacking and pointer-event classes. The component supplies the full-card geometry, accessible naming, link-versus-button selection, focus ring, and decorative clone behavior.

### Strip Responsibilities

`CardsStrip` supports two mutually exclusive modes:

- **Render-card mode:** `items`, `itemKey`, and `renderCard` give each card a `CardStripRenderCtx`. The card remains the track's direct child.
- **Children mode:** ordinary children are wrapped in managed cells that own width, activation, clone handling, and row stretching.

Both modes use the same measurement, navigation, cloning, seam wrapping, and viewport-gating implementation.

## Caption URL API

### `getCaptionsUrl`

`getCaptionsUrl(entityType, entityId, srtContent, options)` returns a relative URL or `undefined` when SRT content is absent. The main URL is:

```text
/api/captions/{entityType}/{entityId}?v={content-hash}
```

The cache-buster combines SRT length with the first eight non-whitespace characters. It changes when regenerated content changes while avoiding a timestamp that would invalidate the URL on every render. Passing `variant: 'highlight'` adds `&variant=highlight`.

The entity type is intentionally a string rather than a closed enum, allowing reverse-proxied embedders to use their route discriminator.

### `buildCaptionsUrl` And `rebaseCaptionsUrl`

`buildCaptionsUrl` is the endpoint-aware entry point. It builds the default relative URL and rebases it through `captionsUrlPrefix`. `rebaseCaptionsUrl` only changes URLs beginning with `/api/captions/`; empty values and unrelated URLs pass through unchanged.

### `getEntityCaptionUrls`

This is the preferred helper when an entity includes `srt_content` and `highlight_srt_content`. It returns:

- `captionsUrl` for the main video.
- `highlightCaptionsUrl` for the highlight reel.

A missing entity returns `{}`. Missing SRT values produce undefined properties, so callers do not need to duplicate null checks.

### `getEntityCaptionUrlsById`

Chat card hydration can omit large SRT columns. This identity-only helper derives both URLs from entity type and ID and intentionally omits the content hash. The route's cache policy controls freshness. A video without subtitles may consequently cause a silent 404 track request.

## Card Hit Layer API

| Property | Behavior |
| --- | --- |
| `label` | Accessible name for the otherwise contentless control. |
| `href` | Renders a link when present, otherwise a button. |
| `onClick` | Optional click handler. |
| `onPointerDown` | Optional synchronous pre-click action, such as stopping media. |
| `className` | Host-controlled stacking and pointer-event gating. |
| `decorative` | Removes a clone from the accessibility tree and tab order while retaining pointer interaction. |

The card root must be positioned. Controls that should remain independently interactive must be stacked above the hit layer.

## Strip Input Modes

### Render-Card Mode

Use this mode when the card needs activation, clone, mount, or root-registration context:

```tsx
<CardsStrip
  items={items}
  itemKey={(item, index) => item.id ?? index}
  renderCard={(item, ctx) => (
    <MediaCard
      item={item}
      active={ctx.active}
      isClone={ctx.isClone}
      mounted={ctx.mounted}
      onActivate={() => ctx.onActivate(ctx.cardKey)}
      onDeactivate={() => ctx.onDeactivate(ctx.cardKey)}
      rootRef={ctx.rootRef}
    />
  )}
/>
```

The direct-child contract is important because chevron navigation measures `track.firstElementChild.offsetWidth`.

### Children Mode

Use this mode for ordinary arrays of card elements:

```tsx
<CardsStrip cardWidthDesktop={400} cardWidthMobile={320} autoScroll={false}>
  {rows.map(row => <MediaCard key={row.id} item={row} />)}
</CardsStrip>
```

Pass an array rather than one fragment. A single fragment becomes one managed cell and produces a development warning. With auto-scroll enabled, children must tolerate being mounted twice and must not depend on unique DOM IDs, one-time mount effects, or a single stable ref instance.

## Strip Rendering And Interaction Flow

```mermaid
sequenceDiagram
    participant Host as Host Feature
    participant Strip as CardsStrip
    participant Measure as Measurement Layer
    participant Engine as Marquee Engine
    participant Card as Media Card
    Host->>Strip: Provide items or children
    Strip->>Measure: Measure wrapper and track
    Measure-->>Strip: Overflow and bleed insets
    Strip->>Strip: Select one copy or two copies
    Strip->>Card: Provide CardStripRenderCtx
    Card-->>Strip: Register root when mount gating is used
    Strip->>Engine: Start when eligible and visible
    Engine->>Strip: Apply scroll position per frame
    Strip->>Card: Re-resolve card under stationary pointer
    Host->>Strip: Send chevron, wheel, or touch input
    Strip->>Engine: Glide or suppress auto-scroll
```

## Marquee And Navigation Model

The strip separates ordinary overflow from marquee eligibility:

- `overflows` becomes true when one copy is wider than the wrapper. It controls chevrons and edge treatment.
- `marqueeEligible` additionally requires enough width beyond the joining gap. Thin overflow remains static but navigable.

When active, two copies render with copy-aware keys in the form `{itemKey}__{copyIndex}__{index}`. Auto-scroll requires enabled motion, no reduced-motion preference, eligible overflow, non-empty items, near-viewport autoplay, and no active pause or suppression reason.

The pause model is explicit. Pointer presence over the scroller, a focused or active card, hidden-tab state, reduced motion, and recent manual interaction can stop motion. Chevron clicks suppress for four seconds. Horizontal wheel or touch intent suppresses for three seconds. Vertical wheel movement and ordinary clicks do not arm the user-scroll suppression window.

Reverse mode mirrors the engine position against the scroller position. It changes only automatic direction; chevrons, drag, wheel, seam wrapping, and reduced-motion behavior remain shared.

## Seam Wrapping And Bleed Layout

The two-copy track is recentered by one copy width when it enters an interior seam zone. The buffer avoids exact-edge races where an animation frame moves the scroller just beyond zero before the handler samples it. The buffer is capped by physical slack so a barely overflowing track cannot be wrapped to an unreachable position.

With `bleed` enabled, `measureBleedInsets` measures available space to the nearest horizontal clipping ancestor, viewport edge, or sibling column such as a sidebar. The strip extends into those insets and applies a bounded fade mask. A strip that fits remains aligned to its container.

## Accessibility Behavior

- `CardHitLayer` gives contentless controls an accessible name through `aria-label`.
- Decorative hit layers use `aria-hidden` and `tabIndex={-1}`.
- Children-mode clone cells keep the outer cell pointer-active and apply clone hiding and focus suppression to the inner wrapper.
- Render-card consumers receive `isClone` and must apply equivalent clone treatment inside the card.
- Keyboard focus activates the managed cell. Focus transitions within the same cell do not briefly deactivate it.
- Transparent card buttons retain a visible focus ring.

This allows a clone to remain clickable when needed without creating duplicate tab stops or duplicate screen-reader content.

## Viewport-Aware Mounting

Cards may register `ctx.rootRef` to defer expensive content such as video players. The engine tracks mounted indices, not individual copy elements. If either copy is near the viewport, both copies receive the same mounted state, preventing a placeholder flash during seam wrapping.

Cards that do not register `rootRef` incur no per-card observation. The strip itself also stops scheduling marquee frames when it is far from the viewport rather than merely freezing a continuously scheduled loop.

## Interaction State Flow

```mermaid
flowchart TD
    Start["Strip Rendered"] --> Measure["Measure Overflow"]
    Measure --> Overflow{"Content Overflows?"}
    Overflow -->|"No"| Static["One Copy and No Chevrons"]
    Overflow -->|"Yes"| Eligible{"Motion Allowed and Eligible?"}
    Eligible -->|"No"| Navigable["One Copy with Chevrons"]
    Eligible -->|"Yes"| Marquee["Two Copies and Animation"]
    Marquee --> Pause{"Pause Reason Active?"}
    Pause -->|"Yes"| Hold["Hold Position"]
    Pause -->|"No"| Advance["Advance with Animation Frame"]
    Advance --> Seam{"Crossed Seam Zone?"}
    Seam -->|"Yes"| Recenter["Shift by One Copy Width"]
    Seam -->|"No"| Continue["Continue"]
    Recenter --> Pause
    Continue --> Pause
    Static --> Input["User Input"]
    Navigable --> Input
    Hold --> Input
    Input --> Suppress["Apply Interaction Suppression"]
    Suppress --> Pause
```

## Loading And Empty States

An empty strip renders nothing outside a loading scope. Inside a loading scope, a supplied `skeleton` descriptor renders the heading, header slot, and requested skeleton count. Children mode uses managed-cell sizing for skeletons; render-card mode renders skeleton nodes directly because it has no engine-owned wrapper.

This distinguishes “media is still loading” from “there are no media items” without requiring a second strip component.

## Host Integration Guidance

### Caption Integration

1. Pass the runtime endpoint slice as `CaptionsEndpoints`.
2. Use `getEntityCaptionUrls` when SRT fields are present.
3. Use `getEntityCaptionUrlsById` for lightweight chat rows.
4. Pass returned URLs to the video track implementation.
5. Apply the podcast alias with `captionsEntityTypeForDocType` at the document-type boundary.

### Card Integration

1. Position the card root.
2. Place visible controls above the hit layer.
3. Give each non-decorative hit layer a meaningful label.
4. Treat clone content as decorative in the card implementation.
5. Use `ctx.cardKey` for activation and `ctx.isClone` for duplicate handling.
6. Register `ctx.rootRef` only when deferred mounting is useful.

### Strip Integration

1. Use children mode for ordinary card arrays and render-card mode for context-dependent cards.
2. Supply stable item keys.
3. Set `autoScroll={false}` for static rows.
4. Provide desktop and mobile cell widths in children mode.
5. Pass mapped children as an array, not one fragment.
6. Supply skeletons only when the loading scope should show them.
7. Reuse shared chevrons and suppression behavior instead of adding a second navigation implementation.

## Failure Modes And Safeguards

| Risk | Safeguard |
| --- | --- |
| Card is only partly clickable | Use the contentless full-bleed hit layer. |
| Clone creates duplicate tab stops | Apply managed-cell or `isClone` accessibility rules. |
| Thin overflow freezes a marquee | Require additional width beyond the track gap. |
| Off-screen animation consumes frames | Gate the engine with near-viewport autoplay state. |
| Seam crossing flashes a placeholder | Mount by logical item index across both copies. |
| Pointer state remains stuck | Clear hover on cancel, hidden tab, and focus loss. |
| Hover targets another strip | Scope hit testing to the current scroller. |
| Vertical wheel pauses motion | Suppress only for horizontal wheel intent. |
| Smooth chevrons race seam wrapping | Use the marquee engine glide path when active. |
| Safari uses stale subtitle tracks | Add the content-derived cache-buster when SRT is available. |

## Source References

The implementation sources are available in this repository:

- [`captions-url.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/captions-url.ts)
- [`card-hit-layer.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/card-hit-layer.tsx)
- [`cards-strip.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/cards-strip.tsx)

## Summary

Media Card Infrastructure centralizes the behavior beneath OpenFrame media-card surfaces. Caption utilities provide host-aware subtitle URLs, `CardHitLayer` makes the whole card reliably interactive, and `CardsStrip` supplies responsive rows and endless marquee behavior. Together they standardize cache freshness, route rebasing, clone accessibility, motion preferences, viewport performance, user navigation, and seamless track wrapping while leaving content presentation to individual cards.
