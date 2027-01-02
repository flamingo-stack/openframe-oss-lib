# Switch Block

The Switch Block module provides a reusable, bordered settings row for boolean options in the OpenFrame frontend. It combines the interactive `Switch` control with an optional icon, a label, and supporting description text while preserving a single controlled state contract.

The module contains one public component, `SwitchBlock`, and its public props contract, `SwitchBlockProps`. It is located in `openframe-frontend-core/src/components/ui/switch-block.tsx` and is part of the `ui-sticky-store-super-switch` area of the frontend component library.

## Purpose and Scope

Switch Block standardizes a common settings pattern:

- A switch control at the leading edge.
- Optional product or feature iconography.
- A primary label associated with the switch.
- Optional secondary description text.
- Disabled and loading states delegated to the underlying switch.
- A caller-owned boolean value and change handler.

The component is presentational and controlled. It does not own the setting value, persist changes, perform asynchronous work, or decide whether a setting is allowed to change. Consumers provide those behaviors through `checked`, `onCheckedChange`, `disabled`, and `loading`.

## Position in the Frontend Library

Switch Block sits above lower-level frontend utilities and the base `Switch` control. Its immediate responsibility is layout and accessibility composition rather than switch mechanics.

```mermaid
flowchart TD
    Consumer["Feature or settings consumer"] --> SwitchBlock["Switch Block"]
    SwitchBlock --> Switch["Base Switch control"]
    SwitchBlock --> ClassMerge["cn class merge utility"]
    SwitchBlock --> ReactId["React useId"]
    SwitchBlock --> VisualRow["Bordered settings row"]
```

The parent documentation file for the surrounding UI group is [Ui Sticky Store Strip Super Switch](ui-sticky-store-strip-super-switch.md). Switch Block should remain focused on the row-level composition; persistence, feature policy, and domain-specific behavior belong to its consumers.

## Component Architecture

`SwitchBlock` renders one outer row with three logical regions:

1. The controlled `Switch` receives the state, event handler, identifier, disabled state, loading state, and description relationship.
2. The optional icon is rendered in a non-shrinking wrapper so it remains visible when the text column becomes narrow.
3. The text column contains a label and, when supplied, a description.

The text column uses a flexible layout with `min-w-0`, allowing long labels and descriptions to participate in the row's available width without forcing the entire block wider.

```mermaid
flowchart LR
    Props["SwitchBlockProps"] --> State["checked and onCheckedChange"]
    Props --> Content["label, description, and icon"]
    Props --> Options["disabled, loading, id, and className"]
    State --> Control["Switch"]
    Options --> Control
    Options --> Row["Outer row classes"]
    Content --> Icon["Optional icon"]
    Content --> Text["Label and description column"]
    Control --> Row
    Icon --> Row
    Text --> Row
```

## Public API

### `SwitchBlockProps`

`SwitchBlockProps` is exported from the same module as `SwitchBlock`.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `label` | `ReactNode` | Required | The primary text or content for the setting. It is rendered in a native label associated with the switch. |
| `description` | `ReactNode` | `undefined` | Optional supporting line rendered beneath the label. |
| `icon` | `ReactNode` | `undefined` | Optional product or feature mark rendered between the switch and text. |
| `checked` | `boolean` | Required | Current controlled switch state. |
| `onCheckedChange` | `(checked: boolean) => void` | Required | Callback invoked by the underlying switch when its state changes. |
| `disabled` | `boolean` | `false` | Prevents interaction and changes the label cursor to a not-allowed state. |
| `loading` | `boolean` | `false` | Passes a loading state to the underlying switch while leaving the label and description visible. |
| `id` | `string` | Generated | Optional switch identifier supplied by the consumer. |
| `className` | `string` | `undefined` | Optional classes merged with the component's default outer-row classes. |

Because `label`, `description`, and `icon` are `ReactNode` values, consumers may supply plain text or already-composed inline content. The component does not interpret or transform those values.

## Rendering and Accessibility

### Identifier Generation

When `id` is omitted, the component calls React's `useId` to create a stable identifier for the rendered switch. When `id` is supplied, that value is used instead. The same identifier is assigned to the switch and the label's `htmlFor` attribute, making the label a second activation target for the control.

The description identifier is derived as `${switchId}-description`. The switch receives `aria-describedby` only when a description is present, so assistive technology can associate the supporting text without adding an empty reference.

```mermaid
sequenceDiagram
    participant Consumer as Consumer
    participant Block as Switch Block
    participant React as React useId
    participant Control as Switch
    participant Assistive as Assistive technology
    Consumer->>Block: Render with props
    alt id is provided
        Block->>Block: Use supplied id
    else id is omitted
        Block->>React: Request generated id
        React-->>Block: Return switch id
    end
    Block->>Control: Set id and controlled state
    Block->>Control: Set aria-describedby when description exists
    Assistive->>Control: Read label and optional description relationship
```

### Label Relationship

