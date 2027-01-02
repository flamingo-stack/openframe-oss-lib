# Types Customer Interview

The Types Customer Interview module defines the shared TypeScript contracts for customer-interview content in OpenFrame Frontend Core. It models the interview record, create and update payloads, list filtering, publishing state, AI transcription and video-processing metadata, SEO fields, and relationships to customers, platforms, MSPs, authors, and case studies.

The module is a type-only boundary. It does not fetch data, validate payloads at runtime, process media, or persist records. Its purpose is to keep UI components, API clients, editors, and content workflows aligned around the same interview shape.

Source: [customer-interview.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/customer-interview.ts)

## Module Scope

Types Customer Interview belongs to the `frontend-core` library and sits with the other domain type modules. It imports shared models for:

- Case-study associations.
- Platform associations and platform records.
- MSP and customer identity data.
- Video-processing output, including quotes, teasers, speakers, clips, words, speaker mappings, and excluded ranges.

The module therefore acts as an aggregate contract rather than a standalone media-processing implementation. The imported video types describe the shape of generated or editor-managed media data, while Types Customer Interview describes where that data belongs on an interview.

## Architecture Overview

```mermaid
flowchart TD
    InterviewTypes["Types Customer Interview"] --> InterviewRecord["CustomerInterview"]
    InterviewTypes --> WritePayloads["Create and Update Payloads"]
    InterviewTypes --> QueryContract["CustomerInterviewFilters and List Response"]
    InterviewRecord --> VideoTypes["Video Processing Types"]
    InterviewRecord --> IdentityTypes["User Profile and MSP"]
    InterviewRecord --> PlatformTypes["Platform Record and Association"]
    InterviewRecord --> CaseStudyTypes["Case Study"]
    WritePayloads --> Editors["Interview Editors"]
    QueryContract --> Listings["Interview Listings"]
    InterviewRecord --> DetailViews["Interview Detail Views"]
```

The central `CustomerInterview` interface is the read model. Write operations use `CreateCustomerInterviewData`, while partial edits are represented by `UpdateCustomerInterviewData`. Search and pagination use `CustomerInterviewFilters`, and collection endpoints return `CustomerInterviewListResponse`.

## Core Contracts

### Customer Interview Configuration

`CustomerInterviewConfig` contains per-interview options. Its current option, `highlight_target_duration_seconds`, expresses the target duration for an AI-generated highlight video in seconds. The property is optional because the default is applied outside this type contract when no value is supplied.

This configuration is attached to `CustomerInterview.config` and can also be supplied in create data. Keeping it nested isolates generation controls from the interview's publication and content fields.

### Customer Interview

`CustomerInterview` represents a persisted interview and contains the following groups of data:

| Area | Fields | Purpose |
| --- | --- | --- |
| Identity | `id`, `title`, `slug` | Stable record identity and URL-oriented naming. |
| Written content | `video_summary`, `transcript` | Markdown-capable summary and transcript content. |
| Customer | `user_id`, `user` | Identifies the OpenMSP customer and optionally includes the populated profile. |
| Primary media | `main_video_url`, `main_video_thumbnail` | Locates and presents the source interview video. |
| Supporting media | `teasers`, `quotes` | Stores teaser content and short customer quotes. |
| Highlight media | `highlight_video_url`, `highlight_video_thumbnail`, `highlight_video_duration_ms`, `highlight_video_source` | Describes a manually supplied or AI-generated summary video. |
| Case study | `case_study_id`, `case_study` | Optionally associates the interview with a case study. |
| SEO | `seo_title`, `seo_description`, `seo_keywords`, `og_image_url`, `featured_image` | Supplies search and social-preview metadata. |
| Publishing | `status`, `completed_at`, `author_id`, `author` | Supports the draft-to-completed workflow and author attribution. |
| AI status | `ai_transcript_status`, `ai_summary_status`, `ai_clips_status` | Tracks independent processing stages. |
| AI output | `ai_transcript_raw`, `ai_transcript_formatted`, confidence values, bullets, gist, speakers, clips | Stores generated transcript, summary, speaker, and clip results. |
| External tracking | `assemblyai_transcript_id`, `twelvelabs_video_id` | Links local processing state to external provider jobs or assets. |
| Transcript processing | `transcript_words_data`, `srt_content`, `highlight_srt_content` | Supports word-level playback and subtitle delivery. |
| Speaker and incentive handling | `incentive_excluded_ranges`, `speaker_mapping` | Preserves computed exclusions and maps provider speaker labels to people. |
| Configuration | `config`, `custom_instructions` | Controls generation behavior and editor-provided guidance. |
| Audit and analytics | `created_at`, `updated_at`, `view_count` | Records lifecycle timestamps and aggregate views. |
| Relations | `platforms`, `customer_interview_platforms`, `msp` | Exposes joined platform, association, and customer-organization data. |

