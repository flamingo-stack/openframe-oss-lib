# Select Button

The Select Button module provides a reusable, accessible option control for selection interfaces in OpenFrame's frontend component library. It renders a field-styled button with optional icon, image, description, tag, and selected-state feedback while preserving a consistent interaction and visual language.

The module is intentionally presentational. It receives the option content and selection state from its parent, then reports user activation through an optional callback. It does not own selection state, manage a collection of options, or perform data fetching.

## Module Location

The Select Button is implemented in `openframe-frontend-core/src/components/features/select-button.tsx` and exports the `SelectButton` component together with the `SelectButtonProps` interface.

The module is part of the `frontend-core` library, specifically the feature-component layer:

```text
frontend-core
└── features
    └── Select Button
        └── select-button.tsx
```

## Responsibilities

The Select Button has five primary responsibilities:

- Present a selectable option as a button with `role="option"`.
- Expose the option's selected and disabled states through native and ARIA attributes.
- Compose optional visual content, including an icon, image, description, and tag.
- Apply selected-state styling to the icon, description, and confirmation indicator.
- Forward a button ref and activation callback to the parent component.

Selection orchestration remains outside the module. A parent component is responsible for storing the selected value, passing `selected`, and updating that value in `onClick`.

## Architecture Overview

The component is a thin composition layer over existing frontend primitives. `Button` supplies the interactive element and field variant, `Image` provides the image shim, `Tag` renders an optional label, and `CheckCircleIcon` communicates the selected state.

```mermaid
flowchart LR
    Parent["Parent Selection UI"] -->|"selected, disabled, content"| SelectButton["Select Button"]
    SelectButton --> Button["Button primitive"]
    SelectButton --> Image["Next Image shim"]
    SelectButton --> Tag["Tag primitive"]
    SelectButton --> Check["Check Circle Icon"]
    SelectButton -->|"onClick"| Parent
```

## Public API

`SelectButtonProps` defines the complete public contract:

```typescript
export interface SelectButtonProps {
  title: string;
  description?: string;
  selected?: boolean;
  disabled?: boolean;
  icon?: React.ReactNode;
  image?: {
    src: string;
    alt: string;
  };
  tag?: string;
  tagVariant?: TagProps['variant'];
  onClick?: () => void;
  className?: string;
}
```

### Required Content

- `title`: The primary label for the option. It is rendered with truncation and also used as the label's `title` attribute.

### Optional Content

- `description`: Supporting text displayed beneath the title on content-medium layouts and larger. It is truncated and receives its own `title` attribute.
- `icon`: Arbitrary React content displayed before the text block.
- `image`: An object containing `src` and `alt`. The image is rendered in a fixed square frame with cover fitting.
- `tag`: A short label rendered after the text block.
- `tagVariant`: The visual variant passed to `Tag`. It defaults to `outline`.
- `className`: Additional classes passed to the underlying `Button`.

### State and Events

- `selected`: Controls the selected presentation and the `aria-selected` attribute. It defaults to `false`.
- `disabled`: Disables the underlying button. It defaults to `false`.
- `onClick`: Optional callback invoked when the button is activated. The callback does not receive the selected value; the parent determines the next state.
- The forwarded ref targets the underlying `HTMLButtonElement`.

## Render Structure

The rendered structure is ordered from left to right as follows:

1. An optional icon.
2. An optional image.
3. A flexible text block containing the title and, when available, the description.
4. An optional tag.
5. A selected-state check-circle icon.

```mermaid
flowchart TD
    Root["Field Button"] --> Icon["Optional Icon"]
    Root --> ImageFrame["Optional Image Frame"]
    Root --> TextBlock["Flexible Text Block"]
    TextBlock --> Title["Title"]
    TextBlock --> Description["Optional Description"]
    Root --> TagNode["Optional Tag"]
    Root --> SelectedMark["Selected Check Mark"]
```

The text block uses a flexible layout with `min-w-0` and truncation so long content does not displace the optional tag or selected indicator. The icon, image, tag, and selected indicator are non-growing elements.

## Selection Behavior

The Select Button does not toggle its own state. A typical interaction is:

```mermaid
sequenceDiagram
    participant User
    participant SelectUI as "Parent Selection UI"
    participant Button as "Select Button"
    User->>Button: Activate option
    Button-->>SelectUI: Invoke onClick
    SelectUI->>SelectUI: Update selected value
    SelectUI->>Button: Render selected state
    Button-->>User: Show accent styling and check mark
```

The selected state affects the component in three ways:

- `aria-selected` is set to `true` or `false` on the option element.
- The optional icon and description use the accent text color when selected.
- A check-circle icon is appended and uses the accent text color.

The base button receives the field variant. The component comment indicates that the selected option is intended to use an accent border and a light accent fill through the field styling system.

## Accessibility

The Select Button includes several accessibility-oriented decisions:

- The underlying control is a real button, preserving keyboard activation and native disabled behavior.
- `type="button"` prevents accidental form submission when the component is placed inside a form.
- `role="option"` identifies the control as an item in a selectable collection.
- `aria-selected` communicates selection state to assistive technology.
- Images require an explicit `alt` value through the `image` object.
- The title and description expose their full values through `title` attributes when visual truncation occurs.
- The selected check icon supplements, rather than replaces, the ARIA state.

