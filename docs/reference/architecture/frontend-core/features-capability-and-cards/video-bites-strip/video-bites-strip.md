# Video Bites Strip

The Video Bites Strip module provides the unified public presentation for short video bites. It renders a horizontally arranged, optionally auto-scrolling strip of video cards with poster images, hover previews, profile metadata, navigation affordances, responsive sizing, and loading skeletons.

The module is implemented in `openframe-frontend-core/src/components/features/video-bites-strip.tsx`. It is a thin, bite-specific layer over the shared `CardsStrip` engine: the engine owns track layout, marquee behavior, chevrons, clone handling, pointer re-synchronization, and near-viewport mounting, while this module owns filtering, ordering, video-card presentation, profile injection, and navigation.

`VideoBitesDisplay` is the deprecated compatibility surface for the former aspect-ratio grid. New integrations should use `VideoBitesStrip` and `VideoBiteCard`.

## Responsibilities

The module has five primary responsibilities:

1. Normalize the bite collection by optionally filtering unpublished records and sorting the result.
2. Render a loading state that preserves the final strip geometry.
3. Warm the first video origin so the first preview can start quickly.
4. Adapt each bite to the shared `CardsStrip` render context.
5. Render a responsive card with poster media, hover playback, profile metadata, and a single navigation hit layer.

```mermaid
flowchart LR
    Host["Feature host"] --> Strip["VideoBitesStrip"]
    Strip --> Normalize["Filter and sort bites"]
    Strip --> Warmup["useVideoWarmup"]
    Strip --> Engine["CardsStrip"]
    Engine --> Card["VideoBiteCard"]
    Card --> Surface["VideoHoverPreviewSurface"]
    Card --> Profile["UserDisplay"]
    Card --> Hit["CardHitLayer"]
    Engine --> Mount["Near viewport mount gate"]
```

## Public API

### VideoBiteStripItem

`VideoBiteStripItem` extends `VideoTeaserWithRatio`. The inherited `aspect_ratio` property is used to derive the CSS aspect ratio and is not redeclared by the module.

| Property | Type | Description |
| --- | --- | --- |
| `profile` | `VideoBiteStripProfile \| null` | Optional per-bite profile. Overrides the section profile. |
| `href` | `string` | Navigation target for this bite's source entity. |
| `onNavigate` | `() => void` | Callback used when the bite has no `href`. |
| inherited bite fields | `VideoTeaserWithRatio` | Includes the video URL, title, publication state, thumbnail, and optional aspect ratio. |

A bite can navigate through its own `href` or `onNavigate`, or through the section-level navigation fallback supplied by `VideoBitesStripProps`.

### VideoBitesStripProps

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `bites` | `ReadonlyArray<VideoBiteStripItem>` | required | Input collection. |
| `title` | `string` | `Key Moments` | Section heading. |
| `showTitle` | `boolean` | `true` | Whether to render the heading. |
| `filterPublished` | `boolean` | `true` | Keeps only bites whose `published` field is true. |
| `profile` | `VideoBiteStripProfile \| null` | `null` | Fallback profile for bites without a per-bite profile. |
| `href` | `string` | — | Fallback entity link for bites without their own `href`. |
| `headerSlot` | `React.ReactNode` | — | Content rendered between the heading and strip. |
| `autoScroll` | `boolean` | `true` | Enables marquee scrolling when overflow and motion preferences allow it. |
| `autoScrollSpeed` | `number` | `60` | Marquee speed in pixels per second. |
| `pauseOnHover` | `boolean` | `true` | Pauses only while a card is hovered. |
| `cardHeightDesktop` | `number` | `416` | Card height at the desktop breakpoint. |
| `cardHeightMobile` | `number` | `300` | Card height below the desktop breakpoint. |
| `showChevrons` | `boolean` | `true` | Requests previous and next controls; the engine hides them when there is no overflow. |
| `onBiteNavigate` | `(bite, index) => void` | — | Section-level callback fallback. Per-bite navigation wins. |
| `sortComparator` | `(a, b) => number` | newest first | Ordering function. Featured surfaces can supply a featured-recency comparator. |
| `skeletonCount` | `number` | full line | Number of skeleton cards during loading. `0` renders no cards. |
| `className` | `string` | — | Additional section styling. |

