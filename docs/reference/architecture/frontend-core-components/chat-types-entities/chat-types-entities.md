# Chat Types Entities

## Purpose

The Chat Types Entities module defines the TypeScript wire contracts for structured records rendered inside chat. It sits between server-side retrieval and chat presentation: data sources produce entity-shaped rows, transport and message layers carry those rows, and entity-card components render them as compact cards or detail links.

The module is type-only at its boundary except for `formatInvestorUpdatePeriod`, a pure date formatter. It deliberately does not own database access, visibility filtering, row transformation, navigation, or card rendering. Those responsibilities remain with the host application and the corresponding chat-card components.

The module contains seven entity families:

- Data-room documents
- GitHub activity
- HubSpot tickets
- Investor updates
- Onboarding guides
- Unified programs, including events, podcasts, and webinars
- Roadmap items and Slack messages

## Architectural Position

```mermaid
flowchart LR
    Sources["RAG tables and content APIs"] --> Projection["Server-side projection and redaction"]
    Projection --> Contracts["Chat Types Entities"]
    Contracts --> Messages["Chat message and transport types"]
    Contracts --> Cards["Entity-card components"]
    Cards --> Navigation["Internal or external destination"]
    Contracts --> Queries["List and detail query responses"]
```

The contracts are intentionally presentation-aware where that is required by a card, but they are not component props. For example, `HubspotTicketItem` contains status and customer-display fields because the ticket card needs them, while `SlackMessageItem` omits reactions and thread objects because the chat card does not render them.

## Design Principles

### Stable Wire Shapes

Every card-oriented entity has a required `id` and `title`. Optional fields represent source-system incompleteness, redaction, or a projection that was not able to resolve a value. Consumers should treat `null` and `undefined` as normal wire states rather than assuming a complete database row.

### Source-Specific Semantics

The interfaces preserve source identifiers and distinctions needed by the UI:

- `sourceRepo` selects the data-room badge and destination behavior.
- `kind` distinguishes commits, pull requests, and reviews.
- Ticket status and priority drive labels, sorting, and badge presentation.
- Program-specific identifiers retain the originating event, podcast, or webinar system.
- Roadmap fields preserve ClickUp taxonomy, voting, visibility, and synchronization state.

### Redaction at the Boundary

Server-side readers should redact fields before sending rows to clients. The common shape can therefore support multiple viewing variants without creating separate client contracts. HubSpot tickets are the clearest example: customer-company and UI URL values may be absent for anonymous and self-service viewers.

### Generic Reuse

The program system uses `BaseProgramItem`, `ProgramConfig`, and generic list/detail responses to let one set of UI components work across events, podcasts, and webinars while retaining source-specific extensions.

## Entity Contract Map

| Entity family | Primary source or use | Main card concern |
|---|---|---|
| `DataRoomDocCardItem` | Data-room documents and indexed OpenFrame documentation | Resolve a document title, preview, badge, and destination |
| `GitHubActivityItem` | GitHub commits, pull requests, and reviews | Display activity kind, repository, timestamp, and link |
| `HubspotTicketItem` | HubSpot ticket projections | Display status, priority, customer context, and redacted links |
| `InvestorUpdate` | Investor-update content and API reads | Represent editorial content, metrics, visibility, media, and author data |
| `OnboardingGuide` | Onboarding-guide content and API reads | Represent ordered guide content, media, tags, and platform associations |
| `BaseProgramItem` and variants | Luma, Podbean, and Livestorm program data | Normalize events, podcast episodes, and webinars for shared UI |
| `RoadmapItem` | ClickUp roadmap projection | Display status, votes, ownership, media, and public/internal state |
| `SlackMessageItem` | Slack message RAG projection | Display a sanitized message preview and permalink |

## Data Flow

```mermaid
sequenceDiagram
    participant Reader as "Server Reader"
    participant Mapper as "Projection Mapper"
    participant Chat as "Chat Transport"
    participant Card as "Entity Card"
    Reader->>Mapper: Read source row or content record
    Mapper->>Mapper: Normalize fields and redact restricted values
    Mapper->>Chat: Emit entity-shaped payload
    Chat->>Card: Deliver typed card data
    Card->>Card: Render badges, preview, and metadata
    Card->>Reader: Follow resolved or external destination when selected
```

## Data-Room Documents

### `DataRoomDocCardItem`

Defined in `chat/types/entities/data-room-doc.ts`, this is the reduced wire shape used by the data-room document card. It supports both `data_room_documents` rows and indexed `openframe-docs` markdown rows.

| Field | Type | Meaning |
|---|---|---|
| `id` | `string` | Document UUID or external identifier |
| `title` | `string` | Display name |
| `path` | `string \| null` | Path within the data room |
| `preview` | `string \| null` | Optional short content preview, approximately 200 characters |
| `url` | `string \| null` | Resolved data-room URL, when available |
| `sourceRepo` | `string \| null` | RAG table identifier used to choose the source badge and routing behavior |

