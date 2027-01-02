# Ui Hidden Highlight Hover

## Overview

The Ui Hidden Highlight Hover module is a small, reusable React UI module in `openframe-frontend-core`. It groups three presentation components that support compact information disclosure and emphasis patterns:

- `HiddenTagsPopup` displays additional tag values in an anchored removable list.
- `HighlightCard` and `HighlightCardGrid` present editorial or product highlights with responsive visual emphasis.
- `HoverDropdown` reveals links and actions from a hoverable or clickable trigger, including portal-based positioning for constrained layouts.

The module is presentation-focused. It does not fetch data, own application state beyond transient popup visibility, or define domain-specific navigation. Consumers provide items, labels, callbacks, and optional renderers.

## Module Boundaries

The module contains three source files under `openframe-frontend-core/src/components/ui`:

| Component | Primary Role | State Owned by the Component |
| --- | --- | --- |
| `HiddenTagsPopup` | Show hidden tag values and optionally remove them | None; visibility is controlled by the parent, with optional Escape handling |
| `HighlightCard` | Render one highlighted statement | None |
| `HighlightCardGrid` | Arrange highlight cards into a responsive two- or three-column layout | None |
| `HoverDropdown` | Show interactive rows around a trigger | Open state, hide timer, portal target, and measured panel placement |

The module depends on shared frontend primitives rather than implementing a separate styling or navigation system. In particular, the components use the shared `Button`, `EscapeLayer`, `cn`, `Link`, `useIsomorphicLayoutEffect`, generated icon, and React portal facilities visible in their source files.

## Architecture Overview

The components form independent UI patterns. Their common concern is controlled disclosure: a consumer supplies content and the module determines how that content is laid out, revealed, dismissed, or activated.

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Hidden["HiddenTagsPopup"]
    Consumer --> Highlight["HighlightCard or HighlightCardGrid"]
    Consumer --> Hover["HoverDropdown"]
    Hidden --> SharedButton["Shared Button"]
    Hidden --> Escape["EscapeLayer"]
    Hidden --> Styling["cn and ODS Styling"]
    Highlight --> Styling
    Hover --> SharedButton
    Hover --> Link["Link or Consumer Anchor Renderer"]
    Hover --> Layout["Layout Effect and Portal"]
```

## Component Responsibilities

### Hidden Tags Popup

`HiddenTagsPopup` renders a list of `HiddenTagItem` values in an absolutely positioned panel. The component is designed to be placed inside a relatively positioned field, badge, or autocomplete surface.

Its default visual behavior includes:

- An absolute panel beginning below its containing control.
- A minimum width of 200 pixels and a maximum width constrained by the available field width.
- A bordered card surface with a high stacking order and entrance animation.
- One row per item, with truncation for long labels.
- A remove button for each row when both `onRemove` and `disabled === false` are supplied.
- Optional Escape interception through `EscapeLayer`.

The `value` is intentionally typed as `unknown`. The popup does not interpret or serialize domain values; it returns the original value to `onRemove`. React keys and accessible remove labels use `String(value)` and `String(label)` respectively, so consumers should provide values whose string representations are stable and sufficiently distinct.

#### Hidden Tags Data Flow

```mermaid
sequenceDiagram
    participant Parent as "Parent Field"
    participant Popup as "HiddenTagsPopup"
    participant Layer as "EscapeLayer"
    participant User

    Parent->>Popup: Pass items and optional callbacks
    Popup->>Layer: Wrap list when onEscape exists
    User->>Popup: Click remove action
    Popup->>Parent: onRemove(item.value)
    User->>Layer: Press Escape
    Layer->>Parent: onEscape()
