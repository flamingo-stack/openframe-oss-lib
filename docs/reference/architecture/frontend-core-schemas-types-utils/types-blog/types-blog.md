# Types Blog

The Types Blog module defines the shared TypeScript contract for blog content across the OpenFrame frontend. It models posts, authors, categories, tags, media, platform associations, search and filtering state, dashboard metrics, pagination, and SEO analysis results.

The module is type-only: it contains no persistence, network, rendering, or SEO-processing implementation. Its purpose is to keep API responses, editor forms, administrative dashboards, public blog views, and content discovery features aligned around the same data shapes.

Source: [blog.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/blog.ts)

## Module Scope

Types Blog is part of the frontend schemas and types library. It is consumed by code that needs to exchange blog data between API clients, editorial interfaces, public content pages, filter controls, and analytics views.

The module has four principal responsibilities:

1. **Domain modeling** — describe posts and their related author, category, tag, platform, and media records.
2. **Write contracts** — define the fields required to create or update a post.
3. **Read and presentation contracts** — define query options, summaries, pagination, filters, and sidebar props.
4. **Content-quality contracts** — represent SEO analysis inputs, scores, diagnostics, and stored analytics.

```mermaid
flowchart LR
    Api["Blog API responses"] --> Domain["Types Blog domain types"]
    Editor["Editorial forms"] --> Write["Create and update contracts"]
    Domain --> Public["Public blog views"]
    Domain --> Admin["Editorial dashboards"]
    Query["Search and filter state"] --> Read["Read contracts"]
    Read --> Public
    Read --> Admin
    Seo["SEO analyzer"] --> Quality["SEO analysis contracts"]
    Quality --> Editor
    Quality --> Admin
```

## Architecture Overview

The contract is organized around a normalized core model with explicit API compatibility fields. A `BlogPost` can expose normalized relationships through `author`, `categories`, and `tags`, while also retaining raw or hydrated association fields used by data-access code.

```mermaid
flowchart TD
    Post["BlogPost"] --> Author["BlogAuthor"]
    Post --> Category["BlogCategory"]
    Post --> Tag["BlogTag"]
    Post --> Platform["BlogPostPlatform"]
    Post --> Media["BlogMediaAsset"]
    Post --> Associations["Hydrated association fields"]
    Associations --> CategoryAssoc["BlogPostCategory"]
    Associations --> TagAssoc["TagAssoc"]
    Platform --> Shared["EntityPlatformAssoc"]
    Post --> Stats["BlogPostStats"]
    Post --> Summary["BlogPostSummary"]
    Summary --> Pagination["BlogPagination"]
```

## Core Domain Types

### Blog Post

`BlogPost` is the principal persisted and transport model. It contains:

- Identity: `id`, `title`, `slug`, and `content`.
- Optional presentation and publication data: `summary`, `featured_image`, and `published_at`.
- Ownership and lifecycle data: `author_id`, timestamps, and `status`.
- Search-engine metadata: `seo_title`, `seo_description`, `seo_keywords`, and `og_image_url`.
- Engagement data: `view_count`.
- Normalized relationships: optional `author`, plus `categories` and `tags`.
- Raw or hydrated API relationships: `profiles`, `blog_post_platforms`, `blog_post_categories`, `blog_post_tags`, and `blog_media_assets`.

The normalized and raw relationship forms coexist intentionally. UI code can consume the convenient normalized fields, while query and hydration code can preserve the structures returned by the data layer.

### Blog Status

`BlogStatus` is a closed lifecycle union:

- `draft` — work in progress that is not publicly published.
- `ai_drafted` — a draft produced or assisted by an AI workflow.
- `published` — publicly available content.
- `ai_published` — published content associated with an AI publishing workflow.
- `scheduled` — prepared for future publication.
- `archived` — retained but no longer active in the primary publication flow.

Because status is a union rather than an arbitrary string, callers must handle new lifecycle states deliberately when the contract changes.

### Author, Category, and Tag

`BlogAuthor` represents the blog-specific author shape. It uses an optional display name, avatar, biography, job title, public slug, and LinkedIn URL. The optional slug and LinkedIn fields support public author pages and structured metadata without requiring every author record to have a public profile.

`BlogCategory` and `BlogTag` are vocabulary records. Both provide numeric identity, display name, URL slug, optional description, and an optional creation timestamp. Categories and tags are deliberately separate concepts even though they share a similar shape: categories support editorial classification, while tags provide more granular labeling.

### Platform Associations

`Platform` is a string alias for a platform identifier. `BlogPostPlatform` aliases the shared `EntityPlatformAssoc` shape imported from the entity-platform contract. This keeps blog platform relationships consistent with other taggable or platform-aware entities.

The `featured_platform` field in create and update data is also a string. It represents a platform UUID or identifier, while `platforms` contains the full set of associated platform identifiers.

### Media Assets

