# Types Icons

The Types Icons module defines the shared TypeScript contract for SVG-based icons in the OpenFrame frontend. Its single public component, `IconProps`, standardizes the native SVG attributes that an icon can receive while adding consistent sizing and color options.

Source: [openframe-frontend-core/src/types/icons.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/icons.ts)

## Purpose and Scope

Types Icons is a type-only module. It does not render an icon, select an icon asset, or provide a React component implementation. Instead, it gives icon components a common props shape so callers can configure SVG presentation consistently across the frontend.

The module covers three concerns:

- Native SVG behavior through React's `SVGProps<SVGSVGElement>` type.
- A custom `size` value for icon dimensions.
- A custom `color` value for icon styling.

The module intentionally excludes `width` and `height` from the inherited SVG props. Icon implementations can therefore use `size` as the single dimension input rather than accepting competing width and height values.

## Architecture Overview

The module sits at the boundary between consumers of the frontend core package and concrete SVG icon components. It contributes no runtime dependency or rendering layer.

```mermaid
flowchart LR
    Consumer["Frontend Consumer"] --> Props["IconProps Contract"]
    Props --> Icon["SVG Icon Component"]
    Icon --> Svg["Rendered SVG Element"]
    Props -.-> ReactTypes["React SVG Prop Types"]
```

### Module Responsibilities

| Responsibility | Behavior |
|---|---|
| Define the icon prop contract | Exposes `IconProps` for reusable SVG icon components. |
| Preserve SVG compatibility | Inherits React SVG attributes through `SVGProps<SVGSVGElement>`. |
| Prevent dimension conflicts | Omits inherited `width` and `height`. |
| Provide shared presentation options | Adds optional `className`, `size`, and `color` fields. |
| Render UI | Not handled by this module. |
| Choose icon assets | Not handled by this module. |

## Public API

### `IconProps`

`IconProps` is an interface for props accepted by SVG icon components.

```typescript
import type { SVGProps } from 'react';

export interface IconProps extends Omit<SVGProps<SVGSVGElement>, 'width' | 'height'> {
  className?: string;
  size?: number;
  color?: string;
}
```

#### Inherited Properties

The interface inherits React's SVG properties for an `SVGSVGElement`, except for `width` and `height`. This allows an icon component to accept standard SVG attributes such as the following, subject to React's type definitions:

- `aria-label` and other accessibility attributes.
- `role` and `tabIndex`.
- `viewBox`.
- SVG event handlers.
- `fill`, `stroke`, and related SVG presentation attributes.
- `id`, `title`, and other standard element attributes.

The exact available inherited fields are defined by the React type library used by the consuming project.

#### Explicit Properties

| Property | Type | Optional | Meaning |
|---|---|---:|---|
| `className` | `string` | Yes | CSS class names applied by the icon implementation. |
| `size` | `number` | Yes | Shared icon dimension requested by the caller. The interface does not define a default or unit conversion. |
| `color` | `string` | Yes | Color value interpreted by the icon implementation. The interface does not prescribe whether it is applied to `fill`, `stroke`, CSS, or another SVG property. |

## Prop Composition

The type is composed in three stages: start with React's SVG props, remove direct dimension controls, and add the OpenFrame icon conventions.

```mermaid
flowchart TD
    ReactSvg["SVGProps for SVGSVGElement"] --> OmitDimensions["Omit width and height"]
    OmitDimensions --> AddIconFields["Add className, size, and color"]
    AddIconFields --> IconPropsType["IconProps"]
```

This composition keeps the contract broad enough for normal SVG behavior while making `size` the module's preferred dimension input. Because `size` is optional, existing icons can choose a default internally without requiring callers to provide one.

## Data Flow

`IconProps` is a compile-time contract, but it describes a simple runtime flow for icon components that consume it:

```mermaid
sequenceDiagram
    participant Caller as "Icon Consumer"
    participant Component as "SVG Icon Component"
    participant Element as "SVG Element"
    Caller->>Component: Pass IconProps
    Component->>Component: Resolve size and color behavior
    Component->>Element: Apply SVG attributes and icon paths
    Element-->>Caller: Display the icon
```

