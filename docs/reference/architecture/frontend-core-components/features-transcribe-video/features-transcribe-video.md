# Features Transcribe Video

## Overview

The Features Transcribe Video module is the frontend video-processing and playback surface exported by `openframe-frontend-core`. It combines two related responsibilities:

- **Transcription workflow UI:** select or upload a video, request transcription and summarization, edit the generated transcript, summary, and SRT subtitles, and extract short video clips.
- **Reusable video delivery UI:** display uploaded files, YouTube videos, walkthrough videos, video bites, captions, hover previews, responsive playback controls, and recovery states.

The module is presentation-focused. Hosts provide entity data, upload functions, processing handlers, endpoint configuration, and persistence callbacks. The module owns consistent interaction behavior, accessibility affordances, playback policy handling, loading states, and visual composition.

## Scope and Component Families

| Family | Primary responsibility | Representative components |
| --- | --- | --- |
| Transcription and enrichment | Start and monitor AI processing | `TranscribeSummarizeSection`, `TranscribeAndSummarizeCombinedSection`, `VideoClipsSection` |
| Transcript editing | Edit generated content and subtitle text | `TranscriptSummaryEditor`, shared `SubtitlesEditor` |
| Source selection | Switch between YouTube and uploaded media | `VideoSourceSelector` |
| Video playback | Render file and YouTube sources through one public API | `Video`, `FilePlayer`, `video-shared` contracts |
| Preview surfaces | Poster, first-frame, hover playback, and card navigation | `VideoHoverPreviewSurface`, `VideoBiteCard`, `VideoPlayBadge` |
| Playback infrastructure | Autoplay policy, mute fallback, retries, captions, and iOS fullscreen | `use-file-playback`, `use-captions`, `use-ios-native-video-fullscreen` |
| Video collections | Render bites, ratios, cards, and navigation | `VideoBitesStrip`, `VideoBitesDisplay`, `video-bites-shared`, `video-ratio-tabs` |
| Walkthrough delivery | Floating or inline platform walkthrough videos | `FloatingWalkthroughVideo`, `InlineWalkthroughVideo`, `useWalkthroughVideo` |
| Network optimization | Preconnect and near-viewport preload | `useVideoWarmup` |

## Architecture Overview

The module is organized around a single public video abstraction and several specialized surfaces. Processing components do not perform transcription themselves; they expose callbacks and state to the host. Playback components similarly receive a URL and configuration, while the module selects the appropriate file or YouTube implementation.

```mermaid
flowchart TD
    Host["Entity or Page Host"] --> Source["Video Source Selector"]
    Source --> FileSource["Uploaded File URL"]
    Source --> YouTubeSource["YouTube URL"]
    FileSource --> Video["Video Dispatcher"]
    YouTubeSource --> Video
    Video --> FilePlayer["File Player"]
    Video --> YouTubeFacade["YouTube Facade"]
    FilePlayer --> Playback["Playback Hooks"]
    Playback --> Captions["Caption Track"]
    Playback --> Recovery["Health and Retry"]
    Host --> Enrichment["Transcription and Clip Actions"]
    Enrichment --> Editor["Transcript Summary Editor"]
    Editor --> Subtitles["SRT Subtitles Editor"]
    Video --> Preview["Hover Preview Surface"]
    Preview --> Bites["Video Bites and Walkthrough Surfaces"]
```

## Transcription Workflow

### Source Selection

`VideoSourceSelector` provides a controlled toggle between a YouTube URL and an uploaded video. Switching source types does not clear either value, allowing a host to preserve unfinished input while the user changes modes.

For uploaded media, the host supplies `onUploadVideo`. The callback receives the selected `File` and an optional progress callback and returns the resulting URL. After upload completes, the selector awaits `onMainVideoUrlChange`, which lets the host persist the URL and complete dependent work such as poster capture before the upload state is cleared.

The component reports upload failures and detach failures in the same error region. Its default preview renders the shared file `Video` component inside an aspect-ratio box, so Mux HLS manifests and ordinary MP4 URLs use the same player contract.

YouTube input is intentionally informational for AI processing: the default helper text communicates that YouTube embeds are supported but AI processing is not available for YouTube links. Hosts can replace the labels, helper text, preview, progress component, and empty state.

### Transcribe and Summarize Action

`TranscribeSummarizeSection` is a focused wrapper around `AIEnrichSection`. It standardizes the action used by Customer Interview and Product Release flows:

- `onTranscribe` starts processing.
- `isProcessing` controls the loading state.
- `canEnrich` controls whether generation is available.
- `requiredFields` explains missing prerequisites.
- `status` and `statusMessage` communicate loading, success, and error outcomes.
- `showCancel`, `onCancel`, and `isCancelling` provide cancellation.
- `hasResult` changes the default action from `Generate` to `Regenerate`.

