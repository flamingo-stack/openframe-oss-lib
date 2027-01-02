# Start With Openframe Button

The Start With Openframe Button module provides a reusable React button for promoting OpenFrame actions, such as starting a free trial, from a Flamingo header or hero section. It combines the shared button primitive with the OpenFrame logo and a Beta status badge, while exposing a small set of visual modes, sizing options, loading behavior, and cyan-mode color overrides.

The module is implemented in `openframe-frontend-core/src/components/features/start-with-openframe-button.tsx` and exports the `StartWithOpenFrameButtonProps` interface together with the `StartWithOpenFrameButton` component.

## Purpose and Scope

The Start With Openframe Button standardizes a prominent call-to-action across frontend surfaces. Its responsibilities are limited to presentation and button configuration:

- Render a shared `Button` with a consistent OpenFrame logo on the left.
- Render a `Beta` `StatusBadge` on the right.
- Select the shared button variant and utility classes from a named visual mode.
- Translate the feature-specific `buttonSize` API into the shared button size API.
- Forward standard button properties and the React ref to the underlying button.
- Suppress the logo while the shared button is loading.

The component does not implement navigation, trial creation, authentication, analytics, or asynchronous state management. Consumers provide those behaviors through the inherited button properties and their own event handlers.

## Module Position

The module belongs to the frontend feature component layer. It depends on shared UI and icon primitives rather than communicating directly with backend services.

```mermaid
flowchart LR
    Consumer["Page or Header Consumer"] --> StartButton["Start With Openframe Button"]
    StartButton --> SharedButton["Shared Button Primitive"]
    StartButton --> OpenframeLogo["OpenFrame Logo Icon"]
    StartButton --> StatusBadge["Status Badge"]
    SharedButton --> Browser["Rendered Button"]
    OpenframeLogo --> Browser
    StatusBadge --> Browser
```

## Public API

### Start With Openframe Button Props

`StartWithOpenFrameButtonProps` extends `ButtonProps` while intentionally replacing the shared button's `variant`, `size`, and `leftIcon` properties. This keeps mode, feature-specific sizing, and logo rendering under the component's control.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `children` | `ReactNode` | `Start Free Trial` | Button label or custom button content. |
| `mode` | `outline`, `yellow`, `pink`, `purple`, or `cyan` | `outline` | Selects the button color treatment and logo colors. |
| `buttonSize` | `sm`, `md`, or `lg` | Not set | Feature-level size choice mapped to the shared `Button` size API. |
| `loading` | `boolean` | `false` | Passed to the shared button to represent an in-progress action. |
| `buttonBackgroundColor` | `string` | Not set | Custom background color used by cyan mode when supplied. |
| `buttonTextColor` | `string` | Not set | Custom text color used by cyan mode when supplied. |
| Inherited button props | `ButtonProps` excluding `variant`, `size`, and `leftIcon` | Depends on the shared button | Supports standard button attributes, event handlers, refs, and other shared button behavior. |

The component forwards a ref typed as `HTMLButtonElement` through `forwardRef`.

## Visual Modes

The component derives three internal mode groups from the five public values:

| Public mode | Shared variant | Base treatment | Logo lower path | Logo upper path |
| --- | --- | --- | --- | --- |
| `outline` | `outline` | No feature-specific filled color class | `var(--ods-open-yellow-base)` | `var(--ods-system-greys-white)` |
| `yellow` | `accent` | Accent background, hover, text, and border classes | `var(--ods-system-greys-white)` | `var(--ods-system-greys-black)` |
| `pink` | `accent` | Flamingo pink background, hover, text, and border classes | `var(--ods-system-greys-white)` | `var(--ods-system-greys-black)` |
| `purple` | `accent` | Same treatment as `pink` | `var(--ods-system-greys-white)` | `var(--ods-system-greys-black)` |
| `cyan` | `accent` | Flamingo cyan background, hover, text, and border classes | `#ffffff` | `#1A1A1A` |

`purple` is intentionally grouped with `pink` in the implementation. Although it is a separate public mode, it currently receives the same classes and logo colors as `pink`.

### Custom Cyan Colors

The `buttonBackgroundColor` and `buttonTextColor` properties are applied only when the selected mode is `cyan` and at least one override is provided. The component creates an inline style containing the supplied `backgroundColor` and `color` values. These properties have no effect in `outline`, `yellow`, `pink`, or `purple` modes.

## Size Mapping

The feature API uses `buttonSize` so it can remain independent of the shared button's `size` property, which is omitted from the public props. The mapping is:

```text
buttonSize = "sm"  -> Button size = "small-legacy"
buttonSize = "md"  -> Button size = "default"
buttonSize = "lg"  -> Button size = "default"
buttonSize omitted  -> Button size is undefined
```

The current implementation maps both `md` and `lg` to `default`. It does not create a distinct large shared-button size.

## Rendering Architecture

The component is a thin composition layer. It calculates visual configuration first, then passes the resulting values to the shared `Button`.

```mermaid
flowchart TD
    Props["Component Props"] --> Defaults["Apply Defaults"]
    Defaults --> Mode["Resolve Mode"]
    Defaults --> Size["Map buttonSize"]
    Mode --> Styling["Select Variant, Classes, and Logo Colors"]
    Mode --> CustomStyle["Apply Optional Cyan Colors"]
    Size --> Shared["Configure Shared Button"]
    Styling --> Shared
    CustomStyle --> Shared
    Loading["loading"] --> Shared
    Shared --> LeftIcon["OpenFrame Logo when Not Loading"]
    Shared --> Label["children"]
    Shared --> RightIcon["Beta Status Badge"]
    LeftIcon --> Output["Rendered Call-to-Action"]
    Label --> Output
    RightIcon --> Output
```

