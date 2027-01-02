# Ui Searchable Select Service Slack Slider Sort

## Purpose

The Ui Searchable Select Service Slack Slider Sort module groups reusable frontend primitives for selecting, presenting, filtering, and ordering data in OpenFrame interfaces. It contains five independent UI concerns:

- **Searchable Select** provides a select-style popover with local or server-backed search, loading states, list or grid layouts, and accessible option semantics.
- **Service Card** presents service metadata and values with loading placeholders, copy actions, external navigation, and optional secret masking.
- **Slack Channel Chip** renders a compact Slack channel reference that can optionally link to the channel.
- **Slider** adapts a native range input to the library's styling and array-based value callback convention.
- **Sort Column Item** renders a clickable sort criterion and cycles through ascending, descending, and cleared states.

These components are exported from the `openframe-frontend-core` package, published by this repository as `@flamingo-stack/openframe-frontend-core` version `0.0.108`.

## Module Location

The implementation belongs to the `openframe-frontend-core` source tree under `src/components/ui`:

- [Searchable Select source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/searchable-select.tsx)
- [Service Card source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/service-card.tsx)
- [Slack Channel Chip source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/slack-channel-chip.tsx)
- [Slider source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/slider.tsx)
- [Sort Column Item source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/sort-column-item.tsx)

## Architecture Overview

The module is presentation-focused. State that belongs to a page or data-fetching feature is passed through props and callbacks, while each component owns only the interaction state needed to render its control.

```mermaid
flowchart TD
    Consumer["OpenFrame Feature"] --> SearchableSelect["Searchable Select"]
    Consumer --> ServiceCard["Service Card"]
    Consumer --> SlackChip["Slack Channel Chip"]
    Consumer --> Slider["Slider"]
    Consumer --> SortItem["Sort Column Item"]
    SearchableSelect --> Popover["Radix Popover"]
    SearchableSelect --> SearchState["Local Or Server Search"]
    ServiceCard --> LoadingScope["Loading Scope"]
    ServiceCard --> ChatRuntime["Chat Runtime Navigation"]
    SlackChip --> LinkShim["Link Shim"]
    Slider --> NativeRange["Native Range Input"]
    SortItem --> SortState["Sort Direction Callback"]
```

## Component Responsibilities

### Searchable Select

`SearchableSelect` is a controlled select-like control whose dropdown begins with a search input. Its public contracts are `SearchableSelectOption` and `SearchableSelectProps`.

#### Option Model

Each `SearchableSelectOption` contains:

- `value`: stable identifier returned by selection.
- `label`: visible option text and the default local-search field.
- `icon`: optional leading or tile visual.
- `keywords`: optional additional local-search terms.

The `SearchableSelectProps` contract controls the option list, selected value, trigger presentation, labels, validation, loading, layout, rendering, and search behavior.

#### Local Search

When `onSearchChange` is absent, the component performs local filtering. It trims and lowercases the query, then matches the option label or any keyword. An empty query restores the complete `options` array.

```mermaid
flowchart TD
    User["User Types Query"] --> Normalize["Trim And Lowercase"]
    Normalize --> Match["Match Label Or Keywords"]
    Match --> Results["Render Matching Options"]
    Results --> Select["Select Option"]
    Select --> Callback["Call On Value Change"]
```

#### Server Search

When `onSearchChange` is provided, the component treats `options` as the server response rather than a locally filterable source. Every query is forwarded to the callback. Closing a non-empty search reports an empty query so the host can restore its initial result set.

While a server request is loading, the component keeps displaying the last settled list when one exists. Skeleton rows are shown only when there is no list to display. The last option observed for the selected value is remembered so the default trigger can continue to show a meaningful label even when the current server response does not contain that value.

```mermaid
sequenceDiagram
    participant User
    participant Select as "Searchable Select"
    participant Host as "Feature Or Data Hook"
    participant Server

    User->>Select: Open dropdown
    User->>Select: Type query
    Select->>Host: onSearchChange(query)
    Host->>Server: Fetch matching options
    Server-->>Host: Return options
    Host-->>Select: Update options and loading state
    Select-->>User: Keep settled rows or show loading rows
    User->>Select: Choose option
    Select->>Host: onValueChange(value)
    Select->>Host: onSearchChange(empty query) when needed
```

#### Rendering And Accessibility

The default trigger is a button styled as a field. A caller can provide a custom trigger for icon-button or other specialized use cases. When the default trigger is used, `label`, `labelVariant`, `error`, and `id` integrate with `FieldWrapper` and expose the validation state.

The popover uses Radix Popover primitives and a portal container. Its content follows the viewport with collision padding and continuous position updates, which supports the mobile keyboard case. The options container uses `role="listbox"`, and each option uses `role="option"` with `aria-selected`. Loading and empty-result messages are status content rather than selectable options.

#### Layout Modes

- `list` is the default and renders full-width rows with an optional icon, label, and selected check mark.
- `grid` renders icon-picker-style tiles with centered labels. The grid uses auto-filled columns and can be sized through `contentClassName`.
- `renderOption` replaces the default option content while preserving selection and click behavior.

#### Loading Behavior

`isLoading` switches the list to loading rows. `loadingRows` overrides the default skeleton count. The default counts are eight rows for list mode and twelve tiles for grid mode. The search input remains available while the result area communicates loading state.

### Service Card

`ServiceCard` presents a service title, optional subtitle, icon, tag, and a list of value rows. Its public contract is `ServiceCardProps`; the implementation also defines the row-level types used to describe actions and display behavior.

A row can define:

- `label` and `value` for the visible pair.
- `href` for an open-in-new-tab action.
- `copyValue` when the copied value differs from the displayed value.
- `isSecret` for masked display and reveal behavior.
- `monospace` for values such as tokens or identifiers.
- `actions` to enable or disable copy, open, and reveal controls.

