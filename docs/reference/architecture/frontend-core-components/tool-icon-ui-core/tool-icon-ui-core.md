# Tool Icon Ui Core

## Purpose

The Tool Icon Ui Core module is the shared presentation layer for OpenFrame's frontend UI primitives. It combines tool identity, menus, forms, selection controls, loading states, cards, navigation helpers, pagination, attribution, and responsive presentation patterns into reusable React components.

The module is part of `openframe-frontend-core` and is consumed as a library rather than as a standalone page. Components receive data and callbacks from their host application; they do not own domain fetching, persistence, routing policy, or timer scheduling unless explicitly stated in a component contract.

The module tree reports 1,218 core components for `frontend-core-components`. The supplied core-component extraction for this page covers the tool icon and the UI primitives below. The descriptions and contracts in this document are limited to that supplied source set.

## Architectural Overview

The module is organized around a small set of layers:

- **Identity and visual language**: `ToolIcon`, badges, swatches, avatars, benefit rows, cards, and application frames.
- **Interaction primitives**: action menus, dropdowns, autocomplete, checkboxes, chevrons, color selection, and assignment controls.
- **Surface composition**: drawers, dashboard cards, announcement bars, crossfade panels, brand grids, and window frames.
- **Data-state presentation**: skeletons, loading regions, analyzing states, cursor pagination, and data-attribution lines.
- **Accessibility and responsive behavior**: WAI-ARIA menu behavior, keyboard navigation, inert loading controls, mobile drill-down menus, collision-aware overlays, and breakpoint-specific layouts.

```mermaid
flowchart LR
    Host["Host Application"] --> Contracts["Typed Component Contracts"]
    Contracts --> Identity["Identity And Visuals"]
    Contracts --> Interaction["Interaction Primitives"]
    Contracts --> Surfaces["Surface Composition"]
    Contracts --> DataState["Data State Presentation"]
    Interaction --> Overlay["Popover And Menu Overlays"]
    SurfaceTokens["ODS Tokens And Shared Utilities"] --> Identity
    SurfaceTokens --> Interaction
    SurfaceTokens --> Surfaces
    SurfaceTokens --> DataState
    Overlay --> SurfaceTokens
```

## Component Inventory

The supplied source set contains the following primary areas.

| Area | Components and responsibilities |
| --- | --- |
| Tool identity | `ToolIconProps` resolves a tool mark by naming convention and caches the result. |
| Menus | `ActionsMenuProps`, `ActionsMenuGroup`, `ActionsMenuItem`, `ActionsMenuItemIconAction`, and `ActionsMenuTriggerProps` model grouped actions, radio and checkbox choices, nested submenus, links, secondary actions, and loading-safe triggers. |
| Forms and selection | `AdminFormDrawerProps`, `AssigneeDropdownProps`, `TicketAssigneeOption`, `AutocompleteSingleProps`, `AutocompleteMultipleProps`, `AutocompleteOption`, `CheckboxProps`, `CheckboxWithDescriptionProps`, `ColorPresetSelectProps`, `ColorPreset`, and `ColorSwatchProps`. |
| Status and feedback | `AnalyzingStateProps`, `AnnouncementBarViewProps`, `AutoRefreshControlProps`, `AutoRefreshOption`, `ContentLoaderProps`, and `CursorPaginationProps`. |
| Layout and cards | `AppWindowFrameProps`, `BenefitCardProps`, `BenefitCardGridProps`, `BenefitItem`, `BenefitListProps`, `BrandAssociationCardProps`, `BrandAssociationItem`, `BrandAssociationGridProps`, `CardHorizontalProps`, `DashboardInfoCardProps`, and `CrossfadePanelsProps`. |
| People and attribution | `AvatarStackPerson`, `AvatarStackProps`, and `DataAttributionProps`. |

The source locations for the supplied implementation are available in the [OpenFrame frontend core source tree](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components).

## Runtime Relationships

