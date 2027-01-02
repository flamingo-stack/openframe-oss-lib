# Ui Source Stacked Status Step

The Ui Source Stacked Status Step module is a focused set of reusable React and TypeScript UI primitives from `openframe-frontend-core`. It combines source attribution, stacked information panels, status presentation, and step navigation into composable building blocks for dashboards, detail views, research-backed content, feeds, chat surfaces, and carousels.

The module contains eight public component contracts:

- `SourceRef` and `SourceTooltipProps` describe research citations and the source tooltip trigger.
- `PanelColumn`, `PanelRow`, and `StackedRowsPanelProps` describe responsive, loading-aware stacked cards.
- `StatusBadgeProps` describes compact status and generation badges.
- `StatusIndicatorProps` describes a linked or standalone dot-and-label status indicator.
- `StatusLineProps` describes one-line progress and outcome text.
- `StepArrowButtonProps` describes previous and next step controls.

The implementation is intentionally presentation-oriented. It does not fetch data, own domain state, or define a backend protocol. Callers supply source records, rows, labels, statuses, links, and loading signals; the components apply OpenFrame Design System styling, accessibility attributes, responsive behavior, and loading placeholders.

## Architecture Overview

The module is organized around four presentation concerns that share the same design-system and loading conventions.

```mermaid
flowchart TD
    Consumer["Feature or Page"] --> Attribution["Source Attribution"]
    Consumer --> Panel["Stacked Rows Panel"]
    Consumer --> Status["Status Presentation"]
    Consumer --> Navigation["Step Navigation"]

    Attribution --> SourceTooltip["SourceTooltip"]
    Panel --> StackedRowsPanel["StackedRowsPanel"]
    Status --> StatusBadge["StatusBadge"]
    Status --> StatusIndicator["StatusIndicator"]
    Status --> StatusLine["StatusLine"]
    Navigation --> StepArrowButton["StepArrowButton"]

    SourceTooltip --> FloatingTooltip["FloatingTooltip"]
    SourceTooltip --> Button["Button and Link"]
    StackedRowsPanel --> LoadingScope["Loading Scope"]
    StackedRowsPanel --> FadePreview["Fade Preview"]
    StatusBadge --> LoadingScope
    StatusIndicator --> LoadingScope
    StackedRowsPanel --> DesignTokens["ODS Tokens and Utilities"]
    StatusBadge --> DesignTokens
    StatusIndicator --> DesignTokens
    StatusLine --> DesignTokens
    StepArrowButton --> Button
```

### Module Boundaries

| Area | Public contracts | Primary responsibility |
| --- | --- | --- |
| Source attribution | `SourceRef`, `SourceTooltipProps` | Expose cited figures, source links, location details, and explanatory notes. |
| Information panels | `PanelColumn`, `PanelRow`, `StackedRowsPanelProps` | Render bordered cards with full-width rows, multi-column rows, arbitrary nested content, previews, and skeleton states. |
| Status presentation | `StatusBadgeProps`, `StatusIndicatorProps`, `StatusLineProps` | Communicate categorical, operational, and lifecycle status using text, icons, color, and loading placeholders. |
| Step navigation | `StepArrowButtonProps` | Provide consistent previous and next controls for slide or step sequences. |

## Component Interactions

The components are independent at the public API level, but they are designed to compose in a common detail or dashboard surface. A panel can place a badge, indicator, source trigger, or navigation action inside a row's custom `content`. Status components can link to a deeper view when the caller supplies an `href`.

```mermaid
flowchart LR
    DetailView["Detail View"] --> Panel["StackedRowsPanel"]
    Panel --> Row["PanelRow"]
    Row --> Column["PanelColumn"]
    Column --> Badge["StatusBadge"]
    Column --> Indicator["StatusIndicator"]
    Column --> Source["SourceTooltip"]
    DetailView --> Line["StatusLine"]
    DetailView --> Steps["StepArrowButton"]
    Steps --> Previous["Previous Step"]
    Steps --> Next["Next Step"]
```

## Source Attribution

`SourceTooltip` renders an inline information icon that opens the first source immediately when clicked and exposes all sources in a tooltip. The tooltip supports an optional introductory sentence, one row per source, an optional research-location line for each source, and an optional note below the rows.

### `SourceRef`

A `SourceRef` represents one cited figure:

- `value` is the figure being supported, such as a formatted amount or percentage.
- `label` is the compact publication or source name.
- `where` identifies the precise report, table, figure, or column location and is rendered as fine print.
- `href` is the external source URL.

