# Ui Input Interactive Key

The Ui Input Interactive Key module is a small, composable set of React and TypeScript primitives from the `@flamingo-stack/openframe-frontend-core` package. It covers four related presentation concerns:

- Form-style text and range input through `Input`.
- Select-like controls that open custom popups through `InputTrigger`.
- Hover-aware, optionally clickable content containers through `InteractiveCard`.
- Sighted-user keyboard guidance through `KeyHint` and `KeyHints`.

Together, these components provide consistent OpenFrame field visuals, loading behavior, adornments, interaction affordances, and keyboard hints without coupling a consumer to a specific page or feature.

## Module Scope

The module contains four public component contracts:

| Component | Source file | Primary responsibility |
| --- | --- | --- |
| `Input` | [`input.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/input.tsx) | Styled native input, range control, field labels, status messages, adornments, pending state, and loading-scope rendering. |
| `InputTrigger` | [`input-trigger.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/input-trigger.tsx) | Button-based field trigger for popovers, menus, calendars, and other non-`Select` overlays. |
| `InteractiveCard` | [`interactive-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/interactive-card.tsx) | Generic card container with optional click handling and hover accent behavior. |
| `KeyHint` and `KeyHints` | [`key-hints.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/key-hints.tsx) | Data contract and visual footer for keyboard shortcut descriptions. |

## Architecture Overview

The components are independent at runtime, but share the module's visual conventions and utility composition pattern. `Input` and `InputTrigger` use loading-scope infrastructure and field primitives, while `InteractiveCard` and `KeyHints` focus on interaction feedback and supporting text.

```mermaid
flowchart LR
    Consumer["Feature or Page"] --> Input["Input"]
    Consumer --> Trigger["InputTrigger"]
    Consumer --> Card["InteractiveCard"]
    Consumer --> Hints["KeyHints"]
    Input --> Field["Field Wrapper and Label"]
    Input --> Loading["Loading Scope"]
    Trigger --> Button["Field Button"]
    Trigger --> Loading
    Card --> Hover["Click and Hover Feedback"]
    Hints --> Keyboard["Keyboard Guidance"]
```

### Design Boundaries

- Use `Input` when the user types into a native input or manipulates a range slider.
- Use `InputTrigger` when a field-shaped button opens a custom surface such as a popover or action menu.
- Use `InteractiveCard` for a content container whose click behavior is optional and whose children should respond to hover styling.
- Use `KeyHints` below a keyboard-navigable list or command surface. Its content is intentionally hidden from assistive technology because the list's semantic roles should describe navigation.

## Input

`InputProps` extends the native `InputHTMLAttributes<HTMLInputElement>`, so standard HTML input properties remain available. The additional props provide field presentation and state management:

| Prop | Type | Behavior |
| --- | --- | --- |
| `invalid` | `boolean` | Forces the error border and focus ring. |
| `startAdornment` | `ReactNode` | Renders a leading icon or control inside the field. |
| `endAdornment` | `ReactNode` | Renders a trailing icon or control when no pending spinner is shown. |
| `label` | `string` | Adds a field label through the field wrapper. |
| `labelVariant` | `'default' \| 'large'` | Selects the label scale used by the wrapper. |
| `error` | `string` | Adds a status message below the field. |
| `errorVariant` | `'error' \| 'warning' \| 'success' \| 'muted'` | Controls status color. Error and warning variants also make the field invalid when `error` is present. |
| `pending` | `boolean` | Shows an animated trailing spinner for an operation acting on the entered value. |
| `loading` | `boolean` | Deprecated alias for `pending`. |
| `userValue` | `boolean` | Keeps the entered value visible during a loading scope, which is useful for search and filter fields. |
| `density` | `'field' \| 'cell'` | Chooses the regular form-field layout or a compact table-cell layout. |

### Rendering Modes

For ordinary input types, `Input` renders a `Label` container around the native input and optional adornments. The input uses the module's standard height, radius, typography, border, focus, hover, disabled, and autofill classes. If `label` or status content is supplied, the field is composed with `FieldWrapper`.

