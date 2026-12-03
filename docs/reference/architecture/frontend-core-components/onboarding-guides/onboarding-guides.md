# Onboarding Guides

The Onboarding Guides module provides the reusable detail-page experience for an individual onboarding guide. It is implemented in the OpenFrame frontend component library and is designed to work in two host environments:

- **Controlled mode:** a host fetches a guide, then supplies it through `initialData`.
- **Self-fetching mode:** an embeddable host supplies a `slug` and `guideEndpoint`, and the view fetches the guide with a plain client-side request.

The module owns the complete article-shaped presentation: loading state, error handling, metadata, media, Markdown content, author attribution, same-section related guides, and an optional host-provided related-content slot.

## Module Scope

The current module exposes one public component contract:

| Symbol | Responsibility |
| --- | --- |
| `OnboardingGuideDetailViewProps` | Configures data loading, routing, rendering overrides, author metadata, related guides, and page-shell behavior for the detail view. |

The implementation is `OnboardingGuideDetailView` in [`onboarding-guide-detail-view.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/onboarding-guides/onboarding-guide-detail-view.tsx).

The module is a presentation and orchestration layer. It does not define the onboarding-guide data model, persist guide records, or implement a server endpoint. Those responsibilities belong to the host application and the shared library types and services that provide the guide payload.

## Architecture Overview

The detail view coordinates host data, shared runtime services, media helpers, content renderers, and article UI primitives.

```mermaid
flowchart LR
    Host["Host Page or Embed"] --> View["Onboarding Guide Detail View"]
    Host --> Data["Initial Guide or Guide Endpoint"]
    View --> Fetch["Self Fetch Hook"]
    Fetch --> Data
    View --> Runtime["Chat Runtime Context"]
    View --> Captions["Caption Configuration"]
    View --> Media["Video and Video Bites"]
    View --> Content["Markdown Renderer"]
    View --> Article["Page Layout and Article Primitives"]
    View --> Related["Related Guide Cards"]
    Host --> Slot["Related Content Slot"]
    Slot --> Article
```

### Responsibilities By Layer

| Layer | Responsibility in Onboarding Guides |
| --- | --- |
| Host page | Chooses controlled or self-fetching mode, supplies route-aware URLs, and optionally supplies author links, related cards, Markdown rendering, and related-content UI. |
| Detail view | Resolves data, selects loading or loaded rendering, composes the article structure, and wires optional content into shared primitives. |
| Shared runtime | Provides content URL composition and the Supabase storage origin used by media warmup. |
| Shared content utilities | Resolve related-card destinations and generate a terminal Open Graph placeholder URL. |
| Shared media primitives | Render the main video, highlight video, captions, and published video bites. |
| Shared article primitives | Render the page shell, title, back button, tags, author metadata, byline, loading fallback, and errors. |

## Data And Rendering Modes

### Controlled Mode

Controlled mode is intended for a server-rendered hub or a host that already owns the data layer. The host passes `initialData`. The component then uses that object as the initial guide and does not construct a self-fetch URL.

```text
Host fetches guide -> initialData -> OnboardingGuideDetailView -> Article rendering
```

When the host places the view inside a loading scope, it can pass an empty placeholder record while the host completes its own loading work. In that case the component does not issue a second request.

### Self-Fetching Mode

Self-fetching mode is intended for a configuration-only embed. The host passes both `slug` and `guideEndpoint`. The component calls the endpoint builder, then uses `useSelfFetch` to load the guide.

```text
Route slug -> guideEndpoint(slug) -> useSelfFetch -> guide payload -> Article rendering
```

A request URL is created only when `initialData` is absent and both `slug` and `guideEndpoint` are available. If a loading scope is active, the request is temporarily disabled so the host-controlled loading state remains authoritative.

### Mode Selection

```mermaid
flowchart TD
    Start["Render Detail View"] --> HasInitial{{"Has initial data?"}}
    HasInitial -->|"Yes"| Controlled["Use Controlled Data"]
    HasInitial -->|"No"| HasConfig{{"Has slug and endpoint?"}}
    HasConfig -->|"Yes"| SelfFetch["Fetch Guide with useSelfFetch"]
    HasConfig -->|"No"| Missing["No Guide Data"]
    Controlled --> LoadingScope{{"Loading scope active?"}}
    SelfFetch --> LoadingScope
    Missing --> LoadingScope
    LoadingScope -->|"Yes"| Empty["Render Empty Guide Skeleton"]
    LoadingScope -->|"No"| Result{{"Guide or error available?"}}
    Result -->|"Guide"| Loaded["Render Guide"]
    Result -->|"Error or missing"| Error["Render Guide Not Found"]
```

## Guide Data Used By The View

The component consumes an `OnboardingGuide` object. The supplied implementation demonstrates these data groups:

- **Identity and ordering:** `id`, `title`, `slug`, `section`, `step_order`, and `section_order`.
- **Article content:** `content` and optional SEO or configuration fields.
- **Main media:** `main_video_url`, `main_video_thumbnail`, and `youtube_url`.
- **Highlight media:** `highlight_video_url`, `highlight_video_thumbnail`, `highlight_video_duration_ms`, and `highlight_video_source`.
- **Captions and transcript data:** `transcript`, `transcript_words_data`, `srt_content`, and `ai_transcript_formatted`.
- **Related short media:** `video_bites`.
- **Images and search metadata:** `featured_image`, `og_image_url`, `seo_title`, `seo_description`, and `seo_keywords`.
- **Publishing and authorship:** `status`, `published_at`, `author_id`, `created_at`, `updated_at`, `created_by`, and `updated_by`.
- **Tags:** `onboarding_guide_tags`.

The empty loading record initializes all of these fields with safe empty or null values. That allows the same page structure to render while individual primitives provide their own skeletons.

## Page Composition

The loaded page is built in a stable order:

1. `PageLayout` renders the title, back button, and page-level loading state.
2. `EntityTagBadges` displays the guide tags.
3. `EntityAuthorCard` displays the section, step, publication date, and author information.
4. `EntityVideoSection` renders when a main video or YouTube URL exists.
5. The selected Markdown renderer displays the article body.
6. `VideoBitesStrip` displays published short clips when available.
7. `ArticleAuthorByline` displays the end-of-article author information.
8. `RelatedGuides` displays same-section guides in the supplied order.
9. A keyed Fragment mounts the optional `relatedContent` host slot.

```mermaid
flowchart TD
    Layout["Page Layout"] --> Tags["Guide Tags"]
    Tags --> Metadata["Section, Step, Date, and Author"]
    Metadata --> Video{{"Main or YouTube video?"}}
    Video -->|"Yes"| VideoSection["Video Section and Captions"]
    Video -->|"No"| Body["Markdown Body"]
    VideoSection --> Body
    Body --> Bites["Published Video Bites"]
    Bites --> Byline["Author Byline"]
    Byline --> SameSection["Same-Section Related Guides"]
    SameSection --> HostSlot["Host Related-Content Slot"]
```

## Media Handling

### Main And Highlight Video

The view treats `main_video_url` and `youtube_url` as independent sources. A guide renders the video section when either source is present. The highlight video is passed separately when available.

The main poster uses a fallback chain:

1. `main_video_thumbnail`
2. `featured_image`
3. `og_image_url`
4. A generated Open Graph placeholder from `buildOgPlaceholderUrl`

The final fallback is always a usable URL, including when the guide has no image metadata.

### Video Warmup

`useVideoWarmup` receives the main video URL and the runtime's Supabase storage origin. The returned ref is attached to the video container so media preparation can begin without requiring the host to wire a separate warmup mechanism.

### Captions

`useCaptions` is configured once for the `onboarding_guide` entity. Its `forEntity` result supplies both the main and highlight caption URLs to `EntityVideoSection`. This keeps caption URL construction centralized and permits same-origin defaults when the host has not supplied custom caption configuration.

### Video Bites

Video bites are rendered through `VideoBitesStrip` with published-item filtering enabled. The author is converted to the strip's profile shape by `toStripProfile`. The strip is omitted during loading and renders nothing when the loaded guide has no published bites.

## Loading And Error Behavior

The component deliberately renders the page itself as the loading state rather than replacing the page with a generic spinner.

### Loading Rules

- An active `useLoadingScope` takes precedence over local fetching.
- While loading, the component renders `EMPTY_ONBOARDING_GUIDE` or the host-provided empty record.
- The title, tags, metadata, body, byline, and related cards remain in their normal layout and draw skeletons.
- Optional media sections are omitted during loading rather than shown as empty media boxes.
- The related section uses `ONBOARDING_GUIDE_RELATED_SKELETON_COUNT`, currently three empty guide cards.
- `LoadingFallback` announces the loading state once unless an outer host scope already does so.

```mermaid
stateDiagram-v2
    [*] --> Reading
    Reading --> ScopedLoading: "Host loading scope active"
    Reading --> Fetching: "Self-fetch URL available"
    Fetching --> Loaded: "Guide returned"
    Fetching --> Failed: "Error or missing guide"
    ScopedLoading --> SkeletonPage: "Render empty guide"
    SkeletonPage --> Loaded: "Host supplies guide"
    Loaded --> [*]
    Failed --> Retry: "User selects retry"
    Retry --> Fetching
```

### Error Rules

When loading is not active and there is an error or no guide, the component renders `LoadError` with the message `Guide not found.` and passes the self-fetch reload callback as the retry action. The error is rendered inside the configured page shell.

## Routing And Link Composition

The back link is resolved from `backHref` when provided, otherwise from `basePath`. Its default label is `Back to Getting Started`. Clicking the back button uses the host-compatible router from the embed shims.

Related-guide links are created by `resolveContentHref`. The utility receives:

- The optional `runtime.composeContentUrl` function.
- The related guide's content type, `onboarding_guide`.
- The guide slug.
- The configured `basePath`, defaulting to `/onboarding-guides`.
- Platform metadata and an optional guide URL.

This allows a host runtime to control cross-platform destinations while preserving a sensible route fallback for standalone use.

The video-bites strip currently receives a guide-detail path built from `basePath` semantics and the guide slug. Hosts that provide nonstandard routing should verify that the runtime and host route conventions agree before embedding the strip.

## Host Integration Contract

### Required For Controlled Use

Pass `initialData` containing an `OnboardingGuide`. The host may also pass `related` and author metadata.

### Required For Self-Fetching Use

Pass both values below:

- `slug`: the route-derived guide identifier.
- `guideEndpoint`: a function that converts the slug into a GET URL.

For example, the endpoint builder can follow this shape:

```typescript
const guideEndpoint = (slug: string) => `/content/api/onboarding-guides/${slug}`;
```

The endpoint response must be compatible with the `OnboardingGuide` shape expected by the component.

### Optional Host Customization

| Prop | Use |
| --- | --- |
| `related` | Supplies same-section guides for the related list. |
| `authorHref` | Makes the author name link to a host-owned author page. |
| `authorBio` | Overrides the payload author's description for the byline. |
| `fallbackBio` | Supplies host-aware copy when the author bio is empty. |
| `MarkdownRenderer` | Replaces the default rich Markdown renderer. |
| `renderRelatedCard` | Replaces the default related-guide card renderer. |
| `backHref` and `backLabel` | Customize back navigation. |
| `basePath` | Sets the default content route used for links. |
| `relatedContent` | Adds a cross-type related-content or FAQ rail below the article. |
| `shell` | Disables the standalone `PageShell` when the host already owns the page container. |

## Shell And Layout Behavior

With `shell` enabled, the component wraps the page in `PageShell`. With `shell` disabled, it renders a padding-only `page-shell-content` container so a host layout does not receive a nested main container.

The implementation intentionally uses the wide `PageShell` sizing associated with the related-content rail. This keeps the guide detail block aligned with host-rendered related content and avoids the narrower article container that would otherwise make the detail page and rail appear inconsistent.

The `relatedContent` slot is wrapped in a keyed Fragment. This preserves the host's server-created slot across the React Server Components boundary without adding a DOM element or changing the rendered page structure.

## Related Guides

`RelatedGuides` is a local presentation helper. It uses the current guide section as its heading context and renders a list of related cards:

- Loaded mode renders the supplied `related` array.
- Loading mode renders three empty guide records.
- An empty loaded array renders no related block.
- Each item is a list item marked for loading-aware styling.
- Hosts can replace each card through `renderRelatedCard`.
- Without an override, the component uses `OnboardingGuideCard` and runtime-aware content URL resolution.

The view does not sort the `related` array itself. The host or data layer is expected to provide the desired same-section ordering, typically by onboarding step.

## Accessibility And UX Considerations

The component preserves meaningful page structure during loading, which reduces layout shift and lets assistive technology encounter stable labels. The back button and static labels remain real while dynamic content is loading. Error recovery exposes the `reload` callback through the shared error component.

Hosts should ensure that:

- Guide titles are meaningful because they become the page title.
- Custom Markdown renderers preserve heading hierarchy and accessible media alternatives.
- Custom related-card renderers preserve list semantics and keyboard-accessible links.
- Custom author links point to a valid public author destination.
- Video and caption endpoints are available to the runtime configuration.

## Extension Points And Boundaries

The module is intentionally extensible at the host boundary rather than through duplicated page implementations:

- Use `MarkdownRenderer` for host-specific Markdown plugins.
- Use `renderRelatedCard` for product-specific card presentation.
- Use `relatedContent` for cross-type discovery and FAQ content.
- Use `shell={false}` when the host already controls page chrome.
- Use `composeContentUrl` in the runtime for platform-aware content links.

The component does not own guide creation, editing, publication workflows, filtering, persistence, or endpoint authorization. Those concerns should remain in the host application and its service or data layers.

## Operational Checklist

Before integrating the Onboarding Guides module, verify the following:

1. Choose exactly one data strategy: `initialData`, or `slug` plus `guideEndpoint`.
2. Confirm the endpoint returns an `OnboardingGuide`-compatible payload.
3. Provide `related` if same-section navigation is required.
4. Configure runtime content URL composition when routes differ from `/onboarding-guides`.
5. Confirm video, thumbnail, and caption origins are reachable from the host.
6. Decide whether the host owns the page shell and set `shell` accordingly.
7. Supply author links and fallback biography copy when the host has author pages or localized copy.
8. Ensure custom Markdown and card renderers retain the module's accessibility and loading behavior.
9. Test the not-found path and the retry action.
10. Test loading with and without optional video and video bites.

## Summary

Onboarding Guides is a reusable, host-aware detail view rather than a standalone data service. Its central design choice is to keep the page structure consistent across controlled SSR, self-fetching embeds, and loading states. Shared runtime, media, Markdown, routing, and article primitives provide the implementation details, while host props control data ownership, navigation, presentation overrides, and surrounding page content.
