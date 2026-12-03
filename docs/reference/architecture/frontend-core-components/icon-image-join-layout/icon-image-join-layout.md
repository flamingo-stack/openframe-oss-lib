# Icon Image Join Layout

## Overview

The Icon Image Join Layout module is a focused part of the OpenFrame frontend component library. It brings together three concerns that appear throughout product and marketing surfaces:

- Consistent icon resolution and rendering for uploaded images, agent identities, and library glyphs.
- Interactive image cropping for avatars and other user-provided imagery.
- Reusable page chrome for list pages, detail pages, headings, navigation, loading states, data-sync attribution, and waitlist actions.

The module is implemented in TypeScript and React. Its components are presentation primitives: they accept data and callbacks from host applications, apply OpenFrame design tokens, and avoid owning backend persistence or routing policy.

## Module Scope

The module contains the following component groups:

| Group | Components | Responsibility |
|---|---|---|
| Icon display | `EntityIconValue`, `EntityIcon` | Resolve and render an uploaded image, an agent identity, or a library glyph. |
| Image editing | `ImageCropperProps`, `ImageCropperResult`, `ImageCropper` | Crop, zoom, rotate, mask, and export a source image as PNG data. |
| Waitlist action | `JoinWaitlistButtonProps`, `JoinWaitlistButton` | Render a themed button with waitlist-oriented defaults and color overrides. |
| Page shells | `LayoutProps`, `PageShell`, `PageMain`, `ArticleDetailLayout` | Provide semantic main landmarks and responsive content constraints. |
| Navigation | `BackButtonProps`, `BackButton`, `ColumnBack`, `SlotValue`, `ColumnBackSlot`, `useColumnBack`, `ColumnBackSlotReset`, `useHandColumnBack` | Provide consistent back navigation, including column-header handoff. |
| List pages | `ListPageLayoutProps`, `ListPageLayout` | Compose title actions, debounced search, mobile filters, errors, and list content. |
| Page data state | `PageDataSyncContextValue`, `PageDataSyncState`, `PageDataSyncProvider`, `PageDataSyncRow`, `usePageDataSync` | Coordinate data-origin attribution and loading behavior between a page and its list. |
| Headings | `HeadingLinesProps`, `PageHeadingProps`, `PageHeading`, `HeadingLines`, `SectionHeadingProps`, `SectionHeading`, `SectionEyebrow` | Standardize title typography, responsive heading content, accent punctuation, intros, actions, and skeletons. |
| Frozen page chrome | `PageLayoutProps`, `PageLayout`, `TitleBlockProps`, `TitleBlock` | Provide the canonical OpenFrame title, subtitle, image, back button, actions, selector, and loading layout. |

## Architecture Overview

The module is layered from low-level visual resolution to page-level composition. Icon and image primitives are independently usable. Layout primitives compose them with buttons, actions, loading skeletons, data attribution, and host-provided children.

```mermaid
flowchart TD
    Inputs["Host data and callbacks"] --> IconLayer["Icon and image layer"]
    Inputs --> NavigationLayer["Navigation layer"]
    Inputs --> PageState["Page state layer"]
    Inputs --> LayoutLayer["Layout composition layer"]
    IconLayer --> EntityIcon["EntityIcon"]
    IconLayer --> ImageCropper["ImageCropper"]
    NavigationLayer --> BackButton["BackButton"]
    NavigationLayer --> ColumnBack["Column back slot"]
    PageState --> DataSync["Page data sync"]
    LayoutLayer --> PageLayout["PageLayout and TitleBlock"]
    LayoutLayer --> ListLayout["ListPageLayout"]
    LayoutLayer --> HeadingLayer["Page and section headings"]
    LayoutLayer --> Shells["Page shells"]
    EntityIcon --> Surfaces["Product surfaces"]
    ImageCropper --> Surfaces
    PageLayout --> Surfaces
    ListLayout --> Surfaces
```

## Icon Resolution

### `EntityIconValue`

`EntityIconValue` is the normalized input shape for icons used by announcements, chat quick actions, and AI-agent identity surfaces:

- `url` is an uploaded image URL and takes precedence over every glyph name.
- `name` is either an agent slug or a library glyph name.
- `props` carries additional glyph properties such as a color.

Exactly one of `url` or `name` is normally populated, although the renderer tolerates missing or null values.

