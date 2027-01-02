# Types Icons

The Types Icons module defines the shared TypeScript contract for SVG-based icons in OpenFrame Frontend Core. It contains one public interface, `IconProps`, which standardizes the properties that icon components accept while preserving the broader React SVG attribute surface.

Source: [icons.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/icons.ts)

## Purpose

`IconProps` is the boundary between reusable icon components and their callers. It provides a small, consistent API for the most common icon concerns:

- `className` for CSS-based styling and layout hooks.
- `size` for a numeric icon dimension.
- `color` for the icon's color.
- All other supported React SVG attributes, such as `viewBox`, `fill`, `stroke`, `aria-label`, and event handlers.

The interface intentionally excludes the native `width` and `height` properties from its inherited SVG attributes. Icon consumers therefore use `size` as the component-level sizing input, while an icon implementation can decide how that value is applied to its rendered SVG element.

## Architecture Overview

The module is a type-only layer. It does not render SVG elements, perform styling, or contain runtime logic. Icon implementations import `IconProps`, extend or consume the contract, and map the resulting values to SVG output.

```mermaid
flowchart LR
    ReactTypes["React SVGProps Type"] --> IconProps["IconProps Interface"]
    IconProps --> IconComponents["Reusable Icon Components"]
    IconComponents --> SvgOutput["Rendered SVG"]
    Callers["UI Callers"] --> IconComponents
    Callers -->|"className, size, color, SVG attributes"| IconComponents
```

## Core Component

### IconProps

`IconProps` is an exported interface in the `openframe-frontend-core` package.

```typescript
import type { SVGProps } from 'react';

export interface IconProps extends Omit<SVGProps<SVGSVGElement>, 'width' | 'height'> {
  className?: string;
  size?: number;
  color?: string;
}
```

#### Inherited SVG Attributes

The interface extends `SVGProps<SVGSVGElement>`, so an icon component can accept the standard React SVG properties supported by the underlying element. This includes presentation, accessibility, identification, interaction, and SVG geometry attributes.

Examples include:

- `aria-label` and `role` for accessibility.
- `viewBox` for coordinate-system configuration.
- `fill`, `stroke`, and related presentation properties.
- `id`, `style`, and `data-*` attributes.
- React event handlers such as pointer or keyboard handlers.

The exact accepted set is supplied by the installed React type definitions rather than reimplemented by this module.

#### Module-Specific Properties

| Property | Type | Optional | Role |
| --- | --- | --- | --- |
| `className` | `string` | Yes | Supplies a CSS class name for styling or composition. |
| `size` | `number` | Yes | Provides a component-level numeric size. The implementation determines whether it controls width, height, or both. |
| `color` | `string` | Yes | Provides an icon color value, commonly mapped to SVG presentation attributes or CSS. |

#### Excluded Properties

`width` and `height` are omitted from the inherited `SVGProps<SVGSVGElement>` contract. This prevents callers from mixing multiple sizing conventions at the type boundary. An icon component may still derive rendered dimensions from `size` or apply its own sizing policy.

## Type Composition

The type is composed in two stages:

1. React supplies the complete SVG element property set through `SVGProps<SVGSVGElement>`.
2. `Omit` removes `width` and `height`, then the module adds the shared `className`, `size`, and `color` properties.

```mermaid
flowchart TD
    SvgProps["SVGProps<SVGSVGElement>"] --> RemoveSizeAttrs["Omit width and height"]
    RemoveSizeAttrs --> AddIconAttrs["Add className, size, and color"]
    AddIconAttrs --> IconPropsType["IconProps"]
```

This composition keeps the shared icon contract concise while retaining React's standard SVG typing and editor support.

## Runtime Data Flow

`IconProps` has no runtime representation. The following flow describes how values typed by the interface typically move through an icon component.

