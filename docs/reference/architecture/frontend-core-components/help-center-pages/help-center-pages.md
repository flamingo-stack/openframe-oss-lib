# Help Center Pages

The Help Center Pages module provides ready-to-mount React page compositions for public and authenticated OpenFrame help-center experiences. It turns lower-level views, data hooks, layout primitives, and shared content sections into complete pages with consistent navigation, loading, error, responsive, and host-integration behavior.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its source is in the [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/help-center-pages).

## Purpose and Scope

Help Center Pages is a composition layer rather than a data-access service. Each exported page component owns page chrome and delegates domain rendering to an existing view or shared section. Hosts generally provide API proxy paths, optional server-rendered data, navigation configuration, analytics callbacks, and content slots.

The module standardizes several concerns:

- Standalone rendering through `PageShell` and `PageLayout`.
- Embedded rendering when a host already owns the page container, using `shell={false}`.
- Optional back navigation with a host-controlled label and destination.
- Server-rendered initial data that can skip the first client request.
- Loading skeletons and scoped loading behavior.
- Retryable load errors for public projections.
- Consistent content-section, card, FAQ, status, and navigation composition.
- Host extension points such as `belowContent`, `beforeFaq`, custom card builders, and analytics callbacks.

## Architecture Overview

The module contains seven page entry points. Five wrap an existing self-contained view with `DevSectionPage`; two build richer page bodies directly because their content requires page-level orchestration.

```mermaid
flowchart TD
    Host["Host application"] --> Pages["Help Center Pages"]
    Pages --> Chrome["PageShell and PageLayout"]
    Pages --> Dev["DevSectionPage"]
    Pages --> Direct["Direct page orchestration"]
    Dev --> Delivery["DeliveryLists"]
    Dev --> Guides["OnboardingGuidesCatalogView"]
    Dev --> Releases["ProductReleasesView"]
    Dev --> Roadmap["RoadmapView"]
    Direct --> Downloads["Downloads sections and cards"]
    Direct --> Trust["Trust Center sections and controls"]
    Pages --> Hooks["Data hooks and SSR hydration"]
    Hooks --> APIs["Host API or content proxy"]
```

## Page Inventory

| Page | Primary responsibility | Default data source | Main extension points |
| --- | --- | --- | --- |
| `DeliveryPage` | Shows recently completed work and active tasks | Two delivery GET endpoints | `belowContent`, titles, back button, shell mode |
| `DownloadAppsPage` | Shows desktop installers, package commands, mobile stores, QR installation, and optional web access | `DownloadsPublic` projection | SSR data, download analytics, open-app links, web card |
| `OnboardingGuidesCatalogPage` | Provides searchable and section-filtered onboarding guides | Guide and section-summary endpoints or SSR data | Base path, active section, `belowContent`, shell mode |
| `ProductReleasesListPage` | Lists product releases and routes cards to release details | Releases list endpoint or SSR data | Detail base path, card-prop builder, `belowContent` |
| `RoadmapPage` | Displays roadmap work with optional voting | Roadmap list and vote endpoints or SSR data | Voting options, refresh URL builder, left margin, `belowContent` |
| `TrustCenterPage` | Presents compliance, controls, documents, subprocessors, AI practices, contact, and FAQ content | Trust-center projection and controls endpoint | Request-access flow, attribution, loading shapes, `beforeFaq`, shell mode |

## Shared Page Contract

All page components are client components and expose a similar host-facing contract.

### Standalone and Embedded Rendering

By default, pages render their own page shell. Hosts that already provide an application layout can pass `shell={false}`. In that mode, the page returns a padded content container while avoiding a second standalone shell.

The wrapper pages forward common layout properties to `DevSectionPage`. The download and trust-center pages use local chrome helpers so they can place page-specific header actions, status rows, or FAQ content around the body.

### Navigation

`backButton` accepts a label and destination, or `false` to remove the control. When enabled, the page uses the navigation shim and defaults to a home destination. This keeps routing decisions in the host while preserving a consistent visual affordance.

### SSR and Client Fetching

Pages that accept `initialData`, `initialItems`, `initialGuides`, or `initialSections` can be hydrated from a server response. The underlying view or hook then avoids an unnecessary first request. When no initial projection is supplied, the page uses its configured endpoint and renders a loading state before data arrives.

### Loading and Error States

Loading behavior is intentionally part of the page contract. Download and trust-center pages render page-specific skeleton layouts. The wrapper pages delegate loading behavior to their child views. Public projection failures display a retryable error through the underlying hook or view rather than silently rendering an incomplete page.

## Delivery Page

Source: [delivery-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/delivery-page.tsx)

`DeliveryPage` is the complete delivery-status page. It supplies `sectionKey="delivery"` to `DevSectionPage` and renders `DeliveryLists` inside the resulting chrome.

### Data and Configuration