Most fields used for optional joins and AI processing are optional or nullable. Consumers should distinguish between a field that is absent because a response did not request or populate it and a field explicitly set to `null` because no value exists.

### Create Customer Interview Data

`CreateCustomerInterviewData` is the input contract for creating an interview. It requires:

- `title` and `slug` for content identity.
- `status`, allowing either `draft` or `completed`.
- `author_id` for attribution.
- `platforms`, an array of platform IDs used to associate the interview with platforms.

The payload supports initial written content, source and highlight media, subtitles, teasers, quotes, SEO values, a case-study association, configuration, and custom AI instructions. `user_id` is optional, so an interview can be created before a customer profile is associated.

The source type also permits `featured_platform`, which identifies the featured platform independently of the complete platform ID list. The type does not enforce that the featured platform is present in `platforms`; that consistency check belongs to the consuming API or form logic.

`UpdateCustomerInterviewData` is defined as `Partial<CreateCustomerInterviewData>`. This makes every create field optional for patch-style updates while retaining the create payload's field types.

### Customer Interview Filters

`CustomerInterviewFilters` defines list and search controls:

- `platform`: a platform identifier or `all`.
- `industry` and `company_size`: filters derived from MSP profile data.
- `search`: free-text search input.
- `featured`: whether to restrict results to featured content.
- `status`: `draft`, `completed`, or `all`.
- `limit` and `offset`: pagination controls.
- `ids`: a mixed numeric or string identifier list for targeted retrieval.

The contract intentionally permits all filters to be omitted. A caller can therefore use an empty object for an unfiltered collection request, subject to the consuming API's default pagination behavior.

### Customer Interview List Response

`CustomerInterviewListResponse` wraps collection results in:

- `data`: the matching `CustomerInterview` records.
- `count`: the result count supplied by the endpoint.

The type does not specify whether `count` is the total available count or the current page size. Consumers should follow the endpoint's established response semantics rather than infer pagination behavior from this interface alone.

## Data Relationships

The interview model combines content ownership, platform classification, and media-processing output. These relationships are represented as optional populated properties because list and detail responses may select different levels of expansion.

```mermaid
flowchart LR
    CustomerInterview["Customer Interview"] --> Customer["User Profile"]
    Customer --> Msp["MSP"]
    CustomerInterview --> Author["Author User Profile"]
    CustomerInterview --> Platforms["Platform Records"]
    CustomerInterview --> Associations["Entity Platform Associations"]
    CustomerInterview --> CaseStudy["Case Study"]
    CustomerInterview --> VideoOutput["Video Processing Output"]
    VideoOutput --> Teasers["Video Teasers"]
    VideoOutput --> Quotes["Entity Quotes"]
    VideoOutput --> Speakers["Speakers and Mapping"]
    VideoOutput --> Clips["Video Clips"]
    VideoOutput --> TranscriptData["Words, SRT, and Exclusions"]
```

The customer relationship is indirect for organization context: `user_id` identifies the customer, the populated `user` can expose `msp_id`, and `msp` represents the associated MSP when the response includes it. `author_id` identifies the author independently of the customer.

Platform data has two representations. `platforms` contains populated `PlatformRecord` values for read views, while `customer_interview_platforms` contains association records. Create data accepts platform IDs rather than full platform objects.

## Processing And Publication Flow

The model supports independent AI stages rather than one combined processing state. Transcription, summary generation, and clip generation each have their own status. Timestamps and an error field provide coarse job-level observability.

```mermaid
flowchart TD
    Draft["Draft Interview"] --> Source["Source Video Available"]
    Source --> TranscriptStage["Transcription Stage"]
    TranscriptStage --> TranscriptPending["Pending"]
    TranscriptPending --> TranscriptProcessing["Processing"]
    TranscriptProcessing --> TranscriptComplete["Completed"]
    TranscriptProcessing --> TranscriptFailed["Failed"]
    TranscriptComplete --> SummaryStage["Summary Stage"]
    SummaryStage --> SummaryComplete["Summary and Gist Available"]
    SummaryStage --> SummaryFailed["Summary Failed"]
    TranscriptComplete --> ClipsStage["Clip Stage"]
    ClipsStage --> ClipsComplete["AI Clips Available"]
    ClipsStage --> ClipsFailed["Clip Generation Failed"]
    SummaryComplete --> Completed["Completed Interview"]
    ClipsComplete --> Completed
```

