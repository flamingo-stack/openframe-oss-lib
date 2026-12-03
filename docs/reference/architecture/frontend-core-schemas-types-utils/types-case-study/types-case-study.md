# Types Case Study

The Types Case Study module defines the TypeScript contracts for customer case studies in the OpenFrame frontend core library. It describes the persisted story, its publication lifecycle, associated MSP and platform data, testimonial video processing, SEO metadata, analytics, and the request and response shapes used by case-study management surfaces.

The module is located in `openframe-frontend-core/src/types/case-study.ts`. It is a type-only boundary: it does not fetch data, validate payloads at runtime, or implement persistence. Instead, it gives UI components, API clients, administrative forms, and content presentation code a shared vocabulary for case-study data.

## Module Role

A case study combines several content domains:

- **Story content**: title, summary, challenge, solution, and results.
- **Customer identity**: an OpenMSP user, the user’s MSP profile, and optionally an article author.
- **Platform taxonomy**: related platforms and platform association records.
- **Tag taxonomy**: blog-compatible tags and normalized tag associations.
- **Video content**: testimonial URLs, uploaded videos, thumbnails, generated clips, transcripts, captions, summaries, quotes, and highlights.
- **Publishing**: draft, AI-drafted, published, scheduled, and archived states.
- **Discovery and presentation**: SEO fields, Open Graph imagery, metrics, featured filtering, and view counts.

The module therefore sits at the intersection of content management, customer-interview media processing, taxonomy, and frontend presentation.

## Architecture Overview

The central `CaseStudy` contract is intentionally relational. Most related records are optional because list views, cards, and detail pages receive different projections of the same story.

```mermaid
flowchart LR
    CaseStudy["Case Study"] --> Story["Story Content"]
    CaseStudy --> Identity["User And MSP Identity"]
    CaseStudy --> Taxonomy["Platforms And Tags"]
    CaseStudy --> Video["Testimonial And Video Processing"]
    CaseStudy --> Publishing["Publishing And SEO"]
    CaseStudy --> Analytics["Analytics"]
    Video --> Interview["Customer Interview"]
    Identity --> MspProfile["MSP Profile"]
    Taxonomy --> PlatformRecord["Platform Records"]
    Taxonomy --> TagRecord["Blog Tags And Associations"]
```

### Type Relationships

The primary entity and its write and read projections have distinct responsibilities:

```mermaid
classDiagram
    class CaseStudy {
        +number id
        +string title
        +string slug
        +string summary
        +CaseStudyMetric[] metrics
        +CaseStudyStatus status
        +number view_count
    }
    class CaseStudyMetric {
        +string value
        +string label
    }
    class CaseStudyCardData {
        +number id
        +string title
        +string summary
        +string featured_image
        +UserCardIdentity user
        +MspCardIdentity msp
    }
    class CreateCaseStudyData {
        +string title
        +string slug
        +CaseStudyStatus status
        +string[] platforms
        +number[] tags
    }
    class UpdateCaseStudyData {
        +Partial CreateCaseStudyData
    }
    class CaseStudyFilters {
        +string platform
        +string[] tags
        +string industry
        +string company_size
        +boolean featured
        +boolean withMetrics
        +number limit
        +number offset
    }
    class CaseStudyListResponse {
        +CaseStudy[] data
        +number count
    }

    CaseStudy "1" *-- "0..3" CaseStudyMetric
    CaseStudyCardData ..> CaseStudy : projection of
    CreateCaseStudyData ..> CaseStudy : write shape for
    UpdateCaseStudyData ..> CreateCaseStudyData : partial form
    CaseStudyFilters ..> CaseStudy : query constraints
    CaseStudyListResponse "1" o-- "many" CaseStudy
```

The diagram uses conceptual names for the status union and nested card identities. The source represents these with TypeScript string unions and `Pick` or `Partial<Pick<...>>` compositions rather than separate runtime classes.

## Core Contracts

### Case Study Metric

`CaseStudyMetric` represents one headline number displayed with a story. It contains:

