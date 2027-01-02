# Platform Filter

The Platform Filter module provides a compact, reusable control for selecting a platform scope in the OpenFrame frontend. It renders an **All Platforms** option followed by the configured platform options, highlights the active choice, optionally displays platform icons, and reports changes through a callback.

The module is implemented by [`PlatformFilterComponent`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/platform-filter.tsx) in the published frontend-core library.

## Purpose

Platform Filter separates filter presentation from filter state management:

- The parent owns the selected platform value.
- The component renders the available `PlatformConfig` options.
- A click emits either `all` or the selected platform's `value`.
- The shared `Button` component supplies the visual button behavior.
- The shared `getSmallPlatformIcon` utility supplies icons when icon display is enabled.

The component does not fetch platform data, persist selection state, or apply filtering itself. Consumers decide how the emitted value changes their query, list, or view.

## Architecture Overview

Platform Filter is a presentational component in the frontend feature layer. Its dependencies provide the platform model, icon mapping, and button primitive, while the consuming feature provides state and filtering behavior.

```mermaid
flowchart LR
    Consumer["Parent Feature"] -->|"selectedPlatform and platforms"| PlatformFilter["Platform Filter"]
    PlatformFilter -->|"renders"| Button["Shared Button"]
    PlatformFilter -->|"reads"| PlatformConfig["Platform Config Type"]
    PlatformFilter -->|"resolves icons"| IconUtility["Small Platform Icon Utility"]
    PlatformFilter -->|"onPlatformChange(value)"| Consumer
```

### Component Boundary

The component has a deliberately narrow boundary:

| Responsibility | Owner |
|---|---|
| Maintain the selected platform | Parent component |
| Provide the available platform definitions | Parent component |
| Render the selection controls | `PlatformFilterComponent` |
| Choose the active button variant | `PlatformFilterComponent` |
| Map a platform value to a small icon | `getSmallPlatformIcon` |
| Render consistent button styling and interaction | Shared `Button` |
| Apply the selected platform to application data | Parent component or feature-specific logic |

## Component Contract

### `PlatformFilterComponentProps`

`PlatformFilterComponentProps` defines the complete public API:

| Property | Type | Default | Description |
|---|---|---:|---|
| `selectedPlatform` | `string` | Required | Current selection. The special value `all` selects the All Platforms button; any other value is matched against `platform.value`. |
| `onPlatformChange` | `(platform: string) => void` | Required | Callback invoked after a user clicks a filter option. |
| `platforms` | `PlatformConfig[]` | `[]` | Platform options rendered after All Platforms. |
| `className` | `string` | `''` | Additional classes appended to the filter container. |
| `showIcons` | `boolean` | `true` | Controls whether platform icons are passed to platform buttons. |
| `size` | `'small-legacy' \| 'default'` | `'small-legacy'` | Button size forwarded to every option, including All Platforms. |

The component accepts `platforms` as a required TypeScript property but also supplies a runtime default of an empty array during destructuring. This makes an omitted value render only the All Platforms option when called from JavaScript or otherwise untyped code.

## Rendering Model

The rendered control is a wrapping flex container with a button for the aggregate option and one button for every configured platform.

```mermaid
flowchart TD
    Start["Render Platform Filter"] --> Container["Create wrapping flex container"]
    Container --> AllCheck{{"selectedPlatform equals all?"}}
    AllCheck -->|"Yes"| AllAccent["Render All Platforms with accent variant"]
    AllCheck -->|"No"| AllOutline["Render All Platforms with outline variant"]
    AllAccent --> PlatformLoop["Iterate over platforms"]
    AllOutline --> PlatformLoop
    PlatformLoop --> PlatformCheck{{"Platform value is selected?"}}
    PlatformCheck -->|"Yes"| PlatformAccent["Render platform with accent variant"]
    PlatformCheck -->|"No"| PlatformOutline["Render platform with outline variant"]
    PlatformAccent --> IconCheck{{"showIcons enabled?"}}
    PlatformOutline --> IconCheck
    IconCheck -->|"Yes"| ResolveIcon["Resolve small platform icon"]
    IconCheck -->|"No"| NoIcon["Omit left icon"]
    ResolveIcon --> Complete["Render platform label"]
    NoIcon --> Complete
    Complete --> End["Filter controls ready"]
```

### Option Ordering

The All Platforms button is always rendered first. Configured platform buttons follow in the order supplied by `platforms`; the component does not sort, deduplicate, or transform that array.

Each platform button uses `platform.value` as its React key and displays `platform.label` as its visible text. Therefore, platform values should be stable and unique within the supplied list.

## Selection Flow

Selection is controlled by the consumer. Clicking a button does not mutate internal component state. Instead, it calls the callback with the corresponding selection value.

