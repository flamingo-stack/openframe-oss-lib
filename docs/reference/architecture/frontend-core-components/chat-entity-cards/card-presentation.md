# Card Presentation

The Card Presentation module provides the reusable React presentation layer for chat entity cards in OpenFrame's frontend component library. It turns normalized record data into compact, accessible cards and larger content cards without taking ownership of data fetching, route composition, or application-specific navigation decisions.

The module is intentionally presentation-focused. Callers provide entity data, optional link properties, and any labels that require runtime knowledge. The cards then apply consistent layout, typography, status treatment, loading behavior, and fallback handling across chat surfaces.

## Purpose and Scope

Card Presentation covers the following responsibilities:

- Rendering compact representations of campaigns, tickets, documents, deleted records, generic entities, HubSpot tickets, and Slack messages.
- Rendering a larger design-document card with status, summary, completion, and people metadata.
- Providing a consistent content-card frame for standalone or linked content.
- Providing a block-card sentinel for chat rendering paths that need to distinguish block-level payloads from inline cards.
- Rendering loading states that preserve the geometry of the final card.
- Keeping navigation decisions in the caller through structured anchor-property bundles.
- Preserving conversation integrity when a referenced record has been deleted.

It does not fetch records, resolve application routes, determine tenant-specific destinations, or mutate entity state.

## Module Architecture

The module has three presentation layers:

1. **Composition boundary** — callers resolve records, labels, URLs, and route behavior before invoking a card.
2. **Card-specific presentation** — each card maps a focused entity shape to a compact, row, or full-card layout.
3. **Shared visual primitives** — common classes, badges, icons, skeletons, date formatters, and loading scope utilities keep the cards visually consistent.

```mermaid
flowchart TD
    Caller["Chat dispatcher or application surface"] --> Resolve["Resolve entity data, labels, and routes"]
    Resolve --> Props["Card props and optional anchor props"]
    Props --> Card["Entity card presentation"]
    Card --> Shared["Shared card classes, badges, icons, and skeletons"]
    Card --> Output["Compact card, row, full card, or tombstone"]
```

## Component Inventory

| Component | Primary role | Presentation forms |
|---|---|---|
| `BlockCard` | Sentinel for block-level chat payloads | Non-rendering marker |
| `CampaignCardAdmin` | Compact marketing-campaign card | Linked or static card, loading skeleton |
| `ChatTicketItem` | Interactive ticket list row | Button row or inert loading row |
| `ContentCardFrame` | Shared large-card surface | `article`, `div`, `li`, or `a` |
| `DataRoomDocCard` | Data-room or OpenFrame document card | Linked or static compact card, loading skeleton |
| `DeletedDataCard` | Deleted-record tombstone | Static muted card |
| `DesignDocCard` | Full design-document card | Linked or static full card, loading skeleton |
| `GenericEntityCard` | Fallback card for generic records | Linked or static compact card, loading skeleton |
| `HubspotTicketCard` | HubSpot ticket presentation | Compact card or horizontal row, loading skeleton |
| `SlackMessageCard` | Slack message presentation | Compact card or horizontal row, loading skeleton |

## Data Flow and Ownership Boundaries

The caller owns all information that depends on application context. This includes route construction, cross-application navigation, source-label resolution, and record retrieval. The card owns only the visual interpretation of the supplied values.

```mermaid
sequenceDiagram
    participant Host as Host surface
    participant Resolver as Runtime resolver
    participant Card as Card component
    participant User as User
    Host->>Resolver: Provide record reference
    Resolver-->>Host: Return normalized data and route decisions
    Host->>Card: Pass entity props and optional anchor props
    Card-->>User: Render card content and affordances
    User->>Card: Select linked or interactive card
    Card-->>Host: Invoke supplied link or click callback
```

This separation prevents a reusable card from making assumptions about tenant routes, external integrations, or the location of a viewer surface.

## Shared Presentation Contracts

### Loading Scope

