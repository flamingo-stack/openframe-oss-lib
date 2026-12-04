# Types Customer Interview

The Types Customer Interview module defines the shared TypeScript contracts for customer-interview content in OpenFrame. It models the interview record, authoring and publishing inputs, list filtering, AI-assisted video processing metadata, platform associations, and hydrated relationships to users, managed service providers, platforms, and case studies.

The module is a type-only boundary. It does not implement persistence, API requests, video processing, or rendering. Its contracts are consumed by frontend data-access and presentation code, while corresponding backend services can use the same field vocabulary when producing interview records.

Source: [customer-interview.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/customer-interview.ts)

## Module Position

Types Customer Interview belongs to the frontend schemas, types, and utilities portion of the OpenFrame OSS Library. It is adjacent to the video-processing types that describe transcript words, speakers, clips, teasers, quotes, and excluded time ranges. It also references content and identity types for platforms, users, MSPs, and linked case studies.

```mermaid
flowchart LR
    Authoring["Interview authoring"] --> Contract["Types Customer Interview"]
    Contract --> Create["CreateCustomerInterviewData"]
    Contract --> Record["CustomerInterview"]
    Contract --> Filters["CustomerInterviewFilters"]
    Record --> Video["Video processing types"]
    Record --> Platform["PlatformRecord and EntityPlatformAssoc"]
    Record --> Identity["UserProfile and MSP"]
    Record --> CaseStudy["CaseStudy"]
    Create --> Api["Frontend API or data-access layer"]
    Record --> Presentation["Interview detail and public content views"]
    Filters --> Listing["Interview list queries"]
```

## Design Goals

- Provide one canonical shape for a customer interview across create, update, list, detail, and public-content flows.
- Keep persisted content separate from write-only input requirements.
- Represent optional AI processing results without requiring them for a draft interview.
- Support both manually authored and AI-generated video assets.
- Preserve relationships that can be populated by joined or hydrated queries without making them mandatory on the base record.
- Reuse shared video, identity, platform, stack, and case-study contracts instead of duplicating their shapes.

## Core Type Inventory

| Type | Role | Main Consumers |
| --- | --- | --- |
| `CustomerInterviewConfig` | Per-interview processing configuration | Highlight-video generation and processing controls |
| `CustomerInterview` | Complete persisted and hydrated interview record | Detail pages, public content, administration, analytics |
| `CreateCustomerInterviewData` | Required and optional fields for creation | Create forms and create mutations |
| `UpdateCustomerInterviewData` | Partial update shape | Edit forms and patch mutations |
| `CustomerInterviewFilters` | List and search criteria | Admin and public listing queries |
| `CustomerInterviewListResponse` | Paginated list envelope | List API responses and query state |

## Customer Interview Record

`CustomerInterview` is the primary domain contract. It combines editorial content, media, publishing state, AI results, SEO metadata, analytics, and optional relationships.

### Identity And Editorial Content

- `id` is the numeric record identifier.
- `title` is the display title and `slug` is the URL-oriented identifier.
- `video_summary` stores an AI-generated or editor-maintained Markdown summary.
- `transcript` stores the Markdown-supported transcript.
- `custom_instructions` contains editor-provided instructions that steer case-study generation and video-processing prompts.
- `case_study_id` optionally links the interview to a case study.

The content fields are nullable where an incomplete draft is valid. The model therefore supports creating the interview before transcription, summarization, or final editorial review has finished.

### Customer And Ownership

- `user_id` identifies the OpenMSP user represented as the customer and may be null.
- `author_id` identifies the user who authored the interview and may be null on a returned record.
- `user` can contain the hydrated customer profile.
- `msp` can contain the customer's MSP, resolved through the user's `msp_id`.
- `author` can contain the hydrated author profile.

The related `MSP` type supplies company context such as industry and company size. This is important because interview filters can use `industry` and `company_size` even though those values are not stored directly on `CustomerInterview`.

### Video And Presentation Assets

The record supports several layers of video content:

- `main_video_url` and `main_video_thumbnail` identify the primary recording and its poster image.
- `teasers` contains reusable `VideoTeaser` objects for short clips. The array is non-optional on returned records.
- `quotes` contains short `EntityQuote` objects. It is non-null by contract and normally maps to a JSONB array with an empty-array default.
- `highlight_video_url` and `highlight_video_thumbnail` identify an optional generated or manually supplied highlight video.
- `highlight_video_duration_ms` records the highlight duration.
- `highlight_video_source` distinguishes `manual` from `ai_generated` highlight content.
- `srt_content` stores subtitle content for the main video, while `highlight_srt_content` stores subtitles for the highlight.