Copy is enabled by default. Open is enabled when `href` exists, and reveal is enabled when `isSecret` is true. The default action policy can be overridden per row.

```mermaid
flowchart TD
    Card["Service Card"] --> Header["Icon Title Subtitle And Tag"]
    Card --> Rows["Service Card Rows"]
    Rows --> Value["Value Box"]
    Value --> Copy["Copy Value"]
    Value --> Reveal["Reveal Secret"]
    Value --> Open["Open Link"]
    Rows --> Truncate["Truncation Detection"]
    Truncate --> Tooltip["Conditional Tooltip"]
```

#### Loading And Secret Safety

The component combines its explicit `loading` prop with the surrounding loading scope. During loading, the frame remains structurally present and values become skeleton bars. Actions remain visible but are disabled and removed from keyboard navigation.

Secret values are masked with bullet characters until revealed. A tooltip is disabled while a secret is masked so the raw value is not exposed through hover content. Copy still uses the configured copy value, and opening a link delegates to the chat runtime navigation helper.

### Slack Channel Chip

`SlackChannelChip` is an inline reference consisting of the Slack mark and a channel name. Its public contract is `SlackChannelChipProps`.

- When `name` is present, the visible name receives a `#` prefix.
- When `name` is missing, the fallback text is `Slack`.
- When `href` is present, the chip is rendered as an external link with a new-tab target and `noopener noreferrer`.
- When `href` is absent, the chip remains plain inline content.
- When the loading scope is active, the component keeps the Slack mark and replaces the name with a line skeleton.

This makes the component safe for incomplete records and consistent with progressive loading layouts.

### Slider

`Slider` wraps a native range input while exposing a controlled value as a number array. Its public `SliderProps` type omits the native `onChange` and scalar `value` attributes, then adds:

- `value?: number[]`, using the first element as the active value.
- `onValueChange?: (value: number[]) => void`.
- `min`, `max`, and `step` constraints.
- All other compatible native input attributes.

The component is currently a single-thumb slider. On every native change it converts the input value to a number and emits a one-element array. A forwarded ref points to the underlying range input, allowing a parent to integrate focus or imperative browser behavior.

```mermaid
flowchart LR
    Parent["Parent Value Array"] --> Range["Native Range Input"]
    Range --> Change["Native Change Event"]
    Change --> NumberValue["Convert To Number"]
    NumberValue --> Callback["onValueChange One Element Array"]
    Callback --> Parent
```

### Sort Column Item

`SortColumnItem` renders one sortable column and exposes the following contracts:

- `SortableColumn` identifies a column with `key`, visible `label`, and optional `sortKey`.
- `SortConfig` groups available columns with the active `sortBy`, `sortDirection`, and optional title.
- `SortColumnItemProps` receives the column, current direction, sort callback, and optional clear callback.

A click cycles through the sort state machine:

1. No current direction becomes ascending.
2. Ascending becomes descending.
3. Descending calls `onClear` when supplied; otherwise it wraps back to ascending.

The icon communicates the current state: a neutral switch icon for unsorted, an upward arrow for ascending, and a downward arrow for descending.

```mermaid
stateDiagram-v2
    [*] --> Unsorted
    Unsorted --> Ascending: click
    Ascending --> Descending: click
    Descending --> Unsorted: click with onClear
    Descending --> Ascending: click without onClear
```

## Shared Design And Runtime Patterns

### Controlled Interaction

Selection, sorting, and slider changes are communicated through callbacks. The host remains responsible for persistence, URL synchronization, server requests, and query invalidation. The components keep local state only where it is intrinsic to their interaction, such as popover visibility, search text, secret reveal state, and copied feedback.

### Loading Scope Integration

`ServiceCard` and `SlackChannelChip` participate in the shared loading-scope mechanism. This allows a page-level loading state to preserve layout while replacing values with skeletons. `SearchableSelect` uses explicit loading props because its loading state is tied to option retrieval and server-search semantics.

### Styling And Composition

The components use the shared `cn` utility to merge class names and compose design-system classes. They reuse library primitives such as buttons, inputs, field wrappers, tooltips, tags, skeletons, generated icons, and portal or navigation shims rather than recreating those behaviors locally.

## Integration Guidance

### Selecting An Option

Provide a stable option value and keep the selected value controlled by the parent. Use `onSearchChange` when the option set is fetched remotely, and debounce the callback in the host if the data source requires it.

```tsx
<SearchableSelect
  options={options}
  value={selectedValue}
  onValueChange={setSelectedValue}
  onSearchChange={setSearchQuery}
  isLoading={isLoading}
  placeholder="Select a device"
/>
```

### Displaying Service Values

Use explicit row metadata for secrets and links. Prefer `copyValue` when the human-readable value differs from the value users need to copy.

```tsx
<ServiceCard
  title="Integration"
  rows={[
    { label: 'Endpoint', value: endpoint, href: endpoint },
    { label: 'Token', value: token, isSecret: true, monospace: true },
  ]}
/>
```

### Applying Sort State

Keep the active direction in the parent and translate the selected column and direction into the feature's query or data transformation. Supply `onClear` when the third click should remove sorting.

## Boundaries And Non-Responsibilities

This module does not fetch data, debounce server requests, persist selection, or define application-specific sorting queries. It also does not provide multi-thumb slider behavior: `Slider` deliberately maps one native range value to a one-element array. Those concerns belong to the consuming feature or a higher-level hook.

## Published Package Context

The repository publishes the frontend package as `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The ecosystem facts identify OpenFrame OSS Frontend as a downstream consumer of this package through a package-preview dependency. Because these UI contracts are public package surface, changing a prop name, callback shape, or exported type can require coordinated consumer changes.
