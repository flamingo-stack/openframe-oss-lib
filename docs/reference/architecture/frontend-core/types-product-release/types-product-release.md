# Types Product Release

The **Types Product Release** module defines the TypeScript contracts used to model, create, filter, list, and publish product releases in OpenFrame's frontend library. It is a data-contract module rather than a rendering or persistence layer: it describes the shape of release content and its related media, links, tasks, authors, platforms, tags, transcripts, and analytics.

The module is implemented in [`openframe-frontend-core/src/types/product-release.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/product-release.ts) and is published as part of `@flamingo-stack/openframe-frontend-core`.

## Purpose and Scope

Types Product Release provides a shared vocabulary for the complete release lifecycle:

- **Authoring** through `CreateProductReleaseData` and `UpdateProductReleaseData`.
- **Presentation** through `ProductRelease`, `ChangelogEntry`, media, video, and external-link contracts.
- **Discovery** through `ProductReleaseFilters` and `ProductReleaseListResponse`.
- **Release classification** through release types, release statuses, changelog categories, and semantic-version validation.
- **Content enrichment** through authors, platforms, tags, synchronization metadata, video transcription, and AI-generated summaries.
- **Publishing administration** through draft, published, and archived states plus optional HubSpot email metadata.

The module does not fetch data, validate forms at runtime, render release pages, or persist records. Those responsibilities belong to consuming application and service layers.

## Architectural Position

Types Product Release sits at the boundary between product-release data services and frontend experiences. It imports shared contracts from adjacent type domains and exposes one normalized model for both administrative workflows and public release pages.

```mermaid
flowchart LR
    SharedTypes["Shared Type Domains"] --> ProductRelease["Types Product Release"]
    ProductRelease --> Admin["Release Administration"]
    ProductRelease --> PublicPages["Release Listing and Detail Pages"]
    ProductRelease --> Marketing["Marketing and HubSpot Workflows"]
    ProductRelease --> Media["Video and Media Experiences"]
    ProductRelease --> Sync["Data Synchronization Indicators"]
```

The imported domains are:

| Domain | Imported contracts | Role in a release |
| --- | --- | --- |
| Blog types | `BlogTag`, `TagAssoc` | Shared tag records and flattened tag associations |
| Data synchronization | `DataSync` | Optional provenance or synchronization information on list responses |
| Entity authors | `EntityAuthor` | Hydrated author information for release detail and list views |
| Platforms | `PlatformRecord` | Product or platform associations and featured-platform metadata |
| Video processing | `VideoTeaser`, `TranscriptWord`, `SpeakerMapping` | Extracted video bites, word-level transcripts, and speaker attribution |

## Core Data Model

`ProductRelease` is the canonical read model. It combines required release identity and publishing fields with optional relationships and media-processing fields.

```mermaid
classDiagram
    class ProductRelease {
        +number id
        +string title
        +string slug
        +string version
        +string summary
        +string content
        +ReleaseType release_type
        +ReleaseStatus release_status
        +string release_date
        +ChangelogEntry[] features_added
        +ChangelogEntry[] bugs_fixed
        +ChangelogEntry[] improvements
        +ChangelogEntry[] breaking_changes
        +string status
        +number view_count
        +number download_count
    }
    class ChangelogEntry {
        +string title
        +string description
        +string visibility
        +string tag
    }
    class ReleaseMedia {
        +number id
        +number release_id
        +string media_type
        +string media_url
        +number display_order
    }
    class ProductReleaseGitHubLink {
        +number id
        +number release_id
        +string github_release_url
    }
    class KnowledgeBaseLink {
        +number id
        +number release_id
        +string kb_article_path
    }
    class ClickUpRoadmapTask {
        +number id
        +number release_id
        +string clickup_task_id
    }
    class ClickUpDeliveryTask {
        +number id
        +number release_id
        +string clickup_task_id
    }
    ProductRelease "1" --> "0..*" ChangelogEntry : categorizes
    ProductRelease "1" --> "0..*" ReleaseMedia : presents
    ProductRelease "1" --> "0..*" ProductReleaseGitHubLink : references
    ProductRelease "1" --> "0..*" KnowledgeBaseLink : documents
    ProductRelease "1" --> "0..*" ClickUpRoadmapTask : plans
    ProductRelease "1" --> "0..*" ClickUpDeliveryTask : delivers
```

### Release Identity and Content

The identity fields are:

- `id`: Numeric release identifier.
- `title`: Human-readable release title.
- `slug`: URL-friendly release identifier.
- `url`: Optional absolute URL returned by the server.
- `version`: Release version, normally validated against `SEMVER_REGEX`.
- `summary`: Short release description, nullable in persisted records.
- `content`: Long-form release content, nullable in persisted records.
- `release_date`: Release date represented as a string.

The `url` field is explicitly documented as server-generated and absolute. Consumers should use it when available instead of reconstructing a detail URL.

### Release Type and Status

`release_type` describes the nature of a release:

| Value | Intended meaning | Default presentation color |
| --- | --- | --- |
| `major` | Breaking changes or new architecture | Red |
| `minor` | New backward-compatible features | Blue |
| `patch` | Bug fixes | Green |
| `beta` | Pre-release testing version | Yellow |
| `alpha` | Early testing version | Orange |

`release_status` describes the support or maturity state:

| Value | Intended meaning | Default presentation color |
| --- | --- | --- |
| `alpha` | Early development and unstable | Orange |
| `beta` | Feature complete and under testing | Yellow |
| `stable` | Production ready | Green |
| `deprecated` | No longer supported | Gray |

These are independent dimensions. For example, a `minor` release can have a `beta` status while it is being tested.

### Changelog Entries

`ChangelogEntry` is reused by four arrays on `ProductRelease`:

- `features_added`
- `bugs_fixed`
- `improvements`
- `breaking_changes`

Each entry requires a `title` and may include a `description`. The optional `visibility` field supports `public` and `internal` entries for shared content workflows. The optional `tag` field supports manager-defined classifications such as ownership, priority, or severity. Product releases generally render publicly and do not require these optional fields, preserving compatibility with existing release data.

The `changelogLabels` constant maps the four storage keys to presentation labels:

| Key | Label |
| --- | --- |
| `features_added` | Features Added |
| `bugs_fixed` | Bugs Fixed |
| `improvements` | Improvements |
| `breaking_changes` | Breaking Changes |

## Related Records and Ordering

The module models release relationships as one-to-many arrays. Related records carry their parent `release_id` and an optional `display_order`, allowing consumers to preserve editorial ordering without assuming that array order alone is authoritative.

### Media

`ReleaseMedia` supports four media types:

- `image`
- `video`
- `screenshot`
- `demo`

Each record includes a URL, optional title and description, timestamps, creator identity, and nullable display order. `ProductRelease.featured_image` remains separate for hero presentation.

### GitHub Releases

`ProductReleaseGitHubLink` stores a full GitHub release URL and its ordering metadata. It is a relationship record, not a complete GitHub API response. The `GitHubRelease` interface is the richer wizard-oriented shape returned when selecting or importing a GitHub release. It includes tag, name, body, publication time, HTML URL, and prerelease or draft flags.

### Knowledge-Base Links

`KnowledgeBaseLink` stores a relative knowledge-base article path. The path is intentionally not modeled as a fully resolved URL, allowing the host application to resolve it according to its own documentation routing rules.

### ClickUp Tasks

`ClickUpRoadmapTask` and `ClickUpDeliveryTask` both store only a ClickUp task identifier plus relationship and ordering metadata. The comments in the source distinguish roadmap-folder details from delivery-list details; task details are resolved by the corresponding consuming workflow.

## Video and AI-Enrichment Model

Product releases can contain both source video information and derived processing results:

- `youtube_url` supports an embeddable public video.
- `main_video_url` identifies the primary processing input.
- `main_video_thumbnail` and `highlight_video_thumbnail` support preview rendering.
- `transcript` stores the source or generated transcript text.
- `transcript_words_data` optionally stores word-level timing data.
- `srt_content` and `highlight_srt_content` store subtitle content.
- `ai_transcript_formatted` optionally stores a formatted transcript.
- `speaker_mapping` optionally maps speakers in processed content.
- `video_summary` stores an AI-generated video summary.
- `video_bites` stores extracted `VideoTeaser` clips.
- `highlight_video_url` identifies a generated or manually supplied highlight video.
- `highlight_video_duration_ms` stores highlight duration in milliseconds.
- `highlight_video_source` distinguishes `manual` from `ai_generated` output.
- `ai_confidence_transcript` measures transcript confidence.
- `ai_confidence_video_summary` measures confidence in the video-derived summary.
- `ai_confidence_summary` measures confidence in the broader release-content summary.

The distinction between video summary confidence and entity summary confidence is important: one applies to transcription-driven video output, while the other applies to generated release content more generally.

```mermaid
flowchart TD
    SourceVideo["Main Video and YouTube URL"] --> Transcript["Transcript and Subtitle Data"]
    Transcript --> WordData["Word Timing and Speaker Mapping"]
    Transcript --> VideoSummary["AI Video Summary"]
    SourceVideo --> Highlight["Highlight Video"]
    SourceVideo --> Bites["Video Teasers"]
    VideoSummary --> ReleaseContent["Product Release Presentation"]
    Highlight --> ReleaseContent
    Bites --> ReleaseContent
```

## Authoring and Update Contracts

`CreateProductReleaseData` represents the input needed to create a release. Compared with the read model, it:

- Requires `title`, `slug`, `version`, release classification, release date, status, `author_id`, `platforms`, and `tags`.
- Makes most descriptive, media, link, and AI fields optional.
- Accepts relationship inputs without database IDs. For example, GitHub links contain URLs and ClickUp relationships contain task IDs.
- Uses platform IDs as a string array and tag IDs as a numeric array.
- Separates `featured_platform` from the full `platforms` array.
- Allows nullable subtitle and highlight-video fields so an editor can explicitly clear them.

`UpdateProductReleaseData` is defined as `Partial<CreateProductReleaseData>`. This makes every creation field optional for patch-style updates while preserving the same field types and literal unions.

```mermaid
flowchart LR
    Editor["Release Editor"] --> CreateInput["CreateProductReleaseData"]
    CreateInput --> Service["Release Service"]
    Service --> Stored["Persisted ProductRelease"]
    Stored --> UpdateInput["UpdateProductReleaseData"]
    UpdateInput --> Service
```

## Filtering and List Responses

`ProductReleaseFilters` defines the query vocabulary for list pages and administrative search:

- `platform`: A platform identifier or `all`.
- `tags`: One or more tag identifiers.
- `version`: Version-specific filtering.
- `release_type`: One or more release-type filters.
- `release_status`: One or more maturity-status filters.
- `has_breaking_changes`: Whether the release has breaking-change entries.
- `search`: Free-text search input.
- `featured`: Featured-release filtering.
- `status`: Publishing-state filtering.
- `limit` and `offset`: Pagination controls.
- `ids`: Numeric or string release identifiers.

`ProductReleaseListResponse` returns the release array as `data`, the total or matching count as `count`, and optional `sync` metadata. The `sync` field allows a host to explain where list data was mirrored from without making synchronization mandatory.

`PRODUCT_RELEASES_PAGE_SIZE` is the shared default page size and is set to **5**. A host that does not provide an `itemsPerPage` value can use this constant to keep server and client pagination behavior aligned.

## Publishing and SEO Metadata

Publishing-related fields on `ProductRelease` include:

- `status`: `draft`, `published`, or `archived`.
- `published_at`: Nullable publication timestamp.
- `author_id`: Nullable persisted author identifier.
- `author`: Optional hydrated `EntityAuthor` object.
- `hubspot_email_id`: Optional persisted HubSpot email identifier.
- `hubspot_email_url`: Optional computed HubSpot URL.

The source comments clarify that `hubspot_email_url` is computed by an administrative route and is not persisted. Consumers should therefore treat it as a response convenience rather than a durable field.

SEO fields include `seo_title`, `seo_description`, `seo_keywords`, and `og_image_url`. They are nullable on the read model and optional in creation input, allowing the host to fall back to release content when SEO-specific values are absent.

## Semantic Versioning

`SEMVER_REGEX` accepts a three-part numeric version with optional prerelease and build metadata:

- Required core: `major.minor.patch`.
- Optional prerelease: a hyphen followed by alphanumeric, dot, or hyphen characters.
- Optional build metadata: a plus sign followed by alphanumeric, dot, or hyphen characters.

Examples accepted by the pattern include:

```text
1.2.3
2.0.0-beta.1
3.4.5+build.2025
1.0.0-rc.1+sha.abc123
```

The regular expression is a type-module utility, not a complete semantic-versioning parser. Consumers needing stricter SemVer rules should add domain validation rather than assuming the regular expression covers every specification nuance.

## Typical Release Lifecycle

```mermaid
sequenceDiagram
    participant Editor
    participant Form
    participant Service
    participant List
    participant Visitor
    Editor->>Form: Enter release metadata and changelog
    Form->>Form: Validate version and required fields
    Form->>Service: Submit CreateProductReleaseData
    Service-->>Form: Return ProductRelease
    Service-->>List: Make release available by status
    Editor->>Service: Add media, links, tasks, or video results
    Service-->>List: Return ProductReleaseListResponse
    Visitor->>List: Apply ProductReleaseFilters
    List-->>Visitor: Render release summaries and content
```

## Compatibility and Consumer Guidance

- Treat optional relationship arrays as absent as well as empty. They may only be hydrated by detail or administrative endpoints.
- Treat nullable strings as deliberate absence, not as empty content.
- Use `release_type` and `release_status` independently when presenting badges or filtering.
- Preserve `display_order` when editing related media and links; `null` means no explicit editorial order.
- Do not assume `author` is present just because `author_id` is set. The author object is hydrated only by selected data-access paths.
- Prefer the server-provided `url` when present because it is already absolute.
- Use `PRODUCT_RELEASES_PAGE_SIZE` when the host has no explicit list-page size.
- Keep `ProductReleaseGitHubLink` distinct from `GitHubRelease`: one is a persisted relationship, the other is a GitHub release selection/import shape.
- Treat AI confidence values as nullable signals. A missing value does not imply zero confidence.
- Keep public and internal changelog visibility handling at the consumer boundary; the type permits both values but does not enforce rendering policy.

## Summary

Types Product Release is the shared contract layer for release content across creation, administration, public discovery, marketing, media processing, and analytics. Its central `ProductRelease` model is intentionally broad: it supports a simple changelog release while also accommodating external references, platform and tag associations, video-derived content, AI confidence metadata, SEO fields, and publishing integrations. The accompanying input, filter, response, option, and validation definitions let consuming applications implement consistent release workflows without duplicating domain shapes.