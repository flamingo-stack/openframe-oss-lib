# Disclosure And Media

The Disclosure And Media module provides the opt-in media experience for chat entity cards. It detects video metadata on a fetched record, exposes a compact footer action, and renders the selected video below the originating card only after the reader opens it. The module keeps media loading out of the initial card layout and reuses the shared entity video surface for consistent playback, poster, caption, and fullscreen behavior.

The module is implemented in two files:

- [`chat-card-disclosure.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/chat-card-disclosure.tsx) defines disclosure kinds, metadata extraction, the disclosure button, expansion state, and the row/card composition.
- [`chat-video-entity-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/chat-video-entity-card.tsx) adapts a `ChatRef` into the shared `EntityVideoSection` player.

## Purpose And Design Goals

The module addresses four related concerns:

1. **Deferred media rendering** — a video player is mounted only after the reader asks to see it.
2. **Stable card layout** — cards that can contain media reserve the footer action in their skeleton, while records without media do not expose an actionable control.
3. **One disclosure contract** — video is represented as a registered disclosure kind, allowing future content kinds to use the same state and rendering model.
4. **Shared playback behavior** — chat delegates video presentation to `EntityVideoSection` instead of maintaining a second player implementation.

A closed disclosure does not mount its player. During a close animation, the panel remains mounted until the transition completes, preventing abrupt removal while the expander contracts.

## Module Architecture

```mermaid
flowchart TD
    Record["Fetched chat record"] --> Detect["chatCardDisclosureOf"]
    Detect --> Extract["videoFromItem"]
    Extract -->|"Video metadata found"| Ref["ChatRef with media metadata"]
    Extract -->|"No media found"| Empty["No disclosure"]
    Ref --> Hook["useChatCardDisclosure"]
    Hook --> Button["ChatCardDisclosureButton"]
    Hook --> Panel["DisclosurePanel"]
    Panel --> Card["ChatVideoEntityCard"]
    Card --> Section["EntityVideoSection"]
    Section --> Player["Shared video player and tabs"]
```

The module has a registry-driven center. `CHAT_CARD_DISCLOSURE` enumerates supported kinds, while `CHAT_CARD_DISCLOSURES` supplies the label, icon, extraction function, and renderer for each kind. The current registry contains one kind: `VIDEO`.

## Public Contracts

### `ChatCardDisclosureSource`

`ChatCardDisclosureSource` describes the record fields that can supply disclosure content. It supports two input conventions:

- A hydrated `ChatRef`-shaped record whose media values are stored under `metadata`.
- A content-row record whose media values are exposed as canonical fields.

The source can contain the following values:

- `metadata`: an optional map containing normalized keys such as `videoUrl`, `youtubeUrl`, `highlightVideoUrl`, `videoPoster`, and `highlightVideoPoster`.
- `custom_video_url`, `main_video_url`, `youtube_url`, `testimonial_video_url`, and `highlight_video_url`.
- `main_video_thumbnail`, `highlight_video_thumbnail`, and `featured_image`.

Values are accepted only when they are non-empty strings. The extractor does not create a disclosure for a record with no main, YouTube, or highlight video URL.

### `ChatCardDisclosureKind`

The kind is derived from the `CHAT_CARD_DISCLOSURE` constant. The current value is:

- `CHAT_CARD_DISCLOSURE.VIDEO` — opens a video player beneath a card or in a standalone disclosure row.

A new kind is intended to be added as one registry entry together with its constant value, source extraction, action text, icon, and renderer.

### `chatCardDisclosureOf`

```typescript
chatCardDisclosureOf(
  item: ChatCardDisclosureSource | undefined,
  chatRef: ChatRef,
): { kind: ChatCardDisclosureKind; content: ChatRef } | null
```

The function tests registered kinds in declaration order. For each kind, it calls `fromItem`. It returns the first matching kind and a derived `ChatRef`, or `null` when no registered content exists.

For the current video kind, the returned `ChatRef` preserves the original reference and merges normalized media metadata into its existing metadata. Existing unrelated metadata is retained.

## Video Metadata Resolution

The `videoFromItem` resolver uses first-match selection for each media role. Metadata keys take precedence over row-level aliases:

| Normalized role | First available values |
| --- | --- |
| Main video | `metadata.videoUrl`, `custom_video_url`, `main_video_url` |
| YouTube video | `metadata.youtubeUrl`, `youtube_url`, `testimonial_video_url` |
| Highlight video | `metadata.highlightVideoUrl`, `highlight_video_url` |
| Main poster | `metadata.videoPoster`, `main_video_thumbnail`, `highlight_video_thumbnail`, `featured_image` |
| Highlight poster | `metadata.highlightVideoPoster`, `highlight_video_thumbnail` |