```

The popup stops propagation on the remove button before invoking the callback. This prevents a removal click from also triggering an ancestor interaction, such as opening or selecting the surrounding field.

### Highlight Card and Highlight Card Grid

`HighlightCard` renders a single statement using four values:

- `category`: the emphasized word or phrase.
- `categoryColor`: the text color applied to the category.
- `highlightBg`: the background color of the visual highlight behind the category area.
- `description`: the remaining statement text.

The component calculates a highlight width from the category length. Mobile and desktop use different per-character factors, and responsive utility classes switch between the two highlight layers. The text remains above the decorative layer through relative positioning and a higher stacking index.

`HighlightCardGrid` wraps cards in a responsive grid. It supports two or three columns on larger content widths and collapses to one column on smaller screens. It computes rows from the configured column count and applies borders based on both the row position and the item position within that row.

The border algorithm has two goals:

1. Mobile cards are separated vertically without a trailing border after the final item.
2. Desktop cards are separated horizontally within a row and vertically between rows, while the final row has no bottom border.

The grid accepts `cardClassName` so a consumer can replace the default card surface, border, radius, padding, and overflow treatment without changing card content.

#### Highlight Layout Flow

```mermaid
flowchart TD
    Items["HighlightCardItem Array"] --> Grid["HighlightCardGrid"]
    Grid --> Rows["Calculate Rows and Border Positions"]
    Rows --> Card["HighlightCard"]
    Card --> Width["Calculate Responsive Highlight Width"]
    Width --> Text["Render Emphasized Statement"]
    Text --> Surface["Responsive Card Surface"]
```

### Hover Dropdown

`HoverDropdown` is a generic interactive menu for a trigger and an array of `HoverDropdownItem` values. It supports both pointer hover and click toggling, which makes the component usable on touch-oriented devices where hover is unavailable.

The component owns the following transient behavior:

- `open`: whether the dropdown is rendered.
- A hide timeout used to delay closing after the pointer leaves the trigger or panel.
- `portalTarget`: either the document body or the active modal dialog.
- A measured position for the fixed dropdown panel.

Each item can contain an icon, label, URL, click callback, platform metadata, document-tree path, and an optional secondary action. Rows are rendered in one of three forms:

1. A link row when `href` exists.
2. A non-interactive label row when neither `href` nor `onClick` exists.
3. A button row when `onClick` exists without `href`.

A secondary action is rendered beside the primary row action. Its event handler prevents default behavior and stops propagation, so the secondary operation does not activate navigation or the primary click handler.

## Hover Dropdown Positioning

The dropdown is rendered through a React portal so it can escape local overflow and stacking contexts. The component selects the portal host when it opens:

- Normally, the host is `document.body`.
- When a modal dialog is active, the host is the closest dialog containing the trigger. This keeps pointer interaction inside the modal's active surface.

After rendering, `useIsomorphicLayoutEffect` measures both the trigger and panel. Placement prefers the side with enough horizontal room, then falls back to positioning above or below the trigger. The panel is clamped to viewport padding. If the portal host is transformed and the fixed panel does not land at the requested viewport coordinates, the component measures the discrepancy and corrects the coordinates.

```mermaid
flowchart TD
    Trigger["Trigger Hover or Click"] --> Open["Open Dropdown"]
    Open --> Host{{"Modal Dialog Active?"}}
    Host -->|"Yes"| Dialog["Portal to Containing Dialog"]
    Host -->|"No"| Body["Portal to Document Body"]
    Dialog --> Measure["Measure Trigger and Panel"]
    Body --> Measure
    Measure --> Right{{"Enough Space on Right?"}}
    Right -->|"Yes"| PlaceRight["Place Right of Trigger"]
    Right -->|"No"| Left{{"Enough Space on Left?"}}
    Left -->|"Yes"| PlaceLeft["Place Left of Trigger"]
    Left -->|"No"| Fallback["Place Above or Below and Clamp"]
    PlaceRight --> Panel["Interactive Dropdown Panel"]
    PlaceLeft --> Panel
    Fallback --> Panel
