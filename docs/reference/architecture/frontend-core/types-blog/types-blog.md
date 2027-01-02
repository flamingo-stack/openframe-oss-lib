# Types Blog

The Types Blog module defines the TypeScript contracts for OpenFrame's blog content domain. It models blog posts, authors, categories, tags, media assets, platform associations, SEO analysis, dashboard statistics, administrative forms, search parameters, and filtering controls.

The module is a type-only boundary inside `openframe-frontend-core`. It does not fetch data, persist records, validate input at runtime, or render UI. Instead, it gives blog pages, editors, dashboards, API adapters, and shared components a common vocabulary for exchanging blog data.

Source: [Types Blog source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/blog.ts)

## Module Scope

Types Blog covers four closely related concerns:

- **Content modeling:** Posts, authors, categories, tags, media assets, and platform associations.
- **Content management:** Create and update payloads, post status values, and query options.
- **Content discovery:** Search parameters, summaries, sidebar filters, and filter options.
- **Content quality and reporting:** SEO analysis results, stored analytics, and dashboard statistics.

The module deliberately supports both normalized client-facing relationships and raw API response shapes. This allows consumers to work with convenient `author`, `categories`, and `tags` properties while still representing database-oriented fields such as `profiles`, `blog_post_categories`, and `blog_media_assets`.

## Architecture Overview

Types Blog is a leaf type module in the frontend library. It imports only the shared `EntityPlatformAssoc` contract from the sibling platform types module and otherwise remains independent of transport, storage, and UI implementations.

```mermaid
flowchart LR
    BlogTypes["Types Blog"] --> EntityPlatform["Entity Platform Types"]
    BlogTypes --> BlogApi["Blog API Adapters"]
    BlogTypes --> BlogEditor["Blog Editor Forms"]
    BlogTypes --> BlogListing["Blog Listing And Search"]
    BlogTypes --> BlogDashboard["Blog Dashboard"]
    BlogTypes --> SeoTools["SEO Analysis Tools"]
```

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Consumers should import the exported blog contracts from the package entry point or the library's configured type path rather than duplicating local versions of these interfaces.

## Domain Model

### Blog Posts

`BlogPost` is the central read model. It contains identity and content fields, publication metadata, SEO metadata, view counts, and related entities.

Important properties include:

- `id`, `title`, `slug`, and `content` identify and describe the post.
- `summary` and `featured_image` support cards, previews, and listing pages.
- `author_id` identifies the author record, while `author` provides the normalized optional author object.
- `status` uses the `BlogStatus` union to represent the editorial lifecycle.
- `published_at`, `created_at`, and `updated_at` provide publication and audit timestamps.
- `seo_title`, `seo_description`, `seo_keywords`, and `og_image_url` hold search and social metadata.
- `view_count` supports engagement reporting.
- `categories` and `tags` are normalized relationship collections.
- `profiles`, `blog_post_platforms`, `blog_post_categories`, `blog_post_tags`, and `blog_media_assets` preserve raw or hydrated API relationship data.

`BlogPostPlatform` is an alias of the shared `EntityPlatformAssoc` type. The alias documents that the association belongs to a blog post while keeping platform junction rows consistent with other entity domains.

### Editorial Status

`BlogStatus` is a string-literal union:

- `draft` — manually authored content that is not public.
- `ai_drafted` — content drafted with AI assistance and awaiting publication workflow.
- `published` — publicly available content.
- `ai_published` — content published through an AI-assisted workflow.
- `scheduled` — content prepared for future publication.
- `archived` — content retained but no longer active in normal publication views.

Consumers should use this union instead of unconstrained strings so status filters, editor controls, and dashboard counters stay aligned.

### Authors

`BlogAuthor` represents the normalized author shape used by blog clients. Most fields are optional to support incomplete profiles and public rendering rules:

- `id` is the author identifier.
- `name`, `avatar`, `bio`, and `jobTitle` support article bylines and author cards.
- `slug` is an optional public author-page slug.
- `linkedinUrl` can be used for author metadata and social links.

`BlogPost.profiles` represents the raw profile projection returned by some database-oriented queries. It uses `full_name`, `avatar_url`, and `about`, so adapters may need to map it into `BlogAuthor` when constructing the normalized `author` field.

### Categories And Tags

`BlogCategory` and `BlogTag` share a vocabulary-oriented structure: numeric identity, display name, URL slug, optional description, and optional creation timestamp.

The relationship types are:

- `BlogPostCategory` — a post-to-category junction with an optional embedded `blog_categories` row.
- `BlogPostTag` — the legacy nested post-to-tag junction shape with an optional embedded `blog_tags` row.
- `TagAssoc` — the current flat hydrated association shape. It always contains `tag_id` and may contain embedded `id`, `name`, and `slug` fields.

`BlogPost.blog_post_tags` uses `TagAssoc[]`. This is intentional: the current runtime contract is a flat association hydrated by shared entity-tag utilities, rather than the older nested `BlogPostTag` representation.

### Media Assets

`BlogMediaAsset` describes a file attached to a blog post. It includes storage identity and delivery fields such as `file_path`, `file_url`, and `upload_path`, together with file metadata, accessibility text, captions, uploader identity, and creation time.

The required `alt_text` and `caption` distinction allows consumers to preserve accessibility text separately from editorial presentation text.

## Request And Mutation Contracts

### Creating Posts

`CreateBlogPostData` is the complete create payload. It requires the post's title, slug, content, author, status, platform collection, category collection, and tag collection. Optional fields cover summary, images, SEO metadata, and publication scheduling.

The `published_at` field accepts either an ISO-like string or `null`, allowing a caller to explicitly clear a publication time. `featured_platform` is a platform UUID represented as a string, while `platforms` is the complete platform association list.

### Updating Posts

`UpdateBlogPostData` mirrors the create payload but makes every property optional. This supports partial updates and prevents callers from having to resend unchanged content. The same distinction between `platforms` and `featured_platform` applies to updates.

```mermaid
flowchart TD
    EditForm["Blog Editor Form"] --> CreateOrUpdate{{"Create Or Update?"}}
    CreateOrUpdate -->|"Create"| CreatePayload["Create Blog Post Data"]
    CreateOrUpdate -->|"Update"| UpdatePayload["Update Blog Post Data"]
    CreatePayload --> RelationshipInput["Platforms, Categories, And Tags"]
    UpdatePayload --> RelationshipInput
    RelationshipInput --> BlogApi["Blog API Adapter"]
    BlogApi --> BlogPost["Blog Post Read Model"]
```

## Query And Discovery Contracts

### Administrative Queries

`GetBlogPostsOptions` supports administrative or dashboard-oriented retrieval. It can filter by platform, status, category, and author, and can apply pagination, search, sorting, and sort direction.

Notable constraints are encoded in the type:

- `platform` and `status` accept either a domain value or `all`.
- `sortBy` is limited to `created_at`, `updated_at`, `published_at`, and `title`.
- `sortOrder` is limited to ascending or descending order.
- `page` and `pageSize` are numeric pagination controls.

### Public Search

`BlogSearchParams` is a smaller public-facing search contract. It supports page controls, category and tag slugs, and free-text search. The category and tag fields are strings because public routes commonly use slugs rather than numeric database identifiers.

### Summaries

`BlogPostSummary` is optimized for cards and listing pages. It contains the minimum presentation data needed to render a post result, including title, slug, summary, image, publication time, author display data, category and tag slugs, optional featured state, and optional view count.

Unlike `BlogPost`, a summary uses flattened author fields such as `author_name` and `author_avatar`, and its nullable fields explicitly represent incomplete public results.

```mermaid
sequenceDiagram
    participant Visitor as Visitor
    participant Listing as Blog Listing
    participant Search as Search Adapter
    participant Service as Blog Service
    Visitor->>Listing: Enter search or select filters
    Listing->>Search: Build Blog Search Params
    Search->>Service: Request matching posts
    Service-->>Search: Blog Post Summary results
    Search-->>Listing: Paginated summaries
    Listing-->>Visitor: Render cards and filter state
```

## Filtering Contracts

`BlogFilterSidebarProps` describes the data supplied to a sidebar component. It includes available categories and tags, optional selected category and tag keys, and an optional loading state.

`BlogFilterOption` is the generic display form for a selectable filter. It includes a stable `key`, a user-facing `label`, and an optional result `count`.

`BlogFilters` groups category and tag options into the two filter dimensions used by the blog experience.

`BlogCategoryType` adapts blog categories to a generic category-sidebar contract. Its `subcategories` property is explicitly `never`, documenting that blog categories do not support nested subcategories. `BlogCategoryForSidebar` extends that shape with an optional slug for route-aware sidebar consumers.

## SEO Contracts

### Analysis Requests And Results

`SEOAnalysisOptions` controls an analysis run:

- `target_keywords` optionally supplies keywords for density checks.
- `analyze_readability` enables or disables readability analysis.
- `check_duplicates` enables or disables duplicate-content checks.

`SEOAnalysisResult` is the transient analysis response. It contains scores for the title, meta description, content, and readability, plus keyword density, suggestions, errors, and warnings.

### Stored Analytics

`BlogSEOAnalytics` is the persisted analysis record. It adds an identifier, post identifier, and analysis date to the score set. Its `keyword_density` and `suggestions` properties are optional because older or partial records may not contain them. The persisted record stores a single `overall_score`, while the transient result also exposes errors and warnings for immediate editor feedback.

```mermaid
flowchart TD
    PostContent["Blog Post Content"] --> AnalysisOptions["SEO Analysis Options"]
    AnalysisOptions --> Analyzer["SEO Analyzer"]
    Analyzer --> AnalysisResult["SEO Analysis Result"]
    AnalysisResult --> EditorFeedback["Editor Suggestions, Errors, And Warnings"]
    AnalysisResult --> AnalyticsRecord["Blog SEO Analytics"]
    AnalyticsRecord --> Dashboard["SEO And Content Dashboard"]
```

## Dashboard Reporting

`BlogPostStats` provides aggregate values for a blog dashboard:

- Total, published, draft, scheduled, and archived post counts.
- Aggregate view count.
- A `posts_by_platform` record keyed by the `Platform` string alias.
- A collection of recent `BlogPost` records for the latest-content panel.

The stats contract intentionally uses full `BlogPost` objects for recent posts, allowing dashboard consumers to reuse normalized relationships and status metadata without defining another recent-post shape.

## Data Relationships

The following diagram shows the principal relationships represented by the module. Optional embedded rows reflect API hydration and are not required for every consumer.

```mermaid
flowchart TD
    Post["Blog Post"] --> Author["Blog Author"]
    Post --> Category["Blog Category"]
    Post --> Tag["Blog Tag"]
    Post --> Media["Blog Media Asset"]
    Post --> Platform["Entity Platform Association"]
    Post --> Seo["Blog SEO Analytics"]
    Post --> Stats["Blog Post Stats"]
    Post --> PostCategory["Blog Post Category"]
    Post --> TagAssociation["Flat Tag Association"]
```

## Type Invariants And Integration Guidance

- Treat `BlogStatus` as exhaustive. A new status requires coordinated updates to filters, editors, dashboards, and API handling.
- Keep normalized and raw relationship fields conceptually separate. Use `author`, `categories`, and `tags` for client rendering, and use raw fields when adapting database-shaped responses.
- Prefer `TagAssoc` for hydrated `blog_post_tags` values. Do not assume `blog_tags` is present on every tag association.
- Do not infer that `featured_platform` is a display name. It is a platform UUID represented by the `Platform` string alias.
- Preserve nullable publication times in create and update flows. `null` can mean an explicit removal rather than an omitted value.
- Keep public search slugs separate from administrative numeric category filters.
- Treat timestamps as transport strings. Parsing, timezone conversion, and display formatting belong to consuming services or components.
- Optional author and media metadata should be handled defensively because public and administrative responses may expose different projections.

## Typical Consumer Flow

A typical blog listing or editor uses the contracts in the following order:

1. A page creates `GetBlogPostsOptions` or `BlogSearchParams` from route and UI state.
2. An API adapter requests data and maps the response into `BlogPost` or `BlogPostSummary`.
3. The page renders normalized authors, categories, tags, and media assets when available.
4. A filter sidebar uses `BlogFilters` or `BlogFilterSidebarProps` to present category and tag choices.
5. An editor sends `CreateBlogPostData` for new content or `UpdateBlogPostData` for partial edits.
6. SEO tooling produces `SEOAnalysisResult`, optionally persisting a `BlogSEOAnalytics` record.
7. Dashboard code consumes `BlogPostStats` for aggregate counts and recent content.

## Boundary Of Responsibility

Types Blog defines compile-time contracts only. It does not define:

- HTTP or GraphQL endpoints.
- Authentication or authorization rules.
- Database schemas or migrations.
- Runtime schema validation.
- Slug generation or uniqueness checks.
- SEO scoring algorithms.
- Image upload behavior.
- Pagination state management.
- Blog page or editor UI components.

Those behaviors should remain in the adapters, services, utilities, and components that consume these contracts. Keeping the module focused on shared shapes allows the same types to be used across public blog pages, administrative tooling, analytics views, and API integration code.