### VideoBiteCardProps

`VideoBiteCard` is exported for standalone use, including editor surfaces. When used inside the strip, the parent supplies controlled hover and player-mount state. When those values are omitted, the card manages its own hover state and near-viewport player observer.

| Property group | Important properties |
| --- | --- |
| Content | `bite`, `index`, `profile`, `sectionHref`, `onBiteNavigate` |
| Sizing | `height`, `heightMobile`, `className` |
| Controlled interaction | `active`, `onActivate`, `onDeactivate`, `cardKey`, `isClone`, `isTouch` |
| Player lifecycle | `playerMounted`, `rootRef` |
| Editor support | `toolbar`, `titleEditable`, `onTitleChange`, `onTitleCommit` |

The card's `toolbar` is rendered below the media on a solid card surface. This keeps administrative actions visible and avoids placing low-contrast controls over video content.

## Rendering Architecture

`VideoBitesStrip` first derives `items` with `useMemo`. The default path filters to published bites and sorts newest first using `sortBitesByCreatedAtDesc`. The resulting array is passed to `CardsStrip` with the raw video URL as its stable item key.

Each render context from `CardsStrip` supplies the information needed to keep original cards and marquee clones consistent:

- `index` identifies the source bite.
- `cardKey` uniquely identifies the rendered copy, including its marquee copy index.
- `isClone` marks duplicated cards used to create the continuous marquee.
- `isTouch` switches the card to a two-tap preview-then-open interaction.
- `active`, `onActivate`, and `onDeactivate` coordinate controlled hover state.
- `mounted` and `rootRef` implement the shared near-viewport player budget.

```mermaid
flowchart TD
    Input["bites prop"] --> Published{{"Filter published bites?"}}
    Published -->|"yes"| Filtered["Published bites"]
    Published -->|"no"| Unfiltered["All bites"]
    Filtered --> Sort["Apply sortComparator"]
    Unfiltered --> Sort
    Sort --> Loading{{"Loading scope active?"}}
    Loading -->|"yes"| Skeleton["VideoBitesStripSkeleton"]
    Loading -->|"no"| Strip["CardsStrip"]
    Strip --> Context["CardStripRenderCtx"]
    Context --> BiteCard["VideoBiteCard"]
```

## Loading Behavior

The component reads `useLoadingScope()` before rendering live content. While the loading scope is active, it returns `VideoBitesStripSkeleton` instead of mounting video previews.

The skeleton intentionally reuses `CardsStrip` so the loading and loaded states share the same heading, track, gaps, and edge behavior. It disables marquee scrolling and chevrons, then renders `VideoBiteCardSkeleton` cells with the configured desktop and mobile heights.

The default skeleton count is calculated from a 2,560-pixel line and the width of a 9:16 card at the desktop height:

```typescript
const VIDEO_BITES_CARD_HEIGHT_DESKTOP_PX = 416;
const VIDEO_BITES_CARD_HEIGHT_MOBILE_PX = 300;
const STRIP_LINE_MAX_PX = 2560;
const VIDEO_BITES_SKELETON_COUNT = Math.ceil(
  STRIP_LINE_MAX_PX / ((VIDEO_BITES_CARD_HEIGHT_DESKTOP_PX * 9) / 16),
);
```

The skeleton does not draw the title or profile as separate placeholders. Those elements are part of the card's hover overlay and are hidden at rest, so the media frame is the meaningful loading surface.

## Video Warmup and Player Mounting

