# Highlight Config Section

The Highlight Config Section is a reusable client-side React component in the OpenFrame frontend core package. It presents a single configuration control for selecting the target duration of a generated highlight video and reports changes to its parent through a callback.

The component is designed for consistent use across CustomerInterview and ProductRelease entities. It provides a styled, disabled-aware form section and uses the shared `Field` and `Select` primitives rather than implementing its own label or selection behavior.

## Purpose and Scope

Highlight Config Section is responsible for the configuration UI only. It does not generate video, persist settings, load entity data, or generate captions. Its responsibilities are to:

- Display the current target duration.
- Offer the supported duration choices.
- Convert the selected duration from the select control's string value to a number of seconds.
- Notify the owning screen when the value changes.
- Present a disabled state when configuration is unavailable.
- Accept an additional CSS class name for composition.

The source implementation is available in [`highlight-config-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/highlight-config-section.tsx).

## Architecture Overview

Highlight Config Section is a small controlled component. The parent owns the duration state and supplies both the current value and the update callback. The component adapts that numeric state to the string-based value expected by the shared select control.

```mermaid
flowchart LR
    ParentScreen["Parent Screen"] -->|"targetDurationSeconds"| HighlightConfig["Highlight Config Section"]
    ParentScreen -->|"onTargetDurationChange"| HighlightConfig
    HighlightConfig --> FieldPrimitive["Field Primitive"]
    FieldPrimitive --> SelectPrimitive["Select Primitive"]
    SelectPrimitive --> DurationOptions["Duration Options"]
    SelectPrimitive -->|"numeric seconds"| ParentScreen
```

The component has no direct data-service or persistence dependency. Any API request, entity update, video-generation request, or form submission remains the responsibility of the consuming screen.

## Component API

The public API is defined by `HighlightConfigSectionProps`.

| Prop | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `targetDurationSeconds` | `number` | Yes | — | Current target duration in seconds. It is converted to a string for the select value. |
| `onTargetDurationChange` | `(seconds: number) => void` | Yes | — | Callback invoked after a duration option is selected. The callback receives seconds as a number. |
| `disabled` | `boolean` | No | `false` | Disables the select control when `true`. |
| `className` | `string` | No | `''` | Additional classes appended to the outer section container. |

### Controlled-State Contract

`targetDurationSeconds` is the source of truth supplied by the parent. Selecting an option does not mutate internal component state. Instead, the component calls `onTargetDurationChange`, allowing the parent to update its state and pass the new value back during the next render.

```typescript
<HighlightConfigSection
  targetDurationSeconds={180}
  onTargetDurationChange={seconds => setTargetDurationSeconds(seconds)}
/>
```

The component does not validate arbitrary numeric values. The select displays the supplied value, while the options exposed by the UI are the five supported durations listed below. Consumers should initialize and maintain the value according to their domain requirements.

## Duration Options

The select exposes the following values:

| Stored value | Display label | Notes |
| ---: | --- | --- |
| `60` | 1 minute | — |
| `120` | 2 minutes | — |
| `180` | 3 minutes | Recommended |
| `240` | 4 minutes | — |
| `300` | 5 minutes | — |

The displayed labels are user-facing durations. The callback receives the corresponding integer number of seconds, not the label text.

## Rendering Structure

The rendered structure is intentionally shallow:

1. An outer `div` provides spacing, rounded borders, card background, padding, and any caller-supplied class name.
2. An inner `div` creates a horizontal flex layout.
3. A flexible content container holds the shared `Field` primitive.
4. The field is labeled `Target Duration`.
5. The field renders a shared `Select` with a trigger and content list.
6. Each `SelectItem` represents one supported duration.

```mermaid
flowchart TD
    SectionContainer["Section Container"] --> LayoutRow["Horizontal Layout Row"]
    LayoutRow --> FlexibleField["Flexible Field Container"]
    FlexibleField --> TargetDurationField["Field: Target Duration"]
    TargetDurationField --> SelectControl["Select Control"]
    SelectControl --> SelectTrigger["Select Trigger"]
    SelectControl --> SelectContent["Select Content"]
    SelectContent --> OneMinute["1 minute"]
    SelectContent --> TwoMinutes["2 minutes"]
    SelectContent --> ThreeMinutes["3 minutes, recommended"]
    SelectContent --> FourMinutes["4 minutes"]
    SelectContent --> FiveMinutes["5 minutes"]
```

The select trigger receives the identifier generated by `Field` through the field render callback. This connects the shared field label and the control without requiring a raw label-and-margin implementation.

## Interaction Flow

When a user selects a duration, the select primitive reports a string value. Highlight Config Section parses that value as an integer and invokes the parent callback.

```mermaid
sequenceDiagram
    participant User
    participant Section as Highlight Config Section
    participant Select as Select Primitive
    participant Parent as Parent Screen
    User->>Select: Select a duration option
    Select->>Section: Return selected string value
    Section->>Section: Parse value as integer seconds
    Section->>Parent: Invoke onTargetDurationChange(seconds)
    Parent->>Section: Render with updated targetDurationSeconds
    Section->>Select: Provide updated string value
```

This flow keeps the component stateless with respect to the selected duration and makes it suitable for use in larger forms or entity-specific configuration workflows.

## Disabled Behavior

The optional `disabled` prop defaults to `false` and is passed directly to the `Select` control. When it is `true`, the duration selector cannot be changed through the component. The component does not disable the outer container separately and does not invoke the callback as a result of being disabled.

A parent can use this state while a configuration is read-only, an entity is loading, or another operation temporarily prevents edits.

```typescript
<HighlightConfigSection
  targetDurationSeconds={120}
  disabled={isSaving}
  onTargetDurationChange={seconds => setTargetDurationSeconds(seconds)}
/>
```

## Styling and Composition

The outer container applies the following utility classes:

- `space-y-3` for vertical spacing between section content.
- `rounded-lg` for rounded corners.
- `border border-ods-border` for the ODS border treatment.
- `bg-ods-card` for the card background.
- `p-4` for internal padding.
- The caller-provided `className`, appended after the built-in classes.

The inner layout uses `flex items-center gap-4`, and the field wrapper uses `flex-1` so the control can occupy the available horizontal space.

The select trigger uses `bg-ods-bg`, while the option panel uses `bg-ods-card`. These classes keep the control aligned with the surrounding ODS visual language.

## Data and Dependency Boundaries

```mermaid
flowchart TD
    ConfigurationState["Parent Configuration State"] -->|"number"| PropsIn["Component Props"]
    PropsIn --> DurationValue["Select Value as String"]
    DurationValue --> UserChoice["User Selection"]
    UserChoice --> ParseSeconds["Parse Integer Seconds"]
    ParseSeconds --> Callback["Change Callback"]
    Callback --> ConfigurationState
    SharedField["Shared Field Primitive"] --> HighlightComponent["Highlight Config Section"]
    SharedSelect["Shared Select Primitive"] --> HighlightComponent
    HighlightComponent --> HighlightComponent
```

The diagram represents a local controlled-state loop. The component depends on shared UI primitives and styling conventions, but it does not directly depend on a backend service, storage adapter, video processor, or caption service.

## Integration Guidance

When integrating the component:

1. Keep the duration in the parent as a number of seconds.
2. Pass that number through `targetDurationSeconds`.
3. Update the parent state from `onTargetDurationChange`.
4. Use `disabled` when edits must be prevented.
5. Use `className` only for layout or presentation adjustments owned by the consuming screen.
6. Keep persistence and video-generation side effects outside the component.

A minimal controlled integration looks like this:

```typescript
const [targetDurationSeconds, setTargetDurationSeconds] = useState(180);

return (
  <HighlightConfigSection
    targetDurationSeconds={targetDurationSeconds}
    onTargetDurationChange={setTargetDurationSeconds}
  />
);
```

The component is a client component, so it should be rendered from a client-capable React tree. The source file begins with the client directive because the interactive select control requires browser-side behavior.

## Operational Considerations

### Numeric Conversion

The select control emits strings, so the component uses integer parsing before calling the parent. Consumers should treat callback values as seconds and should not need to parse the value again.

### Unsupported Values

The component exposes only the five defined options. It does not contain fallback logic for values outside that set. If a parent supplies a value that is not one of the option values, the select primitive's handling of that value determines the visible result; the component itself does not normalize it.

### Caption Behavior

The implementation documentation states that highlight captions are generated automatically as a selectable text track following the main-video pattern. Highlight Config Section does not expose a subtitle-burning option and contains no caption-processing control.

### Accessibility and Field Association

The duration control is rendered through the shared `Field` primitive with the label `Target Duration`. The generated field identifier is passed to `SelectTrigger`, preserving the shared field-to-control association pattern used by the UI library.

## Testing Considerations

Tests for a consuming application or package should verify the component contract rather than implementation details:

- The default enabled state permits selecting a duration.
- Each option maps to the expected number of seconds.
- Selecting `1 minute`, `2 minutes`, `3 minutes`, `4 minutes`, or `5 minutes` calls the callback with `60`, `120`, `180`, `240`, or `300`, respectively.
- The recommended label is present on the `3 minutes` option.
- `disabled={true}` prevents selection changes.
- The supplied `targetDurationSeconds` is reflected in the select value.
- Additional classes are applied to the outer container.

No test files or cross-repository consumers were identified by the available partial code-graph snapshot. That absence is not proof that the public component is unused outside the indexed repositories.

## Related Components

Highlight Config Section is part of the frontend core feature-component collection and is adjacent in the source tree to other highlight and video features, including highlight generation, combined highlight-video presentation, and highlight-video preview components. Those components were not included in the supplied core code, so their APIs and relationships are not described here.

## Source Reference

- [Highlight Config Section source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/highlight-config-section.tsx)
