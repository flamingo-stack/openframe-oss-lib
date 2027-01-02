# Ui Content Loader Crossfade

The Ui Content Loader Crossfade module provides two complementary presentation primitives for responsive frontend surfaces:

- **ContentLoader** renders consistent skeleton placeholders for card, form, detail, and list states.
- **CrossfadePanels** keeps a group of panels mounted in one layout cell and switches between them with an accessible opacity crossfade.

Both components are part of the `@flamingo-stack/openframe-frontend-core` UI component library. They are intentionally presentation-focused: callers own data fetching, active-panel state, and any pause or cancellation behavior for expensive child content.

## Module Scope

The module contains two implementation files:

| Component | Source file | Primary responsibility |
| --- | --- | --- |
| Content Loader | `openframe-frontend-core/src/components/ui/content-loader.tsx` | Render themed loading placeholders and loading announcements |
| Crossfade Panels | `openframe-frontend-core/src/components/ui/crossfade-panels.tsx` | Keep panels mounted, reserve their maximum height, and fade between active content |

Detailed component references are available in [Content Loader](content_loader.md) and [Crossfade Panels](crossfade_panels.md).

## Architecture Overview

The module separates loading-state composition from panel-transition composition. Content Loader delegates visual skeleton primitives and loading semantics to shared loading utilities, while Crossfade Panels owns the layout and accessibility invariants required for a keep-mounted transition.

```mermaid
flowchart TD
    Consumer["Screen or feature consumer"] --> Loading["Content Loader"]
    Consumer --> Panels["Crossfade Panels"]
    Loading --> Region["Loading Region"]
    Loading --> Skeleton["Unified Skeleton"]
    Loading --> Items["Loading Items"]
    Panels --> Stack["Grid stack"]
    Stack --> Active["Active panel"]
    Stack --> Inactive["Inactive panels"]
    Inactive --> Hidden["Inert, aria-hidden, pointer-events disabled"]
```

## Component Responsibilities

### Content Loader

Content Loader is a unified replacement for repeated loading markup. It accepts a small set of layout-oriented options and builds a skeleton that follows the OpenFrame Design System token classes:

- `variant` selects `card`, `form`, `detail`, or `list` geometry.
- `items` controls repeated fields or rows. The default is four items.
- `showTitle` controls the title placeholder and defaults to `true`.
- `className` styles the rendered skeleton content.
- `containerClassName` styles the outer loading region, which includes default padding.
- `label` supplies the screen-reader loading announcement and defaults to `Loading`.
- `region` controls whether this instance announces itself when nested in another loading region.

The `card` variant renders a title, a bordered card with responsive fields, and a footer line. The `form` variant renders stacked labels and input-sized placeholders. The `detail` variant renders a large primary content block, three paragraph lines, and a secondary information column. The `list` variant renders repeated bordered rows with an avatar, text lines, and an action placeholder.

The component wraps all variants in `LoadingRegion`, combines classes with `cn`, repeats content through `LoadingItems`, and uses `UnifiedSkeleton` for the visual placeholders. The detail variant deliberately fixes the paragraph repetition at three lines so that its shape remains predictable even when `items` changes the secondary column.

Convenience exports—`CardLoader`, `FormLoader`, `DetailLoader`, and `ListLoader`—pin the variant while preserving every other `ContentLoaderProps` option.

See the full prop and rendering reference in [Content Loader](content_loader.md).

### Crossfade Panels

Crossfade Panels is a keep-mounted alternative to one-at-a-time tab content. It accepts an array of `{ id, content }` panels and an optional `activeId`. Every panel is rendered into the same grid cell, so the grid row is sized by the tallest panel and the surrounding page does not shift when the active panel changes.

The component encodes several behavioral guarantees:

- The active panel is visible, opaque, and above the other layers with `z-[1]`.
- Inactive panels transition opacity and visibility, allowing the outgoing panel to remain paintable until the fade completes.
- Inactive panels are `inert`, `aria-hidden`, and pointer-event disabled, preventing keyboard, assistive-technology, hover, and click leakage.
- `motion-reduce:transition-none` respects reduced-motion preferences.
- An unknown `activeId` hides every panel while retaining the reserved stack height.
- An empty panel array returns no wrapper.
- `durationMs` controls the CSS transition duration and defaults to 300 milliseconds.

Crossfade Panels is intended for inexpensive content surfaces such as strips, media rails, and dashboard views. It does not pause child animations: because hidden panels remain mounted, consumers embedding continuously animated content must pause it using their own visibility or active-state signal.

See the full prop and invariant reference in [Crossfade Panels](crossfade_panels.md).

## Loading Flow

