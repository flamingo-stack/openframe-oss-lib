# Video Bites Display

The Video Bites Display module is a compatibility wrapper for the frontend video-bite presentation system. It preserves the historical four-prop display API while delegating rendering to `VideoBitesStrip`, the current unified strip implementation.

The module is intentionally transitional: it should not acquire new display behavior. Consumers should migrate to `VideoBitesStrip` before this wrapper is removed in a future library minor release.

## Purpose And Scope

Video Bites Display provides a stable component boundary for existing hub call sites that still pass:

- A list of video teasers.
- An optional section title.
- An optional published-only filter.
- An optional title-visibility flag.

It does not implement its own grid, card layout, sorting, navigation, playback, loading state, or responsive behavior. Those concerns belong to the delegated strip component and its supporting video-bite types.

The implementation is defined in [`video-bites-display.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-bites-display.tsx).

## Architecture Overview

Video Bites Display has a deliberately thin architecture. The public wrapper accepts the legacy contract, applies defaults, and forwards the resulting values without transformation.

```mermaid
flowchart TD
    Host["Existing Hub Call Site"] --> Display["Video Bites Display"]
    Display --> Defaults["Apply Compatibility Defaults"]
    Defaults --> Strip["Video Bites Strip"]
    Strip --> Items["Video Bite Strip Items"]
    Strip --> Layout["Unified Strip Layout"]
    Strip --> Interaction["Filtering And Interaction"]
```

### Component Responsibilities

| Component | Responsibility |
|---|---|
| `VideoBitesDisplay` | Maintains the historical API and forwards props. |
| `VideoBitesDisplayProps` | Describes the compatibility-facing input contract. |
| `VideoBitesStrip` | Owns the current strip rendering and display behavior. |
| `VideoTeaser` | Supplies the source video-bite data shape. |
| `DEFAULT_VIDEO_BITES_TITLE` | Supplies the default section heading. |

## Public Contract

### VideoBitesDisplayProps

`VideoBitesDisplayProps` is the only public type declared by this module.

| Property | Type | Default | Description |
|---|---|---|---|
| `bites` | `VideoTeaser[]` | Required | Video bites or teasers to display. |
| `title` | `string` | `DEFAULT_VIDEO_BITES_TITLE` | Section heading passed to the strip. |
| `filterPublished` | `boolean` | `true` | Requests that only published bites be shown. |
| `showTitle` | `boolean` | `true` | Controls whether the section heading is rendered. |

The wrapper preserves the mutable-array shape in its public signature for source compatibility. The delegated strip accepts the equivalent bite collection as a read-only array, so callers do not need to mutate the supplied list.

### VideoTeaser Data Used By The Wrapper

The wrapper treats each bite as an opaque `VideoTeaser`; it does not inspect or modify individual fields. The underlying type can include:

- `id`, a stable video-bite identity.
- `url`, the playback URL.
- Optional `source_url`, title, thumbnail, publication, featured-state, source, and creation metadata.
- Optional clip extraction metadata such as start and end offsets, confidence, and the reason for selection.

Because the wrapper does not derive identity from URLs or alter metadata, identity and playback semantics remain the responsibility of the downstream strip and video-processing pipeline.

## Rendering Flow

The component uses a client boundary and renders a single delegated element. Its defaulting behavior occurs during parameter destructuring.

```mermaid
sequenceDiagram
    participant Host as Host Component
    participant Display as Video Bites Display
    participant Strip as Video Bites Strip
    participant View as Strip View

    Host->>Display: Pass bites and optional display props
    Display->>Display: Resolve title, filter, and heading defaults
    Display->>Strip: Forward bites and resolved props
    Strip->>View: Apply current strip rendering behavior
    View-->>Host: Render video-bite section
```

The forwarding relationship is direct:

```typescript
<VideoBitesStrip
  bites={bites}
  title={title}
  filterPublished={filterPublished}
  showTitle={showTitle}
/>
```

No callback, profile, navigation target, slot, carousel setting, comparator, skeleton count, or class name is introduced by this compatibility API.

## Default Behavior

### Default Title

When `title` is omitted, the wrapper uses `DEFAULT_VIDEO_BITES_TITLE`. The default is defined by the shared video-bites feature so the compatibility wrapper and the unified strip use the same section-heading convention.

### Published Filtering

`filterPublished` defaults to `true`. The wrapper passes this value to the strip; filtering is therefore performed by the delegated implementation rather than by the wrapper. Passing `false` preserves the caller's request to include unpublished bites, subject to the strip's own behavior and the surrounding surface's visibility rules.

### Heading Visibility

`showTitle` defaults to `true` and is forwarded unchanged. Setting it to `false` suppresses the section heading while retaining the strip content.

### Empty Input

The wrapper does not special-case an empty `bites` array. Empty-state, loading, and no-overflow behavior is owned by `VideoBitesStrip` and the components it uses.

## Compatibility And Migration

Video Bites Display exists to bridge a library version change. The previous implementation rendered an aspect-ratio grid; the current design uses the unified strip. The wrapper keeps the historical four-prop signature compiling while consumers migrate.

```mermaid
flowchart LR
    Legacy["Legacy Four-Prop Consumer"] --> Wrapper["Video Bites Display Compatibility Shim"]
    Wrapper --> Unified["Video Bites Strip"]
    Migrated["Migrated Consumer"] --> Unified
    Unified --> Removal["Remove Wrapper After Consumer Migration"]
```

### Recommended Migration

New code should use `VideoBitesStrip` directly. Existing consumers should:

1. Replace the `VideoBitesDisplay` import with the unified strip import.
2. Keep the existing `bites`, `title`, `filterPublished`, and `showTitle` values.
3. Add strip-specific options only when the host surface requires them.
4. Remove the compatibility wrapper after repository-wide consumer checks confirm that no call sites remain.

The source comment schedules deletion for a later library minor release after the hub migration's grep gate confirms zero consumers. Do not add features to this module; enhancements belong in the unified strip or its shared video components.

## Dependency Relationships

The module has two direct implementation dependencies:

```mermaid
flowchart TD
    Props["Video Bites Display Props"] --> Teaser["Video Teaser Type"]
    Display["Video Bites Display"] --> Shared["Video Bites Shared Defaults"]
    Display --> Strip["Video Bites Strip"]
    Strip --> Profile["Optional Strip Profile"]
    Strip --> Playback["Downstream Video Presentation"]
```

- The `VideoTeaser` type comes from the frontend video-processing types.
- `DEFAULT_VIDEO_BITES_TITLE` comes from the shared video-bites feature module.
- `VideoBitesStrip` is the actual rendering owner.
- The strip may use richer concepts such as bite profiles, navigation, sorting, loading placeholders, and responsive card behavior, but none of those are exposed through this shim.

## Operational Considerations

### Client-Side Usage

The source begins with `'use client'`, so the component is intended for client-capable frontend surfaces. A host should follow the application's normal client-component boundaries when importing or rendering it.

### Data Ownership

Video Bites Display does not fetch, persist, normalize, publish, or transcode media. It receives already-prepared teaser data from its host. Publication state, featured state, Mux identity, and playback URLs are produced by upstream application flows and consumed downstream by the strip or video player.

### Navigation And Interaction

The four-prop compatibility surface does not accept navigation callbacks or section-level links. If a consumer needs navigation fallback, profiles, custom header content, marquee controls, card sizing, or custom ordering, it must migrate to `VideoBitesStrip` rather than extending this wrapper.

### Accessibility And Motion

The wrapper adds no DOM structure of its own and therefore defines no independent accessibility or motion policy. Accessibility, hover behavior, reduced-motion handling, and keyboard interaction are determined by the delegated strip and its child components.

## Testing And Verification Guidance

Verification should focus on compatibility and delegation rather than duplicating strip tests:

- Confirm required `bites` values are forwarded unchanged.
- Confirm the default title is applied when `title` is omitted.
- Confirm `filterPublished` defaults to `true` and explicit values are preserved.
- Confirm `showTitle` defaults to `true` and explicit values are preserved.
- Confirm the wrapper does not add grid-specific rendering or mutate teaser data.
- Confirm migration checks find no remaining consumers before deleting the shim.

The strip implementation should own tests for layout, filtering semantics, sorting, navigation, loading, overflow controls, and responsive behavior.

## Published Package Context

This module is part of the `@flamingo-stack/openframe-frontend-core` package, published by the OpenFrame OSS Library at version `0.0.108`. The package is consumed by the OpenFrame OSS Frontend through the package preview channel, so changes to this public compatibility type should be treated as cross-repository changes.

## Summary

Video Bites Display is a temporary, intentionally feature-frozen adapter. It preserves a legacy API while routing all rendering to Video Bites Strip. Use it only while migrating existing consumers; use Video Bites Strip directly for new integrations and future behavior.
