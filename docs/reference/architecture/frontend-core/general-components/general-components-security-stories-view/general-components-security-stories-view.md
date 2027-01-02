# General Components Security Stories View

## Purpose

The General Components Security Stories View module is the reusable frontend surface for discovering, reading, and acting on security stories. It is part of `@flamingo-stack/openframe-frontend-core` and is designed to run both inside the OpenFrame application and in independently hosted or embedded readers.

The module is deliberately data-driven. Hosts provide an API endpoint and, where necessary, host-specific navigation or action configuration. The shared components provide the presentation, URL-driven filtering, loading behavior, responsive layouts, CVE exploration, evidence presentation, and links into the assistant workflow.

The primary list surface is implemented by `SecurityStoriesView` in `openframe-frontend-core/src/components/shared/security-story/security-stories-view.tsx`. The same story model is reused by cards, grids, detail pages, CVE pages, evidence strips, urgency filters, and the Mingo fix flow.

## Scope And Responsibilities

The module is responsible for:

- Fetching a paginated story list from a host-configured endpoint.
- Hydrating the first page from server-rendered `initialData` when supplied.
- Keeping search, urgency, tag, and page state in the URL.
- Rendering stable loading skeletons and reserving layout space during filtering and pagination.
- Presenting stories consistently across list, grid, digest, detail, CVE, evidence, and assistant-fix contexts.
- Resolving story links through the host's content-link rules.
- Showing empty, error, not-found, and retry states.
- Rendering CVE severity, exploitability, EPSS, affected products, advisories, listings, and technical facts.
- Allowing hosts to provide their own download, PDF, CVE, sharing, FAQ, and Mingo integration behavior.

The module does not own the backend schema or editorial content. The server supplies story words, summaries, evidence, facts, figures, urgency counts, and CVE data. The host owns endpoint routing and host-specific actions.

## Architecture Overview

```mermaid
flowchart TD
    Host["Host Application"] --> View["Security Stories View"]
    Host --> Detail["Security Story Detail Page"]
    Host --> Cve["Security Story CVE Page"]
    Host --> Fix["Security Story Fix Page"]
    View --> Fetch["useSelfFetch and URL Query"]
    Detail --> Fetch
    Cve --> Fetch
    Fetch --> Api["Host Story API"]
    View --> Grid["Security Story Grid"]
    Grid --> Card["Security Story Card"]
    Card --> ContentLink["Host Content Link Rule"]
    Detail --> Card
    Cve --> CardList["Security Story Card List"]
    CardList --> Card
    Detail --> Facts["Security Story Facts"]
    Detail --> Figures["Impact Figures and Meters"]
    Cve --> Facts
    Cve --> Figures
    View --> Urgency["Urgency Cards"]
    Detail --> HostActions["Host Facts and Actions"]
    Fix --> HostActions
    Evidence["Evidence Strip"] --> EvidenceCard["Evidence Card"]
    EvidenceCard --> ContentLink
```

### Component Layers

1. **Page surfaces** coordinate fetching, routing, shell layout, and host configuration.
2. **Collection surfaces** render grids, lists, decks, urgency filters, pagination, and evidence strips.
3. **Story primitives** render cards, fixed-height text runs, metadata, covers, checkers, sources, figures, facts, and meters.
4. **Domain utilities and types** define story response contracts, URL values, copy, date formatting, CVE calculations, and content-link resolution.
5. **Shared platform primitives** provide loading scopes, skeletons, typography, cards, navigation, share controls, and responsive layout behavior.

## Main Surface: Security Stories View

`SecurityStoriesViewProps` defines the public contract:

- `endpoint`: GET endpoint for the list, defaulting to `/api/stories`.
- `initialData`: optional `SecurityStoryListResponse` used to hydrate the initial page.
- `itemsPerPage`: page size sent to the server and used for skeleton and reserved-slot counts.
- `className`: host styling extension point.

The view derives its fetch key from the URL. It reads:

- `search` for free-text search.
- `urgency` for the normalized urgency value.
- `tags` for serialized tag slugs.
- `page` for the one-based page number.
- `pageSize` from the configured item count.

