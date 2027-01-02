# Video Hover Preview

The Video Hover Preview module provides a shared, client-side media surface for card-based video previews. It combines poster rendering, first-frame fallback imagery, a centered play affordance, hover-controlled playback, visitor-aware player mounting, and continuation playback in one reusable component.

The module is implemented by `VideoHoverPreviewSurface` in [`video-hover-preview.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-hover-preview.tsx). The component is intentionally a media layer rather than a complete card: its host owns dimensions, hover state, card semantics, and any surrounding overlays.

## Purpose and Scope

Video Hover Preview standardizes the media behavior used by video bite cards and floating walkthrough cards. Its main responsibilities are:

- Resolve and display a poster through the shared cover-image fallback chain.
- Fall back to a Mux or file-video first frame when no poster is available.
- Cap public Mux preview manifests at 720p through the shared preview URL helper.
- Defer player creation until the configured mount gate permits it.
- Keep players mounted only near the viewport when the host does not provide a gate.
- Start hover playback only after the host declares the surface active.
- Preserve a visitor-first-input policy so initial page readers do not load players unnecessarily.
- Support a continuation mode for mini-player resume and paused theater restoration.
- Keep the host responsible for layout and interaction state.

The surface renders only an absolutely positioned media layer. The host must provide the sized wrapper that establishes aspect ratio, height, or maximum width.

## Architecture Overview

The implementation separates layout ownership, mount eligibility, and playback activation. This prevents card geometry from depending on media-player lifecycle and allows strip cards and standalone cards to share the same behavior.

```mermaid
flowchart TD
    Host["Card Host"] --> Surface["Video Hover Preview Surface"]
    Host --> Layout["Sized Wrapper and Card Overlays"]
    Host --> Hover["Controlled active State"]
    Host --> Gate["Optional playerMounted Gate"]
    Surface --> Url["Rendition Capped Preview URL"]
    Surface --> Poster["Poster and Cover Fallback"]
    Surface --> Facade["First Frame Facade"]
    Surface --> Badge["Center Play Badge"]
    Surface --> Player["Shared Video Player"]
    Surface --> Viewport["Near Viewport Observer"]
    Url --> Facade
    Url --> Player
    Poster --> Surface
    Facade --> Surface
    Badge --> Surface
    Viewport --> Surface
```

### Ownership Boundaries

| Concern | Owner | Behavior |
|---|---|---|
| Card dimensions | Host | Supplies the wrapper size and layout constraints. |
| Hover and touch state | Host | Passes the controlled `active` value. |
| Strip-wide player budget | Host or strip engine | Passes `playerMounted` when a shared gate is available. |
| Standalone mount eligibility | Video Hover Preview | Uses a two-way near-viewport observer when `playerMounted` is omitted. |
| Poster fallback | Video Hover Preview | Uses the shared cover-image fallback hook. |
| Preview playback | Video Hover Preview and shared `Video` primitive | Mounts and configures the player according to activation mode. |
| Bottom overlays and card-root metadata | Host | Remains outside the absolute media surface. |

## Component Model

The module exposes one public TypeScript contract:

```typescript
export interface VideoHoverPreviewSurfaceProps {
  url: string;
  posterUrl?: string | null;
  active: boolean;
  playerMounted?: boolean;
  isClone?: boolean;
  badge?: 'play' | 'none';
  fit?: 'contain' | 'cover';
  posterSizes?: string;
  posterInView?: boolean;
  preload?: 'none' | 'metadata' | 'auto';
  hideMutedBadge?: boolean;
  onMutedFallbackChange?: (state: VideoMutedFallbackState) => void;
  previewHandleRef?: React.Ref<VideoPlayerHandle>;
  mutedIntent?: boolean;
  continuation?: boolean;
  startTime?: number;
  autoPlay?: boolean;
  startMuted?: boolean;
  onEnded?: () => void;
  className?: string;
}
```

### Input Categories

#### Media Sources

- `url` is the required Mux HLS or Supabase MP4 source. The component transforms it with `toMuxPreviewUrl` before passing it to both the first-frame facade and the player.
- `posterUrl` is optional. It is resolved by `useCoverImageFallback`; a failed image can therefore transition to the next fallback or to the first-frame path.
- `posterSizes` controls responsive poster sizing and defaults to the fixed cover-image slot.
- `posterInView` changes poster loading from lazy to eager for cards already visible on the first paint.
- `fit` selects `contain` or `cover` behavior for video rendering.

#### Activation and Mounting

- `active` is the only normal hover playback driver. The host controls it.
- `playerMounted` optionally controls whether the media and player are eligible to appear. Its presence selects the controlled-gate path, including when its value is `false`.
- `isClone` applies `inert` to the media root for marquee clones, preventing interaction with duplicated content.
- `continuation` bypasses normal hover and viewport activation and mounts the player immediately.

#### Playback and Audio

- `preload` is forwarded to the player and also participates in the no-network posterless rule.
- `mutedIntent` preserves an explicit host mute preference across hover starts.
- `startMuted`, `autoPlay`, and `startTime` configure continuation playback.
- `hideMutedBadge`, `onMutedFallbackChange`, and `previewHandleRef` expose host-level control over audio fallback and imperative playback actions.
- `onEnded` notifies the host when playback finishes.

## Rendering and State Flow

The surface derives four important states:

1. `gateControlled` is true when the host supplied `playerMounted`.
2. `isNear` is maintained by the standalone `IntersectionObserver` path.
3. `showMedia` determines whether the poster, facade, and player layer may be rendered.
4. `showPlayer` determines whether the actual hover player is rendered.

Continuation mode overrides both the media mount gate and normal hover activation. In normal mode, player rendering requires either `active` or a recorded visitor action.

```mermaid
flowchart TD
    Start["Render Surface"] --> Controlled{{"Controlled Mount Gate?"}}
    Controlled -->|"Yes"| SharedGate["Use playerMounted"]
    Controlled -->|"No"| Observer["Observe Near Viewport"]
    SharedGate --> Media["Compute showMedia"]
    Observer --> Media
    Media --> Continuation{{"Continuation Mode?"}}
    Continuation -->|"Yes"| Mount["Mount Media and Player"]
    Continuation -->|"No"| Eligible["Mount Media When Gate Allows"]
    Eligible --> Visitor["Wait for Visitor First Input"]
    Visitor --> Hover{{"active or Visitor Acted?"}}
    Hover -->|"Yes"| MountPlayer["Mount Hover Player"]
    Hover -->|"No"| PosterOnly["Keep Poster or Facade"]
    Mount --> MountPlayer
```

### Controlled Mount Path

When `playerMounted` is provided, the component does not create an `IntersectionObserver`. The host therefore controls the player budget, which is appropriate for a strip or other collection that coordinates multiple cards.

The boolean is checked by presence, not truthiness. This means `playerMounted={false}` intentionally keeps the media unmounted while preserving the controlled-gate mode.

### Standalone Near-Viewport Path

When `playerMounted` is omitted, the component observes its root element using `IntersectionObserver` and `NEAR_VIEWPORT_ROOT_MARGIN`. The observer is two-way: the surface sets `isNear` from the latest intersection result and disconnects during cleanup. A card that moves away from the near-viewport range can therefore release its live player instance.

If `IntersectionObserver` is unavailable, the observer path remains inactive. In that environment, `isNear` stays false unless continuation mode is enabled.

## Layering and Fallbacks

Once `showMedia` is true, the component chooses exactly one base visual layer:

1. A resolved poster image, loaded with the configured `sizes` and loading mode.
2. A flat card-colored surface when `preload="none"` and no poster is available.
3. A first-frame-only `Video` facade when no poster is available and the no-network rule does not apply.

The player is rendered as a separate absolute layer above the base visual. The center play badge is shown only when the surface is inactive, not in continuation mode, and `badge` is `play`.

```mermaid
flowchart TD
    Media["Media Gate Open"] --> Poster{{"Poster Resolved?"}}
    Poster -->|"Yes"| Image["Poster Image"]
    Poster -->|"No"| NoNetwork{{"preload none and No Poster?"}}
    NoNetwork -->|"Yes"| Flat["Flat Card Surface"]
    NoNetwork -->|"No"| Frame["First Frame Facade"]
    Image --> Badge["Optional Play Badge"]
    Flat --> Badge
    Frame --> Badge
    Badge --> Active{{"Player Eligible?"}}
    Active -->|"Yes"| Player["Chromeless Hover or Continuation Player"]
    Active -->|"No"| Done["Poster or Facade Only"]
```

### Poster Fallback Chain

`useCoverImageFallback` receives the supplied `posterUrl` and returns a source plus an error handler. The image uses an empty accessible `alt` value because the poster is decorative media inside the card surface. When the image fails, `onPosterError` delegates fallback handling rather than leaving a broken image state.

### First-Frame Facade

The facade uses the same `previewUrl` as the player and requests `firstFrameOnly` with a fill layout. Reusing the transformed URL keeps the preview and playback layers aligned and permits the Mux resolution cap to apply consistently.

### Zero-Network Posterless Mode

A surface with `preload="none"` and no resolved poster skips the first-frame facade. It renders a flat `bg-ods-card` layer instead, avoiding the facade's metadata request until the host activates playback. This is intended for fixed widget cards where fetching before first hover would violate the component's network budget.

## Playback Modes

### Hover Preview Mode

The default mode passes `playWhenHovered={active}` to the shared `Video` primitive. The player is mounted only when `showPlayer` is true, which requires `active` or `useVisitorActed()` to report that the visitor has interacted with the page.

The visitor-action condition is separate from `active`: after the first visitor input, players may mount near the screen before the next hover, allowing the stream to load before playback begins. This avoids starting network work for visitors who only view the initial screen while avoiding late, stuttering playback on later hovers.

### Continuation Mode

When `continuation` is true, the component uses the player as a resumed mini-player or theater continuation rather than as a hover preview. It passes:

- `startTime` for the resume position.
- `startMuted` for initial audio policy.
- `autoPlay && startMuted` as muted autoplay.
- `autoPlay && !startMuted` as unmuted autoplay through `autoPlayUnmuted`.

Continuation mode mounts regardless of `active` and viewport state and suppresses the center play badge.

The player key changes between `preview` and `continuation`. This is deliberate: `startTime` and autoplay settings are load-time behavior in the shared playback core, so remounting ensures a continuation seek is applied even when the source URL itself has not changed.

## Data Flow and Interaction Sequence

```mermaid
sequenceDiagram
    participant Host as Card Host
    participant Surface as Video Hover Preview
    participant Gate as Mount Gate
    participant Fallback as Cover Fallback
    participant Video as Shared Video Player
    Host->>Surface: Pass url, posterUrl, active, and options
    Surface->>Surface: Create rendition capped preview URL
    Surface->>Fallback: Resolve poster source
    Host->>Gate: Provide playerMounted or omit it
    Gate-->>Surface: Permit media when controlled or near viewport
    Surface-->>Host: Render poster, facade, or flat surface
    Host->>Surface: Set active to true on hover
    Surface->>Video: Mount with playWhenHovered
    Video-->>Surface: Report muted fallback or ended state
    Surface-->>Host: Forward callbacks and handle state
```

## Accessibility and Cloning

The surface sets `inert` when `isClone` is true. This supports marquee clones by making the duplicated media subtree non-interactive and avoiding focusable-content problems in accessibility tooling. The host remains responsible for the accessible name and semantics of the card itself.

The poster image uses an empty `alt` value because it is a visual preview, while the play badge is a visual affordance controlled by the host's surrounding interaction model. The component does not add card-level keyboard behavior or click handlers.

## Performance Characteristics

The design is optimized around player cost rather than only image cost:

- Poster images remain the cheapest initial representation.
- The first-frame facade is used only when a poster is unavailable and preload policy allows it.
- The player does not mount for a visitor who has not yet acted.
- Controlled gates let a strip coordinate a bounded set of mounted players.
- Standalone cards unmount players again after leaving the near-viewport range.
- Mux preview URLs are capped at 720p, including continuation playback.
- Both the facade and player reuse `previewUrl`, avoiding an uncapped preview request in one of the layers.

## Integration Guidance

A host integrating Video Hover Preview should:

1. Create the sized wrapper outside the surface.
2. Own hover, touch, and focus state and pass the resulting boolean as `active`.
3. Pass `playerMounted` when a parent collection has a shared player budget.
4. Omit `playerMounted` for a standalone card that should self-manage near-viewport mounting.
5. Use `posterInView` only for posters known to be visible at first paint.
6. Use `preload="none"` for a posterless widget that must not fetch before first hover.
7. Use `continuation` instead of adding a second player implementation for resume behavior.
8. Forward `previewHandleRef`, mute callbacks, and `onEnded` when the host owns player controls.
9. Keep card-root attributes, overlays, and geometry on the host rather than adding them to this absolute surface.

A minimal host shape is:

```tsx
<div className="relative aspect-video">
  <VideoHoverPreviewSurface
    url={videoUrl}
    posterUrl={posterUrl}
    active={isHovered}
    playerMounted={isPlayerBudgetAvailable}
  />
</div>
```

## Failure and Edge-Case Behavior

| Condition | Result |
|---|---|
| `playerMounted` omitted and the observer is unavailable | `isNear` remains false; only continuation can force mounting. |
| `playerMounted={false}` | The controlled gate keeps media hidden. |
| Poster load failure | The shared cover fallback handler selects the next available representation. |
| No poster and `preload="none"` | A flat card surface is rendered; the first-frame facade is skipped. |
| No poster and another preload policy | The first-frame facade supplies the visual preview. |
| `active=false` before visitor input | No hover player is mounted. |
| `active=false` after visitor input and media is eligible | The player may be mounted and prepared, but it is not instructed to play by hover. |
| `continuation=true` | Media and player mount independent of hover and viewport state. |
| Preview-to-continuation transition | The mode-specific key remounts the player so load-time seek and autoplay options apply. |
| Marquee clone | The media root becomes inert. |

## Related Components in the Same Feature Area

The implementation delegates behavior to shared feature primitives rather than duplicating them:

- `Video` provides the file playback primitive, first-frame facade, fill layout, preload handling, hover playback, continuation autoplay, and player handle integration.
- `VideoPlayBadge` provides the centered play affordance.
- `useCoverImageFallback` provides poster recovery after image-load failure.
- `useVisitorActed` provides the first-input condition for deferred player mounting.
- `toMuxPreviewUrl` applies the preview URL transformation and Mux rendition cap.
- `NEAR_VIEWPORT_ROOT_MARGIN` defines the standalone observer's near-viewport threshold.
- `fixedImageSlot` supplies the default poster sizing value.
- `cn` combines the absolute-surface class with an optional host-provided class.

These dependencies are used as implementation details of the surface; callers should normally configure the public props rather than reproduce their behavior.

## Source Reference

The authoritative implementation is [`openframe-frontend-core/src/components/features/video-hover-preview.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-hover-preview.tsx) in the OpenFrame OSS Library repository.