Most cards check `useLoadingScope()` before rendering their normal content. When the scope is active, they return a card-specific skeleton rather than partially populated content. This creates a single loading switch for parent surfaces and allows the final card and its loading form to occupy equivalent space.

`ChatTicketItem` supports both the shared loading scope and an explicit `loading` prop. Its loading branch is an inert `div`, not a button, so a loading row cannot be accidentally activated.

### Link Ownership

Several cards accept an `anchorProps` object containing:

- `href`
- Optional `_blank` target
- Optional `noopener` or `noopener noreferrer` relationship
- Optional anchor click handler

The caller composes these properties. The card applies them to the outer link without resolving internal routes. When no link is available, compact cards render a static presentation with an accessible `No link available` label where applicable.

`GenericEntityCard` and the integration-specific cards also support a sanitized or validated entity URL through `safeHref`. This prevents malformed record URLs from becoming active links.

### Compact Card Geometry

Compact cards use shared layout constants such as the outer card class, text column, title row, metadata row, icon slot, summary, and filler content. These primitives ensure that different record types align when displayed together in a chat transcript.

### Skeleton Geometry

Skeletons reuse the same conceptual slots as their final cards: title, badges, metadata, summary, trailing icon, and avatar areas. This minimizes layout shift while records are being read.

## Card Details

### Block Card

`BlockCardProps` defines two fields:

- `inline` — an optional compact representation for surfaces that can show one inline record.
- `children` — block-level content such as a header, a video section, or another block element.

`BlockCard` does not render its props. It acts as a React element-type sentinel. The chat message renderer can identify the element and extract its `children` when a `renderEntityCard` result must be placed in a block-level region. The defensive `null` return prevents accidental output if the sentinel reaches a normal render path.

```mermaid
flowchart LR
    Renderer["Chat message renderer"] --> Detect["Detect BlockCard element identity"]
    Detect --> Inline["Use inline payload"]
    Detect --> Block["Place children in block-level region"]
```

### Campaign Card Admin

`CampaignCardAdminProps` accepts a campaign, an optional class name, and optional anchor properties. The campaign contract includes:

- `id`
- `name`
- Optional `description`
- Optional `start_date`
- Optional `goals`

The card renders a megaphone icon, campaign name, start date, goal count, and the `Marketing campaign` label. The description occupies the summary row; when absent, a shared filler maintains the compact-card height. With anchor properties it renders as a link; otherwise it renders a static span. The loading branch uses a compact skeleton with title and summary rows.

### Chat Ticket Item

`ChatTicketItem` is the interactive list-row representation of a ticket. Its data contract supports:

- Title, ticket number, category, and relative time.
- A canonical status plus optional display label, lifecycle kind, and custom color.
- An explicit subtitle override.
- An unread state.
- An optional linked-work label.

Status presentation is delegated to the canonical ticket-status utilities. This allows varied input forms such as `ACTIVE`, `active`, or `ACTION_REQUIRED` to resolve to consistent labels and styling. A custom status label changes the visible text without replacing the canonical status interpretation.

Resolved tickets use secondary title styling. Unread tickets use the open-yellow treatment for the subtitle and chevron, and default to the notice `You have a new unread message` unless a subtitle was explicitly supplied. A linked-work tag appears beside the status on larger screens and includes a wrench icon.

The live row is a `Button` with an optional `onClick(ticket.id)`. The loading row preserves the row height, uses text and status skeletons, and removes interactivity.

### Content Card Frame

`ContentCardFrameProps` defines a reusable outer surface for large content cards. The `as` property selects one of `article`, `div`, `li`, or `a`, while link attributes can be passed when the frame itself is a link.

The frame establishes:

- A rounded, clipped surface.
- A border on the page background rather than a second opaque surface.
- Accent border and soft accent shadow on hover.
- An isolated stacking context so scaled covers retain rounded clipping.

`CONTENT_CARD_SKELETON_FRAME_CLASS` provides the equivalent non-interactive frame for loading states.

### Data Room Document Card

