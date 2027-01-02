# More Actions Menu

The More Actions Menu is a compact, reusable React menu for presenting secondary actions behind an ellipsis trigger. It is implemented in the OpenFrame frontend core package and is built on the shared Radix-based `DropdownMenu` UI primitives.

> **Deprecation notice:** The More Actions Menu is being phased out. New code should use the `ActionsMenuDropdown` and `ActionsMenuItem` family from the UI kit. Existing consumers can continue using this component while migration is planned.

Source: [`openframe-frontend-core/src/components/ui/more-actions-menu.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/more-actions-menu.tsx)

## Purpose and Scope

The component standardizes a common interaction pattern:

- Render a compact ellipsis button by default.
- Open a positioned dropdown containing action items.
- Support either callback actions or navigational links.
- Preserve keyboard and focus behavior supplied by the underlying dropdown primitives.
- Allow consumers to control placement, styling, trigger content, and open state.

The component is presentation-oriented. It does not fetch data, perform authorization, or implement business operations. Consumers provide the item labels, icons, callbacks, destinations, disabled state, and danger styling.

## Module Architecture

The More Actions Menu is a thin composition layer over the frontend UI kit. The menu owns item mapping and link-versus-button selection, while the underlying primitives own popup behavior, focus management, keyboard interaction, and menu semantics.

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Props["More Actions Menu Props"]
    Props --> MoreActions["More Actions Menu"]
    MoreActions --> Trigger["Dropdown Menu Trigger"]
    MoreActions --> Content["Dropdown Menu Content"]
    Content --> Item["Dropdown Menu Item"]
    Item --> Link["Next Link"]
    Item --> ButtonAction["Callback Action"]
    MoreActions --> Styling["cn Utility and ODS Classes"]
    MoreActions --> Icon["Ellipsis Icon"]
    Trigger --> Button["UI Button"]
```

### Provided Dependencies

The implementation imports the following local frontend-core building blocks:

| Dependency | Responsibility in the menu |
| --- | --- |
| `DropdownMenu` | Owns menu state and coordinates the dropdown interaction. |
| `DropdownMenuTrigger` | Connects the trigger element to the menu and uses `asChild` so the button or custom trigger remains the rendered element. |
| `DropdownMenuContent` | Positions and styles the popup surface. |
| `DropdownMenuItem` | Provides selectable menu-item semantics and disabled behavior. |
| `Button` | Supplies the default outline, icon-sized trigger. |
| `Ellipsis01Icon` | Supplies the default visual affordance for additional actions. |
| `Link` from the embed shims | Renders navigational items as the project’s Next.js-compatible link abstraction. |
| `cn` | Merges the base menu-content classes with consumer-provided classes. |

## Public API

### `MoreActionsItem`

Each entry in `items` has the following shape:

| Property | Type | Description |
| --- | --- | --- |
| `label` | `string` | Visible item text. It is also part of the React key together with the item index. |
| `onClick` | `() => void` | Optional callback invoked for an enabled item. It can be used with a callback item or alongside `href`. |
| `href` | `string` | Optional destination. When present, the item is rendered as a real link through `DropdownMenuItem asChild`. |
| `openInNewTab` | `boolean` | When used with `href`, sets the target to `_blank` and adds `noopener noreferrer`. |
| `icon` | `React.ReactNode` | Optional leading visual. SVG descendants receive size and shrink utility classes. |
| `disabled` | `boolean` | Prevents activation and applies disabled menu-item behavior. |
| `danger` | `boolean` | Changes the icon color to the ODS error color. The item label itself retains the primary text color. |

`onClick` is optional because link items can navigate without a callback. If both `href` and `onClick` are supplied, the callback runs for an enabled link before the browser or router navigation proceeds.

### `MoreActionsMenuProps`

| Property | Default | Description |
| --- | --- | --- |
| `items` | Required | Array of `MoreActionsItem` entries. |
| `align` | `'end'` | Horizontal alignment of the popup relative to the trigger. Supports `'start'`, `'center'`, and `'end'`. |
| `side` | `'bottom'` | Preferred side of the popup. Supports `'top'`, `'right'`, `'bottom'`, and `'left'`. |
| `sideOffset` | `6` | Distance between the trigger and popup. |
| `className` | Default trigger classes | Replaces the default trigger class string when no custom trigger is supplied. |
| `contentClassName` | Base content classes | Appends additional classes to the dropdown content through `cn`. |
| `ariaLabel` | `'More actions'` | Accessible label for the default ellipsis button. |
| `trigger` | Default ellipsis button | Replaces the default button when a custom trigger is needed. |
| `open` | Uncontrolled by default | Controlled open state passed to `DropdownMenu`. |
| `onOpenChange` | Not set | Receives open-state changes and should be supplied with `open` for controlled usage. |
| `onCloseAutoFocus` | Not set | Receives the close-focus event and is forwarded to `DropdownMenuContent`. Consumers can call `preventDefault()` when returning focus to the trigger is undesirable. |

## Rendering and Interaction Flow

The menu has two item rendering branches. An item with `href` becomes a link; all other items become a callback-driven menu item.

```mermaid
flowchart TD
    Start["Render More Actions Menu"] --> TriggerChoice{{"Custom trigger provided?"}}
    TriggerChoice -->|"Yes"| CustomTrigger["Render custom trigger"]
    TriggerChoice -->|"No"| DefaultTrigger["Render labeled ellipsis button"]
    CustomTrigger --> Open["Open Dropdown Menu"]
    DefaultTrigger --> Open
    Open --> MapItems["Map items in declaration order"]
    MapItems --> HasHref{{"Item has href?"}}
    HasHref -->|"Yes"| LinkItem["Render Next Link menu item"]
    HasHref -->|"No"| CallbackItem["Render callback menu item"]
    LinkItem --> Disabled{{"Item disabled?"}}
    CallbackItem --> Disabled
    Disabled -->|"Yes"| Block["Block activation"]
    Disabled -->|"No"| Activate["Navigate or invoke onClick"]
    Activate --> Close["Dropdown primitive closes and restores focus"]
```

### Default Trigger

When `trigger` is not supplied, the component renders a `Button` with:

- `variant="outline"` and `size="icon"`;
- a centered layout;
- an ODS border and card background;
- an accessible label from `ariaLabel`; and
- the `Ellipsis01Icon` at size 24.

Supplying `className` replaces the complete default trigger class string. It does not merge with that string. A consumer that needs both the standard appearance and additional classes should provide the desired complete class list or use a custom trigger.

### Custom Trigger

`trigger` is rendered as the child of `DropdownMenuTrigger` with `asChild`. This allows consumers to supply a different button or trigger component while retaining dropdown wiring. The custom trigger is responsible for its own visual styling and accessible labeling.

### Menu Content

The content uses the following base classes:

- minimum width of 200 pixels;
- a four-pixel radius;
- ODS border and card background colors; and
- no internal padding.

`contentClassName` is appended to these classes. Placement is delegated to the dropdown primitive using `align`, `side`, and `sideOffset`.

The source comments recommend using a `PortalContainerContext` provider around a high-z-index surface such as a drawer or modal instead of escalating the menu’s z-index through `contentClassName`.

## Item Semantics

### Link Items

An item with `href` is rendered through `DropdownMenuItem` with `asChild`, making the link the actual interactive DOM element. This is useful when navigation should remain visible to crawlers and behave as a real anchor.

For enabled links:

1. The link receives the supplied `href`.
2. `target="_blank"` and `rel="noopener noreferrer"` are added when `openInNewTab` is true.
3. The optional `onClick` callback is invoked when provided.
4. Event propagation is stopped by the shared activation handler before the callback runs.

For disabled links:

1. `DropdownMenuItem` receives `disabled`.
2. `aria-disabled` is set.
3. `tabIndex` is set to `-1`.
4. The click handler prevents navigation and stops propagation.

### Callback Items

An item without `href` is rendered as a regular `DropdownMenuItem`. Its `onClick` handler stops propagation and invokes the supplied callback only when the item is not disabled. If no callback is supplied, selecting the item has no consumer-defined side effect.

### Icons and Danger Styling

The optional icon is placed before the label in a flex row. Icon wrappers use the ODS secondary text color by default and the ODS error color when `danger` is true. Descendant SVGs receive a six-unit size and do not shrink.

The current implementation applies `danger` only to the icon wrapper. It does not change the label color, add a confirmation step, or enforce destructive-action behavior.

### Disabled Styling

Every item uses the shared item class string, including:

- horizontal and vertical spacing;
- hover and focus background colors;
- a bottom border except on the final item;
- a pointer cursor; and
- reduced opacity and a not-allowed cursor through `data-[disabled]` styles.

The behavior is enforced in both branches, rather than relying only on visual styling.

## State and Focus Management

The component supports both uncontrolled and controlled usage through the props passed to `DropdownMenu`.

```mermaid
sequenceDiagram
    participant User as User
    participant Trigger as Trigger
    participant Menu as Dropdown Menu
    participant Consumer as Consumer
    User->>Trigger: Activate trigger
    Trigger->>Menu: Toggle open state
    Menu-->>Consumer: Call onOpenChange
    User->>Menu: Choose enabled item
    Menu->>Consumer: Invoke onClick when configured
    Menu-->>Trigger: Return focus on close
    Menu-->>Consumer: Call onCloseAutoFocus
```

### Uncontrolled Usage

Omit `open` and optionally omit `onOpenChange`. The dropdown primitive manages visibility internally. This is the simplest mode for menus whose open state does not need to be synchronized with another component.

### Controlled Usage

Provide both `open` and `onOpenChange`. The consumer becomes responsible for storing and updating the open state. The menu forwards state changes to the callback but does not update consumer state itself.

### Close Focus

`onCloseAutoFocus` is passed directly to the dropdown content. By default, the underlying primitive can return focus to the trigger after closing. A consumer can call `event.preventDefault()` when that behavior conflicts with a surrounding interaction, such as a custom focus transition.

## Usage Patterns

### Callback Actions

```tsx
<MoreActionsMenu
  items={[
    {
      label: 'Edit device',
      icon: <EditIcon />,
      onClick: openEditor,
    },
    {
      label: 'Delete device',
      icon: <TrashIcon />,
      danger: true,
      onClick: deleteDevice,
    },
  ]}
/>
```

### Navigational Actions

```tsx
<MoreActionsMenu
  items={[
    {
      label: 'View details',
      href: `/devices/${deviceId}`,
    },
    {
      label: 'Open in a new tab',
      href: `/devices/${deviceId}/activity`,
      openInNewTab: true,
    },
  ]}
/>
```

### Controlled Visibility and Placement

```tsx
<MoreActionsMenu
  items={items}
  align="start"
  side="right"
  sideOffset={8}
  open={isMenuOpen}
  onOpenChange={setIsMenuOpen}
  contentClassName="shadow-lg"
/>
```

These examples illustrate the component contract. The specific icon components and consumer callbacks must come from the consuming feature.

## Accessibility Considerations

The menu delegates core menu semantics and keyboard interaction to the shared dropdown primitives. Consumers should still observe the following responsibilities:

- Keep the default `ariaLabel` or provide a more specific label when the surrounding context is ambiguous.
- Give custom triggers an accessible name because replacing the default trigger also replaces its default `aria-label`.
- Use concise, action-oriented labels.
- Use `disabled` rather than merely ignoring a callback so the menu exposes the disabled state and applies the expected interaction behavior.
- Avoid relying on color alone to communicate danger; the item label should describe the destructive action clearly.
- Use `openInNewTab` only when the new-tab behavior is intentional, since it changes navigation expectations.

## Styling and Layout Contract

The component uses ODS utility classes directly rather than accepting a complete styling theme. The main visual contracts are:

- trigger: outline icon button with card background;
- content: 200-pixel minimum width, card background, border, and compact radius;
- item: full-width flex row with 16-pixel horizontal padding and 12-pixel vertical padding;
- icon: secondary text, or error text for danger items; and
- label: primary text with the `text-h4` typography utility.

The menu content has no default shadow. Consumers may append one with `contentClassName` when the host surface requires it, while still following the source guidance for portal and stacking-context management.

## Migration Guidance

The component is explicitly deprecated in favor of the `ActionsMenu*` family. Migration should preserve the following behavior where needed:

| Existing More Actions Menu behavior | Migration concern |
| --- | --- |
| `trigger` | Map to the replacement API’s custom-trigger option. |
| `open` and `onOpenChange` | Keep the menu controlled using the replacement controlled-state props. |
| `onCloseAutoFocus` | Forward the focus policy to the replacement menu. |
| `href` items | Preserve real-link navigation when the replacement supports link items. |
| `danger` items | Preserve destructive-action visual treatment and explicit labels. |
| Flat `items` array | Convert to the replacement item model, including groups or richer item types when useful. |

Because the replacement supports grouped items, checkboxes, and submenus, migration is also an opportunity to represent more complex action hierarchies instead of extending this deprecated component.

## Operational Boundaries

The More Actions Menu does not provide:

- permission checks;
- loading states for callbacks;
- error handling for failed actions;
- confirmation dialogs;
- data fetching or mutation logic;
- analytics events; or
- automatic filtering of items based on user or device state.

Those concerns belong to the consuming feature or to the replacement action-menu abstraction if it provides corresponding hooks.

## Summary

The More Actions Menu is a small adapter that turns an array of action descriptors into a positioned dropdown. Its most important implementation decisions are the real-link branch for `href` items, explicit disabled-link protection, controlled-state passthrough, and focus handling through the shared dropdown primitives. It remains useful for understanding existing frontend-core consumers, but new development should use the non-deprecated Actions Menu family.
