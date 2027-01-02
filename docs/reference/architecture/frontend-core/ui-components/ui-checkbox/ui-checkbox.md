# Ui Checkbox

The Ui Checkbox module provides accessible, reusable checkbox controls for the OpenFrame frontend. It contains a base `Checkbox` control and a composed `CheckboxWithDescription` card for choices that need a title and supporting description.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. Its public API is intentionally small: callers provide a boolean value, receive boolean change notifications, and can opt into a loading presentation without changing the surrounding layout.

## Source Files

- [`checkbox.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/checkbox.tsx) defines `CheckboxProps`, `booleanCheckedChange`, `CHECKBOX_BOX_CLASS`, and `Checkbox`.
- [`checkbox-with-description.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/checkbox-with-description.tsx) defines `CheckboxWithDescriptionProps` and `CheckboxWithDescription`.

## Module Architecture

Ui Checkbox has a two-layer design:

1. **Checkbox** wraps Radix UI's checkbox root and indicator, normalizes Radix's three-state callback to a boolean callback, applies OpenFrame control styling, and renders a skeleton while loading.
2. **CheckboxWithDescription** composes `Checkbox` with `Label` inside a bordered card. It preserves the title and description while the checkbox itself transitions to its loading skeleton.

```mermaid
flowchart TD
    Parent["Parent Form or Settings View"] -->|"checked and onCheckedChange"| CheckboxWithDescription["CheckboxWithDescription"]
    Parent -->|"checked and onCheckedChange"| Checkbox["Checkbox"]
    CheckboxWithDescription --> Checkbox
    Checkbox --> RadixRoot["Radix Checkbox Root"]
    RadixRoot --> Indicator["Radix Checkbox Indicator"]
    Indicator --> Checkmark["Checkbox Checkmark Icon"]
    Checkbox --> LoadingScope["Loading Scope"]
    LoadingScope --> Skeleton["Unified Skeleton"]
```

## Core Components

### Checkbox

`Checkbox` is the low-level control for a binary checked state. It forwards its ref to the Radix checkbox root and accepts the Radix root properties except for the original three-state `onCheckedChange` signature.

Its visual contract is defined by `CHECKBOX_BOX_CLASS`:

- Uses the shared checkbox control size from `CONTROL_SIZE.checkbox`.
- Prevents shrinking with `shrink-0`.
- Applies rounded corners with `rounded-sm`.
- Allows a host component to add sizing or placement through `boxClassName`.

The normal rendered control includes a Radix indicator and the generated `CheckboxCheckmarkIcon`. Unchecked controls use the card background, while checked controls use the accent border and background. Focus-visible styling supplies an accent ring and offset, and disabled controls communicate their state through cursor and opacity styles.

### Checkbox With Description

`CheckboxWithDescription` is a higher-level choice card. It renders:

- A bordered, rounded card container.
- A `Checkbox` with a fixed `size-5` box and `mt-0.5` vertical alignment.
- A `Label` associated with the checkbox through `htmlFor`.
- A title and secondary description.

The component forwards a ref to the outer `div`, which lets a parent measure or otherwise interact with the complete card rather than only the checkbox control. When disabled, the card and label receive not-allowed and reduced-opacity styling.

## Public Types And Constants

### Checkbox Props

`CheckboxProps` extends Radix's checkbox-root props with the following OpenFrame-specific fields:

| Property | Type | Required | Purpose |
| --- | --- | --- | --- |
| `onCheckedChange` | `(checked: boolean) => void` | No | Receives `true` for checked and `false` for unchecked or indeterminate Radix values. |
| `boxClassName` | `string` | No | Adds classes to the checkbox box and to its loading skeleton. Use it when a host controls the box size, corners, or placement. |
| `indicatorClassName` | `string` | No | Adds classes to the checkmark icon. |
| `loading` | `boolean` | No | Replaces the checkbox with a skeleton while the checked state is being read. |

Because the type is based on Radix's root props, callers can also provide standard control properties such as `id`, `checked`, `disabled`, `name`, `required`, and `value`.

### Checkbox With Description Props

`CheckboxWithDescriptionProps` defines the complete API for the composed card:

| Property | Type | Required | Purpose |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Identifies the checkbox and connects it to the label. |
| `checked` | `boolean` | Yes | Current controlled checked state. |
| `onCheckedChange` | `(checked: boolean) => void` | Yes | Receives the next binary state. |
| `title` | `string` | Yes | Primary choice label. |
| `description` | `string` | Yes | Supporting explanation shown below the title. |
| `disabled` | `boolean` | No | Disables the checkbox and applies disabled presentation to the card. |
| `loading` | `boolean` | No | Shows the checkbox skeleton while leaving title and description visible. |
| `className` | `string` | No | Adds classes to the outer card. |

### Shared Styling Contract

`CHECKBOX_BOX_CLASS` is exported from `checkbox.tsx` and is the base class contract for a checkbox box. `CheckboxWithDescription` adds its own `CHECKBOX_WITH_DESCRIPTION_BOX_CLASS` so the control and its skeleton retain the same host-defined dimensions.

## State And Event Flow

The control is designed as a controlled component. The parent owns the boolean value, passes it through `checked`, and updates that value from `onCheckedChange`.

