# Types Case Study

The Types Case Study module defines the shared TypeScript contracts for OpenFrame case-study content. It models a case study as a publishable customer story with narrative sections, headline metrics, platform and tag associations, customer and author relationships, testimonial media, video-processing results, search filters, and list responses.

The module is located in `openframe-frontend-core/src/types/case-study.ts` and is part of the published `@flamingo-stack/openframe-frontend-core` package. The source definition is available at [case-study.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/case-study.ts).

## Module Scope

Types Case Study is a contract-only module. It does not fetch data, render a page, persist records, or execute video-processing jobs. Instead, it provides a common vocabulary for administrative forms, content APIs, public case-study cards, search and filtering, and media-processing workflows.

Its central contract is `CaseStudy`. Supporting contracts describe:

- Headline metrics through `CaseStudyMetric`.
- Write requests through `CreateCaseStudyData` and its partial-update companion, `UpdateCaseStudyData`.
- Discovery and pagination criteria through `CaseStudyFilters`.
- Collection responses through `CaseStudyListResponse`.
- Optional relationships to users, MSP profiles, platforms, tags, customer interviews, and video-processing outputs.

## Architectural Role

The module sits at the boundary between content data and consumers. Its fields deliberately combine database-style entity properties, API request fields, and hydrated relation fields. This allows a complete record and a lightweight card payload to share the same domain vocabulary while keeping optional joins explicit.

```mermaid
flowchart LR
    CaseStudyTypes["Types Case Study"] --> ContentApi["Content API Contracts"]
    CaseStudyTypes --> AdminForms["Administrative Forms"]
    CaseStudyTypes --> PublicCards["Public Case Study Cards"]
    CaseStudyTypes --> VideoPipeline["Video Processing Pipeline"]
    CaseStudyTypes --> SearchFilters["Search And Filtering"]
    ContentApi --> CaseStudyRecord["Case Study Record"]
    AdminForms --> CaseStudyRecord
    VideoPipeline --> CaseStudyRecord
    CaseStudyRecord --> PublicCards
```

The module imports types from several neighboring type domains. Those imports are structural dependencies rather than runtime services:

```mermaid
flowchart TD
    CaseStudy["CaseStudy"] --> BlogTypes["BlogTag And TagAssoc"]
    CaseStudy --> InterviewTypes["CustomerInterview"]
    CaseStudy --> PlatformTypes["PlatformRecord And EntityPlatformAssoc"]
    CaseStudy --> OrganizationTypes["MSP And UserProfile"]
    CaseStudy --> VideoTypes["VideoTeaser And EntityQuote"]
```

## Core Entity Model

### Case Study

`CaseStudy` represents the complete case-study entity. It contains the following groups of data.

#### Identity And Presentation

- `id` is the numeric record identifier.
- `title` is the human-readable story title.
- `slug` is the URL-oriented identifier.
- `summary` is an optional short description.
- `featured_image` is an optional cover image URL.

#### Ownership And Organization

- `user_id` identifies the OpenMSP user who owns the story and may be null.
- `user` is an optional hydrated `UserProfile`.
- `msp` is an optional hydrated `MSP` profile. The source comments specify that company, industry, and testimonial context comes from the MSP profile reached through `user.msp_id`.
- `author_id` identifies the content author and may be null on a hydrated record.
- `author` optionally contains the author's `UserProfile`.

This separation is important: the customer or organization represented by the story is not necessarily the same person as the author who created or edited the content.

#### Story Content

The narrative is divided into three nullable Markdown-compatible or rich-text-oriented fields:

- `challenge` describes the customer's starting problem.
- `solution` describes the approach or product configuration.
- `results` describes the outcome.

The fields remain nullable so drafts and partially completed records can be represented without inventing placeholder content.

#### Headline Metrics

`metrics` is an optional array of `CaseStudyMetric` values. The documented business limit is three metrics per story. A metric contains:

