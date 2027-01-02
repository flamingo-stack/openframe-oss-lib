# General Components Next Styles D

## Purpose

The General Components Next Styles D module is a cross-surface TypeScript and React component slice of `openframe-frontend-core`. It combines Next.js stylesheet-build helpers with reusable presentation components, page chrome, forms, loading primitives, search and content-list surfaces, media tools, theme providers, and shared OpenFrame workflows.

The module is deliberately host-configurable. Components accept endpoint paths, navigation callbacks, render slots, initial server data, and branding values instead of importing application-specific data access. This lets the same surfaces run in the OpenFrame frontend, embedded hosts, and other consumers of the published `@flamingo-stack/openframe-frontend-core` package.

## Scope and Published Context

The module is part of the frontend core artifact published as `@flamingo-stack/openframe-frontend-core` at version `0.0.108`. Its source is organized under `openframe-frontend-core/scripts` and `openframe-frontend-core/src/components`.

The provided component set contains no child module beneath General Components Next Styles D. The module is therefore documented as one integrated surface, with the component families below describing its internal boundaries.

## Architecture Overview

The module has four broad layers:

1. **Build and style integration** — `withInlineStyles`, `withRouteStyles`, stylesheet measurement, import resolution, route-source discovery, and Tailwind configuration helpers.
2. **Shared runtime primitives** — authentication fallback, dynamic and persistent theme providers, loading regions and skeletons, layout slots, page headings, navigation, and image or icon resolution.
3. **Reusable interaction surfaces** — comments, contact forms, search, filtering, media carousels, crop tools, onboarding, empty states, and date selection.
4. **Content and workflow surfaces** — entity lists, authors, case-study quotes, legal documents, releases, roadmap items, delivery lists, security-story remediation, and product-specific links.

```mermaid
flowchart TD
    Build["Next.js Build and Style Helpers"] --> Runtime["Shared Runtime and Design Primitives"]
    Runtime --> Layout["Page Layout and Navigation"]
    Runtime --> Loading["Loading and Skeleton System"]
    Runtime --> Media["Images Icons and Media"]
    Runtime --> Forms["Forms and Comment Workflows"]
    Runtime --> Content["Content Lists and Detail Surfaces"]
    Layout --> Content
    Loading --> Content
    Media --> Content
    Forms --> Content
    Host["Consuming Application or Embed Host"] --> Build
    Host --> Runtime
    Host --> Content
```

## Core Design Contracts

### Host Configuration Instead of Application Coupling

The components expose seams for values that differ between applications:

- Endpoint paths such as release, roadmap, delivery, legal, search, contact, and vote routes.
- Navigation through callbacks, link prop bundles, router callbacks, and embed shims.
- Server-provided data through `initialData` or `initialItems` to avoid an unnecessary first client request.
- Optional renderers and sections for markdown, roadmap, delivery, video, related content, and form fields.
- Runtime services such as image proxying, chat endpoints, authentication, and platform identity.

### Stable Loading Geometry

The loading system is not only decorative. Components preserve their loaded layout while data is unavailable:

- `LoadingRegion` announces a loading area once with `aria-busy` and a polite status.
- `UnifiedSkeleton` supplies the shared animated surface and respects reduced-motion preferences.
- `TextLineSkeleton` and `TextLinesByBreakpointSkeleton` size placeholders from the same typography and responsive line counts as the loaded text.
- Components such as cards, lists, headings, metadata cells, and forms keep their boxes while content resolves.
- Optional record-dependent sections are marked as optional by their owning surface so absent data does not create a false layout requirement.

### Embed-Safe Rendering

The component set uses link, image, router, and fetch shims where host behavior can differ. Content requests use the shared content-fetch path, which allows a host to provide authentication or reverse-proxy behavior. Several components also support explicit URL transformers or injected proxy functions for images.

### Accessibility and Interaction Semantics

The components consistently provide labels, focus behavior, keyboard interaction, inert loading placeholders, semantic headings, status announcements, and error descriptions. Examples include focus restoration after a failed contact submission, focus transfer to a successful contact result, keyboard and touch carousel navigation, accessible accordion controls, and error descriptions connected to form fields.

## Build and Style Integration

