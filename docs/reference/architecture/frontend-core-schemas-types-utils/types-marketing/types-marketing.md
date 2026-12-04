# Types Marketing

The Types Marketing module defines the shared TypeScript contracts for OpenFrame marketing campaigns, AI-generated copy, AI-generated media, and the source records used to create campaign content. It models database-shaped rows and the constrained vocabularies accepted by the marketing workflow, allowing campaign editors, content-generation flows, publishing integrations, and media pickers to exchange consistent data.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It is a type-only boundary: the definitions describe data and workflow states but do not perform persistence, generation, publishing, or validation at runtime.

Source: [marketing.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/marketing.ts)

## Responsibilities

Types Marketing is responsible for:

- Describing a `MarketingCampaign` as stored by the marketing data model.
- Representing campaign content origins with `CampaignContentSource` and `ContentSourceOption`.
- Describing generated written content through `AIContent`.
- Describing generated or manually supplied visual media through `AIMedia`.
- Capturing media dimensions with `MediaDimensions`.
- Defining the allowed campaign, content, media, provider, source, and URL-injection vocabularies.
- Preserving nullable and optional fields so consumers can distinguish absent data from an explicitly empty value.

It deliberately does not define API requests, repository operations, UI components, AI provider clients, or publishing commands.

## Architectural Position

The module sits in the frontend core schemas and types layer. Marketing features use these contracts to coordinate campaign records, content records, media records, and source-picker results. Persistence and external systems remain outside the module.

```mermaid
flowchart LR
    CampaignEditor["Campaign Editor"] --> MarketingTypes["Types Marketing"]
    ContentWorkflow["Content Workflow"] --> MarketingTypes
    MediaWorkflow["Media Workflow"] --> MarketingTypes
    SourcePicker["Content Source Picker"] --> MarketingTypes
    MarketingTypes --> CampaignRecord["Marketing Campaign Record"]
    MarketingTypes --> ContentRecord["AI Content Record"]
    MarketingTypes --> MediaRecord["AI Media Record"]
    MarketingTypes --> SourceOption["Content Source Option"]
    CampaignRecord --> Persistence["Marketing Persistence"]
    ContentRecord --> Publisher["Distribution and Publishing"]
    MediaRecord --> AssetStorage["Asset Storage"]
```

The repository publishes these definitions through `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The ecosystem metadata identifies OpenFrame OSS Frontend as a downstream consumer of that package.

## Type Families

The module is organized around four related data families:

| Family | Primary types | Purpose |
| --- | --- | --- |
| Campaigns | `MarketingCampaign`, `CampaignContentSource` | Defines campaign identity, timing, goals, generation settings, feedback, and source context. |
| AI Content | `AIContent` | Represents generated written material and its review or publishing state. |
| AI Media | `AIMedia`, `MediaDimensions` | Represents images, videos, and Figma exports associated with a campaign or channel. |
| Source Selection | `ContentSourceOption`, `CampaignContentSource` | Represents source records selected as campaign inputs and the metadata shown in a picker. |

The supporting aliases `CampaignStatus`, `ContentType`, `ContentStatus`, `MediaType`, `MediaProvider`, `MediaStatus`, `ContentSourceType`, and `URLInjectionPreference` constrain values shared by these families.

## Campaign Model

`MarketingCampaign` mirrors the campaign row shape. It combines editorial metadata with generation configuration and workflow feedback.

### Identity And Lifecycle

- `id` identifies the campaign.
- `name` and nullable `description` provide editorial metadata.
- `start_date` is a nullable serialized date or date-time value.
- `status` is one of `draft`, `active`, or `completed`.
- `created_by`, `created_at`, and `updated_at` identify authorship and record timestamps.

### Goals And Target Accounts

- `goals` is either an array of goal strings or `null`.
- `selected_accounts` contains the accounts for which the campaign generates material. It is typed as `unknown[]` because the account selection shape is owned by the marketing hub rather than this shared contract.

### Generation Configuration

The campaign exposes separate extensible settings objects for broad settings and for strategy, copy, image, and video generation:

- `settings`
- `strategy_settings`
- `copy_settings`
- `image_settings`
- `video_settings`

Each is `Record<string, unknown> | null`, allowing the feature to evolve provider- or workflow-specific options without changing this common row contract.

`custom_instructions` contains editor-provided instructions that steer content, image, video, or workflow prompts. `ai_effort_score` optionally records a numeric effort measure.

### Feedback

The campaign has separate feedback fields for details, copy, image, video, designer, and strategy workflows. These fields are `unknown` because their structures are workflow-specific and may be produced by different editor surfaces.

### Campaign Source

`content_source` is either `null` or a `CampaignContentSource`:

- `type` identifies the source category and may be `null`.
- `id` is optional and supports numeric or string identifiers.
- `url` is optional and nullable.
- `blog_account_id` identifies the target blog account for a seed-blog campaign.

```mermaid
flowchart TD
    Campaign["Marketing Campaign"] --> Identity["Identity and Lifecycle"]
    Campaign --> Goals["Goals and Selected Accounts"]
    Campaign --> Settings["Generation Settings"]
    Campaign --> Feedback["Workflow Feedback"]
    Campaign --> Source["Campaign Content Source"]
    Source --> SourceType["Content Source Type"]
    Source --> SourceRecord["Optional Source Record"]
    Source --> BlogAccount["Optional Blog Account"]
