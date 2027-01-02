# Ui Info Card Row Hint Section

The Ui Info Card Row Hint Section module is a cohesive set of reusable React and TypeScript UI primitives for presenting compact operational facts. It covers four related display patterns:

- **Info Card Row** — a lead item followed by two responsive statistics.
- **Info Card** — a structured card with headings, labelled values, progress, copy actions, optional icons, and an optional footer.
- **Info Hint** — an accessible information affordance backed by the shared floating-tooltip behavior.
- **Info Row and Info Section** — compact label-and-value lines, including configurable text, assignee, status, and custom value presentations.

The components are defined in `openframe-frontend-core/src/components/ui` and are exported as part of the `@flamingo-stack/openframe-frontend-core` frontend library.

## Purpose And Scope

This module standardizes information-dense surfaces without forcing callers to rebuild layout, loading, accessibility, or responsive behavior. Its components are presentation primitives rather than data-fetching components: callers provide already-shaped data and React nodes, while the module determines how that data is laid out and how incomplete data is represented.

The module has three consistent design goals:

1. **Stable structure** — loading states preserve the eventual card or row geometry instead of replacing it with a different layout.
2. **Composable values** — values can be plain text, icons, links, interactive controls, or custom content where the component contract permits it.
3. **Responsive and accessible presentation** — layouts adapt at the content breakpoint, text is constrained, hints expose descriptions to assistive technology, and interactive controls preserve their own behavior.

## Architecture Overview

```mermaid
flowchart TD
    Caller["Feature or page caller"] --> Row["Info Card Row"]
    Caller --> Card["Info Card"]
    Caller --> Section["Info Section"]
    Caller --> Compact["Info Row"]
    Caller --> Hint["Info Hint"]
    Row --> LoadingScope["Loading Scope"]
    Card --> LoadingScope
    Section --> LoadingScope
    Row --> Skeletons["Unified Skeleton primitives"]
    Card --> Skeletons
    Section --> ValueControls["Assignee and status controls"]
    Hint --> Tooltip["Floating Tooltip"]
    Card --> Copy["Copy to Clipboard hook"]
```

The components share the repository's `cn` class composition utility and loading infrastructure. `InfoCardRow`, `InfoCard`, and `InfoSection` can read a page-level loading scope; `InfoCard` and `InfoSection` also expose component-level loading options. `InfoHint` delegates placement and hover behavior to `FloatingTooltip` instead of implementing a second tooltip system.

## Component Inventory

| Component | Source | Primary responsibility |
| --- | --- | --- |
| `InfoCardRow` | `info-card-row.tsx` | Responsive lead-and-two-stat summary row with a matching skeleton. |
| `InfoCard` | `info-card.tsx` | Structured value card with loading shape, progress, copy actions, icons, and footer. |
| `InfoHint` | `info-hint.tsx` | Small information button with hover tooltip and screen-reader description. |
| `InfoRow` | `info-row.tsx` | Minimal single-line label, leader line, and value presentation. |
| `InfoSection` | `info-section.tsx` | Bordered collection of labelled values with optional title and typed value renderers. |

## Data Flow And Rendering

```mermaid
flowchart LR
    Input["Caller data"] --> Shape["Public props and data contracts"]
    Shape --> Decision{{"Loading state?"}}
    Decision -->|"No"| Content["Render supplied values and controls"]
    Decision -->|"Yes"| Stable["Keep the same layout"]
    Stable --> Bars["Render skeleton bars or control skeletons"]
    Content --> Responsive["Apply responsive layout and truncation"]
    Bars --> Responsive
    Responsive --> Surface["Accessible UI surface"]
```

The loading behavior is intentionally local to each component:

- `InfoCardRow` treats an empty lead title inside `useLoadingScope()` as the loading signal. It preserves known statistic titles and replaces unread figures with skeleton bars.
- `InfoCard` combines its explicit `loading` prop with the loading scope when the item list is empty. Its `InfoCardSkeletonShape` controls which rows, headings, progress bar, and footer are visible while values are read.
- `InfoSection` combines its explicit `loading` prop with the loading scope, keeps labels and leader lines visible, and wraps each value in `LoadingWhen` so the selected value control can render an appropriate skeleton.
- `InfoHint` has no data-loading mode. Its content is supplied synchronously and is available both to the tooltip and to a visually hidden description.