The defaults describe speaker diarization and AI summarization, but the title, description, button label, disabled message, and loading label are all configurable.

### Combined Action and Editor

`TranscribeAndSummarizeCombinedSection` composes the action section with `TranscriptSummaryEditor`. It is the complete editing surface for a host that wants processing controls and generated content in one section.

Its controlled values are:

- `videoSummary` and `onVideoSummaryChange`
- `transcript` and `onTranscriptChange`
- `subtitles` and `onSubtitlesChange`
- `isAIGenerated`
- `videoSummaryConfidence` and `transcriptConfidence`
- `disabled`

The component passes processing state to `AIEnrichSection`, then renders the summary, transcript, and subtitle editors below it. `hasSubtitles` is part of the public prop contract for callers that need to describe subtitle availability, while subtitle rendering remains delegated to the shared editor.

### Transcript, Summary, and Subtitle Editing

`TranscriptSummaryEditor` renders three independently editable fields:

1. **Video summary:** Markdown-friendly text with an AI-generated badge and optional confidence score.
2. **Transcript:** Full transcript text, conventionally containing timestamps and speaker names.
3. **Subtitles:** SRT content rendered through the shared `SubtitlesEditor`.

Undefined values are normalized to empty strings for controlled textareas. All labels, helper text, placeholders, minimum heights, and disabled state are configurable. Confidence badges are shown only when a confidence value is present, and AI badges are shown only when `isAIGenerated` is true.

A typical transcript value uses a format such as:

```text
**[00:00] Speaker Name:** Text here...
```

A typical subtitle value uses SRT numbering and timestamp ranges:

```text
1
00:00:00,000 --> 00:00:02,500
Hello, welcome to...
```

### Video Clip Extraction

`VideoClipsSection` is the parallel enrichment wrapper for extracting marketing-ready clips. It uses the same processing and cancellation model as transcription, but exposes `onExtractClips` and defaults to `Generate Clips`, `Regenerate Clips`, and `Extracting clips...` labels. The resulting clip records are consumed by the video-bites surfaces.

## Public Video Dispatcher

The `video-shared` contracts define the common public API. `VideoProps` is a discriminated union with three modes:

- `kind: 'file'`: an uploaded MP4 or Mux HLS source.
- `kind: 'youtube'`: a YouTube URL or video ID.
- `kind?: 'auto'`: a source whose host can be dispatched by the implementation.

Common options include layout, poster, lazy mounting, loading state, priority, accessibility title, and minimal YouTube controls. File-specific options include captions, autoplay, looping, hover playback, preload, object fit, start time, imperative playback handles, mute intent, and end callbacks.

The shared contract also defines:

- `VideoPlayerHandle` for time snapshots, pause, play, mute, and duration queries.
- `VideoMutedFallbackState` for distinguishing policy-forced mute from user mute intent.
- `VideoPlaybackFailureDetail` and the `flamingo:video-playback-failed` browser event.
- `VIDEO_STALL_TIMEOUT_MS`, which treats a 15-second expected-playback stall as a recoverable failure.

The dispatcher keeps the YouTube facade and file player in separate module paths. This permits file-player and HLS-related code to load only for file-backed surfaces.

## File Playback Behavior

### Autoplay and Sound Policy

`usePlaybackSound` centralizes browser autoplay behavior:

1. A requested soundful play is attempted when appropriate.
2. A `NotAllowedError` falls back to muted playback.
3. The hook reports a muted fallback so the host can show an unmute control.
4. A user gesture can end the fallback and enable sound.
5. A blocked muted play is represented as a play state rather than incorrectly as an unmute state.

The hook exposes an imperative handle for current time, duration, paused state, mute state, play, pause, and mute changes. This is used by walkthrough handoff and other host-controlled surfaces.

The module tracks two different interaction thresholds. A click or key press establishes user activation for sound, while pointer movement, touch, wheel input, or keyboard input establishes that the visitor has interacted enough to justify mounting a preview player.

### Hover Playback

`useHoverPlayback` supports both:

- self-managed `playOnHover`, where the hook returns pointer handlers; and
- controlled `playWhenHovered`, where the host owns the hover state.

A hover is treated as one cancellable playback attempt. Pointer leave pauses the player, invalidates late promises, removes activation waiters, and clears the muted fallback. Interrupted initial plays can be retried while the hover remains active, which is important when a player is mounted while its media source is still attaching.

### Playback Health and Recovery

`usePlaybackHealth` monitors only user-facing players. Decorative first-frame and hover-preview players do not report failures. A monitored player reports an error or a prolonged stall, shows `VideoErrorOverlay`, and dispatches a browser custom event with the source and failure reason.