- `value`, such as `50%` or `3x`.
- `label`, which explains what the value represents.

A missing or empty metrics array means that the story has no headline metrics. A card can use the first metric, while a full story page can display all available metrics.

#### Testimonial And Video Content

A case study can carry multiple media representations:

- `testimonial_video_url` stores a preferred YouTube URL.
- `main_video_url` stores an uploaded-video URL and acts as the fallback when no YouTube testimonial is present.
- `main_video_thumbnail` optionally supplies a manually selected poster image.
- `video_source_type` records the older `youtube` or `uploaded` classification and is deprecated in favor of URL detection.
- `video_source` records whether the video was `manual` or `ai_generated`.
- `video_bites` stores short `VideoTeaser` clips.
- `customer_interview_id` links the case study to a source `CustomerInterview`.
- `customer_interview` is the optional hydrated interview relation.

`VideoTeaser` entries can include stable clip identity, playback and source URLs, titles, thumbnails, publication and featured flags, source provenance, timing offsets, and AI confidence metadata. `EntityQuote` entries provide short customer quotations for presentation surfaces such as a landing-page marquee.

#### Video-Processing Results

The optional processing fields are designed for parity with customer-interview workflows:

- `transcript` contains the generated or edited transcript.
- `srt_content` contains standard captions.
- `highlight_srt_content` contains captions for the highlight video.
- `video_summary` contains the generated summary.
- `quotes` contains extracted or edited short quotes.
- `custom_instructions` stores editor instructions for generation.
- `config` stores clip or highlight-processing configuration as an open record.
- `highlight_video_url` and `highlight_video_thumbnail` identify the generated or manually supplied highlight.
- `highlight_video_source` records `manual` or `ai_generated` provenance.
- `highlight_video_duration_ms` stores the highlight duration in milliseconds.

The source intentionally omits `transcript_words_data`, because that data is server-only and is not part of the browser-facing case-study contract.

#### SEO, Publishing, And Analytics

SEO fields are nullable on a complete record: `seo_title`, `seo_description`, `seo_keywords`, and `og_image_url`.

The publishing state is one of `draft`, `ai_drafted`, `published`, `scheduled`, or `archived`. `published_at` may be null for unpublished content. `created_at` and `updated_at` are required timestamp strings, while `view_count` is the aggregate analytics count.

#### Relations And Associations

The entity exposes optional hydrated relations:

- `platforms` contains `PlatformRecord` values.
- `case_study_platforms` contains association rows with featured ordering information.
- `tags` contains `BlogTag` values.
- `case_study_tags` contains the flatter `TagAssoc` representation used by entity-tag hydration.
- `user`, `msp`, `author`, and `customer_interview` contain joined domain records.

The two tag shapes and two platform shapes support different data-access paths without forcing every caller to normalize the record first.

## Supporting Contracts

### Case Study Metric

`CaseStudyMetric` is intentionally small:

```typescript
export interface CaseStudyMetric {
  value: string;
  label: string;
}
```

Both properties are strings because the presentation format is not limited to numeric values. Examples include percentages, durations, counts, or product-specific phrases.

### Case Study Card Data

`CaseStudyCardData` is a derived type for compact surfaces. It requires only:

- `id`
- `title`
- `summary`
- `featured_image`

It optionally includes the primary video, highlight video, video bites, and metrics. Its user relation is reduced to `full_name`, `job_title`, and optionally `avatar_url`; its MSP relation is reduced to `name` and `icon_url`.

This shape prevents card-oriented consumers from depending on the full record or requiring every relation and processing field. A complete `CaseStudy` satisfies the required card fields, while menu or public-preview endpoints can send only the reduced shape.

### Create And Update Data

`CreateCaseStudyData` describes the write payload for creating a story. Required fields are:

- `title`
- `slug`
- `status`
- `author_id`
- `platforms`
- `tags`

