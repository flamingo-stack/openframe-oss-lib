# Feature List

The Feature List sub-module implements the content presentation half of the Ui Feature List Field module. It exposes typed item data and a configurable `FeatureList` component for feature summaries, process steps, timed demonstrations, and loading states.

## Source Components

The implementation is in `openframe-frontend-core/src/components/ui/feature-list.tsx` and defines:

- `FeatureListItemData` — an item with an optional `icon`, required `title`, and required `description`.
- `FeatureListProps` — the public configuration contract.
- `FeatureList` — the boxed, numbered, and loading-aware renderer.
- `FEATURE_LIST_SKELETON_COUNT` — the default skeleton row count of three.

## Presentation Variants

### Boxed Variant

`boxed` is the default. It renders a single bordered and rounded container with one row per item. Each row contains an icon box sized by `iconBoxSize`, followed by a flexible title and description column. All rows except the last receive a divider.

The `icon` value is rendered as supplied. The component does not provide a fallback icon, so callers that need consistent visual weight should provide one or reserve the same space through `iconBoxSize`.

### Numbered Variant

`numbered` renders an ordered list of open rows through `NumberedStep`. The displayed marker is one-based (`index + 1`), while selection and `activeIndex` use zero-based indexes.

When `activeIndex` is a number, only the matching row is current. The row receives `aria-current="step"`, and `NumberedStep` receives the current state and optional `accent`. If `activeIndex` is omitted, all steps are presented equally.

When `onSelect` is supplied, every step is wrapped in the shared transparent `Button` with full-width and keyboard behavior. The callback receives the selected row's zero-based index. Without the callback, the same rows remain read-only.

## Loading Behavior

The component reads `useLoadingScope`. It renders a skeleton only when both conditions are true:

1. The loading scope is active.
2. `items` is empty.

This avoids replacing explicitly supplied content with a skeleton. `skeletonCount` controls the number of placeholder rows and defaults to `FEATURE_LIST_SKELETON_COUNT`.

Boxed skeleton rows preserve the production layout with an icon-frame skeleton and separate title and description bars. Numbered skeleton rows preserve the numbered layout through `NumberedStep`'s loading mode. Both skeleton containers use `aria-hidden` because they are visual placeholders rather than content for assistive technology.

## Rendering Flow

```mermaid
flowchart TD
    Input["FeatureList props"] --> LoadingCheck{{"Loading scope active and items empty?"}}
    LoadingCheck -->|"Yes"| Skeleton["Render variant-matched skeleton"]
    LoadingCheck -->|"No"| VariantCheck{{"Variant is numbered?"}}
    VariantCheck -->|"Yes"| Ordered["Render ordered list"]
    VariantCheck -->|"No"| Boxed["Render bordered boxed list"]
    Ordered --> Current["Apply active step state"]
    Current --> Selectable{{"onSelect supplied?"}}
    Selectable -->|"Yes"| Interactive["Wrap each step in transparent button"]
    Selectable -->|"No"| ReadOnly["Render read-only step"]
```

## Styling and Composition

The component composes shared UI primitives rather than duplicating their behavior:

- `NumberedStep` renders numbered process-step visuals and loading rows.
- `Button` supplies focus and keyboard semantics for selectable steps.
- `UnifiedSkeleton` renders boxed icon placeholders.
- `TextLineSkeleton` renders title and description placeholders.
- `useLoadingScope` determines whether an empty list represents an in-progress read.
- `cn` combines classes for boxed skeleton rows.

The list-level `className` is appended to the variant's base layout class. For numbered lists, the class is applied to the `ol`; for boxed lists, it is applied to the outer `div`.

## Usage Contract

Use boxed lists for independent feature descriptions where each row has an icon. Use numbered lists for ordered procedures or a companion demo whose current step needs emphasis. Keep `activeIndex` and `onSelect` indexes zero-based, and supply `accent` only when the current step should use a context-specific color.
