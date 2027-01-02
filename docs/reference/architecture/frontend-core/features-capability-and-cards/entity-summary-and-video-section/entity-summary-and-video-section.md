# Entity Summary And Video Section

The Entity Summary And Video Section module provides reusable frontend building blocks for entity detail pages. It combines two related presentation concerns:

- `EntitySummaryEditor`, an editable Markdown-capable summary field with AI provenance and confidence indicators.
- `EntityVideoSection`, a media section that renders full videos, highlight reels, captions, Markdown summaries, and video-bite navigation.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented in the OpenFrame OSS Library repository. The package is published as version `0.0.108` in the repository ecosystem metadata.

## Module Scope

The module does not fetch entity records, persist edits, or implement a video player itself. Instead, it defines stable prop contracts and composes shared frontend primitives supplied by the host application and neighboring feature modules.

| Component | Source file | Primary responsibility |
| --- | --- | --- |
| `EntitySummaryEditor` | `openframe-frontend-core/src/components/features/entity-summary-editor.tsx` | Edit and label an entity summary, including AI metadata. |
| `EntityVideoSection` | `openframe-frontend-core/src/components/features/entity-video-section.tsx` | Select and display full video or highlights, captions, a Markdown summary, and video bites. |

## Architecture Overview

The module is a composition layer. Host applications provide entity data, change handlers, optional Markdown rendering, and caption identity. The module resolves display state and delegates specialized work to shared UI and media primitives.

```mermaid
flowchart LR
    Host["Host detail page"] --> Summary["EntitySummaryEditor"]
    Host --> VideoSection["EntityVideoSection"]
    Summary --> SummaryUI["Label, Textarea, AI badges"]
    Summary --> Confidence["ConfidenceBadge"]
    VideoSection --> CaptionHook["useCaptions"]
    VideoSection --> LoadingScope["useLoadingScope"]
    VideoSection --> Video["Video primitive"]
    VideoSection --> Tabs["Tabs primitives"]
    VideoSection --> Bites["VideoBitesStrip"]
    Host --> Markdown["Injected MarkdownRenderer"]
    VideoSection --> Markdown
```

## Component Responsibilities

### EntitySummaryEditor

`EntitySummaryEditor` is a controlled editor for a single entity summary. It normalizes an absent `summary` prop to an empty string and reports every edit through `onSummaryChange`.

Its default presentation includes:

- The label `Summary (Markdown supported)`.
- Helper text explaining that the summary appears on cards and the detail page.
- A `Brief summary...` placeholder.
- A 200-pixel minimum editor height.
- A disabled state for read-only or unavailable workflows.
- An AI-generated badge when `isAIGenerated` is true.
- A confidence badge when `summaryConfidence` is a non-null number.

The editor does not parse or render Markdown. The value is treated as text, leaving Markdown interpretation to the consuming detail page.

### EntityVideoSection

`EntityVideoSection` determines whether an entity has a full video, a highlight video, a textual video summary, or video bites. If none of those are available, it returns no content.

When media is available, it applies these rules:

1. A YouTube URL takes precedence over an uploaded `mainVideoUrl`.
2. A full video and a highlight video are displayed through `Full Video` and `Highlights` tabs.
3. A single available video is rendered directly without tabs.
4. Main-video and highlight-video captions are resolved independently.
5. A supplied caption URL takes precedence over a URL derived from `captionsEntity`.
6. The host-provided `MarkdownRenderer` is required before `videoSummary` can be displayed.
7. Video bites are rendered when the array is non-empty, with published-only filtering enabled by default.

## Data Flow