```mermaid
flowchart TD
    ToolType["Tool Type"] --> ToolIcon["Tool Icon"]
    ToolIcon --> IconResolver["Named Icon Resolver"]
    IconResolver --> IconSet["Generated Icon Set"]

    MenuTrigger["Menu Trigger"] --> ActionsDropdown["Actions Menu Dropdown"]
    ActionsDropdown --> ActionsMenu["Actions Menu"]
    ActionsMenu --> MenuRows["Grouped Menu Rows"]
    MenuRows --> Links["Links And Actions"]
    MenuRows --> Submenus["Submenus And Mobile Drill Down"]

    FormHost["Form Host"] --> Autocomplete["Autocomplete"]
    FormHost --> AdminDrawer["Admin Form Drawer"]
    FormHost --> ColorPicker["Color Preset And Picker"]
    FormHost --> Assignment["Assignee Dropdown"]

    LoadingScope["Loading Scope"] --> LoadingForms["Component-Owned Skeletons"]
    LoadingForms --> Autocomplete
    LoadingForms --> AdminDrawer
    LoadingForms --> Cards["Cards And Lists"]
    LoadingForms --> Pagination["Cursor Pagination"]
```

## Tool Identity

### Tool Icon Resolution

`ToolIcon` accepts a `toolType`, an optional numeric `size`, and an optional `className`. It does not import a tool-specific logo directly. Instead, it converts the tool type to a lower-case, hyphen-separated name and asks the shared icon resolver for a grey logo mark.

For a value such as `OPENFRAME_CHAT`, resolution tries the longest product prefix first:

1. `openframe-chat-logo-grey`
2. `openframe-logo-grey`

The first matching icon is cached in a module-level map. A missing icon is also cached as `null`, so an unsupported tool does not repeatedly query the resolver. `SYSTEM` and other tools without a matching logo render no element. This means adding a logo to the icon set is sufficient to make a new tool visible; the component contains no hard-coded tool registry.

The icon is rendered with `createElement`, preserving the icon-set component as the source of the mark. The mark uses `currentColor`, allowing its surrounding text color to control the visual tone.