The declarations in `scripts/next-styles.d.ts` and `scripts/style-sources.d.ts` describe the build-time API.

### Inline and Route Styles

`withInlineStyles` augments a static Next configuration or a configuration function with `experimental.inlineCss: true`. `withRouteStyles` adds that behavior and, when running through the `next-styles build` path, enables per-route stylesheet handling. The route-aware server bundle carries `.next-styles/`; other builds and development use the inline-style behavior alone.

`fullSheetUrl` builds the address of a complete stylesheet from `buildId`, optional `assetPrefix`, `basePath`, and optional deployment ID. `skewDeploymentId` reads deployment-routing environment values and returns the deployment identifier for a skew-protected host when one is available.

### Stylesheet Measurement and Import Resolution

`measureStylesheet` receives a project root, stylesheet input, Tailwind configuration path, and optional environment values. It returns the minified CSS together with raw and Brotli-compressed byte counts. `resolveImports` expands stylesheet imports to absolute paths while respecting package exports.

`appStyleSources` discovers the files imported by served Next routes for Tailwind content scanning. It supports an application directory, exclusions, route-module exports and arguments, aliases, and first-paint behavior. `withRouteStylesTailwind` wraps a Tailwind configuration so the complete application sheet remains available as `APP_TAILWIND_CONFIG`, while route builds avoid generating unused utilities in the root sheet.

## Runtime and Theme Providers

### Authentication Stub

`AuthStubUser` and `AuthContextType` define the small authentication contract consumed by library components. `setRealAuthHook` lets a host register its actual authentication hook. `useAuth` attempts the registered hook and falls back to a stable mock user for isolated UI-kit use. `AuthProvider` supplies the same fallback context.

This design means comment and user-facing surfaces can render in a standalone component environment while still accepting the host's authenticated user when the application registers it.

### Theme Providers

`ThemeProvider` wraps `next-themes` with the ODS defaults:

- Manual light and dark themes only.
- Dark as the default theme.
- Persistence under the `ods-theme` storage key.
- Styling through the configured theme attribute.
- No system theme mode.

`useTheme` exposes the underlying theme hook for advanced cases. `useThemeToggle` adds hydration-safe active-theme state, `isDark`, `isLight`, explicit setters, and a dark/light toggle.

`DynamicThemeProvider` exposes `useDynamicTheming` through `useDynamicTheme`, allowing a host to update a `ThemeConfig` and toggle dark mode through a context contract.

## Page Layout and Navigation

### Page Shells and Page Layouts

`PageShell`, `PageMain`, and `ArticleDetailLayout` establish the main landmark and content width. `PageShell` uses page-shell CSS variables so an embed host can control its grid from an ancestor. `ArticleDetailLayout` retains a fixed article-detail spacing model.

`PageLayout` composes a title block, optional back button, actions, selector, and content stack. Its title block is intentionally frozen for compatibility. Optional additive behavior includes title size, title adornments, loading placeholders, subtitle-row policy, title wrapping, and title skeleton line counts. The default behavior remains the established page chrome.

`TitleBlock` owns the detailed title layout, image placement, subtitle behavior, action placement, loading geometry, truncation tooltips, and optional column-back registration. `BackButton` renders either a real link or a button and can use same-site browser history when requested.

### Headings and Breadcrumbs

`PageHeading`, `SectionHeading`, `SectionEyebrow`, and `HeadingLines` centralize ODS typography and sentence-mark accenting. `PageTitleHeader` adds breadcrumbs, a page title, an introductory line, and loading forms for detail pages.

`ColumnBackSlot` is a registration-based bridge between a work-area page and an enclosing column header. `useHandColumnBack` registers the page's back action and title, while `useColumnParents`, `useColumnCrumbs`, and `useColumnBack` expose hierarchical breadcrumb information. `ColumnBackSlotReset` isolates modal or drawer content from the surrounding column.

`PageDataSyncProvider`, `PageDataSyncRow`, and `usePageDataSync` let a list report its mirror source and synchronization timestamp to the page title area. A list rendered independently can fall back to its own `DataSyncLine`.