The resulting request has the form `endpoint?page=&pageSize=&search=&urgency=&tags=` with empty filters omitted. This makes browser navigation, reloads, deep links, and server-rendered hydration agree on the same data request.

```mermaid
flowchart LR
    Url["URL Search Params"] --> Parse["Parse and Normalize"]
    Parse --> Query["Build Story Query"]
    Query --> Fetch["useSelfFetch"]
    Fetch --> Response["Security Story List Response"]
    Response --> Toolbar["Toolbar and Search"]
    Response --> Urgency["Urgency Cards"]
    Response --> Stories["Story Grid"]
    Response --> Pager["Unified Pagination"]
```

### Filter And Pagination Behavior

Changing a search, urgency, or tag filter removes the page parameter so the next request starts at page one. Clearing filters removes all supported story parameters. Navigation uses `router.replace` with `scroll: false`, which preserves the current document position while the list changes.

The filter toolbar appears while loading, whenever a filter is active, or once the server reports at least two stories. Urgency cards show the meaning of each urgency and, when list counts are available, the number of stories at each level. Selecting an already selected urgency clears it.

The server remains authoritative for filtering, counts, and pagination. The client does not fetch an unbounded collection and filter it locally.

### Loading, Empty, And Error States

The view uses `LoadingRegion`, `SecurityStoryGrid`, `TextLineSkeleton`, and `UnifiedPagination` to keep the loaded and loading layouts structurally aligned.

- Loading draws a full page of card skeletons based on `itemsPerPage`.
- A filtered result reserves invisible card slots so the page does not jump when fewer cards are returned.
- A normal empty result says that no stories have been published yet.
- A filtered empty result distinguishes a general filter miss from an urgency miss.
- A search correction can show what the server searched for when it normalized or corrected the submitted words.
- A failed request renders `LoadError` with a retry action.
- Pagination is displayed only when the current result contains stories and the response reports more than one page.

## Story Card System

### Security Story Card

`SecurityStoryCardProps` defines a card that is a single content link for a story. Its default size includes:

- Story kind, urgency, software, and date metadata.
- A clamped title beside the story cover.
- A meaning line.
- A `For you if:` line.
- A `The fix:` line.
- Source and fact-checker information.

The digest size is intentionally denser. It omits the cover and source row, keeps the urgency and headline, and displays one line each for meaning and the fix. This allows the same story data to serve email recap layouts without introducing a second story-card contract.

Links are created with `useContentCardLink` and `SECURITY_STORY_DOCUMENT_TYPE`. A story's explicit URL can be used when available; otherwise the host's content URL composer resolves the destination from its document type and slug.

### Fixed Text Runs

`StoryLines` and `StoryTextLines` establish a fixed number of lines for each card text run. `storyLinesClass` maps supported line counts to explicit CSS classes rather than constructing utility class names dynamically. This ensures the required CSS is generated and keeps cards at a predictable height.

`SecurityStoryCardLines` always draws the meaning, audience, and fix runs. Missing story text therefore does not collapse a card, and loading skeletons occupy the same line boxes as loaded text. Text is clamped visually but remains available as a tooltip through the title attribute on the text block.

### Grid And List

`SecurityStoryGridProps` controls a responsive grid with a minimum practical card width of 360 pixels and at most three columns. `reserveSlots` adds invisible cards for filtered pages so the overall region remains stable.

`SecurityStoryCardListProps` provides the single-column equivalent. Its `digest` size is intended for recap or email-style rows. Both collection components use `useLoadingScope` and render the same card skeletons while data is unavailable.

### Deck

`SecurityStoryDeckProps` implements the stacked story presentation used by a home-stage surface. One story is in front, with remaining stories positioned behind it. Selecting a rear card changes the front index. The deck uses transform and opacity transitions, honors reduced-motion preferences, and keeps every story in the DOM so story links remain discoverable.

The `securityStoryDeckRoom` helper reserves vertical space for the visible card edges. `skeletonCount` controls the loading stack so the loading and loaded layouts have the same footprint.

## Detail And Fix Pages