`DataRoomDocCard` displays a document-like record using a required, pre-resolved `badgeText`. The item can include a title, path, and preview. The badge is deliberately required because silently defaulting the source label could misrepresent document provenance to an end user.

The card displays:

- Document title and source badge.
- Optional path in a monospace treatment.
- Optional two-line preview.
- An external-link icon when a usable anchor is supplied.

The card renders as a link only when the caller provides anchor properties. Without them, it remains a static compact card. Its skeleton mirrors the title, badge, path, preview, and trailing-icon slots.

### Deleted Data Card

`DeletedDataCard` is a static tombstone for an entity that no longer resolves. It accepts an optional title, entity label, recovery note, and class name.

The component intentionally keeps a visible placeholder in the conversation instead of leaving a gap or dead link. It renders a muted trash icon, a struck-through title, the entity type, and optional recovery guidance. If no title is supplied, it generates a fallback such as `Deleted item` or `Deleted clickup task` from the entity label.

The card performs no lookup and exposes no navigation because the underlying record is gone.

### Design Document Card

`DesignDocCard` is the full-size presentation for a design document. It accepts a `DesignDoc`, an optional `href`, optional external-link attributes, and a class name.

The card derives presentation data through shared design-document utilities:

- `designDocStatusDisplay` resolves the document's status or readiness display.
- `designDocPeople` builds an avatar list with the DRI first, followed by feature leads.
- `designDocMetaLine` formats the DRI and update date.
- `formatCompletionLabelWithBlockers` renders completion and blocker information.

Its layout includes a title and metadata header, responsive status badge, three-line summary, completion caption, and avatar stack. It uses `ContentCardFrame` classes for the outer surface. With a safe link it renders as an anchor; otherwise it renders as a static `div`.

The skeleton reserves the same header, badge, summary, footer, and avatar areas at responsive breakpoints.

### Generic Entity Card

`GenericEntityCard` is the fallback compact card for entities that do not warrant a specialized component. Its item contract includes:

- Required `id` and `title`.
- Optional preview, subtitle, URL, badge, facts, and update date.

The card renders an optional status badge, monospace subtitle, two-line preview, labeled fact pairs, and a localized updated date. It can use caller-supplied anchor properties, the item's safe URL, or a static non-link presentation in that order.

The generic skeleton reserves title, badge, subtitle, preview, fact, and trailing-link-icon areas.

### HubSpot Ticket Card

`HubspotTicketCard` supports `compact` and `row` variants. The item is a normalized `HubspotTicketItem`; the card does not query HubSpot or construct a HubSpot route.

The compact variant displays:

- Ticket title.
- Priority badge, mapped to error, warning, cyan, or default schemes.
- Status badge, mapping closed to success and open to warning.
- Customer email.
- Preview text, with `No description provided.` as the empty-state copy.
- Customer company and updated date metadata.
- External-link affordance when a safe URL exists.

The row variant is a dense horizontal layout with title, preview, status, and date. Both variants have corresponding loading forms. Anchor properties take precedence for navigation; absent anchor properties, a safe entity URL can produce an external link.

### Slack Message Card

`SlackMessageCard` also supports `compact` and `row` variants. It displays Slack-specific identity and context without owning Slack navigation.

The card derives a channel name from `item.channel` when available. If it is absent, `parseChannelFromUrl` extracts the archive channel segment only from valid Slack URLs whose host ends in `.slack.com`; malformed or unrelated URLs return no channel.

The compact variant includes a Slack icon, message title, preview, channel, date, and external-link affordance. The row variant presents the icon, title, preview, channel, and date in a dense horizontal layout. Loading states use either a compact card skeleton or an activity-row skeleton.

## Component Interaction Model

```mermaid
flowchart TD
    Record["Normalized record"] --> Specialized["Specialized card"]
    Record --> Generic["Generic entity card"]
    Specialized --> Compact["Compact presentation"]
    Specialized --> Row["Row presentation"]
    Specialized --> Full["Full content presentation"]
    Compact --> LinkDecision["Caller-provided link or static fallback"]
    Row --> Interaction["Button callback or non-interactive row"]
    Full --> Frame["Content card frame"]
    Generic --> LinkDecision
    LinkDecision --> Accessible["Accessible card surface"]
    Interaction --> Accessible
    Frame --> Accessible
```