Range inputs are intentionally treated as a separate mode. When `type="range"`, the component renders a clean slider track and thumb rather than the bordered text-field layout. A label and status message can still be supplied through `FieldWrapper`.

```mermaid
flowchart TD
    Start["Input receives props"] --> Range{{"type is range?"}}
    Range -->|"yes"| Slider["Render native range slider"]
    Range -->|"no"| Scope["Read loading scope"]
    Scope --> UserValue{{"Loading scope and userValue is false?"}}
    UserValue -->|"yes"| Skeleton["Keep input mounted and show value skeleton"]
    UserValue -->|"no"| Native["Show native input value"]
    Skeleton --> Status["Add pending spinner or end adornment"]
    Native --> Status
    Status --> Wrapper["Compose label and status with FieldWrapper"]
    Slider --> Wrapper
```

### Loading and Pending Are Different

`Input` distinguishes page or section loading from an operation performed on the current value:

- A loading scope replaces the visible value with `FieldValueSkeleton` while keeping the native input mounted. This avoids re-registration and preserves form behavior when loading ends.
- `userValue` opts a field out of that value replacement. This is intended for search or filter fields whose typed value should remain readable.
- `pending` shows a spinner as an end adornment. It does not replace the input value and takes precedence over `endAdornment`.
- `loading` still maps to the pending spinner for compatibility, but new consumers should use `pending`.

### Validation and Status Colors

`invalid` always paints the error styling. When a status message exists, only `error` and `warning` variants make the field invalid. `success` and `muted` are informational and do not change the border to an invalid state. The presence of the `error` prop itself is tracked so the field wrapper can preserve an error slot even when its value is temporarily undefined.

## Input Trigger

`InputTriggerProps` extends button attributes except for `children`. The component accepts a selected value or placeholder as explicit content:

| Prop | Type | Behavior |
| --- | --- | --- |
| `selectedLabel` | `ReactNode` | Current selection displayed as the field value. Empty, null, and undefined values use the placeholder path. |
| `placeholder` | `string` | Secondary-colored text shown when no selection exists. |
| `startIcon` | `ReactNode` | Leading icon rendered inside the field button. |
| `endIcon` | `ReactNode` | Trailing icon rendered inside the field button. |
| `invalid` | `boolean` | Sets the field invalid data attribute for styling. |

`InputTrigger` renders the shared `Button` with the `field` variant and forces `type="button"`, preventing accidental form submission. It forwards its ref as an `HTMLButtonElement`, which makes it suitable as the child of Radix-style `asChild` triggers such as popovers and dropdown menus.

When a loading scope is active, the trigger keeps its box and icons visible but replaces the selected label or placeholder with `FieldValueSkeleton`. The button also exposes `aria-busy` while loading. This differs from a normal disabled state: the trigger remains a real field-shaped trigger, with loading communicated separately.

Use `InputTrigger` for a select-shaped control that opens a custom surface. Use a dedicated select or autocomplete component for flat-list selection, and use `Button` for page-level actions.

## Interactive Card

`InteractiveCardProps` extends `HTMLAttributes<HTMLDivElement>` and requires `children`. The component supports:

| Prop | Type | Behavior |
| --- | --- | --- |
| `onClick` | `(event: React.MouseEvent<HTMLDivElement>) => void` | Handles card clicks when the card is clickable. |
| `clickable` | `boolean` | Explicitly enables or disables click and hover behavior. If omitted, it is inferred from `onClick`. |
| `hoverAccentColor` | `string` | Applies a custom hover color to the border, `h3` titles, and primary text outside buttons. |
| `className` | `string` | Adds consumer styling alongside the component classes. |

The component forwards its `HTMLDivElement` ref and preserves additional div attributes. With click behavior enabled, it adds a pointer cursor and group class. Without a custom accent, hover styling is expressed through utility classes. With `hoverAccentColor`, mouse-enter and mouse-leave handlers imperatively update the border and matching descendant text, while button text is excluded from the primary-text update.

