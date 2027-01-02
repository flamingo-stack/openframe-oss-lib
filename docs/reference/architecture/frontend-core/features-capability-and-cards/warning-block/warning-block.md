# Warning Block

The Warning Block module provides a reusable React warning card for highlighting attention-required information in OpenFrame interfaces. It combines a warning banner header with optional, fully composable body content such as explanatory text, path lists, command rows, and other React elements.

The module is implemented in `openframe-frontend-core/src/components/features/warning-block.tsx` and exports the `WarningBlock` component together with the `WarningBlockProps` interface.

## Purpose And Scope

Warning Block standardizes the visual treatment of warnings while leaving the body structure to the consuming feature. It is responsible for:

- Rendering a bordered card with the OpenFrame Design System styling tokens.
- Displaying a title inside a highlighted warning banner.
- Providing a default alert-triangle icon.
- Allowing callers to replace or remove the icon.
- Rendering arbitrary children below the banner.
- Merging caller-provided outer-card classes with the component's base classes.

Warning Block does not manage warning state, dismissal, validation, navigation, or data loading. The parent feature determines when the block is rendered and supplies its title and body content.

## Architecture Overview

Warning Block is a small presentational component at the feature layer of `openframe-frontend-core`. It depends on React's node types, the `AlertTriangle` icon from `lucide-react`, and the shared `cn` class-name utility.

```mermaid
flowchart LR
    ParentFeature["Parent Feature"] -->|"title, icon, children, className"| WarningBlock["Warning Block"]
    WarningBlock -->|"class composition"| ClassUtility["cn Utility"]
    WarningBlock -->|"default icon"| Lucide["Lucide AlertTriangle"]
    WarningBlock -->|"rendered markup and classes"| UserInterface["OpenFrame User Interface"]
```

The component has no internal state and no side effects. Its output is determined entirely by its props and the imported default icon.

## Component Structure

The rendered structure has two visual levels:

1. An outer card container establishes the border, card background, padding, rounded corners, and vertical spacing.
2. A warning banner contains the optional icon and title. Any supplied children render after the banner as the body of the card.

```mermaid
flowchart TD
    Props["Warning Block Props"] --> Container["Outer Card Container"]
    Container --> Banner["Warning Banner"]
    Banner --> IconDecision{{"Icon Provided?"}}
    IconDecision -->|"Yes"| CustomIcon["Custom Icon"]
    IconDecision -->|"No"| DefaultIcon["Alert Triangle"]
    IconDecision -->|"Null"| NoIcon["No Icon"]
    Banner --> Title["Title"]
    Container --> Body["Optional Children"]
    Body --> Content["Description, Paths, Commands, or Other React Nodes"]
```

## Public API

### WarningBlockProps

`WarningBlockProps` defines the component's public contract.

| Property | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `title` | `React.ReactNode` | Yes | None | Content rendered in the warning banner title area. |
| `icon` | `React.ReactNode` | No | `AlertTriangle` | Icon rendered before the title. Set it to `null` to hide the icon. |
| `children` | `React.ReactNode` | No | None | Body content rendered below the banner. |
| `className` | `string` | No | None | Additional classes merged onto the outer card container. |

Because `title` and `children` accept `React.ReactNode`, callers can provide plain text, formatted content, or composed React elements. The component does not constrain the body's layout or semantics beyond the wrapper it creates.

## Rendering Behavior

### Title Rendering

The `title` value is placed in a paragraph element inside the banner. The title receives the `text-h3` typography utility, which follows the documented responsive typography behavior: 14 pixels on mobile and 18 pixels from the medium breakpoint upward. The title area also uses `min-w-0` and `flex-1` so long content can shrink within the banner rather than forcing the icon and container beyond their available width.

### Icon Selection

The component defines an `AlertTriangle` element as `DEFAULT_ICON`. JavaScript default-parameter behavior means the default icon is used when `icon` is omitted or explicitly passed as `undefined`.

The icon is rendered only when `icon != null`:

- Omitted or `undefined`: renders the default alert triangle.
- A React node: renders that node.
- `null`: renders no icon while preserving the title layout.

The icon wrapper uses `shrink-0`, preventing the icon from collapsing when the title is long.

### Children Rendering

Children render after the banner as direct content inside the card. This makes the component suitable for mixed body layouts. For example, a caller can provide a paragraph followed by a path display and a command row without requiring Warning Block to know about those domain-specific components.

If no children are supplied, the component renders only the warning banner inside the outer card.

### Class Name Composition

The outer `div` always receives the component's base classes, and the optional `className` is passed through `cn`. This allows a caller to add layout or feature-specific classes while retaining the standard Warning Block appearance. The supplied class name is applied only to the outer card, not directly to the banner or title.

## Visual Styling

The base class groups express the following design decisions:

