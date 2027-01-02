# More About Button

The More About Button module provides a small, reusable call-to-action for directing users to additional OpenFrame information. It is implemented as a client-side React component in the Frontend Core library and delegates visual rendering and navigation behavior to the shared `Button` component.

The component presents the fixed label **Learn more**, an arrow icon, and a transparent visual treatment. By default, it navigates to `/openframe` and opens that destination in a new browser tab.

## Purpose and Scope

The More About Button module is intended for feature areas that need a consistent, low-emphasis link to supplementary product or feature information. Its responsibilities are deliberately narrow:

- Provide a reusable call-to-action with consistent OpenFrame styling.
- Accept an optional destination URL.
- Allow callers to add CSS classes without replacing the component's base styling.
- Render a right-facing arrow to communicate forward navigation.
- Configure the shared button primitive to open a supplied destination in a new tab.

The component does not fetch data, manage application state, perform authorization, or determine destination content.

## Location and Export Surface

The implementation is located at `openframe-frontend-core/src/components/features/more-about-button.tsx`.

It exports both forms below:

- `MoreAboutButton`, a named export.
- `MoreAboutButton`, the default export.

The public props contract is represented by `MoreAboutButtonProps`:

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `onClick` | `() => void` | Not applied | Declared as an optional callback, but currently not forwarded to the underlying button. |
| `href` | `string` | `/openframe` | Destination passed to the shared button. |
| `className` | `string` | `''` | Additional classes appended to the component's base class list. |

The source can be reviewed at [More About Button source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/more-about-button.tsx).

## Architecture Overview

More About Button is a presentation-layer adapter around the shared UI button primitive. The feature component owns the product-specific label, icon, styling, and default destination, while the shared `Button` component owns the lower-level rendering and link or button behavior.

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> MoreAbout["More About Button"]
    MoreAbout --> Props["More About Button Props"]
    MoreAbout --> Button["Shared Button"]
    MoreAbout --> Icon["Arrow Right Icon"]
    Button --> Browser["Browser Navigation"]
```

The module belongs to the `frontend-core` library under the `features` component family. Its closest runtime dependency is the sibling UI button implementation imported from `../ui/button`. The icon is supplied by the `lucide-react` package.

## Rendering Behavior

The component renders a shared button with the following configuration:

- `size="default"` selects the standard button size.
- `variant="transparent"` selects the transparent visual variant.
- The base class list prevents shrinking and applies the OpenFrame yellow design token.
- `className` is appended after the base classes, allowing callers to add or override styles according to the CSS cascade.
- `rightIcon` receives a 24-pixel square `ArrowRight` icon.
- `href` is forwarded to the shared button.
- `openInNewTab` is set to the truthiness of `href`.
- The visible label is always `Learn more`.

```mermaid
sequenceDiagram
    participant Consumer as Feature Consumer
    participant MoreAbout as More About Button
    participant Button as Shared Button
    participant Browser as Browser
    Consumer->>MoreAbout: Render with optional href and className
    MoreAbout->>MoreAbout: Apply defaults and compose props
    MoreAbout->>Button: Render Learn more with ArrowRight
    Button-->>Browser: Navigate to href in a new tab when href is truthy
```

## Prop Resolution

The component resolves only two defaults during destructuring:

1. If `href` is omitted, it becomes `/openframe`.
2. If `className` is omitted, it becomes an empty string.

The `onClick` prop is not destructured by the implementation, even though it appears in the TypeScript interface. Consequently, passing `onClick` currently has no effect. Consumers that need custom click handling should use the shared button API directly or the component should be updated to forward the callback.

```mermaid
flowchart TD
    Input["Component Props"] --> ResolveHref{{"href supplied?"}}
    ResolveHref -->|"No"| DefaultHref["Use /openframe"]
    ResolveHref -->|"Yes"| SuppliedHref["Use supplied href"]
    DefaultHref --> NewTab["openInNewTab is true"]
    SuppliedHref --> NewTab
    Input --> ResolveClass{{"className supplied?"}}
    ResolveClass -->|"No"| EmptyClass["Use empty class string"]
    ResolveClass -->|"Yes"| ExtraClass["Append supplied classes"]
    NewTab --> Render["Render shared Button"]
    EmptyClass --> Render
    ExtraClass --> Render
