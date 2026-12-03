# Types Video Processing

Types Video Processing is the shared TypeScript contract for video ingestion, transcription, speaker attribution, AI-identified clips, highlights, and public-facing video teasers. It is defined in `openframe-frontend-core/src/types/video-processing.ts` and is intended to be reused by video-enabled entities such as customer interviews and product releases.

The module contains data-only interfaces, a quote-list title constant, and a union of supported processing entity types. It does not implement media storage, transcription, clip extraction, persistence, or playback.

Source: [Video Processing Types](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/video-processing.ts)

## Purpose And Scope

The module standardizes the shapes exchanged between editors, AI-processing workflows, persistence layers, and presentation components:

- `VideoProcessingFields` holds the common video and transcription state attached to an entity.
- `VideoTeaser` represents a persisted short clip or bite that can appear on preview and featured surfaces.
- `VideoClip` represents an AI-analysis result with a time interval and discovery metadata.
- `TranscriptWord` provides word-level timing and confidence data.
- `Speaker`, `SpeakerMapping`, and `EntityQuote` support attribution and extracted quotes.
- `ExcludedRange` identifies portions of a recording that should be omitted from a processing operation.
- `VideoProcessingEntityType` enumerates the entity categories that can participate in agent processing.

## Architecture Overview

Types Video Processing is a boundary contract rather than a processing engine. Entity-specific records can compose the shared fields, while processing and UI layers consume the more focused clip, transcript, speaker, and teaser shapes.

```mermaid
flowchart LR
    Entity["Video-enabled entity"] --> Fields["VideoProcessingFields"]
    Fields --> Transcript["TranscriptWord and SpeakerMapping"]
    Transcript --> Quotes["EntityQuote"]
    Transcript --> Clips["VideoClip"]
    Clips --> Teasers["VideoTeaser"]
    Teasers --> Preview["Preview or featured surface"]
    Fields --> Highlight["Highlight video fields"]
```

The source file does not define a dependency on a particular processing provider. Provider-specific identifiers and concepts are represented only where required by the data contract, such as `twelve_labs_id`, Vizard extraction metadata, and AssemblyAI speaker labels.

## Exported Contracts

### Video Processing Fields

`VideoProcessingFields` is the base record for an entity with video-processing state.

| Field | Type | Meaning |
| --- | --- | --- |
| `main_video_url` | `string \| null` | URL of the primary video, or `null` when no main video is available. |
| `transcript` | `string \| null` | Plain or source transcript, or `null` when unavailable. |
| `transcript_words_data` | `TranscriptWord[] \| undefined` | Optional word-level transcript timing and confidence data. |
| `srt_content` | `string \| null \| undefined` | Optional SubRip subtitle content. |
| `highlight_video_url` | `string \| null \| undefined` | Optional generated or manually supplied highlight video. |
| `highlight_video_thumbnail` | `string \| null \| undefined` | Optional thumbnail for the highlight video. |
| `highlight_video_duration_ms` | `number \| null \| undefined` | Optional highlight duration in milliseconds. |
| `highlight_video_source` | `'manual' \| 'ai_generated' \| null \| undefined` | Origin of the highlight video. |
| `main_video_thumbnail` | `string \| null \| undefined` | Persisted first-frame thumbnail from the main-video upload. |
| `ai_transcript_formatted` | `string \| undefined` | Optional formatted transcript produced for AI or presentation use. |
| `speaker_mapping` | `SpeakerMapping \| undefined` | Optional mapping from transcript labels to people and roles. |
| `ai_confidence_transcript` | `number \| null \| undefined` | Optional confidence score for transcript processing. |
| `ai_confidence_summary` | `number \| null \| undefined` | Optional confidence score for summary processing. |

The interface deliberately distinguishes required media state from optional enrichment. A consumer must handle a missing or `null` URL before rendering a video, and must treat word-level data, subtitles, thumbnails, speaker mappings, and confidence values as enrichment that may not exist for every record.

### Video Teaser

