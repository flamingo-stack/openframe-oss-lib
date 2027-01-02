# Video Center Badge

The Video Center Badge module provides the shared visual language for video play and unmute affordances in the OpenFrame frontend. It centralizes sizing, icon selection, hover behavior, focus behavior, pointer-event handling, and glyph legibility so video surfaces present a consistent control treatment.

The module is implemented in [`video-center-badge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-center-badge.tsx) and belongs to the Frontend Core feature layer.

## Purpose And Scope

Video Center Badge is a presentation-only module. It does not start playback, manage media state, or own click handling. Instead, it renders bare filled media glyphs that host components position and activate.

Its responsibilities are to:

- Define the shared `sm`, `md`, and `lg` glyph scale.
- Render the standard filled play glyph for video covers and posters.
- Render the standard muted-volume glyph for unmute controls.
- Apply the shared glyph shadow through the OpenFrame Design System value `--ods-shadow-glyph`.
- Expose hover and focus presentation without taking ownership of the host surface's interaction.
- Keep play and unmute affordances visually aligned across cards, carousels, hero facades, and file playback.

It deliberately does not provide a background disc, dim the artwork, invoke a media API, or attach an event handler.

## Architecture Overview

The module has one shared size map and three exported renderers. `VideoPlayBadge` is the primitive play glyph, `CardHoverPlay` is a card-cover visibility wrapper around that primitive, and `VideoUnmuteGlyph` renders the corresponding volume-off glyph.

```mermaid
flowchart TD
    SizeMap["Shared Size Map"] --> PlayBadge["VideoPlayBadge"]
    SizeMap --> UnmuteGlyph["VideoUnmuteGlyph"]
    PlayBadge --> CardHover["CardHoverPlay"]
    PlayIcon["PlayFilledIcon"] --> PlayBadge
    VolumeIcon["VolumeOffFilledIcon"] --> UnmuteGlyph
    CnUtility["cn Utility"] --> PlayBadge
    CnUtility --> CardHover
    CnUtility --> UnmuteGlyph
    Shadow["ODS Glyph Shadow"] --> PlayBadge
    Shadow --> UnmuteGlyph
```

The module is intentionally small, but it is a shared boundary between visual affordances and the components that own media behavior. A host supplies layout and activation; Video Center Badge supplies the consistent glyph treatment.

## Exported API

### VideoCenterBadgeSize

`VideoCenterBadgeSize` is the allowed size union:

- `sm`: 20 pixels, intended for gallery thumbnails.
- `md`: 56 pixels, intended for strip cards and unmute chips. This is the default.
- `lg`: 64 pixels, intended for hero and large poster facades.

The values are resolved internally through the `SIZES` map. Consumers select a semantic size rather than passing an arbitrary icon dimension.

### VideoPlayBadgeProps

`VideoPlayBadgeProps` is shared by `VideoPlayBadge` and `CardHoverPlay`:

| Property | Type | Default | Purpose |
| --- | --- | --- | --- |
| `size` | `VideoCenterBadgeSize` | `md` | Selects the glyph dimension from the shared size map. |
| `className` | `string` | None | Adds host-specific classes while preserving the module's base classes. |

### VideoUnmuteGlyphProps

`VideoUnmuteGlyphProps` has the same `size` and `className` contract as `VideoPlayBadgeProps`. It is separate by name because the component renders a volume-off glyph and is commonly placed inside an unmute button.

## Component Behavior

### VideoPlayBadge

`VideoPlayBadge` renders a non-interactive container around `PlayFilledIcon`.

Its behavior is defined by the following characteristics:

- The container uses `pointer-events-none`, ensuring the host surface receives pointer input.
- The glyph is centered with flex layout.
- The default color is `text-ods-text-primary`.
- The glyph changes to `text-ods-accent` when an ancestor marked with `group/card` is hovered.
- The glyph receives `filter: var(--ods-shadow-glyph)` for readability over arbitrary video frames.
- The icon receives `currentColor`, so color transitions are controlled by the container.
- The host may append classes through `className`.

Because the badge is decorative and non-interactive, an accessible label or activation target must be supplied by the host control when the visual is acting as a play affordance.

### CardHoverPlay

`CardHoverPlay` is the card-cover composition of the play affordance. It renders a full-cover, absolutely positioned `span` containing `VideoPlayBadge`.

The wrapper:

- Is hidden by default with `opacity-0`.
- Fades in on `group-hover` and `group-focus-within`.
- Covers the host slot with `absolute inset-0`.
- Uses `pointer-events-none`, preserving the card's interaction model.
- Marks itself `aria-hidden="true"` because it is decorative; the card's semantic control remains responsible for the accessible name and action.

The host card is expected to provide the `group` marker, while `group/card` enables the accent-color behavior inherited by the nested badge. The cover slot should be positioned relative so the absolute wrapper is constrained to the intended artwork area.

### VideoUnmuteGlyph

`VideoUnmuteGlyph` renders `VolumeOffFilledIcon` using the same size map, current-color strategy, and glyph shadow as the play badge.

The component is intended to be placed inside the host's unmute button. It does not provide the button, muted state transition, click handler, or accessible label. Its `group-hover/card` class allows the icon to participate in the same accent treatment as the play glyph when the surrounding control is hosted in a card group.

## Size And Visual Contract

The module enforces a stable visual contract for all consumers:

| Size | Pixels | Typical Use |
| --- | ---: | --- |
| `sm` | 20 | Media gallery thumbnails |
| `md` | 56 | Video bite cards, strip cards, and unmute chips |
| `lg` | 64 | YouTube or other hero poster facades |

The glyph is intentionally bare. There is no background circle, overlay tint, or permanent artwork dimming in this module. Accent color appears only through the host hover grouping, while the shadow remains available at rest for contrast.

```mermaid
flowchart LR
    Host["Interactive Host"] -->|"Provides group and activation"| Badge["Video Center Badge"]
    Badge -->|"Uses currentColor"| Glyph["Filled Media Glyph"]
    Badge -->|"Applies filter"| Contrast["Glyph Legibility"]
    Host -->|"Owns click and focus semantics"| Media["Video Playback or Unmute"]
```

## Interaction And Rendering Flow

The following flow describes a card poster using `CardHoverPlay`. The badge participates in visual state changes, but playback remains outside the module.

```mermaid
sequenceDiagram
    participant User as User
    participant Card as Card Host
    participant Badge as Card Hover Play
    participant Icon as Play Filled Icon
    participant Player as Media Owner
    User->>Card: Hover or focus the card
    Card->>Badge: Expose the hover or focus state
    Badge->>Icon: Render the play glyph with selected size
    Icon-->>User: Show the bare glyph
    User->>Card: Activate the card control
    Card->>Player: Start or reveal playback
    Player-->>Card: Update the media surface
```

For an unmute control, the same visual contract applies, but the host button owns the action:

```mermaid
flowchart TD
    Button["Unmute Button"] --> Glyph["VideoUnmuteGlyph"]
    Glyph --> Volume["Volume Off Filled Icon"]
    Button -->|"Owns accessible name and click"| AudioState["Muted Media State"]
    AudioState -->|"On activation"| AudioStateNext["Audible Media State"]
```

## Integration Contract For Hosts

Hosts integrating this module should follow these rules:

1. Use `VideoPlayBadge` when the host already owns positioning and visibility.
2. Use `CardHoverPlay` when a card cover needs a shared hover-and-focus reveal.
3. Use `VideoUnmuteGlyph` inside the actual unmute control.
4. Add the `group` class to the interactive card when using `CardHoverPlay`.
5. Add the `group/card` marker to the relevant host grouping when accent-on-hover behavior is required.
6. Keep the badge decorative and let the host handle pointer events.
7. Provide the accessible name, keyboard behavior, and activation handler on the host control.
8. Use the semantic size values instead of duplicating pixel constants at call sites.

A host should not rely on the badge itself to signal playback state. The badge is a visual affordance, not a media state machine.

## Component Relationships

The source comments identify the principal consumers as video bite cards, YouTube facades, media carousel thumbnails, file-player unmute chips, and MuxPlayer's native center pre-play treatment. These consumers can use the same glyph language while retaining ownership of their respective playback implementations.

```mermaid
flowchart TD
    Badge["Video Center Badge"] --> Bites["Video Bite Card Poster"]
    Badge --> YouTube["YouTube Poster Facade"]
    Badge --> Carousel["Media Carousel Thumbnail"]
    Badge --> FilePlayer["File Player Unmute Chip"]
    Badge --> Mux["Mux Player Visual Treatment"]
    Bites -->|"Host owns activation"| Playback["Playback Implementation"]
    YouTube -->|"Host owns activation"| Playback
    Carousel -->|"Host owns activation"| Playback
    FilePlayer -->|"Host owns mute state"| Playback
    Mux -->|"CSS aligns native control"| Playback
```

The module does not import or depend on a player implementation. This keeps the visual primitive reusable across hosted video, file playback, and native player controls.

## Accessibility And Event Ownership

The visual elements are intentionally non-interactive:

- `VideoPlayBadge` and its wrapper ignore pointer input.
- `CardHoverPlay` is marked `aria-hidden="true"` because it does not add semantic content.
- No component in this module supplies a button role, keyboard handler, label, or click callback.

The host must expose the interaction through an accessible control. For a card, that normally means the card link or button has a meaningful accessible name and remains keyboard reachable. For an unmute glyph, the containing button must describe the action and reflect the media's current state.

This separation prevents an overlaid visual from intercepting clicks and avoids duplicate or misleading accessibility announcements.

## Styling And Design Tokens

The implementation uses the following styling contracts:

- `text-ods-text-primary` for the resting glyph color.
- `text-ods-accent` for host-driven hover emphasis.
- `--ods-shadow-glyph` for soft legibility contrast.
- `transition-colors` for color changes.
- `transition-opacity duration-200` for card-cover reveal behavior.
- `relative` on the host cover slot and `absolute inset-0` on the hover wrapper for bounded positioning.

The design intentionally keeps the shadow in the shared primitive rather than asking each consumer to reproduce it. This prevents visual drift between cards and player surfaces.

## Runtime And State Boundaries

Video Center Badge has no local state, effects, asynchronous work, or browser media API usage. It is a client-compatible React module because it is rendered in a client component tree, but its own behavior is deterministic from props and ancestor CSS state.

```mermaid
flowchart LR
    Props["Size and Class Props"] --> Render["Deterministic Render"]
    Ancestor["Host Hover or Focus State"] --> Render
    Render --> Output["Glyph and Layout Classes"]
    Output --> Host["Host Interaction and Media State"]
    Host -.->|"No state flows back"| Render
```

This boundary makes the module safe to reuse in different media experiences: the same visual output can accompany a card action, a poster facade, a gallery thumbnail, or a player-specific control.

## Maintenance Guidance

When changing this module, preserve the following invariants:

- Keep the icon source in the generated icon system; do not add inline SVG paths.
- Keep play and unmute glyphs visually aligned through the shared `SIZES` map and shadow token.
- Do not add a background disc or permanent cover tint without updating the design contract for every consumer.
- Do not attach pointer handlers to the decorative glyphs.
- Do not move playback or mute state into this presentation module.
- Treat changes to exported prop types, size values, or class contracts as cross-component changes because multiple frontend surfaces share them.

## Summary

Video Center Badge is the single visual source for bare video play and unmute glyphs in Frontend Core. Its primitive components provide consistent sizing, contrast, color transitions, and card hover behavior while leaving media semantics and playback actions to their hosts. This narrow responsibility keeps video UI consistent without coupling every video surface to one player implementation.