## Accessibility and Semantic Behavior

The cards use semantic elements according to interaction needs:

- Linked cards use the shared link component.
- Ticket rows use a button when interactive.
- Loading ticket rows use an inert `div`.
- Unlinked compact cards use a static span with a no-link label where appropriate.
- Full cards can render as an article-like surface or a link through `ContentCardFrame`.
- Status, unread state, and deletion state are expressed through both text and visual styling.
- Truncation and line clamping prevent unbounded record content from breaking chat layouts while preserving titles through native title attributes where implemented.

## Process Flows

### Normal Card Rendering

```mermaid
flowchart TD
    Start["Receive props"] --> Loading{{"Loading scope active?"}}
    Loading -->|"Yes"| Skeleton["Render geometry-matched skeleton"]
    Loading -->|"No"| Normalize["Format dates, statuses, labels, and safe URLs"]
    Normalize --> Link{{"Anchor or callback supplied?"}}
    Link -->|"Yes"| Interactive["Render linked or interactive surface"]
    Link -->|"No"| Static["Render static fallback"]
    Skeleton --> Finish["Return card element"]
    Interactive --> Finish
    Static --> Finish
```

### Deleted Record Rendering

```mermaid
flowchart LR
    Ref["Deleted record reference"] --> Tombstone["DeletedDataCard"]
    Tombstone --> Label["Resolve entity label fallback"]
    Label --> Display["Show muted title, deletion state, and recovery note"]
```

## Integration Guidance

Use this module when the host surface already has the record data and needs a consistent visual representation. Before rendering a card:

1. Normalize the entity into the card's expected item shape.
2. Resolve any application-specific URL, source label, or cross-app route in the host layer.
3. Pass structured anchor properties when the card should be navigable.
4. Use the shared loading scope when a parent surface is waiting for record data.
5. Use a specialized card when the entity has domain-specific status or metadata semantics.
6. Use `GenericEntityCard` when the record only needs title, preview, facts, badge, and date treatment.
7. Use `DeletedDataCard` when the reference is intentionally retained but the target no longer exists.

Do not embed data fetching, route discovery, tenant policy, or integration-specific mutation logic inside a card component.

## Dependency Relationships

The module depends on shared frontend infrastructure for:

- Link adaptation through the frontend link shim.
- Date formatting and display utilities.
- Loading scopes and skeleton primitives.
- Status, palette, tag, avatar, and button UI components.
- Generated brand and product icons.
- Entity and design-document type definitions.
- Compact-card class and sanitization utilities.

At runtime, it is consumed by chat entity-card dispatch and other frontend surfaces that already understand the corresponding record types. The module is part of the published `@flamingo-stack/openframe-frontend-core` package.

## Source Files

The implementation files covered by this documentation are:

- [`block-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/block-card.tsx)
- [`campaign-card-admin.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/campaign-card-admin.tsx)
- [`chat-ticket-item.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/chat-ticket-item.tsx)
- [`content-card-frame.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/content-card-frame.tsx)
- [`data-room-doc-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/data-room-doc-card.tsx)
- [`deleted-data-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/deleted-data-card.tsx)
- [`design-doc-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/design-doc-card.tsx)
- [`generic-entity-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/generic-entity-card.tsx)
- [`hubspot-ticket-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/hubspot-ticket-card.tsx)
- [`slack-message-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/slack-message-card.tsx)

## Summary

Card Presentation is a boundary between domain-aware host code and consistent frontend rendering. Its cards accept prepared data, apply shared visual and loading conventions, and expose navigation only through caller-provided decisions. The result is a cohesive set of chat and content-card surfaces that can represent live, loading, linked, unlinked, interactive, and deleted records without duplicating routing or data-access logic.