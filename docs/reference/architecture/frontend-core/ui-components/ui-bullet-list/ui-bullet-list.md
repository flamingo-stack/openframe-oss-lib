# Ui Bullet List

The Ui Bullet List module provides a small, reusable React presentation component for rendering vertically stacked text items with configurable bullets, spacing, and CSS class names. It accepts both plain strings and identified item objects, making it suitable for static feature summaries, onboarding content, explanatory lists, and other UI surfaces that need consistent bullet treatment.

The implementation is provided by the OpenFrame frontend core package in [`bullet-list.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/bullet-list.tsx).

## Purpose and Scope

Ui Bullet List is intentionally focused on presentation:

- Converts string items and structured items into one internal shape.
- Renders each item with a configurable icon and text block.
- Applies consistent vertical spacing through named size presets.
- Exposes class-name overrides for the container, item row, and text.
- Preserves a stable key when an item supplies an identifier, while retaining index-based fallback behavior for anonymous items.

It does not fetch data, manage selection state, paginate content, or interpret item text as markup. Consumers provide the completed item collection and decide how the surrounding content is laid out.

## Architecture Overview

Ui Bullet List has two public TypeScript interfaces and one rendering function. The rendering function depends on the generated circle-dash icon by default, but consumers can inject another icon component through the props.

```mermaid
flowchart TD
    Consumer["React Consumer"] --> Props["BulletListProps"]
    Props --> Normalize["Normalize Items"]
    Normalize --> Rows["Render Item Rows"]
    Rows --> Icon["Bullet Icon"]
    Rows --> Text["Text Paragraph"]
    Props --> Spacing["Spacing Preset"]
    Spacing --> Container["List Container"]
    Icon --> DefaultIcon["Shape Circle Dash Classic Icon"]
```

### Component Relationships

| Component | Responsibility |
| --- | --- |
| `BulletListItem` | Describes a structured item with required text and an optional identifier. |
| `BulletListProps` | Defines the list data, visual customization, and layout options accepted by the component. |
| `BulletList` | Normalizes input items and renders the list container, rows, icons, and text. |
| `ShapeCircleDashClassicIcon` | Supplies the default bullet visual when no custom icon is provided. |

## Public API

### Bullet List Item

`BulletListItem` is the structured item form:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `text` | `string` | Yes | Text rendered in the item paragraph. |
| `id` | `string` | No | Identifier used as the React key when present. |

The component also accepts a plain `string` for every item. A string is converted internally to an object with its text and no identifier.

### Bullet List Props

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `items` | `string[] \| BulletListItem[]` | Required | Items to render. The collection should use one supported item shape consistently. |
| `bulletColor` | `string` | `var(--color-text-primary)` | Color passed to the bullet icon. |
| `bulletIcon` | `React.ComponentType<{ size?: number; color?: string; className?: string }>` | `ShapeCircleDashClassicIcon` | Icon component rendered before each item. |
| `bulletSize` | `number` | `16` | Size passed to the bullet icon. |
| `textClassName` | `string` | `text-h4 text-ods-text-primary` | Classes applied to each item paragraph. |
| `itemClassName` | `string` | `flex items-start gap-3` | Classes applied to each item row. |
| `containerClassName` | `string` | Empty string | Additional classes applied to the list container. |
| `spacing` | `'sm' \| 'md' \| 'lg'` | `'md'` | Vertical gap preset between rows. |

The custom icon type is deliberately narrow. An injected icon only needs to support optional `size`, `color`, and `className` properties, so callers can adapt compatible icon components without changing the list implementation.

## Rendering and Data Flow

The component performs a short, deterministic transformation before rendering:

```mermaid
sequenceDiagram
    participant Consumer as "Consumer"
    participant List as "BulletList"
    participant Normalizer as "Item Normalizer"
    participant React as "React Renderer"
    Consumer->>List: "Pass items and visual props"
    List->>Normalizer: "Map strings to item objects"
    Normalizer-->>List: "Return normalized items"
    List->>React: "Render container with spacing class"
    loop "For each normalized item"
        List->>React: "Render row, icon wrapper, and paragraph"
    end
    React-->>Consumer: "Display vertical bullet list"
```

### Normalization

Each value in `items` is inspected with a type check:

- A string becomes an object containing `text` and an undefined identifier.
- A `BulletListItem` passes through unchanged.

Normalization allows the rendering loop to use the same `item.text` and `item.id` access pattern for both supported input forms. An empty array produces an empty container with the selected spacing class and no rows.

### Row Rendering

Every normalized item produces the following visual structure:

1. A row using `itemClassName`.
2. A non-shrinking icon wrapper with a small top offset for alignment.
3. The selected bullet icon, receiving `bulletSize` and `bulletColor`.
4. A paragraph containing the item text and using `textClassName`.

The default row layout aligns the icon and text at the start and separates them with a gap. Longer text naturally wraps within the paragraph while the icon remains in its own non-shrinking column.

```mermaid
flowchart LR
    Item["Normalized Item"] --> Row["Flex Item Row"]
    Row --> Wrapper["Icon Wrapper"]
    Wrapper --> Bullet["Configured Bullet Icon"]
    Row --> Paragraph["Text Paragraph"]
    Bullet --> Visual["Bullet Color and Size"]
    Paragraph --> Content["Item Text"]
```

## Spacing Behavior

The `spacing` prop maps semantic names to utility classes:

| Spacing | Applied class | Meaning |
| --- | --- | --- |
| `sm` | `space-y-2` | Compact vertical separation. |
| `md` | `space-y-3` | Default separation for general-purpose lists. |
| `lg` | `space-y-4` | More generous separation for prominent content. |

The selected spacing class is applied to the outer container. Custom container classes are appended after the preset, allowing callers to add layout or visual behavior. Consumers should avoid supplying a conflicting vertical-spacing class unless they intentionally want to override the preset through their CSS utility precedence rules.

## Customization Model

Ui Bullet List separates customization into three layers:

```mermaid
flowchart TD
    Data["List Data"] --> ContentLayer["Text Content"]
    IconOptions["Bullet Color, Icon, and Size"] --> IconLayer["Bullet Presentation"]
    ClassOptions["Container, Item, and Text Classes"] --> LayoutLayer["Layout and Typography"]
    ContentLayer --> Result["Rendered Ui Bullet List"]
    IconLayer --> Result
    LayoutLayer --> Result
```

### Bullet Customization

- Use `bulletColor` to align the bullet with a theme token or a contextual accent.
- Use `bulletSize` to scale the icon relative to the text.
- Use `bulletIcon` when the default circle-dash treatment does not match the surrounding design.
- A custom icon receives the same size and color values for every row, ensuring consistent treatment across the list.

### Class Customization

- Use `textClassName` to change typography or text color.
- Use `itemClassName` to change row alignment, gap, or responsive behavior.
- Use `containerClassName` to add width, margin, padding, or other container-level styles.

The component does not merge or conditionally compose class names beyond concatenating the spacing class and `containerClassName`. A supplied class string should therefore be complete and compatible with the consuming application's styling conventions.

## Usage Patterns

### Plain String Items

Plain strings are the simplest option when items do not need stable identifiers.

```tsx
import { BulletList } from './bullet-list';

export function SupportSummary() {
  return (
    <BulletList
      items={[
        'Monitor device health from one workspace.',
        'Review recent activity and operational status.',
        'Share clear next steps with the customer.',
      ]}
    />
  );
}
```

### Identified Items

Use structured items when values have durable identifiers or when the list is assembled from records.

```tsx
import { BulletList, type BulletListItem } from './bullet-list';

const benefits: BulletListItem[] = [
  { id: 'visibility', text: 'Centralize operational visibility.' },
  { id: 'automation', text: 'Reduce repetitive technician work.' },
  { id: 'communication', text: 'Keep stakeholders informed.' },
];

export function BenefitsSummary() {
  return <BulletList items={benefits} spacing="lg" />;
}
```

### Custom Bullet Presentation

A compatible icon component can be supplied when a different visual language is required.

```tsx
import { BulletList } from './bullet-list';
import { CheckIcon } from '../icons-v2-generated/design/check-icon';

export function CompletionList() {
  return (
    <BulletList
      items={['Connected account', 'Verified permissions', 'Ready for onboarding']}
      bulletIcon={CheckIcon}
      bulletColor="var(--color-success)"
      bulletSize={18}
      textClassName="text-body text-ods-text-primary"
      spacing="sm"
    />
  );
}
```

## Accessibility and Content Considerations

The component uses generic container, row, icon-wrapper, and paragraph elements. It does not add list semantics, labels, or interactive behavior itself. Consumers should consider the surrounding context:

- Use a semantic list wrapper or an appropriate accessible label when the bullets represent a meaningful list of content.
- Keep item text concise enough to scan, while allowing wrapping for longer explanations.
- Ensure custom bullet colors maintain sufficient contrast against the background.
- Do not rely on the icon alone to convey meaning; the text should communicate the item content.
- If items become interactive, use a component designed for interactive content rather than adding click behavior to this presentational component without corresponding keyboard and focus handling.

## Stable Keys and Item Identity

For structured items, `id` is used as the React key. For string items and structured items without an identifier, the component falls back to the array index. Stable identifiers are preferred when the collection can be reordered, inserted into, or updated over time because they help React preserve row identity across renders.

The component does not enforce identifier uniqueness. Callers are responsible for ensuring that IDs are unique within one rendered list.

## Runtime and Styling Behavior

- The module is marked as a client component with the `use client` directive.
- Rendering is synchronous and has no asynchronous effects.
- The input array is mapped on every render to produce the normalized collection.
- The component has no internal state, event handlers, subscriptions, or external data dependencies.
- The default icon is imported from the generated design icon set.
- The default text styling uses OpenFrame design-system utility classes and a theme color token.

## Process Flow

```mermaid
flowchart TD
    Start["Receive Props"] --> Validate["Use Supported Item Shapes"]
    Validate --> Normalize["Normalize Strings and Objects"]
    Normalize --> SelectSpacing["Select Spacing Class"]
    SelectSpacing --> MapRows["Map Normalized Items"]
    MapRows --> SelectIcon["Select Default or Custom Icon"]
    SelectIcon --> RenderRow["Render Icon and Text Row"]
    RenderRow --> MoreItems{{"More Items?"}}
    MoreItems -->|"Yes"| MapRows
    MoreItems -->|"No"| Complete["Return Rendered Container"]
```

## Design Constraints

Ui Bullet List is best suited to short, display-oriented collections. It should not be treated as a general-purpose data grid or content parser. In particular:

- It does not sanitize or transform text.
- It does not render Markdown or rich text.
- It does not provide virtualization for large collections.
- It does not expose per-item icon, color, or class overrides.
- It does not provide an empty-state message; the parent decides what to show when `items` is empty.
- It does not validate runtime prop values beyond the TypeScript contract.

## Maintenance Notes

When extending this module, preserve the distinction between data normalization and presentation. New input forms should be normalized before the rendering loop, while visual changes should remain expressible through props or class-name customization. Changes to the default icon, typography, spacing map, or theme tokens can affect every consumer of the shared frontend component and should be reviewed as design-system changes.

The current implementation surface consists of:

- `BulletListItem`
- `BulletListProps`
- `BulletList`
- The internal `spacingMap`

No child documentation module is defined for Ui Bullet List in the supplied module tree.
