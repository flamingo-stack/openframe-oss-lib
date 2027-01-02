# Ui Sticky Store Strip Super Switch

## Purpose

The Ui Sticky Store Strip Super Switch module is a focused collection of reusable React and TypeScript user-interface primitives from the OpenFrame frontend core library. It covers five related presentation concerns: scroll-aware sticky actions, official mobile-store badges, structured strip cards, super-user tenant context, and bordered on/off settings.

The module is intentionally presentational. It receives display data and callbacks through props, while the host page owns navigation, persistence, authorization, and business decisions.

## Architecture Overview

The module is composed of independent components with a shared design-system foundation. `cn` combines conditional utility classes, the loading scope coordinates skeleton behavior, and the shared `Switch`, `Tag`, `AnnouncementBarView`, `TextLineSkeleton`, and link shim provide lower-level behavior.

```mermaid
flowchart TD
    Host["Host page or feature"] --> Sticky["Sticky action bar"]
    Host --> Stores["Store badge links"]
    Host --> Card["Strip card"]
    Host --> Banner["Super-user banner"]
    Host --> Setting["Switch block"]
    Sticky --> Between["Between-anchor visibility hook"]
    Stores --> App["App Store artwork"]
    Stores --> Play["Google Play artwork"]
    Card --> Loading["Loading scope and skeleton"]
    Banner --> Announcement["Announcement bar"]
    Banner --> Loading
    Setting --> Switch["Shared switch control"]
```

## Component Responsibilities

### Sticky Action Bar

[Sticky Action Bar](sticky_action_bar.md) provides a bottom-fixed action surface and the `useBetweenAnchors` visibility hook. The hook uses element geometry, scroll and resize listeners, and `requestAnimationFrame` throttling to report whether the viewport is between an upper and lower anchor. The bar itself slides into view when `visible` is true and becomes non-interactive and hidden from assistive technology otherwise.

### Store Badges

[Store Badges](store_badges.md) provides official Apple App Store and Google Play artwork as SVG components and a `StoreBadgeLinks` composition that conditionally renders only available listings. It keeps both badges at equal height, supports optional new-tab navigation, and applies `noopener noreferrer` to both link modes.

### Strip Card

[Strip Card](strip_card.md) renders a consistent card frame with an optional leading mark, title, caption, and body. The `default` and `roomy` densities select coordinated header and body insets. When a loading scope is active and the title is absent, the component replaces the header with a matching skeleton while leaving body loading behavior to its children.

### Super-User Banner

[Super-User Banner View](super_user_banner_view.md) displays tenant context when a super user is viewing another tenant. It composes `AnnouncementBarView` with an error treatment, warning icon, tenant name, optional environment chip, truncation, and responsive behavior. Only the tenant name is skeletonized while loading.

### Switch Block

[Switch Block](switch_block.md) combines the shared switch control, optional product icon, label, description, and accessible description association into a single bordered setting row. It generates a stable identifier when one is not supplied and forwards state changes to the host through `onCheckedChange`.

## Interaction and Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host component"
    participant Hook as "useBetweenAnchors"
    participant Bar as "StickyActionBar"
    participant StoreLinks as "Store Badge Links"
    participant Setting as "SwitchBlock"

    Host->>Hook: Provide anchor refs and offsets
    Hook->>Hook: Measure anchors on scroll and resize
    Hook-->>Host: Return between-anchor state
    Host->>Bar: Pass visible state and action content
    Bar-->>Host: Render inert or interactive fixed bar
    Host->>StoreLinks: Provide optional store URLs
    StoreLinks-->>Host: Render available official badges
    Host->>Setting: Provide checked state and callback
    Setting-->>Host: Emit changed boolean
```

## Accessibility and Responsive Behavior

- The sticky bar uses `aria-hidden` and `inert` when hidden, and disables pointer interaction while off screen.
- The sticky bar includes the bottom safe-area inset so mobile home indicators do not cover its content.
- Store badge SVGs expose an image role and an explicit accessible label. Links use safe referrer behavior.
- The switch label is associated with the generated or supplied switch ID, and its description is connected through `aria-describedby`.
- The super-user banner truncates tenant text and hides the environment chip below the medium breakpoint so the tenant identity retains priority.
- Loading states preserve layout rather than replacing the whole component with an unrelated placeholder.

## State and Lifecycle Considerations

`useBetweenAnchors` performs an initial measurement, listens passively for scrolling, schedules one animation-frame measurement at a time, and removes listeners plus any pending frame on cleanup. Its effect is recalculated when refs or offset options change.

The remaining components are controlled or props-only. `StoreBadgeLinks` has a null-render state when neither URL exists. `SwitchBlock` does not own checked state. `StripCard` and `SuperUserBannerView` derive loading presentation from explicit props and the shared loading scope.

## Styling and Composition

All components use the shared `cn` utility to merge design-system classes with caller overrides. Layout, color, typography, borders, and spacing are expressed through OpenFrame design tokens and utility classes. Consumers can extend layout or styling through `className` and, where provided, `bodyClassName` or content-specific props without changing component semantics.

## Usage Guidance

Use `useBetweenAnchors` when one action should occupy the gap between an earlier and later instance of the same call to action. Use `StickyActionBar` for the visual fixed surface, not as a general modal or navigation container.

Use `StoreBadgeLinks` for links to actual mobile-store listings. Do not substitute the artwork components with monochrome icons or recolor, stretch, or rebuild the official badge artwork.

Use `StripCard` for repeated head-and-body card layouts whose loading state should retain the final geometry. Use `SuperUserBannerView` only when the host has already established that the current session is acting as a super user. Use `SwitchBlock` for a single boolean setting with an immediately available controlled value.

## Module Boundaries

This module does not perform API calls, persist settings, determine tenant identity, or decide authorization. Those responsibilities remain with consuming features and application services. The module exports visual contracts and interaction callbacks that can be assembled by those hosts.

## Source Package

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. The published package version recorded for this repository is `0.0.108`.