| Field | Type | Meaning |
| --- | --- | --- |
| `value` | `string` | The formatted number or phrase, such as `50%`. |
| `label` | `string` | The explanation paired with the value, such as `of routine tasks automated`. |

A case study may carry at most three headline metrics. The full story can display all of them, while a card can use the first metric. `null` or an empty list means that the story has no headline metrics.

### Case Study

`CaseStudy` is the complete read model. Its required fields cover the stored identity, story, media, publishing state, timestamps, and analytics. Its optional relation fields allow callers to request richer joined data without forcing every list query to populate every relationship.

#### Identity And Story Fields

| Field | Type | Notes |
| --- | --- | --- |
| `id` | `number` | Numeric case-study identifier. |
| `title` | `string` | Display title. |
| `slug` | `string` | URL-oriented stable identifier. |
| `summary` | `string \| null` | Short description for listings and previews. |
| `featured_image` | `string \| null` | Primary cover image URL. |
| `user_id` | `string \| null` | OpenMSP user UUID that owns the story. The MSP is resolved through the user’s `msp_id`. |
| `challenge` | `string \| null` | Customer problem or starting state. |
| `solution` | `string \| null` | Approach or product-assisted intervention. |
| `results` | `string \| null` | Outcomes and narrative evidence. |
| `metrics` | `CaseStudyMetric[] \| null` | Optional headline metrics, limited to three by the module contract. |

Company, industry, and testimonial profile information is associated with the MSP rather than duplicated as primary case-study fields. Consumers should use the populated `msp` relation when that data is present.

#### Video And Media Fields

The model supports both manually supplied testimonial media and an AI-assisted video-processing pipeline.

| Field | Type | Purpose |
| --- | --- | --- |
| `testimonial_video_url` | `string \| null` | Preferred YouTube testimonial URL when both video sources exist. |
| `main_video_url` | `string \| null` | Uploaded testimonial video URL used as a fallback. |
| `main_video_thumbnail` | `string \| null` | Optional manual poster image for the main testimonial video. |
| `video_source_type` | `'youtube' \| 'uploaded' \| null` | Deprecated source indicator. URL detection is preferred. |
| `video_source` | `'manual' \| 'ai_generated' \| null` | Indicates whether the video was supplied manually or generated from an interview. |
| `video_bites` | `VideoTeaser[]` | Short clips sourced from interviews or added manually. |
| `customer_interview_id` | `number \| null` | Linked customer interview identifier. |
| `transcript` | `string \| null` | Processed transcript. |
| `srt_content` | `string \| null` | Full captions in SRT format. |
| `highlight_srt_content` | `string \| null` | Captions for the highlight video. |
| `video_summary` | `string \| null` | Generated or curated summary. |
| `quotes` | `EntityQuote[]` | Short customer quotes, used by the landing hero marquee. |
| `custom_instructions` | `string \| null` | Processing instructions for video generation or enrichment. |
| `config` | `Record<string, unknown> \| null` | Clip and highlight processing configuration. |
| `highlight_video_url` | `string \| null` | URL for the generated or manually supplied highlight. |
| `highlight_video_thumbnail` | `string \| null` | Poster image for the highlight video. |
| `highlight_video_source` | `'manual' \| 'ai_generated' \| null` | Origin of the highlight video. |
| `highlight_video_duration_ms` | `number \| null` | Highlight duration in milliseconds. |

The server-only `transcript_words_data` field is intentionally excluded from the public frontend type.

#### SEO, Publishing, And Analytics Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `seo_title` | `string \| null` | Search-result title override. |
| `seo_description` | `string \| null` | Search-result description override. |
| `seo_keywords` | `string \| null` | Keyword metadata. |
| `og_image_url` | `string \| null` | Open Graph preview image. |
| `status` | `'draft' \| 'ai_drafted' \| 'published' \| 'scheduled' \| 'archived'` | Publication lifecycle state. |
| `published_at` | `string \| null` | Publication or scheduled publication timestamp. |
| `author_id` | `string \| null` | User identifier for the article author. |
| `created_at` | `string` | Creation timestamp. |
| `updated_at` | `string` | Last update timestamp. |
| `view_count` | `number` | Aggregate view count. |