```mermaid
flowchart LR
    HostPage["Host Page"] --> PageShellNode["PageShell or ArticleDetailLayout"]
    PageShellNode --> PageLayoutNode["PageLayout"]
    PageLayoutNode --> TitleBlockNode["TitleBlock"]
    TitleBlockNode --> BackNode["BackButton"]
    TitleBlockNode --> ColumnNode["ColumnBackSlot"]
    PageLayoutNode --> ContentStack["Content Stack"]
    ContentStack --> PageSync["PageDataSyncProvider"]
    PageSync --> ListSurface["List or Detail Surface"]
    ListSurface --> PageSyncRow["PageDataSyncRow"]
```

## Loading and Error Behavior

`LoadingRegion` is the announcement boundary for a loading area. It avoids repeated announcements inside a parent loading scope and keeps the content tree mounted when the announcement mode changes.

`UnifiedSkeleton` is the common shape primitive. Its variants cover default, text, circular, and rectangular forms. `TextSkeleton`, `InteractiveSkeleton`, and `MediaSkeleton` provide fixed-height convenience forms for headings, body copy, buttons, inputs, chips, avatars, card images, and icons.

The surfaces use these primitives rather than inventing separate loading colors or animations. `ResultsCount`, `EntityList`, `FaqAccordion`, `ProductReleaseCard`, `RoadmapGrid`, `MediaGalleryStrip`, author bylines, and comment threads all preserve their loaded geometry with their own skeletons.

Error surfaces are delegated to shared error components where possible. List and detail views expose retry callbacks, while form components retain user input after submission failure.

## Identity, Icons, Images, and Media

### Agent and Entity Identity

`AgentMark` and `AgentAvatar` resolve an agent identity into either an uploaded picture or a registered glyph. They preserve the caller's size and show a circular skeleton while the identity is loading. `MingoLink` uses the same identity path to render a quiet, accent-colored link or button for the Mingo assistant.

`EntityIcon` is the unified icon path for uploaded images, agent identities, and library glyphs. Uploaded images take precedence, followed by agent identity pictures or glyphs, followed by ordinary icon resolution. `EmptyVendorIcon` provides a self-contained neutral vendor placeholder.

### Image Handling

`EntityListCover` normalizes cover images into a fixed Open Graph-shaped box and derives an edge color only when the image aspect ratio leaves visible room. `ImageCropper` provides interactive crop, zoom, rotation, rectangular or circular framing, max-size scaling, and PNG data URL plus Blob output. `MSPDisplay` renders an organization avatar and name with a matching skeleton.

`MediaCarousel` is the single-slide viewer for mixed image, video, and YouTube media. It provides stable aspect-ratio frames, loading and broken-image states, optional arrows, keyboard navigation, touch swipes, dots, poster priority, and host image URL transformation.

`MediaGalleryStrip` renders fixed-size horizontal tiles. Still images open in an image-gallery modal, while video and demo entries play inline through the shared `Video` component. Its modal index is calculated from image-only items so video tiles do not shift image positions.

## Forms and Comment Workflows

### Contact Forms

`ContactForm` is the canonical contact and ticket form. It separates data behavior from presentation through `useContactForm`, `ContactFormFields`, `ContactFormActions`, and `ContactFormSuccess`.

The form supports:

- React Hook Form and Zod validation.
- Required hidden fields with caller-provided defaults.
- Contact, ticket, and case-study configurations through field hiding and custom top-field slots.
- Built-in contact submission or a validated `onCustomSubmit` path.
- Optional chat-compatible attachments.
- Honeypot and humanity signals.
- Optional form rescue for half-completed visible fields.
- Reddit attribution IDs and success callbacks.
- Success toasts, redirects, success actions, and configurable copy.
- Explicit `default` and `card` action layouts.

`ContactField` centralizes label, required state, error placement, and ARIA wiring. `ContactSelectField` integrates controlled select values without accidentally clearing a prefilled value. `ContactSubmitButton` restores focus after a failed send. `ShareExperienceSection` composes the form with case-study copy, review-platform benefit cards, and overridable content.

### Comments and Threads

`CommentCardComment` is the shared comment data shape for vendor reviews, design documents, and prompt threads. `CommentCard` supports vendor-led or commenter-led headers, compact or full-body rendering, delete authorization, footer actions, child content, and loading geometry.

