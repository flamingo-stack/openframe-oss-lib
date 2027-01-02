# Ui Actions Menu

The Ui Actions Menu module provides a reusable, accessible action-menu system for the OpenFrame frontend. It combines a compact trigger button, grouped menu rows, links, checkboxes, radio choices, nested submenus, secondary row actions, loading behavior, responsive layouts, and keyboard interaction.

The module is implemented in two TypeScript React files:

- `openframe-frontend-core/src/components/ui/actions-menu-trigger.tsx` defines `ActionsMenuTriggerProps` and the default `ActionsMenuTriggerButton` implementation.
- `openframe-frontend-core/src/components/ui/actions-menu.tsx` defines the menu data contracts, standalone `ActionsMenu`, and anchored `ActionsMenuDropdown`.

The public component contracts are published through the `@flamingo-stack/openframe-frontend-core` package.

## Purpose And Scope

Ui Actions Menu standardizes how contextual actions are presented across desktop, tablet, and phone surfaces. Consumers describe the menu as data rather than assembling individual Radix menu primitives. The module then applies consistent styling, semantics, focus behavior, collision handling, loading behavior, and responsive submenu navigation.

The module supports two usage levels:

- **`ActionsMenu`** renders a menu frame and its rows. It can be embedded in another surface, such as a sheet or custom popup.
- **`ActionsMenuDropdown`** adds an anchored trigger and Radix dropdown behavior, including controlled or uncontrolled open state, focus return, collision handling, overlay registration, and optional mobile drill-down navigation.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Dropdown["ActionsMenuDropdown"]
    Consumer --> Standalone["ActionsMenu"]
    Dropdown --> Trigger["ActionsMenuTriggerButton"]
    Dropdown --> Radix["Radix Dropdown Menu"]
    Dropdown --> Frame["ActionsMenuFrame"]
    Standalone --> Frame
    Frame --> Groups["ActionsMenuGroup[]"]
    Groups --> Item["MenuItem"]
    Item --> Plain["Plain Item"]
    Item --> Link["Link Item"]
    Item --> Choice["Checkbox Or Radio"]
    Item --> Submenu["Nested Submenu"]
    Item --> Secondary["Secondary Icon Action"]
    Item --> Requirements["Action Requirements"]
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `ActionsMenuTriggerButton` | Provides the default ellipsis trigger with accessible labeling, icon-button sizing, and caller overrides. |
| `ActionsMenuDropdown` | Owns anchoring, open state, trigger rendering, keyboard navigation, dismissal, mobile drill-down, and Radix integration. |
| `ActionsMenu` | Converts groups and items into a styled menu frame and supplies the row context. |
| `ActionsMenuFrame` | Handles the menu shell, header, scrolling, fade masks, and fixed footer content. |
| `MenuItem` | Renders a separator, link, plain action, checkbox, radio row, submenu trigger, or row-level secondary action. |
| `SecondaryAction` | Adds an independently clickable trailing icon action without replacing the primary row action. |
| `ComparisonMenuFooter` | Keeps overflowing submenu notes keyboard-accessible when a comparison-style submenu has a fixed height. |

## Public Data Model

### `ActionsMenuItem`

`ActionsMenuItem` is the central row description. Its required fields are `id` and `label`; all behavior and presentation extensions are optional.

| Field | Meaning |
| --- | --- |
| `id` | Stable identity used for React keys and mobile submenu navigation. |
| `label` | Accessible and visible row name unless `content` replaces the visual body. |
| `description` | Secondary explanatory text below the label. It is also used for unmet requirement explanations. |
| `content` | Custom visual body while retaining `label` and `description` for assistive technology. |
| `icon` | Leading row icon. |
| `type` | `item`, `checkbox`, `radio`, `submenu`, or `separator`. The default is a plain item. |
| `checked` | Selection state for checkbox, radio, and checked submenu rows. |
| `onClick` | Action callback for the row. |
| `href` | Navigation URL for link rows. |
| `onLinkClick` | Link-specific callback that runs before the row action and navigation. Calling `preventDefault` allows a host to route the interaction itself. |
| `openInNewTab` | Opens the main link in a new tab with `noopener noreferrer`. |
| `closeOnSelect` | Controls whether an ordinary action closes the dropdown. Checkbox and submenu rows remain open by design. |
| `submenu` | Child items for a submenu row. |
| `footer` | Content displayed below a submenu's scrolling rows. |
| `submenuBoundary` | Chooses the owning surface or viewport as the submenu collision boundary. |
| `submenuWidth` | Enables a fixed-width viewport submenu layout. |
| `danger` | Applies destructive styling to the row label and icon. |
| `iconAction` | Adds a separate trailing action cell, such as an open-in-new-tab control. |
| `onHoverStart` and `onHoverEnd` | Preview hooks for pointer entry and user-driven keyboard focus. |
| `requires` | Permission or capability requirement applied to the item. |
| `oneLine` | Truncates the label to one line and exposes the full label as a title. |