```mermaid
flowchart TD
    Input["Entity media and summary props"] --> Resolve["Resolve video and caption state"]
    Resolve --> Loading{"Loading scope active?"}
    Loading -->|"Yes"| Skeleton["Centered video skeleton"]
    Loading -->|"No"| HasContent{"Any video, summary, or bites?"}
    HasContent -->|"No"| Empty["Render nothing"]
    HasContent -->|"Yes"| VideoChoice{"Full video and highlight?"}
    VideoChoice -->|"Both"| Tabbed["Full Video and Highlights tabs"]
    VideoChoice -->|"Full only"| Full["Render full video"]
    VideoChoice -->|"Highlight only"| Highlight["Render highlight video"]
    Tabbed --> Summary["Optional Markdown summary"]
    Full --> Summary
    Highlight --> Summary
    Summary --> Bites["Optional video bites strip"]
```

## Summary Editing Contract

The `EntitySummaryEditorProps` interface defines the editor boundary:

| Prop | Type | Meaning |
| --- | --- | --- |
| `summary` | `string \| undefined` | Current summary value. Defaults to an empty string. |
| `onSummaryChange` | `(value: string) => void` | Required controlled-input change callback. |
| `isAIGenerated` | `boolean \| undefined` | Shows the AI-generated indicator when true. |
| `summaryConfidence` | `number \| null \| undefined` | Optional confidence score from 0 to 100. |
| `label` | `string \| undefined` | Custom field label. |
| `helperText` | `string \| undefined` | Custom guidance below the label. |
| `placeholder` | `string \| undefined` | Custom empty-state text. |
| `minHeight` | `number \| undefined` | Minimum editor height in pixels. |
| `disabled` | `boolean \| undefined` | Prevents editing when true. |
| `className` | `string \| undefined` | Additional container classes. |

The component uses a stable DOM id, `entity-summary`, for its label-to-textarea relationship. Consumers should avoid rendering multiple active instances in the same document without accounting for that shared id.

## Video Rendering Contract

The `EntityVideoSectionProps` interface supports several input combinations.

### Video Sources

- `mainVideoUrl` identifies an uploaded full video.
- `youtubeUrl` identifies a YouTube full video and wins over `mainVideoUrl`.
- `highlightVideoUrl` identifies an AI-generated highlight reel.
- `mainVideoPoster` and `highlightVideoThumbnail` provide visual posters for their respective players.
- `title` supplies the title for the full-video player and defaults to `Video`.
- `priority` passes an LCP loading hint to the full-video player.

The section delegates actual playback to the shared `Video` primitive. That primitive is responsible for the supported playback forms, such as YouTube, adaptive media, and file fallback behavior. The section only selects the source and layout.

### Captions

Caption resolution supports both detail-page and card-oriented hosts:

- `captionsUrl` explicitly supplies the full-video VTT URL.
- `highlightCaptionsUrl` explicitly supplies the highlight-video VTT URL.
- `captionsEntity` supplies an entity type and identifier from which `useCaptions` can derive both URLs.

Explicit URLs take precedence independently. This allows a host to provide one explicit track while deriving the other. Resolved URLs are passed to the relevant player as native caption tracks.

### Summaries and Bites

- `videoSummary` contains Markdown for the video summary.
- `MarkdownRenderer` is an injected renderer component, allowing the host to control sanitization, styling, and Markdown behavior.
- `videoBites` contains teaser records rendered by `VideoBitesStrip`.
- `bitesTitle` defaults to the shared `Key Moments` title.
- `filterPublishedBites` defaults to true.
- `bitesProfile`, `bitesHref`, `bitesHeaderSlot`, and `onBiteNavigate` customize profile presentation and navigation.
- `bitesAutoScroll` defaults to true.

The summary and bites are independent of player availability. An entity can render a textual summary or bites even when no playable video URL exists.

## Loading Behavior

`EntityVideoSection` reads `useLoadingScope` before evaluating its normal content props. While the loading scope is active, it renders a skeleton rather than an empty state. This is important because loading hosts commonly pass empty props while the record is being read.

The `skeletonTabs` prop controls the loading shape:

- `false` renders one centered loading player.
- `true` renders the real `Full Video` and `Highlights` tab row with a loading player beneath it.