`CommentComposer` owns a title and Markdown body draft, enforces body and title limits, provides live counters, and preserves the draft when the submit callback returns `false`. `CommentThread` renders full-body root comments, one-level replies, reply composers, delete controls, badges, and surface-specific actions. `CommentsBlock` adds a collapsible summary header and reopens when new activity changes its default-open signal.

`BodyMarkdown` gives short interface Markdown a controlled body or note typography scale through the shared sanitized Markdown renderer.

## Content Lists and Search

### Entity Lists

`EntityList` groups heterogeneous records by type. `EntityListGroup` owns paging, page-load cancellation, error retry, stable blank rows, and heading variants. `EntityListRow`, `EntityListCover`, and `EntityListTitle` compose a fixed row with cover, linked title, and absolute date. The list can render a full unknown group during loading when no group metadata is available.

`ListPageLayout` is a legacy but still usable list-page wrapper with title, actions, debounced search, mobile filtering and sorting, configurable padding and background, sticky search support, and an integrated error state.

`ListToolbar`, `ListSearchBar`, `RecordSearchBar`, `RecordSearchResultRow`, and `useRecordSearch` cover progressively richer search needs:

- `ListToolbar` positions a summary and search field responsively.
- `ListSearchBar` applies search on submit, synchronizes external search changes, and optionally fetches list-owned suggestions.
- `RecordSearchBar` is a presentation wrapper for externally fetched RAG results.
- `useRecordSearch` fetches and validates a search envelope, debounces input, maps results, resolves navigation actions, supports in-page swaps, modifier clicks, embed navigation, and Ask AI events.
- `RecordSearchResultRow` resolves source icons and relative paths for a consistent dropdown row.

`FilterChip`, `EmptyState`, and `ListEmptyState` standardize filter display and distinguish a filtered miss from a genuinely empty collection. Link CTAs avoid client path sniffing, while smart CTAs provide context-aware filter resets or browse actions when no explicit link is supplied.

### Frequently Asked Questions

`FaqAccordion` renders accessible multi-open accordion rows with hash anchors, animated answer collapse, inert closed content, Markdown answers, and responsive question skeletons. Its loading row count and phone line pattern are configurable so a host can preserve the expected first-fold shape.

## Shared Domain Surfaces

### Authors and Case Studies

`AuthorDetailView` provides a complete author page header with breadcrumbs, avatar proxying, role and bio text, social links, and a child content slot. `ArticleAuthorByline` is a compact article-author card with avatar, name, job title, publication date, link support, fallback bio, and loading form.

`EntityQuotesPanel` renders an optional counted quote panel from a record's quotes. `QuoteCardTile` and `QuoteCardsStrip` render customer quote cards and a natural-width scrolling rail, including decorative loop clones and a stable loading strip. `ShareExperienceSection` provides the case-study submission CTA described in the forms section.

### Releases

`ProductReleaseCard` supports large catalog cards and compact inline cards. The large form includes cover, version, title, summary, changelog counts, type, status, release date, author, and optional view count. The compact form is phrasing-content-safe for chat and uses a real link when `anchorProps` are supplied. `ProductReleaseCardSkeleton` mirrors both densities.

`ProductReleasesView` is a self-fetching release list. It reads search, status, and page parameters, supports SSR initial data, page-size configuration, endpoint overrides, card-prop builders, synchronization reporting, stable card slots, empty states, retryable failures, and pagination.

`ReleaseDetailPage` is a self-fetching release detail surface. It supports injected Markdown, video, roadmap, and delivery renderers; related-content slots; linked-task fetching; media galleries; captions; release metadata; changelog sections; related links; and configurable shell and back navigation.

### Legal Documents

`useLegalDocuments` validates and lists published legal-document summaries. `useLegalDocs` fetches a single document, validates sparse responses into a safe `LegalDocument` shape, supports initial SSR data, handles 404 as unavailable content, prevents stale overlapping responses, and exposes retry.

`LegalDocumentPage` composes the hook with page chrome, synchronization metadata, Markdown rendering, loading skeletons, error contact copy, empty states, injected renderers, and an optional shared FAQ. The legal surface can render as a standalone shell or inside a host-provided shell.