`BlogMediaAsset` describes uploaded post media. It includes:

- Stable identity and owning post: `id` and `blog_post_id`.
- File metadata: `file_name`, `file_size`, and `mime_type`.
- Storage and delivery locations: `file_path`, `file_url`, and `upload_path`.
- Accessibility and editorial metadata: optional `alt_text` and `caption`.
- Audit data: optional `uploaded_by` and required `created_at`.

## Relationship Representations

The module supports both normalized relationships and association rows.

`BlogPostCategory` stores a post-to-category relationship using `post_id` and `category_id`, with an optional embedded `blog_categories` record. `BlogPostTag` is the analogous legacy-shaped tag relationship with an optional embedded `blog_tags` record.

`TagAssoc` is the current flat tag association shape. It always includes `tag_id`; embedded vocabulary details are optional `id`, `name`, and `slug` fields. The type documents that the flat form is hydrated onto an entity's tag collection and replaces the older nested `blog_tags` representation for runtime use.

```mermaid
flowchart LR
    Post["Post"] --> PostCategory["BlogPostCategory"]
    PostCategory --> Category["BlogCategory"]
    Post --> FlatTag["TagAssoc"]
    FlatTag --> Tag["BlogTag vocabulary fields"]
    Post --> PlatformAssoc["BlogPostPlatform"]
    PlatformAssoc --> PlatformContract["EntityPlatformAssoc"]
```

## Write Contracts

### CreateBlogPostData

`CreateBlogPostData` describes the complete input required to create a post. Required content fields are `title`, `slug`, `content`, `author_id`, and `status`. Optional fields cover summary, imagery, publication time, and SEO metadata.

Relationship selection is expressed with arrays:

- `platforms` contains associated platform identifiers.
- `featured_platform` optionally identifies the featured platform.
- `categories` contains category IDs.
- `tags` contains tag IDs.

A nullable `published_at` allows a caller to explicitly clear publication timing while still distinguishing that state from an omitted field.

### UpdateBlogPostData

`UpdateBlogPostData` is the partial version of the write contract. Every field is optional, so callers can submit targeted changes without reconstructing the full post. Its relationship arrays are also optional, allowing an update to leave platform, category, or tag associations unchanged.

Both write contracts use `BlogStatus`, ensuring create and update operations share the same lifecycle vocabulary.

```mermaid
sequenceDiagram
    Editor->>Form: Enter post content and metadata
    Form->>CreateContract: Build CreateBlogPostData
    CreateContract->>Api: Submit content and associations
    Api-->>Form: Return BlogPost
    Editor->>Form: Modify selected fields
    Form->>UpdateContract: Build UpdateBlogPostData
    UpdateContract->>Api: Submit partial update
    Api-->>Form: Return updated BlogPost
```

## Read, Search, and Filtering Contracts

### GetBlogPostsOptions

`GetBlogPostsOptions` represents server-side or client-side listing controls. It supports:

- Platform and status filters, including `all`.
- A numeric category filter.
- Page number and page size.
- Sorting by creation time, update time, publication time, or title.
- Ascending or descending order.
- Free-text search.
- Author filtering through `author_id`.

The constrained `sortBy` and `sortOrder` unions prevent consumers from sending unsupported ordering values.

### BlogSearchParams

`BlogSearchParams` is the URL- or route-oriented search shape. It supports page controls, a category slug, a tag slug, and free-text search. Unlike `GetBlogPostsOptions`, it uses strings for category and tag because it is intended for navigational or query-parameter state.

### BlogFilters and Sidebar Props

`BlogFilterOption` provides a UI-ready key, label, and optional result count. `BlogFilters` groups category and tag options for filter controls.

`BlogFilterSidebarProps` supplies the sidebar with full category and tag records, optional selected category and tag values, and an optional loading state. This separates source vocabulary data from derived filter options and allows the sidebar to render while data is still loading.

```mermaid
flowchart TD
    Params["BlogSearchParams"] --> Query["Query construction"]
    Options["GetBlogPostsOptions"] --> Query
    Query --> Results["BlogPagination"]
    Results --> FilterOptions["BlogFilterOption lists"]
    FilterOptions --> Sidebar["BlogFilterSidebarProps"]
    Sidebar --> Query
```

## List and Dashboard Presentation Models

### BlogPostSummary

`BlogPostSummary` is a compact public-list representation. It includes the post identity, title, slug, nullable summary, featured image, publication timestamp, flattened author display fields, category and tag name/slug pairs, and optional featured and view-count indicators.

The summary avoids exposing the full content body and the complete relationship records, making it suitable for cards, search results, archive pages, and feeds.

### BlogPagination

`BlogPagination` wraps summary results with `total`, `page`, `pageSize`, and `totalPages`. `hasFeaturedPost` optionally indicates whether the result set includes a featured-post presentation.

### BlogPostStats

