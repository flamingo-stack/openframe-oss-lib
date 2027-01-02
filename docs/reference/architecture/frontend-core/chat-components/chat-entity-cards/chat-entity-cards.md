# Chat Entity Cards

The Chat Entity Cards module is the presentation and dispatch layer for records embedded in OpenFrame chat. It turns a `ChatRef` into a compact, navigable card, a record chip, a loading skeleton, an explicit failure state, or an expandable media disclosure. The module is part of the `frontend-core` package and is designed to remain portable across hosts: navigation, URL composition, and host-specific data builders are supplied through the chat runtime or explicit options rather than embedded in individual cards.

## Purpose and Scope

Chat Entity Cards solves four related problems:

- **Record presentation:** show tickets, documents, campaigns, content, roadmap work, employee entries, integrations, and other entities in a consistent compact format.
- **Canonical dispatch:** map each registered document type to its hydration route, skeleton, renderer, optional media disclosure, and user-facing label.
- **Navigation consistency:** resolve a destination once and reuse it for the card anchor, runtime navigation, record chip, target, and menu actions.
- **Progressive rendering:** keep card dimensions stable during loading, reveal media only when requested, and show visible failure cards instead of silently removing broken records.

The module deliberately separates pure presentation components from the runtime-aware dispatcher. Components such as `GenericEntityCard`, `HubspotTicketCard`, and `SlackMessageCard` receive data and anchor props. `dispatch.tsx` owns registry lookup, hydration, destination resolution, menu composition, and the chat runtime boundary.

## Architecture Overview

```mermaid
flowchart TD
    ChatMessage["Chat message with record reference"] --> RecordChip["Record chip in sentence"]
    ChatMessage --> InlineDispatch["renderChatInlineEntityCard"]
    InlineDispatch --> Registry["CHAT_CARD_REGISTRY"]
    Registry --> Loader["ChatCardLoader"]
    Loader --> Destination["Resolve destination and target"]
    Loader --> Hydration["Fetch full item by type and id"]
    Hydration --> Skeleton["Type-specific skeleton"]
    Hydration --> Card["Compact entity card"]
    Card --> Menu["Record actions menu"]
    Loader --> Disclosure["Optional media disclosure"]
    Disclosure --> Video["ChatVideoEntityCard"]
    RecordChip --> SharedDestination["Shared record destination"]
    SharedDestination --> Menu
```

## Component Groups

The module is organized into four functional groups:

| Group | Responsibility | Main entry points |
| --- | --- | --- |
| Dispatch and hydration | Registry, fetch lifecycle, destination resolution, actions, failure states | `dispatch.tsx` |
| Compact entity cards | Type-specific record summaries and loading forms | `generic-entity-card.tsx`, `hubspot-ticket-card.tsx`, `slack-message-card.tsx`, `chat-ticket-item.tsx` |
| Content and portrait cards | Larger content cards, cover handling, authors, people entries, shared frames | `content-card-frame.tsx`, `entity-portrait-card.tsx`, `employee-entry-card.tsx`, `entity-author-card.tsx` |
| Navigation and media | Runtime-aware links, record chips, video disclosures, placeholder URLs | `use-content-card-link.ts`, `use-entity-card-link.ts`, `record-chip.tsx`, `chat-card-disclosure.tsx` |

Detailed documentation is grouped as follows:

- [Dispatch and Registry](chat_entity_cards/dispatch_and_registry/dispatch_and_registry.md)
- [Card Presentation](chat_entity_cards/card_presentation/card_presentation.md)
- [Media and Disclosure](chat_entity_cards/media_and_disclosure/media_and_disclosure.md)
- [Navigation and Loading](chat_entity_cards/navigation_and_loading/navigation_and_loading.md)

## End-to-End Rendering Flow

```mermaid
sequenceDiagram
    participant Message as "Chat message"
    participant Dispatch as "Entity card dispatch"
    participant Runtime as "Chat runtime"
    participant API as "Card API"
    participant Card as "Card renderer"

    Message->>Dispatch: record://type/id
    Dispatch->>Runtime: resolve destination and tab policy
    Dispatch->>API: fetch full item by type and id
    API-->>Dispatch: item or failure state
    alt item is loading
        Dispatch-->>Card: type skeleton and reserved footer
    else item is available
        Dispatch->>Card: render compact card
        Card-->>Runtime: primary navigation and menu actions
        opt record carries video
            Card-->>Card: keep disclosure closed until requested
        end
    else item is unavailable
        Dispatch-->>Card: source chip or visible failure card
    end
```

## Registry-Driven Card Types