The `href` is also used as the React key for source rows, so each source should have a stable, unique URL within the tooltip.

### `SourceTooltipProps`

The `SourceTooltip` contract accepts:

- `sources`, which is the required source list.
- `intro` and `note`, both optional `ReactNode` values.
- `iconClassName`, which lets the host control the inline information icon's size and color.
- `triggerAnchorProps`, which forwards anchor attributes and supports custom `data-*` attributes for host click-interception behavior.

Source rows open in a new tab with `noopener noreferrer`. The trigger is rendered inline through the tooltip's span mode so it can sit inside prose, a value line, or a financial figure without changing layout semantics.

```tsx
<SourceTooltip
  intro="The estimate combines the two reported segments."
  sources={[
    {
      value: "$121.2B",
      label: "Market Research Report",
      where: "2025 edition, table 4, total addressable market column",
      href: researchHref,
    },
  ]}
  note="Figures represent the covered segment only."
  iconClassName="h-4 w-4 text-ods-text-secondary"
/>
```

## Stacked Information Panels

`StackedRowsPanel` renders a single bordered card whose rows are either one full-width cell, several responsive columns, or arbitrary content such as a nested table. The container owns border radius and clipping, which keeps the first and last rows aligned with the card corners without requiring row-specific corner logic.

### Row And Column Model

A `PanelRow` has a stable `id` and one of two content forms:

- `columns` renders structured cells. One column becomes a padded full-width title-and-caption row; multiple columns become a horizontally distributed row.
- `content` renders arbitrary React content edge to edge and takes precedence over `columns`.

A `PanelColumn` can provide:

- `value` and `label` for the standard value-over-caption layout.
- `content` for custom content such as a badge, avatar, button, or tag. Custom content takes precedence over `value` and `label`.
- `icon` before the value or `leadingIcon` before the entire value-and-label stack.
- `href` to make the value an external link.
- `wrap` to preserve full names and sentences instead of truncating them.
- `width` for a caller-supplied Tailwind width class.
- `align` with `left`, `center`, or `right`.
- `hideAt` with `md`, `lg`, or `xl` for responsive column hiding.

### Loading And Preview Behavior

The panel has two complementary loading modes:

1. Explicit loading: `loading` forces the panel to draw skeleton rows and ignores the loaded `rows` for the rendered shape.
2. Loading scope: when a surrounding loading scope is active and `rows` is empty, the panel automatically draws its skeleton form.

The skeleton shape is controlled by `skeleton.columns`, `skeleton.labels`, and `skeleton.rows`. The number of loading rows follows this precedence:

1. `loadingRows`
2. `previewRows`
3. `skeleton.rows`
4. The default of three rows

When `previewRows` is supplied, the same `FadePreview` behavior wraps both loaded and loading forms. This allows the measured loading height to remain consistent with the loaded card and exposes a “show more” interaction for longer lists. `listItems` adds `data-loading-item` markers to each row so list-loading infrastructure can identify them.

```tsx
<StackedRowsPanel
  title="Device Status"
  rows={[
    {
      id: "primary-device",
      columns: [
        { key: "name", value: "Office Laptop", label: "Device", wrap: true },
        { key: "status", content: <StatusBadge text="Healthy" colorScheme="success" /> },
        { key: "last-seen", value: "2 min ago", label: "Last seen", align: "right" },
      ],
    },
  ]}
  skeleton={{ columns: 3, labels: true }}
  loadingRows={3}
  previewRows={5}
/>
```

### Panel Rendering Flow

```mermaid
flowchart TD
    Start["Receive rows and options"] --> Scope["Read loading scope"]
    Scope --> Decision{{"Loading requested or empty in loading scope?"}}
    Decision -->|"Yes"| Skeleton["Build skeleton rows"]
    Decision -->|"No"| Loaded["Build loaded rows"]
    Skeleton --> Preview["Apply optional FadePreview"]
    Loaded --> Preview
    Preview --> Frame["Render optional title and card"]
    Frame --> Output["Stacked panel"]
```

## Status Presentation

The module separates status semantics by visual context rather than forcing one universal status component.

### `StatusBadge`

`StatusBadge` is a one-line, width-to-content chip with truncation and a title tooltip for the full text. It supports:

- `variant`: `card` for standalone badges or `button` for dense inline stamps.
- `colorScheme`: solid, soft, warning, error, success, accent, and border-only token-backed schemes.
- `icon`: an optional glyph so meaning is not conveyed by color alone.
- `loading`: an explicit loading override.
- `staticText`: prevents an active loading scope from replacing written copy with a skeleton.
- `gen`: generation mode, which uses constant accent-colored text and a progressively lighter accent background. It overrides `colorScheme` and preserves the supplied generation label casing.

