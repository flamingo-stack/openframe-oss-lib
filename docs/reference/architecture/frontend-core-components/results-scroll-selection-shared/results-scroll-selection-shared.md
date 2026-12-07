# Results Scroll Selection Shared

## Purpose

The Results Scroll Selection Shared module is a reusable frontend component group in the OpenFrame frontend core library. It standardizes result-count messaging, scroll containers, selection provenance badges, article author presentation, developer-center list chrome, delivery lists, and documentation search.

The module is presentation-oriented, but several components also coordinate URL state, loading state, data fetching, navigation, and embed behavior. Its central design goal is consistency: consumers receive the same visual language, loading geometry, filtering semantics, and navigation behavior across OpenFrame surfaces and embeddable hosts.

## Scope and Components

| Area | Components | Responsibility |
| --- | --- | --- |
| Result presentation | `ResultsCountProps` | Displays a page range, total count, pluralized result type, and optional sorting text. |
| Scrolling | `ScrollAreaProps` | Wraps Radix Scroll Area primitives with OpenFrame styling and opt-in scrollbars. |
| Selection provenance | `SelectionSourceBadgeProps` | Identifies AI, manual, or placeholder selection through the shared vendor-tag visual. |
| Content attribution | `ArticleAuthorBylineProps` | Renders author identity, avatar, date, role, biography, links, and loading state. |
| Developer-center delivery | `DeliveryListsProps` | Fetches and displays completed and active delivery tasks using URL-driven filters. |
| Developer-center row layout | `DevCardRowContentProps` | Provides aligned title, metadata, description, badges, and row-level skeletons. |
| Developer-center page composition | `DevSectionPageProps` | Composes page layout, back navigation, section chrome, list content, and FAQ content. |
| Developer-center controls | `DevSectionViewProps` | Owns section heading, search, filter pills, URL synchronization, and data-sync presentation. |
| Documentation search | `DocSearchBarProps` | Connects a caller-owned search hook to the canonical search input and result-row renderer. |
| Documentation result rendering | `DocSearchResultRowEntry`, `DocSearchResultRowProps` | Renders source icon, title, and relative path for a documentation result. |
| Documentation search behavior | `UseDocSearchConfig` | Debounces and fetches documentation search results, maps responses, and executes navigation or Ask AI actions. |

## Architecture Overview

The module has three cooperating layers:

1. **Visual primitives** provide stable layout and styling. `ScrollArea`, `ResultsCount`, `SelectionSourceBadge`, `ArticleAuthorByline`, and `DocSearchResultRow` are mostly render-focused.
2. **Shared page composition** assembles developer-center experiences. `DevSectionPage` supplies the page shell, `DevSectionView` supplies controls, and `DeliveryLists` supplies a concrete list body.
3. **Interaction and integration seams** keep host-specific concerns injectable. Search endpoints, content URL composition, in-page navigation, API endpoints, URL parameter names, and back-button behavior can be overridden without duplicating the shared UI.

```mermaid
flowchart TD
    Host["Embedding Application"] --> Page["DevSectionPage"]
    Page --> View["DevSectionView"]
    View --> Controls["Search and Filter Controls"]
    View --> List["Section List Body"]
    List --> Delivery["DeliveryLists"]
    Delivery --> Tables["Completed and Active Tables"]
    Delivery --> Api["Delivery API Endpoints"]

    SearchHost["Documentation Search Consumer"] --> Hook["useDocSearch"]
    Hook --> SearchBar["DocSearchBar"]
    SearchBar --> ResultRow["DocSearchResultRow"]
    Hook --> SearchApi["Documentation Search Endpoint"]
    Hook --> Navigation["Navigation or Ask AI Action"]

    Primitive["Shared Visual Primitives"] --> Page
    Primitive --> SearchBar
    Primitive --> ResultRow
```

## Loading and Layout Stability

Loading behavior is deliberately component-owned. Components use the shared loading scope rather than relying only on parent-level placeholders:

- `ResultsCount` keeps the count row in place and replaces the two numeric values with inline bars.
- `ArticleAuthorByline` keeps the author card dimensions while drawing an avatar, name, job-title, and biography skeleton.
- `DevCardRowContent` mirrors title, subtitle, description, and badge geometry in its skeleton.
- `DeliveryLists` prevents requests inside a page loading scope and passes loading state to each delivery table.
- `DocSearchBar` delegates loading rows to `SearchInput`, while `useDocSearch` derives whether the query is currently waiting for debounce or a response.

This approach minimizes layout shift and ensures that loading markup occupies the same structural space as loaded markup.

## Results and Selection Primitives

### Results Count

`ResultsCountProps` requires `currentPage`, `pageSize`, `totalResults`, and a `resultType` constrained to `vendors` or `posts`. It calculates:

- `startIndex` as `(currentPage - 1) * pageSize + 1`.
- `endIndex` as the smaller of `currentPage * pageSize` and `totalResults`.
- Singular or plural labels based on whether exactly one result exists.