```

## AI Content Model

`AIContent` represents written content associated with a campaign or created independently.

### Content Identity And Origin

- `id` identifies the content row.
- `campaign_id` optionally associates the content with a campaign.
- `content_type` identifies the output as a `blog_post`, `channel_post`, `ad_copy`, `email`, or `video_script`.
- `title` is nullable because some content types may not have a title.
- `content` contains the generated or edited body.
- `prompt_used` records the prompt when available.
- `ai_provider` is either `anthropic`, `openai`, or `null`.
- `ai_model` records the model name or version when available.
- `metadata` stores extensible generation data.

### Review And Publication

`status` uses the shared `ContentStatus` lifecycle:

1. `generating` — generation is in progress.
2. `draft` — content exists but is not yet in review.
3. `pending_review` — editorial review is required.
4. `pending_approval` — approval is required.
5. `approved` — content is approved for publication.
6. `rejected` — content was rejected.
7. `revision_requested` — changes are requested before approval.
8. `published` — distribution completed.

`selected_for_publish` explicitly marks written content selected for publication. Publication linkage is represented by `blog_post_id`, `workflow_id`, `published_at`, `external_post_id`, and `external_post_url`.

### Distribution And Links

`distribution_channel_id` identifies the channel for which the content was written. `url_injection_preference` controls how a source URL is handled:

- `none` — no source link is injected.
- `in_post` — the link is written into the post.
- `as_comment` — the link is posted as a comment.
- `as_link` — the post itself opens the linked announcement or destination.

When `as_comment` is used, `external_comment_id` can identify the resulting comment.

## AI Media Model

`AIMedia` represents an image, video, or Figma export. Media can be associated with a campaign, prepared for a distribution channel, and connected to a generation workflow.

### Media Identity And Storage

- `id` identifies the media row.
- `campaign_id` optionally associates it with a campaign.
- `media_type` is `image`, `video`, or `figma_export`.
- `title` and `description` are nullable editorial metadata.
- `prompt_used` records the generation prompt when applicable.
- `provider` identifies the generation or acquisition provider.
- `model_version` records the provider model or version when available.
- `storage_url` points to the primary asset.
- `thumbnail_url` points to a preview asset.
- `dimensions` optionally records width, height, and aspect ratio.
- `file_size_bytes` optionally records the asset size.

Supported media providers include image systems such as DALL-E, SDXL, Flux, Ideogram, Recraft, Imagen, Seedream, and Stable Video Diffusion, as well as `figma`, `manual`, and video providers such as Veo, Kling, Luma, PixVerse, Mochi, CogVideoX, Hailuo, Wan, and LTX Video.

### Media Review And Publication

`MediaStatus` aliases `ContentStatus`, so media uses the same generation, review, approval, rejection, revision, and publication vocabulary as written content.

Unlike `AIContent`, `AIMedia` has no `selected_for_publish` property. A media item is selected indirectly by being attached to a written post that is selected for publication. The `ai_content_media` association is therefore part of the surrounding persistence or workflow model, not this type definition.

```mermaid
flowchart LR
    Campaign["Marketing Campaign"] --> Content["AI Content"]
    Campaign --> Media["AI Media"]
    Content --> Selection["Selected for Publish"]
    Media --> Attachment["Attached to Selected Post"]
    Attachment --> Publication["Publication Workflow"]
    Selection --> Publication
    Media --> Asset["Stored Asset and Thumbnail"]
