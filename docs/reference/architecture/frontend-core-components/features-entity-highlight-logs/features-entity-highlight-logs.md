# Features Entity Highlight Logs

## Purpose

The Features Entity Highlight Logs module is a frontend component group in the OpenFrame frontend core library. It combines reusable building blocks for entity editing, media and highlight-video workflows, feature tables, filters, prototype embeds, and content links.

The module is not a single page or service. It is a set of typed React components and supporting utilities that host applications compose into entity detail pages, administrative forms, data tables, and content-management workflows.

The supplied implementation is published by the `@flamingo-stack/openframe-frontend-core` package. The module's components are client-side components where interaction, browser APIs, file selection, iframe messaging, or responsive layout is required.

## Responsibilities

The module provides five related responsibilities:

- **Entity editing:** a controlled Markdown-capable summary editor with AI provenance and confidence indicators.
- **Video presentation:** full-video and highlight-video playback, captions, summaries, and video-bite navigation.
- **Highlight production:** duration configuration, AI generation controls, cancellation, manual upload, preview, deletion, and editable SRT subtitles.
- **Feature-table infrastructure:** consistent grid-cell rendering, layout-property translation, filter dropdown behavior, and deterministic fixtures for table states.
- **Content and prototype management:** Figma prototype embedding, GitHub release links, and knowledge-base article links.

## Architecture Overview

The module is organized around composition rather than a shared domain model. Each component accepts explicit props and delegates specialized behavior to lower-level OpenFrame components.

```mermaid
flowchart TD
    Host["Host Entity Page or Admin Form"] --> Editing["Entity Editing"]
    Host --> Media["Video and Highlight Media"]
    Host --> Tables["Feature Tables and Filters"]
    Host --> Content["Content and Prototype Management"]

    Editing --> Summary["EntitySummaryEditor"]
    Media --> VideoSection["EntityVideoSection"]
    Media --> HighlightFlow["Highlight Video Workflow"]
    Tables --> TableLayout["FeatureTableLayout"]
    Tables --> FilterDropdown["FiltersDropdown"]
    Content --> Figma["FigmaPrototypeViewer"]
    Content --> LinkManagers["Release and Knowledge Base Managers"]

    Summary --> SharedUi["Shared UI and AI Enrichment Components"]
    VideoSection --> Video["Video Primitive"]
    HighlightFlow --> AI["AI Enrich Section"]
    HighlightFlow --> Preview["Video Preview and Upload"]
    TableLayout --> DataTable["DataTable"]
    FilterDropdown --> Portal["Portal and Collision Utilities"]
```

## Component Inventory

| Area | Public component or type | Primary role |
|---|---|---|
| Entity editing | `EntitySummaryEditorProps` | Contract for a controlled entity summary editor. |
| Video presentation | `EntityVideoSectionProps` | Contract for full video, highlight video, captions, summaries, and video bites. |
| Table cells | `GridTextWithDetailCellProps` | Contract for a two-line grid cell. |
| Table layout | `FeatureTableLayoutProps` | Contract for grid-specific table layout, height, and settings. |
| Table fixtures | `FeatureTableCase`, `IdleIntersectionObserver` | Shared loaded, loading, empty, and browser-test fixtures. |
| Prototype embedding | `FigmaPrototypeSection`, `FigmaPrototypeViewerConfig` | Figma section metadata and viewer configuration. |
| Filtering | `FilterSection`, `FiltersDropdownProps` | Filter groups, options, selection behavior, and dropdown placement. |
| Release links | `GitHubReleaseLink`, `GitHubReleasesManagerProps` | Editable GitHub release URL entries. |
| Highlight configuration | `HighlightConfigSectionProps` | Target highlight duration selection. |
| Highlight generation | `HighlightGenerationSectionProps` | AI generation action and status presentation. |
| Combined highlight workflow | `HighlightVideoCombinedSectionProps` | Configuration, generation, preview, upload, and subtitles in one form section. |
| Highlight preview | `HighlightVideoPreviewProps` | Existing-video display and manual upload. |
| Highlight workflow | `HighlightVideoSectionProps` | Earlier all-in-one highlight generation and preview API. |
| Knowledge-base links | `KBLink`, `KnowledgeBaseLinksManagerProps` | Editable relative knowledge-base article paths. |

## Entity Summary Editing

`EntitySummaryEditor` is a controlled form field for summaries associated with entities such as releases or interviews. The component normalizes an omitted `summary` to an empty string and emits every edit through `onSummaryChange`.