Most narrative, media, processing, and SEO fields are optional. `platforms` contains platform identifiers, `featured_platform` identifies the featured platform, and `tags` contains numeric tag identifiers.

Nullable optional fields such as `main_video_thumbnail`, `customer_interview_id`, processing outputs, and highlight-video fields allow an administrative form to explicitly clear stored values rather than merely omit them.

`UpdateCaseStudyData` is defined as `Partial<CreateCaseStudyData>`. Consequently, every create field can be sent independently during an update, including `status`, relations, and fields that clear existing values.

### Case Study Filters

`CaseStudyFilters` describes discovery criteria:

| Field | Meaning |
| --- | --- |
| `platform` | A platform identifier or `all`. |
| `tags` | Tag filter values. |
| `industry` | Industry derived from the related MSP profile. |
| `company_size` | Company-size filter derived from the MSP profile. |
| `search` | Free-text search input. |
| `featured` | Whether to restrict results to featured stories. |
| `withMetrics` | Whether to require at least one headline metric. |
| `status` | Publishing-state filter. |
| `limit` | Maximum number of records to return. |
| `offset` | Pagination offset. |
| `ids` | Numeric or string identifiers to select directly. |

The filter type keeps content filters and organization-profile filters in one request contract. The `industry` and `company_size` fields are not direct case-study columns in the entity model; they are applied through MSP profile data.

### Case Study List Response

`CaseStudyListResponse` wraps collection results in a stable envelope:

```typescript
export interface CaseStudyListResponse {
  data: CaseStudy[];
  count: number;
}
```

`data` contains the returned records, while `count` supports pagination controls and result summaries. The contract does not prescribe whether `count` is the page size or the total matching count; the endpoint implementation should define that behavior consistently for its consumers.

## Data Flow

A typical case-study lifecycle moves from an authored draft through optional AI and media enrichment to publication and compact presentation.

```mermaid
flowchart TD
    Authoring["Admin Authoring"] --> CreatePayload["CreateCaseStudyData"]
    CreatePayload --> StoredStory["Stored Case Study"]
    StoredStory --> Enrichment["Transcript And Video Enrichment"]
    Enrichment --> EnrichedStory["Case Study With Media And Metrics"]
    EnrichedStory --> Review["Editorial Review"]
    Review --> PublishedStory["Published Or Scheduled Story"]
    PublishedStory --> FullPage["Full Case Study View"]
    PublishedStory --> CardProjection["CaseStudyCardData Projection"]
    CardProjection --> CardSurface["Card Or Menu Surface"]
```

### Relationship Hydration

Relations are optional on `CaseStudy`, so consumers should treat them as absent unless the data-access path explicitly populates them.

```mermaid
sequenceDiagram
    participant Consumer as "Content Consumer"
    participant Store as "Case Study Data Source"
    participant User as "User And MSP Data"
    participant Media as "Video Processing Data"
    Consumer->>Store: Request case study
    Store->>User: Hydrate user, author, and MSP when requested
    Store->>Media: Hydrate interview and video fields when requested
    User-->>Store: Related identity and organization data
    Media-->>Store: Related transcript, clips, and highlight data
    Store-->>Consumer: CaseStudy with selected optional relations
```

## State And Media Semantics

### Publishing States

The status union distinguishes editorial and delivery states rather than treating publication as a boolean.

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> AIDrafted
    Draft --> Published
    AIDrafted --> Draft
    AIDrafted --> Published
    Draft --> Scheduled
    AIDrafted --> Scheduled
    Scheduled --> Published
    Published --> Archived
    Archived --> Draft