```mermaid
sequenceDiagram
    participant Caller as UI Caller
    participant Icon as Icon Component
    participant Svg as SVG Renderer
    Caller->>Icon: Pass IconProps
    Icon->>Icon: Resolve size, color, and className
    Icon->>Svg: Render SVG with mapped attributes
    Svg-->>Caller: Display styled icon
```

A caller can provide only the shared properties, or combine them with any compatible SVG attributes:

```tsx
<StatusIcon
  aria-label="Connected"
  className="status-icon"
  color="var(--success-color)"
  size={20}
  viewBox="0 0 24 24"
/>
```

The module does not prescribe how `StatusIcon` maps these values. For example, an implementation may use `size` for both rendered dimensions, use `color` as the SVG `color` property, and forward `className` and accessibility attributes directly.

## Component Interaction Contract

The interface supports a predictable separation of responsibilities:

| Responsibility | Owner |
| --- | --- |
| Define the accepted icon property shape | Types Icons module |
| Choose default dimensions and visual defaults | Individual icon component |
| Map `size` and `color` to SVG output | Individual icon component |
| Supply context-specific styling and accessibility labels | Component caller |
| Render the final SVG element | Individual icon component and React |

```mermaid
flowchart TD
    Contract["IconProps Contract"] --> Implementation["Icon Implementation"]
    Implementation --> Defaults["Defaults and Attribute Mapping"]
    Caller["Component Caller"] --> Inputs["Icon Inputs"]
    Inputs --> Implementation
    Defaults --> Render["SVG Render"]
    Implementation --> Render
```

## Usage Guidance

### Prefer `size` for Component Sizing

Use `size` when an icon component is designed around the shared contract. Do not introduce `width` or `height` as competing public inputs unless a separate component-specific API requires them. The omission in `IconProps` exists to keep sizing consistent.

### Forward Compatible SVG Attributes

Icon implementations should preserve useful inherited SVG attributes when forwarding props. Accessibility attributes such as `aria-label`, `aria-hidden`, and `role` are especially important when an icon is meaningful to assistive technology.

### Keep Color Semantics Flexible

`color` is a string rather than a narrow palette union. This allows callers to use named colors, CSS variables, hexadecimal values, or other values supported by the consuming SVG implementation.

### Avoid Treating `IconProps` as Rendering Logic

The interface does not validate values, provide defaults, load assets, or select icons. Those behaviors belong to the icon implementation or the consuming UI layer.

## Design Considerations

### Consistent Public API

A shared interface lets multiple icon implementations expose the same high-level controls. Callers can swap icons without rewriting their layout and styling integration.

### React Type Reuse

Extending React's `SVGProps<SVGSVGElement>` avoids duplicating the platform's SVG attribute definitions and keeps the contract aligned with the React version used by the package.

### Explicit Sizing Policy

Removing `width` and `height` makes `size` the intended component-level sizing abstraction. This reduces ambiguity for consumers and gives each icon implementation a single value to interpret.

### Optional Properties

All three module-specific properties are optional. An icon can therefore rely entirely on its own defaults, while consumers can override only the attributes they need.

## Boundaries and Non-Goals

The Types Icons module does not provide:

- Concrete icon components.
- An icon registry or name-to-component lookup.
- SVG path data or visual assets.
- Theme management or color-token resolution.
- Runtime validation.
- Automatic accessibility behavior.
- A required default value for `size` or `color`.

These concerns must be implemented by the icon components and the UI systems that consume them.

## Maintenance Notes

When changing `IconProps`, consider the effect on every icon component and caller in the frontend package. In particular:

- Adding a required property is a broad source-compatibility change.
- Reintroducing `width` or `height` weakens the current sizing convention.
- Narrowing `color` can reject existing CSS-driven use cases.
- Changing the React SVG base type can alter the accepted attribute and event-handler set.
- Accessibility attributes should remain available through the inherited SVG props.

Because this module is part of the published `@flamingo-stack/openframe-frontend-core` package, changes to its exported interface can affect downstream frontend consumers.