The type permits the stages to complete independently. For example, a transcript can be completed while clip generation is still processing. A consumer should inspect the specific status field associated with the feature it intends to render.

The `status` field is a separate publication workflow with only two values: `draft` and `completed`. AI processing status does not replace publication status. An interview can therefore be published only when the application workflow permits it, regardless of whether every optional AI output is present.

## Video And Transcript Data

The module supports several layers of video data:

1. `main_video_url` identifies the source interview.
2. `teasers` and `quotes` support short-form presentation.
3. Highlight fields describe a condensed video, including its origin through `highlight_video_source`.
4. `ai_video_clips` stores generated clip metadata.
5. `transcript_words_data` supports word-level synchronization.
6. `srt_content` and `highlight_srt_content` provide subtitle tracks.
7. `main_video_thumbnail` and `highlight_video_thumbnail` support preview rendering.

`ai_transcript_raw` and `ai_transcript_formatted` preserve separate provider-oriented and display-oriented representations. The top-level `transcript` remains the public Markdown-capable transcript field and may be managed independently from raw AI output.

`incentive_excluded_ranges` records ranges identified during transcription that should be excluded from downstream content selection. `speaker_mapping` maps provider labels such as `A` and `B` to actual person information. These fields are optional because they are computed during processing and may not exist for manually authored or partially processed interviews.

## State And Nullability Rules

The contracts encode several important distinctions:

- `status` is always present on a persisted interview and is restricted to `draft` or `completed`.
- `completed_at` is nullable because draft records have not completed publication.
- `video_summary` and `transcript` are nullable persisted content fields.
- `quotes` is non-null on the persisted model and is documented as an empty array when no quotes exist.
- `platforms`, `user`, `msp`, `author`, `case_study`, and `customer_interview_platforms` are optional populated relations.
- AI status fields are optional, while each status value is constrained to `pending`, `processing`, `completed`, or `failed`.
- Highlight URLs, thumbnails, duration, and source are optional and may explicitly be `null`.
- Create payload fields are generally optional unless required to establish identity, publication status, authorship, and platform associations.

These distinctions are useful for rendering: an absent relation should not necessarily be treated as a missing record, while a present `null` content field indicates that no value is available.

## Consumer Guidance

### For Editors And Forms

Use `CreateCustomerInterviewData` for form submission and `UpdateCustomerInterviewData` for partial edits. Keep platform IDs separate from populated platform records. Treat `custom_instructions` as editor input that steers case-study and video-processing generation rather than as generated content.

### For Detail Views

Use `CustomerInterview` as the display contract. Render AI-derived sections conditionally by their individual status and output fields. Prefer formatted transcript content for reader-facing display, and use word-level data plus SRT content only when synchronized playback or subtitle export is required.

### For Lists And Search

Build query controls from `CustomerInterviewFilters`. Use `status: 'all'` and `platform: 'all'` only when the consuming endpoint supports those sentinel values. Apply `limit` and `offset` consistently, and use the returned `count` according to the endpoint's documented meaning.

### For Publishing

Do not infer publication state from AI completion. Use `status` for the draft-to-completed workflow and `completed_at` for the publication timestamp. AI fields describe enrichment progress and may remain pending, failed, or absent even when an interview is otherwise complete.

## Invariants And Validation Boundaries

This file contains TypeScript interfaces and does not perform runtime validation. Consumers should validate at system boundaries, especially for:

- Required create fields and non-empty title or slug values.
- Platform ID format and featured-platform membership.
- Valid timestamp and URL formats.
- Non-negative video durations, view counts, limits, and offsets.
- Confidence values within the application's accepted range.
- Consistency between AI statuses and corresponding output fields.
- Whether `completed_at` is required when `status` is `completed`.
- Whether a case-study ID, customer ID, or author ID refers to an accessible record.

The interfaces communicate intended shapes but do not guarantee that data received over HTTP, from storage, or from external AI providers satisfies these conditions.

## Extension Considerations

When adding fields, preserve the separation between persisted interview data, create input, filtering, and populated relations. New provider-specific fields should remain optional and should not make the base interview unusable when a provider is disabled or processing has not run.

Changes to imported video-processing types can affect teasers, quotes, speakers, clips, transcript words, speaker mappings, and excluded ranges simultaneously. Changes to required fields in `CreateCustomerInterviewData` can affect editor forms and API callers. Changes to public names or field types should therefore be treated as shared-library contract changes for consumers of the OpenFrame Frontend Core package.
