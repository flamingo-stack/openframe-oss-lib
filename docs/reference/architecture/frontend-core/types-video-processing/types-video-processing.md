# Types Video Processing

The Types Video Processing module defines the shared TypeScript contracts used by OpenFrame's video-enabled frontend features. It provides persistence shapes for teasers, AI-extracted clip metadata, transcript detail, speaker attribution, excluded time ranges, and the common fields attached to entities that support video processing.

The module is deliberately type-only in its responsibilities. It does not upload media, call transcription or video-analysis providers, render a player, or persist records itself. Instead, it gives editors, AI workflows, media viewers, and entity-specific features a consistent vocabulary for exchanging video-processing data.

Source: [video-processing.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/video-processing.ts)

## Module Scope

Types Video Processing belongs to the `frontend-core` package and is located under the shared `types` area. Its contracts are intended for multiple entity workflows rather than one page or feature:

- Customer interview processing, including transcripts, quotes, highlight videos, and teaser clips.
- Product release processing, including generated highlight material and preview bites.
- Marketing campaign content generation.
- Case study generation from customer interviews.
- Onboarding guide walkthrough videos.
- Employee video workflows such as `what_i_shipped` and `how_i_work`.
- Future recorded calls, webinars, podcast episodes, and investor updates.

The module tree also places related video consumers near this module, including caption and media features, highlight-video sections, transcript and summary editors, video players, video-bite components, and video-sharing utilities. Those features consume these contracts; the contracts themselves do not prescribe a particular UI implementation.

## Architecture Overview

Types Video Processing sits between entity data models, AI and media-processing workflows, and frontend presentation. `VideoProcessingFields` supplies the shared entity-level state, while the remaining interfaces describe the structured artifacts produced from that state.

```mermaid
flowchart LR
    Entity["Video-enabled entity"] --> Fields["VideoProcessingFields"]
    Fields --> Transcript["TranscriptWord and SpeakerMapping"]
    Fields --> Highlight["Highlight video metadata"]
    Fields --> Teasers["VideoTeaser collection"]
    MediaPipeline["Media and AI pipelines"] --> Fields
    MediaPipeline --> Clips["VideoClip results"]
    Clips --> Editor["Clip and transcript editors"]
    Teasers --> Preview["Preview and featured surfaces"]
    Transcript --> Viewer["Transcript and caption viewers"]
```

## Core Type Families

### `VideoTeaser`

`VideoTeaser` is the canonical persistence shape for a short clip extracted from a longer video. It is used for preview-page teasers and video bites. The interface is designed as a superset of fields persisted in teaser JSON data.

Important identity and lifecycle rules are encoded in its field comments:

- `id` is a stable eight-character lowercase hexadecimal identity. It is assigned when the teaser is created and can be backfilled by reconciliation. It is the identity used by the Mux transcode pipeline and must not be derived from `url`.
- `source_url` preserves the original storage URL when the media pipeline replaces `url` with an HLS playback URL. Editors do not set this field.
- `published` controls visibility on public preview pages and defaults to an unpublished state when omitted.
- `featured` is independent of `published`. A teaser can be selected for featured surfaces separately from its public visibility state.
- `featured_at` records when featuring occurred and supports ranking featured content by the time it was featured rather than by creation time.
- `source` distinguishes manually created teasers from AI-generated teasers.
- `start_time_ms` and `end_time_ms` describe offsets in the source video for Vizard extraction.
- `confidence` and `viral_reason` describe AI or Vizard selection metadata.

`VideoTeaserWithRatio`, referenced by the source comments but defined outside this module, may extend this base shape with `aspect_ratio`. The separate `VideoClip` shape should not be conflated with `VideoTeaser`: a clip is an AI analysis result, while a teaser is the persistence and display-oriented bite shape.

### `EntityQuote`

`EntityQuote` represents a short quote selected from an entity's video. It is intended for case studies and customer interviews and contains:

- `key`, a stable row identity used by editors to reconcile entries across edits.
- `text`, the quote displayed or stored.
- `speaker`, an optional attribution for recordings with multiple voices. Case studies may derive attribution from the entity's customer instead.
- `source`, which is `ai` while the text exactly matches transcription and summarization output, and `manual` after an editor changes it.

The module also exports `ENTITY_QUOTES_TITLE`, whose value is `Key Quotes`. This is the shared caption used by quote editors and the `EntityQuotesPanel` display.

### `Speaker`

`Speaker` describes a transcription speaker identity before or without mapping that identity to a real person. `label` is the provider-style identifier, such as `A` or `B`; `name` and `confidence` are optional enrichment fields.

### `SpeakerMapping`

`SpeakerMapping` maps provider labels to application-level speaker information. It is an index signature keyed by a label and stores:

- `name`, the person's display name.
- `role`, restricted to `interviewer`, `interviewee`, `presenter`, `host`, or `guest`.
- `userId`, an optional application user identifier.

This mapping allows word-level transcript data to remain compact while presentation layers resolve labels to names and roles.

### `TranscriptWord`