Before the live strip is returned, `useVideoWarmup` receives the first item's URL through the `rootRef` returned by the hook. The hook preconnects to the relevant video origins and can preload a Supabase-hosted video when it is near the viewport. Mux HLS and YouTube are not preloaded by the hook's preload step.

The strip also passes `rootRef` into every `VideoBiteCard`. `CardsStrip` uses those registrations with a two-way IntersectionObserver gate. A card player mounts when the card is within approximately 500 pixels of the strip viewport and unmounts after the marquee carries it far away. The live player count therefore follows the visible strip width plus the observer margin rather than the total bite count or number of marquee clones.

```mermaid
sequenceDiagram
    participant Host as Host
    participant Strip as VideoBitesStrip
    participant Warm as useVideoWarmup
    participant Engine as CardsStrip
    participant Card as VideoBiteCard
    participant Preview as VideoHoverPreviewSurface

    Host->>Strip: Provide bites and display options
    Strip->>Warm: Pass first video URL and receive root ref
    Strip->>Engine: Pass normalized items and renderCard
    Engine->>Card: Provide card key, hover state, clone state, and mount state
    Engine->>Card: Register card root with near-viewport observer
    Card->>Preview: Pass URL, poster, active, mounted, and clone state
    Preview-->>Card: Render poster or mounted preview player
```

## Card Presentation

### Media Frame

The card uses the following layout rules:

- The frame is relatively positioned, clipped, rounded, bordered, and backed by the design-system card color.
- `aspect_ratio` is normalized through `detectAspectRatio`, `ratioToCategory`, and `RATIO_TO_CSS_ASPECT`.
- Strip cards use fixed responsive heights. The aspect ratio drives the width, capped by `STRIP_CELL_MAX_WIDTH`.
- Standalone cards omit `height` and become width-driven, which is useful for editor grids.
- The mobile height is applied below 768 pixels and the desktop height at or above that breakpoint.

`VideoHoverPreviewSurface` is the only media player surface used by the card. It receives the raw bite URL and thumbnail URL. The surface handles poster fallback, rendition capping, the center play badge, hover playback, muted fallback, and the shared video-player behavior.

Playback starts from controlled hover activation, not from card mounting. Mounting a player near the viewport makes the first frame and center play control available without causing every card to play. On touch devices, the first tap activates the preview and a subsequent navigation action can open the source.

### Overlay and Navigation

The bottom overlay contains:

1. The title, clamped to two lines for public cards.
2. The optional profile row, rendered with `UserDisplay`.
3. A right chevron when the bite has a navigation target.

The visual overlay is a black, 75-percent-opacity panel with a border and shadow. It fades in on active hover or focus. When inactive, it has `pointer-events: none` so it cannot intercept clicks on the underlying media.

When navigation is available and the card is not an editable admin card, `CardHitLayer` supplies one contentless full-card interaction target. This separates interaction from presentation and keeps the central play control clickable. Clone cards are marked decorative so duplicated marquee content does not create duplicate accessible navigation entries.

```mermaid
flowchart TD
    Pointer["Pointer or keyboard focus"] --> Touch{{"Touch device?"}}
    Touch -->|"no"| Active["Activate card"]
    Touch -->|"yes, first tap"| PreviewTap["Activate preview"]
    Touch -->|"yes, active card"| Navigate["Navigate"]
    Active --> Overlay["Show overlay"]
    Active --> Playback["Allow hover playback"]
    PreviewTap --> Overlay
    Overlay --> Target{{"Navigation target exists?"}}
    Target -->|"href"| Anchor["CardHitLayer anchor"]
    Target -->|"callback"| Button["CardHitLayer button callback"]
    Target -->|"no"| VisualOnly["Visual overlay only"]
    Anchor --> Navigate
    Button --> Navigate
```

## Navigation Precedence

Navigation is resolved at card render time:

1. `bite.href` is used first.
2. Otherwise, `sectionHref` from the strip is used.
3. If no URL exists, `bite.onNavigate` is called.
4. If the bite has no per-bite callback, `onBiteNavigate(bite, index)` is called.