The editor supports:

- Custom labels, helper text, placeholders, minimum height, and container class names.
- Disabled state for read-only or in-progress forms.
- Markdown-oriented summary input.
- An `AIGeneratedBadge` when `isAIGenerated` is true.
- A `ConfidenceBadge` when `summaryConfidence` is a non-null number.

The component deliberately keeps summary editing separate from video-summary rendering. This lets an entity form edit text while a detail page can render the same value through its host-provided Markdown renderer.

## Video Presentation

`EntityVideoSection` is the display-side composition component for entity media. It has no data-fetching responsibility. The host supplies URLs, captions, summaries, video bites, and optional navigation callbacks.

### Video Resolution Rules

The component resolves media in the following order:

1. A YouTube URL is preferred when both `youtubeUrl` and `mainVideoUrl` are present.
2. The uploaded main video is used when no YouTube URL is present.
3. A highlight video is used when no full video exists.
4. The component returns no rendered content when there is no video, summary, or video-bite data.

When both a full video and a highlight video exist, the component renders `Full Video` and `Highlights` tabs. The underlying `Video` component remains the single playback primitive for both tabs.

### Captions and Summaries

Caption URLs can be supplied explicitly through `captionsUrl` and `highlightCaptionsUrl`. Alternatively, `captionsEntity` supplies an entity type and identifier that the runtime caption hook uses to derive both URLs. Explicit URLs take precedence over derived URLs.

The full-video tab receives the main poster, title, captions, centered layout, and optional loading priority. The highlight tab receives its own thumbnail and caption URL. A supplied `MarkdownRenderer` renders the video summary below the player; the section does not assume a particular Markdown implementation.

### Video Bites

`videoBites` are passed to `VideoBitesStrip`. The host can control publication filtering, title, profile, origin link, header content, navigation fallback, and marquee auto-scroll. The default bites title is `Key Moments`, and publication filtering and auto-scroll are enabled by default.

### Loading Behavior

When the surrounding loading scope is active, the component renders a player skeleton. The `skeletonTabs` prop preserves the real two-tab shape when the host knows that the eventual record contains both full and highlight videos. This prevents the loading layout from shifting when the record arrives.

## Highlight Video Workflow

The highlight components expose two composition levels. `HighlightVideoCombinedSection` is the newer complete workflow, while `HighlightVideoSection` is an older all-in-one API that remains available for hosts that need its progress and custom-preview behavior.

```mermaid
flowchart LR
    Config["Choose Target Duration"] --> Preconditions["Check Required Fields"]
    Preconditions --> Generate["Generate Highlight"]
    Generate --> Processing["Loading, Cancel, Success, or Error"]
    Processing --> Preview["Preview Result"]
    Preview --> EditCaptions["Edit Highlight SRT"]
    Preview --> Upload["Upload Manual Video"]
    Upload --> Preview
    Preview --> Delete["Delete Video"]
```

### Duration Configuration

`HighlightConfigSection` presents a select field with one-, two-, three-, four-, and five-minute choices. Three minutes is labeled as recommended. The selected value is represented in seconds and is returned through `onTargetDurationChange`.

The combined workflow places this configuration inside the AI enrichment section through its `configSlot`. The configuration can be disabled independently with `configDisabled`.

### AI Generation

`HighlightGenerationSection` adapts the shared `AIEnrichSection` to highlight-video generation. It computes default copy from the requested duration and changes the action label from `Generate Highlight` to `Regenerate Highlight` when a result already exists.

The generation contract includes:

- A trigger callback, processing state, and `canEnrich` gate.
- Required-field descriptions for incomplete prerequisites.
- Loading, success, and error status values with an optional message.
- Optional cancellation and cancellation-progress state.
- Custom title, description, button label, and loading label.

The default disabled message indicates that a source video must be uploaded and transcribed first. The implementation does not itself perform generation; it presents the host's operation state and invokes the host callback.

### Preview and Manual Upload

`HighlightVideoPreview` handles the reusable preview surface. It creates a browser file picker restricted to video files, invokes `onUpload`, shows upload progress when provided, and delegates actual playback to the injected `renderVideoPreview` function. This keeps storage, playback, and deletion policies in the host application.

The preview marks AI-generated results with `AIGeneratedBadge` and displays the duration when available. If no URL is supplied, it renders the configurable empty-state message.

`HighlightVideoCombinedSection` embeds the same concerns into one section and adds a built-in upload trigger. It also exposes the result source, thumbnail, duration, upload state, deletion callback, and optional upload-progress content.

