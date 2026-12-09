# Ui Filter Hidden Highlight

The Ui Filter Hidden Highlight module is a collection of reusable React and TypeScript UI primitives from `openframe-frontend-core`. It brings together filter controls, transient selection surfaces, highlight presentation, media input, incident status presentation, information cards, field triggers, interactive cards, lazy mounting, and layout-preserving loading states.

The module is intentionally compositional rather than a single screen. Its components accept data and callbacks from feature modules, while shared primitives such as `Button`, `FieldWrapper`, loading scopes, skeletons, and styling utilities provide consistent interaction and visual behavior.

## Purpose and Scope

Ui Filter Hidden Highlight supports four related UI concerns:

- **Filtering and selection**: checkbox rows, selectable lists, modal filter drafts, filter pills, hidden selection popups, and input-shaped triggers.
- **Information presentation**: highlight cards, icon groups, incident feeds, leader rows, information rows, information sections, and information cards.
- **Content input and interaction**: image upload and replacement, hover menus, clickable cards, and lazy mounting.
- **Loading and layout stability**: skeleton-aware controls, loading scopes, content-preserving placeholders, and deferred rendering near the viewport.

The components are client-side React components where state, browser events, portals, file APIs, or interactive controls are required. The purely presentational incident feed and information rows can be rendered without local state, although they are still used as part of the frontend component library.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Feature Consumer"] --> Filters["Filtering and Selection"]
    Consumer --> Presentation["Information Presentation"]
    Consumer --> Interaction["Input and Interaction"]
    Consumer --> Loading["Loading and Layout Stability"]
    Filters --> Shared["Shared UI Primitives"]
    Presentation --> Shared
    Interaction --> Shared
    Loading --> Shared
    Shared --> Output["Accessible Responsive UI"]