Source: [`tool-icon.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/tool-icon.tsx).

## Menus And Overlay Interaction

### Actions Menu Model

`ActionsMenu` renders groups of `ActionsMenuItem` values. An item can be:

- A normal action with `onClick`.
- A checkbox that invokes its callback while keeping the menu open.
- A radio choice that can expose `checked` state and normally closes after selection.
- A submenu with nested items, optional footer content, and a configurable collision boundary.
- A separator.
- A navigation link through `href`, optionally opened in a new tab.
- A row with a separate `iconAction`, such as an external-link affordance.
- A preview row with `onHoverStart` and `onHoverEnd` callbacks.

`ActionsMenuGroup` supplies optional grouping identity and separators. `ActionsMenuProps` also supports a header, footer, visual variant, and scroll fading.

Two visual variants are defined:

- **Default** uses the page-ground surface and responsive 48-pixel rows from the medium breakpoint.
- **Overlay** uses the menu surface, compact 40-pixel rows, and 20-pixel glyphs.

### Dropdown Behavior

`ActionsMenuDropdown` adds the trigger, Radix dropdown positioning, controlled or uncontrolled open state, collision handling, loading behavior, and mobile drill-down behavior. Its default trigger is `ActionsMenuTriggerButton`, which uses an ellipsis icon, an accessible “More actions” label, and an outline icon-button treatment. Hosts can supply `customTrigger` when the menu must use a field or domain-specific control.

Important interaction rules are implemented centrally:

- The first enabled row receives focus after opening.
- Arrow keys wrap through menu rows; Home and End jump to the first and last row.
- Escape closes the deepest submenu first, then the mobile page, then the root menu.
- A menu closes after ordinary selection unless `closeOnSelect` is false. Checkbox and submenu items remain open.
- Deliberate scrolling of the trigger's containing surface closes the menu after a 12-pixel movement threshold.
- Mobile drill-down renders a submenu as a new menu page with a Back row.
- While `loading` or inside a loading scope, the trigger remains visible but inert and the menu cannot open.
- Overlay-open state is reported to the surrounding overlay registry when one is available.

The menu uses Radix primitives, Floating UI auto-updates, collision padding, portal containers, and shared scrolling and loading utilities. The menu owns its keyboard behavior because its rows are custom elements rather than Radix menu items.

Source: [`actions-menu.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/actions-menu.tsx) and [`actions-menu-trigger.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/actions-menu-trigger.tsx).

## Forms And Selection

### Autocomplete

`Autocomplete` supports both single and multiple selection through discriminated props:

- `AutocompleteSingleProps<T>` uses `value: T | null` and `onChange` with a nullable value.
- `AutocompleteMultipleProps<T>` uses `value: T[]`, optional `maxItems`, tag rendering, tag limits, and optional wrapping.
- `AutocompleteOption<T>` contains a label, value, optional leading icon, and optional description.

The component supports local filtering, server search, free-solo values, creatable options, custom option rendering, validation, clear behavior, loading rows, and selected values that are not present in the current server response. During server search, the previous settled options remain visible while a request is pending. The selected option is remembered separately so a selected value does not fall back to displaying only its raw identifier.

Keyboard behavior includes Arrow Up and Arrow Down navigation, Enter selection or creation, Escape reset, and clear-on-open configuration. The popover follows the input while the mobile keyboard changes viewport geometry. A loading scope replaces the field with a skeleton; option loading preserves the field and announces the option region through a loading region.

### Assignee Dropdown

`AssigneeDropdown` has default and compact variants. Both accept the current assignee, options, loading state, pending assignment state, and an `onAssign` callback.

- The default variant displays the assignee, an edit affordance, and an autocomplete while editing.
- The compact variant displays an avatar or an assign-user icon and uses `SearchableSelect`.
- Selecting the current compact assignee again unassigns the user.
- Deleted accounts use the deleted-user avatar and error-colored name.
- `onSearchChange` enables server-side search without requiring the current assignee to appear in the current result page.
- `onTriggerClick` can intercept the compact trigger for flows such as an AI takeover confirmation.

### Checkboxes And Toggles

`Checkbox` wraps Radix Checkbox and narrows Radix's `true | false | indeterminate` result to the library's boolean callback contract. It exposes shared box and indicator classes so consumers can size both the live control and its skeleton consistently.

`CheckboxWithDescription` composes the checkbox with a title and description in a bordered card. The copy remains visible while the checkbox itself becomes a size-matched skeleton during loading.

`ChevronButton` is a quiet expand or collapse button. It derives its glyph and accessible label from `isExpanded`, or from the requested direction when no controlled state is supplied.

### Color Selection

`ColorPresetSelect` displays a color swatch and uses `ActionsMenuDropdown` for preset selection. The default palette is the ticket-status palette, and a custom option preserves the current color without assigning a preset key.

`ColorPickerInput` provides a saturation and hue picker plus HEX, RGB, and HSL channel editors. Its public value contract is always a hexadecimal color. Conversion and validation are delegated to the shared color utilities. Channel values are clamped to their valid ranges and draft values are synchronized when the external color changes.

`ColorSwatch` is a small non-interactive color preview. In a loading scope it preserves its box with a skeleton instead of exposing a misleading color.

## Form Drawer And Data Entry

`AdminFormDrawer` is a right-side editor for forms that are too long or dense for a modal. It provides:

- A title and optional subtitle.
- A real form with a generated form ID.
- Loading skeleton fields while the record is fetched.
- A save callback, disabled and saving states, and an error line.
- Footer extras, footer actions, and status content.
- A remembered resizable width through `storageKey`.
- An unsaved-changes guard rendered inside the drawer footer.

Enter submission is prevented for fields marked with the `data-no-submit-on-enter` convention. Save is associated with the form through its `form` attribute, keeping one activation path for mouse and keyboard users. Closing is ignored while saving. When dirty, the drawer first presents “Keep editing” and “Discard” rather than opening a confirmation dialog underneath the drawer.

## Layout And Presentation Surfaces

### Announcement Bar

`AnnouncementBarView` is a pure one-line announcement strip. Its approved design is a 44-pixel bar with responsive edge spacing, a title, optional leading adornment, a desktop CTA, and an always-trailing adornment. Below the medium breakpoint, the content row becomes the tap target and the CTA is visually replaced while remaining keyboard reachable.

The component owns no announcement state, fetching, navigation, or dismissal behavior. The host supplies `onContentClick` and the trailing control. `ANNOUNCEMENT_BAR_HEIGHT_CLASS` is exported for matching placeholders.

### Application Window Frame

`AppWindowFrame` creates decorative desktop-window chrome: three non-interactive dots, a centered title, a flexing body, and an optional footer. An agent slug is passed to `useAgentTint`; the component names the agent rather than hard-coding a color. The body fills the available column height when the host supplies a height.

### Cards And Benefit Presentation

`Card` supplies bordered default and flat panel variants, with header, title, description, content, and footer primitives. `CardHorizontal` is a compact category card with an optional left border.

`BenefitCard` supports default, dark, and authentication-focused visual treatments. `BenefitCardGrid` clones its child cards to apply responsive border rules for two-, three-, and four-column layouts. `benefitCardBorderClass` centralizes the row math so divider behavior remains correct as the grid changes breakpoint.

`BenefitList` renders a wrapping row of short benefit statements. It can combine host-provided items with trial terms, preserve the requested order, center the row, and hold dynamic values using `TextHold` placeholders. `trialBenefits` maps trial metadata to the shared trial icons.

### Brand Association Grid

`BrandAssociationCard` accepts either a React element or an icon component, descriptive copy, and a link. Named platform links use the shared runtime navigation rule; other links are external links opened in a new tab. `BrandAssociationGrid` lays cards out in two or three columns and computes responsive border placement for incomplete final rows.

### Crossfade Panels

`CrossfadePanels` keeps all panels mounted in one grid cell and changes opacity and visibility between them. This preserves the maximum panel height and avoids layout shift. Inactive panels are marked `inert`, `aria-hidden`, and `pointer-events-none`; the active panel is raised above the outgoing panel during the transition. Reduced-motion users receive an immediate swap.

This component is intended for lightweight content surfaces that benefit from a seamless switch. It is not a replacement for mount-on-demand tab content when hidden panels are expensive or have their own lifecycle requirements.

### Dashboard Information Card

`DashboardInfoCard` displays a title, optional title slot and tag, value, optional sub-value, percentage, progress ring, caption, icon slot, tooltip, and optional navigation link. It supports responsive progress-ring sizing and overflow semantics through `CircularProgress`.

Its loading behavior preserves the loaded card's geometry. Known labels and icons remain real unless their own loading flags are enabled; value, caption, percentage, progress ring, and sub-value receive line- or shape-matched placeholders. A loading card is not rendered as a link, preventing a skeleton from becoming focusable or navigable.

## Loading And Feedback States

### Loading Scopes

Several components use the shared loading scope as a context-wide switch. The pattern is intentionally component-owned: the loaded copy and layout remain stable while data-dependent controls replace only the parts that are not known yet.

Examples include:

- `Autocomplete`, which replaces the field when its value is not available and uses loading rows for an option request.
- `Badge`, `Checkbox`, `ColorSwatch`, and `AvatarStack`, which preserve their own dimensions with skeletons.
- `AdminFormDrawer`, which replaces form fields with a loading region.
- `DashboardInfoCard`, which holds data-dependent lines and progress shapes.
- `CursorPagination`, which holds the count until the first page is known.
- `DataAttribution`, which preserves the attribution line while source and date are read.

### Analyzing State

`AnalyzingState` communicates active work rather than passive loading. It renders three staggered, fading rows, a live cyan pulse, and the supplied status label with typing dots. The rows are decorative and the outer element exposes `role="status"`. Reduced motion is respected by the shared live-pulse styling.

### Content Loader

`ContentLoader` provides card, form, detail, and list skeleton variants. It announces a loading region by default and supports a custom label, item count, title visibility, and nested-region suppression. `CardLoader`, `FormLoader`, `DetailLoader`, and `ListLoader` are convenience wrappers.

## Pagination And Refresh

### Cursor Pagination

`CursorPagination` is cursor-based rather than page-number based. It accepts next and previous availability, cursors, optional totals, and callbacks. `cursorPaginationText` centralizes the wording for counts, ranges, totals, and unknown continuation counts.

The full control can show an informational line, reset button, previous button, and next button. The compact form hides text labels at smaller widths. `CursorPaginationSimple` provides icon-only controls for dense surfaces. During the initial count load, the informational line becomes a skeleton and the real navigation controls are inert; once a count is known, the count stays visible while buttons are disabled as needed.

### Auto Refresh

`AutoRefreshControl` is a presentational picker. `AUTO_REFRESH_OFF` and `DEFAULT_AUTO_REFRESH_OPTIONS` define the default values, while `autoRefreshIntervalMs` safely parses seconds and minutes into milliseconds. Invalid or hand-edited values return `null`, so this component never starts a timer by itself. The host owns scheduling, gating, URL state, and the actual refresh operation.

## People And Data Attribution

### Avatar Stack

`AvatarStack` displays overlapping round avatars with an optional overflow count. It supports variable-width mode through `max` and fixed-width mode through `slots`, which is useful for aligned table columns. `total` allows a server to provide a sample of people plus the full group size.

The first visible person is assigned the highest stacking order, keeping the primary face fully visible. The ring class must match the containing surface. Empty groups render nothing; loading renders the expected number of avatar skeletons.

### Data Attribution

`DataAttribution` standardizes “Data from … · Last updated …” lines and uses UTC formatting through the shared date utility. Its action slot is rendered but inert while the attribution is loading. `DataSyncIcon` maps known synchronization sources to their standard marks, and `DataSyncLine` renders either a real attribution or a matching skeleton when a page is known to have a mirror source.

A page that does not state that it has a synchronization source does not render a loading line merely because the page is loading. This distinction prevents absent metadata from creating layout that later disappears.

## Accessibility And Responsive Guarantees

The supplied components encode several cross-cutting guarantees:

- Menu triggers and rows receive accessible labels, roles, checked state, and keyboard movement.
- Loading controls are inert or replaced by non-interactive skeletons rather than exposing half-ready actions.
- Hidden crossfade panels are removed from focus and assistive technology through `inert` and `aria-hidden`.
- Links opened in new tabs receive `noopener noreferrer`.
- Server-search controls preserve selected labels when the current result page does not contain the selected record.
- Mobile layouts use content breakpoints, viewport collision padding, and full-width drill-down surfaces where appropriate.
- Focus and hover previews are separated so opening a menu does not accidentally preview its first row.
- Decorative marks, window dots, and swatches are hidden from assistive technology where they do not add semantic information.

## Data And Ownership Boundaries

The module is intentionally UI-focused. Hosts own:

- Fetching, caching, and persistence of records and options.
- Assignment mutations and error recovery.
- Auto-refresh scheduling and URL synchronization.
- Navigation destinations and platform runtime setup.
- Whether a page has a data synchronization source.
- Domain-specific labels, item groups, and action callbacks.

The module owns presentation contracts, interaction semantics, loading geometry, keyboard behavior, and shared ODS styling. Keeping these boundaries intact prevents a visual primitive from silently becoming a domain service.

## Extension Guidelines

When adding a component to Tool Icon Ui Core:

1. Expose a typed props interface that clearly separates displayed data from callbacks.
2. Reuse existing ODS tokens and shared utilities instead of duplicating spacing, loading, collision, or navigation rules.
3. Give data-dependent components a geometry-preserving loading form when the loaded state is not immediately known.
4. Keep timers, network calls, persistence, and domain mutations in the host unless the component contract explicitly requires otherwise.
5. Preserve keyboard and screen-reader behavior when replacing a primitive with a custom visual row.
6. Prefer a named resolver or shared registry for identity marks over a growing hard-coded conditional list.
7. Add a child documentation file only when the module tree defines a child module; the supplied tree defines no child beneath `tool-icon-ui-core`.

## Source References

The supplied implementations are located in the following repository paths:

- [Tool icon](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/tool-icon.tsx)
- [Actions menu](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/actions-menu.tsx)
- [Actions menu trigger](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/actions-menu-trigger.tsx)
- [Admin form drawer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/admin-form-drawer.tsx)
- [Autocomplete](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/autocomplete.tsx)
- [Dashboard information card](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/dashboard-info-card.tsx)
- [Data attribution](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/data-attribution.tsx)
- [Content loader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/content-loader.tsx)
- [Cursor pagination](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/cursor-pagination.tsx)

For the remaining supplied primitives, use the same `openframe-frontend-core/src/components/ui` source directory and the component filenames represented by their props names.