The section-level callback is therefore a fallback, not an override. A card is considered navigable when any of these targets exists, and the overlay chevron is shown in that case.

## Profiles and Metadata

A bite-level `profile` takes precedence over the section-level `profile`:

```typescript
const effectiveProfile = bite.profile ?? profile ?? null;
```

The profile is rendered only when present. `VideoBiteStripProfile` contains a required `name` and optional `avatarUrl` and `subtitle`. The card passes these values to `UserDisplay` with compact round styling and a 22-pixel avatar.

This keeps the strip independent of the source entity model. The server or feature host can adapt an author or program record into the small display profile required by the card.

## Admin and Standalone Card Mode

`VideoBiteCard` is intentionally exported separately so an editor can render the same visual card as the public strip. Standalone mode differs from strip mode in several ways:

- Omitting `active` makes the card manage hover state locally.
- Omitting `playerMounted` allows the preview surface to use its own near-viewport observer.
- Omitting `height` makes the card fill its grid cell and derive its height from the aspect ratio.
- `toolbar` renders an action row below the media.
- `titleEditable` replaces the clamped title with a controlled textarea.
- `onTitleChange` reports edits while `onTitleCommit` reports blur completion.

The title textarea is resized in `useIsomorphicLayoutEffect` from its committed `scrollHeight`, capped at 40 pixels. Measuring after React commits prevents stale dimensions when a parent defers or rejects an edit, and the layout effect prevents a one-frame incorrect height before paint.

## Accessibility and Interaction Details

- The strip uses distinct labels, `Previous videos` and `Next videos`, for its floating navigation controls.
- Keyboard focus activates the card overlay, and blur deactivates it.
- The full-card hit layer uses an accessible label such as `Open source content` or `Open <title>`.
- Clone cards receive `aria-hidden` and the preview surface makes cloned media inert, preventing duplicate content from being exposed through the marquee.
- The overlay is not an independent interactive element when a hit layer is present, avoiding nested or duplicated card controls.
- Touch devices use a deliberate preview-first interaction rather than navigating on the first tap.
- Editor toolbars stay on a solid surface below the video to preserve non-text contrast.

## State and Performance Contracts

| Concern | Contract |
| --- | --- |
| Ordering | The default is newest-created first; callers can provide another comparator. |
| Stable identity | Strip item keys use the raw `bite.url`; rendition capping does not change identity. |
| Clone activation | `CardsStrip`'s `ctx.cardKey` must be passed through so hover state remains unique across marquee copies. |
| Player budget | Near-viewport mounting is shared by card index and releases players that move far off-screen. |
| Playback | Hover activation controls playback; mounting alone does not start playback. |
| Motion | Auto-scroll is disabled by the shared engine when there is no overflow or reduced motion is preferred. |
| Loading geometry | Skeleton cards use the same heights and strip engine as loaded cards. |
| Touch | First tap previews, while an already active card can navigate. |
| Accessibility | Clone cards are hidden from assistive technology and their media subtree is inert. |

## Integration Guidance

Use `VideoBitesStrip` when a feature owns a collection of bites and wants the standard strip behavior. Supply a comparator when the server has already ranked the collection by another recency measure, such as featured time. Use `headerSlot` for descriptive or contextual content rather than modifying the strip internals.

Use `VideoBiteCard` directly when building an editor or another grid-like surface that needs the public card's media and overlay grammar. In standalone mode, omit strip-only control props unless the host deliberately wants to coordinate hover or mount state.

Avoid creating another video player for a bite card. The module's player contract is centralized in `VideoHoverPreviewSurface`, which keeps poster handling, rendition selection, muted fallback, and playback behavior consistent across video surfaces.

## Source Location

The implementation is in [`video-bites-strip.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-bites-strip.tsx) in the OpenFrame OSS Library repository.