`CHAT_CARD_REGISTRY` is the module's single source of truth. Each entry supplies a human label and a renderer. Fetch-backed entries also declare `contentRefType` and a skeleton. Entries can opt into a disclosure kind, a bare-inline layout, or a `Display` action instead of `Ask Mingo`.

The registry covers these broad families:

- Ref-shaped integrations and activity: GitHub commits, pull requests and reviews, Slack messages, HubSpot tickets, financial records, tenants, vendors, website pages, and internal graph records.
- Content records: blog posts, case studies, design documents, customer interviews, product releases, investor updates, onboarding guides, programs, and marketing campaigns.
- Work records: roadmap items, delivery items, internal tasks, and tickets.
- Special records: deleted tombstones, FAQ entries, trust-center records, documents, and self-describing video markers.
- Employee content: `What I Shipped`, `How I Work`, and AI prompts.

The renderer preserves a consistent outer contract while allowing each family to map its own title, summary, status, icon, cover, and metadata. The host may provide `buildCoverImageUrl`, program configurations, and a product-release prop builder through `ChatCardDispatchExtras`.

## Navigation Contract

Navigation is intentionally centralized:

1. `useRecordDestination` combines the known `ChatRef`, hydrated row, runtime URL composition, target platform, and host-route rules.
2. `ChatCardLoader` attaches the resolved URL and platform to the final reference.
3. `RecordNavWrap` intercepts primary navigation while preserving a real anchor for hover previews, copying, modifier clicks, and accessibility.
4. `recordMenuActions` and `recordMenuGroups` use the same resolved destination for the card menu and the matching record chip.
5. `useEntityCardLink` and `useContentCardLink` provide the same target and `rel` behavior to reusable card surfaces.

Cards do not invent routes. Pure presentation cards accept pre-composed `anchorProps`; host code remains responsible for routes it owns and for cross-application URL composition.

## Loading, Errors, and Accessibility

Every fetch-backed entry has a skeleton or falls back to a shared information-card skeleton. The loading form reserves the same meaningful slots as the loaded card, including disclosure actions where applicable. This prevents card height changes from causing avoidable layout movement.

Hydration has explicit outcomes:

- A source-backed not-found record becomes a navigable record chip when the source can still provide a destination.
- A transient error renders a visible `FAILED` card.
- A request that never ran renders a visible `Not loadable` card.
- A successful request without the requested item renders a visible `Not found` card.

Interactive card actions stop propagation when necessary, especially disclosure buttons nested inside links. Deleted records render a muted tombstone that preserves conversation history without pretending that the entity remains navigable.

## Media Behavior

Video is handled in two ways:

- A self-describing `video` reference is decoded from its marker ID. Supported markers identify YouTube, Mux, or an HTTPS MP4 URL. Invalid markers fall through to the ordinary loader rather than creating an unsafe player.
- A fetched entity can expose video metadata through canonical row columns or `metadata`. The loader reserves a disclosure action and mounts `ChatVideoEntityCard` only after the reader opens it.

`ChatVideoEntityCard` delegates playback to the shared `EntityVideoSection`, preserving the same full-video and highlight behavior, poster handling, captions identity, and URL routing used by detail pages.

## Integration With Chat Components

Chat Entity Cards sits between the chat message and the rest of `frontend-core`. The chat message and record-card hooks identify references, `chat-ref.types` supplies the transport contract, and the chat runtime supplies navigation and host composition. The dispatch layer consumes shared entity types for documents, employees, releases, trust-center records, Slack messages, tickets, and media. It also reuses shared UI primitives for badges, skeletons, menus, avatars, buttons, and video sections rather than defining parallel visual systems.

The module does not own server-side APIs. Its registry names the hydration types and expects the host's existing card routes and list endpoints to provide the row shape. Host-specific builders enter through `ChatCardDispatchExtras`, while cross-surface behavior such as target selection, source labels, and runtime navigation remains centralized in shared utilities.

## Related Source Files

The implementation lives under `openframe-frontend-core/src/components/chat/entity-cards/` in [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/chat/entity-cards). The most important source files are:

- [dispatch.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/dispatch.tsx)
- [chat-card-disclosure.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/chat-card-disclosure.tsx)
- [content-card-frame.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/content-card-frame.tsx)
- [record-chip.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/record-chip.tsx)

## Maintenance Guidance

When adding a card type, first decide whether its data is already present in the `ChatRef` or must be hydrated. Add the registry entry, renderer, and loading form together. Reuse the shared destination and menu functions rather than composing a second navigation path. If the record carries media, add a disclosure mapping instead of eagerly mounting a player. Finally, preserve the loaded and loading box model so the chat stream remains stable while data arrives.