### Security Story Detail Page

`SecurityStoryDetailPageProps` makes one story page portable across hosts. It accepts:

- `host`: `SecurityStoryHostFacts`, including action URLs, disclosure copy, optional PDF and CVE routes, sharing, and fix-page behavior.
- `slug`: story identifier appended to the endpoint.
- `initialData`: server-rendered story data.
- `endpoint`: base story endpoint, defaulting to `/api/stories`.
- `backButton`: custom or hidden return navigation.
- `shell`: whether to render the shared `ArticleDetailLayout`.
- `relatedContent`: host-provided content below the story.

The page fetches `${endpoint}/${slug}` and distinguishes request failure from not-found content. During loading it renders `SecurityStoryBody` inside `LoadingFallback`, using the module's shared loading scope so the header, article, fix card, facts, figures, evidence, and navigation all reserve their final shape.

The detail page places the article beside the fix card when there is room and collapses to one column on narrow layouts. Host facts are kept outside the story model so the library can render the same editorial content on OpenFrame, a public security site, or an embed without naming a particular site.

### Security Story Fix Page

`SecurityStoryFixPageProps` renders the assistant-oriented "How Mingo fixes it" journey. It receives the story, the story URL, host-provided examples, and a `SecurityStoryFixHost` action contract.

The page contains:

1. A title and explanatory line derived from the assistant identity and story subject.
2. The shared fix-step explanation.
3. Host-provided examples.
4. A return-to-story action.
5. A `FixWithMingoButton` action.
6. Optional host disclosure text.

The host can either provide a download flow with source tagging and trial information or provide `runInMingo`, which executes the story command in the host's existing assistant context.

## CVE Exploration

### Security Story CVE Page

`SecurityStoryCvePageProps` defines a standalone CVE page driven by `SecurityStoryCve` data. It fetches `${endpoint}/cves/<CVE id>` through `securityStoryCveApiPath`, or accepts `initialData` for SSR and previews.

The page organizes the record into four reader-oriented sections:

- **How serious it is:** CVSS severity, whether exploitation is listed, and FIRST EPSS likelihood.
- **Who this affects:** affected products, fixed versions, unaffected products, and advisories.
- **Stories about it:** related story cards and recap context.
- **In-depth technical details:** official records, listings, deadlines, ransomware status, weaknesses, CISA assessment, scores, vectors, and descriptions.

The page can also receive breadcrumbs, a back button, sharing metadata, a recap URL, and related host content. A missing CVE renders a not-found state; a transport error renders `SecurityStoryLoadError` with retry behavior.

### CVE Severity Model

The CVE page uses the shared security-story copy and CVE utilities to derive the displayed values:

- `primaryCvss` selects the primary score.
- `cvssBand` and `cvssBandLabel` map the score to a severity band.
- `cveIsExploited` evaluates current and historical exploitation listings.
- EPSS is displayed as a percentage and percentile meter when available.
- Ten CVSS meter cells represent a score out of ten.
- The page preserves historical listing removal information rather than silently deleting it.

```mermaid
flowchart TD
    CveData["Security Story CVE Data"] --> Severity["CVSS Severity"]
    CveData --> Exploited["Exploitation Listings"]
    CveData --> Epss["EPSS Probability and Rank"]
    CveData --> Affected["Affected and Fixed Versions"]
    CveData --> Stories["Related Stories"]
    CveData --> Technical["Technical Record"]
    Severity --> Tiles["Severity Tiles"]
    Exploited --> Tiles
    Epss --> Tiles
    Affected --> AffectSection["Who This Affects"]
    Stories --> StorySection["Stories About It"]
    Technical --> Facts["Technical Facts"]
```

## Evidence, Facts, Figures, And Meters

### Evidence Strip

`SecurityStoryEvidenceStripProps` renders sources behind a story as a shared drifting card strip. It uses `CardsStrip`, fixed 320-pixel card widths, and four skeleton cards while loading. A strip can optionally name the story behind each source through `SecurityStoryEvidenceStoryLink`.