```

## Navigation Semantics

Navigation is controlled by the shared `Button` component through the `href` and `openInNewTab` properties.

| Input | Result |
| --- | --- |
| No `href` | Navigates to `/openframe` and requests a new tab. |
| Non-empty `href` | Navigates to the supplied destination and requests a new tab. |
| Empty-string `href` | Passes an empty destination and sets `openInNewTab` to false; the final behavior depends on the shared button implementation. |
| `onClick` callback | No effect in the current implementation because it is not forwarded. |

The default route is an application-relative path. It does not encode tenant, user, or feature state, so callers that need contextual navigation must provide an appropriate `href`.

## Styling and Accessibility Considerations

The component relies on the shared button primitive for its semantic interactive element and keyboard behavior. The More About Button module itself does not add an accessible name prop because the visible `Learn more` label supplies the name.

The arrow icon is decorative context for the label and is rendered through the shared button's `rightIcon` slot. The source does not explicitly set an icon-specific accessible label or `aria-hidden` attribute; those concerns are therefore owned by the icon and shared button implementations.

The class composition is:

```text
flex-shrink-0 text-[var(--ods-open-yellow-base)] [caller className]
```

Because caller classes are appended, consumers can provide layout or spacing adjustments without modifying the component. They should avoid overriding the semantic intent of the transparent variant unless a different visual treatment is explicitly required.

## Integration Examples

### Default Destination

Use the component without props when the standard OpenFrame destination is appropriate:

```tsx
<MoreAboutButton />
```

This renders the Learn more action using `/openframe` and requests a new tab.

### Custom Destination

Provide a custom destination for a feature-specific information page:

```tsx
<MoreAboutButton href="/openframe/features" />
```

The custom destination is still configured to open in a new tab because the value is truthy.

### Additional Styling

Add layout-specific classes while retaining the component's base styling:

```tsx
<MoreAboutButton className="ml-auto" />
```

### Combined Configuration

A caller can supply both a destination and additional classes:

```tsx
<MoreAboutButton
  href="/openframe/platform"
  className="rounded-full"
/>
```

## Component Interaction Flow

The complete runtime path is short and deterministic:

```mermaid
flowchart LR
    Caller["Caller"] --> Props["Props Resolution"]
    Props --> Content["Learn more Label"]
    Props --> Destination["href and New Tab Flag"]
    Props --> Classes["Base and Caller Classes"]
    Content --> Shared["Shared Button"]
    Destination --> Shared
    Classes --> Shared
    Shared --> Action["Interactive Navigation Action"]
```

There is no data flow to a service, store, API, or event bus. The component's only external effect is navigation performed by the shared button when the user activates it.

## Maintenance Notes

- Keep the visible label consistent with the product language unless the component is intentionally generalized.
- Preserve the default `/openframe` destination unless the product's canonical OpenFrame landing route changes.
- Treat changes to `MoreAboutButtonProps` as public API changes because the component is part of the published Frontend Core package.
- If `onClick` is intended to be supported, destructure it and forward it to the shared `Button`; add interaction coverage for the callback.
- Verify the shared `Button` contract before changing `href` or `openInNewTab`, since navigation, target attributes, and security behavior are implemented there.
- Keep the icon and styling aligned with the shared design system rather than duplicating button behavior locally.

## Testing Considerations

Tests for this module should validate the observable contract rather than internal JSX structure:

1. The default render displays `Learn more` and uses `/openframe`.
2. A supplied `href` is forwarded unchanged.
3. A truthy `href` requests new-tab behavior.
4. The caller's `className` is included with the base classes.
5. The right-side arrow icon is rendered through the shared button's icon slot.
6. The current behavior of `onClick` is documented or changed deliberately; it should not be assumed to work until it is forwarded.

Because navigation behavior is delegated to the shared button, integration tests should also confirm that the shared primitive interprets `href` and `openInNewTab` as expected.

## Module Boundaries

More About Button should remain focused on a reusable call-to-action. Content retrieval, feature eligibility, analytics, authorization, and destination selection beyond a caller-provided URL belong to the consuming feature or to an appropriate platform service. This separation keeps the component portable across the Frontend Core feature surface and prevents a simple navigation control from acquiring application-specific state.