### Roadmap and Delivery

`useRoadmapVoting` provides localStorage-backed optimistic up/down voting, opposite-vote removal, humanity signals, failure rollback, and configurable vote endpoint and storage key.

`RoadmapGrid` renders a flat or quarter-grouped roadmap. It sorts statuses, computes chronological quarter groups, expands current and recent quarters, expands all groups under active filters, owns shared voting state, refreshes a voted item, and supports loading cards and empty states. `RoadmapView` adds endpoint fetching, URL-driven search and status filters, SSR hydration, synchronization reporting, hash scrolling, and item patching after votes.

`DeliveryLists` fetches completed and active task buckets in parallel, reads URL filter parameters, protects against stale responses, reports synchronization status, and provides loading, error, and filtered-empty behavior.

`DevCardRowContent`, `DevSectionView`, and `DevSectionPage` provide shared development-center chrome. They combine hero or page layout, search, status filters, data-sync lines, pre-control slots, list content, FAQ content, and configurable shell and back behavior.

## Specialized Workflow Components

### Onboarding

`OnboardingStepCard` renders a fixed-height step row with action, skip, completed, and skipped states. `OnboardingWalkthrough` persists state, synchronizes external completion checks, prevents duplicate actions, supports dismissal and restart rendering, and keeps completion loading separate from page loading.

### Security Story Remediation

`FixWithMingoDialog` presents a security-story remediation playbook. It shows the agent identity, optional price and trial information, script steps, disruption copy, download and app-launch paths, fallback timing, and email alternatives for desktop and mobile. The dialog uses crossfade panels so changing launch state does not move the surrounding actions.

### Miscellaneous UI Helpers

- `DateTimePicker` wraps date and time selection with ODS-compatible input styles and a dark calendar surface.
- `JoinWaitlistButton` adapts the shared button while preserving waitlist-oriented color props.
- `ProviderButton` supplies consistent sign-in labels for supported identity providers.
- `MadeWithLove` renders a responsive Flamingo attribution link.
- `SelectionSourceBadge` maps AI, manual, and placeholder selection states to the shared vendor tag.
- `ScrollArea` wraps Radix scrolling with hidden scrollbars by default and opt-in custom scrollbars.
- `ResultsCount` renders stable result-range copy and loading placeholders.
- `EmptyVendorIcon` supplies a vendor image placeholder.

## Representative Data and Interaction Flow

```mermaid
sequenceDiagram
    participant Host as "Host Page"
    participant View as "Shared View"
    participant Fetch as "Content Fetch Runtime"
    participant Cards as "Cards and Loading Primitives"
    participant HostNav as "Host Navigation"

    Host->>View: Render with endpoint and optional initial data
    View->>View: Read URL filters and loading scope
    alt Initial data is available
        View->>Cards: Render stable loaded geometry
    else Data is not available
        View->>Cards: Render skeletons and one loading announcement
        View->>Fetch: Request configured endpoint
        Fetch-->>View: Return validated payload or error
        View->>Cards: Replace skeletons with content or retry state
    end
    Host->>View: Change filter, vote, submit, or select media
    View->>Fetch: Perform configured mutation or follow-up read
    Fetch-->>View: Return result
    View->>HostNav: Use callback, link shim, or runtime navigation
    View->>Cards: Patch state without unnecessary remounts
```

## Extension Guidance

When adding to General Components Next Styles D:

1. Prefer an existing shared primitive for buttons, cards, headings, loading, errors, images, links, and Markdown.
2. Keep host-specific endpoints, authentication, navigation, and copy in props or runtime contexts.
3. Provide an explicit loading form when data determines layout, and make its geometry match the loaded form.
4. Use `LoadingRegion` only at the appropriate announcement boundary.
5. Validate external JSON before passing it to renderers.
6. Guard asynchronous writes against stale requests or unmounted consumers.
7. Preserve accessibility semantics for loading, errors, focus, keyboard controls, and interactive states.
8. For page chrome, use the existing `PageLayout`, `TitleBlock`, `PageHeading`, and `BackButton` contracts rather than duplicating markup.
9. Keep optional record-dependent content optional in loading layouts so missing data does not cause layout shifts.
10. Treat the published frontend-core API as cross-repository public API: additive props and host seams are safer than removing or renaming exported types.