The interface does not specify how the component resolves defaults or maps values to SVG attributes. Those decisions belong to each concrete icon component.

## Component Interaction Model

The module has one defined component contract and no implementation classes or runtime services.

```mermaid
classDiagram
    class IconProps {
        +string className
        +number size
        +string color
        +SVG attributes except width and height
    }
    class SvgIconComponent {
        +render(props: IconProps)
    }
    SvgIconComponent ..> IconProps : accepts
```

The `SvgIconComponent` name in this diagram represents any concrete icon component supplied elsewhere; it is not a class exported by Types Icons.

## Usage Pattern

A concrete icon component can use `IconProps` and translate `size` into both SVG dimensions while forwarding other supported props.

```typescript
import type { IconProps } from './types/icons';

export function ExampleIcon({ size = 24, color, ...props }: IconProps) {
  return (
    <svg
      {...props}
      width={size}
      height={size}
      color={color}
      viewBox="0 0 24 24"
      aria-hidden={props['aria-label'] ? undefined : true}
    >
      <path d="M12 2 2 22h20L12 2Z" />
    </svg>
  );
}
```

The example illustrates the intended contract rather than prescribing an implementation standard. In particular:

- The concrete component owns the default value for `size`.
- The concrete component decides how `color` affects the SVG.
- `width` and `height` can be generated from `size` internally, but callers cannot pass them through `IconProps`.
- Other SVG attributes can be forwarded as appropriate.

## Type-Safety Considerations

### Dimension Control

Because `width` and `height` are omitted from the interface, this is not a valid `IconProps` shape:

```typescript
const invalidProps: IconProps = {
  width: 32,
  height: 32,
};
```

Use `size` instead:

```typescript
const validProps: IconProps = {
  size: 32,
};
```

This restriction applies at compile time. It does not prevent a component implementation from assigning dimensions to the rendered SVG element.

### Accessibility

`IconProps` inherits React SVG and DOM accessibility-related attributes, but it does not enforce an accessibility strategy. Each icon component or caller should decide whether an icon is decorative or meaningful and provide an appropriate accessible name or hiding behavior.

### Color Semantics

`color` is intentionally represented as a string rather than a constrained palette type. This permits CSS colors, design-token references, inherited values, and other formats, but it also means that validation and interpretation remain the responsibility of the consuming component.

## Process Flow

The typical lifecycle for the contract is:

```mermaid
flowchart TD
    Define["Define IconProps"] --> Import["Import Type in Icon Component"]
    Import --> Accept["Accept Icon Props"]
    Accept --> Resolve["Resolve Defaults and Presentation"]
    Resolve --> Render["Render SVG"]
    Render --> Verify["Verify Accessibility and Visual Output"]
```

## Dependency Boundary

Types Icons has one direct source-level dependency: the React type `SVGProps`, imported with a type-only import. The module therefore depends on React type declarations for compilation but does not introduce a runtime React import by itself.

```mermaid
flowchart LR
    TypesIcons["Types Icons"] -->|"type import"| ReactTypes["React SVG Type Definitions"]
    TypesIcons -->|"public contract"| FrontendConsumers["Frontend Icon Components"]
```

At package level, the module belongs to the published `@flamingo-stack/openframe-frontend-core` frontend library. The module's source defines the contract; concrete icon implementations and visual assets may be located in other frontend modules.

## Design Constraints

- Keep `IconProps` focused on reusable SVG icon inputs.
- Do not add `width` or `height` to callers' public props unless the dimension policy is intentionally changed.
- Preserve compatibility with standard React SVG attributes when extending the interface.
- Treat `size` and `color` as inputs whose rendering semantics are implemented by concrete icon components.
- Avoid assuming that every icon uses `color` for `fill`; the interface does not mandate a mapping.

## Summary

Types Icons is a small but central type boundary for frontend icon components. `IconProps` combines React SVG attributes with consistent `className`, `size`, and `color` options while removing direct `width` and `height` inputs. The result is a predictable contract that supports reusable icons without coupling the shared type to a particular SVG implementation or design system.