### `ActionsMenuGroup`

A group contains `items`, an optional `id`, an optional separator after the group, and an optional shared `requires` requirement. Group requirements are merged into each row through `applyItemRequirement`; an item-specific requirement takes precedence.

### `ActionsMenuProps`

`ActionsMenuProps` controls the rendered menu without prescribing how it is opened:

- `groups` supplies the ordered menu content.
- `header` adds a non-row control above the groups.
- `footer` adds fixed content below scrolling rows.
- `variant` selects `default` or `overlay` styling.
- `scrollFade` enables edge fades when rows scroll inside a constrained frame.
- `className` customizes the outer frame.
- `onItemClick` observes activated rows.

### `ActionsMenuDropdownProps`

`ActionsMenuDropdownProps` extends `ActionsMenuProps` with anchoring and lifecycle controls:

- `trigger` changes the default trigger glyph.
- `customTrigger` replaces the entire trigger control.
- `triggerAriaLabel` and `triggerClassName` customize the default trigger.
- `contentClassName`, `align`, `side`, and `sideOffset` control popup placement.
- `open` and `onOpenChange` provide controlled state.
- `onCloseAutoFocus` can override Radix's close-focus behavior.
- `avoidCollisions` controls popup flipping and shifting.
- `loading` renders an inert trigger while the menu subject is loading.
- `mobileDrillDown` changes nested menus into full-width pages below the medium breakpoint.

## Rendering And Interaction Flow

```mermaid
sequenceDiagram
    participant Consumer
    participant Dropdown as "ActionsMenuDropdown"
    participant Trigger as "Trigger Button"
    participant Menu as "ActionsMenu"
    participant Row as "Menu Row"

    Consumer->>Dropdown: Supply groups and optional trigger
    Dropdown->>Trigger: Render accessible trigger
    Consumer->>Trigger: Activate trigger
    Trigger->>Dropdown: Request open
    Dropdown->>Menu: Render root groups
    Menu->>Row: Render ordered items
    Row-->>Consumer: Invoke onClick or navigation
    Dropdown->>Dropdown: Apply closeOnSelect and focus rules
    Dropdown-->>Trigger: Return focus when appropriate
```

### Opening And Closing

`ActionsMenuDropdown` uses Radix's dropdown primitives with a non-modal menu. The open state can be uncontrolled or supplied through `open` and `onOpenChange`. When the menu opens, the component schedules focus on the first enabled row. When it closes, focus generally returns to the trigger unless the close resulted from Tab navigation or the consumer intercepts `onCloseAutoFocus`.

The component listens for Escape before surrounding document-level handlers. Escape closes the deepest open submenu first, moves back one mobile drill-down page when applicable, or closes the root menu. This prevents an outer dialog or panel from consuming the same Escape event prematurely.

A menu also dismisses when the user scrolls the container that contains its trigger by more than 12 pixels. Scroll events from unrelated containers do not dismiss it, and small touch-settle movements are ignored.

### Keyboard Navigation

The dropdown implements menu-button navigation for its own rows because the root rows are not Radix menu items. Enabled rows matching the internal menu-item selector participate in navigation.

- Arrow keys move between enabled rows using `MENU_ROW_KEYS`.
- Enter and Space activate ordinary rows.
- Arrow Right opens a submenu when a submenu navigator is available.
- Arrow Left returns from a mobile drill-down page.
- Escape closes the deepest submenu, returns to the parent page, or closes the root.
- Tab leaves the menu through the shared menu-tab-out behavior.

Focus preview callbacks are deliberately different from pointer hover callbacks. A row's `onHoverStart` runs on pointer entry and on keyboard focus only after the user has moved focus with a key. The initial focus assigned when the menu opens does not preview the first row.

### Activation Semantics

| Row Type | Activation Behavior |
| --- | --- |
| Plain item | Calls the item callback and the menu-level callback, then closes unless `closeOnSelect` is `false`. |
| Checkbox | Calls callbacks but remains open so multiple values can be selected. |
| Radio | Uses menu-item-radio semantics, reports its checked state, and normally closes after selection. |
| Link | Runs `onLinkClick`, then the item callback and menu-level callback. Native navigation remains available unless prevented. |
| Submenu | Opens the child rows and keeps the parent menu open. |
| Separator | Renders a visual divider and is not interactive. |

## Submenus And Responsive Behavior

Desktop submenus use Radix submenu primitives and portals. Their collision boundary normally follows the owning surface, preserving panel boundaries rather than allowing a submenu to escape into unrelated page space. Items can opt into viewport placement with `submenuBoundary: 'viewport'`.

A `submenuWidth` enables a viewport-aligned comparison layout. The component measures available horizontal and vertical space with `autoUpdate`, constrains the submenu to the available height, and preserves a footer below the scrolling choices.

When `mobileDrillDown` is enabled below the medium breakpoint, nested menus become pages inside the same popup:

```mermaid
flowchart LR
    Root["Root Menu"] -->|"Select submenu"| Child["Child Menu Page"]
    Child -->|"Back"| Root
    Child -->|"Select nested submenu"| Grandchild["Nested Menu Page"]
    Grandchild -->|"Arrow Left Or Back"| Child
```

The current path is represented by item IDs. A back header is inserted for the active page, and the component restores focus to the relevant row after navigation. The mobile popup uses viewport gutters and a full-width layout rather than desktop side-by-side submenu placement.

## Visual Variants And Layout

`ActionsMenuVariant` has two values:

- **`default`** uses the page-ground background, larger responsive row geometry, medium-to-large glyph slots, and the standard hover and focus colors.
- **`overlay`** uses the overlay background, compact 40-pixel rows, 20-pixel glyphs, and overlay-specific hover colors.

The root frame is width-constrained to at least 256 pixels and to the available popup width. Long labels can wrap at arbitrary characters. `oneLine` is intended for long lists where truncation is preferred.

Groups may render separators between sections. Individual separator items render a compact divider. Headers remain above the scrolling rows, while ordinary footers remain fixed below them. When `scrollFade` is enabled, `useScrollFade` and `edgeFadeMask` indicate whether content continues above or below the visible row region.

## Accessibility And Semantics

The module applies accessible semantics at the row level:

- The default trigger has an accessible label of `More actions` unless overridden.
- Plain rows use `menuitem` semantics.
- Radio rows use `menuitemradio` and expose `aria-checked`.
- Disabled rows expose `aria-disabled` and are removed from keyboard navigation where appropriate.
- Custom content keeps the item's label and description available through ARIA attributes.
- Link rows retain native anchor behavior while participating in dropdown keyboard behavior.
- Submenu rows expose current selection state and a directional chevron.
- Footer notes in comparison menus use a labeled group and a controlled focus path when their content overflows.

Consumers should provide stable, meaningful IDs, concise labels, and an explicit `triggerAriaLabel` when the action represented by the trigger is not obvious from context.

## Loading And Overlay Coordination

The dropdown supports two loading sources: its explicit `loading` prop and the surrounding `useLoadingScope`. While loading, the trigger remains visibly rendered but is wrapped in `InertWhileLoading`. This preserves layout and prevents a user from opening a menu whose subject is not ready.

When open, the dropdown reports itself through `useReportOverlayOpen`. Surfaces that consume the overlay registry can suspend background behaviors, such as chat auto-scroll, while the menu is active. Without an overlay provider, the reporting hook is inert and the menu remains usable in ordinary contexts.

## Integration Guidance

A typical menu is defined as ordered groups and items, then passed to the dropdown:

```tsx
<ActionsMenuDropdown
  groups={[
    {
      id: 'record-actions',
      items: [
        {
          id: 'edit',
          label: 'Edit',
          icon: <EditIcon />,
          onClick: handleEdit,
        },
        {
          id: 'archive',
          label: 'Archive',
          danger: true,
          onClick: handleArchive,
        },
      ],
      separator: true,
    },
    {
      id: 'preferences',
      items: [
        {
          id: 'show-details',
          label: 'Show details',
          type: 'checkbox',
          checked: showDetails,
          onClick: toggleDetails,
        },
      ],
    },
  ]}
  triggerAriaLabel="Record actions"
/>
```

For a custom control, use `customTrigger`. For a menu embedded in a sheet or another surface, use `ActionsMenu` directly and provide its groups, header, footer, and variant.

## Dependency And Ownership Boundaries

Ui Actions Menu is a frontend-core UI module. Its implementation delegates specialized concerns to shared frontend-core utilities and primitives:

- Radix dropdown and submenu primitives provide popup structure and baseline menu behavior.
- Floating UI's `autoUpdate` keeps viewport submenu measurements current.
- Shared media-query, collision-padding, portal, scroll-fade, loading-scope, overlay-registry, and menu-key utilities provide cross-component behavior.
- The shared `ActionRequirement` contract applies permission-aware disabled states.
- The shared `Button`, icon set, link shim, and class-merging utility provide consistent platform styling and navigation behavior.

The module owns menu-specific composition and interaction policy, while consumers own the meaning of each action, permission data, navigation destination, and callback side effect.

## Maintenance Considerations

When changing this module, preserve the following invariants:

1. Keep item IDs stable within a menu, especially when `mobileDrillDown` is enabled.
2. Do not bypass disabled-state handling by invoking item callbacks from consumer-rendered content without checking the requirement result.
3. Preserve the separation between a primary row action and `iconAction`; the trailing action intentionally stops propagation.
4. Keep keyboard navigation restricted to enabled menu rows so headers, footers, and separators do not receive accidental row movement.
5. Re-test collision behavior inside panels as well as at the viewport edge.
6. Verify both `default` and `overlay` variants when changing row markup or icon sizing.
7. Re-test Escape, Tab, initial focus, submenu back navigation, and trigger focus return after any lifecycle change.
8. Keep loading triggers inert without removing their layout footprint.
