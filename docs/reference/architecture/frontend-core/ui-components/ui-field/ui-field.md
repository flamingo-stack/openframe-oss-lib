# Ui Field

The Ui Field module provides a small, accessibility-oriented form-field wrapper for the OpenFrame frontend. It keeps the label, optional hint, control, validation state, and supplementary label content in one predictable layout while handing the control the identifiers and ARIA attributes it needs.

The module is part of the `frontend-core` package and is implemented in `src/components/ui/field.tsx`. Its public surface is centered on `Field`, `FieldProps`, `FieldRenderProps`, and `FieldControlProps`.

## Purpose and Scope

Ui Field standardizes the relationship between a visible form label and the input that it describes. It addresses four concerns together:

- Generates a stable, unique control identifier with React `useId`.
- Exposes that identifier through a required render function so callers cannot accidentally omit it from the control.
- Connects validation errors to the control with `aria-invalid` and `aria-describedby`.
- Preserves a consistent label-row geometry for hints, badges, confidence indicators, and right-aligned counters.

Ui Field does not implement a specific input type, validation library, form state store, or submission workflow. The caller owns the control and its value management; Ui Field owns the field-level semantics and surrounding layout.

## Module Architecture

Ui Field is a composition boundary between a form consumer and several presentation primitives. The `Field` component creates the control contract, renders the label row, invokes the caller's render function, and conditionally renders the validation message.

```mermaid
flowchart TD
    Consumer["Form Consumer"] --> Field["Field Component"]
    Field --> Identity["Generated Control ID"]
    Field --> Label["Label Primitive"]
    Field --> Hint["InfoHint Primitive"]
    Field --> Required["RequiredMark Primitive"]
    Field --> Control["Caller-Owned Control"]
    Field --> Error["Validation Message"]
    Identity --> Control
    Label --> Control
    Error --> Control
```

### Component Responsibilities

| Component or type | Responsibility |
| --- | --- |
| `Field` | Coordinates layout, accessibility metadata, label content, control rendering, and error output. |
| `FieldProps` | Describes the field label, optional hint, required state, render function, error, and label-row extensions. |
| `FieldRenderProps` | Carries the generated `id` and conditional ARIA attributes to the rendered control. |
| `FieldControlProps` | Represents the same control attributes for controls that render their own input and may need an accessible label. |
| `fieldControlProps` | Selects only the field-related attributes that should be forwarded to an input, select, or textarea. |
| `Label` | Presents the field name and associates it with the generated control identifier. |
| `InfoHint` | Displays optional explanatory content without adding another line to the label layout. |
| `RequiredMark` | Visually indicates required status beside the label. |

The imported primitives are implementation dependencies of `frontend-core`; Ui Field supplies their composition and the field-specific accessibility contract.

## Public API

### `FieldProps`

`FieldProps` configures the complete field shell:

- `label: string` is the visible field name and is passed to `Label`.
- `hint?: ReactNode` adds explanatory content through an `InfoHint` next to the label.
- `required?: boolean` marks the field as required and adds `aria-required` to the control.
- `children: (props: FieldRenderProps) => ReactNode` is the required control render function.
- `error?: string | null` enables the invalid state and renders the validation message when non-empty.
- `labelExtras?: ReactNode` adds inline content after the label, such as an AI badge or confidence chip.
- `labelEnd?: ReactNode` adds right-aligned content at the end of the label row, such as a character count or shortcut hint.

The render-function requirement is intentional. A plain child node could leave the generated `htmlFor` pointing to an element that does not exist. Requiring a function makes the generated control props available at the point where the control is created.

### `FieldRenderProps`

`FieldRenderProps` is the contract for a caller-rendered control:

```typescript
interface FieldRenderProps {
  id: string;
  'aria-required'?: boolean;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
}
```

The `id` is always present. The ARIA properties are present only when their corresponding field state applies:

- `aria-required` is present when `required` is true.
- `aria-invalid` and `aria-describedby` are present when `error` contains a truthy string.
- `aria-describedby` points to the generated error paragraph, allowing assistive technology to associate the message with the control.

### `FieldControlProps`