```mermaid
sequenceDiagram
    participant Parent as "Parent State"
    participant Checkbox as "Checkbox"
    participant Radix as "Radix Checkbox"
    participant Indicator as "Checkmark Indicator"

    Parent->>Checkbox: Render checked value
    Checkbox->>Radix: Pass checked and normalized callback
    Radix->>Checkbox: Report true, false, or indeterminate
    Checkbox->>Parent: Emit boolean value
    Parent->>Checkbox: Re-render with next checked value
    Checkbox->>Indicator: Show indicator when checked
```

`booleanCheckedChange` is the normalization boundary. Radix can report `true`, `false`, or `'indeterminate'`; Ui Checkbox deliberately exposes only binary semantics, treating every value other than `true` as `false`.

## Loading Behavior

Ui Checkbox supports loading at two levels:

- `loading={true}` on `Checkbox` immediately renders `UnifiedSkeleton` using `CHECKBOX_BOX_CLASS` plus `boxClassName`.
- An active loading scope from `useLoadingScope()` produces the same skeleton even when the local `loading` prop is not set.
- `CheckboxWithDescription` passes its `loading` prop to the nested checkbox. The card's title and description remain real content, while only the box becomes a skeleton.

This keeps the layout stable: a host-supplied box size is shared by both the interactive control and its loading representation. The loading branch does not render the Radix root, so it should be used while the value is unavailable rather than as an interactive disabled state.

```mermaid
flowchart TD
    Render["Render Checkbox"] --> Scope["Loading Scope Active?"]
    Scope -->|"Yes"| Skeleton["Render Unified Skeleton"]
    Scope -->|"No"| Local["Local loading Prop True?"]
    Local -->|"Yes"| Skeleton
    Local -->|"No"| Root["Render Radix Checkbox Root"]
    Root --> Indicator["Render Checkmark Indicator"]
```

## Styling And Composition

The base checkbox combines shared and state-specific classes:

- `peer` enables peer-based styling in surrounding UI.
- `border-ods-border` and `bg-ods-card` provide the default control appearance.
- `focus-visible:ring-2`, `focus-visible:ring-ods-accent`, and `focus-visible:ring-offset-2` provide keyboard focus feedback.
- `data-[state=checked]:border-ods-accent` and `data-[state=checked]:bg-ods-accent` style the checked state.
- Radix's disabled state applies `cursor-not-allowed` and reduced opacity.

`CheckboxWithDescription` adds `bg-ods-bg` to the nested checkbox and uses a `gap-3` card layout. Its label is connected to the control through the shared `id`, allowing users to activate the checkbox by selecting the title.

## Typical Usage

The base control is appropriate when the surrounding form already supplies a label or when a compact checkbox is needed.

```tsx
import { useState } from 'react';
import { Checkbox } from './checkbox';

export function ExamplePreference() {
  const [enabled, setEnabled] = useState(false);

  return (
    <Checkbox
      id="example-preference"
      checked={enabled}
      onCheckedChange={setEnabled}
      aria-label="Enable example preference"
    />
  );
}
```

Use the composed control when the checkbox needs a title and explanation.

```tsx
import { useState } from 'react';
import { CheckboxWithDescription } from './checkbox-with-description';

export function ExampleChoice() {
  const [selected, setSelected] = useState(false);

  return (
    <CheckboxWithDescription
      id="example-choice"
      checked={selected}
      onCheckedChange={setSelected}
      title="Example choice"
      description="A short explanation of what this choice enables."
    />
  );
}
```

## Accessibility And Interaction

- Provide a stable, unique `id` whenever using `CheckboxWithDescription`; the component uses it to connect `Label.htmlFor` to the checkbox.
- Provide an accessible name for the base `Checkbox` through a visible external label or an appropriate accessible-label attribute.
- Preserve the controlled `checked` and `onCheckedChange` pairing so assistive technology and visual state stay synchronized.
- Use `disabled` for a choice that cannot be changed. Use `loading` when the checked state is not ready; loading renders a non-interactive skeleton rather than a checkbox.
- Keep the title concise and use the description for additional context in the composed card.

## Dependencies And Boundaries

Ui Checkbox depends on the frontend core's existing primitives and styling utilities:

- `@radix-ui/react-checkbox` supplies the accessible checkbox root and indicator state model.
- `CONTROL_SIZE` supplies the shared checkbox dimensions.
- `cn` merges conditional and caller-provided class names.
- `CheckboxCheckmarkIcon` supplies the checked-state icon.
- `UnifiedSkeleton` supplies the loading placeholder.
- `useLoadingScope` propagates page or section loading state.
- `Label` supplies the associated text label used by `CheckboxWithDescription`.

The module does not own form submission, persistence, or application state. Those concerns remain with the consuming view or form layer.

## Integration Guidance

When integrating Ui Checkbox into a new view:

1. Choose `Checkbox` for a control whose label and layout are owned by the caller.
2. Choose `CheckboxWithDescription` for a self-contained titled choice card.
3. Keep the value controlled with a boolean state in the parent.
4. Pass `loading` while the initial checked value is being resolved.
5. Use `boxClassName` when the host needs a custom checkbox size, and rely on the same class being applied to the skeleton.
6. Use `className` for container-level styling on `CheckboxWithDescription`, not to replace the semantic label or state handling.

## Summary

Ui Checkbox centralizes binary checkbox semantics, Radix accessibility behavior, OpenFrame styling, and loading-state presentation. The low-level `Checkbox` is the reusable primitive; `CheckboxWithDescription` provides a consistent card-based composition for richer choices. Together they keep state handling explicit while ensuring checked, disabled, focused, and loading states have consistent visual behavior.