## Component Inventory

The provided core component declarations are grouped below by responsibility:

- **Build and styles:** `MeasureStylesheetOptions`, `AppStyleSourcesOptions`.
- **Identity and icons:** `AgentMarkProps`, `EntityIconValue`, `MingoLinkProps`, `EmptyVendorIconProps`, `SelectionSourceBadgeProps`.
- **Authentication and themes:** `AuthContextType`, `AuthStubUser`, `DynamicThemeContextType`, `UseThemeToggleResult`.
- **Page chrome:** `LayoutProps`, `BackButtonProps`, `ColumnBack`, `ColumnCrumbs`, `ColumnParent`, `ColumnSection`, `PageValue`, `ParentsValue`, `SlotValue`, `PageDataSyncContextValue`, `PageDataSyncState`, `HeadingLinesProps`, `PageHeadingProps`, `PageLayoutProps`, `PageTitleHeaderProps`, `TitleBlockProps`.
- **Loading:** `LoadingRegionProps`, `TextLineSkeletonProps`, `TextLinesByBreakpoint`.
- **Comments and Markdown:** `CommentCardComment`, `CommentComposerDraft`, `CommentComposerProps`, `CommentThreadProps`, `ThreadComment`, `BodyMarkdownProps`.
- **Contact forms:** `ContactFieldControl`, `ContactFieldProps`, `ContactFormActionsProps`, `ContactFormFieldsProps`, `ContactFormSuccessProps`, `ContactFormProps`, `ContactSelectFieldProps`, `ContactSubmitButtonProps`, `UseContactFormOptions`, `ShareExperienceSectionProps`.
- **Content lists and search:** `EntityListCoverProps`, `EntityListGroupProps`, `EntityListRowProps`, `EntityListTitleProps`, `EntityListProps`, `FaqItem`, `FilterChipProps`, `EmptyStateProps`, `ListEmptyStateCopy`, `ListEmptyStateProps`, `ListSearchBarProps`, `ListSuggest`, `ListSuggestion`, `ListToolbarProps`, `RecordSearchBarProps`, `RecordSearchResultRowEntry`, `RecordSearchResultRowProps`, `UseRecordSearchConfig`, `ResultsCountProps`.
- **Media:** `ImageCropperProps`, `ImageCropperResult`, `MediaCarouselProps`, `MediaGalleryStripItem`, `MediaGalleryStripProps`, `DateTimePickerProps`.
- **Authors and case studies:** `AuthorDetailViewProps`, `ArticleAuthorBylineProps`, `EntityQuotesPanelProps`, `QuoteCard`, `QuoteCardTileOptions`, `QuoteCardsStripProps`.
- **Legal, releases, roadmap, and delivery:** `LegalDocument`, `LegalDocumentSummary`, `LegalDocumentMarkdownRendererProps`, `LegalDocumentPageProps`, `UseLegalDocsOptions`, `UseLegalDocsReturn`, `UseLegalDocumentsOptions`, `UseLegalDocumentsReturn`, `LoadedProductReleaseCardProps`, `ProductReleaseCardAnchorProps`, `ProductReleaseCardSkeletonProps`, `ProductReleasesViewProps`, `ReleaseDetailPageProps`, `MarkdownRendererProps`, `RoadmapGridProps`, `RoadmapViewProps`, `UseRoadmapVotingOptions`, `VoteState`, `DeliveryListsProps`, `DevCardRowContentProps`, `DevSectionPageProps`, `DevSectionViewProps`.
- **Workflow and miscellaneous UI:** `FixWithMingoDialogProps`, `OnboardingStepCardProps`, `OnboardingWalkthroughProps`, `JoinWaitlistButtonProps`, `MadeWithLoveProps`, `MSPDisplayProps`, `ProviderButtonProps`, `ScrollAreaProps`.

## Related Modules in the Provided Tree

This module is nested under Frontend Core and General Components. The supplied tree identifies the parent modules, but no sibling documentation files were verified or generated in this run. Concepts shared with other frontend-core areas should therefore be treated as package-level contracts rather than linked to assumed documentation paths.