## Request And Rendering Flow

The button does not make a network request itself. A consumer supplies an event handler through the inherited `ButtonProps`, and the shared button manages the DOM interaction and loading presentation.

```mermaid
sequenceDiagram
    participant Consumer as Page or Header
    participant StartButton as Start With Openframe Button
    participant Button as Shared Button
    participant User as User
    Consumer->>StartButton: Render props and action handler
    StartButton->>StartButton: Resolve mode, size, and icon colors
    StartButton->>Button: Pass label, icons, loading, and handler
    Button-->>User: Display call-to-action
    User->>Button: Activate button
    Button-->>Consumer: Invoke supplied handler
    Consumer->>StartButton: Re-render with loading when needed
    StartButton->>Button: Pass loading and omit left logo
```

## Component Interaction Details

### Shared Button

The component delegates button semantics and general interaction behavior to the shared `Button`. It passes:

- The forwarded `HTMLButtonElement` ref.
- All remaining inherited props.
- The mapped shared `size`.
- The mode-selected shared `variant`.
- The `loading` state.
- Combined mode and consumer class names.
- Optional custom inline styles.
- The OpenFrame logo as `leftIcon` when not loading.
- The Beta badge as `rightIcon`.

Because `variant`, `size`, and `leftIcon` are omitted from `StartWithOpenFrameButtonProps`, consumers cannot accidentally replace the component's primary visual contract through those properties.

### OpenFrame Logo Icon

`OpenframeLogoIcon` is rendered at `h-5 w-5`. Its two path colors are selected according to the current mode to maintain contrast against the button treatment. The logo is not supplied as the left icon while `loading` is true.

### Beta Status Badge

A `StatusBadge` is always supplied as the right icon with the following fixed configuration:

- Text: `Beta`
- Variant: `button`
- Color scheme: `yellow`

The Start With Openframe Button does not expose props for changing or removing this badge.

## Class Name Composition

The component uses the shared `cn` utility to combine the mode-specific classes with a consumer-provided `className`:

```text
className = cn(modeClassName, className)
```

This allows a consumer to add classes without replacing the selected mode treatment. The component supplies an empty mode class string for `outline`, leaving the shared outline variant responsible for the default appearance.

## Loading Behavior

When `loading` is false, the button receives the OpenFrame logo as its left icon. When `loading` is true:

1. The `loading` property is passed to the shared `Button`.
2. The `leftIcon` property is set to `undefined`.
3. The shared button controls the loading presentation according to its own implementation.
4. The Beta badge remains configured as the right icon by this component.

The component does not disable the button independently, create a spinner, or manage the loading state. Those details belong to the shared button and the consuming feature.

## Usage Examples

### Default Trial Button

```tsx
<StartWithOpenFrameButton onClick={handleStartTrial} />
```

This renders the default `Start Free Trial` label in `outline` mode.

### Filled Yellow Button

```tsx
<StartWithOpenFrameButton mode="yellow" buttonSize="lg">
  Start With Openframe
</StartWithOpenFrameButton>
```

The `lg` feature size currently maps to the shared button's `default` size.

### Cyan Button With Custom Colors

```tsx
<StartWithOpenFrameButton
  mode="cyan"
  buttonBackgroundColor="#00AFC7"
  buttonTextColor="#1A1A1A"
>
  Start Free Trial
</StartWithOpenFrameButton>
```

Custom background and text colors are interpreted by the component only for `cyan` mode.

### Loading State With a Ref

```tsx
const buttonRef = useRef<HTMLButtonElement>(null);

<StartWithOpenFrameButton
  ref={buttonRef}
  loading={isStartingTrial}
  onClick={handleStartTrial}
/>
```

The forwarded ref points to the underlying button element, while the component removes the logo from the left-icon slot during loading.

## Accessibility And Interaction Considerations

The component inherits semantic and accessibility behavior from the shared `Button` and native button props. Consumers should:

- Provide an action handler that matches the button's purpose.
- Use a clear custom `children` label when `Start Free Trial` is not accurate.
- Preserve the loading state for the duration of the asynchronous action.
- Avoid relying on color alone to communicate the action, since the visible label remains the primary cue.
- Use the forwarded ref only for legitimate focus or DOM interaction needs.

The source does not add an `aria-label`, tooltip, navigation target, or analytics metadata. Those should be supplied by the consumer or shared button contract where appropriate.

## Maintenance Notes

- Keep `StartWithOpenFrameButtonProps` aligned with the shared `ButtonProps` contract when the shared button changes.
- Preserve the omission of `variant`, `size`, and `leftIcon` unless the feature is intentionally redesigned to allow consumer overrides.
- If `purple` should differ from `pink`, split the `isPink` grouping and define its classes and logo colors explicitly.
- If a distinct large size becomes available in the shared button, update the `lg` mapping rather than assuming `default` remains correct.
- If the Beta indicator becomes configurable, add an explicit prop and document its interaction with the fixed right-icon configuration.
- Keep custom inline color overrides scoped to the intended mode so other branded treatments remain consistent.

## Summary

The Start With Openframe Button is a focused presentation component that turns the shared button primitive into a consistent OpenFrame call-to-action. Its behavior is determined by five mode values, a feature-specific size mapping, an optional loading state, and optional cyan colors. Navigation and business actions remain outside the module, allowing the same visual component to be reused across headers, hero sections, and other frontend surfaces.
