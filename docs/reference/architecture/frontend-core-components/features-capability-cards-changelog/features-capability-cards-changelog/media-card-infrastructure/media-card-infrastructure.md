# Media Card Infrastructure

Media Card Infrastructure centralizes subtitle URL derivation, full-card interaction, and horizontal card-strip behavior. It covers `captions-url.ts`, `card-hit-layer.tsx`, and `cards-strip.tsx`.

## Caption URLs

`getCaptionsUrl` builds `/api/captions/{entityType}/{entityId}` URLs only when SRT content exists. It adds a content-derived cache-buster and supports the `highlight` variant. `buildCaptionsUrl` and `rebaseCaptionsUrl` apply `CaptionsEndpoints.captionsUrlPrefix` for reverse-proxied embedders.

Use `getEntityCaptionUrls` for entities with `srt_content` and `highlight_srt_content`. Use `getEntityCaptionUrlsById` for lightweight rows that know only identity; these URLs intentionally omit a content hash. `captionsEntityTypeForDocType` keeps the `podcast` to `podcast_episode` route alias in one place.

## Card Hit Layer

`CardHitLayer` renders a contentless, full-bleed link when `href` is present or a button otherwise. The card root must be positioned, and visible controls should be layered above the hit target. `label` supplies the accessible name, `onPointerDown` supports synchronous media shutdown, and `decorative` removes marquee clones from the accessibility tree and tab order while preserving pointer interaction.

## Cards Strip

`CardsStrip` supports render-prop mode and children mode. Render-prop consumers receive `CardStripRenderCtx` with the item index, copy-aware key, clone state, activation callbacks, mobile state, and optional near-viewport mount gate. Children mode wraps an array of cards in managed cells that own widths, focus activation, clone treatment, and stretching.

```mermaid
flowchart TD
    Input["Items or Card Children"] --> Strip["Cards Strip"]
    Strip --> Measure["Overflow and Bleed Measurement"]
    Strip --> Context["Card Strip Render Context"]
    Context --> Card["Host Card"]
    Strip --> Clone["Optional Second Copy"]
    Clone --> A11y["Clone Focus Suppression"]
    Strip --> Engine["Marquee Engine"]
```

The strip distinguishes ordinary overflow from marquee eligibility. Chevrons remain available for thin overflow, while two-copy animation requires enough room beyond the track gap. Reduced motion, off-screen state, hover or focus, tab visibility, and recent manual input pause animation. Seam wrapping recenters the duplicated track without visible jumps. Optional `rootRef` registration mounts both copies by item index when either copy is near the viewport.

## Integration Guidance

- Use stable keys and pass arrays, not one fragment, in children mode.
- Apply clone accessibility rules in render-prop cards using `isClone`.
- Keep the card root positioned when using `CardHitLayer`.
- Pass runtime endpoint prefixes rather than hand-building proxied caption paths.
- Set `autoScroll={false}` for static rows.

Source files: [captions-url.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/captions-url.ts), [card-hit-layer.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/card-hit-layer.tsx), and [cards-strip.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/cards-strip.tsx).