```mermaid
stateDiagram-v2
    [*] --> Static
    Static --> Clickable: onClick or clickable true
    Clickable --> Hovered: pointer enters
    Hovered --> Clickable: pointer leaves
    Clickable --> Activated: click
    Activated --> Clickable: handler returns
    Static --> [*]
```

### Interaction Considerations

`InteractiveCard` is a presentational `div`, not a native button or link. Consumers that need keyboard activation, semantic navigation, or a focus target should provide those semantics in the card content or choose an appropriate semantic control. The component's `onClick` handler is gated by the calculated `isClickable` value, so passing an `onClick` callback alone enables the interaction by default.

## Key Hint

`KeyHint` is the data shape used by `KeyHints`:

```typescript
interface KeyHint {
  keys: string;
  does: string;
}
```

`keys` contains the displayed shortcut, such as `↑↓`, `↵`, or `esc`. `does` describes the action, such as `move`, `choose`, or `close`.

`KeyHints` accepts a readonly array of hints and an optional class name. It renders a compact, bordered footer with each shortcut in a `kbd` element followed by its description. The root has `aria-hidden`, intentionally making the footer visual guidance for sighted keyboard users rather than an additional screen-reader instruction source.

```mermaid
flowchart LR
    Menu["Keyboard Navigable List"] --> Hints["KeyHints"]
    Hints --> Move["Move hint"]
    Hints --> Choose["Choose hint"]
    Hints --> Close["Close hint"]
    Menu --> Semantics["List roles describe navigation to assistive technology"]
```

## Component Interaction Patterns

### Custom Popup Field

A common composition is `InputTrigger` as the trigger for a custom popup. The trigger supplies the field visuals and selected-label behavior, while the popup owns its menu, calendar, or action semantics. `KeyHints` can be placed at the bottom of a command-style popup when keyboard guidance is useful.

### Form Field With Feedback

`Input` can be composed with a label, adornments, and a status message. Use `pending` for validation or lookup work that acts on the current value, and use a loading scope when the surrounding page is loading data.

### Clickable Summary Card

`InteractiveCard` provides a shared hover treatment for summary content. The caller owns navigation or state changes in `onClick`, and can opt out of interactivity with `clickable={false}` even if a callback is present.

## Accessibility and State Contract

- `Input` remains a native input, preserving browser input behavior and ref access.
- `InputTrigger` remains a native button and defaults to `type="button"` to avoid unintended form submission.
- Loading fields keep their native input mounted while changing the visible presentation, reducing form lifecycle disruption.
- `InputTrigger` exposes `aria-busy` during loading.
- `KeyHints` is hidden from assistive technology by design; the interactive list or command surface must provide the semantic keyboard model.
- `InteractiveCard` does not automatically become a keyboard-native control. Add suitable semantics when the card itself is the interaction target.

## Styling and Extension Points

The module centralizes visual behavior through existing primitives and utility composition:

- `cn` merges conditional classes and consumer overrides.
- `FieldWrapper`, `Label`, and field sizing constants provide consistent input structure.
- `Button` supplies the field-trigger shell.
- `FieldValueSkeleton` supplies loading-value presentation.
- OpenFrame design tokens such as `ods-accent`, `ods-border`, and `ods-text-primary` define theme-aware colors.

Consumers should prefer the documented props and composition points over overriding internal descendants. In particular, use `startAdornment` and `endAdornment` for input decoration, `selectedLabel` and `placeholder` for trigger content, and `hoverAccentColor` for card-specific hover branding.

## Package Context

The components are part of the published `@flamingo-stack/openframe-frontend-core` artifact. The repository's ecosystem metadata lists the release version as `0.0.108`; downstream frontend applications consume this package as a shared UI library. The component source is maintained in the OpenFrame OSS Library repository linked above.
