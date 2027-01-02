# Features Capability And Cards

## Purpose

The Features Capability And Cards module is a frontend feature layer within `@flamingo-stack/openframe-frontend-core`. It groups reusable React components, hooks, utilities, and presentation primitives for capability exploration, responsive card strips, media experiences, filtering, sharing, content editing, and feature-specific configuration workflows.

The module is intentionally composable. Host applications provide data, persistence, routing, API callbacks, and business state, while the module provides:

- Responsive capability and card layouts.
- Controlled editors and configuration sections.
- Video, subtitle, caption, and media-gallery experiences.
- Filtering, section selection, and view-selection controls.
- Share previews, social links, platform badges, and related presentation elements.
- Loading skeletons, accessibility behavior, responsive interaction, and host-controlled callbacks.

The module contains **312 components** under:

```text
openframe-frontend-core/src/components/features
```

## Repository Structure

```text
openframe-frontend-core/src/components/features
├── capability-explorer
├── captions-url-and-media
├── cards-strip
├── chat-related feature components
├── content and changelog managers
├── filters and selectors
├── highlight and transcription workflows
├── media and video components
├── platform and operating-system components
├── sharing and social components
├── table and layout adapters
└── video playback, captions, and walkthrough components
```

The capability-and-cards area includes the following documented subcomponents:

| Subcomponent | Responsibility |
| --- | --- |
| `capability-explorer` | Presents related product capabilities using responsive tabs, cards, highlights, conversation examples, and host-rendered product screens. |
| `cards-strip` | Provides responsive card rows, marquee scrolling, navigation, clone accessibility, lazy mounting, and touch or wheel interaction. |
| `video-bites-strip` | Renders responsive video-bite strips on top of the shared `CardsStrip` engine. |
| `video-hover-preview` | Provides poster rendering, hover playback, first-frame fallback, and near-viewport player mounting. |
| `video-shared` | Defines shared video contracts, autoplay policy, visitor interaction tracking, and playback recovery behavior. |
| `media-gallery-manager` | Coordinates media intake, upload progress, previewing, reordering, editing, and removal. |
| `filters-dropdown` | Orchestrates grouped filtering, searching, applying, resetting, responsive presentation, and focus management. |
| `section-selector` | Provides controlled section navigation with responsive layouts and keyboard-accessible tab behavior. |
| `link-share-preview` | Renders Slack, LinkedIn, and X-style previews from supplied Open Graph metadata. |
| `highlight-video-combined-section` | Combines highlight configuration, AI generation, video management, and subtitle editing. |

## Architecture Overview

The module is a presentation and orchestration layer between host features, shared frontend primitives, and media or content-specific components.

```mermaid
flowchart TD
    HostFeature["Host Feature"] --> Capability["Capability And Card Components"]
    HostFeature --> Callbacks["Data, State, And Callbacks"]
    Capability --> Layout["Responsive Layout Components"]
    Capability --> Media["Media And Video Components"]
    Capability --> Editors["Editors And Configuration Sections"]
    Capability --> Selectors["Filters And Selectors"]
    Capability --> SharedUI["Shared UI Primitives"]
    Media --> Playback["Playback And Caption Hooks"]
    Media --> Cards["Cards Strip Engine"]
    Editors --> SharedUI
    Selectors --> SharedUI
    Capability --> RenderedSurface["Feature Surface"]
```

## Card And Capability Flow

Capability and card components use controlled inputs from the host while keeping layout and interaction behavior local to the module.

```mermaid
sequenceDiagram
    participant Host as Host Feature
    participant Explorer as Capability Explorer
    participant Strip as Cards Strip
    participant Card as Feature Card
    participant Surface as Product or Media Surface

    Host->>Explorer: Provide capabilities and selected state
    Explorer->>Strip: Select responsive card or tab presentation
    Strip->>Card: Render visible card content
    Card->>Surface: Render host supplied screen or media
    Explorer-->>Host: Emit selection and interaction callbacks
```

## Core Architectural Patterns

### Controlled Components

Most editors and selectors receive their current values through props and report changes through callbacks. This keeps persistence, validation, authorization, and server communication in the consuming feature.

Examples include:

- `ChangelogManager`
- `ClickupTasksManager`
- `GithubReleasesManager`
- `SocialLinksManager`
- `SectionSelector`
- `ViewToggle`
- `VideoSourceSelector`