The label is rendered after the switch and points to the same identifier through `htmlFor`. The component therefore supports both direct switch interaction and label-based activation. A description is rendered as a `span` with the derived identifier and is referenced only when supplied.

### Disabled and Loading States

`disabled` is passed directly to `Switch`, preventing interaction according to the base control's behavior. The row still renders its content, and the label receives a `cursor-not-allowed` class for visual feedback.

`loading` is also passed directly to `Switch`. The component's contract describes this as a state where the switch is still being read while the surrounding words remain meaningful. Switch Block itself does not change the value or replace the label with a skeleton.

## Styling and Layout

The default outer row uses utility classes for the following visual and layout characteristics:

- Full available width.
- Horizontal flex layout with aligned items.
- Consistent spacing based on the design-system spacing variables.
- Rounded border and panel background tokens.
- Horizontal and vertical padding based on design-system spacing variables.
- A flexible text column that can shrink.

The final `className` is passed through `cn`, which combines conditional class values and merges Tailwind-style conflicts. Consumer classes therefore extend or override the default row styling according to the behavior of the shared class-merging utility.

The icon wrapper uses `shrink-0`, while the text wrapper uses `min-w-0 flex-1`. This pairing keeps the icon's footprint stable and gives the text the remaining row width.

## Data and Event Flow

Switch Block follows a unidirectional controlled-component flow. The parent owns the value, renders the block, and updates the value in response to the callback.

```mermaid
flowchart TD
    Owner["State owner"] -->|"checked"| Block["Switch Block"]
    Block -->|"checked"| Control["Switch"]
    User["User interaction"] --> Control
    Control -->|"onCheckedChange checked"| Block
    Block -->|"forward callback"| Owner
    Owner -->|"updated state"| Block
```

A typical integration keeps persistence outside the component:

```tsx
<SwitchBlock
  label="Example setting"
  description="Controls whether the feature is enabled."
  checked={isEnabled}
  onCheckedChange={setIsEnabled}
/>
```

The example demonstrates the controlled contract only. A real consumer may wrap the callback with validation, optimistic updates, persistence, or error handling as required by its feature.

## Interaction Process

```mermaid
flowchart TD
    Render["Render Switch Block"] --> ResolveId["Resolve supplied or generated id"]
    ResolveId --> RenderControl["Render controlled Switch"]
    RenderControl --> Wait["Wait for user interaction"]
    Wait --> Toggle["User toggles switch or label"]
    Toggle --> Callback["Switch calls onCheckedChange"]
    Callback --> Owner["Consumer updates state"]
    Owner --> Rerender["Switch Block re-renders with new checked value"]
    Rerender --> Wait
```

The component does not infer a new value itself and does not synchronize with external storage. This keeps event ownership explicit and makes the block reusable in settings panels, onboarding flows, and feature configuration surfaces.

## Integration Guidance

### Controlled Usage

Always provide both `checked` and `onCheckedChange`. Treat `checked` as the source of truth and use the callback to update the owning state.

### Stable Custom Identifiers

Provide `id` when the surrounding page needs a predictable identifier for testing, deep integration, or additional accessibility relationships. Omit it when no external reference is needed and allow React to generate an identifier.

### Descriptions

Use `description` for concise supporting information that clarifies the effect of the setting. When present, it is automatically associated with the switch through `aria-describedby`; consumers do not need to construct that relationship manually.

### Icons

Use `icon` for a compact visual mark that helps identify a product or feature. The component reserves space for the icon but does not provide an icon, size, or color policy.

### Loading

Use `loading` while the current setting is being resolved. Keep the label and description meaningful because Switch Block intentionally leaves the words visible while the control communicates loading.

## Related Implementation Artifacts

The code graph identifies the following verified artifacts for this component:

- `openframe-frontend-core/src/components/ui/switch-block.tsx` — public props and component implementation.
- `openframe-frontend-core/src/components/ui/__tests__/switch-block.test.tsx` — component test file importing Switch Block.
- `openframe-frontend-core/src/stories/SwitchBlock.stories.tsx` — story file importing Switch Block.
- `openframe-frontend-core/src/utils/cn` — class composition utility used for the outer row and label classes.
- `openframe-frontend-core/src/components/ui/switch` — base switch rendered by Switch Block.

The component is publicly exported by the `@flamingo-stack/openframe-frontend-core` package as `SwitchBlock` and `SwitchBlockProps`. The repository graph reports no fully visible external consumer rows for these symbols; because graph coverage is partial, that absence should not be interpreted as proof that no external consumer exists.

## Maintenance Considerations

When changing Switch Block, preserve the following contracts:

- Keep the component controlled through `checked` and `onCheckedChange`.
- Keep the label associated with the switch identifier.
- Keep `aria-describedby` conditional on the presence of a description.
- Preserve the generated-id fallback when consumers do not provide `id`.
- Pass disabled and loading behavior through to the base `Switch`.
- Avoid embedding persistence or domain-specific policy in this UI primitive.
- Check the component test and story artifacts when changing markup, identifiers, or state behavior.