The tabbed skeleton is marked as inert and hidden from accessibility interactions, preventing users from focusing or activating placeholder controls.

## Interaction Flow

```mermaid
sequenceDiagram
    participant Host as "Detail Page"
    participant Section as "EntityVideoSection"
    participant Captions as "useCaptions"
    participant Player as "Video"
    participant Bites as "VideoBitesStrip"

    Host->>Section: Provide entity props
    Section->>Captions: Resolve explicit or derived caption URLs
    Captions-->>Section: Return full and highlight tracks
    Section->>Section: Select YouTube, upload, or highlight source
    Section->>Player: Render selected source and captions
    Section->>Bites: Render bites when available
    Host->>Section: Change active video tab
    Section->>Player: Display selected player
```

## State and Precedence Rules

| Condition | Result |
| --- | --- |
| Loading scope is active | Render the video skeleton immediately. |
| No video, summary, or bites exist | Return `null`. |
| `youtubeUrl` and `mainVideoUrl` both exist | Use YouTube as the full-video source. |
| Full video and highlight exist | Render both in tabs. |
| Only full video exists | Render the full video directly. |
| Only highlight exists | Render the highlight video directly. |
| `videoSummary` exists without `MarkdownRenderer` | Do not render the summary block. |
| `videoBites` is non-empty | Render the bites strip using its filtering and navigation props. |
| Explicit caption URL exists | Use it instead of the derived URL for that track. |

## Host Integration Guidance

A typical detail page should treat both components as controlled or data-driven presentation components:

1. Load the entity record and determine whether the summary came from an AI workflow.
2. Pass the summary value and a persistence-aware `onSummaryChange` callback to `EntitySummaryEditor`.
3. Pass video URLs, poster images, captions, summary Markdown, and bites to `EntityVideoSection`.
4. Inject the host's Markdown renderer rather than assuming that the library owns Markdown policy.
5. Use `captionsEntity` for contexts such as chat cards where the host has an entity identity but does not carry stored caption columns.
6. Enable `priority` only for the full video that is likely to be the page's largest contentful media.
7. Set `skeletonTabs` when the host knows that both full and highlight records are expected during loading.

## Accessibility and Presentation Considerations

- The summary label is associated with the textarea through `htmlFor="entity-summary"` and `id="entity-summary"`.
- The editor exposes the native disabled behavior through the shared `Textarea` component.
- Video tabs use the shared tabs primitives, preserving the host design system's keyboard and selection behavior.
- Loading tabs are inert and marked `aria-hidden` so placeholder controls are not presented as interactive content.
- Captions use native video track handling through the shared player.
- Summary content is rendered only through the host-injected Markdown renderer, keeping rendering policy outside this module.

## Extension Boundaries

The module is intentionally narrow. Changes should generally remain within these boundaries:

- Add summary metadata by extending `EntitySummaryEditorProps` and its header presentation.
- Add media source precedence only in `EntityVideoSection`; keep playback behavior in `Video`.
- Add caption derivation through `useCaptions` rather than reconstructing URL logic in the section.
- Add bite presentation behavior through `VideoBitesStrip` and its profile or navigation contracts.
- Keep persistence, API calls, entity-specific authorization, and Markdown sanitization in the host application.

## Source Components

- [`entity-summary-editor.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/entity-summary-editor.tsx) defines `EntitySummaryEditorProps` and `EntitySummaryEditor`.
- [`entity-video-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/entity-video-section.tsx) defines `EntityVideoSectionProps`, `EntityVideoSection`, and its loading skeleton.

## Related Package Context

Entity Summary And Video Section is distributed as part of the `@flamingo-stack/openframe-frontend-core` package. It consumes shared frontend primitives within that package, including the video player, caption hook, tabs, loading scope, AI badges, confidence badge, and video-bites strip. The module does not publish a separate artifact.