### `EntityIcon`

`EntityIcon` has a deterministic resolution order:

1. While a loading scope is active, render a size-preserving `UnifiedSkeleton`.
2. If an uploaded `url` exists, render it as an unoptimized image with `object-fit: contain`.
3. If the name identifies an agent and the agent has a picture, render the identity picture using the shared agent-picture class.
4. Otherwise resolve the identity glyph or named library glyph through `resolveIcon`.
5. Apply the agent color and identity properties, then allow explicit icon properties to take precedence.

This ordering makes uploaded imagery authoritative while keeping agent-specific fallback behavior consistent across surfaces.

```mermaid
flowchart LR
    Start["Entity icon input"] --> Loading{{"Loading scope?"}}
    Loading -->|"yes"| Skeleton["Sized skeleton"]
    Loading -->|"no"| Uploaded{{"Uploaded URL?"}}
    Uploaded -->|"yes"| UploadedImage["Contain-fit image"]
    Uploaded -->|"no"| Identity["Resolve agent identity"]
    Identity --> IdentityImage{{"Identity picture?"}}
    IdentityImage -->|"yes"| AgentImage["Cropped agent picture"]
    IdentityImage -->|"no"| Glyph["Resolve library glyph"]
    UploadedImage --> Done["Rendered icon"]
    Skeleton --> Done
    AgentImage --> Done
    Glyph --> Done
```

The implementation source is [icon-display.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/icon-display.tsx).

## Image Cropping

`ImageCropper` provides a reusable client-side editing workflow around `react-easy-crop`:

- Dragging changes the crop position.
- The zoom slider ranges from 1 to 3.
- The rotation slider ranges from 0 to 360 degrees, with a reset action.
- `aspectRatio` constrains the crop when supplied; otherwise the crop is free-form.
- `circular` changes the interactive overlay and applies a circular canvas mask during export.
- `maxSizePx` scales the exported image so neither output dimension exceeds the configured maximum, defaulting to 512 pixels.
- Confirmation returns both a PNG data URL and a PNG `Blob` through `ImageCropperResult`.
- Enter confirms the crop and Escape invokes cancellation, supporting keyboard use.

The source image is loaded with anonymous cross-origin handling so the canvas can be exported without being tainted when the remote image permits it. Export failures are surfaced when the image cannot load, a 2D canvas context cannot be acquired, or the canvas cannot produce a blob.

```mermaid
sequenceDiagram
    participant User
    participant Cropper as "ImageCropper"
    participant Canvas
    User->>Cropper: Select source and adjust crop
    Cropper->>Cropper: Track position, zoom, rotation, and crop area
    User->>Cropper: Apply or press Enter
    Cropper->>Canvas: Load image and draw selected area
    Canvas->>Canvas: Scale to maxSizePx and optionally clip circle
    Canvas-->>Cropper: PNG blob
    Cropper-->>User: ImageCropperResult with data URL and blob
```

The implementation source is [image-cropper.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/image-cropper.tsx).

## Page Shells and Canonical Page Chrome

### `PageShell`, `PageMain`, and `ArticleDetailLayout`

The shell components establish semantic `main` landmarks and content constraints without owning the content inside them:

- `PageShell` is a full-width shell capped at 1920 pixels. Its spacing is controlled by page-shell CSS variables, allowing an embedding application to align the library with its own grid.
- `PageMain` is the unopinionated full-width landmark for pages whose sections provide their own spacing.
- `ArticleDetailLayout` is capped at 1280 pixels with fixed readable-content padding for articles, release notes, case studies, and similar detail pages.
- Optional `schemas` are rendered inside the main landmark for structured data.

Neither shell adds a second viewport-height contract. This prevents nested full-height containers from creating dead space when a page is composed of multiple sections.

### `PageLayout` and `TitleBlock`

`PageLayout` delegates its header to `TitleBlock` and places children in a flex column with a standard section gap. The header can include:

- A title and optional subtitle.
- An image and title adornment.
- A back button.
- Icon buttons, primary buttons, or menu actions.
- A desktop-only selector.
- Plain or mobile-card presentation.
- Loading skeletons for title, subtitle, and actions.

These components are explicitly frozen canonical page chrome. Existing callers depend on their exact structure and visual behavior. The optional props are additive and default-preserving:

- `titleSize` can opt into the larger page-title scale.
- `titleWrap` permits long CMS titles to wrap instead of truncating.
- `subtitleRow` controls whether an optional subtitle reserves space while loading.
- `titleAdornment`, `loading`, `loadingActions`, and `titleSkeletonLines` support stable loading layouts.

When a `ColumnBackSlot` is active, `TitleBlock` hands the back control to the column header rather than rendering a duplicate above the title.

The sources are [page-layout.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/page-layout.tsx) and [title-block.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/title-block.tsx).

## Navigation Behavior

### `BackButton`

`BackButton` renders as either a semantic link or a button:

- With `href`, it preserves anchor behaviors such as opening a new tab and prefetching.
- Without `href`, it invokes the supplied button handler.
- With `historyBack`, a primary same-site click uses browser history when available and falls back to the supplied `href` for external-entry cases.
- Modified clicks and non-primary mouse buttons retain normal link behavior.

The component exposes `BACK_BUTTON_SKELETON_CLASS` so loading states can reserve a stable footprint.

### `ColumnBackSlot`

A work-area column can render one back control in its own header. `useHandColumnBack` registers the current page's back handler and returns whether the title block should draw its own control. Registration uses stable entries per label while a ref keeps the latest callback, preventing unnecessary re-registration. `ColumnBackSlotReset` isolates modal or drawer chrome so portal content retains its own back control.

```mermaid
flowchart TD
    Page["Detail page"] --> Title["TitleBlock"]
    Title --> SlotCheck{{"Enabled column slot?"}}
    SlotCheck -->|"no"| LocalBack["Render BackButton above title"]
    SlotCheck -->|"yes"| Register["Register page back handler"]
    Register --> Header["Column header reads useColumnBack"]
    Header --> OneBack["Render one back control in column header"]
```

The navigation sources are [back-button.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/back-button.tsx) and [column-back-slot.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/column-back-slot.tsx).

## List Page Composition

`ListPageLayout` is a compatibility layout for list-oriented screens. It combines a title region, actions, search, optional mobile filters, and list content:

1. Local search input state updates immediately for responsive typing.
2. The search term is debounced for 500 milliseconds before `onSearch` is called.
3. Controlled external changes are synchronized into the local input during render, avoiding a one-frame stale value.
4. Mobile filter controls appear only when filter groups or sort columns are provided.
5. A filter modal receives the current filters and sorting callbacks.
6. An error short-circuits the layout and renders `PageError`.
7. `stickyHeader` can pin the search row while the list scrolls.

The component is marked deprecated in favor of `PageLayout`, but remains useful for established list surfaces and preserves a standardized search-and-filter contract.

The source is [list-page-layout.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/list-page-layout.tsx).

## Headings and Loading States

### `PageHeading` and `HeadingLines`

`PageHeading` owns the canonical page title class and optional supporting paragraph. It supports `h1` and `h2` levels while leaving surrounding layout to the caller. `HeadingLines` renders each supplied line separately and inserts a textual space before each break, preserving readable accessible text and search-engine text extraction.

### `SectionHeading` and `SectionEyebrow`

`SectionHeading` composes:

- An optional eyebrow.
- A page-level `h1` or section-level `h2`.
- Accent-colored sentence punctuation.
- Optional intro content.
- An optional action aligned at the opposite edge.
- Loading skeletons whose line counts can vary by breakpoint.

`accentSentenceMarks` walks strings, arrays, and nested React elements so sentence punctuation receives the selected platform accent without replacing the caller's highlighted content. Version-like punctuation inside numbers is intentionally excluded by the sentence-mark rules.

The heading source is [page-heading.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/page-heading.tsx).

## Page Data Synchronization

`PageDataSyncProvider` and its hooks coordinate a page-level data-attribution row with a child list:

- A mirrored-data page starts in a loading state so the row's skeleton is present on the first paint.
- A list calls `usePageDataSync` with its `DataSync` value and loading state.
- The provider reports the source and timestamp to `PageDataSyncRow`.
- If no list reports after the initial commit, the provider clears the temporary loading state so a page without synchronization metadata does not hold a skeleton forever.
- When used outside a provider, `usePageDataSync` returns `false`, allowing an embedded list to render its own attribution line.
- A host-authored page can set `stated={false}` so the loading row is optional.

