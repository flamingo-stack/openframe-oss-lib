# Walkthrough Video

The Walkthrough Video module provides a reusable React video widget for platform demonstrations and onboarding clips. It supports two public placements that share one playback engine:

- **Floating Walkthrough Video** pins a compact card to the lower-left or lower-right corner of the viewport.
- **Inline Walkthrough Video** renders the same card as a 16:9 block in the host page's layout.

Both placements open a focused theater dialog containing only the video player. The module keeps the card player and theater player synchronized so opening, pausing, closing, muting, and resuming do not create duplicate audio streams or lose the current playback position.

The implementation is in [`walkthrough-video.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/walkthrough-video.tsx).

## Purpose and Scope

Walkthrough Video is intentionally a presentation and playback orchestration layer. The host supplies video data and, optionally, controls the theater's open state. The module owns:

- Card and theater rendering.
- File-video and YouTube source selection.
- Hover-preview playback for file videos.
- Playback continuation between the card and theater.
- Muted-autoplay fallback behavior.
- Captions forwarding to the theater player.
- Floating-card dismissal and footer avoidance.
- Deep-link opening and initial paused behavior.
- Reduced-motion and data-saver suppression of hover previews.
- Responsive sizing, focus handling, and dialog accessibility.

The module does not fetch walkthrough data directly in the component. A host can use the companion `useWalkthroughVideo` hook to query an endpoint and then pass its `video` result to either public component.

## Public Components and Contracts

### Floating Walkthrough Video

`FloatingWalkthroughVideo` is the overlay preset. It accepts the shared video and open-state props plus controls that only have meaning for an overlay:

- `appearDelayMs`: delays the card until the configured time has elapsed and the visitor has interacted with the page. The default is 3,000 milliseconds.
- `dismissal`: enables id-matched dismissal storage by default, or disables dismissal with `false`.
- `hideNearSelector`: fades and pauses the card while the selected element, normally the footer, is visible.
- `pathname`: tells the module that route identity changed so it can re-query the element used by the footer observer.

The card is fixed to the bottom edge. `position: 'right'` selects the right corner; an absent value, `null`, or any other value selects the left corner.

### Inline Walkthrough Video

`InlineWalkthroughVideo` is the in-flow preset. It accepts only the shared contract. The wrapper fixes the overlay-only behavior to values appropriate for page content:

- No appear delay.
- No dismissal control.
- No fixed positioning, stacking layer, footer fade, or overlay shadow.
- A 16:9 box that fills the host width.

This prevents an inline block from leaving an empty hole when dismissed and keeps layout ownership with the host.

### Walkthrough Video Data

`WalkthroughVideoData` is the wire-shaped data contract:

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `string \| number` | Identifies the video for id-matched dismissal. |
| `mainVideoUrl` | `string \| null` | File or streaming source for the card and theater. |
| `youtubeUrl` | `string \| null` | YouTube source. YouTube takes precedence when both sources exist. |
| `posterUrl` | `string \| null` | Poster image used by the card and theater. |
| `captionsUrl` | `string \| null` | Relative VTT URL forwarded to the theater player. |
| `title` | `string \| null` | Title displayed in the card pill and used as the dialog title. |
| `presenterAvatarUrl` | `string \| null` | Optional presenter avatar shown in the card title pill. |
| `position` | `'left' \| 'right' \| null` | Floating-card corner selection. Only `'right'` changes the default. |

A `null` or undefined video, or a video with neither source URL, renders no widget. While data is loading, the inline preset renders a skeleton with the same 16:9 dimensions to avoid layout shift. The floating preset renders no placeholder because it does not occupy document flow.

## Architecture Overview

The module uses one internal engine with two public presets. The internal `WalkthroughVideo` receives a placement discriminant, but callers cannot pass that discriminant directly. This keeps floating-only properties out of the inline API and prevents the two placements from drifting apart.

```mermaid
flowchart TD
    Host["Host application"] --> Data["WalkthroughVideoData"]
    Host --> Floating["FloatingWalkthroughVideo"]
    Host --> Inline["InlineWalkthroughVideo"]
    Floating --> Engine["Internal WalkthroughVideo engine"]
    Inline --> Engine
    Engine --> Card["Collapsed card"]
    Engine --> Theater["Radix theater dialog"]
    Card --> Preview["VideoHoverPreviewSurface"]
    Theater --> Player["Shared Video player"]
    Preview --> Handle["VideoPlayerHandle"]
    Player --> Handle
    Engine --> Storage["Dismissal storage"]
    Engine --> Preferences["Hydration and browser preferences"]
```

### Component Responsibilities

| Component or contract | Responsibility |
| --- | --- |
| `FloatingWalkthroughVideo` | Public overlay preset with delay, dismissal, footer fade, and corner positioning. |
| `InlineWalkthroughVideo` | Public in-flow preset with a full-width 16:9 card. |
| Internal `WalkthroughVideo` | Shared state machine, source selection, handoff, dialog lifecycle, and controls. |
| `VideoHoverPreviewSurface` | File-video poster and hover-preview surface, including continuation mode. |
| Shared `Video` player | Theater playback for file and YouTube sources, captions, autoplay, and suspension. |
| `VideoPlayerHandle` | Imperative time, duration, pause, mute, and play operations used for handoff. |
| `CardHitLayer` | Full-card activation target that opens the theater without being obstructed by the media layer. |
| `DialogRoot`, `DialogPortal`, and `DialogPanel` | Accessible theater dialog, focus return, overlay, and close behavior. |
| `useWalkthroughVideo` | Optional data-loading hook that returns `video` and `isLoading` for a host. |

## Playback Modes

The card has one derived discriminant rather than several independent booleans:

- **Poster**: no card player is mounted.
- **Preview**: a file video is active because the pointer or keyboard focus is engaging the card.
- **Resume**: a file video remains mounted after the theater closes and continues from a handoff snapshot.

Preview and resume are mutually exclusive. YouTube does not run as an inline card player; its card remains a poster and the YouTube player is created in the theater.

```mermaid
stateDiagram-v2
    [*] --> Poster
    Poster --> Preview: mouse hover or keyboard focus
    Preview --> Theater: activate card
    Preview --> Poster: pointer leaves
    Theater --> Resume: close before end
    Theater --> Poster: close at end or near zero
    Resume --> Theater: activate card
    Resume --> Poster: continuation reaches end
    Poster --> Theater: host open or deep link
```

## Data and Playback Flow

The following sequence describes the normal file-video path:

```mermaid
sequenceDiagram
    participant Host as Host
    participant Card as Walkthrough card
    participant Preview as Preview player
    participant Dialog as Theater dialog
    participant Main as Main player

    Host->>Card: Provide video data
    Card->>Preview: Mount poster and hover surface
    Host->>Card: Visitor hovers or focuses
    Card->>Preview: Activate file preview
    Visitor->>Card: Press card or keyboard activation
    Card->>Preview: Pause synchronously and read time and mute state
    Card->>Dialog: Open theater with handoff seed
    Dialog->>Main: Mount at captured time
    Main-->>Visitor: Play with controls and captions
    Visitor->>Dialog: Close theater
    Dialog->>Main: Snapshot time and mute intent
    Dialog->>Main: Pause before dialog exit
    Dialog->>Card: Create resume handoff
    Card->>Preview: Mount continuation player
```

The open path reads the live player handle rather than trusting a potentially stale render value. If playback has reached the end, the theater starts from zero instead of reopening on the final frame. If the card has no useful live position, the module falls back to the stored handoff position and standing user mute intent.

## Audio Invariant and Handoff State

The central playback invariant is that the card and theater never produce overlapping audio. The module enforces it in both directions:

1. On open, the active card player is paused synchronously on pointer down and again for keyboard activation when necessary.
2. The card is made inactive for the entire theater session.
3. On close, the theater player is sampled and paused before the dialog exits.
4. A `Handoff` snapshot records `time`, `muted`, and `playing` for the next card player.
5. Clearing the handoff unmounts the continuation player; it is not used as a substitute for a paused state.

The `VideoPlayerHandle` abstraction provides the operations needed to implement this without coupling the orchestration code to a particular player library:

```typescript
interface VideoPlayerHandle {
  getCurrentTime(): number;
  getDuration(): number;
  getPaused(): boolean;
  getMuted(): boolean;
  play(): Promise<void>;
  pause(): void;
  setMuted(muted: boolean): void;
}
```

A policy-forced mute is tracked separately from explicit user mute intent. If a browser blocks unmuted autoplay, that forced mute does not become a persistent user preference. An explicit mute or unmute made through the player controls does become standing intent and is applied to the next preview or theater session.

## Autoplay, Muted Fallback, and Controls

The card exposes reversible transport controls whenever a card player is mounted:

- Mute or unmute.
- Play or pause.
- A centered play or unmute action on larger cards when the muted fallback is active.

Controls do not disappear after being used. This is important for browser autoplay failures: the card must always provide a way to recover from a muted or paused state.

`VideoMutedFallbackState` distinguishes the two browser outcomes:

```typescript
interface VideoMutedFallbackState {
  muted: boolean;
  blocked: boolean;
}
```

`blocked` means playback itself was rejected and the action should be **Play**. A muted but playing card presents **Unmute**. On small cards, the centered glyph is replaced by the corner transport controls so the controls fit within the compact 16:9 geometry.

The optional `autoPlayCard` prop starts a file-video card in muted resume mode. It is intended for an onboarding hero or another page where the clip itself is part of the initial content. It has no effect for a YouTube card.

## Theater Dialog

The theater is a Radix dialog rendered through a portal. It deliberately contains only the video stage and a close button:

- The stage preserves a 16:9 layout.
- The dialog is centered and constrained by viewport width and small viewport height.
- The backdrop dims the page without adding card chrome around the video.
- The close button receives focus when the dialog opens.
- Radix restores focus after close.
- The title is visually hidden but available to assistive technology.

The theater selects YouTube when `youtubeUrl` is present; otherwise it uses `mainVideoUrl`. It forwards `posterUrl`, `captionsUrl`, title, start time, mute state, autoplay settings, and suspension state to the shared `Video` component.

A deep link can open the theater when a configured query parameter is present. The parameter is read once during the first client render, while server rendering remains closed and safe. Deep-linked sessions start paused so a full-page load does not unexpectedly emit audio or motion. The next open session returns to normal autoplay behavior.

## Rendering and Performance Behavior

### Floating Mount Gate

The floating card waits for both conditions:

1. The configured delay has elapsed.
2. The visitor has scrolled, tapped, or pressed a key.

The interaction gate prevents a late poster image from becoming a new Largest Contentful Paint candidate on a page that the visitor has not engaged with. Once the conditions are met, the module uses `requestIdleCallback` when available.

The inline preset bypasses this gate because its slot is part of the page's intended content. It uses an identical skeleton box before the card appears.

### Browser Preferences

After hydration, the module suppresses hover-preview playback when either condition is true:

- The visitor prefers reduced motion.
- The browser reports data saving or a very slow connection type.

The theater remains available. Suppressing a hover preview does not prevent an explicit card activation or host-controlled open.

### Poster and Network Strategy

The floating card is pinned and likely to be visible, so its poster is marked as in view. The card requests a rendition appropriate for its compact dimensions and uses `preload="none"` for the preview player. For YouTube, the card does not mount a file player at all. The theater receives the original poster URL and the selected video source.

## Floating Overlay Behavior

The floating preset places the card above the page at a z-layer below the chat dock. The card has a responsive compact width, a shadow, and safe-area-aware bottom padding. It becomes transparent and pointer-inert near the configured selector, usually the footer, so it does not obscure page chrome.

While faded or while the document is hidden, active card playback is paused. This prevents audio from continuing when the card cannot be reached. The footer observation is tagged with its current selector, route, placement, and mount state; changing `pathname` causes the observer to target the current route's element.

Dismissal is stored with a key and video id. Consequently, dismissing one video does not permanently hide a replacement video with a different id. When no id is available, the module uses a stable presence marker so dismissal still works for embedders without row identifiers.

## Inline Layout Behavior

Inline Walkthrough Video is deliberately simpler:

- The host controls the width.
- The component maintains a 16:9 aspect ratio.
- The skeleton uses the same box class as the loaded card.
- No fixed shell or z-index is added.
- No footer observer is created.
- No dismissal button is rendered.
- No appear delay is used.

The result can be placed in a content column, onboarding hero, or other host-owned layout without changing surrounding flow when the player mounts.

## Data Loading with `useWalkthroughVideo`

The companion `useWalkthroughVideo` hook accepts an endpoint and returns the current data and loading state. Its options include:

```typescript
interface UseWalkthroughVideoOptions {
  endpoint: string;
  initialData?: WalkthroughVideoData | null;
  enabled?: boolean;
  transformCaptionsUrl?: (relativeUrl: string) => string;
}

interface UseWalkthroughVideoResult {
  video: WalkthroughVideoData | null;
  isLoading: boolean;
}
```

The hook integrates with the shared loading scope and caption URL handling, and uses a query abstraction for endpoint data. `initialData` can provide an SSR or preloaded seed. `transformCaptionsUrl` is an optional override for rebasing a relative captions path when the host needs a proxy prefix.

A typical host integration is conceptually structured as follows:

```tsx
const { video, isLoading } = useWalkthroughVideo({
  endpoint: '/api/walkthrough-video',
  initialData,
});

return <FloatingWalkthroughVideo video={video} />;
```

The exact endpoint is host-defined. The widget does not invent a route and does not require a particular backend shape beyond `WalkthroughVideoData`.

## Accessibility and Interaction Details

- The card activation surface is a full-card button-like hit layer with an accessible label derived from `label` and the video title.
- Media is pointer-transparent so an idle player cannot swallow the activation click.
- Transport controls stop propagation so they do not also open the theater.
- Mouse hover is limited to mouse pointers; touch taps do not accidentally start hover playback.
- Keyboard focus can activate the preview, while focus restored by dialog close is ignored so Escape does not restart audio.
- The theater moves focus to its close button on open and returns focus through the dialog primitive on close.
- The title is exposed to assistive technology even though the theater has no visible title chrome.
- Compact-card controls remain at a usable touch target size, including the mobile fallback where the centered glyph is omitted.

## Important State Invariants

When changing the module, preserve these invariants:

1. Derive one `cardMode` discriminant instead of adding independent flags that can mount both players.
2. Never clear `handoff` merely to represent a paused continuation; clearing it unmounts the continuation player.
3. Never read a stale render-scoped card mode from an event callback; use the committed mode ref when selecting the live player.
4. Pause the card before opening the theater and pause the theater before creating a resume handoff.
5. Keep mute and play controls visible in both states so every action is reversible.
6. Treat autoplay-forced mute separately from user mute intent.
7. Keep the floating and inline presets thin; shared behavior belongs in the internal engine.
8. Keep the inline skeleton dimensions identical to the loaded card dimensions.
9. Do not allow invisible or pointer-inert cards to continue playing audio.
10. Preserve the controlled-open synchronization paths, including the render-time rising-edge seed and layout-time falling-edge snapshot.

## Integration Checklist

Before mounting Walkthrough Video in a host application, verify:

- The host can provide at least one of `mainVideoUrl` or `youtubeUrl`.
- `youtubeUrl` is intentional when both sources are present because it wins over the file source.
- Relative caption URLs are valid for the host's proxy or are transformed with `transformCaptionsUrl` in the data hook.
- A stable `id` is provided when dismissal should be tied to a particular video row.
- The floating placement has an appropriate `pathname` if footer avoidance must follow client-side navigation.
- Controlled `open` usage also supplies `onOpenChange` when the host owns dialog state.
- `defaultOpenPaused` or the deep-link parameter is used when initial theater playback must be silent and paused.
- The inline placement is used when the video belongs in document flow; the floating placement is used for an unobtrusive site-wide overlay.

## Source and Related Contracts

The primary implementation is [`walkthrough-video.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/walkthrough-video.tsx). The implementation composes shared video, dialog, loading, image-sizing, dismissal-storage, and focus-return contracts from the OpenFrame frontend library rather than defining a second playback stack.
