# Types Marketing

## Overview

The Types Marketing module is the TypeScript contract layer for marketing campaigns, AI-generated copy, generated media, and the records that connect campaign work to source content. It models the rows stored by the marketing data layer and the controlled vocabularies enforced by database constraints.

The module is deliberately declarative. It contains type aliases and interfaces rather than persistence, generation, publishing, or validation logic. Consumers use these contracts to keep campaign editors, content workflows, media workflows, publishing surfaces, and API boundaries aligned.

The implementation is defined in `openframe-frontend-core/src/types/marketing.ts` and is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Responsibilities

Types Marketing provides six primary contracts:

- **Campaign Content Source** describes the entity or workflow that supplies campaign input.
- **Marketing Campaign** describes campaign metadata, generation settings, feedback, and lifecycle state.
- **AI Content** describes generated text and its publication state.
- **AI Media** describes generated or manually supplied images, videos, and Figma exports.
- **Media Dimensions** describes optional width, height, and aspect-ratio metadata.
- **Content Source Option** provides a normalized picker item for selecting source records across platforms.

The file also defines the status, content-type, media-type, provider, source-type, and URL-injection vocabularies used by those contracts.

## Architectural Position

Types Marketing sits at the boundary between the frontend core package and feature code that manages campaign authoring and distribution. It does not call an API or database itself. Instead, it supplies a shared vocabulary for data moving between editors, workflow orchestration, generation providers, source pickers, and publication integrations.

```mermaid
flowchart LR
    SourceSystems["Source Systems"] --> SourceOptions["Content Source Options"]
    SourceOptions --> Campaigns["Marketing Campaigns"]
    Campaigns --> Generation["AI Generation Workflows"]
    Generation --> Content["AI Content"]
    Generation --> Media["AI Media"]
    Content --> Publishing["Publication Integrations"]
    Media --> Publishing
    TypesMarketing["Types Marketing"] -.-> SourceOptions
    TypesMarketing -.-> Campaigns
    TypesMarketing -.-> Content
    TypesMarketing -.-> Media
```

The dashed relationships indicate shared type contracts, not runtime calls.

## Type Families

### Campaign Contracts

`MarketingCampaign` represents a campaign record. Its fields cover identity, scheduling, goals, lifecycle, source attribution, selected target accounts, generation settings, feedback, custom instructions, and audit timestamps.

`CampaignContentSource` is the structured source attached to a campaign. Its `type` identifies the source workflow, while `id`, `url`, and `blog_account_id` provide source-specific context. The source may be `null`, and its optional fields support records that do not expose every kind of identifier.

`CampaignStatus` limits campaign state to:

- `draft`: the campaign is being prepared.
- `active`: generation or campaign work is in progress.
- `completed`: the campaign has finished its campaign-level work.

Campaign settings are intentionally represented as `Record<string, unknown>`. This preserves extensibility for editor-specific configuration while keeping the stable campaign envelope typed.

### Generated Content Contracts

`AIContent` represents text generated for a campaign or created independently. It supports blog posts, channel posts, advertising copy, email, and video scripts through `ContentType`.

The contract records both generation provenance and distribution state:

- `prompt_used`, `ai_provider`, and `ai_model` preserve generation context.
- `metadata` carries provider- or workflow-specific details.
- `campaign_id` and `workflow_id` connect the item to orchestration.
- `distribution_channel_id` identifies the intended destination.
- `selected_for_publish` explicitly marks text chosen for publication.
- `blog_post_id` associates content with a blog record when applicable.
- `published_at`, `external_post_id`, and `external_post_url` capture publication results.
- `url_injection_preference` controls whether a source link is omitted, embedded in the post, posted as a comment, or opened by the post itself.
- `external_comment_id` identifies the comment when the URL is published using `as_comment`.

`ContentStatus` is the shared workflow vocabulary for generated content and media:

```text
generating -> draft -> pending_review -> pending_approval -> approved -> published
                         \-> revision_requested -> draft
pending_review or pending_approval -> rejected
```

The sequence above is a conceptual flow. The type alias permits each state independently; it does not enforce state transitions.

### Generated Media Contracts

`AIMedia` represents an image, video, or Figma export. `MediaType` identifies the row's media form, while `MediaProvider` identifies the generation or acquisition provider. Providers include automated image and video services, Figma, manual uploads, and several model families.

Important media semantics include:

- `storage_url` points to the stored media when available.
- `thumbnail_url` provides a preview location when one exists.
- `dimensions` contains optional width, height, and aspect ratio.
- `file_size_bytes` records the stored file size when known.
- `metadata` allows provider-specific output details.
- `workflow_id` connects media to generation orchestration.
- `distribution_channel_id` records the intended destination.
- `published_at` records publication time.

Unlike `AIContent`, `AIMedia` has no `selected_for_publish` field. A media item is selected by being attached to a selected content post through the `ai_content_media` relationship. Media consumers must therefore not infer selection from a nonexistent media flag.

The implementation guidance also requires media comparisons to use the media-type helpers from the media utility layer, such as `isVideoMedia`, `isImageMedia`, or `MEDIA_TYPE`, rather than comparing `media_type` to an uncoordinated literal throughout the application.

### Source Picker Contracts

`ContentSourceType` enumerates the supported origins for campaign content. It includes product releases, blog seeds and existing posts, case studies, customer interviews, events, podcasts, webinars, investor updates, onboarding guides, walkthrough videos, employee-oriented sources, FAQs, design documents, security advisories, and content written from scratch.

`ContentSourceOption` normalizes these heterogeneous records for a content picker. It accepts numeric or UUID-like string identifiers and includes a title, optional summary, URL, publication timestamp, image, and owning platform display name.

The `platform_display_name` field is significant: the picker is intentionally unscoped and may combine records from multiple platforms. Two records can have the same title and summary, and development URLs may share a host, so the owning platform is part of the user-facing identity.

## Relationship Model

```mermaid
classDiagram
    class MarketingCampaign {
        +number id
        +string name
        +CampaignStatus status
        +CampaignContentSource content_source
        +AIContent[] selected_content
        +AIMedia[] attached_media
    }
    class CampaignContentSource {
        +ContentSourceType type
        +number|string id
        +string url
        +number blog_account_id
    }
    class AIContent {
        +number id
        +number campaign_id
        +ContentType content_type
        +ContentStatus status
        +boolean selected_for_publish
        +URLInjectionPreference url_injection_preference
    }
    class AIMedia {
        +number id
        +number campaign_id
        +MediaType media_type
        +MediaProvider provider
        +ContentStatus status
        +MediaDimensions dimensions
    }
    class MediaDimensions {
        +number width
        +number height
        +string aspectRatio
    }
    MarketingCampaign "0..1" --> "0..1" CampaignContentSource : uses
    MarketingCampaign "1" --> "0..*" AIContent : generates
    MarketingCampaign "1" --> "0..*" AIMedia : generates
    AIMedia "0..1" --> "0..1" MediaDimensions : describes
    AIContent "1" --> "0..*" AIMedia : attaches through ai_content_media
```

The relationship diagram distinguishes direct fields from the documented attachment convention. The TypeScript interfaces expose campaign identifiers and media metadata, while the content-to-media association is represented by the storage relationship rather than a field on `AIMedia`.

## Data Flow

A typical marketing flow uses the contracts in the following order:

```mermaid
flowchart TD
    SelectSource["Select Content Source"] --> BuildCampaign["Build Marketing Campaign"]
    BuildCampaign --> Configure["Apply Settings And Instructions"]
    Configure --> GenerateCopy["Generate AI Content"]
    Configure --> GenerateMedia["Generate AI Media"]
    GenerateCopy --> ReviewCopy["Review Content Status"]
    GenerateMedia --> ReviewMedia["Review Media Status"]
    ReviewCopy --> SelectCopy["Select Content For Publish"]
    ReviewMedia --> AttachMedia["Attach Media To Selected Content"]
    SelectCopy --> Publish["Publish Through Distribution Channel"]
    AttachMedia --> Publish
    Publish --> RecordResult["Record External IDs And URLs"]
```

### Step-by-Step Interpretation

1. A source picker produces a `ContentSourceOption` and the campaign stores the corresponding `CampaignContentSource`.
2. The editor creates a `MarketingCampaign`, including target accounts, settings, feedback placeholders, and optional custom instructions.
3. Generation workflows create `AIContent` and `AIMedia` records. Both carry campaign and workflow references where available.
4. Review and approval surfaces advance records through `ContentStatus` values. The type system describes valid labels but does not perform the transition.
5. Text is marked with `selected_for_publish`. Media is attached to selected content through the content-media association.
6. Publication code uses `distribution_channel_id` and records publication timestamps and external identifiers.
7. When a source URL is relevant, `URLInjectionPreference` determines whether it appears in the post, a comment, or the post's destination behavior.

## Field And Nullability Conventions

The contracts model persisted rows closely, so nullability is meaningful:

- A nullable scalar generally indicates that the database row may not contain a value yet or that the field does not apply to every workflow.
- Optional properties on `CampaignContentSource`, `AIContent`, and `ContentSourceOption` indicate that the property may be omitted from an object shape, in addition to being nullable where declared.
- `unknown[]` and `Record<string, unknown>` intentionally preserve flexible hub-owned or settings-owned structures without making this module responsible for their internal schemas.
- Timestamps are represented as strings. Parsing, timezone handling, and display formatting belong to consuming layers.
- Numeric IDs are used for marketing rows and many source records, while events, podcasts, and webinars may use string IDs. `ContentSourceOption.id` supports both forms.

## Consumer Guidance

### Creating Or Updating Campaigns

Use `MarketingCampaign` as the stable envelope and preserve unknown settings and feedback fields when round-tripping records. Do not replace `null` with an invented empty object unless the consuming API explicitly requires that normalization.

### Rendering Statuses

Treat `ContentStatus` as a workflow vocabulary, not as proof that every transition is allowed. Rendering code should distinguish generation, review, approval, rejection, revision, and publication states, while workflow code remains responsible for authorization and transition rules.

### Handling Media

Use `media_type` to select the appropriate image, video, or Figma presentation. Use the shared media utility predicates for type checks. Check `storage_url`, `thumbnail_url`, and `dimensions` independently because generated media can be in an intermediate state.

### Publishing Content

Only `AIContent` exposes `selected_for_publish`. To publish media with a post, resolve the content-media association and confirm that the associated content is selected. Record external publication identifiers without assuming that every channel returns both an ID and a URL.

### Selecting Sources

Show `platform_display_name` alongside source titles when the picker combines records from multiple platforms. Preserve `id` as either a number or string because source systems do not share one identifier format.

## Error-Prone Assumptions

- **Campaign completion is not content publication.** `MarketingCampaign.status` and `ContentStatus` describe different lifecycle scopes.
- **Approved does not imply published.** Content can be approved before a distribution integration completes.
- **Media selection is indirect.** Do not add or infer a media-level `selected_for_publish` flag.
- **A source URL is not always a content URL.** `URLInjectionPreference` controls how a source link is used during distribution.
- **Provider values are not interchangeable with media types.** A provider identifies the generator or acquisition path; `media_type` identifies the resulting asset form.
- **Flexible fields are intentional.** Settings, metadata, feedback, and selected-account data are extension points owned by their workflows.
- **Source IDs are heterogeneous.** Do not coerce string IDs to numbers in generic source-picker code.

## Integration Boundaries

Types Marketing is consumed by frontend features that edit campaigns, select source material, display generation progress, review content, attach media, and publish to external channels. The module also aligns with the broader frontend core package's media utilities and campaign-oriented application code, but it does not define those integrations.

At runtime, the expected boundaries are:

```mermaid
sequenceDiagram
    participant Editor as Campaign Editor
    participant Contract as Types Marketing
    participant Workflow as Generation Workflow
    participant Review as Review Surface
    participant Channel as Distribution Channel
    Editor->>Contract: Construct campaign and source shapes
    Editor->>Workflow: Request copy and media generation
    Workflow-->>Contract: Return AIContent and AIMedia records
    Contract-->>Review: Provide typed lifecycle and provenance fields
    Review->>Workflow: Approve, reject, or request revision
    Review->>Channel: Publish selected content with attached media
    Channel-->>Contract: Return publication timestamp and external identifiers
```

Types are erased at runtime; the sequence shows the data contracts exchanged by these boundaries rather than calls made by `marketing.ts` itself.

## Maintenance Considerations

When extending the module:

1. Add a new literal only when the corresponding persistence or integration vocabulary is supported.
2. Keep database-backed fields aligned with their row names and nullability.
3. Document whether a new field is direct row data, a workflow projection, or an association-derived value.
4. Preserve the distinction between content selection and media attachment.
5. Consider downstream package consumers before renaming exported types or changing literal unions.
6. Update consuming editors, review surfaces, and publishing integrations when adding a new source type, provider, status, or URL-injection behavior.

## Summary

Types Marketing provides the shared frontend model for campaign-centered content production. `MarketingCampaign` organizes work, `CampaignContentSource` identifies its input, `AIContent` and `AIMedia` represent generated outputs, and the literal unions define the controlled vocabularies that make the workflow interoperable. The module's value is consistency at integration boundaries: it keeps campaign state, generation provenance, review status, media attachment semantics, source selection, and publication results represented in one reusable contract layer.