```

The diagram describes the available type-level states and common transitions. It does not enforce transitions at compile time; validation and authorization belong to the write API or administrative workflow.

### Video Selection

The preferred testimonial source is the YouTube URL when both testimonial and uploaded URLs are present. The uploaded main video is the fallback when a YouTube URL is not available. URL detection is the preferred source-selection mechanism; `video_source_type` remains for backward compatibility.

```mermaid
flowchart TD
    VideoRequest["Video Requested"] --> YoutubePresent{{"YouTube URL Present?"}}
    YoutubePresent -->|"Yes"| YoutubeVideo["Use Testimonial YouTube Video"]
    YoutubePresent -->|"No"| UploadedPresent{{"Uploaded Video Present?"}}
    UploadedPresent -->|"Yes"| UploadedVideo["Use Main Uploaded Video"]
    UploadedPresent -->|"No"| NoVideo["No Testimonial Video"]
    YoutubeVideo --> Poster["Apply Optional Main Thumbnail"]
    UploadedVideo --> Poster
```

## Type Invariants And Consumer Guidance

- A story can be structurally valid while still having null narrative, SEO, or media fields. Consumers must handle incomplete drafts.
- `metrics` is optional and may be null or empty. When present, the business rule limits it to three entries.
- `video_bites` is required on `CaseStudy`, but it is commonly an empty array when no clips exist.
- `quotes` is optional on `CaseStudy`; when supplied, it contains `EntityQuote` values.
- `customer_interview_id` is nullable because a case study can be authored independently of an interview.
- `platforms`, `tags`, and other relation fields are optional because hydration depends on the query or endpoint.
- `main_video_thumbnail` is optional for backward compatibility, while create and update payloads allow null to explicitly remove a stale poster.
- `video_source_type` is deprecated. New consumers should infer the playable source from URLs and use `video_source` for provenance.
- `transcript_words_data` is deliberately excluded from the public contract and should not be added to browser-facing payloads without a security and size review.
- `ids` accepts both numbers and strings to support callers that receive identifiers from URL parameters or serialized query state.
- TypeScript types do not validate the maximum metric count, URL validity, status transitions, or relation consistency at runtime. Those rules must be enforced by the service layer or form validation.

## Integration Scenarios

### Public Case Study Card

A public listing can request a `CaseStudyCardData` projection containing the title, summary, cover image, optional video presentation, one to three metrics, and compact identity data. It does not need transcripts, SEO administration fields, full user profiles, or complete MSP records.

### Administrative Editor

An editor can construct `CreateCaseStudyData` from form state, including narrative content, platform and tag identifiers, publishing status, SEO values, video settings, and optional interview linkage. An edit screen can submit `UpdateCaseStudyData` with only changed fields, using nullable fields to clear stale media or processing output.

### Interview-To-Story Workflow

A `CustomerInterview` can be linked through `customer_interview_id`. Interview-derived transcript, summary, quotes, clips, and highlight-video fields can then be copied or generated onto the case study while preserving the bidirectional `customer_interview` and `case_study` relationship when both records are hydrated.

### Filtered Listing

A listing endpoint can combine `CaseStudyFilters` with platform, tag, status, organization industry, company size, metric presence, free-text search, and offset pagination. The endpoint returns `CaseStudyListResponse`, allowing the consumer to render records and pagination metadata from one response object.

## Maintenance Notes

When extending this module:

1. Preserve nullable fields where drafts or explicit clearing are valid behaviors.
2. Keep card payload requirements small by adding presentation-only fields to `CaseStudyCardData` selectively.
3. Add related types through imports rather than duplicating user, MSP, platform, tag, interview, or video contracts.
4. Treat server-only processing data separately from browser-facing types.
5. Update both the full entity and create/update contracts when a new persisted field must be authored or edited.
6. Document deprecations such as `video_source_type` and prefer the newer source-of-truth field or behavior.
7. Keep status and media semantics consistent with the service that persists the record.

## Summary

Types Case Study is the shared contract layer for customer-story content in OpenFrame. `CaseStudy` combines narrative content, organization context, publishing metadata, platform and tag associations, and increasingly rich testimonial-video processing results. Its companion types separate compact card presentation, write operations, filtering, and list responses so each consumer can depend on the smallest suitable contract while retaining a consistent domain model.
