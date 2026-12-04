# Chat Entity Cards

## Overview

The Chat Entity Cards module is the presentation and dispatch layer for records embedded in chat messages. It turns a `ChatRef` into a compact, accessible card, a loading placeholder, a tombstone, an inline chip, or an expandable media surface. The module is part of the frontend component library published as `@flamingo-stack/openframe-frontend-core`.

The module deliberately separates **data and routing decisions** from **presentation**. Host applications resolve destinations, platform behavior, optional OG placeholders, and richer domain-specific props. Cards then render the supplied data without recreating application navigation rules.

## Responsibilities

- Render compact cards for content, tickets, documents, people-hub entries, roadmap items, integrations, and financial records.
- Dispatch record types through one `CHAT_CARD_REGISTRY`.
- Hydrate fetch-backed records through `useChatCardItem` while preserving a stable loading shape.
- Resolve the record destination once and reuse it for cards, chips, anchors, and click handling.
- Provide safe same-tab and new-tab behavior through the chat runtime.
- Promote playable video into an expandable block-level disclosure.
- Preserve conversation integrity with visible failure cards and deleted-record tombstones.
- Keep card dimensions and skeletons aligned across responsive surfaces.

## Architecture Overview

```mermaid
flowchart LR
    Message["Chat message with record reference"] --> Dispatch["renderChatInlineEntityCard"]
    Dispatch --> Registry["CHAT_CARD_REGISTRY"]
    Registry --> Loader["ChatCardLoader"]
    Loader --> Destination["Resolve destination once"]
    Destination --> Hydrate["Fetch full record when required"]
    Hydrate --> Skeleton["Type-specific skeleton"]
    Hydrate --> Card["Compact entity card"]
    Card --> Navigation["RecordNavWrap and runtime navigation"]
    Hydrate --> Disclosure["Optional video disclosure"]
    Registry --> RefOnly["Ref-only tombstone or embedded video"]
    RefOnly --> Block["BlockCard or compact pill"]
```

## Core Design Principles

### One Registry, One Dispatch Path

`CHAT_CARD_REGISTRY` is the source of truth for supported record types. Each entry supplies a human label, optional hydration type, a skeleton, optional disclosure kind, and a render function. Adding a card type therefore requires a registry entry rather than a second switch scattered across chat surfaces.

The registry supports several families:

- Ref-hydrated integrations such as GitHub, Slack, HubSpot, and financial records.
- Content rows such as blog posts, case studies, customer interviews, releases, programs, and guides.
- Work records such as roadmap items, delivery items, and internal tasks.
- Ref-only records such as deleted data and self-describing embedded video.
- People-hub entries such as What I Shipped, How I Work, and AI prompts.

### Presentation Is Pure Where Possible

Reusable cards accept minimal item shapes and pre-composed link properties. They do not discover routes, infer the active platform, or fetch their own records. This keeps cards portable across the chat shell, related-content rails, dashboards, and embedded consumers.

### Destination Resolution Is Centralized

`useRecordDestination` combines the known `ChatRef`, any hydrated row, and the chat runtime to produce the canonical URL, target platform, document path, host-route flag, and new-tab decision. `RecordNavWrap` then intercepts primary anchor clicks and delegates to the runtime navigation executor while allowing modifier clicks and external browser behavior to remain native.

This prevents a card and its inline record chip from disagreeing about where the same record opens.

### Loading and Failure Are Visible States

Cards use shared loading scopes and type-specific skeletons. A failed or missing hydration does not silently disappear: `CardLoadFailure` identifies whether the record failed to load, was not loadable, or was not found. A deleted entity uses `DeletedDataCard` so the conversation still shows what was removed.

## Data Flow

```mermaid
sequenceDiagram
    participant Message as Chat message
    participant Loader as ChatCardLoader
    participant Runtime as Chat runtime
    participant API as Card API
    participant Card as Card renderer

    Message->>Loader: Provide ChatRef
    Loader->>Runtime: Resolve destination and tab policy
    Loader->>API: Fetch by content reference and id
    API-->>Loader: Return row, loading state, or failure
    Loader->>Card: Render skeleton or mapped card
    Card-->>Runtime: Route primary anchor click
    Runtime-->>Message: Navigate or close chat panel
```

## Sub-Modules

The detailed documentation is split by responsibility:

- [Dispatch and Navigation](dispatch-and-navigation.md) covers the registry, hydration, destination resolution, menus, chips, and runtime click routing.
- [Card Presentation](card-presentation.md) covers compact entity cards, tickets, documents, Slack, campaigns, design docs, and shared card frames.
- [Disclosure and Media](disclosure-and-media.md) covers block sentinels, video cards, video extraction, expandable panels, and media safety.
- [Employee and Portrait Cards](employee-and-portrait-cards.md) covers employee-entry bindings, author metadata, portrait cards, and image placeholders.
- [Shared Card Utilities](shared-card-utilities.md) covers link attributes, OG placeholders, product-release defaults, task icons, and vote controls.

