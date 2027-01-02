# Video Ratio Tabs

The Video Ratio Tabs module provides shared aspect-ratio primitives for video surfaces in the OpenFrame frontend library. It defines the canonical Vizard ratio vocabulary, classifies video teasers into portrait, square, and landscape groups, and renders grouped content through responsive tabs when more than one ratio is present.

The module is intentionally presentation-oriented and does not fetch media, persist state, or calculate video metadata asynchronously. Callers provide already-available items, counts, and render functions; the module supplies consistent classification, layout, and tab behavior.

## Module Scope

Video Ratio Tabs is implemented in the frontend-core package at [`src/components/features/video-ratio-tabs.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-ratio-tabs.tsx).

Its design has two related responsibilities:

- **Classification:** Convert Vizard ratio strings or dimensions into a narrow `VizardAspectRatio` value and then into a `RatioCategory`.
- **Presentation:** Group content and render one or more ratio-specific views with shared tab styling and responsive grid classes.

The module is the source of truth for ratio primitives shared by administrative video editors and video strips. The source comments identify `RatioTabs` and `RATIO_GRID_CLASS` as administrative-editor primitives, while video strips consume the ratio detection and CSS aspect-ratio mapping helpers.

## Architectural Position

Video Ratio Tabs sits between video-domain data and feature-level UI components. It depends on the shared `VideoTeaser` type and the library tab primitives, but it does not depend on a data service or a video player.

```mermaid
flowchart LR
    VideoData["Video teaser data"] --> RatioType["VideoTeaserWithRatio"]
    RatioType --> Detect["detectAspectRatio"]
    Dimensions["Width and height fallback"] --> Detect
    Detect --> Group["groupByAspectRatio"]
    Group --> Category["RatioCategory buckets"]
    Category --> Tabs["RatioTabs"]
    Category --> Layout["RATIO_GRID_CLASS and RATIO_TO_CSS_ASPECT"]
    Tabs --> Admin["Administrative video surfaces"]
    Layout --> Strip["Video strip and grid surfaces"]
    Tabs --> UiTabs["Shared Tabs primitives"]
```

### Dependencies

| Dependency | Role | Direction |
| --- | --- | --- |
| `VideoTeaser` from `types/video-processing` | Supplies the persisted video-teaser shape extended by `VideoTeaserWithRatio` | Imported type |
| `Tabs`, `TabsList`, `TabsTrigger`, and `TabsContent` from `ui/tabs` | Supplies accessible tab structure and tab state behavior | Runtime import |
| React `ReactNode` | Types the render callback output accepted by `RatioTabs` | Imported type |

The module has no direct dependency on media URLs, playback hooks, API clients, storage, or routing. A consuming feature remains responsible for obtaining video metadata and rendering each item.

## Core Data Model

### VizardAspectRatio

`VizardAspectRatio` is a deliberately narrow union containing the three ratios supported by the video-processing workflow:

- `9:16` for portrait video
- `1:1` for square video
- `16:9` for landscape video

The type mirrors the hub's Vizard aspect-ratio vocabulary. If that upstream vocabulary changes, this module must be updated so compile-time and runtime classification remain aligned.

### VideoTeaserWithRatio

`VideoTeaserWithRatio` extends the shared `VideoTeaser` type with an optional `aspect_ratio` field:

```typescript
interface VideoTeaserWithRatio extends VideoTeaser {
  aspect_ratio?: VizardAspectRatio;
}
```

The extension adds only ratio metadata. Existing teaser fields, including timing, confidence, and viral-reason metadata, remain owned by `VideoTeaser`. The optional field reflects that ratio metadata may be absent or may require dimension-based inference.

### RatioCategory

`RatioCategory` is the layout-oriented representation of a ratio:

| Ratio | Category | Typical layout |
| --- | --- | --- |
| `9:16` | `portrait` | Two columns, expanding to three at `content-md` |
| `1:1` | `square` | Two columns, expanding to three at `content-md` |
| `16:9` | `landscape` | One column, expanding to two at `content-md` |

The category is used for grouping and layout. It intentionally separates domain ratio labels from UI-oriented names.

## Public Primitives

### RatioTabsProps

`RatioTabsProps` describes the inputs to `RatioTabs`. The interface is local to the module rather than exported as a standalone type.

```typescript
interface RatioTabsProps {
  groups: Record<RatioCategory, {
    count: number;
    render: () => ReactNode;
  }>;
  defaultTab?: RatioCategory;
  className?: string;
}
```

- `groups` must contain a group for every category. A group with `count: 0` is treated as empty and is not rendered as a tab.
- `render` is a lazy render callback for the category's content. The callback lets the caller retain ownership of item rendering.
- `defaultTab` is used only when that category has content. If it is absent or empty, the first non-empty category becomes active.
- `className` is appended to the root tab container after the built-in `w-full` class.

### VideoTeaserWithRatio

`VideoTeaserWithRatio` is the exported compile-time contract for teaser data that may carry Vizard ratio metadata. It should be used by display and aggregation code instead of recreating an equivalent intersection type.

### Layout Constants

`RATIO_GRID_CLASS` maps each category to an administrative-editor grid class:

```typescript
const RATIO_GRID_CLASS: Record<RatioCategory, string> = {
  portrait: 'grid grid-cols-2 content-md:grid-cols-3 gap-4',
  square: 'grid grid-cols-2 content-md:grid-cols-3 gap-4',
  landscape: 'grid grid-cols-1 content-md:grid-cols-2 gap-4',
};
```

`RATIO_TO_CSS_ASPECT` maps each category to a CSS `aspect-ratio` value for strip cards and placeholders:

```typescript
const RATIO_TO_CSS_ASPECT: Record<RatioCategory, string> = {
  portrait: '9 / 16',
  square: '1 / 1',
  landscape: '16 / 9',
};
```

These constants prevent each consumer from independently encoding breakpoints or aspect-ratio strings.

## RatioTabs Rendering

`RatioTabs` is a shared wrapper around the library's tab primitives. It performs three rendering decisions:

1. It filters the fixed tab configuration to categories whose `count` is greater than zero.
2. It renders the content directly when zero or one category is populated.
3. It renders a tab list and one content panel per populated category when multiple categories are available.

The tab labels are fixed and include the count: `Portrait 9:16`, `Square 1:1`, and `Landscape 16:9`.

```mermaid
flowchart TD
    Input["RatioTabs groups"] --> Filter["Filter groups with count greater than zero"]
    Filter --> Decision{{"More than one populated group?"}}
    Decision -->|"No"| Direct["Render the only populated group"]
    Decision -->|"Yes"| Default["Resolve default tab"]
    Default --> TabList["Render ratio tab triggers"]
    TabList --> Panels["Render force-mounted content panels"]
    Panels --> Hidden["Hide inactive panel with data state"]
```

### Single-Group Behavior

When no group has content, `RatioTabs` returns `null`. When exactly one group has content, it returns that group's `render()` result without creating a tab list. This avoids unnecessary navigation for a single ratio and allows the caller's content to occupy the available space directly.

### Multi-Group Behavior

When two or three groups have content, `RatioTabs` creates a full-width tab container. The tab list uses a transparent, inline layout and the shared bottom-border trigger style. The active trigger receives the accent border and primary text styling.

The first eligible default is selected as follows:

1. Use `defaultTab` if it names a populated group.
2. Otherwise use the first populated category in the fixed configuration order: portrait, square, landscape.

Each content panel uses `forceMount` and `data-[state=inactive]:hidden`. Keeping inactive panels mounted prevents content from being destroyed and recreated during tab changes, which helps avoid scroll jumps and preserves local child state.

## Classification Pipeline

### detectAspectRatio

`detectAspectRatio(ratioString?, width?, height?)` returns a `VizardAspectRatio` using explicit metadata first and dimensions second.

The precedence is:

1. Recognized explicit ratio: `16:9`, `1:1`, or `9:16`.
2. Near-square dimensions, when the absolute width-height difference is less than ten percent of the smaller dimension: `1:1`.
3. Wider-than-tall dimensions: `16:9`.
4. All other cases, including missing or unknown metadata: `9:16`.

```mermaid
flowchart TD
    Metadata["Ratio string"] --> Known{{"Recognized ratio?"}}
    Known -->|"Yes"| Explicit["Return explicit Vizard ratio"]
    Known -->|"No"| Dimensions{{"Width and height available?"}}
    Dimensions -->|"No"| PortraitDefault["Return 9:16"]
    Dimensions -->|"Yes"| SquareCheck{{"Within ten percent of square?"}}
    SquareCheck -->|"Yes"| Square["Return 1:1"]
    SquareCheck -->|"No"| WideCheck{{"Width greater than height?"}}
    WideCheck -->|"Yes"| Landscape["Return 16:9"]
    WideCheck -->|"No"| PortraitFallback["Return 9:16"]
```

The portrait default is intentional: it preserves the module's historical Vizard fallback and ensures every item can be assigned to a valid category even when metadata is incomplete.

### ratioToCategory

`ratioToCategory` converts a recognized ratio into a layout category:

- `16:9` becomes `landscape`.
- `1:1` becomes `square`.
- `9:16` becomes `portrait`.

Because the input type is the closed `VizardAspectRatio` union, the fallback branch safely maps the remaining value to portrait.

### groupByAspectRatio

`groupByAspectRatio<T>(items, getAspectRatio)` accepts any item type and a caller-provided accessor. It preserves input order within each bucket and returns:

```typescript
{
  portrait: T[];
  square: T[];
  landscape: T[];
  hasMultiple: boolean;
}
```

`hasMultiple` is true only when at least two buckets are non-empty. It is intended to let downstream components choose between flat rendering and ratio tabs without duplicating bucket-count logic.

```mermaid
flowchart LR
    Items["Input items"] --> Accessor["getAspectRatio(item)"]
    Accessor --> Convert["ratioToCategory"]
    Convert --> Portrait["Portrait bucket"]
    Convert --> Square["Square bucket"]
    Convert --> Landscape["Landscape bucket"]
    Portrait --> Count["Count non-empty buckets"]
    Square --> Count
    Landscape --> Count
    Count --> Multiple["hasMultiple"]
```

## End-To-End Interaction

A typical consumer first obtains a ratio from persisted metadata or media dimensions, groups the items, chooses the appropriate layout class, and then passes category renderers to `RatioTabs` when multiple groups exist.

```mermaid
sequenceDiagram
    participant Surface as Video surface
    participant Classifier as Ratio classifier
    participant Grouper as Aspect grouper
    participant Tabs as RatioTabs
    participant Child as Category renderer
    Surface->>Classifier: Provide ratio metadata and dimensions
    Classifier-->>Surface: Return Vizard aspect ratio
    Surface->>Grouper: Group items with ratio accessor
    Grouper-->>Surface: Return three buckets and hasMultiple
    Surface->>Tabs: Provide counts and render callbacks
    Tabs->>Tabs: Filter empty categories
    Tabs->>Child: Render active category content
    Child-->>Surface: Display ratio-specific video content
```

This flow keeps responsibilities separate. Classification is deterministic, grouping is generic, and rendering remains controlled by the consuming feature.

## Layout And Styling Contract

The module uses a shared tab-trigger class aligned with the entity video section pattern. The active tab has an accent bottom border, transparent background, no shadow, and primary text. Inactive tabs use secondary text.

The grid mappings encode different density expectations:

- Portrait and square cards use two columns by default and three at the `content-md` breakpoint.
- Landscape cards use one column by default and two at the `content-md` breakpoint, giving wider videos enough space.
- The CSS aspect-ratio mapping should be applied to card containers or placeholders so loading and empty states preserve the intended media shape.

The module does not render individual cards, thumbnails, playback controls, loading indicators, or error states. Those behaviors belong to the consuming video surface and can be composed inside each `render` callback.

## Usage Pattern

The following example shows the intended composition with a generic teaser collection. It demonstrates the data flow without assuming a particular card component.

```tsx
const grouped = groupByAspectRatio(teasers, teaser =>
  detectAspectRatio(teaser.aspect_ratio, teaser.width, teaser.height),
);

const groups = {
  portrait: {
    count: grouped.portrait.length,
    render: () => renderTeasers(grouped.portrait, RATIO_GRID_CLASS.portrait),
  },
  square: {
    count: grouped.square.length,
    render: () => renderTeasers(grouped.square, RATIO_GRID_CLASS.square),
  },
  landscape: {
    count: grouped.landscape.length,
    render: () => renderTeasers(grouped.landscape, RATIO_GRID_CLASS.landscape),
  },
};

return grouped.hasMultiple ? (
  <RatioTabs groups={groups} defaultTab="portrait" />
) : (
  renderTeasers(teasers, RATIO_GRID_CLASS[ratioToCategory(
    detectAspectRatio(teasers[0]?.aspect_ratio),
  )])
);
```

In production code, callers should ensure their single-group path handles an empty collection before indexing the first item. Alternatively, they can use the same `groups` structure and let `RatioTabs` return `null` for an empty collection.

## Invariants And Edge Cases

- The three ratio categories are always present in the `groups` record, even when their counts are zero.
- A negative count is treated like an empty count because only values greater than zero activate a tab.
- A `count` greater than zero with a renderer that returns `null` still creates a tab. Counts and render callbacks must therefore describe the same data set.
- An unknown ratio string does not throw; it falls back to dimension inference and ultimately portrait.
- Dimensions are considered only when both values are truthy. Zero, missing, or otherwise unusable dimensions fall through to the portrait default.
- A near-square image wins before the landscape check, so small measurement differences do not incorrectly classify square media as landscape.
- `groupByAspectRatio` does not mutate the input array or its items.
- `groupByAspectRatio` preserves relative order within each category but intentionally does not preserve a single combined order across categories.
- `RatioTabs` mounts all populated panels in the multi-tab case. Consumers should account for the cost of mounted child trees when each panel is expensive.

## Testing Guidance

Tests for this module should focus on deterministic behavior and the public rendering contract:

1. Verify explicit ratio strings take precedence over dimensions.
2. Verify near-square dimensions classify as `1:1`.
3. Verify wider dimensions classify as `16:9` and portrait-oriented or unavailable dimensions fall back to `9:16`.
4. Verify every ratio maps to the expected category.
5. Verify grouping preserves item order and calculates `hasMultiple` correctly.
6. Verify `RatioTabs` returns no content for empty groups, direct content for one populated group, and tabbed content for multiple populated groups.
7. Verify an invalid `defaultTab` falls back to the first populated category.
8. Verify inactive tab panels remain mounted while being hidden through their state attribute.

The module has no network boundary, so unit and component tests can use small in-memory items and render callbacks. Tests should avoid coupling to a particular video card implementation.

## Maintenance Considerations

When the supported ratio vocabulary changes, update all of the following together:

- `VizardAspectRatio`
- `RATIO_TAB_CONFIG`
- `ratioToCategory`
- `RATIO_GRID_CLASS`
- `RATIO_TO_CSS_ASPECT`
- ratio detection tests and any upstream hub type that the module mirrors

A new ratio also requires a product decision about whether it receives a new category or is normalized into an existing category. The current implementation assumes exactly three categories and will not automatically expose a newly added ratio as a new tab.

When changing tab behavior, preserve the single-group optimization and the mounted inactive-panel behavior unless all consumers have been reviewed. These are observable contracts for administrative editors and any surface that relies on stable child state.

## Summary

Video Ratio Tabs is a small, centralized frontend primitive with a clear separation between metadata classification, collection grouping, and UI presentation. `VideoTeaserWithRatio` carries optional Vizard metadata, `detectAspectRatio` normalizes incomplete inputs, `groupByAspectRatio` creates stable category buckets, and `RatioTabs` presents those buckets with responsive layouts and predictable tab selection. The module's constants keep ratio-specific grid and aspect-ratio styling consistent across video surfaces.