The strip returns nothing when it is loaded with no items. While loading, it still renders the full placeholder strip so the page does not change shape when evidence arrives.

### Facts

`SecurityStoryFact` is the common label/value row contract. `SecurityStoryFacts` renders it as a responsive definition list: labels and values stack on narrow content areas and sit in two columns at the content breakpoint. Values may be plain text or linked React content, and `code` applies technical wrapping and code typography.

The same primitive supports a story's technical details and a CVE's technical record.

### Figures And Impact Tiles

`FigurePart` and the related helpers in `security-story-figures.ts` centralize the visual language for dates, source counts, story facts, and numerical figures. `splitFigure` separates numbers from surrounding words so values such as `30 to 60 days` can be rendered with consistent numeric emphasis.

`figureShare` recognizes meaningful proportions, including day counts representing a portion of a year and percentages representing tenths. It returns meter data only when a meter adds useful context.

`SecurityStoryImpactTileProps` defines the common anatomy for a statistic tile:

1. Caption.
2. Headline value.
3. Explanation of what the value counts.
4. Optional meter.
5. Source or study link.

`SecurityStoryFigureTileProps` adapts editorial story figures into impact tiles or lead figures. `SecurityStoryMeterValue` defines accessible meter labels, filled cells, and explanatory captions. Empty meters retain their layout space so adjacent tiles remain aligned.

## Urgency Model

`UrgencyCardsProps` is shared by explanatory pages and filterable lists. It uses the canonical urgency set from `types/security-story`, the meaning copy from `security-story-copy`, and `UrgencyBadge` for the visual label.

In informational mode, urgency cards are static. In list mode, each card is a toggle button with `aria-pressed`; empty urgency levels are disabled unless already selected. Selecting an urgency filters the story list, and selecting it again restores all urgency levels.

## Data And Host Contracts

The security-story components consume shared types from `openframe-frontend-core/src/types/security-story`. The central list response supplies at least the current page, total count, urgency counts, optional corrected search text, known tags, and story summaries. Detail and CVE responses supply the richer editorial and technical models.

The host integration boundary is expressed through props rather than global assumptions:

- `endpoint` controls where list, detail, and CVE data are read.
- `initialData` avoids a first client request after SSR.
- `SecurityStoryHostFacts` supplies host-owned PDF, CVE, sharing, disclosure, and fix behavior.
- `SecurityStoryFixHost` selects download-based or in-app assistant execution.
- `relatedContent` provides host-specific FAQ or related-content slots.
- `breadcrumbs`, `backButton`, and `shell` allow the same page to fit different navigation shells.

The library should not infer host routes. A host must pass actual routes and functions when a capability is enabled.

## Request And Navigation Lifecycle

```mermaid
sequenceDiagram
    participant Reader
    participant View as "Security Stories View"
    participant Router
    participant Api as "Host Story API"
    participant Grid as "Story Grid"

    Reader->>View: Open story list
    View->>Router: Read search, urgency, tags, page
    View->>Api: GET list with normalized query
    Api-->>View: Page, counts, tags, summaries
    View->>Grid: Render cards and reserved slots
    Reader->>View: Change filter
    View->>Router: Replace URL and reset page
    View->>Api: GET filtered page
    Api-->>View: Filtered response
    View->>Grid: Preserve loading shape and update cards
```

For a detail or CVE page, the lifecycle is similar: the page first uses SSR data when present, otherwise it fetches its resource, displays a loading fallback until the resource is ready, and then renders the complete page. Not-found and transport failures have separate user-facing states.

## Accessibility And Responsive Behavior

The module follows the shared frontend accessibility conventions:

- Search and urgency controls expose interactive state through shared controls and `aria-pressed` where appropriate.
- Cards use host-resolved links and visible focus classes.
- Loading regions announce asynchronous content through `LoadingRegion`.
- Meters expose their meaning through `role="img"` and an accessible label.
- Skeleton content is marked as non-content where appropriate and maintains the final layout.
- Titles and truncated card text remain available through tooltips.
- Reduced-motion users receive no deck transition animation.
- Grid columns are added only when cards have enough width for their title, cover, urgency, and fixed text runs.
- CVE technical values use wrapping rules that prevent long identifiers and vectors from overflowing.

