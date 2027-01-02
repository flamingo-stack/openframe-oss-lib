# Media and Disclosure

The Media and Disclosure sub-module keeps video content available without making every chat answer expand unexpectedly. It defines a capability registry, a reusable disclosure action, and a player that delegates to the shared entity-video implementation.

## Disclosure Model

`CHAT_CARD_DISCLOSURE` currently defines `VIDEO`. `CHAT_CARD_DISCLOSURES` owns the closed and open labels, icon, source extraction, and rendering function. `chatCardDisclosureOf` scans a fetched record and returns the first supported content reference.

The `useChatCardDisclosure` hook returns two nodes: a footer action and a panel. The action reserves its space in loading states, prevents a nested card link from navigating, and exposes `aria-expanded`. The panel uses `useCollapsible`, mounts after the first open, and unmounts after the close transition so a hidden player cannot continue playing.

## Video Metadata

`videoFromItem` accepts both ChatRef metadata and content-row columns. It checks `videoUrl`, `youtubeUrl`, `highlightVideoUrl`, and poster fields, then merges playable values into a `ChatRef`. A record with no playable URL produces no disclosure content.

`ChatVideoEntityCard` reads the normalized metadata and delegates to `EntityVideoSection`. The chat version intentionally omits the title, summary, ask action, and video bites because the compact record card and assistant text already provide those affordances.

## Self-Describing Videos

The dispatch layer supports marker IDs for embedded videos:

- An 11-character marker is treated as a YouTube ID.
- `mux-...` becomes a fixed Mux HLS URL.
- `mp4-...` decodes a base64url payload only when it contains an HTTPS URL.

Undecodable IDs are not passed to a player. They follow the ordinary card path and can degrade to visible text or a failure state. External MP4 media is subject to the media-origin policy and can render an external-media notice instead of autoplaying content.

## Interaction Flow

```mermaid
sequenceDiagram
    participant Card as "Entity card"
    participant Disclosure as "Disclosure hook"
    participant Section as "Entity video section"
    participant Player as "Video player"

    Card->>Disclosure: reserve Watch video action
    Disclosure-->>Card: closed action and no panel
    Card->>Disclosure: reader requests open
    Disclosure->>Section: mount normalized ChatRef
    Section->>Player: choose YouTube or Mux route
    Player-->>Section: render poster, captions, and controls
    Card->>Disclosure: reader requests close
    Disclosure-->>Section: animate and unmount after transition
```

## Source Files

- [chat-card-disclosure.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/chat-card-disclosure.tsx)
- [chat-video-entity-card.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/chat-video-entity-card.tsx)
- [block-card.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/block-card.tsx)