`TranscriptWord` is the word-level transcript unit used for precise playback and transcript operations. `start` and `end` are millisecond offsets, while `confidence` represents transcription confidence. The optional `speaker` field retains the provider label that can be resolved through `SpeakerMapping`.

Word-level data supports synchronized captions, seeking to a word, selecting transcript ranges, and extracting precise video segments without requiring the UI to re-parse the full transcript.

### `VideoClip`

`VideoClip` represents a segment identified by AI analysis. Unlike `VideoTeaser`, it is analysis output and uses numeric `start_time` and `end_time` values without the millisecond suffix used by `VideoTeaser` offsets. It includes:

- A required `description` of the segment.
- The `query_used` to explain the analysis request.
- A required `confidence` score.
- An optional `twelve_labs_id` for provider-side identity.
- An optional `thumbnail_url` for previewing the segment.

Consumers should preserve the distinction between analysis results and persisted teasers when converting a `VideoClip` into a publishable or featured bite.

### `ExcludedRange`

`ExcludedRange` identifies a portion of a video that should not be considered by a processing workflow. Its `start` and `end` values are measured in seconds. The type is suitable for exclusions such as incentive mentions or other content that should be omitted from AI selection or downstream presentation.

The unit differs intentionally from `TranscriptWord` and teaser extraction offsets. Callers should normalize units explicitly at integration boundaries rather than assuming all video time values use milliseconds.

### `VideoProcessingFields`

`VideoProcessingFields` is the shared entity-level contract. It groups source media, transcript products, highlight media, speaker metadata, and AI confidence values in one shape.

Required shared fields:

- `main_video_url`: the main source video URL, or `null` when no source video exists.
- `transcript`: the primary transcript text, or `null` when it is unavailable.

Optional processing fields:

- `transcript_words_data`: word-level transcript entries.
- `srt_content`: subtitle content, or `null` when unavailable.
- `highlight_video_url`: generated or manually supplied highlight media.
- `highlight_video_thumbnail`: thumbnail for the highlight video.
- `highlight_video_duration_ms`: highlight duration in milliseconds.
- `highlight_video_source`: whether the highlight was `manual` or `ai_generated`, or `null`.
- `main_video_thumbnail`: a persisted first-frame thumbnail captured from the uploaded main video.
- `ai_transcript_formatted`: an AI-formatted transcript representation.
- `speaker_mapping`: provider-label to person mapping.
- `ai_confidence_transcript` and `ai_confidence_summary`: optional confidence values for transcript and summary results.

The interface does not include teaser arrays, quote arrays, or a processing status field. Those concerns remain entity- or workflow-specific and can be composed with this base contract.

## Entity Type Coverage

The source file defines `VideoProcessingEntityType`, a string union that identifies workflows eligible for agent processing:

- `customer_interview`
- `product_release`
- `marketing_campaign`
- `case_study`
- `webinar`
- `podcast_episode`
- `investor_update`
- `onboarding_guide`
- `what_i_shipped`
- `how_i_work`
- `walkthrough_video`
- `recorded_call`

This union is the routing vocabulary for processing workflows. It does not change the shape of `VideoProcessingFields`; instead, it lets an orchestrator select entity-specific behavior while reusing shared video data contracts.

## Data Flow

A typical processing flow begins with an uploaded main video, produces transcript and analysis artifacts, and then exposes selected output through editors and public-facing surfaces.

```mermaid
flowchart TD
    Upload["Main video upload"] --> MainFields["main_video_url and main_video_thumbnail"]
    MainFields --> Transcription["Transcription provider"]
    Transcription --> Text["transcript and srt_content"]
    Transcription --> Words["transcript_words_data"]
    Transcription --> Speakers["Speaker labels"]
    Speakers --> Mapping["speaker_mapping"]
    MainFields --> Analysis["AI video analysis"]
    Analysis --> Clip["VideoClip analysis results"]
    Clip --> Teaser["VideoTeaser persistence"]
    Text --> Summary["Summary and quote workflow"]
    Summary --> Quote["EntityQuote"]
    Teaser --> Highlight["Highlight and preview surfaces"]
    Words --> Captions["Caption and synchronized playback"]
```

## Component Interaction

The types support several cooperating frontend responsibilities without coupling them to one another:

```mermaid
sequenceDiagram
    participant Entity as Entity editor
    participant Processor as Processing workflow
    participant Types as Shared type contracts
    participant Viewer as Media and transcript UI
    Entity->>Processor: Submit video and processing options
    Processor->>Types: Produce transcript, words, speakers, clips, and confidence
    Types-->>Entity: Return VideoProcessingFields-compatible data
    Entity->>Types: Save teasers and quotes
    Types-->>Viewer: Provide playback, caption, and preview data
    Viewer->>Types: Resolve speaker labels and clip timing
```

The module is therefore a contract boundary:

1. Entity editors provide source media and optional processing controls.
2. Processing workflows produce artifacts using the shared field and artifact shapes.
3. Persistence or API layers store the appropriate subset for the entity.
4. Viewer and preview components consume normalized timing, identity, attribution, and media fields.

## Timing and Identity Conventions