```mermaid
sequenceDiagram
    participant Screen as "Screen"
    participant Loader as "Content Loader"
    participant Region as "Loading Region"
    participant Skeleton as "Skeleton primitives"

    Screen->>Loader: Render with variant and loading options
    Loader->>Region: Provide label and announcement behavior
    Loader->>Skeleton: Compose title, fields, rows, and content blocks
    Skeleton-->>Region: Return themed placeholder tree
    Region-->>Screen: Expose loading UI and status semantics
    Screen->>Loader: Replace with loaded content
```

## Crossfade Transition Flow

```mermaid
flowchart LR
    State["Active id changes"] --> Match["Compare each panel id"]
    Match --> Incoming["Matching panel becomes visible and opaque"]
    Match --> Outgoing["Other panels become invisible and transparent"]
    Incoming --> Layer["Active panel receives stacking priority"]
    Outgoing --> Semantics["Inactive panels become inert and aria-hidden"]
    Layer --> Stable["Grid retains the tallest panel height"]
    Semantics --> Stable
```

## Integration Guidance

### Choosing a Loading Variant

Choose the variant based on the shape of the eventual content rather than the endpoint or request type:

- Use `card` for summary panels with labeled values and a footer.
- Use `form` for editable settings and configuration screens.
- Use `detail` for a primary content body plus metadata or side information.
- Use `list` for repeated entity rows or result collections.

Set `items` to approximate the eventual number of fields or rows when preserving page geometry matters. Set `showTitle` to `false` when the parent already owns the page heading.

### Nesting Loading Regions

A screen that already announces a loading state should pass `region={false}` to nested loaders. This avoids duplicate announcements while retaining the visual skeleton. Use a specific `label` when the loading operation is ambiguous, such as `Loading device details`.

### Choosing Keep-Mounted Crossfades

Use Crossfade Panels when switching should feel continuous and the panels are cheap enough to stay mounted. It is particularly suitable when height stability matters or when preserving panel-local state is desirable.

Use a mount-and-unmount tab-content pattern instead when hidden content is expensive, owns subscriptions that should stop, or contains animations that cannot self-pause. Crossfade Panels does not manage those lifecycles.

### Managing Active State

The component treats `activeId` as the sole visibility decision. Keep panel identifiers stable and unique, and ensure the active identifier is derived from the same source as the tab control. During a temporary state where no identifier matches, the component intentionally shows no panel rather than guessing a fallback.

## Accessibility And Motion

Content Loader exposes a loading region with a configurable announcement label. Its `region` option supports composition without repeating announcements.

Crossfade Panels removes inactive content from interaction and accessibility exposure through `inert` and `aria-hidden`, in addition to disabling pointer events. This is important because opacity alone does not remove focusable descendants or screen-reader content. The active panel is layered above inactive panels during the transition, and reduced-motion users receive an instant swap instead of the fade.

Consumers should still provide an appropriate tab control, maintain a logical focus strategy when the active panel changes, and avoid duplicate panel identifiers.

## Styling And Layout Contracts

The components rely on utility classes and shared design tokens rather than local style sheets:

- Content Loader uses `ods-border` and `ods-card` tokens for card surfaces.
- Content Loader applies responsive `content-md` and `content-lg` layout breakpoints to reflect expected content geometry.
- Crossfade Panels uses a single-cell CSS grid with `w-full` and `min-w-0` to constrain panel content.
- `className` customizes the outer Crossfade Panels stack or the inner Content Loader content wrapper.
- `panelClassName` applies additional classes consistently to every Crossfade Panels wrapper.

Custom classes should preserve the one-cell stacking contract and should not re-enable pointer events or visible semantics for inactive panels.

## Runtime And Dependency Boundaries

This module is client-rendered. Content Loader imports shared loading primitives from the UI library and the class-name helper from the common utilities. Crossfade Panels imports React types and the same class-name helper; its transition behavior is implemented with CSS classes and inline transition duration rather than a runtime animation library.

Neither component fetches data, owns application state, or defines a server API. They can therefore be reused by feature modules without coupling loading and presentation concerns to a particular backend service.

## Maintenance Considerations

When changing Content Loader, preserve the distinction between the caller-controlled `items` count and the fixed three-line detail body. Changes to skeleton dimensions can affect cumulative layout shift and visual matching against loaded screens.

When changing Crossfade Panels, preserve all four inactive-panel safeguards—visibility, opacity, inertness, and accessibility hiding—and test both an active identifier and an unknown identifier. Also verify reduced-motion behavior and a transition between panels with different heights.

For detailed prop contracts and source-level behavior, see [Content Loader](content_loader.md) and [Crossfade Panels](crossfade_panels.md).
