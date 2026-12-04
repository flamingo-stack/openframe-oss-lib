# Types Product Release

The Types Product Release module defines the shared TypeScript contracts and release metadata used by the OpenFrame frontend for product-release authoring, presentation, filtering, publishing, and enrichment. It is a type-only domain boundary: it describes release records, related content, media, video-processing results, external integrations, and list-query behavior without implementing persistence or transport.

The module is located at `openframe-frontend-core/src/types/product-release.ts` and is part of the frontend schemas, types, and utilities area of OpenFrame OSS Library.

## Purpose And Scope

Types Product Release standardizes the shape of a product release across administrative forms, public release pages, list views, content-generation workflows, and integration wizards. Its contracts cover five closely related concerns:

- Release identity, lifecycle, versioning, and publishing metadata.
- Structured changelog entries and external relationship records.
- Video, transcript, highlight, and AI-enrichment data.
- Platform and tag associations used for content organization and URL composition.
- Creation, update, filtering, and paginated list responses.

The module does not define API endpoints, database queries, validation handlers, or UI components. Consumers are responsible for enforcing authorization, validating input, resolving related records, and deciding how optional fields are rendered.

## Architectural Position

Types Product Release sits beside other frontend domain types and composes several shared contracts. The primary release aggregate owns scalar metadata and optional relationship collections. Shared types provide author, platform, tag, synchronization, and video-processing vocabulary.

```mermaid
flowchart LR
    ProductRelease["Product Release Aggregate"] --> Changelog["Changelog Entries"]
    ProductRelease --> Relations["External And Content Relations"]
    ProductRelease --> Video["Video And Transcript Data"]
    ProductRelease --> Organization["Platform And Tag Associations"]
    ProductRelease --> Author["Entity Author"]
    ProductRelease --> Platform["Platform Record"]
    ProductRelease --> Tags["Blog Tag And Tag Association"]
    ProductReleaseList["Product Release List Response"] --> DataSync["Data Sync"]
    ProductReleaseList --> ProductRelease
```

### Source-Level Dependencies

The source file imports the following shared contracts:

| Imported Contract | Role In Types Product Release |
| --- | --- |
| `BlogTag` | Represents hydrated blog-style tags attached to a release. |
| `TagAssoc` | Represents the flat unified tag-association shape. |
| `DataSync` | Describes where a release list was mirrored from and its synchronization metadata. |
| `EntityAuthor` | Represents the hydrated release author. |
| `PlatformRecord` | Represents hydrated platform records associated with a release. |
| `VideoTeaser` | Represents extracted video bites or teaser clips. |
| `TranscriptWord` | Represents word-level transcript data. |
| `SpeakerMapping` | Represents speaker attribution for AI-processed transcripts. |

These imports are type-only, so they affect compile-time contracts rather than JavaScript runtime behavior.

## Domain Model

`ProductRelease` is the central read model. It combines required release identity and lifecycle fields with optional hydrated relations and nullable editorial or enrichment fields.

```mermaid
flowchart TD
    Release["Product Release"] --> Identity["Identity And Version"]
    Release --> Lifecycle["Type, Status, And Date"]
    Release --> ChangelogData["Four Changelog Collections"]
    Release --> Related["GitHub, Knowledge Base, ClickUp, And Media"]
    Release --> Documentation["Documentation And Migration Links"]
    Release --> VideoData["Video, Transcript, And AI Data"]
    Release --> Seo["SEO Metadata"]
    Release --> Publishing["Publishing And Author Metadata"]
    Release --> Analytics["View And Download Counts"]
```

### Identity And Lifecycle

The following fields identify and classify a release:

- `id` is the numeric release identifier.
- `title` is the human-readable title.
- `slug` is the URL-oriented identifier.
- `url` is an optional absolute URL supplied by the server.
- `version` stores the release version.
- `release_date` stores the release date as a string.
- `release_type` classifies the change as `major`, `minor`, `patch`, `beta`, or `alpha`.
- `release_status` describes maturity as `alpha`, `beta`, `stable`, or `deprecated`.
- `status` describes editorial state as `draft`, `published`, or `archived`.
- `published_at` records publication time when available.

`release_type` and `release_status` are intentionally separate. A release can be categorized by the kind of version change while independently reporting its maturity or support state.

### Changelog Entries

`ChangelogEntry` is used by four arrays on a release:

- `features_added`
- `bugs_fixed`
- `improvements`
- `breaking_changes`

Each entry requires a `title` and may include a `description`. It may also include `visibility`, with `public` and `internal` as the supported values, and an optional `tag` for manager-selected classification. The comments in the source indicate that product releases normally render publicly, while the visibility field also supports shared workflows such as investor updates.

```mermaid
flowchart LR
    Release["Product Release"] --> Features["Features Added"]
    Release --> Fixes["Bugs Fixed"]
    Release --> Improvements["Improvements"]
    Release --> Breaking["Breaking Changes"]
    Features --> Entry["Changelog Entry"]
    Fixes --> Entry
    Improvements --> Entry
    Breaking --> Entry
    Entry --> Title["Title"]
    Entry --> Description["Optional Description"]
    Entry --> Visibility["Optional Visibility"]
    Entry --> Tag["Optional Classification Tag"]
```

## Related Records And Integrations

The aggregate models one-to-many records through optional arrays. Optionality allows lightweight reads and existing consumers to use a release without requiring every relation to be hydrated.

| Contract | Key Fields | Meaning |
| --- | --- | --- |
| `ReleaseMedia` | `media_type`, `media_url`, `display_order`, title, description | Ordered images, videos, screenshots, or demos associated with a release. |
| `ProductReleaseGitHubLink` | `github_release_url`, `display_order` | A full GitHub release URL associated with the release. |
| `KnowledgeBaseLink` | `kb_article_path`, `display_order` | A relative knowledge-base article path. |
| `ClickUpRoadmapTask` | `clickup_task_id`, `display_order` | A task identifier resolved from the roadmap context. |
| `ClickUpDeliveryTask` | `clickup_task_id`, `display_order` | A task identifier resolved from the delivery-list context. |

The relationship records carry their own numeric identifier, parent `release_id`, creation timestamp, and ordering metadata where applicable. `display_order` may be `null`, so consumers should define a stable fallback ordering when displaying unsorted relations.

```mermaid
flowchart TD
    Release["Product Release"] --> Media["Release Media"]
    Release --> GitHub["GitHub Release Links"]
    Release --> KnowledgeBase["Knowledge Base Links"]
    Release --> Roadmap["ClickUp Roadmap Tasks"]
    Release --> Delivery["ClickUp Delivery Tasks"]
    Media --> MediaType["Image, Video, Screenshot, Or Demo"]
    GitHub --> GitHubUrl["Full Release URL"]
    KnowledgeBase --> ArticlePath["Relative Article Path"]
    Roadmap --> RoadmapId["Roadmap Task ID"]
    Delivery --> DeliveryId["Delivery Task ID"]
```

## Video And AI Enrichment

The video portion of `ProductRelease` supports both manually supplied media and processing results:

- `youtube_url` supports an embeddable video reference.
- `main_video_url` identifies the source used for processing.
- `transcript` stores the transcript text.
- `transcript_words_data` optionally stores word-level timing or transcript data.
- `srt_content` and `highlight_srt_content` store subtitle content.
- `video_summary` stores an AI-generated summary derived from transcription.
- `video_bites` stores extracted `VideoTeaser` entries.
- `highlight_video_url`, thumbnail, duration, and source describe a generated or manually selected highlight.
- `main_video_thumbnail` stores the main video preview image.
- `ai_transcript_formatted` optionally stores formatted transcript output.
- `speaker_mapping` optionally associates transcript speakers with identities.
- The three confidence fields distinguish transcript confidence, video-summary confidence, and entity-summary confidence.

`highlight_video_source` is constrained to `manual`, `ai_generated`, or `null`. The nullable form is important for releases without a highlight video.

```mermaid
sequenceDiagram
    Editor->>ReleaseForm: Provide video source and release metadata
    ReleaseForm->>ProductRelease: Store main video fields
    ProductRelease->>VideoProcessor: Supply main video URL
    VideoProcessor-->>ProductRelease: Return transcript and confidence
    VideoProcessor-->>ProductRelease: Return summary and video bites
    ProductRelease->>ReleasePage: Expose media and enrichment fields
```

The sequence describes the type boundary rather than an implementation-specific request path. The module supplies the data contracts; another component performs processing and persistence.

## Platform And Tag Associations

A release can expose both hydrated and flattened association forms:

- `platforms?: PlatformRecord[]` contains platform records when the relation has been hydrated.
- `tags?: BlogTag[]` contains blog-compatible tag records.
- `product_release_platforms` contains junction data with `platform_id`, featured state, and ordering. It may also include flattened `name` and `display_name` fields from the joined platform row.
- `product_release_tags?: TagAssoc[]` contains the unified flat tag-association shape.

The `featured_platform` field in `CreateProductReleaseData` identifies the featured platform during creation or update workflows. The read model uses `is_featured` and `featured_order` on junction entries to preserve the association details.

## Authoring And Update Contracts

`CreateProductReleaseData` describes the input needed to create a release. It requires the core identity, lifecycle, publishing, author, platform, and tag fields:

- Required identity: `title`, `slug`, and `version`.
- Required lifecycle: `release_type`, `release_status`, and `release_date`.
- Required publishing state: `status`.
- Required ownership: `author_id`.
- Required organization: `platforms` and `tags`.

Most editorial, relationship, media, documentation, video, SEO, and AI fields are optional. This lets an authoring workflow progressively assemble a release while preserving strongly typed values for supplied fields.

`UpdateProductReleaseData` is a partial version of the creation contract. Every creation field becomes optional for update operations, allowing focused edits without requiring a complete release payload.

```mermaid
flowchart LR
    Create["Create Product Release Data"] --> Required["Required Core Fields"]
    Create --> Optional["Optional Editorial And Enrichment Fields"]
    Create --> Update["Update Product Release Data"]
    Update --> Partial["All Create Fields Optional"]
```

### Input Versus Read Model

The input and read contracts intentionally differ:

- The read model uses database and relation fields such as `id`, timestamps, `release_id`, and hydrated author or platform records.
- The creation model accepts arrays of URLs, paths, task IDs, and media inputs without persisted relation identifiers.
- The creation model uses platform and tag ID arrays, while the read model can expose hydrated records and junction metadata.
- Nullable fields in `ProductRelease` represent stored absence or unavailable enrichment; optional fields in creation data represent values that may not yet be supplied.

## Filtering And List Responses

`ProductReleaseFilters` defines list-query criteria without prescribing a transport protocol. Supported criteria include:

- `platform`: a platform identifier or `all`.
- `tags`: tag identifiers.
- `version`: a version filter.
- `release_type`: one or more release-type values.
- `release_status`: one or more maturity states.
- `has_breaking_changes`: whether breaking-change entries are present.
- `search`: free-text search input.
- `featured`: featured-release selection.
- `status`: editorial status.
- `limit` and `offset`: pagination controls.
- `ids`: a set of numeric or string identifiers.

`ProductReleaseListResponse` returns the matching releases in `data`, the total or reported result count in `count`, and optional `sync` metadata. The `sync` field uses `DataSync` when the host reports where the page was mirrored from; it may also be `null` or absent depending on the response context.

```mermaid
flowchart TD
    Filters["Product Release Filters"] --> Selection["Platform, Tags, Version, Type, Status"]
    Filters --> Search["Search And Breaking-Change Criteria"]
    Filters --> Paging["Limit, Offset, And IDs"]
    Selection --> Query["Release List Query"]
    Search --> Query
    Paging --> Query
    Query --> Response["Product Release List Response"]
    Response --> Items["Product Release Array"]
    Response --> Count["Count"]
    Response --> Sync["Optional Data Sync Metadata"]
```

## Enumerations And Display Metadata

The module exports display-oriented constants alongside its interfaces.

### Release Type Options

`releaseTypeOptions` provides dropdown metadata for the five release types:

| Value | Label | Intended Meaning | Color Token |
| --- | --- | --- | --- |
| `major` | Major Release | Breaking changes or new architecture | `red` |
| `minor` | Minor Release | New backward-compatible features | `blue` |
| `patch` | Patch Release | Bug fixes | `green` |
| `beta` | Beta Release | Pre-release testing | `yellow` |
| `alpha` | Alpha Release | Early testing | `orange` |

### Release Status Options

`releaseStatusOptions` provides labels and descriptions for maturity states:

| Value | Label | Intended Meaning | Color Token |
| --- | --- | --- | --- |
| `alpha` | Alpha | Early and unstable development | `orange` |
| `beta` | Beta | Feature-complete testing | `yellow` |
| `stable` | Stable | Production ready | `green` |
| `deprecated` | Deprecated | No longer supported | `gray` |

### Changelog Labels