`VideoTeaser` is the canonical persisted bite shape. It is the base persistence type for teaser data stored in `video_bites` or `teasers` JSON fields. Display or aggregation code may extend the shape with an aspect ratio, while `VideoClip` remains a separate AI-analysis shape.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string \| undefined` | Stable eight-character lowercase hexadecimal identity when present. It is the identity key for the Mux transcode pipeline. |
| `url` | `string` | Current playback or source URL for the teaser. |
| `source_url` | `string \| undefined` | Original storage URL when a pipeline replaces `url` with an HLS playback URL. |
| `title` | `string \| undefined` | Optional teaser title. |
| `thumbnail_url` | `string \| undefined` | Optional preview image URL. |
| `published` | `boolean \| undefined` | Controls visibility on a public preview page; the documented default is `false`. |
| `featured` | `boolean \| undefined` | Opts the teaser into configured featured pulls. This is independent of `published`. |
| `featured_at` | `string \| undefined` | ISO timestamp associated with featuring the teaser. |
| `source` | `'manual' \| 'ai_generated' \| undefined` | Teaser origin. |
| `created_at` | `string \| undefined` | ISO timestamp used for ordering. |
| `start_time_ms` | `number \| undefined` | Source-video start offset for an extracted clip. |
| `end_time_ms` | `number \| undefined` | Source-video end offset for an extracted clip. |
| `confidence` | `number \| undefined` | Vizard extraction virality confidence, documented as a 0–100 value. |
| `viral_reason` | `string \| undefined` | Explanation for why an extracted clip was selected. |

The `id` is not derived from `url`. This matters because multiple records can legitimately reference equivalent or duplicate URLs, while the transcode pipeline needs a stable element identity. `source_url` supports merge identity and deduplication for redelivered media after the playback URL changes.

`VideoTeaser` does not include a duration field. The source comments state that duration is detected automatically from the video file.

### Video Clip

`VideoClip` describes a segment found by AI analysis rather than a persisted teaser.

| Field | Type | Meaning |
| --- | --- | --- |
| `start_time` | `number` | Start of the identified segment. |
| `end_time` | `number` | End of the identified segment. |
| `description` | `string` | Human-readable description of the segment. |
| `query_used` | `string` | Query used to discover or classify the segment. |
| `confidence` | `number` | Confidence for the analysis result. |
| `twelve_labs_id` | `string \| undefined` | Optional Twelve Labs identifier. |
| `thumbnail_url` | `string \| undefined` | Optional clip thumbnail. |

The interface does not declare the units of `start_time` and `end_time`. Consumers should preserve the units supplied by the producing workflow rather than converting them based only on this type. This differs from `ExcludedRange`, whose units are explicitly seconds, and from `VideoTeaser`, whose extraction offsets are explicitly milliseconds.

### Transcript Word

`TranscriptWord` supports precise transcript alignment:

| Field | Type | Meaning |
| --- | --- | --- |
| `text` | `string` | Word text. |
| `start` | `number` | Start offset in milliseconds. |
| `end` | `number` | End offset in milliseconds. |
| `confidence` | `number` | Recognition confidence. |
| `speaker` | `string \| undefined` | Optional transcript speaker label. |

A transcript renderer can use `start` and `end` to synchronize displayed words with playback. The optional `speaker` value can be resolved through `SpeakerMapping`.

### Speaker And Speaker Mapping

`Speaker` is a compact speaker-identification result:

| Field | Type | Meaning |
| --- | --- | --- |
| `label` | `string` | Provider or transcript speaker label. |
| `name` | `string \| undefined` | Optional resolved display name. |
| `confidence` | `number \| undefined` | Optional identification confidence. |

`SpeakerMapping` is an index keyed by provider labels such as `A` and `B`. Each entry contains:

| Field | Type | Meaning |
| --- | --- | --- |
| `name` | `string` | Person’s display name. |
| `role` | `'interviewer' \| 'interviewee' \| 'presenter' \| 'host' \| 'guest'` | Role in the recording. |
| `userId` | `string \| undefined` | Optional application user identifier. |

The mapping separates machine labels from application-level identity. A transcript can therefore retain its original speaker labels while the UI resolves them to names and roles.

### Entity Quote

`EntityQuote` represents a short quote extracted from a video-backed entity, such as a customer interview or case study.

| Field | Type | Meaning |
| --- | --- | --- |
| `key` | `string` | Stable row identity used to reconcile edits. |
| `text` | `string` | Quote text. |
| `speaker` | `string \| null \| undefined` | Optional attribution when a recording includes multiple voices. |
| `source` | `'ai' \| 'manual' \| undefined` | Whether the text remains the AI extraction or has been edited manually. |

The type does not store the entity’s customer attribution. The source comments state that case-study attribution comes from the entity’s customer relationship instead. The exported `ENTITY_QUOTES_TITLE` constant is the canonical caption for quote lists and is set to `Key Quotes`.

### Excluded Range

`ExcludedRange` identifies a time interval to exclude from processing, such as an incentive mention:

| Field | Type | Units |
| --- | --- | --- |
| `start` | `number` | Seconds. |
| `end` | `number` | Seconds. |

The interval contract is intentionally different from word timing and teaser extraction offsets. Callers should not assume a shared unit across all video types.

### Supported Entity Types

`VideoProcessingEntityType` is a string union for agent-processing workflows:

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

The union is a compile-time allowlist. Adding a new value is a contract change for every switch, validator, queue, or workflow that branches on entity type.

## Data Flow

The following flow describes how the exported shapes can be composed. It represents the contracts in this module, not an implementation of the processing pipeline.

```mermaid
flowchart TD
    Upload["Main video upload"] --> Fields["VideoProcessingFields"]
    Fields --> Transcript["Transcript and word timing"]
    Transcript --> Mapping["SpeakerMapping"]
    Transcript --> Quote["EntityQuote"]
    Fields --> Analysis["AI clip analysis"]
    Analysis --> Clip["VideoClip"]
    Clip --> Teaser["VideoTeaser persistence"]
    Teaser --> Visibility["Published or featured visibility"]
    Fields --> Highlight["Highlight video metadata"]