Video integrations must preserve the conventions expressed by the interfaces:

| Data | Field | Unit or identity rule |
| --- | --- | --- |
| Teaser extraction | `VideoTeaser.start_time_ms`, `end_time_ms` | Milliseconds; source-video offsets |
| Transcript word | `TranscriptWord.start`, `end` | Milliseconds |
| Excluded range | `ExcludedRange.start`, `end` | Seconds |
| Highlight duration | `highlight_video_duration_ms` | Milliseconds |
| Teaser identity | `VideoTeaser.id` | Stable eight-character lowercase hexadecimal ID |
| Provider identity | `VideoClip.twelve_labs_id` | Optional Twelve Labs identifier |
| Speaker identity | `TranscriptWord.speaker`, `SpeakerMapping` key | Provider label resolved to application metadata |

When converting between these structures, callers should document and test the unit conversion. In particular, an excluded range cannot be passed directly to a word- or teaser-timing API without converting seconds to milliseconds.

## Lifecycle and State Semantics

The interfaces do not define a state machine, but their optional and nullable fields imply several lifecycle states:

- A new entity may have `main_video_url` and `transcript` set to `null`.
- An uploaded entity may have a main video and thumbnail before transcription completes.
- A partially processed entity may have transcript text but no word-level data, subtitles, speaker mapping, or highlights.
- A fully enriched entity may have word-level data, formatted transcript, speaker mapping, confidence scores, quotes, clips, and highlight media.
- A teaser may exist as a draft when `published` is absent or false, then become public when `published` is true.
- A teaser can be featured independently of publication through `featured` and `featured_at`.
- A teaser URL can change during media transcoding while its `id` remains stable and its prior storage URL is retained in `source_url`.

Consumers should treat optional fields as absent-capable and nullable fields as explicit no-value states. They should not infer processing completion solely from the presence of `main_video_url` or `transcript`.

## Integration Guidance

### Creating A Teaser From An AI Clip

When an AI workflow promotes a `VideoClip` into a persisted teaser, it should explicitly map timing units and preserve the distinction between analysis metadata and persistence metadata.

```typescript
const teaser: VideoTeaser = {
  id: stableElementId,
  url: playbackUrl,
  title: clip.description,
  thumbnail_url: clip.thumbnail_url,
  source: 'ai_generated',
  start_time_ms: Math.round(clip.start_time * 1000),
  end_time_ms: Math.round(clip.end_time * 1000),
  confidence: clip.confidence,
  viral_reason: clip.query_used,
  published: false,
  featured: false,
};
```

The conversion above assumes that `VideoClip.start_time` and `end_time` are expressed in seconds, as indicated by their names and the surrounding processing contract. If a provider integration uses another unit, normalize it before constructing `VideoTeaser`.

### Resolving Transcript Speakers

A transcript viewer can use the optional `speaker` label on each `TranscriptWord` as a key into `speaker_mapping`. If no mapping exists, the viewer should retain the provider label rather than inventing a person's name.

```typescript
const mapping = fields.speaker_mapping?.[word.speaker ?? ''];
const displayName = mapping?.name ?? word.speaker ?? 'Unknown speaker';
```

### Handling Missing Processing Data

Because the shared fields intentionally support partial processing, consumers should:

- Render an upload or empty state when `main_video_url` is `null`.
- Render transcript text when available, even if `transcript_words_data` is absent.
- Fall back from word-level captions to `srt_content` or plain transcript text when appropriate.
- Treat `highlight_video_source: null` as an unknown or unavailable origin, not as evidence that a highlight does not exist.
- Avoid displaying confidence values as percentages unless the consuming workflow defines the score range.

## Design Boundaries

Types Video Processing intentionally leaves several concerns to adjacent modules and services:

- Media upload, storage, transcoding, and HLS delivery.
- Transcription, summarization, and AI clip extraction.
- Validation of URLs, timestamps, confidence ranges, and subtitle syntax.
- Database schemas and migrations for entity-specific persistence.
- Authentication and authorization for private media.
- Rendering and interaction behavior for players, editors, captions, and previews.

This separation keeps the shared contracts reusable across customer interviews, product releases, marketing workflows, and future video-enabled entities while allowing each feature to choose its own persistence and presentation behavior.

## Maintenance Considerations

When changing a public type in this module, consider all consumers in the `frontend-core` package, especially video-bite persistence, caption and media features, transcript editors, highlight-video sections, and entity forms. Also consider downstream packages that consume the published `@flamingo-stack/openframe-frontend-core` artifact.

Changes that deserve particular care include:

- Renaming `VideoTeaser.id` or changing its identity semantics, because it participates in transcode deduplication and reconciliation.
- Changing timing units or field names, because different artifacts currently use seconds and milliseconds intentionally.
- Narrowing speaker roles, because multiple entity types use the same mapping contract.
- Changing nullable fields in `VideoProcessingFields`, because partial processing is a supported lifecycle state.
- Altering `ENTITY_QUOTES_TITLE`, because it is shared by editors and display components.
- Expanding `VideoProcessingEntityType`, because processing routers may need matching workflow support.