`VideoTeaser` carries publication and featuring controls, source provenance, optional timing offsets, and optional extraction confidence. `EntityQuote` records the quote text, speaker attribution, and whether the text remains AI-derived or has been manually edited.

### Publishing And SEO

The publishing workflow is intentionally small: `status` is either `draft` or `completed`. `completed_at` records completion time, while `created_at` and `updated_at` provide record timestamps.

SEO and sharing metadata are represented by:

- `seo_title`
- `seo_description`
- `seo_keywords`
- `og_image_url`
- `featured_image`

The module does not define publication behavior. Consumers should interpret the status and timestamps according to the owning workflow while preserving the two-state contract.

### AI Processing State

AI processing is modeled as independent status tracks rather than one combined state:

- `ai_transcript_status`
- `ai_summary_status`
- `ai_clips_status`

Each status can be `pending`, `processing`, `completed`, or `failed`. This allows transcription, summarization, and clip generation to progress independently. Operational metadata includes `ai_processing_started_at`, `ai_processing_completed_at`, and `ai_processing_error`.

Generated output fields include:

- `ai_transcript_raw`: provider-oriented transcript output.
- `ai_transcript_formatted`: display-oriented transcript output.
- `ai_confidence_transcript`: transcript confidence.
- `ai_confidence_video_summary`: confidence for the video-generated summary.
- `ai_summary_bullets`: concise generated summary points.
- `ai_summary_gist`: a short generated gist.
- `ai_speakers`: detected or identified speakers.
- `ai_video_clips`: generated clip candidates.

External provider correlation is retained with `assemblyai_transcript_id` and `twelvelabs_video_id`. These identifiers allow asynchronous callbacks and processing jobs to associate provider work with the interview record.

```mermaid
flowchart TD
    Interview["CustomerInterview"] --> Transcript["Transcript status and transcript output"]
    Interview --> Summary["Summary status and summary output"]
    Interview --> Clips["Clips status and clip output"]
    Transcript --> Assembly["AssemblyAI transcript identifier"]
    Clips --> Twelve["Twelve Labs video identifier"]
    Transcript --> Words["TranscriptWord array"]
    Transcript --> Speakers["Speaker and SpeakerMapping data"]
    Clips --> Teasers["VideoTeaser assets"]
    Clips --> Highlight["Highlight video and subtitles"]
```

### Word And Speaker Metadata

`transcript_words_data` contains word-level timing and confidence information through `TranscriptWord`. Each word has text, millisecond start and end offsets, confidence, and an optional speaker label.

`ai_speakers` contains `Speaker` entries with provider labels, optional names, and confidence. `speaker_mapping` maps provider labels such as `A` or `B` to a person name, role, and optional user ID. Supported roles are `interviewer`, `interviewee`, `presenter`, `host`, and `guest`.

`incentive_excluded_ranges` identifies transcript ranges to omit from downstream processing. Its `ExcludedRange` values use seconds rather than milliseconds, so consumers must not mix these offsets with `TranscriptWord` offsets without conversion.

## Create And Update Contracts

`CreateCustomerInterviewData` is the write contract for a new interview. It requires:

- `title`
- `slug`
- `status`
- `author_id`
- `platforms`

Most content and media fields are optional so an editor can create a draft before all assets are available. `platforms` is an array of platform IDs, and `featured_platform` optionally identifies the platform whose association should be featured.

The create contract accepts editorial fields, subtitle content, customer and case-study references, SEO values, video assets, processing configuration, and custom instructions. It does not expose the returned record's AI status and provider tracking fields; those are processing outputs rather than ordinary create-form inputs.

`UpdateCustomerInterviewData` is defined as `Partial<CreateCustomerInterviewData>`. Every create field is therefore optional during an update, allowing patch-style mutations. The type does not enforce server-side transition rules, ownership checks, or validation of status changes.

## Filtering And List Responses

`CustomerInterviewFilters` supports the query dimensions needed by interview listings:

- `platform`: a platform ID or `all`.
- `industry`: an industry derived from the related MSP profile.
- `company_size`: an MSP company-size value represented as a string.
- `search`: free-text search input.
- `featured`: whether to limit results to featured content.
- `status`: `draft`, `completed`, or `all`.
- `limit` and `offset`: pagination controls.
- `ids`: a mixed numeric or string identifier list for targeted retrieval.