The exported helpers `genBadgeBgOpacity` and `generationTierFromLabel` centralize generation badge behavior. The latter maps labels such as `Gen1`, `Gen1.5`, and `Gen2` to whole-number tiers.

### `StatusIndicator`

`StatusIndicator` renders a small colored dot and an `h6` label for `success`, `pending`, `error`, or `missing`. `missing` intentionally uses the warning palette. If `href` is provided, the entire indicator becomes an external link that opens in a new tab. Within a loading scope, it becomes a circular-dot and text-bar skeleton.

### `StatusLine`

`StatusLine` is a compact, non-pill status sentence for feeds and chat threads. Its tones are:

- `working`: animated cyan dot.
- `waiting`: warning-colored text for work requiring a person.
- `success`: success check icon.
- `error`: error x icon.
- `muted`: secondary text for an ended state without a result.

The component keeps labels on one line and reserves the stronger icon treatment for success and error outcomes.

```mermaid
flowchart LR
    State["Application State"] --> Badge["StatusBadge"]
    State --> Indicator["StatusIndicator"]
    State --> Line["StatusLine"]
    Badge --> Chip["Categorical or Generation Chip"]
    Indicator --> Dot["Linked Dot and Label"]
    Line --> Lifecycle["Working, Waiting, or Outcome Text"]
```

## Step Navigation

`StepArrowButton` standardizes previous and next controls for slides, decks, carousels, and other sequential experiences. It delegates sizing, focus treatment, and button styling to the shared `Button` component with the `stepper` variant, then selects the matching left or right chevron.

Required usage details:

- `direction` must be `previous` or `next`.
- An accessible `aria-label` is required because the control is glyph-only.
- `type` defaults to `button` to avoid accidental form submission.
- `glyph` can replace the chevron for an alternate action such as skipping to the end.
- Remaining button attributes, including `disabled`, event handlers, and ref support, are forwarded.

```tsx
<div className="flex items-center gap-2">
  <StepArrowButton direction="previous" aria-label="Previous step" onClick={goPrevious} />
  <StepArrowButton direction="next" aria-label="Next step" onClick={goNext} />
</div>
```

## Accessibility And Interaction Contracts

- External source and value links open in a new tab and include a reverse-tabnabbing protection value.
- The source tooltip trigger has the accessible name `Source research`.
- Step controls require explicit accessible labels because they contain no visible text.
- Loading skeletons use `aria-hidden` where the placeholder should not be announced as content.
- Status components pair color with text, icons, or shape so status is not communicated by color alone.
- `StatusBadge` exposes its complete text through the native `title` attribute when truncation occurs.
- Stable `id`, `key`, and `href` values should be supplied by callers to preserve React reconciliation and tooltip row identity.

## Styling And Dependency Conventions

The implementation relies on existing `openframe-frontend-core` primitives rather than introducing local design-system implementations:

- ODS typography, border, surface, semantic color, and spacing tokens are applied through utility classes.
- `cn` merges conditional class names.
- `Button` supplies shared control behavior for source rows and step arrows.
- `FloatingTooltip` owns tooltip positioning and safe pointer travel.
- `next-link` provides the repository's link abstraction.
- `useLoadingScope`, `LoadingItems`, `loadingItemProps`, `TextLineSkeleton`, and `UnifiedSkeleton` coordinate loading layouts.
- `FadePreview` handles collapsed previews and “show more” behavior.
- Generated check, x, and chevron icons supply consistent status and navigation glyphs.

These components should therefore be extended by composing existing props and primitives. A new status color, skeleton shape, or navigation control should not bypass the shared ODS tokens or duplicate the existing component contracts.

## Source Files

The module's implementation files are:

- `openframe-frontend-core/src/components/ui/source-tooltip.tsx`
- `openframe-frontend-core/src/components/ui/stacked-rows-panel.tsx`
- `openframe-frontend-core/src/components/ui/status-badge.tsx`
- `openframe-frontend-core/src/components/ui/status-indicator.tsx`
- `openframe-frontend-core/src/components/ui/status-line.tsx`
- `openframe-frontend-core/src/components/ui/step-arrow-button.tsx`

Together they publish the contracts documented here through the `openframe-frontend-core` artifact. The artifact is consumed by the OpenFrame OSS Frontend, where these primitives can be assembled into product-specific surfaces without moving page or domain logic into the library.