```mermaid
sequenceDiagram
    participant Page
    participant Provider as "PageDataSyncProvider"
    participant List
    participant Row as "PageDataSyncRow"
    Page->>Provider: Render provider and sync row
    Provider->>Row: Expose loading placeholder
    List->>Provider: Report sync source and loading state
    Provider->>Row: Update attribution line
    List-->>Provider: Clear report on unmount
```

The source is [page-data-sync.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/layout/page-data-sync.tsx).

## Waitlist Action

`JoinWaitlistButton` is a forward-ref wrapper around the shared `Button` component. It:

- Preserves normal button attributes and refs.
- Supports custom background and text colors through inline styles.
- Allows callers to replace the default `Join Waitlist` label with children.
- Carries compatibility color props for callers that supply visual configuration.

The component does not implement enrollment or network behavior; the host owns the click handler and loading semantics.

The source is [join-waitlist-button-stub.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/join-waitlist-button-stub.tsx).

## Integration Guidance

### Rendering an Entity Icon

Provide an uploaded URL when an image should win over all glyph resolution. Otherwise provide a library name or agent slug. Keep `size` explicit when the icon participates in a fixed row or button footprint.

### Handling User Images

Use `ImageCropper` after file selection when the application needs a normalized avatar or logo. Persist the returned `blob` through the host's upload flow and use the returned data URL only for immediate preview when appropriate.

### Building a Detail Page

Use `PageLayout` for the canonical title/actions structure. Pass `titleWrap` for arbitrary CMS titles and select `subtitleRow` based on whether the record guarantees a subtitle. Do not modify the frozen page chrome to solve a new visual requirement; create a separate composition when a different contract is needed.

### Building a List Page

Use `ListPageLayout` only where the existing list-page contract is required. For new pages, prefer the current page-layout primitives and compose search, filters, and data tables directly when the deprecated wrapper does not match the page's needs.

### Preserving Loading Geometry

Use the loading props and skeleton line counts supplied by the heading and title components instead of conditionally removing title rows. Stable line boxes reduce layout shift and keep server-rendered and hydrated markup aligned.

## Dependency Relationships

The module relies on shared library primitives rather than implementing parallel versions of them:

- `EntityIcon` uses agent identity, icon-library resolution, image sizing, loading scopes, and unified skeletons.
- `ImageCropper` uses `react-easy-crop`, shared buttons, sliders, and class merging.
- Page chrome uses shared actions, entity images, loading skeletons, tooltips, data attribution, and design-token utilities.
- `ListPageLayout` uses shared filter modal, input, error, page-container, search icon, and sorting types.
- `PageDataSyncProvider` uses the shared `DataSync` type and `DataSyncLine` renderer.

These dependencies keep behavior consistent with the broader `frontend-core-components` package and make this module a composition boundary rather than an independent application layer.

## Public API Summary

| API | Kind | Primary use |
|---|---|---|
| `EntityIconValue` | Interface | Normalized icon input. |
| `EntityIcon` | Component | Unified icon rendering. |
| `ImageCropperProps` | Interface | Cropper configuration. |
| `ImageCropperResult` | Interface | PNG export result. |
| `ImageCropper` | Component | Interactive image editing. |
| `JoinWaitlistButtonProps` | Interface | Waitlist button configuration. |
| `JoinWaitlistButton` | Component | Themed waitlist action. |
| `PageShell`, `PageMain`, `ArticleDetailLayout` | Components | Semantic page shells. |
| `BackButton`, `ColumnBackSlot`, `useColumnBack`, `useHandColumnBack` | Components/hooks | Back navigation and column handoff. |
| `ListPageLayout` | Component | Searchable, filterable list composition. |
| `PageDataSyncProvider`, `PageDataSyncRow`, `usePageDataSync` | Components/hook | Data-origin state coordination. |
| `PageHeading`, `HeadingLines`, `SectionHeading`, `SectionEyebrow` | Components | Heading and skeleton composition. |
| `PageLayout`, `TitleBlock` | Components | Canonical page header and content layout. |

## Operational Boundaries

This module does not provide persistence, image upload transport, authentication, routing configuration, list data fetching, or waitlist enrollment. Those concerns remain with the embedding application. The module supplies stable UI contracts, callback boundaries, accessibility behavior, responsive layout, and loading geometry for those host-owned workflows.
