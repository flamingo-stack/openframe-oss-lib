# Card Presentation

The Card Presentation sub-module contains the pure visual components and shared card anatomy used by chat, related-content rails, and larger content surfaces. These components receive already-resolved data and links so they can be reused without coupling to a particular host application.

## Compact Cards

`GenericEntityCard` is the fallback for records with a title, preview, subtitle, facts, optional badge, update date, and optional destination. `HubspotTicketCard` adds priority, lifecycle status, customer identity, and row or compact variants. `SlackMessageCard` adds the Slack glyph, channel extraction, preview, and date. `ChatTicketItem` is the interactive ticket-list row with canonical status resolution, unread styling, linked-work status, and a fixed-height loading form.

Campaigns, documents, and other records use the same compact-card utility classes. `DataRoomDocCard` requires a pre-resolved provenance badge so a missing source mapping cannot silently mislabel private content. `DeletedDataCard` is intentionally non-interactive and preserves a visible tombstone.

## Shared Content Anatomy

`ContentCardFrame` centralizes the rounded border, transparent card surface, hover accent, shadow, clipping, and loading-frame variant. `EntityPortraitCard` builds a fixed three-zone rail card: media, title, and person footer. Wide covers use `object-cover`; non-wide covers are contained on an edge-sampled background. `BlogImagePlaceholder`, `CoverImageTile`, and the cover fallback hooks provide generated-cover behavior without duplicating image failure handling.

`EntityAuthorCard` provides a responsive metadata grid with value cells, publication date, author identity, avatar, and optional cells. `EmployeeEntryCard` is the common engine for people-hub entries; `WhatIShippedCard` and `HowIWorkCard` only bind their date and optional badge fields.

## Presentation Data Flow

```mermaid
flowchart LR
    Row["Hydrated record row"] --> Mapping["Type-specific field mapping"]
    Mapping --> Anatomy["Shared card anatomy"]
    Anatomy --> Cover["Cover or generated placeholder"]
    Anatomy --> Badges["Status and provenance badges"]
    Anatomy --> Meta["Title, summary, author, and date"]
    Anatomy --> Anchor["Resolved anchor props"]
```

## Loading Contract

Most presentation components use `useLoadingScope` and provide an explicit loading prop where appropriate. Skeletons reuse the loaded component's zones and labels so the transition does not change the card's basic geometry. Optional data is marked separately, allowing a skeleton to reserve the common structure without implying that every record has every field.

## Source Files

- [content-card-frame.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/content-card-frame.tsx)
- [entity-portrait-card.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/entity-portrait-card.tsx)
- [entity-author-card.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/entity-author-card.tsx)
- [employee-entry-card.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/employee-entry-card.tsx)