- `completedEndpoint` configures the recently completed bucket and defaults to `/api/delivery/completed`.
- `inProgressEndpoint` configures the active tasks bucket and defaults to `/api/delivery/in-progress`.
- `title` and `subtitle` override section defaults.
- `belowContent` adds host-owned content below both lists while remaining inside the page chrome.
- `shell` selects standalone or embedded layout behavior.

The page does not transform delivery records. It passes endpoint configuration to `DeliveryLists`, keeping list fetching and table presentation in the shared delivery implementation.

## Download Apps Page

Source: [download-apps-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/download-apps-page.tsx)

`DownloadAppsPage` adapts a `DownloadsPublic` server projection into a responsive installation catalog. It can display desktop installers, package-manager commands, mobile store badges, a mobile installation QR code, and a host-provided web signup card.

### Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host application"
    participant Page as "DownloadAppsPage"
    participant Hook as "useDownloads"
    participant API as "Downloads endpoint"
    participant Visitor as "Visitor"

    Host->>Page: Render endpoint or initialData
    Page->>Hook: Request DownloadsPublic
    Hook->>API: GET configured endpoint when needed
    API-->>Hook: Desktop and mobile projection
    Hook-->>Page: Data, loading state, or error
    Page->>Page: Group installers and commands by operating system
    Page-->>Visitor: Cards, store badges, QR code, or retry state
    Visitor->>Page: Download installer or copy command
    Page->>Host: Report DownloadActionEvent when configured
```

### Desktop Behavior

Desktop entries are grouped by the supported operating systems in `DESKTOP_OSES`. A system receives a card when it has at least one binary installer or package-manager command. Installers preserve server order. The first installer is the primary action; additional architectures use quieter buttons and receive architecture-aware labels when needed.

Each command is rendered in a `CommandBox` with clipboard support. The page reports either an `installer` or `command` action through `onDownloadAction`, allowing the host to own analytics.

`openAppHref` lets a host replace a downloaded installer's action with an Open App link after the host knows that the installer has been used. The page does not persist that state itself.

### Mobile and Web Behavior

The mobile section renders only store badges returned by the server. If the server supplies `mobile.install`, the page adds a QR card using the server-provided install URL. The page does not create a fallback install URL or perform the redirect itself.

The optional `web` property creates a final no-install card. Its title, description, and action are entirely host-provided, so the library does not embed a signup route.

### Loading and Empty Data

While the projection loads, desktop and mobile skeletons preserve the eventual card structure. After data arrives, unsupported systems, missing installers, missing commands, and unavailable stores disappear rather than rendering empty placeholders. If the request fails before data is available, the page presents a retryable error.

## Onboarding Guides Catalog Page

Source: [onboarding-guides-catalog-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/onboarding-guides-catalog-page.tsx)

`OnboardingGuidesCatalogPage` supplies `sectionKey="onboarding"` and delegates catalog behavior to `OnboardingGuidesCatalogView`. The view supports RAG search, section pills, guide cards, and controlled initial state.

### Data Modes

The page supports two equivalent modes:

1. Self-fetch mode, using `guidesEndpoint` and `sectionsEndpoint`.
2. Controlled or SSR mode, using `initialGuides`, `initialSections`, and optionally `initialSection`.

`basePath` controls the mounted URL prefix used for guide links and section query-state updates. The page itself does not reinterpret guide records; it forwards the values verbatim to the catalog view.

## Product Releases List Page

Source: [product-releases-list-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/product-releases-list-page.tsx)

`ProductReleasesListPage` wraps `ProductReleasesView` with `sectionKey="releases"`. It is responsible for page-level configuration while the shared release view owns list rendering and card presentation.

### Configuration

- `releasesEndpoint` changes the list API route and defaults to `/api/releases`.
- `initialData` hydrates the first release page from the server.
- `basePath` is the fallback detail URL prefix and defaults to `/releases`.
- `buildCardProps` lets a host derive custom card properties from each `ProductRelease`.
- Detail navigation uses the runtime content URL composition when that integration is available.
- `belowContent` adds host content below the release list.

This separation keeps API routing and host-specific card decoration at the page boundary while preserving a reusable release view.

## Roadmap Page

Source: [roadmap-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/roadmap-page.tsx)

`RoadmapPage` wraps `RoadmapView` with `sectionKey="roadmap"`. It supports server-hydrated roadmap items, task refresh after voting, and configurable voting behavior.

### Voting Precedence

The `votingOptions` object takes precedence over the shorthand `voteApiEndpoint`. If no full options object is supplied but `voteApiEndpoint` is present, the page creates the minimal voting configuration for the view. `buildRefreshUrl` defaults to the conventional `/api/roadmap/<id>` pattern and can be replaced when a host uses a different route.

`showLeftMargin` controls the indented full-page roadmap presentation used by some hosts. `belowContent` is suitable for related-content rails or other host-owned content below the roadmap.

## Trust Center Page

Source: [trust-center-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/trust-center-page.tsx)

`TrustCenterPage` is the most stateful page in the module. It renders a public trust projection as an anchored reading experience with monitoring status, document access, controls search, a request-access modal, a sticky section rail, and an optional FAQ closing section.

### Trust Center Data Model

The public projection supplies frameworks, control domains, policies, documents, subprocessors, AI practices, FAQs, synchronization timestamps, monitoring-window metadata, connection state, data-source information, and the document-request category. The controls panel performs server-side queries against the controls endpoint; the page does not filter the controls locally.

### Section Composition

```mermaid
flowchart LR
    Projection["TrustCenterPublic"] --> Visibility["Visible section selection"]
    Visibility --> Compliance["Compliance"]
    Visibility --> Controls["Controls search"]
    Visibility --> Documents["Documents"]
    Visibility --> Subprocessors["Subprocessors"]
    Visibility --> AI["AI and data use"]
    Visibility --> Contact["Contact"]
    Visibility --> FAQ["FAQ"]
    Documents --> Request["Document request modal"]
    Sections["Sticky section navigation"] --> Visibility
    Sections --> Hash["URL hash and scroll spy"]
