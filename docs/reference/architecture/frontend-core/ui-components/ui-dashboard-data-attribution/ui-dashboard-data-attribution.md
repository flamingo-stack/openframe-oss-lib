# Ui Dashboard Data Attribution

## Purpose

The Ui Dashboard Data Attribution module provides the shared presentation primitives used to explain dashboard figures and synchronized records. It contains two related contracts:

- **Dashboard information cards** present a title, value, optional percentage, progress state, loading state, caption, icon, tooltip, and navigation target.
- **Data attribution lines** identify the external or mirrored system behind a value and show when that system was last synchronized.

The module belongs to the published `@flamingo-stack/openframe-frontend-core` package. It is intentionally presentation-focused: it does not fetch dashboard data, perform synchronization, or decide whether a page should display an attribution line. Callers provide the data and the loading scope.

## Architecture Overview

The module is composed of two independent UI paths that share the loading-scope convention and the design-system primitives supplied by the surrounding frontend library.

```mermaid
flowchart LR
    Page["Dashboard or Shared Page"] --> Card["Dashboard Information Card"]
    Page --> Attribution["Data Attribution"]
    Page --> SyncLine["Data Sync Line"]
    SyncLine --> Attribution
    Card --> LoadingScope["Loading Scope"]
    Attribution --> LoadingScope
    SyncLine --> LoadingScope
    Card --> Progress["Circular Progress"]
    Card --> Skeleton["Unified Skeletons"]
    Attribution --> SourceTypes["Data Sync Types and Source Labels"]
    Attribution --> DateFormat["UTC Date Formatting"]
```

### Component Responsibilities

| Component | Responsibility | Data It Owns | Data It Receives |
| --- | --- | --- | --- |
| `DashboardInfoCard` | Renders a dashboard statistic tile and its responsive loading state | Layout rules, formatting, progress presentation, skeleton structure, link behavior | Title, value, percentage, progress options, icon, caption, tooltip, loading flags, and URL |
| `DataAttribution` | Renders the canonical “Data from” and “Last updated” line | Text structure, separator behavior, date formatting, loading placeholder layout | Source name, source icon, last successful sync instant, and optional action |
| `DataSyncIcon` | Maps a supported synchronization source to its standard brand mark | Source-to-icon mapping | A `DataSyncSource` and optional icon size |
| `DataSyncLine` | Adapts a synchronization record into an attribution line | Source validation, loading-scope behavior, inline or right-aligned placement | Optional sync record, loading override, stated flag, inline flag, and optional action |

## Dashboard Information Cards

`DashboardInfoCard` is a stat-tile component for values that may need more context than a number alone. Its visual structure is:

1. An optional icon slot.
2. A title row containing title content and an optional status tag.
3. A value row containing the main value, an optional sub-value, percentage, and tooltip.
4. An optional two-line caption.
5. An optional responsive circular progress indicator.

A supplied numeric value is formatted with the runtime locale before rendering. String values are rendered unchanged.

### Value And Percentage Presentation

The `percentageDisplay` option controls the percentage independently from the progress-ring color:

- `auto` is the default. Warning and error progress variants use a colored tag; other variants use neutral parenthesized text.
- `plain` always renders neutral parenthesized text.
- `tag` always renders a colored tag. Success uses a success tag, warning and error retain their variants, and other values use a grey tag.

The percentage is not rendered when it is absent. A progress ring requires a percentage in the loaded state; while loading, the ring can still reserve its space.

### Progress And Overflow

The progress ring is optional through `showProgress`. Its visual size is responsive:

- The default is 24 pixels on mobile and 56 pixels from the medium breakpoint upward.
- A numeric `progressSize` changes the medium-and-up size while retaining the 24-pixel mobile ring.
- An object can specify `base`, `md`, and `lg` sizes independently.
- Each configured breakpoint renders a static responsive variant so Tailwind can discover the display classes.
- Stroke width scales with ring size and has a minimum of 2 pixels.

`progressOverflow` is forwarded to the circular progress primitive. The default clamping behavior keeps values in the 0–100 range. Overflow behavior can instead expose values above 100 as an excess arc.

### Loading Behavior

Loading is driven by either the explicit `loading` property or the surrounding loading scope. The card remains in the same layout position while its data is read:

- The value becomes a line skeleton.
- A caption reserves two lines when one is expected.
- A progress ring becomes a circular skeleton at each configured breakpoint.
- `loadingShowsPercentage` reserves the percentage area when the loaded card will display one.
- `loadingShowsSubValue` reserves the secondary value area.
- `titleLoading` replaces a known title with a title skeleton.
- `iconLoading` replaces the icon slot with a skeleton of the icon box.

This approach prevents layout shifts when a dashboard grid changes from loading to loaded content.

### Navigation And Accessibility Semantics

When `href` is present and the card is loaded, the complete card is rendered as a navigation link with pointer and hover styling. During loading, the same card is rendered as a non-focusable container rather than a link, so a skeleton cannot be activated accidentally.

The loading card exposes `aria-busy`. It does not announce its own content repeatedly; the surrounding region is expected to provide the appropriate loading announcement for a grid of cards.

### Card Layout Rules

The default card height is 64 pixels on mobile and 104 pixels from the medium breakpoint upward. Padding and gaps increase at the medium breakpoint. A caption changes the height to automatic so its two-line region is not clipped. The icon slot is 32 pixels on mobile and 56 pixels at larger sizes, with a smaller content area inside the bordered square.

## Data Attribution

`DataAttribution` is the canonical attribution row for a page displaying data from another system. It renders:

- The supplied source mark, if present.
- `Data from` followed by the caller-provided source name.
- A middle-dot separator on wider layouts.
- `Last updated:` followed by a UTC-formatted date, or `Never` when `lastUpdated` is null.
- An optional trailing action, such as a download control.

The row is responsive. On narrow layouts, its content stacks vertically. From the small content breakpoint upward, the source, separator, date, and action share a horizontal row.

### Date And Synchronization Semantics

`lastUpdated` represents the last successful synchronization instant as an ISO string. The component delegates formatting to the shared date formatter. A null value is meaningful and is displayed as `Never`; it should not be replaced with the current time or an empty value.

The component does not validate the source name or determine whether the source is supported. That policy belongs to `DataSyncLine` or to the caller when using `DataAttribution` directly.

## Data Synchronization Lines

`DataSyncLine` is the higher-level adapter for pages whose records are read from a synchronized mirror. It accepts an optional synchronization record and only renders when one of these conditions is true:

- A supported synchronization record is available.
- The page has stated that a synchronization line exists and is currently loading.

Unsupported or absent records produce no output after loading. This allows the same page layout to work for pages with and without a mirror-backed data source.

### Supported Source Marks

`DataSyncIcon` and `DataSyncLine` recognize the following source identifiers and display names supplied by the shared data-sync types:

| Source Identifier | Brand Mark |
| --- | --- |
| `clickup` | ClickUp |
| `hubspot` | HubSpot |
| `github` | GitHub |
| `openframe` | OpenFrame |
| `stripe` | Stripe |
| `quickbooks` | QuickBooks |

The source-to-icon map is deliberately centralized. New source identifiers should be added to the shared source type, display-name map, and icon map together.

### Placement And Actions

By default, `DataSyncLine` wraps the attribution row in a full-width container aligned to the end of the row. `inline` returns the attribution row directly so the caller can place it within an existing layout.

The optional `action` is passed through to `DataAttribution`. During loading, the action remains visually present but is marked inert. This preserves the final layout while preventing interaction with a control whose data context is not ready.

## Loading Scope Contract

Both card and attribution components consult the shared loading scope:

```mermaid
flowchart TD
    Scope["Loading Scope Active"] --> CardLoading["Dashboard Card Uses Skeleton State"]
    Scope --> AttributionLoading["Data Attribution Uses Skeleton State"]
    Scope --> SyncLoading["Stated Data Sync Line Holds Its Row"]
    NoScope["No Loading Scope"] --> CardLoaded["Dashboard Card Uses Explicit Loading Flag"]
    NoScope --> AttributionLoaded["Data Attribution Uses Supplied Values"]
    NoScope --> SyncLoaded["Data Sync Line Uses Sync Record"]
```

The scope provides a page-level default, while component-level flags allow more specific behavior. In particular, `DataSyncLine` combines the explicit `loading` flag and the loading scope, but only holds a skeleton when `stated` is true. A page that states no mirror-backed source therefore does not gain an empty loading row.

## Typical Usage Patterns

### Dashboard Statistic

```typescript
<DashboardInfoCard
  title="Open Tickets"
  value={openTicketCount}
  percentage={resolutionPercentage}
  showProgress
  progressVariant="success"
  href="/tickets"
  loading={isLoading}
/>
```

Use a title and value for the basic case. Add a progress ring when the percentage represents completion, and provide `href` only when the statistic has a meaningful destination.

### Data Attribution With An Action

```typescript
<DataAttribution
  icon={<QuickbooksIcon size={16} />}
  source="QuickBooks"
  lastUpdated={financials.syncedAt}
  action={<DownloadButton file={financials.export} />}
/>
```

Use `DataAttribution` directly when the page already owns the source naming and icon choice, or when the source is outside the standard synchronization source set.

### Mirror-Backed Data

```typescript
<DataSyncLine
  sync={pageData.sync}
  stated={pageUsesMirror}
  action={<DownloadButton file={pageData.export} />}
/>
```

Use `DataSyncLine` when the API returns a `DataSync` record. It selects the standard brand mark and display name, suppresses unsupported sources, and reserves the row during a stated loading phase.

## Integration Guidance

- Keep fetching and synchronization decisions outside this module.
- Treat `lastUpdated: null` as a valid “never synchronized” state.
- Pass stable source identifiers to `DataSyncLine`; do not bypass the shared source map with ad hoc casing.
- Use the loading scope for page-level consistency and explicit flags for fields whose loading behavior differs from the default.
- Preserve the supplied action during loading so the final row does not reflow, while relying on the component’s inert loading behavior to prevent premature interaction.
- Use captions for explanatory text beneath a statistic, and avoid embedding a third line in the title or value where it could be clipped by the fixed tile height.

## Behavioral Summary

```mermaid
flowchart TD
    Input["Page Supplies Data"] --> Kind{{"Dashboard Statistic or Synced Record?"}}
    Kind -->|"Statistic"| Statistic["Render Dashboard Information Card"]
    Kind -->|"Synced Record"| Sync["Resolve Data Sync Source"]
    Sync --> Supported{{"Supported Source?"}}
    Supported -->|"Yes"| Row["Render Data Attribution Row"]
    Supported -->|"No"| Omit["Render Nothing"]
    Statistic --> Loading{{"Loading Scope or Explicit Loading?"}}
    Row --> SyncLoading{{"Loading and Source Is Stated?"}}
    Loading -->|"Yes"| CardSkeleton["Reserve Card Layout with Skeletons"]
    Loading -->|"No"| CardValue["Render Value, Context, and Progress"]
    SyncLoading -->|"Yes"| RowSkeleton["Reserve Attribution Row with Skeletons"]
    SyncLoading -->|"No"| RowValue["Render Source and Last Updated Date"]
```