```

The module does not own a data-fetching layer. Consumers provide filter options, selected values, counts, callbacks, image upload handlers, incident records, and card content. The module owns rendering, local draft state where appropriate, event handling, responsive layout, and accessibility metadata.

## Component Families

### Filtering and Selection

#### Filter Checkbox Item

`FilterCheckboxItem` renders a single facet row with a Radix checkbox, a label, and an optional localized count. The complete row is clickable, while the checkbox stops propagation so a single user action does not toggle the value twice. The `disabled` state prevents changes, uses a waiting cursor, and reduces opacity.

Its loading behavior is scope-aware. Within a loading scope, it renders an unchecked checkbox-shaped placeholder, preserves a known label when available, and replaces unknown labels and counts with text skeletons. This allows facet rows to retain their final height while data is being read.

#### Filter List Item and Filter List

`FilterListItem` is a selectable row for titled records with optional metadata. It exposes `selected`, `disabled`, and `onToggle`, supports pointer and keyboard activation, and communicates its state with `aria-pressed` and `aria-disabled`. `FilterList` manages the selected identifier array and supports both multiple selection and single selection.

The selection rules are:

1. In multiple mode, selecting appends an identifier and clearing removes it.
2. In single mode, selecting replaces the array with one identifier.
3. Clearing a single selection produces an empty array.
4. Disabled items do not invoke the toggle callback.

#### Filter Modal

`FilterModal` is the stateful composition point for sorting and filtering. It can render:

- Sortable columns through `SortColumnItem`.
- Facet groups of `FilterCheckboxItem` rows.
- Key-value tag filtering through `TagKeyValueFilter`.
- Date sorting and date-range selection through `DateFilterPanel`.
- Empty states, scroll fades, reset and apply actions.

The modal keeps a draft copy of regular filters, selected tags, date sort, and date range. Incoming values reseed the draft when the modal opens or when the serialized filter content changes. Applying commits all draft values through consumer callbacks. Resetting clears regular filters and tags, restores the configured default date sort, removes the date range, and closes the modal.

Empty filter groups are skipped. The empty state is shown only when there are no usable filter groups, sort columns, tag filters, or date filter. While facet data is loading, the modal keeps configured sort and date controls visible and substitutes loading groups for unread facet options.

#### Filter Pill Row

`FilterPillRow` provides a responsive shell for compact, mutually exclusive filter choices such as section or platform. It renders an icon, label, option buttons, and an optional result count. Each option can carry a numeric count, or `null` to reserve the count space with a skeleton while the count is loading.

The component also accepts custom children. When custom children are supplied, the standard option renderer is bypassed. Loading skeleton behavior applies to the standard options path, preserving declared labels and the row's count position.

#### Hidden Tags Popup

`HiddenTagsPopup` displays overflowed tags in an absolutely positioned panel. Each item contains a renderable label and an arbitrary value. When enabled, the popup supplies a remove button that calls `onRemove` with the original value. The forwarded ref and optional style support consumers that calculate placement, while `disabled` removes removal controls without hiding the items.

#### Input Trigger

`InputTrigger` is an input-shaped button for opening a custom popup, calendar, menu, or other non-Select surface. It supports leading and trailing icons, placeholder and selected labels, invalid styling, native button attributes, and forwarded refs for Radix `asChild` composition. In a loading scope, the field shell and icons remain present while the value becomes a field-value skeleton.

### Information Presentation

#### Highlight Card

`HighlightCard` presents a sentence whose category is colored and backed by a dynamically sized highlight band. Mobile and desktop use separate offsets and widths so the visual emphasis follows the responsive typography. `HighlightCardGrid` arranges cards in two or three columns on wider layouts and one column on smaller layouts, calculating right and bottom borders per row so the grid has no trailing dividers.

The card data is deliberately small: category text, category color, highlight background, and description. This keeps content decisions with the caller and the component focused on presentation.

#### Icons Block

`IconsBlock` renders a row of placeholder icon tiles from an array of icon identifiers. The current implementation uses the identifiers only to determine the number of tiles; each tile is a visual placeholder with selectable small, medium, or large sizing. Consumers should treat this as a layout block rather than an icon registry.

#### Incident Feed

`IncidentFeed` renders incident records oldest first. The newest item is open, while earlier items collapse into compact rows unless their status is `waiting`, in which case they remain open because they require human attention. Open items can show source, time, avatar, title, detail, and a status line. Empty feeds can show an `AnalyzingState` message.

The status model is `working`, `fixed`, `waiting`, or `approved`. Working uses an in-progress tone, waiting uses a warning tone, and fixed or approved use a success tone. The caller supplies status labels, making the component suitable for localized or product-specific copy.

The `anchor` option supports a normal top-growing feed and a bottom-anchored compact card with a top fade mask.

#### Information Cards and Rows

The information components cover progressively richer layouts:

- `InfoRow` renders a label, leader line, value, and optional icon.
- `LeaderRow` adds configurable label and value tones, optional status content, list-item rendering, and loading skeletons.
- `InfoCardRow` renders a lead section plus exactly two statistics, switching from a stacked mobile layout to a horizontal desktop layout.
- `InfoCard` renders a header, value rows, optional copy actions, progress bar, and footer links. It supports explicit skeleton shapes so callers can preserve known labels while unread values become bars.
- `InfoSection` renders a bordered set of labeled rows whose values can be text, links, images, assignee controls, status controls, or arbitrary custom nodes. Loading is applied around each value so embedded controls can draw their own skeleton form.
- `InfoHint` provides a shared informational tooltip trigger with an accessible visually hidden description.

`InfoCard`, `InfoCardRow`, `InfoSection`, and `LeaderRow` all follow the module's layout-stability rule: retain the final structure and replace only unread data with a skeleton. This prevents content from shifting when counts, values, or controls arrive.

### Input and Interaction

#### Image Uploader

`ImageUploader` is a controlled image selection surface. It supports file picking, drag and drop, replacement, removal, previews, authenticated image resolution, file-size and MIME or extension validation, loading overlays, errors, custom labels, and aspect-ratio overrides.

The consumer owns the upload operation. `onChange` receives a validated `File`; the component does not upload or persist it. Validation rejects unsupported types and files larger than the configured maximum, which defaults to 25 MB. The input is reset after selection so choosing the same file again can trigger a change event.

When a value exists, the component displays the preview and replacement or removal actions. When a value is absent, the dropzone is keyboard accessible as a button. During loading or disabled states, pointer, keyboard, drag, and file selection interactions are suppressed.

#### Hover Dropdown

`HoverDropdown` displays a portal-based menu when the trigger is hovered or clicked. It measures the trigger and panel to place the menu beside the trigger when possible, otherwise above or below it, while constraining placement to the viewport. A delayed hide keeps the menu open while the pointer moves from the trigger to the panel.

Items can be plain labels, buttons, links, or links rendered by a consumer-provided anchor function. They can carry icons, platform and document-tree metadata, a click handler, and an independent secondary action. The secondary action stops propagation and does not activate primary navigation.

The portal target is normally the document body. When the trigger is inside an active modal dialog, the menu is mounted at the end of that dialog so it remains inside the modal's pointer-event and stacking context. Empty item arrays return only the trigger children and do not create the portal or event wrapper.

#### Interactive Card

`InteractiveCard` is a clickable card shell. Clickability defaults to whether `onClick` exists, but can be explicitly enabled or disabled. The default interactive style changes the border and primary heading text on hover. A custom hover accent color is applied imperatively to the card border and primary text elements, excluding buttons, then cleared on pointer exit.

The component forwards a ref and all remaining HTML attributes. It is a visual interaction shell rather than a semantic link, so consumers should provide appropriate content and navigation behavior for their use case.

#### Lazy Mount

`LazyMount` reserves a sized box immediately and mounts its children only when the box approaches the viewport. It uses the shared near-viewport hook and never unmounts content after the first mount. The caller should provide a final aspect ratio or minimum height and may provide a placeholder, preventing lazy mounting from causing layout shifts.

### Loading and Layout Stability

#### Text Hold and Layout Hold

`TextHold` preserves the width and wrapping of known static copy while data is loading. Its bar mode makes the supplied words transparent and paints skeleton bars over the same inline line boxes; its blank mode reserves the space without drawing. It is inert and hidden from assistive technology.

`LayoutHold` remains as a deprecated compatibility component. It renders an invisible, inert copy of its children, but new consumers should render their actual layout inside a loading scope so each component can provide its own skeleton behavior.

## Data and Interaction Flows

### Applying Filters

```mermaid
sequenceDiagram
    participant User
    participant Modal as "Filter Modal"
    participant Draft as "Draft State"
    participant Consumer as "Feature Consumer"

    User->>Modal: Open filter surface
    Modal->>Draft: Seed filters, tags, and date values
    User->>Modal: Toggle facets or edit date range
    Modal->>Draft: Update local draft
    User->>Modal: Select Apply
    Modal->>Consumer: Commit filters, tags, and date result
    Modal->>User: Close modal