`FieldControlProps` is a partial form of `FieldRenderProps` with an optional `aria-label`. It is intended for reusable controls that draw their own input internally. The field-related attributes should be placed on the actual input element, not only on the outer component.

```typescript
interface FieldControlProps extends Partial<FieldRenderProps> {
  'aria-label'?: string;
}
```

### `fieldControlProps`

`fieldControlProps` returns a focused subset of control attributes:

```typescript
function fieldControlProps(props: FieldControlProps): FieldControlProps {
  return {
    id: props.id,
    'aria-label': props['aria-label'],
    'aria-required': props['aria-required'],
    'aria-invalid': props['aria-invalid'],
    'aria-describedby': props['aria-describedby'],
  };
}
```

This helper prevents unrelated component props from being forwarded to the native input and gives composite controls a consistent way to select the accessibility contract.

## Rendering and Layout

The rendered structure has three logical regions:

1. A label row containing the label, required mark, optional hint, inline extras, and optional right-aligned content.
2. A control region with a small top inset.
3. An optional error paragraph associated with the control.

```mermaid
flowchart TD
    Start["Field Render Starts"] --> Row["Render Label Row"]
    Row --> Name["Render Label and Required Mark"]
    Name --> HintCheck{{"Hint Provided?"}}
    HintCheck -->|"Yes"| Hint["Render InfoHint"]
    HintCheck -->|"No"| Extras["Render Label Extras"]
    Hint --> Extras
    Extras --> EndCheck{{"Right-Aligned Content?"}}
    EndCheck -->|"Yes"| EndContent["Render labelEnd"]
    EndCheck -->|"No"| Control["Invoke children with FieldRenderProps"]
    EndContent --> Control
    Control --> ErrorCheck{{"Error Provided?"}}
    ErrorCheck -->|"Yes"| Message["Render Alert Error"]
    ErrorCheck -->|"No"| Finish["Field Complete"]
    Message --> Finish
```

The label row keeps optional content on the same horizontal line as the label. This is important in grids: placing a counter, badge, or hint in a separate row would increase that field's height and make neighboring controls start at different vertical positions.

The component intentionally does not use a full-height cell with bottom-aligned content. In a grid, that pattern can stretch a shorter field to match a sibling's error message and move its control away from its own label.

## Accessibility Model

Ui Field builds the field's accessibility relationship from one generated identifier:

```mermaid
sequenceDiagram
    participant Consumer as Form Consumer
    participant Field as Field
    participant Control as Form Control
    participant Assistive as Assistive Technology
    Consumer->>Field: Provide label, state, and render function
    Field->>Field: Generate control ID and error ID
    Field->>Control: Supply id and conditional ARIA attributes
    Field->>Control: Associate label with control ID
    Field->>Assistive: Expose label and required state
    Field->>Assistive: Expose validation message when present
```

### Label Association

`Field` passes the generated identifier to `Label` as `htmlFor`. The render function receives the same identifier and must spread it onto the actual input, select, or textarea. Clicking the visible label therefore focuses the control, and assistive technology can announce the field by name.

### Required State

When `required` is true, Ui Field renders `RequiredMark` and adds `aria-required: true` to the control. The visual mark alone is not treated as the accessibility signal; the ARIA property communicates the state to assistive technology.

### Error State

When `error` is a truthy string, Ui Field:

- Adds `aria-invalid: true` to the control.
- Creates an error identifier by appending `-error` to the control identifier.
- Adds that identifier as `aria-describedby`.
- Renders the message in a paragraph with `role="alert"`.

This combination makes the error both programmatically associated with the input and announced when it appears. A visually styled paragraph without the relationship would not reliably be announced.

## Data and State Flow

The field does not store form values or validation state. It receives state from its caller and translates that state into control metadata and visible content.

```mermaid
flowchart LR
    State["Caller Form State"] --> Props["Field Props"]
    Props --> RequiredState["Required Boolean"]
    Props --> ErrorState["Error String or Null"]
    RequiredState --> RenderProps["FieldRenderProps"]
    ErrorState --> RenderProps
    ErrorState --> ErrorView["Error View"]
    RenderProps --> NativeControl["Native or Composite Control"]
    Props --> LabelView["Label Row"]
    RenderProps --> NativeControl
```

