# Filter Chip Unified Pagination Vendor

## Overview

The Filter Chip Unified Pagination Vendor module is a shared TypeScript and TSX component set in the OpenFrame frontend core library. It provides consistent primitives for:

- Rendering removable and selectable filter chips.
- Reading, writing, and presenting URL-backed filter state with AND semantics.
- Paginating filtered results without losing query state or scroll position.
- Displaying vendor logos with consistent sizing, loading behavior, and fallbacks.
- Showing vendor classifications, capabilities, pricing, and lifecycle metadata.
- Presenting boolean or normalized feature values with accessible success and failure states.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It is primarily a presentation and interaction layer: filtering and pagination are coordinated through URL parameters, while vendor identity and classification data are supplied by callers.

## Module Boundaries

The module contains five component files and one shared filtering-logic file:

| Area | Source | Responsibility |
| --- | --- | --- |
| Filter chip | [`filter-chip.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/filter-chip.tsx) | Interactive, removable filter-pill rendering |
| Unified filtering | [`unified-filter-logic.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/unified-filter-logic.tsx) | URL parsing, AND-based filter updates, chip derivation, and vendor/blog configurations |
| Pagination | [`unified-pagination.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/unified-pagination.tsx) | Query-preserving page navigation, loading state, and layout reservation |
| Vendor identity | [`vendor-icon.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/vendor-icon.tsx) | Logo, avatar, proxy URL, and fallback rendering |
| Vendor metadata | [`vendor-tag.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/vendor-tag.tsx) | Classification, capability, pricing, and selection tags |
| Feature status | [`yes-no-display.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/yes-no-display.tsx) | Boolean display and value normalization |

The module relies on shared primitives such as `Pagination`, `Button`, `SquareAvatar`, loading scopes, icon resolution, formatting helpers, URL helpers, and vendor-media utilities. Those dependencies remain outside this module so that visual behavior and URL conventions stay consistent across the wider frontend library.

## Architecture Overview

```mermaid
flowchart LR
    Page["Vendor or Content Page"] --> FilterHook["useUnifiedFiltering"]
    FilterHook --> URL["URL Query State"]
    URL --> Results["Filtered Results"]
    FilterHook --> ChipData["Derived Chip Data"]
    ChipData --> FilterChip["FilterChip"]
    FilterChip --> FilterHook
    Results --> Pager["UnifiedPagination"]
    Pager --> URL
    Results --> VendorIcon["VendorIcon"]
    Results --> VendorTag["VendorTag"]
    Results --> YesNo["YesNoDisplay"]
    VendorIcon --> Avatar["SquareAvatar"]
    VendorTag --> Classification["Vendor Classification Config"]
```

The page owns the result query and data-fetching lifecycle. The filtering hook owns the canonical filter representation and URL serialization. Visual components consume the resulting state and do not fetch data themselves.

## Core Data Flow

### Filter State to URL

`useUnifiedFiltering` parses the current URL into a `FilterState` and serializes changes back to the configured base path. The supported state fields are:

- `search`: a single free-text query.
- `categories`: comma-separated category slugs in the `category` parameter.
- `subcategories`: comma-separated subcategory slugs in the `subcategory` parameter.
- `tags`: comma-separated tag slugs in the `tags` parameter.
- `filters`: repeated `filter` parameters.
- `pricing`: a single pricing-model value.
- `page`: a positive page number, omitted from the URL for page one.

Facet changes reset pagination to page one. Explicitly passing `page` to `updateFilters` preserves or changes the page intentionally. This prevents a stale page number from producing an empty result after a filter changes.

```mermaid
sequenceDiagram
    participant User
    participant Hook as "useUnifiedFiltering"
    participant Router
    participant Page
    User->>Hook: Toggle category or pricing
    Hook->>Hook: Read current URL state
    Hook->>Hook: Apply AND-based update
    Hook->>Hook: Reset page unless explicitly supplied
    Hook->>Router: Push serialized query
    Router->>Page: Render URL-backed result state
    Page-->>User: Show filtered results and chips
```

### Filter Chip Lifecycle

`getFilterChips` converts selected URL values into renderable chip records. Categories and tags are resolved against caller-provided rows so that slugs become human-readable labels. Subcategories are searched across all supplied categories. Generic filters and pricing values are formatted through shared helpers.

Each generated chip has an identifier with a stable prefix:

| Chip type | Identifier format | Removal facet |
| --- | --- | --- |
| Category | `category-{slug}` | `categories` |
| Subcategory | `subcategory-{slug}` | `subcategories` |
| Tag | `tag-{slug}` | `tags` |
| Generic filter | `filter-{key}` | `filters` |
| Pricing | `pricing-{key}` | `pricing` |