| Area | Styling | Effect |
| --- | --- | --- |
| Outer card | `flex flex-col` | Stacks the banner and body vertically. |
| Outer card | `gap-3` | Adds the standard 12-pixel vertical gap. |
| Outer card | `rounded-[6px]` | Applies the card corner radius. |
| Outer card | `border border-ods-border` | Separates the card from surrounding content using the ODS border token. |
| Outer card | `bg-ods-card` | Uses the ODS card background token. |
| Outer card | `p-4` | Applies 16 pixels of card padding. |
| Banner | `flex items-start` | Places the icon and title in a horizontal row aligned at the top. |
| Banner | `gap-4` | Adds 16 pixels between the icon and title. |
| Banner | `overflow-hidden` | Prevents banner content from escaping its rounded bounds. |
| Banner | `rounded-[6px]` | Matches the card corner radius for the inner callout. |
| Banner | `bg-ods-warning-secondary` | Uses the muted warning background token. |
| Banner | `p-3` | Applies 12 pixels of banner padding. |
| Banner | `text-ods-warning` | Applies the warning foreground color token. |
| Title | `min-w-0 flex-1` | Allows the title to use remaining width and shrink as needed. |
| Title | `text-h3` | Applies the responsive, bold heading treatment. |

The component uses utility classes rather than inline styles, keeping visual decisions aligned with the existing design-token and utility-class system.

## Data And Interaction Flow

Warning Block has a one-way render flow. A parent assembles the props, React evaluates the component, and the resulting card is displayed. There is no event handler, state transition, asynchronous operation, or callback in the module.

```mermaid
sequenceDiagram
    participant Feature as Parent Feature
    participant Block as Warning Block
    participant Utility as cn Utility
    participant React as React Renderer
    Feature->>Block: Provide title, icon, children, and className
    Block->>Utility: Compose outer-card classes
    Utility-->>Block: Return merged class string
    Block->>Block: Resolve default icon when icon is undefined
    Block->>Block: Omit icon when icon is null
    Block->>React: Return card, banner, title, and children
    React-->>Feature: Display warning block
```

## Usage Pattern

The following example illustrates the intended composition model. It uses generic body elements so the warning block remains independent of any specific feature implementation.

```tsx
import { WarningBlock } from './warning-block';

export function DeviceWarning() {
  return (
    <WarningBlock title="Device configuration requires attention">
      <p>Review the following locations before continuing.</p>
      <ul>
        <li>Configuration directory</li>
        <li>Agent installation directory</li>
      </ul>
    </WarningBlock>
  );
}
```

A custom icon can be supplied when the warning context needs a different visual cue:

```tsx
<WarningBlock
  title="This action cannot be undone"
  icon={<span aria-hidden="true">!</span>}
>
  <p>Confirm the operation before submitting the form.</p>
</WarningBlock>
```

To preserve the title's horizontal position without an icon, pass `null`:

```tsx
<WarningBlock title="Additional information" icon={null}>
  <p>No icon is required for this notice.</p>
</WarningBlock>
```

## Composition Guidelines

- Keep `title` concise enough to work as a banner heading at narrow widths.
- Use `children` for explanatory content and feature-specific controls instead of adding domain logic to Warning Block.
- Prefer semantic body elements, such as paragraphs and lists, when supplying children.
- Pass `null` rather than an empty placeholder when the icon should be absent.
- Use `className` for placement or local layout adjustments, not to duplicate the component's standard warning treatment.
- Avoid relying on the default icon as the only indication of severity; the title and warning color treatment should communicate the message as well.

## Accessibility Considerations

Warning Block provides visual warning styling and an icon, but it does not automatically add an ARIA role, live-region behavior, heading semantics, or dismissal behavior. Consumers should select the appropriate semantics for the context in which the block is used.

In particular:

- Use meaningful title text because it is the primary visible explanation of the warning.
- Ensure custom icons do not duplicate confusing accessible text. Decorative icons should be hidden from assistive technology by the custom icon implementation when appropriate.
- If the warning is time-sensitive or must be announced immediately, the parent feature should provide the appropriate live-region behavior.
- If the title must participate in a page heading hierarchy, the consumer may need to provide heading content as a React node or use a surrounding semantic structure, since Warning Block itself renders the title in a paragraph.
- Ensure body controls supplied through `children` retain their own labels, focus behavior, and keyboard support.

## Error And Edge-Case Behavior

Warning Block intentionally performs little validation:

- A missing `title` is a TypeScript error for typed consumers, but runtime JavaScript can still provide an empty or invalid value.
- An omitted `children` value is valid and produces a banner-only card.
- An explicit `null` icon is supported and removes the icon wrapper entirely.
- A long title is allowed to flow within the flex layout; the title's `min-w-0` setting helps it remain inside the banner.
- A caller-provided class name is merged rather than replacing the base class list.

## Dependencies And Boundaries

| Dependency | Role In Warning Block |
| --- | --- |
| React type definitions | Supplies the `React.ReactNode` type for title, icon, and children. |
| `lucide-react` | Supplies the default `AlertTriangle` icon with six-pixel utility sizing. |
| Shared `cn` utility | Merges the fixed outer-card classes with an optional caller class name. |
| ODS utility classes | Provide warning colors, card colors, border styling, spacing, radius, and typography. |

Warning Block does not import feature data, API clients, stores, routing, or domain services. Its boundary is therefore easy to reuse across feature areas without coupling those areas to one another.

## Source Reference

The implementation is available in the repository source file:

[Warning Block source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/warning-block.tsx)

## Summary

Warning Block is a stateless, composable warning-card primitive. It establishes a consistent ODS warning banner, supplies a sensible alert-triangle default, supports custom or absent icons, and delegates all body composition to its caller. This design keeps the component visually consistent while allowing feature modules to express their own warning content and interaction patterns.
