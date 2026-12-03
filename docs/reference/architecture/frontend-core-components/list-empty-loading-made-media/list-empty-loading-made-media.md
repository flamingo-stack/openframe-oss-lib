# List Empty Loading Made Media

The List Empty Loading Made Media module is a small, reusable presentation layer in the OpenFrame frontend library. It standardizes four concerns that recur across product and marketing surfaces: empty states for filtered lists, accessible loading regions and skeletons, Flamingo attribution, and resilient media carousels.

The module is published as part of `@flamingo-stack/openframe-frontend-core` and is composed of client-side React components. It does not own data fetching or business state. Callers provide copy, media items, callbacks, and layout preferences; the module turns those inputs into consistent, accessible UI.

## Architecture Overview

```mermaid
flowchart LR
    Consumers["Product and marketing surfaces"] --> Empty["List Empty State"]
    Consumers --> Loading["Loading Region and Skeletons"]
    Consumers --> Attribution["Made With Love"]
    Consumers --> Carousel["Media Carousel"]
    Empty --> EmptyBase["Empty State primitive"]
    Loading --> LoadingScope["Loading scope and status"]
    Loading --> SkeletonSurface["Unified skeleton surface"]
    Attribution --> Platform["Flamingo platform URL"]
    Carousel --> MediaTypes["Media item model"]
    Carousel --> Video["Shared video renderer"]
    Carousel --> Image["Image shim"]
```

The components are intentionally independent. A page can use `ListEmptyState` without a loading surface, or combine `LoadingRegion`, skeletons, and `MediaCarousel` in a single screen without introducing a shared provider beyond the existing loading scope.

## Sub-Modules

- [List Empty State](list-empty-state.md) — chooses the correct filtered-result or genuinely-empty presentation and prevents accidental default actions.
- [Loading](loading.md) — provides one assistive-technology announcement around decorative skeleton surfaces and stable text placeholders.
- [Made With Love](made-with-love.md) — renders responsive Flamingo attribution with a platform-generated destination.
- [Media Carousel](media-carousel.md) — displays image, video, and YouTube media with keyboard, button, and touch navigation.

## Component Responsibilities

### List Empty State

`ListEmptyState` is the policy component for searchable or filterable lists. A filtered miss uses a search presentation and a secondary clear-filters action. A truly empty list uses a generic presentation and only renders a call to action when both its label and handler or destination are supplied.

### Loading

`LoadingRegion` owns the loading announcement boundary. `UnifiedSkeleton` and its text, interactive, and media variants provide visual placeholders while remaining hidden from assistive technology by default. `TextLineSkeleton` preserves the line-height footprint of loaded text, and breakpoint-aware variants preserve wrapping across content widths.

### Made With Love

`MadeWithLove` is a lightweight attribution footer or badge. It detects the small-screen breakpoint, supports three sizes, can be hidden on mobile, and links to the Flamingo platform URL while preserving external-link safety attributes.

### Media Carousel

`MediaCarousel` is a single-slide viewer with aspect-ratio-controlled layout, dot pagination, optional hover arrows, keyboard navigation, and touch swipes. Images show a skeleton until loaded and an explicit unavailable state after failure. Video and YouTube items are delegated to the shared `Video` component rather than reimplementing URL detection.

## Data And State Flow

```mermaid
sequenceDiagram
    participant Consumer as "Component consumer"
    participant Surface as "Module surface"
    participant Primitive as "Shared primitive"
    participant Browser as "Browser"

    Consumer->>Surface: Provide props and callbacks
    Surface->>Primitive: Render standardized UI
    Primitive->>Browser: Emit markup and accessibility state
    Browser-->>Surface: Report load, resize, keyboard, or touch events
    Surface-->>Consumer: Invoke clear, CTA, navigation, or media callbacks
```

## Accessibility And Layout Guarantees

- Empty-list semantics are explicit: filtered misses and genuine emptiness are not conflated.
- Loading announcements are consolidated at the region level. Individual skeletons are decorative unless a caller supplies an explicit label.
- Loading content stays in the same tree when announcement behavior changes, avoiding unnecessary remounts and focus loss.
- Text skeletons model the line count and type step of the content they replace, reducing layout shift at responsive breakpoints.
- Carousel controls have accessible labels, active-slide state, keyboard support, and touch support. A carousel with one item does not receive unnecessary carousel controls.
- Broken or missing image URLs resolve to a useful fallback instead of exposing a browser broken-image icon.

## Integration Boundaries

This module consumes shared frontend primitives and utilities, including the empty-state component, loading scope, button, image and link shims, video renderer, media-item type, platform-domain resolver, and class-name utility. Those dependencies are implementation details of the published frontend package; consumers should use the public component props rather than coupling to the internal rendering branches.

The repository publishes `@flamingo-stack/openframe-frontend-core` at version `0.0.108` according to the repository ecosystem metadata. The OpenFrame OSS Frontend consumes the package through a `pkg.pr.new` build reference, while the OpenFrame OSS Tenant consumes the repository's Maven and Rust artifacts separately.

## Operational Guidance

Use `ListEmptyState` whenever a list owns filters instead of selecting between two empty-state components manually. Wrap a group of skeletons with one `LoadingRegion`, and suppress nested announcements when an outer loading scope already announces the state. Use `MediaCarousel` for mixed media rather than creating a second image or video navigation implementation. Keep CTA and media callbacks stable where practical so consumers avoid unnecessary rerenders.

## Source Scope

The documented core components are defined in the OpenFrame frontend core source tree: `list-empty-state.tsx`, `loading/loading-region.tsx`, `loading/unified-skeleton.tsx`, `made-with-love.tsx`, and `media-carousel.tsx`. The module tree identifies five files and six exported core component/type identities, including the shared `ListEmptyStateCopy` and `ListEmptyStateProps` contracts.