`handleFilterChipRemove` splits the identifier at the first hyphen and delegates removal to the hook. Slugs containing additional hyphens remain intact because the remaining segments are joined back together.

### Pagination Lifecycle

`UnifiedPagination` preserves all existing query parameters while changing only `page`. Page one uses the base pathname without a `page` parameter. By default, the component updates the address bar with `history.replaceState`; callers can set `syncUrl={false}` when another state owner writes the URL.

```mermaid
flowchart TD
    Start["User selects a page"] --> Read["Read current pathname and query"]
    Read --> Build["Set or remove page parameter"]
    Build --> Callback["Notify caller"]
    Callback --> Sync{"Sync URL?"}
    Sync -->|"Yes"| Replace["Replace address bar"]
    Sync -->|"No"| Caller["Caller owns URL"]
    Replace --> Restore["Restore scroll position"]
    Caller --> Restore
    Restore --> Render["Render page results"]
```

## FilterChip

### Purpose

`FilterChip` is the visual control for a selected, unselected, categorized, or informational filter. It uses a pill-shaped layout with responsive sizing, truncation, focus styling, and an optional inline remove button.

### Props

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `id` | `string` | required | Identifies the chip for callers; the component does not render it directly. |
| `label` | `string` | required | Visible and tooltip text. |
| `variant` | `selected \| unselected \| category \| subcategory \| tag \| info` | `unselected` | Selects the visual treatment and focus ring. |
| `size` | `sm \| md` | `md` | Controls vertical padding and label width. |
| `removable` | `boolean` | `false` | Adds spacing for a remove button when a removal callback exists. |
| `onRemove` | `() => void` | absent | Called by the inline remove button. |
| `onClick` | `() => void` | absent | Makes the chip button-like and invokes the callback after preventing propagation. |
| `disabled` | `boolean` | `false` | Removes interaction and applies disabled styling. |
| `className` | `string` | absent | Adds caller styling. |

The chip exposes `role="button"` and a keyboard tab stop when `onClick` is supplied. A selected chip also exposes `aria-pressed`. Removal stops event propagation so removing a chip does not trigger its parent chip action.

## Unified Filtering

### `useUnifiedFiltering`

The hook accepts a `FilterConfig`:

```typescript
interface FilterConfig {
  basePath: string;
  supportedFilters: {
    categories?: boolean;
    subcategories?: boolean;
    tags?: boolean;
    filters?: boolean;
    pricing?: boolean;
    search?: boolean;
  };
}
```

It returns:

- `getCurrentFilterState`, which parses the current search parameters.
- `updateFilters`, which serializes a partial state update.
- `addFilter`, `removeFilter`, and `toggleFilter`, which apply facet changes.
- `clearAllFilters`, which navigates to the configured base path.
- `getFilterChips`, which maps selected values to chip records.
- `handleFilterChipRemove`, which removes a chip by its generated identifier.
- `isPending`, which reflects the React transition used for router updates.

Facet helpers intentionally exclude `page` from their accepted facet type. Pagination is derived state rather than a filter facet, so callers change it through `updateFilters` or `UnifiedPagination` instead of accidentally resetting the result list through a facet helper.

### AND Semantics

Multiple values in the same facet and across supported facets are represented as conjunctive selections. For example, a vendor page with two categories and one pricing model should query for results matching all selected constraints. The hook does not perform the server-side filtering; it provides the canonical state needed by the page or data layer to do so.

### Configurations

The shared file exports two ready-to-use configurations:

| Configuration | Base path | Enabled facets |
| --- | --- | --- |
| `vendorFilterConfig` | `/vendors` | Categories, subcategories, generic filters, pricing, and search |
| `blogFilterConfig` | `/blog` | Categories, tags, and search |

Unsupported facets are omitted during URL serialization even if a partial state contains values for them.

## UnifiedPagination

### Props

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `currentPage` | `number` | required | Current result page. |
| `totalPages` | `number` | required | Total available pages. |
| `onPageChange` | `(page: number) => void` | absent | Updates caller-owned local or remote state. |
| `className` | `string` | centered top margin | Controls the pager wrapper. |
| `syncUrl` | `boolean` | `true` | Writes `page` into the current URL when true. |
| `reserveSpace` | `boolean` | `false` | Keeps the pager row height when only one page exists. |
| `loading` | `boolean` | `false` | Displays the pagination skeleton while results are loading. |

When loading, the pager remains in the layout and delegates to the shared `Pagination` loading state. When there is one page or fewer, it renders nothing unless `reserveSpace` is enabled. In reserved mode, it renders the real control invisibly rather than using a hardcoded height, keeping layout dimensions aligned with future pagination changes.

## VendorIcon

`VendorIcon` renders a vendor logo through the shared `SquareAvatar` primitive. It obtains media using `getVendorLogo`, optionally proxies the image URL through `useProxiedImageUrl`, and falls back to vendor-title initials when no image is available.