### Subtitles

The combined workflow uses `SubtitlesEditor` with the `highlight-subtitles` field identifier. The value represents highlight SRT content, and `isSubtitlesAIGenerated` controls the provenance badge. Captions are described as selectable text tracks rather than burned-in subtitles.

## Legacy All-In-One Highlight API

`HighlightVideoSection` combines duration selection, AI generation, progress display, manual upload, and preview in one component. It additionally supports:

- An explicit `generationProgress` percentage.
- A disabled mode for cases such as a YouTube source being selected.
- An upload error message local to the component.
- An optional custom `VideoPreviewComponent`.
- A default preview backed by the shared `Video` primitive.
- An optional delete action.

New forms that need independent configuration, generation, preview, and subtitle composition can use the smaller components or `HighlightVideoCombinedSection`. Existing hosts can continue using `HighlightVideoSection` when its consolidated API is more appropriate.

## Feature Tables

### Grid Cell Contract

`GridTextWithDetailCell` maps a table subject and optional detail to `DataTable.Cell`. The primary text is rendered as the cell's subject and the detail becomes the secondary line. `detail` is omitted from the lower-level cell when it is empty.

`GRID_ACTION_BUTTON_CLASS` provides the standard bare action-button sizing for a grid table's action cell. The action cell itself remains responsible for the surrounding frame.

### Layout Translation

`dataTableLayoutProps` translates feature-table layout props into the lower-level `DataTable` props:

- Card layout passes only `layout`.
- Grid layout passes `layout`, `maxHeight`, and `settings`.
- `tableMaxHeight` and `tableSettings` therefore affect grid tables without changing card tables.

`hasSlotContent` recognizes meaningful React nodes while treating `null`, `undefined`, `false`, and an empty string as empty. This prevents an empty metadata row from consuming space in a grid table.

### Fixtures and Test States

`feature-tables.fixtures.tsx` centralizes deterministic examples for policies, scripts, schedules, script executions, knowledge-base rows, logs, tenants, and devices. Each table has loaded, loading, or empty cases as appropriate. The fixtures are designed for markup and layout tests, not production data.

The fixtures use a fixed timestamp and a no-op callback so tests do not depend on the system clock or time zone. `IdleIntersectionObserver` supplies the browser API missing from jsdom and deliberately never reports an intersection. The fixture catalog covers:

- Card-layout table markup.
- Grid-layout behavior through the same table props.
- Loading skeleton row counts.
- Search-empty states for tables such as logs and tenants.
- Infinite-load props without performing network work.

## Filters Dropdown

`FiltersDropdown` provides checkbox, radio, and select-style filter sections with controlled application callbacks. It supports default selections, externally applied filters, reset behavior, active-filter state, custom triggers, responsive mobile behavior, and optional portal rendering.

### Selection Model

Each section is keyed by `id` and stores selected option identifiers as a string array. Radio sections replace the current selection with one option. Other sections toggle individual options. Checkbox sections may expose `Select All` and `Deselect All` actions.

`currentFilters` is synchronized by serialized content rather than object identity. This is important for parents that create a new equivalent object on every render: equivalent values do not overwrite local checkbox state unnecessarily.

### Placement and Collision Handling

Desktop non-floating panels are positioned absolutely relative to the trigger. The component can flip between start and end placement when the clipping room is insufficient. Mobile panels are fixed and constrained to the viewport.

With `floating` enabled, the panel is rendered through the portal container and positioned against the trigger while accounting for clipping ancestors, pinned grid insets, collision boundaries, scrolling, and resizing. A panel can open above the trigger when there is insufficient room below. If a floating filter header scrolls out of the visible table area, the panel closes so that a filter cannot remain detached from the column it controls.

The panel uses an open transition and remains mounted briefly during close so the exit animation can complete. Escape and outside clicks close it without applying pending selections. `Apply` invokes `onApply` and closes the panel; `Reset` restores section defaults, invokes `onReset` when supplied, and closes it.

`useFiltersDropdown` is the companion state hook. It stores applied filters, exposes apply and reset handlers, and calculates the active filter count for hosts that do not need the panel's internal selection state.

## Figma Prototype Viewer

`FigmaPrototypeViewer` embeds a Figma prototype in an iframe with section navigation, responsive view modes, loading state, and navigation synchronization.

### Configuration

`FigmaPrototypeViewerConfig` supports separate mobile and desktop file keys, a legacy shared file key, section metadata, starting points, content dimensions, CSS class overrides, an optional default section, callbacks, and hidden controls.

