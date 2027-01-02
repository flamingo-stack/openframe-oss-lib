# Metric And Topic Label

## Overview

The Metric And Topic Label module provides two small, presentation-focused React contracts for the OpenFrame frontend core:

- `MetricValueProps` describes a compact metric display with a primary value and a secondary label.
- `PageTopicLabelProps` describes the optional styling hook for a page topic stamp that identifies the current page context.

The module is intentionally thin. It does not fetch data, manage state, or define routing. Instead, it composes shared frontend utilities and context providers so that metrics and page-topic metadata follow the application's existing loading, styling, and page-context conventions.

The implementation is delivered through the `@flamingo-stack/openframe-frontend-core` package, published by the OpenFrame OSS Library.

## Architecture Overview

The module contains two independent display components. `MetricValue` owns the metric presentation and loading placeholder, while `PageTopicLabel` reads page identity from the page-topics context and renders nothing when that context is incomplete.

```mermaid
flowchart TD
    Consumer["Frontend Consumer"] --> Metric["MetricValue"]
    Consumer --> Topic["PageTopicLabel"]
    Metric --> LoadingScope["Loading Scope Context"]
    Metric --> Skeleton["Text Line Skeleton"]
    Metric --> ClassNames["Class Name Utility"]
    Topic --> PageContext["Page Topics Context"]
    Topic --> ClassNames
```

These components share the class-name utility but otherwise have separate responsibilities:

| Component | Responsibility | External dependency | Empty or loading behavior |
| --- | --- | --- | --- |
| `MetricValue` | Displays a value followed by a smaller label | Loading scope and text skeleton utilities | Renders `MetricValueSkeleton` while the loading scope is active |
| `PageTopicLabel` | Displays the current page address as a low-emphasis debugging stamp | Page address and page topic context hooks | Returns no element when either topic or address is absent |

## Metric Value

### Purpose

`MetricValue` presents a short numeric or textual value followed by a smaller, secondary label. The intended visual pattern is a compact metric such as `30s Generation Time`.

The component accepts the following props through `MetricValueProps`:

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `value` | `string \| number` | Yes | The primary metric value. |
| `label` | `string` | Yes | The descriptive text rendered beside the value. |
| `className` | `string` | No | Additional classes merged into the outer layout. |

### Rendering Behavior

Under normal conditions, `MetricValue` renders a `div` containing:

1. The supplied `value`.
2. A `span` containing the supplied `label`.
3. The optional classes passed through `className`.

The outer layout uses a shared class constant that keeps the value and label on one line, aligns them at the bottom, and applies the primary text style. The label uses a separate muted style and a smaller typography step.

When `useLoadingScope()` reports an active loading scope, the component renders `MetricValueSkeleton` instead. The skeleton preserves the same outer layout and label, replacing only the value with a `TextLineSkeleton` configured as an `h4`-sized bar with a fixed width. Keeping the label visible makes the loading state retain the page's semantic words while the value is being read.

```mermaid
flowchart TD
    Start["Render MetricValue"] --> Loading{{"Loading Scope Active?"}}
    Loading -->|"Yes"| Placeholder["Render MetricValueSkeleton"]
    Loading -->|"No"| Value["Render Value"]
    Placeholder --> Label["Render Metric Label"]
    Value --> Label
    Label --> End["Compact Metric Output"]
```

### Styling Contract

The component defines two internal style constants:

- `METRIC_VALUE_CLASS` establishes the flex layout, bottom alignment, gap, no-wrap behavior, primary text color, and `h4` typography.
- `METRIC_LABEL_CLASS` establishes the secondary text color and `h6` typography for the label.

The `cn` utility merges the base outer classes with an optional consumer-provided `className`. Consumers can therefore adjust the placement or additional presentation without replacing the component's baseline metric structure.

## Page Topic Label

### Purpose

`PageTopicLabel` renders a faint page-context stamp intended to help maintainers and content editors identify which page a FAQ block or chat quick-action surface belongs to. It is a debugging and editorial aid rather than user-facing copy.

The component accepts the following prop through `PageTopicLabelProps`:

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `className` | `string` | No | Additional classes merged into the label's default styling. |

### Context Inputs

The component reads two values from the page-topics context:

- `usePageTopic()` returns the topic associated with the page in the host or hub.
- `usePageAddress()` returns the address at which the page is mounted.

Both values are required for output. If either value is missing, the component returns `null`, so no empty paragraph or placeholder is added to the page.

The distinction between topic and address is important. A host may mount a page at one address, such as `/help-center/faqs`, while the hub tags the same page with another topic, such as `/faqs`. The visible text is always the page address, while the topic is exposed through metadata and the hover title when the two values differ.

### Output Metadata

When both context values exist, the component renders a paragraph with:

- `data-page-topic` set to the topic.
- `data-page-address` set to the address.
- A title of `Page topic` when address and topic match.
- A title of `Tagged as {topic}` when they differ.
- Low-emphasis typography, muted color, reduced opacity, and a no-extra-leading layout.
- The address as its visible text.

This design keeps the displayed identifier tied to the mounted page while retaining the hub topic for inspection and accessibility-oriented hover context.

```mermaid
flowchart TD
    Start["Render PageTopicLabel"] --> Read["Read Page Topic and Page Address"]
    Read --> Complete{{"Both Values Present?"}}
    Complete -->|"No"| Null["Render Nothing"]
    Complete -->|"Yes"| Compare{{"Address Equals Topic?"}}
    Compare -->|"Yes"| SameTitle["Use Page Topic Title"]
    Compare -->|"No"| TaggedTitle["Use Tagged As Topic Title"]
    SameTitle --> Output["Render Address Stamp"]
    TaggedTitle --> Output
```

## Component Interaction And Data Flow

The module has no direct relationship with backend services. Its data flow is local to the React render tree:

1. A consumer supplies a metric value and label to `MetricValue`, or mounts `PageTopicLabel` inside a page-topics provider.
2. `MetricValue` checks the loading-scope context before selecting its normal or skeleton view.
3. `PageTopicLabel` reads page metadata from the page-topics context.
4. Both components use `cn` to merge stable base styling with optional consumer classes.
5. The resulting markup is rendered as part of the consumer's page.

```mermaid
sequenceDiagram
    participant Consumer as "Frontend Consumer"
    participant Metric as "MetricValue"
    participant Scope as "Loading Scope"
    participant Topic as "PageTopicLabel"
    participant Context as "Page Topics Context"

    Consumer->>Metric: Provide value, label, and optional class
    Metric->>Scope: Read loading state
    Scope-->>Metric: Return active or inactive state
    Metric-->>Consumer: Render value or skeleton with label
    Consumer->>Topic: Mount page-topic label
    Topic->>Context: Read topic and address
    Context-->>Topic: Return page metadata
    Topic-->>Consumer: Render address stamp or nothing
```

## Integration Guidance

### Use Metric Value For

- Dashboard summaries.
- Short operational measurements.
- Compact cards where the value and its unit or description should remain together.
- Views that already participate in the shared loading-scope mechanism.

Keep `value` concise because the base layout uses `whitespace-nowrap`. Longer explanatory text belongs outside the component or in a separate supporting element.

### Use Page Topic Label For

- FAQ and help-center surfaces that need page identity during editing.
- Chat quick-action areas where the source page topic should be inspectable.
- Debugging context for pages mounted under a host path that may differ from the hub topic.

Mount the component within the provider that supplies both page-topic values. Without both values, the component intentionally produces no output.

## Accessibility And Semantics

`MetricValue` uses a `div` and a `span`, reflecting its role as a compact visual presentation rather than a standalone interactive control. Consumers should provide surrounding semantic context, such as a heading or card label, when the metric needs additional meaning.

`PageTopicLabel` uses a paragraph with a native `title` attribute and data attributes for inspection. Its reduced opacity and muted color signal that it is supporting metadata, not primary page content. The component should not be used as the only visible name for a page or section.

## Source Files

- [`MetricValueProps` implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/metric-value.tsx)
- [`PageTopicLabelProps` implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/page-topic-label.tsx)

## Package Context

The module is part of the frontend-core portion of OpenFrame OSS Library and is published in the `@flamingo-stack/openframe-frontend-core` npm artifact. It is a reusable UI layer: application-specific pages provide the metric inputs and page-topic context, while this module standardizes their display and loading behavior.