#### Populated Relations

All relation fields are optional because they depend on the API query or hydration stage:

- `platforms?: PlatformRecord[]` contains platform records associated with the story.
- `tags?: BlogTag[]` contains blog-compatible tag records.
- `user?: UserProfile` contains the owning OpenMSP user and its MSP reference.
- `msp?: MSP` contains company, industry, company-size, and testimonial profile data.
- `author?: UserProfile` contains the article author.
- `customer_interview?: CustomerInterview` contains the linked interview.
- `case_study_platforms?: EntityPlatformAssoc[]` contains the flat platform-association records.
- `case_study_tags?: TagAssoc[]` contains the normalized tag-association shape hydrated by entity-tag utilities.

## Presentation And Write Shapes

### Case Study Card Data

`CaseStudyCardData` is a deliberately smaller projection for cards and lightweight surfaces such as menus. It requires only the identity and primary story preview fields:

- `id`
- `title`
- `summary`
- `featured_image`

Video URLs, thumbnails, bites, and metrics are optional card extensions. User and MSP data are also narrowed to presentation fields: user name, job title, optional avatar, MSP name, and MSP icon. This keeps card payloads smaller while allowing a card to identify whose story it presents.

A full `CaseStudy` structurally satisfies the card’s required fields, but the reverse is not true. Consumers should not treat card data as a complete detail-page model.

### Create Case Study Data

`CreateCaseStudyData` describes the administrative write payload. Required fields are:

- `title`
- `slug`
- `status`
- `author_id`
- `platforms`
- `tags`

Most story, media, SEO, and publishing timestamps are optional so forms can submit only the values the user supplied. The `platforms` field contains platform IDs as strings, while `tags` contains numeric tag IDs.

Metrics use a special clearing convention: `null` or an empty array clears existing headline metrics. The same convention applies to nullable media-processing fields when an administrator explicitly removes a value.

### Update Case Study Data

The source defines `UpdateCaseStudyData` as a partial version of `CreateCaseStudyData`. This supports incremental edits from administrative forms. Because it is partial, an omitted field means “leave unchanged,” while an explicitly supplied `null` can mean “clear this value” for fields that permit `null`.

## Filtering And Listing

### Case Study Filters

`CaseStudyFilters` describes list and search constraints:

| Filter | Type | Behavior |
| --- | --- | --- |
| `platform` | `string \| 'all'` | Restricts stories to a platform, or disables platform filtering with `all`. |
| `tags` | `string[]` | Restricts results to selected tags. |
| `industry` | `string` | Filters by industry from the MSP profile. |
| `company_size` | `string` | Filters by company size from the MSP profile. |
| `search` | `string` | Text search input. |
| `featured` | `boolean` | Requests featured stories. |
| `withMetrics` | `boolean` | Requests only stories with at least one headline metric. |
| `status` | `string` | Publication-state filter. |
| `limit` | `number` | Maximum result count. |
| `offset` | `number` | Pagination offset. |
| `ids` | `(number \| string)[]` | Restricts results to specific identifiers. |

The filter type intentionally permits a string `status` rather than repeating the status union. This allows API-facing filters to represent server-supported or future states without changing the client contract immediately.

### Case Study List Response

`CaseStudyListResponse` wraps list results in two fields:

- `data: CaseStudy[]` contains the returned stories.
- `count: number` contains the total count used for pagination and result summaries.

The response uses full `CaseStudy` entries rather than card projections, so callers should still request or transform only the fields needed for high-volume list views.

## Data Flow

The typical frontend flow begins with filter state, retrieves a list response, narrows the result for a card or detail view, and submits partial changes through the write shape.