`changelogLabels` maps the four changelog property names to display labels: Features Added, Bugs Fixed, Improvements, and Breaking Changes. Consumers can use this mapping to render consistent section headings without duplicating wording.

## Version Validation

`SEMVER_REGEX` validates a three-part numeric version with optional prerelease and build metadata:

- Base version: `major.minor.patch`.
- Optional prerelease suffix: a hyphen followed by letters, numbers, periods, or hyphens.
- Optional build suffix: a plus sign followed by letters, numbers, periods, or hyphens.

The expression validates shape, not the full Semantic Versioning specification. It does not by itself enforce numeric ordering rules, prerelease precedence, or application-specific release policies.

```text
1.4.2
1.4.2-beta.1
1.4.2+build.17
1.4.2-rc.1+build.17
```

## Consistency And Compatibility Considerations

When consuming these contracts:

1. Treat nullable and optional fields differently. A nullable field is part of the read shape and can explicitly contain no value; an optional field may not have been included in a particular projection.
2. Do not assume relation arrays are hydrated. Check optional arrays before rendering linked records.
3. Preserve `display_order` when editing relation collections, and define behavior for `null` ordering.
4. Keep `release_type`, `release_status`, and editorial `status` independent.
5. Treat full GitHub URLs and relative knowledge-base paths differently when presenting or resolving links.
6. Use the read-model junction fields when featured-platform ordering matters.
7. Keep AI confidence values associated with the output they describe; transcript confidence is not interchangeable with summary confidence.
8. Use `UpdateProductReleaseData` for partial updates rather than weakening the required fields of the creation contract.
9. Validate versions with `SEMVER_REGEX` at the UI or input boundary, then apply any stricter product policy separately.
10. Preserve unknown optional fields when adapting server responses so newer enrichment capabilities remain forward-compatible.

## End-To-End Data Flow

```mermaid
flowchart LR
    Author["Release Author"] --> Form["Authoring Form"]
    Form --> CreateData["Create Or Update Product Release Data"]
    CreateData --> Store["Release Persistence Or API Layer"]
    Store --> Aggregate["Product Release Read Model"]
    Aggregate --> List["Filtered Release List"]
    Aggregate --> Detail["Release Detail View"]
    Aggregate --> Integrations["GitHub, Knowledge Base, ClickUp, And Video Relations"]
    List --> Consumer["Frontend Consumer"]
    Detail --> Consumer
```

This flow is conceptual and identifies the boundaries represented by the types. The module itself does not implement the form, persistence layer, API layer, integrations, or frontend views.

## Public Contract Summary

| Export | Kind | Responsibility |
| --- | --- | --- |
| `ChangelogEntry` | Interface | One categorized release-note entry. |
| `ReleaseMedia` | Interface | Persisted release media relation. |
| `ProductReleaseGitHubLink` | Interface | GitHub release relation. |
| `KnowledgeBaseLink` | Interface | Knowledge-base article relation. |
| `ClickUpRoadmapTask` | Interface | Roadmap task relation. |
| `ClickUpDeliveryTask` | Interface | Delivery task relation. |
| `ProductRelease` | Interface | Complete release read model. |
| `CreateProductReleaseData` | Interface | Creation and full-form input model. |
| `UpdateProductReleaseData` | Type | Partial update input model. |
| `ProductReleaseFilters` | Interface | Release list selection criteria. |
| `ProductReleaseListResponse` | Interface | Release collection response with count and sync metadata. |
| `GitHubRelease` | Interface | GitHub release data used by a release wizard. |
| `releaseTypeOptions` | Constant | Release-type labels and display metadata. |
| `releaseStatusOptions` | Constant | Release-status labels and display metadata. |
| `changelogLabels` | Constant | Changelog section labels. |
| `SEMVER_REGEX` | Constant | Base version-format validation expression. |

## Maintenance Guidance

Changes to this module can affect every frontend consumer that imports the shared package. Additive optional fields are generally the least disruptive evolution path. Changes to literal unions, required fields, relation shapes, or the meaning of nullable fields should be treated as contract changes and reviewed across authoring, list, detail, publishing, and enrichment workflows.

Keep comments that explain hydration behavior and compatibility intent near the affected fields. In particular, the distinction between hydrated author data, flattened platform junction data, and unified tag associations is part of the module's runtime contract even though the file itself contains only TypeScript declarations.