```

### Selecting a Filter List Item

```mermaid
flowchart TD
    Start["User activates a filter row"] --> Disabled{"Disabled?"}
    Disabled -->|"Yes"| Ignore["Ignore activation"]
    Disabled -->|"No"| Toggle["Compute next selected state"]
    Toggle --> Multiple{"Multiple selection?"}
    Multiple -->|"Yes"| Merge["Add or remove the identifier"]
    Multiple -->|"No"| Replace["Replace selection with one identifier or empty"]
    Merge --> Notify["Call onChange"]
    Replace --> Notify
    Notify --> End["Render updated selection"]
```

### Loading a Facet Surface

```mermaid
flowchart LR
    Data["Facet data unavailable"] --> Scope["Loading Scope active"]
    Scope --> Stable["Keep modal and row geometry"]
    Stable --> Labels["Render known labels"]
    Stable --> Bars["Render skeletons for unread labels and counts"]
    DataReady["Facet data arrives"] --> Loaded["Render interactive options"]
```

## Accessibility and Interaction Contracts

- Checkbox controls expose accessible names from plain labels or explicit `ariaLabel` values.
- Filter list rows support Enter and Space in addition to pointer activation and expose pressed and disabled state.
- Modal actions are explicit Reset and Apply operations; draft changes are not committed until Apply.
- Loading surfaces use `aria-hidden` or inert behavior where the placeholder should not be interpreted as live content.
- `InfoHint` exposes its definition through a visually hidden description because its visible tooltip is hover-based.
- Image upload is keyboard operable when empty and exposes disabled state while unavailable.
- Hover dropdown secondary actions have independent accessible labels and do not trigger the primary row action.
- Long labels and values use truncation in bounded layouts, with title attributes where the component can safely expose the complete text.

## Responsive Behavior

The module relies on responsive utility classes and does not require consumers to provide separate mobile and desktop components.

- Filter modal content becomes a full-width sheet-like surface on narrow layouts and a bounded dialog on wider layouts.
- Filter pill rows wrap naturally, while highlight grids collapse to one column.
- Information cards stack their lead and statistics on narrow layouts and become horizontal on wider layouts.
- Hover dropdown placement is viewport-aware and falls back between side and vertical placement when space is limited.
- Image uploader sizing can be fixed or controlled with an aspect ratio.
- Incident feeds can grow from the top or anchor the newest item at the bottom.

## Integration Guidance

1. Keep filter state in the consuming feature unless the state is explicitly a modal draft.
2. Provide stable identifiers for filter options and incident items.
3. Treat counts and remote values as loading data, and provide known labels separately when possible so skeletons preserve geometry.
4. Supply a final size to `LazyMount` placeholders.
5. Perform image upload, persistence, and error recovery in the consumer of `ImageUploader`.
6. Use `renderAnchor` on `HoverDropdown` when navigation must pass through an application router or chat runtime.
7. Prefer the loading-scope pattern over duplicating complete loading and loaded trees.

## Boundaries and Non-Responsibilities

Ui Filter Hidden Highlight does not fetch facets, perform API requests, upload files, manage application-wide filter state, define product-specific incident status copy, or decide navigation destinations. Those responsibilities remain with consuming features and services. The module provides the stable UI contracts through TypeScript props, callbacks, and render slots.

## Source Organization

The components documented here are located under `openframe-frontend-core/src/components/ui/`:

- Filtering: `filter-checkbox-item.tsx`, `filter-list.tsx`, `filter-modal.tsx`, `filter-pill-row.tsx`, `hidden-tags-popup.tsx`, and `input-trigger.tsx`.
- Presentation: `highlight-card.tsx`, `icons-block.tsx`, `incident-feed.tsx`, `info-card-row.tsx`, `info-card.tsx`, `info-hint.tsx`, `info-row.tsx`, `info-section.tsx`, and `leader-row.tsx`.
- Interaction: `hover-dropdown.tsx`, `image-uploader.tsx`, `interactive-card.tsx`, and `lazy-mount.tsx`.
- Layout stability: `layout-hold.tsx`, plus the loading-scope and skeleton primitives consumed by the components above.