Environment variables override configured file keys, starting points, and dimensions. The default content dimensions are 343 by 600 for mobile and 944 by 600 for desktop. The desktop breakpoint is 768 pixels.

Each `FigmaPrototypeSection` supplies an identifier, display number, title, optional description, desktop starting node, and optional mobile starting node.

### Runtime State and Events

The viewer distinguishes desktop, non-touch mobile, and touch-mobile modes. It tracks iframe initialization, readiness, reload, sleep recovery, active section, current node, navigation state, screen width, touch capability, and scaling information.

Only messages from `https://www.figma.com` are accepted. Incoming data is narrowed before use, and only `INITIAL_LOAD`, `NEW_STATE`, and `PRESENTED_NODE_CHANGED` events are handled. A presented-node change can synchronize the active section when navigation is not already in progress.

Selecting a section posts a `NAVIGATE_TO_FRAME_AND_CLOSE_OVERLAYS` command to the Figma iframe. The viewer temporarily disables section controls while navigation settles. A view-mode change reloads the iframe, and returning to a visible tab after phone sleep triggers recovery reload behavior.

Touch devices receive a transparent interaction overlay. A touch temporarily disables the overlay so the iframe can receive interaction, then restores it after a short delay to preserve scrolling behavior. A touch badge explains the double-tap interaction model.

## Content Link Managers

`GitHubReleasesManager` and `KnowledgeBaseLinksManager` are thin adapters over `ArrayEntryManager`.

`GitHubReleaseLink` stores a full release URL and optional display order. The manager supplies release-specific labels, iconography, empty copy, and the add action.

`KBLink` stores a relative knowledge-base article path and optional display order. The manager supplies article-specific labels, examples, iconography, empty copy, and the add action.

Both managers are controlled: the host owns the array and receives changes through `onChange`. They do not validate remote content or fetch the linked resources.

## Integration Boundaries

The module's supplied components are presentation and interaction boundaries. They expect host applications to provide:

- Entity state and persistence callbacks.
- AI-generation orchestration and cancellation.
- Upload, deletion, progress, and preview behavior.
- Caption URL derivation or an entity identity for the caption runtime.
- Markdown rendering for video summaries.
- Data-table rows, filters, pagination, and navigation callbacks.
- Figma keys, starting nodes, and optional environment configuration.
- Link arrays and persistence for release and knowledge-base references.

The components do not establish a database connection, call a backend endpoint directly, or own domain persistence in the supplied code.

## State And Error Considerations

Hosts should treat the following states explicitly:

- A missing video URL is different from an empty summary or empty video-bite collection. `EntityVideoSection` renders only when at least one displayable content source exists.
- AI-generated badges describe provenance and do not imply that the content is immutable.
- A null confidence value suppresses the confidence badge; a numeric zero remains displayable.
- Upload callbacks are asynchronous and should surface failures through host-level error handling. The legacy all-in-one component displays upload failures locally.
- Highlight generation should be disabled until required fields are satisfied. The generation components present the requirement list but do not enforce domain prerequisites.
- Figma configuration errors are caught while constructing the embed URL and leave the iframe source empty while logging the failure.
- Filter selections are local until `Apply` is pressed. Closing the dropdown does not implicitly apply pending choices.

## Testing Guidance

The deterministic fixture catalog is the preferred starting point for feature-table tests. Tests should cover loaded, loading, empty, filtered-empty, grid, and card states using the same props that production tables receive.

For media components, test URL precedence, full-video and highlight-tab combinations, explicit versus derived captions, summary rendering only when a renderer is provided, and the no-content return path.

For highlight workflows, test duration changes, missing required fields, generation status transitions, cancellation, upload state, AI provenance, deletion, and subtitle editing independently from the actual media service.

For `FiltersDropdown`, test radio replacement, checkbox toggling, select-all behavior, reset and apply semantics, externally synchronized filters, Escape handling, outside clicks, mobile placement, and floating-panel collision behavior.

For `FigmaPrototypeViewer`, test message-origin filtering, malformed message rejection, section synchronization, navigation commands, responsive mode changes, and iframe recovery after visibility changes.

## Published Package Context

This module is part of the `@flamingo-stack/openframe-frontend-core` artifact published by OpenFrame OSS Library. The repository ecosystem records version `0.0.108` for the library's npm package. Consumers should treat exported prop interfaces and component behavior as public API: changes to URL precedence, controlled-state semantics, callback timing, or rendered loading states can affect downstream applications.