Important behavior includes:

- `fit="contain"` keeps logos within their tile without cropping.
- `showBackground` controls whether the logo is padded on a tile or fills a transparent surface.
- `backgroundStyle` supports dark, light, and white tile treatments.
- `size` follows the shared avatar scale.
- `loading` and loading-scope context render the avatar skeleton consistently.
- The image alternative text is generated as `"{vendor title} logo"`.

The vendor input must provide a title and satisfy the shared `VendorWithMedia` shape. Optional numeric ID, slug, and logo fields are supported for callers with richer vendor records.

## VendorTag

`VendorTag` gives vendor metadata a consistent frame, icon, label, and loading state. Its `type` covers several semantic groups:

| Group | Types |
| --- | --- |
| Selection | `ai`, `manual`, `placeholder` |
| Licensing and pricing | `open-source`, `commercial`, `free`, `freemium`, `paid`, `enterprise` |
| Recommendation | `recommended` |
| Platform capability | `api`, `data`, `k8s`, `secured` |
| OpenFrame lifecycle | `openframe_selected`, `openframe_connect`, `openframe_shipped` |
| Extensible classification | `classification` |

Classification-backed values use the shared vendor classification configuration for labels, icon names, icon groups, and tones. Unknown classification values still receive a formatted title-cased label. Lifecycle classifications use warning-colored text, while license and capability values use distinct accent or neutral icon treatments.

A loading scope causes the component to render `VendorTagSkeleton`, preserving the tag frame, icon slot, and label height. The `hidden` prop uses invisibility rather than removing the element, which allows callers to preserve layout alignment.

## YesNoDisplay and Feature Evaluation

`YesNoDisplay` renders a check-circle with affirmative text or an X-circle with negative text. Callers can override `yesText` and `noText`, provide `customText`, and append a custom class name.

`evaluateFeatureValue` converts heterogeneous source values into a boolean according to a declared data type:

| Data type | Affirmative examples | Negative examples |
| --- | --- | --- |
| `boolean` | `true`, `1`, `yes`, `✓`, `✅` | Other values, including empty values |
| `text` | Any non-empty text except explicit negative markers | `no`, `false`, `0`, `❌`, `✗`, `null`, `n/a`, `none`, `-` |
| `number` | Numeric values greater than zero | Zero, negative numbers, invalid numbers |

Null, undefined, empty, and common unavailable markers are rejected before type-specific evaluation. This keeps vendor comparison tables consistent when upstream data uses mixed representations.

## Accessibility And Interaction Notes

- Filter chips use focus rings and expose button semantics only when clickable.
- Disabled chips remove click handlers, suppress scaling effects, and disable removal controls.
- Remove buttons include an accessible label containing the filter label.
- Vendor logos include descriptive alternative text, while initials remain a fallback rather than the primary accessible name.
- Reserved pagination is hidden from the accessibility tree with `aria-hidden` and cannot receive pointer events.
- Loading placeholders are marked or scoped so they do not expose misleading content while data is unavailable.

## Integration Guidance

1. Select the appropriate filter configuration, usually `vendorFilterConfig` for vendor listings or `blogFilterConfig` for blog content.
2. Use `getCurrentFilterState` when a page needs to derive query variables.
3. Render `getFilterChips` results with `FilterChip`, mapping chip types to the corresponding visual variant.
4. Call `handleFilterChipRemove` from each chip's remove action.
5. Place `UnifiedPagination` below the result list and pass the server-derived `currentPage` and `totalPages`.
6. Set `syncUrl={false}` if a parent query-state abstraction is the sole URL writer.
7. Use `VendorIcon` and `VendorTag` for vendor identity and metadata rather than duplicating logo, classification, or loading behavior.
8. Normalize feature values with `evaluateFeatureValue` before rendering `YesNoDisplay`.

## Operational Considerations

- Filter updates use React transitions, allowing the interface to expose `isPending` while the route changes.
- Filter updates use `router.push` with scrolling disabled, and optional scroll restoration is performed when a caller requests preservation.
- Pagination uses `history.replaceState`, so page navigation updates shareable URLs without forcing a full route transition.
- Query serialization is intentionally centralized to avoid competing URL writers and inconsistent parameter names.
- The module is client-side code and must be used in a client-capable rendering boundary.

## Source and Ownership

The module is published as part of the OpenFrame frontend core artifact, version `0.0.108` in the repository ecosystem snapshot. Its source is maintained in the `openframe-frontend-core` package of the OpenFrame OSS Library repository. Changes to public props, URL parameter names, chip identifiers, or exported filter configurations can affect downstream frontend consumers and should be treated as compatibility-sensitive changes.