Retry reloads the media element and restores the previous position after metadata becomes available. This makes recovery useful for both initial errors and mid-playback stalls.

### Captions

`useCaptions` is the single runtime-aware caption URL adapter. Consumers do not read caption endpoint configuration directly. It provides:

- `forEntity`, which derives caption URLs from entity SRT fields and presence gates them;
- `forEntityId`, which derives URLs from an entity type and ID; and
- `rebase`, which moves a relative `/api/captions/...` path onto the configured runtime host.

`FilePlayer` then passes the resulting URL through `useAuthedAssetSrc` before rendering a native English caption track. This supports hosts that authenticate asset requests with headers as well as same-origin cookie-authenticated hosts.

### iOS Native Fullscreen

`useIosNativeVideoFullscreen` is enabled only inside a Capacitor iOS shell. It captures the media-chrome fullscreen request on the Mux player and calls WebKit's native video fullscreen API when the native video supports it. Safari and non-iOS shells are left untouched, so their normal media-chrome behavior remains available.

## Video Preview and Collection Surfaces

### Shared Hover Preview Surface

`VideoHoverPreviewSurface` is the shared media zone used by video-bite cards and walkthrough cards. It owns:

- poster fallback handling;
- optional first-frame facade rendering;
- a centered play glyph;
- controlled hover playback through the shared `Video` component;
- two-way near-viewport player mounting;
- continuation mode for resuming a player at a saved timestamp; and
- clone inertness for marquee copies.

The host owns the sized wrapper, hover state, card navigation, and overlay content. The surface owns only absolute media content, which prevents playback behavior from changing card geometry.

Before the visitor interacts, a preview can remain a poster without mounting the largest player dependency. Once the visitor has interacted, the player mounts near the viewport. Players can later unmount when they move away, bounding live Mux player instances in long collections.

### Video Bites

`VideoBitesStrip` is the unified public video-bites surface. It uses `CardsStrip` for marquee behavior, chevrons, overflow measurement, and two-way player mounting. Its responsibilities are:

- filter unpublished bites by default;
- sort newest-first by `created_at` by default;
- accept a featured-recency comparator when the server aggregation is ranked by `featured_at`;
- provide profile and navigation data to each card;
- pause auto-scroll while a card is hovered when configured;
- render responsive card heights; and
- provide a full-line loading skeleton inside a loading scope.

`VideoBiteCard` uses the shared hover surface and a full-card navigation hit layer. On touch devices, the first tap activates preview and the next intentional interaction can navigate. On pointer devices, hover and focus expose the bottom detail overlay.

`VideoBitesDisplay` is a deprecated compatibility shim over `VideoBitesStrip`. New callers should use the strip directly and should not add behavior to the shim.

`video-bites-shared` is server-safe and contains the single sources of truth for the `Key Moments` title, author-to-profile adapters, and created/featured date comparators. It deliberately avoids React imports so server-side aggregation can reuse these utilities without importing the client player graph.

### Aspect Ratios

`video-ratio-tabs` models Vizard clip ratios as `9:16`, `1:1`, and `16:9`, maps them to portrait, square, and landscape categories, and provides CSS aspect values. `detectAspectRatio` uses the explicit ratio first and infers from width and height when metadata is missing. Unknown values default to portrait.

`RatioTabs` renders only non-empty groups and removes the tab bar when one category is populated. The ratio grid classes are primarily for administrative editors; the public bites surface uses the strip layout.

### Video Affordances

`VideoPlayBadge` and `VideoUnmuteGlyph` provide the shared visual identity for play and mute controls. They use bare filled glyphs with a legibility shadow rather than a background disc. `CardHoverPlay` adds the common hover/focus reveal behavior for entity cards.

## Walkthrough Video Delivery

### Client Data Hook

`useWalkthroughVideo` fetches the raw `{ walkthroughVideo }` response through React Query. It supports:

- an endpoint-specific cache key;
- optional initial data for SSR hydration;
- loading-scope suppression;
- 404-as-no-video behavior;
- retries for other HTTP failures;
- five-minute stale time; and
- observer-local caption URL transformation.

A supplied `transformCaptionsUrl` is applied without mutating cached data. Otherwise the hook uses `useCaptions().rebase`, allowing runtime providers to configure a caption host without requiring every embedder to repeat that logic.

### Floating and Inline Placements

`FloatingWalkthroughVideo` pins a compact card to a bottom corner and supports delayed appearance, first-interaction gating, dismissal, footer fade, and route-aware footer observation. `InlineWalkthroughVideo` uses the same engine in normal document flow, keeps a 16:9 box, disables dismissal, and does not delay appearance.

