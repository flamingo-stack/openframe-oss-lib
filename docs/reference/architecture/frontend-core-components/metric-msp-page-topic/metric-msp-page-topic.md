# Metric Msp Page Topic

## Overview

The Metric Msp Page Topic module is a small presentation layer in the OpenFrame frontend component library. It provides three reusable pieces for page headers and page-context surfaces:

- `MetricValue`, which presents a short value with a secondary label and loading-state parity.
- `MSPDisplay`, which presents an MSP name with a proxied logo or avatar fallback and loading-state parity.
- `PageTopicLabel`, which exposes the current page address and topic as a muted diagnostic label.

The module is presentation-focused. It does not fetch metrics, resolve MSP records, or determine page topics. Those values and behaviors come from its callers and the shared loading, image, and page-topic contexts it consumes.

## Module Position

The module belongs to the `frontend-core-components` area of the OpenFrame frontend library and is published as part of the `@flamingo-stack/openframe-frontend-core` npm package. The package version recorded for this repository is `0.0.108`.

The current module has three core component contracts and no nested sub-modules:

| Component | Source file | Primary responsibility |
| --- | --- | --- |
| `MetricValueProps` | [`metric-value.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/metric-value.tsx) | Defines a value, label, and optional styling hook for metric display. |
| `MSPDisplayProps` | [`msp-display.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/msp-display.tsx) | Defines MSP identity text, optional logo input, avatar size, and optional styling. |
| `PageTopicLabelProps` | [`page-topic-label.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/page-topic-label.tsx) | Defines the optional styling hook for a page topic diagnostic label. |

## Architecture Overview

The components share a common pattern: callers supply display data, the component applies a stable layout, and shared context or utility hooks supply loading and presentation behavior.

```mermaid
flowchart LR
    Caller["Page or feature caller"] --> Metric["MetricValue"]
    Caller --> Msp["MSPDisplay"]
    Caller --> Topic["PageTopicLabel"]
    Metric --> Loading["Loading scope"]
    Msp --> Loading
    Msp --> Image["Proxied image URL"]
    Msp --> Avatar["Square avatar"]
    Topic --> PageContext["Page topic and address context"]
    Loading --> Skeleton["Shared skeleton components"]
```

### Rendering Responsibilities

- `MetricValue` owns the visual relationship between a value and its label.
- `MSPDisplay` owns the visual relationship between an MSP avatar and its name.
- `PageTopicLabel` owns the small, muted page-address stamp and its topic metadata.
- Shared hooks and primitives remain responsible for cross-cutting concerns such as loading scope, image proxying, skeletons, and avatar rendering.

## Metric Value

`MetricValue` is intended for compact numeric or short textual summaries, such as a duration followed by a unit or a count followed by a noun. The component accepts `string | number` for `value`, so formatting decisions remain with the caller.

### Contract

```typescript
interface MetricValueProps {
  value: string | number;
  label: string;
  className?: string;
}
```

### Normal Rendering

The component renders a flex row aligned at the bottom of the value and label. The value uses the primary text color and `text-h4` typography. The label uses the secondary text color and `text-h6` typography. The row also prevents wrapping so the value-label pair remains visually compact.

The optional `className` is merged onto the root element, allowing a caller to add layout or styling without replacing the component's base classes.

### Loading Rendering

`MetricValue` calls `useLoadingScope()`. When the loading scope is active, it renders an internal skeleton instead of the supplied value. The skeleton preserves the same root layout and label, while replacing the value with a `TextLineSkeleton` configured as an `h4` with a fixed width.

This behavior has two useful properties:

1. The label remains visible because it represents page copy rather than fetched data.
2. The skeleton uses the same layout class as the loaded value, reducing layout shift when data arrives.

### Display Flow

```mermaid
flowchart TD
    Start["Render MetricValue"] --> Scope{{"Loading scope active?"}}
    Scope -->|"Yes"| MetricSkeleton["Render value skeleton and label"]
    Scope -->|"No"| MetricContent["Render value and label"]
    MetricSkeleton --> Finish["Return compact metric row"]
    MetricContent --> Finish
```

## MSP Display

`MSPDisplay` presents an MSP identity as an avatar-and-name row. It accepts an optional logo URL, but the component does not use that URL directly as an image source. Instead, it passes the value through `useProxiedImageUrl`, allowing the shared image-proxy behavior to determine the usable source.

### Contract

```typescript
interface MSPDisplayProps {
  name: string;
  logoUrl?: string | null;
  size?: number;
  className?: string;
}
```

`size` is the square avatar size in pixels and defaults to `40`. `logoUrl` may be omitted or explicitly set to `null`. `className` is applied to the row root after the base row classes are merged.

### Normal Rendering

The component renders:

1. A `SquareAvatar` using the proxied logo source when available.
2. The MSP name as the avatar fallback and accessible alternative text.
3. An `h2` name element with truncation-friendly styling.

The root row uses `min-w-0`, which allows the name to truncate within constrained layouts. The name also receives left padding so the text remains visually separated from the avatar.

### Loading Rendering

When `useLoadingScope()` is active, `MSPDisplay` renders a matching skeleton row. The skeleton keeps the requested avatar size, displays a loading avatar box, and replaces the name with an inline `TextLineSkeleton` of fixed width. The skeleton root is marked `aria-hidden` because it is a visual placeholder rather than the final identity content.

### Display Flow

```mermaid
flowchart TD
    Start["Render MSPDisplay"] --> Proxy["Resolve proxied logo URL"]
    Proxy --> Scope{{"Loading scope active?"}}
    Scope -->|"Yes"| MspSkeleton["Render avatar and name skeleton"]
    Scope -->|"No"| MspContent["Render avatar and MSP name"]
    MspContent --> Source{{"Usable logo source?"}}
    Source -->|"Yes"| Logo["Use proxied logo"]
    Source -->|"No"| Fallback["Use name fallback"]
    MspSkeleton --> Finish["Return identity row"]
    Logo --> Finish
    Fallback --> Finish
```

## Page Topic Label

`PageTopicLabel` is a deliberately low-emphasis diagnostic aid. It reads the page topic and page address from the page-topics context rather than accepting either value as a prop. This keeps the label aligned with other page surfaces that use the same context source.

### Contract

```typescript
interface PageTopicLabelProps {
  className?: string;
}
```

### Visibility Rules

The component returns no output unless both `usePageTopic()` and `usePageAddress()` return truthy values. Therefore, a page without a topic or address does not leave an empty label or placeholder in the layout.

When both values exist, the component renders the page address as the visible text and exposes both values as data attributes:

- `data-page-topic` contains the topic used to tag the page.
- `data-page-address` contains the address mounted by the host page.

The title distinguishes the two cases:

- When address and topic are equal, the title is `Page topic`.
- When they differ, the title is `Tagged as <topic>`.

The visible label uses muted text, reduced opacity, and badge typography so it supports debugging without competing with page content.

### Context Flow

```mermaid
flowchart TD
    Start["Render PageTopicLabel"] --> ReadTopic["Read page topic"]
    ReadTopic --> ReadAddress["Read page address"]
    ReadAddress --> Complete{{"Topic and address present?"}}
    Complete -->|"No"| Empty["Render nothing"]
    Complete -->|"Yes"| Compare{{"Address equals topic?"}}
    Compare -->|"Yes"| TopicTitle["Use title: Page topic"]
    Compare -->|"No"| TaggedTitle["Use title: Tagged as topic"]
    TopicTitle --> Label["Render address and metadata"]
    TaggedTitle --> Label
```

## Shared Behavior and Dependencies

The module's components are intentionally thin adapters around shared frontend primitives:

| Dependency | Used by | Role |
| --- | --- | --- |
| `cn` utility | All three components | Merges base classes with caller-provided classes. |
| `useLoadingScope` | `MetricValue`, `MSPDisplay` | Switches between loaded content and layout-matched skeletons. |
| `TextLineSkeleton` | `MetricValue`, `MSPDisplay` | Represents unavailable text while preserving approximate dimensions. |
| `useProxiedImageUrl` | `MSPDisplay` | Resolves the image source before it reaches the avatar component. |
| `SquareAvatar` | `MSPDisplay` | Renders the MSP logo, fallback, or loading avatar. |
| Page-topics context hooks | `PageTopicLabel` | Supplies the canonical page topic and mounted page address. |

These dependencies are implementation details of the frontend component library. Consumers should provide the required context providers when rendering the components in an application or test environment.

## Composition Guidance

A page header can compose these components without coupling them together:

- Place `MSPDisplay` where the owning MSP or tenant identity is introduced.
- Place one or more `MetricValue` instances beside summary information.
- Place `PageTopicLabel` near FAQ headings or quick-action surfaces where a low-emphasis context stamp is useful.

The components do not impose a parent layout, spacing system, data-fetching strategy, or error state. Those concerns remain with the page or feature that owns the surrounding UI.

## Accessibility and Layout Notes

- `MSPDisplay` passes the MSP name as both avatar fallback content and alternative text.
- The loading MSP row is marked `aria-hidden` so a skeleton is not announced as identity content.
- `PageTopicLabel` uses a native title attribute to provide the distinction between a page address and a topic tag without adding visible copy.
- `MetricValue` keeps the label visible during loading, preserving context for the placeholder value.
- `MSPDisplay` uses truncation-friendly classes, but the caller remains responsible for supplying a container that permits the row to size correctly.

## Testing Considerations

Tests for this module should verify behavior at the component boundary rather than internal class implementation alone:

- `MetricValue` renders string and numeric values, preserves its label, accepts custom classes, and switches to its skeleton inside a loading scope.
- `MSPDisplay` defaults the avatar size to `40`, handles missing and null logo URLs, uses the proxied source, renders the name fallback, and produces a matching loading row.
- `PageTopicLabel` renders nothing when either context value is absent, prints the page address when both are present, sets both data attributes, and chooses the correct title when address and topic match or differ.

## Source Files

- [`metric-value.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/metric-value.tsx)
- [`msp-display.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/msp-display.tsx)
- [`page-topic-label.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/page-topic-label.tsx)