```

## Content Source Vocabulary

`ContentSourceType` describes where campaign material originates:

| Source type | Meaning |
| --- | --- |
| `product_release` | Product release material. |
| `blog_post_seed` | A new blog post generated by a seed-blog workflow. |
| `blog_post_existing` | An existing blog post used as source material. |
| `case_study` | A case study. |
| `customer_interview` | A customer interview. |
| `event` | An event record, including Luma events. |
| `podcast` | A podcast episode. |
| `webinar` | A webinar. |
| `investor_update` | An investor update. |
| `onboarding_guide` | An onboarding guide on the OpenFrame platform. |
| `walkthrough_video` | A per-platform floating demonstration video. |
| `what_i_shipped` | An employee check-in from the people hub. |
| `how_i_work` | An employee AI-workflow session from the people hub. |
| `ai_prompt` | A prompt-library entry from the people hub. |
| `faq` | An FAQ question-and-answer pair. |
| `design_doc` | An internal design document. |
| `from_scratch` | Content written without an external source record. |

`ContentSourceOption` is the picker-facing representation. It includes a required `id`, `type`, and `title`, with optional summary, URL, publication date, image, and owning platform display name. Events, podcasts, and webinars may use UUID strings, while other sources may use numeric identifiers.

`platform_display_name` is especially important for unscoped pickers: records from different platforms can share a title and summary, and development URLs may resolve to the same local origin. The platform display name gives the user an explicit ownership cue.

## Type Relationships And Data Flow

The main relationship is campaign-centered, but content and media can also exist without a campaign because both use nullable `campaign_id` values.

```mermaid
flowchart TD
    SourceOption["Content Source Option"] --> CampaignSource["Campaign Content Source"]
    CampaignSource --> Campaign["Marketing Campaign"]
    Campaign --> WrittenContent["AI Content"]
    Campaign --> GeneratedMedia["AI Media"]
    WrittenContent --> Channel["Distribution Channel"]
    GeneratedMedia --> Channel
    WrittenContent --> Review["Review and Approval"]
    GeneratedMedia --> Review
    Review --> Publish["Publish or Revise"]
    GeneratedMedia --> Dimensions["Media Dimensions"]
```

A typical workflow is:

1. A source picker presents `ContentSourceOption` values.
2. The selected source is reduced to `CampaignContentSource` and stored on a `MarketingCampaign`.
3. Generation produces `AIContent` and/or `AIMedia`, optionally linked by `campaign_id` and `workflow_id`.
4. Editors update status, feedback, settings, or custom instructions.
5. Written content is selected directly with `selected_for_publish`; media is selected through attachment to a selected post.
6. The publishing workflow records external identifiers, URLs, timestamps, and optional comment identifiers.

## Nullability And Optionality

The contracts distinguish several kinds of absence:

- `null` generally means the database column is present but currently has no value.
- An optional property may be omitted by a partial or picker-facing payload.
- An empty array means the collection is present and contains no entries.
- `unknown` means the field exists but its structure is intentionally owned by another workflow or hub.

Consumers should not assume that nullable IDs, URLs, settings, metadata, timestamps, or feedback are populated. In particular, source records can be absent for `from_scratch` campaigns, and content or media can be generated outside a campaign.

## Consumer Guidance

- Treat the string unions as closed vocabularies when rendering status controls and source selectors.
- Preserve unknown settings, metadata, and feedback rather than narrowing them to an assumed local shape.
- Use `media_type` through the shared media-type utilities instead of duplicating literal checks; the source code explicitly recommends `isVideoMedia`, `isImageMedia`, and `MEDIA_TYPE` for media row comparisons.
- Do not add a media-level publish-selection flag. Follow the post-attachment rule represented by the existing contract.
- Treat `id` values in `ContentSourceOption` as `number | string`; do not parse UUID-like identifiers as numbers.
- Keep URLs and external IDs separate: a publication may have an external identifier, a URL, both, or neither while it is still in progress.
- Use `url_injection_preference` together with `external_comment_id` when supporting comment-based link placement.

## Non-Responsibilities And Extension Boundaries

The module intentionally leaves the following to other layers:

- Database schemas and migrations enforce the authoritative check constraints.
- API clients decide how records are fetched and serialized.
- Workflow services decide how statuses transition and how feedback is interpreted.
- Media utilities determine whether a media row is an image or video at runtime.
- Publishing integrations decide how channel IDs, external IDs, URLs, and comments are exchanged.
- Feature-specific settings define the contents of the open-ended settings and metadata records.

When adding a field, preserve the database-shaped intent documented in the source file. When adding a new vocabulary value, update the corresponding union and every producer, consumer, validation rule, and persistence constraint that depends on it.

## Summary

Types Marketing is the shared contract for OpenFrame's marketing data flow. `MarketingCampaign` provides campaign context and generation controls, `AIContent` models written outputs and their publication lifecycle, `AIMedia` models generated or supplied assets, and the source types connect campaigns to reusable product and community material. Together, these definitions keep frontend marketing features aligned without embedding persistence or workflow implementation in the type layer.