## Info Card Row

`InfoCardRow` renders a lead section and exactly two statistic sections. The `stats` tuple is deliberately fixed at two entries so the visual contract remains predictable.

### Public Contracts

`InfoCardRowSection` contains:

- `title: string` — the statistic or lead label.
- `caption: string` — the displayed value or supporting text.
- `icon?: ReactNode` — optional visual context.

`InfoCardRowProps` contains:

- `lead: InfoCardRowSection`.
- `stats: [InfoCardRowSection, InfoCardRowSection]`.
- `className?: string`.

### Layout Behavior

The outer frame is a bordered card with rounded corners. On compact screens it stacks the lead above the statistics. At the content breakpoint it switches to a horizontal layout:

- the lead receives the main flexible region;
- the two statistic cells share the statistics region;
- the first statistic receives a divider;
- icons move from an inline position on compact screens to a trailing position at the content breakpoint.

Lead and statistic text use truncation classes, so long values do not expand the card beyond its available width. The optional lead icon is constrained to a square frame and uses object-cover behavior for images.

### Loading Behavior

When the row is inside a loading scope and `lead.title` is empty, `InfoCardRow` renders `InfoCardRowSkeleton`. The skeleton retains the same frame, cell boundaries, and responsive layout. It can preserve whether the lead has an icon and can draw known statistic titles as real text while using bars for unread captions.

## Info Card

`InfoCard` is the most configurable surface in the module. It presents a header, a list of value rows, an optional progress bar, and an optional footer inside one bordered frame.

### Data Model

`InfoCardData` supports:

- optional `title`, `subtitle`, and `icon`;
- `items`, where each item has an optional label, a string or string-array value, optional copy support, and an optional icon;
- optional progress data with a value, warning and critical thresholds, and an `inverted` mode for metrics where higher values are favorable;
- optional footer data.

String-array values expand into multiple visual rows. The item label is shown on the first row and omitted on subsequent rows, which keeps grouped values readable without repeating the label.

`InfoCardFooterData` supports a leading icon, text, trailing logo, and an optional external link. If no link label is supplied, the component derives one by removing the `http://` or `https://` protocol from the URL.

### Value Rows And Actions

Each loaded value row contains a label area, a divider, and a constrained value area. Values can include:

- selectable text;
- an optional trailing icon;
- a copy button when `copyable` is true;
- a success check icon after a successful copy.

The copy button uses the shared `useCopyToClipboard` hook and supplies an accessible label based on the item label and value position. The value is also exposed as a title attribute so truncated text remains inspectable.

### Progress And Footer

Progress rendering is controlled by the data in the loaded state or by `skeleton.progress` in the loading state. The component passes thresholds and inversion semantics to the shared `ProgressBar`.

A loaded footer is separated from the content by a border. A loading footer keeps the footer region and renders a text skeleton, allowing cards with attribution or external-resource information to retain their final height.

### Loading Shape

`InfoCardSkeletonShape` describes the information that is already known while the card's values are being read:

- `rows` may be a count or an array of known labels;
- `unlabelledRows` controls whether counted rows include label bars;
- `title` and `subtitle` may be absent, real strings, or skeleton bars;
- `progress` controls whether a progress skeleton is reserved;
- `footer` may be omitted, represented by a skeleton, or supplied as real footer data;
- `icon` remains static beside the title or subtitle.

This shape lets a caller preserve static copy while drawing bars only for values that are not available yet. The card marks its loading surface as hidden from assistive technology through `aria-hidden`, preventing placeholder text from being announced as real content.

## Info Hint

`InfoHint` is a small, consistent explanation affordance for dense configuration and operational vocabulary. It accepts:

- `children: ReactNode` — the definition or explanatory content;
- `label?: string` — used to create an accessible label such as `About retention`;
- `side?: 'top' | 'right' | 'bottom' | 'left'` — tooltip placement, defaulting to `top`;
- `className?: string`.

The component uses the shared `FloatingTooltip` for hover, dismissal, portal, and placement behavior. Its trigger is a transparent inline icon button with a compact target. Clicking the trigger stops propagation so a hint nested in an interactive row does not activate the parent row.

Because the tooltip is hover-oriented, `InfoHint` also creates a stable ID with `useId` and renders the same content in visually hidden text referenced by `aria-describedby`. This gives keyboard and assistive-technology users access to the explanation without depending on hover.