The component returns no content for an empty result set. While the shared loading scope is active, it renders a skeleton row with the same spacing and text treatment. An optional `sortingMessage` is shown after the result range.

### Scroll Area

`ScrollAreaProps` extends the Radix Scroll Area root properties and adds `showScrollbar`. Scrollbars are hidden by default to match the global product requirement. When enabled, the component renders a styled vertical scrollbar and corner element; the underlying viewport always fills the available width and height.

The exported `ScrollBar` can also be used independently. Both components use the shared `cn` utility so host-supplied classes can extend or override the base styling.

### Selection Source Badge

`SelectionSourceBadgeProps` accepts `source` values of `ai`, `manual`, or `placeholder`, plus optional `className` and `hidden` values. The implementation delegates the visual treatment to `VendorTag`, preserving the existing OpenMSP design-token behavior instead of maintaining a second badge system.

## Article Author Byline

`ArticleAuthorBylineProps` describes an article-shaped author block used by blog posts, product releases, onboarding guides, and investor updates. The component supports:

- Required author text, with null or empty values causing the loaded component to render nothing.
- Optional avatar, biography, job title, publication date, author link, and fallback biography.
- `md` and `lg` avatar sizes.
- Host-provided `proxyImageUrl` or ambient chat-runtime image proxying.
- Embed-safe link and image shims for Next.js and non-Next hosts.

The render order is avatar, author and metadata, then biography. Dates use the shared UTC-pinned formatter so server and client render the same day. Biography text is normalized with the shared formatting helper; an explicit fallback is used only when the normalized biography is empty.

```mermaid
flowchart LR
    AuthorInput["Author Props"] --> Runtime["Optional Image Proxy Runtime"]
    AuthorInput --> Byline["Article Author Byline"]
    Runtime --> Byline
    Byline --> Avatar["Avatar or Placeholder"]
    Byline --> Metadata["Name, Role, and Date"]
    Byline --> Biography["Biography or Fallback"]
    Loading["Loading Scope"] --> Skeleton["Byline Skeleton"]
```

## Developer-Center Composition

### Dev Section Page

`DevSectionPageProps` is the full-page factory for developer-center routes such as roadmap, bug fixes and enhancements, and releases. It composes:

1. Optional standalone `PageShell`.
2. Canonical `PageLayout` with title, subtitle, and optional back button.
3. `DevSectionView` with the section controls and list body.
4. Shared page FAQ content.

The `shell` flag prevents nested page containers when an embedding application already supplies the main page shell. Title and subtitle overrides allow a host to reuse the behavior with non-OpenFrame copy.

### Dev Section View

`DevSectionViewProps` identifies a section through `sectionKey`, which resolves configuration from the shared `OPENFRAME_DEV_SECTIONS` registry. The registry supplies section title, search configuration, filter configuration, and mirror metadata.

The component owns the URL contract:

- Search text is controlled locally and committed on Enter.
- Clearing the search commits immediately and removes configured companion parameters.
- Filters are written to the URL, omitting the default filter value.
- URL changes from navigation, tab changes, or browser history re-synchronize the input.
- `PageDataSyncProvider` and `PageDataSyncRow` expose where records are mirrored from.

`showHeading` lets a compact tabbed surface render its own heading, while a `DevSectionPage` can route the title through `PageLayout` and retain only the controls.

### Dev Card Row Content

`DevCardRowContentProps` defines the stable inner layout for a developer-center row. The caller supplies the right-side badges as a `ReactNode`, allowing delivery, ticket, and future surfaces to choose their own badge count and behavior. The row itself remains behavior-free and can be wrapped in either a static container or an interactive button.

The left column reserves separate blocks for title, uppercase metadata, and a three-line description. Empty descriptions use configurable fallback copy. Loading state is activated either by the shared loading scope or the explicit `loading` prop, and forwards `data-*` markers through the row so list instrumentation remains intact.

### Delivery Lists

`DeliveryListsProps` exposes two independently configurable endpoints:

- `completedApiEndpoint`, defaulting to `/api/delivery/completed`.
- `inProgressApiEndpoint`, defaulting to `/api/delivery/in-progress`.

It also exposes `searchParamKey` and `taskTypeParamKey`. These names must match both the keys written by `DevSectionView` and the keys expected by the delivery API. The component reads those values from the URL, fetches both buckets in parallel, and applies the same query string to each request.

The request lifecycle is guarded against stale responses. When URL filters change, the previous effect is cancelled so a slower earlier request cannot overwrite newer results. Empty envelopes are normalized to empty arrays. The component also:

- Reports the first available synchronization metadata.
- Renders canonical loading, empty, and error states.
- Supports filter reset without a full page scroll.
- Uses `useScrollToHash` for deep links such as delivery-record anchors.
- Renders separate Recently Completed and Active Tasks tables.