```

## Interaction Model

### Opening and Closing

Pointer entry calls the show handler, clears any pending hide timer, selects the portal host, and opens the panel. Pointer exit schedules a delayed close using `hideDelay`, which defaults to 200 milliseconds. The panel itself has matching pointer-enter and pointer-leave handlers so the user can move from the trigger into the portaled panel without immediately closing it.

Clicking the trigger toggles the open state and stops propagation. This supports touch and mobile interaction while preventing the click from reaching an ancestor message bubble or other container-level handler.

An empty `items` array is a special case: the component returns only the trigger children and does not render its wrapper or register additional interaction behavior. This keeps an empty dropdown from changing layout or event behavior.

### Navigation and Anchor Rendering

For URL-bearing items, `HoverDropdown` uses a default shared `Link` implementation unless the consumer provides `renderAnchor`. The render slot receives the URL, platform metadata, document-tree path, legacy new-tab flag, CSS class, and row content.

This design keeps routing policy outside the dropdown. Chat-aware consumers can route through their runtime, while ordinary consumers can use the default link behavior. The component only supplies row presentation and item metadata; it does not decide whether a link opens in the same tab, a new tab, an embed, or an in-app document tree.

### Keyboard and Accessibility Considerations

`HiddenTagsPopup` provides an accessible remove label in the form `Remove <label>` for each remove button. It also supports an explicit Escape callback, allowing the parent dialog or field to decide what closing the popup means.

`HoverDropdown` relies on the supplied `Button` and anchor primitives for keyboard semantics. Consumers should ensure the trigger passed as `children` is keyboard reachable and should provide meaningful labels for icons and secondary actions. The dropdown does not add a separate keyboard navigation model, focus trap, or active-item state.

## Styling and Responsive Behavior

The components use utility class strings aligned with the ODS design tokens:

- `HiddenTagsPopup` uses ODS border, card, text, and animation classes.
- `HighlightCard` uses content-width breakpoints to switch padding, typography, and decorative highlight dimensions.
- `HighlightCardGrid` uses one column on narrow layouts and two or three columns at the content breakpoint.
- `HoverDropdown` uses a high fixed stacking order, bounded height, scroll overflow, card styling, and hover transitions.

Inline styles are used only where values are dynamic or consumer-controlled: popup `style`, highlight colors and calculated widths, and dropdown coordinates. Static styling remains in class strings so the components inherit the application's design system.

## Extension Points

Consumers can extend behavior without modifying the module:

- Supply `className` and `style` to customize `HiddenTagsPopup` placement and presentation.
- Use `disabled` to preserve the hidden-tag list while suppressing removal controls.
- Pass `onEscape` when the popup needs to close before its containing dialog.
- Set `columns` and `cardClassName` on `HighlightCardGrid` to change grid density and surface styling.
- Provide `renderAnchor` to integrate dropdown links with application-specific routing.
- Use `targetPlatform` and `path` to carry routing context through the anchor renderer.
- Add `secondaryAction` for an independent operation that should not navigate the primary row.
- Adjust `side` and `hideDelay` to tune fallback placement and pointer transition behavior.

## Operational Constraints

The module is client-side React code. `HiddenTagsPopup` and `HoverDropdown` require browser interaction, and `HoverDropdown` additionally requires `document`, `window`, layout measurement, and portal support when it opens.

Consumers should account for the following constraints:

- `HoverDropdown` measures rendered dimensions, so its placement is intentionally tied to the browser layout lifecycle.
- Portaled content may outlive the trigger's local stacking context, but it remains bounded by viewport dimensions and modal pointer-event behavior.
- `HiddenTagsPopup` assumes an appropriate positioned ancestor when its default absolute placement is used.
- Highlight width is an approximation derived from character count, not text measurement. Unusually wide glyphs, localized text, or variable fonts may require consumer-level styling adjustments.
- The dropdown does not manage focus restoration, arrow-key navigation, or escape-to-close behavior. Those policies belong to the surrounding interaction system.

## Source Organization

The implementation is divided by UI pattern rather than by a shared internal abstraction:

- `openframe-frontend-core/src/components/ui/hidden-tags-popup.tsx` contains hidden tag types and the popup implementation.
- `openframe-frontend-core/src/components/ui/highlight-card.tsx` contains highlight item types, the single-card renderer, and the grid renderer.
- `openframe-frontend-core/src/components/ui/hover-dropdown.tsx` contains dropdown item types, anchor-rendering contracts, positioning logic, and row rendering.

Together, these files provide composable disclosure and emphasis primitives while leaving domain data, navigation policy, and higher-level state management to their consumers.
