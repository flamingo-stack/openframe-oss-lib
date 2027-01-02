# Ui Feature List Field

The Ui Feature List Field module provides two reusable React building blocks for presenting feature content and form-field chrome in OpenFrame's frontend component library. It combines a responsive feature list with loading states and selectable process steps, and a field wrapper that standardizes labels, validation messages, required markers, and accessibility relationships.

The module is part of the `@flamingo-stack/openframe-frontend-core` package published by OpenFrame OSS Library. Its implementation is located under `openframe-frontend-core/src/components/ui/`.

## Module Scope

The Ui Feature List Field module contains two focused areas:

- [Feature List](ui-feature-list-field/feature-list/feature-list.md) — renders boxed feature rows or numbered process steps, including loading skeletons and optional step selection.
- [Field Wrapper](ui-feature-list-field/field-wrapper/field-wrapper.md) — adds optional labels, required indicators, validation status text, and stable accessibility IDs around a control.

## Architecture Overview

The module keeps visual presentation and field semantics separate. `FeatureList` owns list layout, item rendering, loading behavior, and numbered-step interaction. `FieldWrapper` owns field chrome and accessibility metadata without imposing a wrapper when no chrome is needed.

```mermaid
flowchart TD
    Consumer["Feature or form consumer"] --> FeatureList["FeatureList component"]
    Consumer --> FieldWrapper["FieldWrapper component"]
    FeatureList --> Variant["Boxed or numbered presentation"]
    FeatureList --> LoadingScope["Loading scope"]
    LoadingScope --> Skeleton["Feature list skeleton"]
    Variant --> NumberedStep["NumberedStep"]
    Variant --> Button["Button for selectable steps"]
    FieldWrapper --> Label["Label and required mark"]
    FieldWrapper --> Message["Positioned status message"]
    FieldWrapper --> A11y["Label and error IDs"]
```

## Feature List Behavior

`FeatureList` accepts a readonly collection of `FeatureListItemData` objects. Each item has a required `title` and `description`, plus an optional `icon` used by the boxed presentation.

The default `boxed` variant renders one bordered container with rows separated by borders. Each row contains a fixed-size icon box and a flexible text column. The `iconBoxSize` prop controls both width and height of the icon box and defaults to `72`.

The `numbered` variant renders an ordered list of `NumberedStep` rows. It can represent a process or timed demonstration:

- `activeIndex` marks the current step and adds `aria-current="step"` to that row.
- `accent` supplies the current step's CSS color; when omitted, the platform accent is used.
- `onSelect` turns each row into a full-width transparent button and reports the selected zero-based index.
- Without `onSelect`, the numbered list remains read-only.

When the surrounding loading scope is active and `items` is empty, the component renders a matching skeleton instead of an empty list. Boxed rows use `UnifiedSkeleton` and `TextLineSkeleton`; numbered rows use loading `NumberedStep` instances. `skeletonCount` defaults to three rows.

## Field Wrapper Behavior

`FieldWrapper` provides optional form presentation around arbitrary React children. It renders a normal flex container when a label, error, reserved error slot, or custom class is present. If none of those are present and no class is supplied, it returns the children directly, avoiding an unnecessary layout element.

Labels can be associated with a control through `htmlFor`. The exported `fieldLabelId` helper derives the label ID, while `fieldErrorId` derives the validation-message ID. These IDs allow controls to connect `aria-labelledby` and `aria-describedby` to the wrapper's generated elements.

Validation text is rendered below the field as an absolutely positioned, single-line message. `errorVariant` selects error, warning, success, or muted styling. Because the message hangs below the wrapper rather than changing its height, callers that stack fields should leave vertical space for it.

The `errorSlot` prop reserves the wrapper's box before an error exists. This prevents layout changes when a later render introduces a message. `required` adds the shared visual `RequiredMark`; the control itself remains responsible for semantic `required` or `aria-required` attributes.

## Interaction and Data Flow

```mermaid
sequenceDiagram
    participant Consumer
    participant FeatureList
    participant Loading as "Loading scope"
    participant Step as "Numbered step"
    participant Field as "Field wrapper"

    Consumer->>FeatureList: Provide items and presentation props
    FeatureList->>Loading: Read loading state
    alt items are empty while loading
        Loading-->>FeatureList: Loading scope is active
        FeatureList-->>Consumer: Render matching skeleton rows
    else items are available
        FeatureList-->>Consumer: Render boxed rows or numbered steps
        opt selectable numbered list
            Consumer->>Step: Activate a step
            Step-->>FeatureList: Invoke onSelect with zero-based index
        end
    end
    Consumer->>Field: Provide label, control, and status props
    Field-->>Consumer: Render control chrome and accessibility metadata
```

## Integration Notes

- Keep `items` stable and use item titles and descriptions as display content; the implementation uses array indexes as React keys.
- Treat `activeIndex` and callback indexes as zero-based, even though numbered markers display one-based numbers.
- Supply `htmlFor` when a label should focus a specific control. For grouped controls that cannot be named with a native label, use the generated label ID through `aria-labelledby`.
- Use `errorSlot` when an error prop may arrive asynchronously and surrounding layout must not shift.
- Leave sufficient vertical spacing below a wrapped field because error text is positioned outside normal flow.
- Render these components from a client-capable React surface; both source files declare client usage.

## Component Inventory

| Component | Source | Responsibility |
| --- | --- | --- |
| `FeatureListItemData` | `openframe-frontend-core/src/components/ui/feature-list.tsx` | Describes a feature row's icon, title, and description. |
| `FeatureListProps` | `openframe-frontend-core/src/components/ui/feature-list.tsx` | Configures list data, variant, active step, accent, selection, sizing, and loading rows. |
| `FeatureList` | `openframe-frontend-core/src/components/ui/feature-list.tsx` | Renders boxed or numbered feature content and loading states. |
| `FieldWrapperProps` | `openframe-frontend-core/src/components/ui/field-wrapper.tsx` | Configures field label, status, semantics, styling, and children. |
| `fieldLabelId` | `openframe-frontend-core/src/components/ui/field-wrapper.tsx` | Produces the generated label ID for a named field. |
| `fieldErrorId` | `openframe-frontend-core/src/components/ui/field-wrapper.tsx` | Produces the generated error-message ID for a named field. |
| `FieldWrapper` | `openframe-frontend-core/src/components/ui/field-wrapper.tsx` | Adds optional field chrome and accessibility associations. |

## Package Context

The module is distributed as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108` from this repository's published-artifact snapshot. Downstream frontend consumers should use the package's public exports rather than importing implementation files directly.
