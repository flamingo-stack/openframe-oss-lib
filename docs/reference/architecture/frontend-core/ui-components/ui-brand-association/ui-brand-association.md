# Ui Brand Association

The Ui Brand Association module provides reusable React components for presenting related products, platforms, or services as branded cards in a responsive grid. It is part of the `frontend-core` library and is implemented by two components:

- `BrandAssociationCard`, which renders one association with an icon, title, description, and browse action.
- `BrandAssociationGrid`, which arranges association cards into two- or three-column rows with responsive borders and shared card styling.

The module is presentational. It does not fetch data, manage application state, or define the destination pages. Callers supply the association content and destination link through `BrandAssociationItem`.

## Architecture Overview

The module has a small composition-oriented architecture. `BrandAssociationGrid` owns layout concerns and delegates the rendering of each item to `BrandAssociationCard`. The card owns content presentation and selects the appropriate navigation behavior for the destination.

```mermaid
flowchart TD
    Consumer["Feature or Page"] --> Items["BrandAssociationItem[]"]
    Items --> Grid["BrandAssociationGrid"]
    Grid --> Card["BrandAssociationCard"]
    Card --> Icon["Icon element or component"]
    Card --> Button["Browse action"]
    Button --> Decision{{"Named platform?"}}
    Decision -->|"Yes"| Runtime["Shared navigation runtime"]
    Decision -->|"No"| External["External link in new tab"]
```

## Responsibilities

### Brand Association Card

`BrandAssociationCard` renders one item using the `BrandAssociationCardProps` contract. Its `item` property contains the content and navigation information, while `className` allows the parent layout to add borders or other styling.

The card renders four logical parts:

1. An icon area with a fixed `h-20 w-20` container.
2. A title limited to two lines with `line-clamp-2`.
3. A description limited to five lines with `line-clamp-5` and a fixed five-line height.
4. A browse button labelled `Browse` followed by the item’s `buttonText`.

The card uses a subgrid-oriented layout with four rows. This keeps corresponding icon, title, description, and button areas aligned when several cards appear in the same grid row, even when their text has different lengths.

### Brand Association Grid

`BrandAssociationGrid` renders an array of `BrandAssociationItem` values as one or more rows. The `columns` property accepts `2` or `3` and defaults to `2`:

- Two columns activate at the `content-md` breakpoint.
- Three columns activate at the `content-lg` breakpoint.
- Below the selected breakpoint, cards are rendered in a single column.

The grid computes the number of rows from the item count and selected column count. It renders each row independently so that border treatment can account for partial final rows. The grid adds borders between cards and rows while removing the bottom border from the final row.

## Data Contract

### Brand Association Item

`BrandAssociationItem` defines the complete input needed to render an association:

| Property | Type | Purpose |
| --- | --- | --- |
| `icon` | React component type or React element | Visual identity for the association. |
| `title` | `string` | Primary heading shown on the card. |
| `description` | `string` | Supporting copy shown below the title. |
| `buttonText` | `string` | Destination name appended to the `Browse` button label. |
| `link` | `string` | Destination URL or application route. |
| `targetPlatform` | `string`, `null`, or omitted | Optional name of a host-owned platform that should use shared runtime navigation. |

### Component Properties

`BrandAssociationCardProps` contains:

- `item`: the required `BrandAssociationItem` to display.
- `className`: an optional class-name string, defaulting to an empty string.

`BrandAssociationGridProps` contains:

- `items`: the required list of association items.
- `columns`: either `2` or `3`, defaulting to `2`.
- `className`: optional classes applied to the outer grid wrapper.
- `cardClassName`: optional classes applied to the outer card container. Its default provides the card background, border, rounded corners, zero inner padding, and overflow clipping.

## Navigation Behavior

The card has two browse-button paths:

```mermaid
flowchart TD
    Start["Render association card"] --> HasPlatform{{"targetPlatform provided?"}}
    HasPlatform -->|"Yes"| RuntimeHook["Call useNavLinkViaRuntime"]
    RuntimeHook --> RuntimeButton["Render outline Button with linkProps"]
    HasPlatform -->|"No"| PlainButton["Render outline Button with href"]
    PlainButton --> NewTab["Open destination in a new tab"]
    RuntimeButton --> ExternalIcon["Show external-link icon"]
    NewTab --> ExternalIcon
```