```mermaid
sequenceDiagram
    participant User
    participant View as "DevSectionView"
    participant Lists as "DeliveryLists"
    participant Api as "Delivery APIs"
    participant Tables as "Delivery Tables"

    User->>View: Enter search or choose filter
    View->>View: Update URL parameters
    View->>Lists: Re-render with new URL state
    Lists->>Api: Fetch completed bucket
    Lists->>Api: Fetch active bucket
    Api-->>Lists: Return items and sync metadata
    Lists->>Tables: Render filtered buckets
```

## Documentation Search

### Doc Search Bar and Result Row

`DocSearchBarProps` is a presentation wrapper around the shared `SearchInput`. It accepts query state, results, loading state, selection behavior, and optional rendering controls. The default renderer is `DocSearchResultRow`, but callers can provide a custom renderer when a surface needs different row chrome.

The wrapper preserves mouse modifier information in `onResultSelect`, allowing command-click, control-click, shift-click, alternate-click, and non-primary clicks to retain new-tab behavior.

`DocSearchResultRow` uses a minimal compatible result shape: optional title, path, and metadata. It resolves a source icon from metadata and renders the title, falling back to the path. For non-group results with a slash-containing path, it adds a relative-path breadcrumb.

### Documentation Search Hook

The `useDocSearch` hook and `UseDocSearchConfig` configuration make search usable in both the main application and reverse-proxied embeds. Required configuration includes `source` and `baseRoute`; optional configuration supports table narrowing, endpoint replacement, in-page document swapping, and content URL composition.

The hook workflow is:

1. Read the query and debounce it by 300 milliseconds.
2. Require at least two non-whitespace characters before searching.
3. Request `/api/docs/search` or the configured endpoint with `q`, `source`, `limit`, and optional `tableIds` parameters.
4. Validate the `{ success, data }` envelope instead of trusting the response type.
5. Drop malformed rows without a title and map valid rows into `SearchInput` results.
6. Cancel stale requests and clear results for failed or unsuccessful responses.
7. Resolve each selected result into same-tab navigation, new-tab navigation, an Ask AI action, or a no-op.

The hook uses the optional chat runtime for endpoint and content URL defaults. A host-supplied `composeContentUrl` takes precedence over the runtime. This lets the same search result follow the host's route map rather than navigating to a canonical hub URL.

```mermaid
flowchart TD
    Query["User Query"] --> Debounce["300 ms Debounce"]
    Debounce --> Minimum{{"At Least 2 Characters?"}}
    Minimum -->|"No"| Empty["Clear Results"]
    Minimum -->|"Yes"| Fetch["Fetch Search Envelope"]
    Fetch --> Validate{{"Successful Data Array?"}}
    Validate -->|"No"| Empty
    Validate -->|"Yes"| Map["Validate and Map Rows"]
    Map --> Dropdown["Render Search Dropdown"]
    Dropdown --> Select["Select Result"]
    Select --> Action["Resolve Navigation or Ask AI Action"]
```

## Data, Navigation, and Embed Contracts

The module intentionally keeps host-specific behavior at explicit seams:

- **API seams:** delivery endpoints and documentation search endpoint are configurable.
- **URL seams:** developer-center parameter names and content URL composition are configurable.
- **Navigation seams:** in-page document swaps, runtime navigation, back-button routes, and new-tab behavior are injectable.
- **Rendering seams:** documentation result row rendering and developer-center badge content are caller-controlled.
- **Runtime seams:** image proxying and chat-runtime endpoint configuration are optional, so components remain usable outside a mounted application provider.

Consumers should preserve the documented coupling between URL writers and URL readers. In particular, changing the search or task-type parameter names requires changing the developer-center chrome and the delivery API contract together.

## Error and Empty-State Behavior

The module uses shared UI primitives for predictable states:

- Empty result counts disappear rather than showing a misleading zero-range message.
- Delivery failures use the canonical `LoadError` retry affordance.
- Delivery filters with no matching items use `ListEmptyState`, including a reset action when filters are active.
- Documentation search failures clear the dropdown instead of leaving stale results visible.
- Missing authors produce no loaded byline; missing authors in a loading scope produce a skeleton.

## Maintenance Guidance

When extending the module:

1. Prefer existing shared utilities and primitives for styling, formatting, loading, navigation, and empty states.
2. Keep loading skeleton geometry synchronized with the loaded component.
3. Treat URL parameter names as API contracts, not local implementation details.
4. Keep host-specific route and runtime behavior behind props or optional runtime interfaces.
5. Preserve cancellation guards around asynchronous effects.
6. Validate external response envelopes before mapping data.
7. Use the existing component seams rather than duplicating search, badge, page-layout, or navigation logic in consuming applications.

## Package Context

These components are part of the published `@flamingo-stack/openframe-frontend-core` package from the OpenFrame OSS Library. The library publishes version `0.0.108` in the repository ecosystem metadata. The OpenFrame OSS Frontend consumes this package through its package-preview dependency channel, while the broader OpenFrame frontend surfaces consume the shared components as library code.