## Info Row

`InfoRow` is the smallest primitive in the module. It accepts `label`, `value`, and an optional `icon`, then renders a single full-width line:

1. a truncating label;
2. a flexible one-pixel leader line;
3. a truncating value with optional trailing icon.

It has no loading state, interaction model, or card frame. Use it when the caller already owns the surrounding section and needs only a consistent label-to-value line.

## Info Section

`InfoSection` groups multiple labelled rows inside a bordered card and optionally places a title above it. Every row has a stable `id`, a label, and a discriminated value object.

### Value Variants

`InfoSectionValue` supports four presentation families:

- **Text** — plain text with optional leading icon, trailing avatar, click action, or link. Links can be forced into a new tab and receive an external-navigation arrow.
- **Assignee** — an inline `AssigneeDropdown`, defaulting to its compact variant when the caller does not provide one.
- **Status** — a `TicketStatusTag`, including its supported status interaction and appearance.
- **Custom** — arbitrary React content supplied by the caller.

Text values can provide `imageSrc`, `imageFallback`, and `imageVariant` for an inline avatar. An `href` takes precedence over `onClick`, preserving ordinary link behavior such as opening a link in a new tab through browser gestures.

### Loading Behavior

The section keeps its title, labels, leader lines, and card geometry while values are loading. `LoadingWhen` establishes the loading context around each value. Text and primitive custom values become text-line skeletons, while controls such as assignee and status values can render their own control-specific loading presentation.

This approach avoids replacing an interactive value with an unrelated generic placeholder and keeps the value box in the same position before and after loading.

## Shared Dependencies And Boundaries

The module relies on adjacent frontend-core primitives rather than duplicating platform behavior:

- `cn` combines conditional class names.
- `useLoadingScope`, `LoadingWhen`, and `loadingItemProps` coordinate page-level and component-level loading semantics.
- `TextLineSkeleton` and `UnifiedSkeleton` draw the stable placeholder geometry.
- `FloatingTooltip` owns tooltip interaction and placement.
- `useCopyToClipboard` owns copy state and feedback.
- `ProgressBar` owns threshold-based progress presentation.
- `AssigneeDropdown` and `TicketStatusTag` provide specialized inline controls.
- `Button`, `Link`, `SquareAvatar`, and generated icons provide shared interaction and visual language.

The module does not fetch data, manage server state, or define business-domain values. Those responsibilities remain with feature modules and callers, which transform domain data into the public contracts described above.

## Usage Guidance

Choose the narrowest component that matches the surface:

- Use `InfoCardRow` for a dashboard-style lead plus two headline figures.
- Use `InfoCard` for a self-contained card with multiple values, copy actions, progress, or attribution.
- Use `InfoHint` beside a label or control when a concise definition improves configuration clarity.
- Use `InfoRow` for one label-and-value line inside an existing layout.
- Use `InfoSection` for a group of related entity details, especially when values may be links, assignee controls, statuses, or custom content.

For loading states, supply as much static information as is already known. Known labels, titles, icons, and footer copy should remain real; only unread values should become skeletons. Avoid using a generic page-level spinner in place of these components because the module's loading contracts are designed to preserve layout and reduce visual shift.

## Accessibility And Responsive Considerations

- Text values are truncated rather than allowed to force horizontal overflow.
- Loading surfaces use `aria-hidden` where placeholder content should not be announced.
- `InfoHint` supplies an accessible name and a non-hover description through `aria-describedby`.
- Hint activation stops event propagation when nested inside another interactive surface.
- Footer links opened in a new tab include `noopener noreferrer`.
- Interactive text values use the shared button or link primitives, preserving expected keyboard and browser behaviors.
- Statistic icons have separate compact and content-breakpoint placements so they remain visible without crowding small screens.

## Source Map

The module's public contracts and implementations are located in:

- `openframe-frontend-core/src/components/ui/info-card-row.tsx`
- `openframe-frontend-core/src/components/ui/info-card.tsx`
- `openframe-frontend-core/src/components/ui/info-hint.tsx`
- `openframe-frontend-core/src/components/ui/info-row.tsx`
- `openframe-frontend-core/src/components/ui/info-section.tsx`

These files are part of the published `@flamingo-stack/openframe-frontend-core` artifact at version `0.0.108` in this repository's ecosystem metadata.