When `targetPlatform` is present, `BrandAssociationCard` renders the internal `PlatformBrowseButton` helper. That helper calls `useNavLinkViaRuntime` with `href` and `targetPlatform`, then passes the returned navigation properties to the shared `Button`. This allows the host application’s mounted chat runtime to apply the same navigation rule used by chat cards.

When `targetPlatform` is absent, the card passes `href` and `openInNewTab` directly to `Button`. This is the plain outside-link behavior.

Both variants use the outline button style and display the `ExternalLink` icon at `h-4 w-4` on the right side of the button. The rendered label is `Browse {buttonText}`.

## Icon Rendering

The `icon` property deliberately accepts either a ready-made React element or a component type:

- If the value is already a valid React element, the card renders it unchanged.
- Otherwise, the value is treated as a component type and rendered with `size={120}`, `color="currentColor"`, and `className="h-20 w-20"`.

This supports both preconfigured icons and reusable icon components without requiring callers to normalize their input first.

## Layout and Styling

The implementation relies on shared utility and UI primitives:

- `cn` combines conditional class names for layout and border states.
- `Button` supplies the browse action and link behavior.
- `useNavLinkViaRuntime` supplies host-aware navigation for named platforms.
- `ExternalLink` supplies the browse action icon.

`BrandAssociationGrid` keeps the responsive column classes explicit in `COLUMN_LAYOUT`. This is intentional: the Tailwind classes are present as literal source strings so the styling toolchain can discover and emit them.

The grid’s border algorithm considers three values for each card:

- Whether the card is in the final row.
- Whether the card is the final item in its row.
- Whether the card is the final item in the complete item list.

This prevents unnecessary bottom borders while retaining separators between adjacent cards and rows, including rows that contain fewer items than the selected column count.

## Rendering Flow

```mermaid
sequenceDiagram
    participant Parent as "Parent feature"
    participant Grid as "BrandAssociationGrid"
    participant Card as "BrandAssociationCard"
    participant Button as "Shared Button"
    participant Runtime as "Navigation runtime"

    Parent->>Grid: Provide items and layout options
    Grid->>Grid: Calculate rows and border classes
    Grid->>Card: Render each item with row border classes
    Card->>Card: Normalize icon element or component
    alt named platform
        Card->>Runtime: Request runtime link properties
        Runtime-->>Card: Return navigation properties
        Card->>Button: Render outline button with linkProps
    else external destination
        Card->>Button: Render outline button with href and new-tab behavior
    end
    Button-->>Parent: Render browse action
```

## Usage Considerations

- Supply stable, meaningful `title`, `description`, and `buttonText` values because the card uses the supplied strings directly.
- Keep descriptions concise enough to remain useful after the five-line clamp truncates longer copy.
- Set `targetPlatform` only when the destination belongs to another host-owned platform and the host mounts the navigation runtime expected by `useNavLinkViaRuntime`.
- Omit `targetPlatform` for ordinary external destinations so the card uses the new-tab link behavior.
- Choose `columns={3}` only when the available desktop width can accommodate the card content and browse button.
- Pass `cardClassName` when the containing surface needs a different border, background, radius, or overflow treatment.

## Component Inventory

| Component | Source module | Role |
| --- | --- | --- |
| `BrandAssociationCard` | `openframe-frontend-core/src/components/ui/brand-association-card.tsx` | Renders one branded association and its browse action. |
| `BrandAssociationCardProps` | `openframe-frontend-core/src/components/ui/brand-association-card.tsx` | Defines card input properties. |
| `BrandAssociationItem` | `openframe-frontend-core/src/components/ui/brand-association-card.tsx` | Defines association content and destination data. |
| `BrandAssociationGrid` | `openframe-frontend-core/src/components/ui/brand-association-grid.tsx` | Arranges cards into responsive rows and applies separators. |
| `BrandAssociationGridProps` | `openframe-frontend-core/src/components/ui/brand-association-grid.tsx` | Defines grid input properties. |

## Module Boundaries

Ui Brand Association is a reusable UI layer within the published `@flamingo-stack/openframe-frontend-core` package. It owns card and grid presentation but intentionally leaves the following concerns to its consumers:

- Loading or deriving association data.
- Choosing the icon and destination for each association.
- Providing the host navigation runtime for named platforms.
- Defining the destination page or route.
- Managing application state, analytics, or data fetching.

The module therefore fits best between feature-level data preparation and the application’s shared UI primitives: a feature prepares `BrandAssociationItem` values, the grid presents them, and the host controls how named-platform navigation is mounted and resolved.