```

The section order comes from `TRUST_CENTER_SECTIONS`. During loading, all known sections are shown so each section can draw its own skeleton. Once data is available, `visibleTrustCenterSections` removes sections that have no content.

### Monitoring Status

Monitoring status is derived after hydration from synchronization time and the server-provided monitoring window. Before hydration, a connected page remains neutral and reports that status is being checked, preventing server-rendered content from making a clock-dependent claim. An interval re-evaluates the status every minute while the page remains open.

### Navigation and Accessibility

`useScrollSpy` keeps the sticky section rail, active section, and URL hash aligned. `useScrollToHash` supports direct links and browser history navigation. The shared sticky-header offset ensures that a section selected from the rail lands below the fixed header.

### Documents and Request Access

When any document requires access, the page exposes a `Request access` header action. Document rows can also open the request modal for a specific document. The request category comes from the server projection, while the modal interaction remains local to the page.

### FAQ Placement and Host Content

`beforeFaq` inserts host content after trust sections and before the FAQ. When that slot is present, the FAQ is rendered separately at full page width instead of inside the section-and-rail grid. `attribution` controls the source and PDF row, avoiding duplicate attribution when a host already renders it elsewhere.

## Integration Guidance

### Recommended Host Setup

1. Choose `shell={true}` for a route that does not already provide the canonical page container.
2. Choose `shell={false}` when mounting inside an existing OpenFrame application layout.
3. Pass server-fetched initial data when the host already has the public projection.
4. Pass content-proxy endpoints rather than assuming the library's default API paths are reachable from the browser.
5. Keep host-specific analytics, signup actions, and routing in the page props.
6. Use `belowContent` or `beforeFaq` for host-owned content rather than duplicating the page's internal layout.

### Endpoint Ownership

Default endpoint values are convenient conventions, not embedded backend implementations. A host can replace them for tenant routing, content proxies, versioned APIs, or deployment-specific paths. The page components do not invent fallback content when the server omits an installer, store listing, trust section, guide, or release.

## Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `DeliveryPageProps` | Configures delivery buckets and page chrome. |
| `DownloadAppsPageProps` | Configures downloads projection, rendering mode, analytics, and optional web access. |
| `DownloadAppsWebOption` | Describes the host-owned no-install card. |
| `OnboardingGuidesCatalogPageProps` | Configures guide and section data modes, URL mounting, and chrome. |
| `ProductReleasesListPageProps` | Configures release retrieval, hydration, card adaptation, and detail URLs. |
| `RoadmapPageProps` | Configures roadmap retrieval, voting, refresh behavior, layout, and chrome. |
| `TrustCenterPageProps` | Configures trust projection retrieval, document access, monitoring presentation, FAQ behavior, and loading shapes. |

## Operational Considerations

- Keep endpoint responses aligned with the corresponding public projection types; the page intentionally adapts to server data instead of manufacturing missing values.
- If a host uses SSR hydration, ensure the initial projection matches the endpoint contract so client revalidation does not cause avoidable layout changes.
- Provide stable route prefixes through `basePath` when page cards are mounted below a non-root route.
- Supply custom skeleton row counts only when the host knows the expected trust-center collection sizes.
- Treat exported props and types as public package API. Downstream consumers include the OpenFrame OSS Frontend and other OpenFrame applications.

## Source Files

- [Delivery page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/delivery-page.tsx)
- [Download apps page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/download-apps-page.tsx)
- [Onboarding guides catalog page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/onboarding-guides-catalog-page.tsx)
- [Product releases list page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/product-releases-list-page.tsx)
- [Roadmap page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/roadmap-page.tsx)
- [Trust center page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/help-center-pages/trust-center-page.tsx)