`BlogPostStats` models dashboard aggregates: total, published, draft, scheduled, and archived counts; total views; counts grouped by platform; and a list of recent full `BlogPost` records.

The use of `Record<Platform, number>` allows platform dimensions to remain data-driven rather than being hard-coded into the type contract.

## SEO Contracts

### SEOAnalysisOptions

`SEOAnalysisOptions` configures analysis behavior. Callers may provide target keywords and choose whether readability and duplicate-content checks are enabled.

### SEOAnalysisResult

`SEOAnalysisResult` is the transient analyzer result. It contains an overall score, component scores for title, meta description, content, and readability, keyword density, suggestions, errors, and warnings. Errors and warnings are distinct so consumers can treat blocking problems differently from advisory findings.

### BlogSEOAnalytics

`BlogSEOAnalytics` is the stored analysis record associated with a post. It includes an identifier, post ID, analysis date, component scores, optional keyword density and suggestions, and an overall score. Compared with `SEOAnalysisResult`, the persisted form omits transient `errors` and `warnings` and adds storage identity and timestamp fields.

```mermaid
flowchart LR
    PostContent["Blog post content"] --> Options["SEOAnalysisOptions"]
    Options --> Analyzer["SEO analysis process"]
    Analyzer --> Result["SEOAnalysisResult"]
    Result --> Review["Editorial review"]
    Result --> Stored["BlogSEOAnalytics"]
    Stored --> Dashboard["SEO dashboard"]
```

## Type Relationships at a Glance

| Area | Primary types | Role |
| --- | --- | --- |
| Content | `BlogPost`, `BlogPostSummary` | Full and compact post representations |
| Lifecycle | `BlogStatus` | Allowed publication states |
| Identity | `BlogAuthor` | Blog-specific author metadata |
| Taxonomy | `BlogCategory`, `BlogTag`, `BlogPostCategory`, `BlogPostTag`, `TagAssoc` | Classification and association data |
| Platforms | `Platform`, `BlogPostPlatform` | Platform targeting and shared associations |
| Media | `BlogMediaAsset` | Uploaded post assets and metadata |
| Writes | `CreateBlogPostData`, `UpdateBlogPostData` | Create and partial-update inputs |
| Queries | `GetBlogPostsOptions`, `BlogSearchParams` | Listing, search, filtering, and sorting |
| Presentation | `BlogPagination`, `BlogFilterOption`, `BlogFilters`, `BlogFilterSidebarProps` | Public and administrative UI state |
| Metrics | `BlogPostStats` | Dashboard aggregates |
| SEO | `SEOAnalysisOptions`, `SEOAnalysisResult`, `BlogSEOAnalytics` | Analysis configuration, output, and persistence |

## Typical Content Flow

1. A caller collects editorial fields and relationship IDs.
2. The caller validates the fields against `CreateBlogPostData` or `UpdateBlogPostData`.
3. The API or data layer returns a `BlogPost`, including normalized and/or raw relationship data.
4. Listing code converts full posts into `BlogPostSummary` records.
5. Query state is represented by `GetBlogPostsOptions` or `BlogSearchParams`.
6. Results are wrapped in `BlogPagination` for page-oriented interfaces.
7. Dashboard code aggregates records into `BlogPostStats`.
8. SEO tooling produces `SEOAnalysisResult` and may persist a `BlogSEOAnalytics` record.

## Implementation Guidance

- Treat `BlogStatus` as an exhaustive union when rendering workflow controls or mapping API actions.
- Preserve nullable fields such as `published_at`, summary, and images when transforming API responses; `null` and omission carry different meanings in list and update flows.
- Prefer normalized `author`, `categories`, and `tags` for UI code when available.
- Use `TagAssoc` for hydrated flat tag associations and do not assume that `id`, `name`, or `slug` are present on every association row.
- Use `CreateBlogPostData` for complete creation payloads and `UpdateBlogPostData` for partial edits rather than reusing `BlogPost` as an input model.
- Keep platform identifiers as strings and distinguish the complete `platforms` collection from the optional `featured_platform` value.
- Treat SEO scores as analyzer outputs or stored metrics, not as guarantees that content is publishable; inspect `errors`, `warnings`, and `suggestions` where applicable.
- Keep `BlogPostSummary` lightweight by avoiding full content and large relationship payloads in list views.

## Boundaries and Non-Responsibilities

Types Blog does not define:

- API routes or HTTP request behavior.
- Database schemas, migrations, or repository implementations.
- Authentication or authorization rules for editorial actions.
- SEO scoring algorithms.
- File upload, media transformation, or storage behavior.
- Rendering components for blog pages or filter sidebars.
- Runtime validation beyond the compile-time TypeScript shapes.

Those behaviors may consume these contracts, but they are outside this module's responsibility. Changes to public interfaces should therefore be reviewed as cross-layer contract changes, especially for post relationships, status values, pagination fields, and SEO result shapes.