```mermaid
flowchart TD
    FilterState["Case Study Filters"] --> ListRequest["List Request"]
    ListRequest --> ListResponse["Case Study List Response"]
    ListResponse --> CaseStudyRows["Case Study Records"]
    CaseStudyRows --> CardProjection["Case Study Card Data"]
    CaseStudyRows --> DetailView["Case Study Detail View"]
    DetailView --> EditForm["Create Or Update Form"]
    EditForm --> WritePayload["Create Or Update Data"]
    WritePayload --> StoredRecord["Persisted Case Study"]
    StoredRecord --> ListRequest
```

### Relationship Hydration Flow

A case-study record can be progressively enriched. The base record identifies the owning user and related IDs; joins or hydration utilities provide the MSP, platform, tag, author, and interview objects.

```mermaid
sequenceDiagram
    participant Surface as Case Study Surface
    participant Client as API Client
    participant Store as Case Study Store
    participant Relations as Relation Hydration
    Surface->>Client: Request stories with filters
    Client->>Store: Fetch base case study records
    Store-->>Client: Return records and count
    Client->>Relations: Hydrate user, MSP, platforms, tags, and interview
    Relations-->>Client: Return optional populated relations
    Client-->>Surface: Render card or detail projection
```

## Video Processing Lifecycle

The video fields support multiple content paths:

1. A manually entered YouTube URL can be preferred for playback.
2. An uploaded main video can act as a fallback when no YouTube URL exists.
3. A customer interview can provide the source for AI-generated video bites or highlights.
4. Processing can add transcripts, SRT captions, summaries, quotes, and highlight metadata.
5. The frontend can display the resulting media without receiving server-only transcript word data.

```mermaid
flowchart TD
    SourceChoice{{"Video Source Available?"}}
    SourceChoice -->|"YouTube URL"| YoutubeVideo["YouTube Testimonial"]
    SourceChoice -->|"Uploaded URL"| UploadedVideo["Uploaded Testimonial"]
    SourceChoice -->|"Customer Interview"| InterviewVideo["Interview Processing"]
    InterviewVideo --> Transcript["Transcript And Captions"]
    InterviewVideo --> GeneratedBites["Generated Video Bites"]
    InterviewVideo --> Highlight["Highlight Video"]
    YoutubeVideo --> Playback["Frontend Playback"]
    UploadedVideo --> Playback
    Highlight --> Playback
    GeneratedBites --> Playback
    Transcript --> StoryEnhancement["Story Enhancement"]
```

`video_source_type` remains available for backward compatibility but is deprecated. New consumers should infer the effective source from URL values and use `video_source` to distinguish manual from AI-generated content where needed.

## Publication State Model

The `status` field communicates editorial state rather than transport state. A consumer should use it together with `published_at` and the current time when deciding whether a story is publicly visible.

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> AiDrafted
    AiDrafted --> Draft
    Draft --> Scheduled
    AiDrafted --> Scheduled
    Scheduled --> Published
    Draft --> Published
    Published --> Archived
    Archived --> Draft