When multiple Select Button instances are used as a collection, the parent should provide the surrounding selection semantics and keyboard model appropriate to the containing widget. The component itself only identifies each item as an option.

## Visual and Responsive Behavior

The component uses the project's utility classes and design tokens rather than embedding style definitions:

- Icons use a small size by default and grow at the content-medium breakpoint.
- Images use a fixed square frame, rounded corners, and cover fitting.
- Titles use the primary text token and a heading-level text style.
- Descriptions use secondary text when unselected and accent text when selected.
- Descriptions are hidden below the content-medium breakpoint.
- Tags remain visible and do not shrink.
- The selected check icon appears only when `selected` is true and grows at the content-medium breakpoint.

This produces a compact option on smaller layouts while retaining supporting information on larger layouts.

## Data and Control Flow

The Select Button has no direct data-source or persistence dependency. Data flows into the component as props, and the only outward flow is the activation callback.

```mermaid
flowchart TD
    OptionData["Option Data"] --> ParentState["Parent Selection State"]
    ParentState --> Props["Select Button Props"]
    Props --> Render["Render Option"]
    Render --> Interaction["User Activation"]
    Interaction --> Callback["onClick Callback"]
    Callback --> ParentState
```

This design makes the component suitable for static option lists, server-backed selectors, and controlled forms without coupling it to a particular data model.

## Dependency Relationships

The implementation imports the following local dependencies:

| Dependency | Role in Select Button |
| --- | --- |
| `../../embed-shims/next-image` | Supplies the image rendering abstraction. |
| `../../styles/image-sizes` | Provides the fixed image size used for the large logo frame. |
| `../../utils/cn` | Combines conditional utility-class names. |
| `../icons-v2-generated/signs-and-symbols/check-circle-icon` | Displays confirmation for the selected state. |
| `../ui/button` | Supplies the interactive field-styled button primitive. |
| `../ui/tag` | Renders the optional tag and accepts its visual variant. |

```mermaid
flowchart LR
    SelectButton["Select Button"] --> ImageShim["Image Shim"]
    SelectButton --> ImageSizes["Image Size Tokens"]
    SelectButton --> ClassNames["Class Name Utility"]
    SelectButton --> CheckIcon["Check Circle Icon"]
    SelectButton --> ButtonPrimitive["Button Primitive"]
    SelectButton --> TagPrimitive["Tag Primitive"]
```

These dependencies are implementation details of the `frontend-core` package. Consumers generally need only the exported `SelectButton` component and its props type.

## Example Usage

The following example demonstrates controlled selection. The parent owns the selected option and updates it in the callback.

```tsx
import { useState } from 'react';
import { SelectButton } from './select-button';

const options = [
  { id: 'cloud', title: 'Cloud', description: 'Hosted deployment' },
  { id: 'self-hosted', title: 'Self-hosted', description: 'Run it in your environment' },
];

export function DeploymentSelector() {
  const [selectedId, setSelectedId] = useState('cloud');

  return (
    <div role="listbox" aria-label="Deployment type">
      {options.map((option) => (
        <SelectButton
          key={option.id}
          title={option.title}
          description={option.description}
          selected={selectedId === option.id}
          onClick={() => setSelectedId(option.id)}
        />
      ))}
    </div>
  );
}
```

The example uses a parent collection with `role="listbox"` and passes a controlled `selected` value to each option. A production collection may need additional keyboard navigation and focus management based on the surrounding interaction requirements.

## Operational Considerations

### Controlled State

Treat `selected` as controlled input. Do not expect a click to change the visual state unless the parent re-renders with a new value.

### Disabled Options

Use `disabled` for options that must not be activated. The underlying button handles the disabled interaction state, while the parent remains responsible for deciding whether disabled options should be rendered or omitted.

### Long Content

Titles and descriptions are truncated to preserve the layout. Supply meaningful text because the visible label may not contain the complete value at narrow widths.

### Image Accessibility

When an image is provided, supply an accurate `alt` value. Decorative imagery should use an empty alternative text value rather than repeating the title.

### Collection Semantics

Because each instance uses `role="option"`, place it inside a suitable parent selection pattern and ensure that the parent manages the collection's selection and focus behavior.

## Testing Guidance

Tests for consumers or maintainers should verify:

- The title is rendered for the default configuration.
- The description is rendered when supplied and omitted when absent.
- The icon and image are rendered only when supplied.
- The tag uses the default or supplied tag variant.
- `aria-selected` reflects the `selected` prop.
- The check-circle indicator appears only for a selected option.
- The disabled prop reaches the underlying button.
- `onClick` is invoked for an enabled option and is not invoked through normal button interaction when disabled.
- A forwarded ref resolves to the underlying button element.
- Long title and description values retain their full values in title attributes.

## Summary

Select Button is a controlled, reusable option presentation component in `frontend-core`. It combines a field-styled button with optional content and explicit selection feedback, while leaving state management, collection behavior, and data loading to its parent. Its API is small, its dependencies are local UI primitives, and its ARIA attributes make the selected state available to assistive technology.
