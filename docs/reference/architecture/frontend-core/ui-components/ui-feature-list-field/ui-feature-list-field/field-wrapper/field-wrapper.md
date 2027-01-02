# Field Wrapper

The Field Wrapper sub-module standardizes the presentation and accessibility metadata surrounding a form control. It can render a label, required marker, status message, and layout container, while returning children directly when no field chrome is required.

## Source Components

The implementation is in `openframe-frontend-core/src/components/ui/field-wrapper.tsx` and defines:

- `FieldWrapperProps` — the public field-chrome contract.
- `fieldLabelId` — derives a label ID from a control ID.
- `fieldErrorId` — derives an error-message ID from a control ID.
- `FieldWrapper` — a ref-forwarding wrapper around arbitrary React children.

## Layout Decision

The component computes whether it has chrome from `label`, `error`, and `errorSlot`. If no chrome and no custom `className` are provided, it returns `children` in a fragment and adds no element to the DOM. This keeps simple controls from acquiring an unnecessary layout boundary.

If a custom class is provided without label or error content, the wrapper uses `contents` so the class can still participate in styling or placement. When field chrome exists, it uses a relative, full-width flex column. The relative positioning establishes the containing block for the out-of-flow status message.

## Labels and Required Fields

`label` is rendered above the control through the shared `Label` component. `labelVariant` defaults to `default` and can be set to `large` for screens that require a larger field title. When `htmlFor` is supplied:

- the label receives the generated ID `${htmlFor}-label`;
- the native label relationship points to the control through `htmlFor`;
- callers can use `fieldLabelId(htmlFor)` for `aria-labelledby` where native label association is insufficient.

`required` adds the shared `RequiredMark` for visual consistency. It does not replace the control's semantic `required` or `aria-required` attribute.

## Status Messages

`error` is a general status message despite the prop name. `errorVariant` selects one of four token classes:

- `error` — error color, and the default;
- `warning` — warning color;
- `success` — success color;
- `muted` — secondary text color.

The message is rendered as a single truncated line with the complete value in its native `title`. It is absolutely positioned below the wrapper using a downward translation, so it does not increase the field's normal height. Stacked forms must provide vertical spacing for the message.

When `htmlFor` is present, the message receives `${htmlFor}-error`. Callers can derive the same value through `fieldErrorId(htmlFor)` and connect the control with `aria-describedby`.

`errorSlot` reserves the wrapper structure even while `error` is empty. Use it when a message can appear later and the surrounding form must not switch layout modes between renders.

## Accessibility Relationships

```mermaid
flowchart LR
    Control["Form control"] -->|"htmlFor target"| Label["Label"]
    Control -->|"aria-labelledby"| LabelId["fieldLabelId(htmlFor)"]
    Control -->|"aria-describedby"| ErrorId["fieldErrorId(htmlFor)"]
    ErrorId --> Message["Status message"]
    Required["required prop"] --> Mark["Visual required mark"]
    Required -.->|"does not set semantics"| Control
```

The wrapper only generates IDs when `htmlFor` is available. Controls that need accessible naming or descriptions should pass matching attributes themselves; the wrapper does not automatically mutate child props.

## Ref and Styling Behavior

`FieldWrapper` uses `forwardRef<HTMLDivElement, FieldWrapperProps>`. A ref is attached to the generated wrapper when one exists. When the component returns children directly, there is no wrapper element for a ref to target.

The optional `className` applies to the outer wrapper. Error styling is selected from a fixed variant map, while layout and label styling are owned by the component and shared primitives.

## Integration Guidance

- Provide both `htmlFor` and a matching control `id` when the label should name a control.
- Add `aria-labelledby={fieldLabelId(id)}` for grouped controls that cannot be named by a native label.
- Add `aria-describedby={fieldErrorId(id)}` when the control should announce the status message.
- Set `errorSlot` when validation state is asynchronous or may arrive after the initial render.
- Leave approximately one spacing unit of clear vertical room below the field when status text may be visible.
- Apply semantic required attributes to the control; treat `required` on the wrapper as presentation only.