## Card Families

### Compact Record Cards

Compact cards are optimized for chat density. They usually expose a title, a short preview or metadata line, a source or type icon, optional status badges, and an external-link affordance. `GenericEntityCard`, `DataRoomDocCard`, `CampaignCardAdmin`, `SlackMessageCard`, and `HubspotTicketCard` demonstrate the pure-presentation pattern.

### Content Cards

Blog posts, case studies, customer interviews, investor updates, onboarding guides, product releases, and programs use a common compact shell in dispatch. Their row-specific mapping selects the title, summary, cover, status, and type icon. OG placeholders are optional and supplied by the host through `ChatCardDispatchExtras`.

### Work and Support Cards

Roadmap, delivery, and internal-task records use status pills and type-aware icons. `TaskTypeIcon` maps canonical custom item identifiers to meaningful task glyphs. `ChatTicketItem` is a fixed-height interactive ticket row with unread, linked-work, status, and loading states.

### Employee Entries

`EmployeeEntryCard` is the shared engine for What I Shipped, How I Work, and AI prompts. Thin bindings format their date fields and add domain badges while preserving one card anatomy for dashboard and related-content surfaces.

### Author and Portrait Surfaces

`EntityAuthorCard` renders publication metadata and authors in a responsive cell grid. `EntityPortraitCard` provides the fixed media, title, and person zones used by content rails. Both components define their skeleton geometry from the same layout constants as their loaded states.

## Video Disclosure Model

Video is not automatically expanded when a card hydrates. A registry entry may declare the `VIDEO` disclosure kind, or dispatch may discover playable metadata on the fetched record. The card keeps a stable footer action slot and mounts the player only after the reader selects “Watch video”. Closing unmounts the player after its collapse transition.

```mermaid
flowchart TD
    Record["Fetched record"] --> Detect{{"Playable video present?"}}
    Detect -->|"No"| Compact["Render compact card"]
    Detect -->|"Yes"| Action["Reserve Watch video action"]
    Action --> Toggle{{"Reader opens disclosure?"}}
    Toggle -->|"No"| Compact
    Toggle -->|"Yes"| Player["Render ChatVideoEntityCard"]
    Player --> Section["EntityVideoSection"]
    Section --> Sources["YouTube, Mux, or approved media source"]
```

`ChatVideoEntityCard` reuses `EntityVideoSection`, so chat receives the same full-video/highlights behavior, posters, captions identity, and playback routing as detail pages without duplicating title or summary content already shown in the chat card.

## Navigation and Security Boundaries

- Card components receive safe, pre-composed anchor properties where they own an anchor.
- `useEntityCardLink` derives `target` and `rel` from the runtime when explicit attributes are absent, and pairs new-tab targets with safe rel values.
- `RecordNavWrap` ignores clicks on nested buttons and allows modifier clicks to follow native browser behavior.
- Data-room provenance labels are supplied explicitly or reduced to a neutral “Document” label; the card never guesses sensitive provenance.
- Embedded MP4 markers are decoded only for HTTPS URLs. External media is passed through the external-media notice rather than being silently loaded.
- Broken hydration renders a visible failure card rather than an apparently valid but incomplete answer.

## Loading, Accessibility, and Layout Contracts

- Loading rows are inert elements where an interactive button would be misleading.
- Skeletons reserve the same major zones as loaded cards to reduce layout shift.
- Buttons and disclosure actions expose accessible names and expanded state.
- Cards avoid nested interactive elements: owner actions are not combined with whole-card anchors.
- Fixed-height ticket rows, portrait zones, and metadata grids keep lists aligned across responsive breakpoints.
- Cover-image failures hide the broken image so the card background remains clean.

## Extension Guide

To add a new chat entity card:

1. Define the smallest item or ref shape the card needs.
2. Keep route composition and host-specific decisions outside the presentation component.
3. Add a loading form with the same major geometry as the loaded card.
4. Add a registry entry with a label, hydration type, skeleton, and render function when applicable.
5. Reuse `EntityMingoCard`, the compact card classes, or an existing shared card engine before creating new layout primitives.
6. Declare a disclosure kind only when the record can expose user-requested expandable content.
7. Ensure the card and its corresponding record chip use the same destination resolution path.
8. Test unknown, loading, not-found, failed, deleted, external-link, and modifier-click states.

## Runtime Integration

The module is consumed by the frontend chat shell and is published within `@flamingo-stack/openframe-frontend-core` version `0.0.108` in this repository's ecosystem metadata. It also participates in the library's broader chat type, message, context-item, and runtime layers. Those surrounding layers provide the `ChatRef`, message rendering, runtime navigation, and API contracts; this module owns the card-specific mapping and presentation behavior.