The resolver copies only values that were found. It returns `null` when all three playable URL categories are absent. Poster data alone is therefore not enough to make a record actionable.

```mermaid
flowchart LR
    Item["Source record"] --> Metadata["metadata"]
    Item --> Fields["Canonical media fields"]
    Metadata --> Pick["First non-empty value"]
    Fields --> Pick
    Pick --> Main["Main video URL"]
    Pick --> Youtube["YouTube URL"]
    Pick --> Highlight["Highlight video URL"]
    Main --> HasVideo{{"Any playable URL?"}}
    Youtube --> HasVideo
    Highlight --> HasVideo
    HasVideo -->|"Yes"| Derived["Derived ChatRef"]
    HasVideo -->|"No"| None["Null"]
```

## Card Disclosure Composition

### `useChatCardDisclosure`

```typescript
useChatCardDisclosure(
  kind: ChatCardDisclosureKind,
  chatRef: ChatRef | null,
  options?: { reserve?: boolean },
): { action: ReactNode; panel: ReactNode }
```

The hook returns two renderable pieces so the host card can place them independently:

- `action` belongs in the card footer.
- `panel` belongs immediately below the card.

When a `chatRef` is present, the hook maintains two pieces of state:

- `open` controls the expanded or collapsed state.
- `mounted` keeps the content mounted from the first opening until the close transition ends.

Opening sets `mounted` before setting `open`, so the panel exists when the expansion begins. Closing changes `open`, but the outer panel is removed only from `onTransitionEnd`. This allows `useCollapsible` to animate the height without leaving a hidden, playing player in the document after the transition.

When `chatRef` is absent:

- With `reserve: false`, both `action` and `panel` are `null`.
- With `reserve: true`, `action` contains an invisible, inert control that preserves the footer slot without exposing an action to the reader. `panel` remains `null`.

### `ChatCardDisclosureButton`

The button obtains all user-facing behavior from the registered disclosure specification:

- Closed video state: `Watch video` with the play icon.
- Open video state: `Hide video` with the play icon and expanded chevron.
- Loading state: the same action can be rendered in a card skeleton.

The click handler prevents the surrounding card link from navigating and stops propagation before invoking `onToggle`. The control also supplies an expanded accessibility state and incorporates the card title into its accessible label when a title is available.

### `DisclosurePanel`

`DisclosurePanel` is an internal adapter around `useCollapsible`. It applies the animated container style to the outer element and assigns the hook's inner ref to the content wrapper. The actual registered renderer is mounted inside this structure.

## Rendering Modes

The module supports two host layouts with the same disclosure state:

```mermaid
flowchart TD
    Host["Chat entity content"] --> HasCard{{"Card has a footer?"}}
    HasCard -->|"Yes"| CardHook["useChatCardDisclosure"]
    CardHook --> Footer["Footer action"]
    CardHook --> Below["Panel below card"]
    HasCard -->|"No"| Row["ChatCardDisclosureRow"]
    Row --> RowAction["Standalone action row"]
    Row --> RowPanel["Panel below row"]
```

### Card Footer Mode

A card host calls `useChatCardDisclosure`, places `action` in its existing footer, and places `panel` after the card. The action occupies the same footer region in normal, loading, and reserved states, reducing layout movement as records resolve.

### Standalone Row Mode

`ChatCardDisclosureRow` is used when the content has no card of its own, such as a video record link. It renders the disclosure action and the record title on one row, followed by the expandable panel. It delegates both state and panel behavior to `useChatCardDisclosure`, so the two modes do not drift apart.

## Video Rendering Pipeline

`ChatVideoEntityCard` is the `VIDEO` registry renderer. It reads normalized values from `chatRef.metadata` and passes them to `EntityVideoSection`:

| `ChatRef` metadata | `EntityVideoSection` prop |
| --- | --- |
| `videoUrl` | `mainVideoUrl` |
| `youtubeUrl` | `youtubeUrl` |
| `highlightVideoUrl` | `highlightVideoUrl` |
| `videoPoster` | `mainVideoPoster` |
| `highlightVideoPoster` | `highlightVideoThumbnail` |

The renderer intentionally supplies no duplicate title header, date, Ask action, summary, or video bites. The surrounding chat entity card already provides the record context, while the shared video section supplies the player and media controls.

```mermaid
sequenceDiagram
    participant Reader
    participant Action as Disclosure Action
    participant Hook as Disclosure Hook
    participant Renderer as ChatVideoEntityCard
    participant Section as EntityVideoSection
    Reader->>Action: Select Watch video
    Action->>Hook: Toggle open state
    Hook->>Renderer: Mount with derived ChatRef
    Renderer->>Section: Pass normalized URLs and posters
    Section-->>Reader: Show player and media tabs
    Reader->>Action: Select Hide video
    Action->>Hook: Toggle closed state
    Hook-->>Renderer: Keep mounted during transition
    Hook-->>Reader: Unmount after close transition
```