The separation keeps responsibilities clear:

- The caller decides when a field is required or invalid.
- Ui Field derives accessibility attributes from those values.
- The control consumes the derived attributes.
- The caller continues to own value changes, validation execution, and submission behavior.

## Typical Usage

A native input should consume the render props directly:

```tsx
import { Field } from './field';
import { Input } from './input';

export function EmailField() {
  return (
    <Field
      label="Email address"
      required
      hint="Use the address associated with your account."
      error={null}
    >
      {(field) => <Input type="email" {...field} />}
    </Field>
  );
}
```

A field with validation feedback can add label-row content without changing the control alignment:

```tsx
<Field
  label="Description"
  labelExtras={<span>AI suggested</span>}
  labelEnd={<span>0 / 500</span>}
  error="Description is required."
>
  {(field) => <textarea {...field} />}
</Field>
```

For a reusable control that accepts a broader props object, select the field attributes before passing them to the native input:

```tsx
function SearchControl(props: FieldControlProps) {
  const inputProps = fieldControlProps(props);
  return <input type="search" {...inputProps} />;
}
```

The examples show the essential invariant: the object received by the render function must reach the element that actually accepts user input.

## Control Integration Contract

When integrating a control with Ui Field:

1. Use the render-function form of `children`.
2. Spread the supplied `FieldRenderProps` onto the real input element.
3. Do not replace the generated `id` with an unrelated identifier.
4. Keep `aria-describedby` on the real control when an error is present.
5. For composite controls, use `fieldControlProps` at the native input boundary.
6. Use `aria-label` only when the control has no visible label; the visible `Field` label should normally provide the accessible name.
7. Keep label badges and counters in `labelExtras` or `labelEnd` instead of creating an additional layout row.

Failure to forward the props can produce a visually correct field whose label, required state, or error message is disconnected from the actual control.

## Error and Required-State Behavior

| Input state | Control attributes | Visible output |
| --- | --- | --- |
| Default | `id` | Label and control |
| Required | `id`, `aria-required` | Label, required mark, and control |
| Invalid | `id`, `aria-invalid`, `aria-describedby` | Label, control, and alert error |
| Required and invalid | All of the above | Label, required mark, control, and alert error |

The error condition is based on the truthiness of `error`. An empty string and `null` do not render an error or add invalid-state attributes.

## Dependencies and Package Context

Ui Field is a frontend UI primitive within the `frontend-core` library. Its direct implementation dependencies are:

- React's `ReactNode` type and `useId` hook.
- The local `InfoHint` component.
- The local `Label` component.
- The local `RequiredMark` component.

It has no direct dependency on backend service modules, data-access modules, NATS, MongoDB, or form-state infrastructure. Those systems may provide data to a form elsewhere in an application, but Ui Field only renders the field boundary and accessibility metadata.

The published ecosystem identifies `@flamingo-stack/openframe-frontend-core` as the frontend package containing this module. Consumers should use the package's public export surface rather than coupling to internal implementation paths when an export is available.

## Testing and Maintenance Guidance

Tests or manual verification for Ui Field should cover:

- The generated control identifier is present on the control.
- The label's `htmlFor` value matches the control identifier.
- Required fields expose `aria-required` and render the required mark.
- Error fields expose `aria-invalid` and point `aria-describedby` to the rendered error.
- The error message uses an alert role and is omitted when there is no error.
- Hints, label extras, and label-end content stay in the label row.
- Composite controls forward the selected attributes to their actual input.
- Multiple fields receive distinct identifiers.
- A field remains top-aligned beside a sibling with a longer error message.

When changing the component, preserve the render-prop contract unless all consumers can be migrated together. In particular, removing the required render function or moving error content away from the referenced identifier can silently regress accessibility while leaving the visual layout apparently intact.

## Summary

Ui Field is the shared form-field shell for OpenFrame's frontend component library. It combines a generated label-control relationship, required and invalid semantics, live error announcement, and stable label-row layout. The component deliberately delegates input behavior and form state to its caller, making it suitable for native controls and reusable composite controls alike.