### Shared Rendering Engines

Feature-specific components delegate repeated interaction behavior to shared engines:

- `VideoBitesStrip` delegates track behavior to `CardsStrip`.
- `VideoBitesDisplay` preserves a compatibility API while delegating rendering to `VideoBitesStrip`.
- `HighlightVideoCombinedSection` composes configuration, AI enrichment, preview, and subtitle components.
- `FiltersDropdown` delegates repeated section rendering to `FilterSectionList`.
- `CapabilityExplorer` switches between desktop capability navigation and mobile card presentation.

### Host-Owned Side Effects

The module generally does not fetch data, persist edits, execute commands, or perform domain operations directly. Instead, hosts supply callbacks for:

- Uploading and deleting media.
- Starting AI enrichment or transcription.
- Applying filters.
- Saving editor changes.
- Navigating to feature-specific routes.
- Copying paths or commands.
- Rendering product screens and video previews.

## Core Components Documentation

### Capability Explorer

[Capability Explorer implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/capability-explorer.tsx)

Capability Explorer presents a data-driven collection of product capabilities. Desktop layouts use a vertical capability list with one detail panel, while smaller layouts use equal-height cards in a swipeable carousel. The host owns capability data, selection state, URL or hash synchronization, avatars, labels, and screen rendering.

### Cards Strip

[Cards Strip implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/cards-strip.tsx)

Cards Strip is the shared horizontal card-strip engine. It supports children or render-function input, optional marquee behavior, manual navigation, loading skeletons, full-bleed layouts, clone accessibility, viewport-aware mounting, hover and focus activation, touch input, and wheel interaction.

### Video Bites Strip

[Video Bites Strip implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-bites-strip.tsx)

Video Bites Strip adapts video-bite data to `CardsStrip`. It handles filtering, ordering, profile metadata, poster media, hover playback, responsive card sizing, loading states, and navigation while delegating track behavior to the shared strip engine.

### Media Gallery Manager

[Media Gallery Manager implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/media-gallery-manager.tsx)

Media Gallery Manager provides a complete client-side media workflow. It accepts files through selection or drag and drop, detects duplicates, uploads through a host callback, reports progress and failures, and supports previewing, editing, reordering, and removing gallery items.

### Filters Dropdown

The [Filters Dropdown implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/filters-dropdown.tsx) coordinates grouped filter sections, draft selections, searching, applying, resetting, responsive presentation, collision-aware placement, and focus restoration. The parent feature remains responsible for loading options and applying the resulting filter state.

### Link Share Preview

The [Link Share Preview implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/link-share-preview.tsx) renders network-specific previews from caller-provided metadata. It supports Slack, LinkedIn, and X presentation without fetching metadata or calling social-network APIs.

### Video Shared

The [Video Shared implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-shared.tsx) defines common video contracts and runtime behavior. It tracks browser interaction, supports visitor-aware player loading, normalizes player prop forwarding, and provides consistent playback failure and recovery behavior.

### Video Hover Preview

The [Video Hover Preview implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-hover-preview.tsx) supplies a reusable media surface for card previews. It combines poster and first-frame fallbacks, hover-controlled playback, continuation playback, visitor-first-input handling, and near-viewport player mounting.

### Highlight Video Combined Section

The [Highlight Video Combined Section implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/highlight-video-combined-section.tsx) composes highlight duration configuration, AI generation controls, video upload and deletion, preview rendering, and subtitle editing. The parent owns persistence, processing state, errors, and media operations.

### Captions URL And Media

The [Captions URL And Media implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/captions-url.ts) centralizes caption URL derivation. It supports primary and highlight subtitles, content-based cache values, proxied caption paths, and identity-only URLs for consumers that do not load complete subtitle fields.

### Use Captions

The [Use Captions implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/use-captions.ts) connects runtime caption configuration to memoized URL helpers. It keeps caption consumers independent from endpoint configuration and caption parsing or fetching concerns.

## Package Context

The module is part of the published npm artifact:

```text
@flamingo-stack/openframe-frontend-core
```

The repository ecosystem lists the artifact at version `0.0.108`. The module is consumed as frontend library code, with host applications responsible for domain data, persistence, routing, API integration, and application-specific workflows.