Both placements open a Radix dialog theater. The theater contains only the video stage, player controls, captions, and a close control. It supports file or YouTube data, deep-link opening, paused deep-link sessions, autoplay-card mode, and handoff between the collapsed player and the theater.

The handoff model preserves:

- current time, except a completed video restarts at zero;
- user mute intent, without promoting policy-forced mute to user intent; and
- whether playback was active when the theater closed.

The model keeps preview and continuation players mutually exclusive, preventing overlapping audio. Pointer-down pauses the card before the theater opens, and close snapshots and pauses the theater before its dialog presence is removed.

## Network Warmup and Loading Strategy

`useVideoOriginPreconnect` preconnects Mux stream, Mux image, and optional Supabase Storage origins. `useVideoWarmup` additionally uses a near-viewport observer and inserts a low-priority video preload link only when:

- the container is near the viewport;
- Save-Data is disabled;
- a video URL exists; and
- the URL origin exactly matches the configured Supabase Storage origin.

Mux HLS is warmed by its manifest behavior, and YouTube is excluded because a local preload does not provide the same benefit. The hook returns a ref callback and `isNear` state so a host can attach the warmup boundary to its own layout.

`FilePlayer` defaults to `metadata` preload unless Save-Data is enabled, in which case it uses `none`. This balances hover and click latency against data usage and first-contentful rendering.

## State and Data Flow

```mermaid
sequenceDiagram
    participant User
    participant Host
    participant Action as "Enrichment Action"
    participant Editor as "Transcript Editor"
    participant Player as "Video Player"
    participant Runtime as "Chat Runtime"

    User->>Host: Select or upload video
    Host->>Action: Provide canEnrich and required fields
    User->>Action: Start transcription
    Action-->>Host: Loading, success, or error state
    Host->>Editor: Pass transcript, summary, and subtitles
    User->>Editor: Edit controlled fields
    Editor-->>Host: Change callbacks
    Host->>Player: Render file or YouTube source
    Player->>Runtime: Resolve caption and asset endpoints
    User->>Player: Hover, play, mute, or open theater
    Player-->>Host: Playback state and failure events
```

## Integration Guidance

### Host Responsibilities

Hosts should:

- persist source URLs and edited transcript, summary, and subtitle values;
- supply stable controlled callbacks;
- prevent transcription actions until required fields are present;
- pass processing and cancellation state from the actual job runner;
- configure runtime caption and Supabase origins through the chat runtime when available;
- reserve a stable aspect-ratio box around players; and
- listen for `flamingo:video-playback-failed` if product-level telemetry is required.

### Choosing a Surface

- Use `VideoSourceSelector` when a form supports both YouTube and uploads.
- Use `TranscribeSummarizeSection` when processing controls are needed without an editor.
- Use `TranscribeAndSummarizeCombinedSection` for the complete transcription form.
- Use `VideoClipsSection` for clip extraction controls.
- Use `Video` for a single file or YouTube player.
- Use `VideoBitesStrip` for a collection of short clips.
- Use `FloatingWalkthroughVideo` for a non-blocking app-shell overlay.
- Use `InlineWalkthroughVideo` when the host owns an in-flow content slot.

### Controlled Editing Example

```tsx
<TranscribeAndSummarizeCombinedSection
  onTranscribe={startTranscription}
  isProcessing={transcription.isLoading}
  canEnrich={Boolean(videoUrl) && !transcription.isLoading}
  requiredFields={requiredFields}
  status={transcription.status}
  statusMessage={transcription.message}
  videoSummary={summary}
  onVideoSummaryChange={setSummary}
  transcript={transcript}
  onTranscriptChange={setTranscript}
  subtitles={subtitles}
  onSubtitlesChange={setSubtitles}
  isAIGenerated={transcription.source === 'ai'}
  videoSummaryConfidence={summaryConfidence}
  transcriptConfidence={transcriptConfidence}
/>
```

## Operational Invariants

- Do not create a second file-player implementation; use `Video` and `VideoHoverPreviewSurface`.
- Do not read caption runtime endpoints directly in consumers; use `useCaptions`.
- Do not treat browser-forced mute as user mute intent.
- Do not mount every player in a long strip at once; preserve near-viewport gates.
- Do not preload Supabase video on Save-Data connections.
- Do not clear a walkthrough handoff merely to represent paused state; doing so unmounts the continuation player.
- Keep `VideoBitesDisplay` as a compatibility shim only; new behavior belongs in `VideoBitesStrip`.
- Keep all transcript, summary, and subtitle fields controlled by the host so persistence and validation remain outside the presentation layer.

## Published API Surface

The module is part of the frontend core artifact published as `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in this repository's ecosystem metadata. The public surface includes the component props and hook result types listed throughout this document. Consumers should prefer the stable high-level components and hooks rather than importing implementation-only player modules directly.