`CustomerInterviewListResponse` wraps the result in `data`, an array of `CustomerInterview`, and `count`, the total or query count supplied by the data-access layer. The type does not prescribe whether `count` is the total across all pages or the returned-page size; that meaning belongs to the API implementation.

```mermaid
flowchart LR
    Filter["CustomerInterviewFilters"] --> Query["Interview list query"]
    Query --> Scope["Platform, status, search, and MSP-derived filters"]
    Scope --> Envelope["CustomerInterviewListResponse"]
    Envelope --> Rows["data: CustomerInterview[]"]
    Envelope --> Count["count: number"]
```

## Relationship Model

The optional relationship fields are populated when a data-access operation joins related records:

```mermaid
flowchart TD
    Interview["CustomerInterview"] --> Platforms["platforms: PlatformRecord[]"]
    Interview --> Associations["customer_interview_platforms: EntityPlatformAssoc[]"]
    Interview --> Customer["user: UserProfile"]
    Customer --> Msp["msp: MSP"]
    Interview --> Author["author: UserProfile"]
    Interview --> LinkedCase["case_study: CaseStudy"]
```

`PlatformRecord` provides platform identity and behavior flags such as active, internal, content-serving, activity-tracking, and chat configuration. `EntityPlatformAssoc` preserves the interview-to-platform association, including featured state and optional ordering or denormalized names.

The `case_study` relationship is bidirectional at the broader type level: a case study can also reference its originating customer interview. This module only declares the interview-side relation and leaves case-study lifecycle rules to the case-study domain.

## Typical Processing Flow

A consumer can use the contracts to coordinate an interview lifecycle as follows:

```mermaid
sequenceDiagram
    participant Editor
    participant Client
    participant Store
    participant AI
    participant Viewer
    Editor->>Client: Submit CreateCustomerInterviewData
    Client->>Store: Create draft with platform associations
    Store-->>Client: CustomerInterview with pending fields
    Client->>AI: Start transcription, summary, and clip processing
    AI-->>Store: Update independent AI statuses and outputs
    Store-->>Client: Return enriched CustomerInterview
    Editor->>Client: Review transcript, quotes, clips, and SEO fields
    Client->>Store: UpdateCustomerInterviewData and complete record
    Viewer->>Client: Request completed interview
    Client-->>Viewer: Render media, summary, transcript, and metadata
```

The types intentionally allow partial progress at each stage. For example, a record may have a completed transcript while clip generation is still processing, or it may contain manually supplied highlight media without AI clip results.

## Validation And Consumer Guidance

- Treat nullable fields as legitimate absence, not as parse errors; drafts commonly lack final media or AI output.
- Treat optional AI fields as version-tolerant additions. Consumers should render only when the corresponding value and status are available.
- Keep transcript word offsets in milliseconds and incentive exclusion offsets in seconds.
- Preserve `teasers` and `quotes` as arrays when serializing records; do not convert an absent array into a nullable value.
- Use `highlight_video_source` to distinguish manual assets from generated assets rather than inferring origin from the URL.
- Resolve `industry` and `company_size` filters through MSP profile data, because those fields are not direct interview properties.
- Keep platform IDs separate from platform records: create inputs use string IDs, while hydrated records may include full `PlatformRecord` and `EntityPlatformAssoc` objects.
- Treat `UpdateCustomerInterviewData` as a structural partial type only. Authorization, state transitions, slug uniqueness, URL validation, and provider callback verification must be enforced by the owning service.

## Scope And Non-Responsibilities

Types Customer Interview does not define:

- database tables, JSONB serialization, or repository queries;
- HTTP, GraphQL, or RPC endpoints;
- AI provider request formats or webhook handlers;
- video transcoding, subtitle generation, or clip ranking algorithms;
- authentication, authorization, or publication permissions;
- UI components or editorial workflow state machines.

Those responsibilities belong to the services and frontend features that consume these contracts. This module provides the stable vocabulary through which those layers exchange customer-interview data.

## Summary

Types Customer Interview is the shared contract for customer interview content across authoring, AI enrichment, publishing, listing, and presentation flows. Its central `CustomerInterview` record joins editorial metadata with video and transcript artifacts, while the create, update, filter, and list-response types give consumers predictable boundaries for mutations and queries. The design supports asynchronous AI processing and hydrated relationships without forcing incomplete drafts to satisfy the shape of a fully processed interview.