## Playback And Caption Responsibilities

The module does not sanitize or route media URLs itself. `ChatVideoEntityCard` passes the normalized values to `EntityVideoSection`, whose shared video implementation is responsible for choosing the appropriate playback route, including YouTube facade versus Mux HLS behavior.

Caption identity is derived from the chat reference rather than transported as additional media data. The renderer calls `captionsEntityTypeForDocType(chatRef.type)` and passes the resulting entity type with `chatRef.id` as `captionsEntity`. This keeps caption lookup aligned with the entity identity used by detail pages.

The player receives `title={chatRef.title}` for the shared section's contextual needs, but the chat renderer does not add a second title or summary around the player.

## Interaction And State Rules

1. A record must expose at least one playable URL before an actionable disclosure is returned.
2. A card may reserve a disclosure slot even when the current record has no media, but the reserved control is invisible and inert.
3. Opening mounts the media renderer and starts the collapsible expansion.
4. Closing preserves the renderer until the collapse transition finishes.
5. Clicking the disclosure action never follows the enclosing card link.
6. The player is rendered without an additional card shell, header, or duplicated metadata.
7. The registered specification, not the host card, owns labels, icons, extraction, and rendering for a disclosure kind.

## Dependency Relationships

```mermaid
flowchart LR
    Disclosure["Disclosure And Media"] --> ChatRef["ChatRef type"]
    Disclosure --> Chevron["ExpandChevron"]
    Disclosure --> Collapsible["useCollapsible"]
    Disclosure --> Footer["FooterAction"]
    Disclosure --> PlayIcon["PlayIcon"]
    Disclosure --> VideoCard["ChatVideoEntityCard"]
    VideoCard --> Captions["captionsEntityTypeForDocType"]
    VideoCard --> VideoSection["EntityVideoSection"]
```

The source files show these dependencies as follows:

- `chat-card-disclosure.tsx` depends on the chat reference type, icon, chevron, collapsible hook, footer action, and video entity card.
- `chat-video-entity-card.tsx` depends on the chat reference type, document-type caption mapping, and shared entity video section.
- The disclosure registry connects the generic expansion mechanism to the video-specific renderer.

The implementation intentionally does not duplicate the lower-level player or URL-routing logic. Changes to shared playback behavior should be made in the shared video feature, while changes to chat placement, action wording, or disclosure lifecycle belong here.

## Extension Points

To add another disclosure kind:

1. Add a new constant to `CHAT_CARD_DISCLOSURE`.
2. Add a matching entry to `CHAT_CARD_DISCLOSURES`.
3. Implement a `fromItem` function that returns a derived `ChatRef` only when the record contains usable content.
4. Provide closed and open labels, an icon, and a renderer.
5. Reuse `useChatCardDisclosure` so mounting, animation, reservation, and link-event handling remain consistent.
6. Ensure the host card's registry entry reserves the action slot when the record type can carry the new content.

The registry is deliberately typed as a record of all disclosure kinds. A missing entry should therefore be treated as an implementation error rather than silently producing an unconfigured action.

## Operational Considerations

### Layout Stability

Media is not rendered as soon as a card resolves. This prevents multiple video players from appearing unexpectedly in a long answer and makes only reader-requested expansion change the layout.

### Hidden Playback

The close lifecycle is important for media: the player remains mounted only while open or while its close animation is completing. Once the transition ends, the panel and player are removed, avoiding playback in a visually closed area.

### Accessibility

The action exposes its expanded state, uses an accessible label that can include the record title, and keeps reserved loading space inert and hidden. The surrounding shared player remains responsible for its own media controls and caption interaction.

### URL Handling

The module assumes that the shared video implementation is the authority for URL safety and playback routing. It should not add a second URL sanitizer or independently interpret provider URLs.

## Testing Guidance

Tests for this module should cover:

- Metadata precedence and fallback across all supported source fields.
- `null` output when only poster fields are present.
- Preservation of unrelated `ChatRef.metadata` values.
- First-match behavior when multiple disclosure kinds exist.
- Closed and open button labels and expanded state.
- Event prevention when the action is nested inside a card link.
- Reserved, invisible action behavior when `chatRef` is absent.
- Mounting on first open and unmounting after the close transition.
- Standalone row composition.
- Correct mapping of normalized media fields and caption identity into `EntityVideoSection`.

## Summary

Disclosure And Media is a small orchestration layer around chat media. It converts heterogeneous record fields into a normalized `ChatRef`, exposes a registry-defined action, manages deferred and animated mounting, and delegates actual video presentation to the shared entity video section. Its separation between detection, disclosure lifecycle, and playback rendering keeps chat cards compact while preserving the same media experience used elsewhere in the frontend.