```mermaid
sequenceDiagram
    participant User as User
    participant Filter as Platform Filter
    participant Consumer as Parent Feature
    participant Data as Filtered View
    User->>Filter: Click All Platforms
    Filter->>Consumer: onPlatformChange("all")
    Consumer->>Consumer: Update selectedPlatform
    Consumer->>Data: Recompute or reload data
    Data-->>User: Show all platform results
    User->>Filter: Click a platform option
    Filter->>Consumer: onPlatformChange(platform.value)
    Consumer->>Consumer: Update selectedPlatform
    Consumer->>Data: Recompute or reload data
    Data-->>User: Show results for the selected platform
```

The component reflects the new selection on the next render when the parent passes the updated `selectedPlatform` value. If the parent does not update that prop, the callback still fires, but the visual active state remains unchanged.

## Visual State and Interaction

### Active State

- The All Platforms button uses the `accent` variant when `selectedPlatform` is `all`.
- A platform button uses the `accent` variant when its `value` equals `selectedPlatform`.
- Non-selected buttons use the `outline` variant.
- The same comparison logic supports arbitrary platform values without requiring a platform-specific enum in this component.

### Icons

When `showIcons` is `true`, each platform button receives the result of `getSmallPlatformIcon(platform.value)` through the shared button's `leftIcon` property. When `showIcons` is `false`, `leftIcon` is explicitly omitted.

The All Platforms button does not request a platform icon. Its label is always text-only.

### Sizing and Layout

The container applies wrapping flex layout, centered alignment, and a gap between controls. The `size` prop is forwarded unchanged to all buttons, allowing callers to use the legacy compact size or the default button size consistently across the entire filter.

The optional `className` is appended to the built-in container classes. Consumers can use it to add layout or spacing behavior without replacing the component's base layout.

## Data and Dependency Flow

```mermaid
flowchart TD
    Config["PlatformConfig array"] --> Values["platform.value"]
    Config --> Labels["platform.label"]
    Values --> Compare["Compare with selectedPlatform"]
    Values --> Icon["getSmallPlatformIcon"]
    Labels --> Text["Button label"]
    Selected["selectedPlatform"] --> Compare
    Compare --> Variant["accent or outline"]
    Change["User click"] --> Callback["onPlatformChange"]
    Callback --> ParentState["Parent-owned state"]
    ParentState --> Selected
```

The component only derives rendering information from its props. No network, storage, event bus, or asynchronous dependency is involved in the selection interaction.

## Usage Pattern

A consumer should keep the selected value in its own state and pass both the value and the change handler to Platform Filter.

```tsx
const [selectedPlatform, setSelectedPlatform] = useState('all');

<PlatformFilterComponent
  selectedPlatform={selectedPlatform}
  onPlatformChange={setSelectedPlatform}
  platforms={platforms}
  showIcons
  size="default"
/>
```

The example demonstrates the data flow only: the parent remains responsible for using `selectedPlatform` to filter or query its content. The platform list should contain objects compatible with `PlatformConfig`, including the `value` and `label` fields consumed by this component.

## Edge Cases

- **Empty platform list:** The component still renders All Platforms because `platforms` defaults to an empty array.
- **Unknown selected value:** If `selectedPlatform` does not equal `all` or any supplied platform value, every button renders with the `outline` variant.
- **Duplicate platform values:** React keys and selection comparisons become ambiguous. Callers should provide unique values.
- **Missing icon mapping:** The icon utility determines the result for a platform value. The component does not provide a fallback or validate the returned icon.
- **Stale parent state:** A callback invocation alone does not change the active button. The parent must pass the new selection back through `selectedPlatform`.
- **Long labels or many platforms:** The flex-wrap container allows buttons to flow onto multiple lines; label truncation or responsive behavior is delegated to the shared button styles.

## Accessibility Considerations

The component uses semantic button controls and sets `type="button"` on every option, preventing accidental form submission when the filter is placed inside a form. Visible labels identify every option, including the aggregate All Platforms choice.

The active state is communicated through the button variant. Consumers and the shared `Button` implementation should ensure that the accent and outline variants have sufficient contrast and that focus styles remain visible. This component itself does not add an explicit ARIA selected state or keyboard event handler; native button keyboard behavior is provided by the shared button implementation.

## Testing Guidance

Tests for a consumer or component test suite should verify:

1. All Platforms renders even when `platforms` is empty.
2. Every configured platform renders its label in the supplied order.
3. Clicking All Platforms calls `onPlatformChange` with `all`.
4. Clicking a platform calls `onPlatformChange` with that platform's `value`.
5. The selected option uses the accent variant and other options use the outline variant.
6. `showIcons={false}` does not pass a platform icon to the platform buttons.
7. The requested `size` and additional `className` reach the rendered controls and container.
8. Updating `selectedPlatform` changes the highlighted option without requiring internal state.

## Maintenance Notes

Platform Filter intentionally relies on shared platform and UI primitives rather than defining local icon or platform registries. When platform presentation changes, inspect the `PlatformConfig` type, the `getSmallPlatformIcon` utility, and the shared `Button` contract before changing this component.

The component's public behavior is concentrated in one exported interface and one exported function. Changes to the callback values, the special `all` value, or the `PlatformConfig` fields can affect every frontend consumer that uses the published frontend-core library, so such changes should be treated as API changes.