```

The state diagram represents the intended editorial flow. The type itself does not enforce transition rules, publication timestamps, or authorization; those concerns belong to the service and UI layers that consume the contract.

## Integration Boundaries

The module imports shared types from adjacent frontend domains:

- Blog types provide `BlogTag` and `TagAssoc` for taxonomy compatibility.
- Customer-interview types provide the linked `CustomerInterview` relation.
- Entity-platform types provide `EntityPlatformAssoc`.
- Platform types provide `PlatformRecord`.
- Stack types provide `MSP` profile information.
- User types provide `UserProfile` for owners and authors.
- Video-processing types provide `VideoTeaser` and `EntityQuote`.

These imports are type-only, so they establish compile-time relationships without adding runtime module work. The case-study module remains focused on the case-study contract while reusing shared domain definitions.

## Consumer Guidance

### For List And Card Surfaces

- Prefer `CaseStudyCardData` when the surface needs only a preview.
- Use `summary` and `featured_image` as the stable preview fields.
- Treat user and MSP relations as optional because lightweight endpoints may omit them.
- Render the first metric only when `metrics` is present and non-empty.

### For Detail Surfaces

- Use `CaseStudy` and check nullable story fields before rendering sections.
- Prefer `testimonial_video_url` when available, then fall back to `main_video_url` according to product playback rules.
- Check thumbnail fields independently; a video URL does not guarantee a poster image.
- Treat `customer_interview` as optional even when `customer_interview_id` is populated, because the relation may not have been hydrated.

### For Administrative Forms

- Use `CreateCaseStudyData` for complete create submissions.
- Use `UpdateCaseStudyData` for patch-style edits.
- Send `null` explicitly when a nullable field must be cleared.
- Keep platform IDs as strings and tag IDs as numbers to match the write contract.
- Restrict headline metrics to three entries before submission.
- Do not expose or expect `transcript_words_data` in browser-facing payloads.

### For Search And Pagination

- Keep filter state in `CaseStudyFilters` so platform, tag, MSP-profile, metric, and status constraints remain consistent.
- Use `limit` and `offset` with `count` from `CaseStudyListResponse` to build pagination controls.
- Use `ids` for targeted refreshes or selection-based queries.

## Example Type Usage

The following example illustrates the intended separation between a full read model, a compact card projection, and a partial update payload.

```typescript
const story: CaseStudy = {
  id: 42,
  title: 'Automating Routine MSP Operations',
  slug: 'automating-routine-msp-operations',
  summary: 'A customer story about reducing repetitive work.',
  featured_image: null,
  user_id: 'user-uuid',
  challenge: 'Routine work consumed technician time.',
  solution: 'The team introduced automated workflows.',
  results: 'Technicians focused on higher-value support.',
  metrics: [{ value: '50%', label: 'of routine tasks automated' }],
  testimonial_video_url: null,
  main_video_url: 'https://media.example.test/testimonial.mp4',
  main_video_thumbnail: null,
  video_source_type: 'uploaded',
  video_source: 'manual',
  video_bites: [],
  customer_interview_id: null,
  seo_title: null,
  seo_description: null,
  seo_keywords: null,
  og_image_url: null,
  status: 'published',
  published_at: '2026-01-15T10:00:00Z',
  author_id: 'author-uuid',
  created_at: '2026-01-10T10:00:00Z',
  updated_at: '2026-01-15T10:00:00Z',
  view_count: 120,
};

const card: CaseStudyCardData = {
  id: story.id,
  title: story.title,
  summary: story.summary,
  featured_image: story.featured_image,
  metrics: story.metrics,
};

const update: UpdateCaseStudyData = {
  summary: 'Updated customer story summary.',
  metrics: null,
};
```

The example uses a placeholder media URL to demonstrate shape only. It is not an endorsed endpoint or production asset.

## Design Considerations

### Nullable Versus Optional Fields

Nullable fields model values that exist in the record but may be empty. Optional fields model values that may not be included in a response or request. This distinction is important for updates: omission generally preserves an existing value, while an explicit `null` can clear it.

### Full Model Versus Projection

`CaseStudy` is suitable for detail and domain-level operations. `CaseStudyCardData` is a payload optimization and presentation contract. Keeping the projection narrow reduces coupling between card components and the full editorial model.

### Compatibility With Existing Consumers

Several optional video fields and the deprecated `video_source_type` are retained for compatibility with existing literal constructions and external library consumers. New code should follow the newer URL-detection and `video_source` conventions without assuming older fields can be removed immediately.

### Runtime Validation

These interfaces and type aliases are erased at runtime. API boundaries should still validate untrusted payloads, enforce metric limits, authorize status changes, and verify that platform and tag identifiers are valid. The module documents the expected shape but does not provide those runtime guarantees.

## Summary

The Types Case Study module is the shared frontend contract for a rich customer-story entity. Its central `CaseStudy` model connects narrative content, MSP identity, taxonomy, video processing, SEO, editorial state, and analytics. Narrow card projections, explicit create and update payloads, filter contracts, and list responses let each frontend surface consume the appropriate level of detail while preserving consistent relationships across the OpenFrame content system.