## Failure Modes And Recovery

| Condition | Behavior |
| --- | --- |
| List request fails | `LoadError` with retry; the current URL filters remain intact. |
| Detail request fails | `SecurityStoryLoadError` with retry and back navigation. |
| Story or CVE is absent | Dedicated `EmptyState` not-found message. |
| Search returns no stories | Filtered empty state with a clear-filters action. |
| No stories exist | Unfiltered empty state explaining that stories are published after review. |
| Initial SSR data is present | First client request is skipped by `useSelfFetch`. |
| Unknown tag is in the URL | The raw slug remains removable even if the server has not returned its display name. |
| Evidence list is empty after loading | The evidence strip is omitted. |
| Optional editorial field is absent | The relevant fact, fix, or section detail is omitted rather than fabricated. |
| Host does not provide a fix page | Story links lead to the story's own fix steps. |
| Host has no Mingo runtime | The fix action uses the configured download flow. |

## Extension Guidance

When adding a new story surface:

1. Reuse `SecurityStoryCard`, `SecurityStoryCardList`, or `SecurityStoryGrid` instead of recreating card markup.
2. Use `SecurityStoryFacts` for label/value technical rows.
3. Use `SecurityStoryImpactTile` or `SecurityStoryFigureTile` for metrics so meters and loading slots stay consistent.
4. Route story links through `useContentCardLink` or the existing content-link helpers.
5. Keep filters and pagination URL-driven when the surface represents a collection.
6. Provide `initialData` when the host can render the first response server-side.
7. Add a loading form with the same number of rows, cells, and structural slots as the loaded surface.
8. Treat host URLs and assistant actions as explicit props; do not invent routes in the component.
9. Preserve optional content semantics: absent editorial data should remain absent.
10. Keep security-story copy and URL serialization in the existing utility modules rather than duplicating literals.

## Source Component Map

The following files define the core General Components Security Stories View behavior:

- `security-stories-view.tsx`: paginated list orchestration, URL filters, search, urgency, empty/error/loading states.
- `security-story-card.tsx`: reusable linked story card and digest variant.
- `security-story-card-lines.tsx`: fixed-height story text runs and skeletons.
- `security-story-card-list.tsx`: one-column story list.
- `security-story-grid.tsx`: responsive story grid and reserved slots.
- `security-story-deck.tsx`: stacked interactive story deck.
- `security-story-detail-page.tsx`: full story page and host boundary.
- `security-story-cve-page.tsx`: CVE page, severity, affected products, stories, and technical facts.
- `security-story-fix-page.tsx`: Mingo fix journey and host actions.
- `security-story-evidence-strip.tsx`: source and evidence strip.
- `security-story-evidence-story-link.tsx`: story link beneath evidence cards.
- `security-story-facts.tsx`: responsive technical fact rows.
- `security-story-figures.ts`: shared date, source, fact, figure, and meter calculations.
- `security-story-figure-tile.tsx`: editorial figure adapter.
- `security-story-impact-tile.tsx`: common metric tile.
- `security-story-meter.tsx`: accessible segmented meter.
- `security-story-host-facts.ts`: host-owned navigation, actions, and reader copy.
- `urgency-cards.tsx`: urgency explanation and filtering controls.

The module tree also associates several general frontend and ticket-related components with the broader `frontend-core` package. They are not part of the security-story rendering contract described here unless imported by one of the source files above.

## Package And Consumption Context

The OpenFrame OSS Library publishes `@flamingo-stack/openframe-frontend-core` at version `0.0.108`. The OpenFrame OSS Frontend consumes this package through the package preview channel recorded by the repository ecosystem metadata. The security-story module therefore functions as a public package surface: changes to exported props, story types, URL values, or link behavior can affect downstream applications.

The library is also consumed alongside the repository's Maven and Rust artifacts, but those artifacts are outside this module's runtime rendering path. This documentation intentionally describes the frontend security-story surface and its direct shared frontend primitives rather than unrelated backend libraries.