```

A typical consumer should preserve the distinction between these stages:

1. Store the main video and any available processing state in `VideoProcessingFields`.
2. Add transcript text and, when available, word-level timing.
3. Resolve provider speaker labels through `SpeakerMapping`.
4. Represent AI-discovered segments as `VideoClip` until they are saved as teasers.
5. Persist selected or generated bites as `VideoTeaser` records.
6. Use `published` and `featured` independently when building public or curated surfaces.

## Processing And Persistence Boundaries

```mermaid
flowchart LR
    Entity["Entity record"] --> Shared["Shared processing fields"]
    Shared --> Provider["External processing workflow"]
    Provider --> Result["Transcript, clips, and confidence"]
    Result --> Editor["Editor reconciliation"]
    Editor --> Persisted["Persisted teaser or highlight"]
    Persisted --> Playback["Playback and preview UI"]
```

The source file defines the data exchanged at each boundary but does not define:

- upload or download behavior;
- authentication or authorization;
- provider requests or webhooks;
- database schemas beyond the documented teaser JSON fields;
- video transcoding or duration detection;
- public-page routing;
- retry, queue, or error-handling behavior.

Those concerns should remain in the services and components that consume these types.

## Consumer Guidance

### Handling Optional Values

Most enrichment fields are optional because processing is incremental. Consumers should render a useful state with only `main_video_url`, `transcript`, or `url` available, and should avoid treating an absent confidence value as zero unless that behavior is explicitly desired.

### Preserving Time Units

The module uses several explicit timing conventions:

- `TranscriptWord.start` and `TranscriptWord.end` are milliseconds.
- `VideoTeaser.start_time_ms` and `VideoTeaser.end_time_ms` are milliseconds.
- `ExcludedRange.start` and `ExcludedRange.end` are seconds.
- `VideoClip.start_time` and `VideoClip.end_time` have no unit stated by the interface.

Conversions should occur at an integration boundary with a documented source unit, not implicitly inside generic type consumers.

### Separating AI Results From Editorial State

`VideoClip` is an analysis result, while `VideoTeaser` is the canonical persisted bite. This separation allows an editor to review or transform AI output without making every analysis result public or persistent.

For quotes, `source: 'ai'` indicates that the text remains unchanged from extraction. An editorial modification should use `source: 'manual'` so downstream interfaces can distinguish reviewed content from untouched output.

### Managing Teaser Identity And Visibility

Use `VideoTeaser.id` as the stable identity when present. Do not use the URL as the primary key. Keep `published` and `featured` as separate decisions: a teaser can be featured independently from whether it is published on a public preview page, according to the source comments.

## Process Flow Example

```mermaid
sequenceDiagram
    participant Entity as Entity workflow
    participant Types as Shared type boundary
    participant AI as Processing workflow
    participant Editor as Editor
    participant Surface as Preview surface
    Entity->>Types: Provide main video fields
    Types-->>AI: Transcript and processing inputs
    AI-->>Types: Transcript words, speakers, clips, and confidence
    Types-->>Editor: Present reviewable results
    Editor->>Types: Save quotes, highlights, or teasers
    Types-->>Surface: Expose published teaser data
```

This sequence illustrates type ownership only. The source file does not prescribe transport protocols, persistence APIs, or the identity of the processing workflow.

## Compatibility Considerations

Changes to this module can affect every video-enabled entity and every consumer of the shared frontend library. In particular:

- Renaming a union member can break exhaustive switches and serialized workflows.
- Changing a required field to optional is usually source-compatible but may change runtime assumptions.
- Changing an optional field to required can break existing entity records and fixtures.
- Changing timing units is a data-compatibility break even when the TypeScript type remains `number`.
- Removing or renaming `VideoTeaser.id` or `source_url` can interfere with media reconciliation and deduplication.
- Altering quote `key` semantics can cause editors to lose row identity across updates.
- Adding a speaker role requires reviewing role-based display and validation logic.

When extending a contract, prefer additive optional fields and document units, defaults, identity rules, and producer ownership in the type comments.

## Summary

Types Video Processing provides a shared vocabulary for video-backed product entities. `VideoProcessingFields` captures common processing state, `TranscriptWord` and speaker types enable synchronized and attributed transcripts, `VideoClip` models AI discoveries, `EntityQuote` models editable extracted quotations, `ExcludedRange` models processing exclusions, and `VideoTeaser` represents the stable persisted bite used by preview and featured surfaces. The module remains intentionally implementation-neutral so separate workflows can produce and consume these contracts without coupling the type library to a specific processing runtime.