`sourceRepo` is not merely descriptive. A value such as `openframe-docs` or `data-room-docs` allows the card and shared destination resolver to distinguish documentation from data-room content. When it is absent, presentation falls back to a generic Data room label.

## GitHub Activity

### `GitHubActivityItem`

Defined in `chat/types/entities/github-activity.ts`, this contract unifies three activity forms under one card shape:

```typescript
 type GitHubActivityKind = 'commit' | 'pull_request' | 'pr_review'
 type PrReviewState =
   | 'APPROVED'
   | 'CHANGES_REQUESTED'
   | 'COMMENTED'
   | 'DISMISSED'
   | 'PENDING'
```

`GitHubActivityItem` contains an `id`, a display `title`, an optional `owner/repo` value, an update timestamp, a URL, and an optional `kind`. When omitted, `kind` is interpreted as `commit` by the card contract. The same title field can therefore represent a commit message, pull-request title, or review state.

The declared `PrReviewState` is the supported review-state vocabulary for consumers that need state-specific styling. The item itself retains a compact `title` projection rather than embedding a full GitHub API object.

## HubSpot Tickets

### `HubspotTicketItem`

Defined in `chat/types/entities/hubspot-ticket.ts`, this contract is shared by full, anonymous, and self-service card variants. The server-side indexer is responsible for removing restricted values before delivery.

Core fields include:

- `id` and `title` for identity and subject.
- `preview` for a sanitized body excerpt.
- `status` for canonical workflow state such as `NEW`, `IN_PROGRESS`, `WAITING`, or `CLOSED`.
- `statusLabel` for a human-readable pipeline-stage label, with canonical status as the fallback.
- `priority` for severity values such as `LOW`, `MEDIUM`, `HIGH`, or `URGENT`.
- `customerCompany` for full-viewer context.
- `customerEmail` for confirming the ticket identity, especially in proxy-authenticated flows.
- `dateUpdated` for sorting and recency display.
- `url` for the HubSpot UI destination when the viewer is allowed to use it.

The interface intentionally does not encode the viewer variant. A consumer should use field presence and server-provided redaction rather than infer access from the TypeScript type.

## Investor Updates

### Content Model

`InvestorUpdate` represents both the chat card payload and reads from the investor-update API. It combines editorial content, publication metadata, video assets, metrics, visibility controls, author information, SEO fields, and audit fields.

`MetricEntry` describes a current numeric value, an optional previous value, an optional percentage change, and visibility (`public` or `internal`). `HighlightEntry` uses the same visibility vocabulary for a title and optional description. `InvestorUpdateHighlights` groups highlights into key highlights, product milestones, community updates, upcoming priorities, and financial notes.

`financials` and `metrics_snapshot` are dictionaries of named metrics. `content_refs` associates the update with shared content references. `section_visibility` lets readers decide which sections can be shown for a given audience.

### `formatInvestorUpdatePeriod`

`formatInvestorUpdatePeriod(start, end, options)` is the module's only runtime helper. It:

1. Returns an empty string when both endpoints are missing.
2. Formats dates through the shared timezone-aware formatter, pinned as content dates.
3. Uses short month-and-year output by default, such as `Mar 2025`.
4. Supports long month names through `monthFormat: 'long'`.
5. Represents a missing or unreadable endpoint as `?`.
6. Joins endpoints with ` - `.

This keeps period formatting deterministic and free from database or state access.

## Onboarding Guides

### `OnboardingGuide`

`OnboardingGuide` represents a guide row and the data needed by the onboarding-guide card and API reads. Its ordering model uses `section`, `section_order`, and `step_order`, allowing clients to group and sort guides without reconstructing ordering from presentation labels.

The body and media fields support text, transcripts, SRT captions, formatted AI transcripts, primary and highlight videos, thumbnails, video duration, source metadata, and `VideoTeaser` bites. `main_video_url` and `youtube_url` are independent sources; a reader or detail view can select whichever is populated.

The model also includes:

- Optional absolute `url` destination.
- Featured and Open Graph images.
- SEO metadata.
- Publication workflow and AI effort metadata.
- Optional entity tags.
- Optional multi-platform junction rows with featured ordering.
- Creation and update audit fields.

### Query Shapes

`OnboardingGuideFilters` supports status, search, section, platform, pagination, and an ID allow-list. `OnboardingGuideListResponse` returns `data` and `count`. `OnboardingGuideSectionSummary` supplies a section label, display order, and count for navigation or grouped summaries.

## Unified Programs

### Source Rows and Normalized Items

The program types file defines raw database row contracts and normalized card/detail contracts for three program types:

```mermaid
flowchart TD
    Luma["Luma event row"] --> Event["Event item"]
    Podbean["Podbean episode row"] --> Podcast["Podcast item"]
    Livestorm["Livestorm webinar row"] --> Webinar["Webinar item"]
    Event --> Base["Base program item contract"]
    Podcast --> Base
    Webinar --> Base
    Base --> Generic["Generic program list and detail UI"]
```

`LumaEventRow`, `PodcastEpisodeRow`, and `WebinarRow` model source rows with optional fields for partial queries. `ProgramHost` is shared by all three and captures identity, contact, avatar, biography, and role information.

`BaseProgramItem` normalizes the common display fields: `id`, `title`, `description`, `cover_url`, `date`, optional timezone, optional external URL, and hosts. Platform association is intentionally not represented as a singular field on the normalized item; callers provide the platform-aware destination separately.

### Program Variants

- `EventItem` adds Luma identity, end time, location, coordinates, meeting and event URLs, guest count, visibility, and deletion state.
- `PodcastItem` adds Podbean identifiers, audio and video sources, media type, duration, publication state, podcast URL, overrides, transcript processing, video bites, SEO data, and AI confidence values.
- `WebinarItem` adds Livestorm identity, registration and schedule fields, recording source, display overrides, transcript processing, video bites, SEO data, and AI confidence values.

### Configuration and Responses

`ProgramConfig<T>` is the configuration-driven abstraction for generic program components. It specifies the program type, labels, date field, backing table, API endpoint, icons, external-link label, detail route, sorting, navigation visibility, platform fallback, cover aspect, and whether cards show hosts or galleries.

`ProgramLabels` supplies the singular, plural, upcoming, archive, and empty-state copy. `ProgramListResponse<T>` returns `items`, `count`, and optional `hasMore`; `ProgramItemResponse<T>` returns one item plus optional `ProgramMedia`. `ProgramMedia` supports image, video, and audio assets with ordering and timestamps.

`ProgramFilter` supports upcoming, past, or all records with pagination and search. `AdminProgramFilter` adds deletion inclusion and explicit sorting controls.

## Roadmap Items

### `RoadmapItem`

`RoadmapItem` is the typed projection for the chat roadmap card and public roadmap reads. It preserves ClickUp-derived fields including status and color, icon, Figma URL, screenshots, target version, quarter, ClickUp URL, and vote counts.

Optional `team` and `isPublic` fields are audience-sensitive. Public readers may omit `isPublic` because they already receive public items only; internal readers may receive it so the card can distinguish announced work from team-only planning.

`customItemId` retains the ClickUp task-type taxonomy identifier. It is used by the card to select type-specific icons. Assignees intentionally expose display identity and avatar only, not email.

### `RoadmapStaleness`

`RoadmapStaleness` reports synchronization health with `lastSyncedAt` and `staleSinceMs`. The latter allows the UI to express duration since the roadmap became stale without embedding synchronization logic in the card.

## Slack Messages

### `SlackMessageItem`

`SlackMessageItem` is a deliberately minimal post-RAG projection. It contains an identifier, display title, sanitized preview, optional channel, update timestamp, and Slack permalink.

It should not be confused with the broader Slack feature message type. Reactions, thread structures, and user objects are intentionally excluded because the chat card only needs enough information to identify and link the matching message.

## Integration Guidance

### Producers

Producers should map source rows to the smallest applicable contract, preserve source identifiers, normalize timestamps consistently, and redact restricted fields before serialization. Do not pass raw database rows when a card only needs a projection.

### Consumers

Consumers should:

- Handle optional and nullable values defensively.
- Use discriminators such as `kind`, `media_type`, and `ProgramType` instead of guessing from field presence.
- Treat URLs as destinations supplied by the server and avoid reconstructing them from user-controlled labels.
- Use visibility fields before rendering investor-update metrics or highlights.
- Use `statusLabel` when present and canonical status as fallback for ticket presentation.
- Keep source-specific transforms outside this shared contract module.

### Compatibility Considerations

These interfaces are published through the frontend core package and can be consumed by downstream applications. Renaming fields, tightening nullable fields, changing discriminated unions, or changing redaction semantics is a cross-package compatibility change. Additive optional fields are generally safer than changing required fields, but the corresponding card and server projection must still be updated together.

## Source Files

The module's contracts are distributed across these repository-relative files:

- `openframe-frontend-core/src/components/chat/types/entities/data-room-doc.ts`
- `openframe-frontend-core/src/components/chat/types/entities/github-activity.ts`
- `openframe-frontend-core/src/components/chat/types/entities/hubspot-ticket.ts`
- `openframe-frontend-core/src/components/chat/types/entities/investor-update.ts`
- `openframe-frontend-core/src/components/chat/types/entities/onboarding-guide.ts`
- `openframe-frontend-core/src/components/chat/types/entities/program-types.ts`
- `openframe-frontend-core/src/components/chat/types/entities/roadmap-item.ts`
- `openframe-frontend-core/src/components/chat/types/entities/slack-message.ts`
