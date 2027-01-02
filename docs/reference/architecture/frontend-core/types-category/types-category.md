# Types Category

The Types Category module defines the TypeScript contracts used to render category cards and to transport category data through the frontend. It separates the compact category-card shape from the richer category model and describes the vendor information that can accompany a category card.

The module contains three exported interfaces and one supporting type alias:

- `CategoryCardProps` describes a general-purpose category card.
- `RealCategoryCardProps` describes a category card backed by real category and vendor data, including loading states.
- `CategoryData` describes the result state consumed by category data-fetching or orchestration code.
- `CategoryCartVendor` narrows a vendor to card-facing identity fields and media fields. The name is preserved as implemented in the source.

## Module Role

Types Category is a boundary between category data and presentation components. Its contracts cover three concerns:

1. **Category identity and content** — identifiers, names, slugs, descriptions, and optional icons.
2. **Card metrics and vendor presentation** — counts, vendor strips, and styling hooks.
3. **Asynchronous state** — category loading, vendor loading, count loading, and untyped fetch errors.

The module does not fetch data, calculate counts, or render UI. It gives those layers a shared vocabulary for passing category information into cards and handling incomplete or pending results.

## Architecture Overview

```mermaid
flowchart LR
    CategorySource["Category Data Source"] --> CategoryState["CategoryData"]
    CategoryState --> RealCard["RealCategoryCardProps"]
    CategoryState --> CategoryCard["CategoryCardProps"]
    VendorModel["Vendor Model"] --> VendorProjection["CategoryCartVendor"]
    VendorProjection --> RealCard
    RealCategoryModel["RealCategory Model"] --> CategoryState
    RealCategoryModel --> RealCard
```

`CategoryData` is the broad orchestration shape. A presentation layer can use it to produce either a general card or a real-data card, while `CategoryCartVendor` keeps vendor data passed to a card strip intentionally small.

## Core Contracts

### Category Card Props

`CategoryCardProps` describes a category card that can be rendered from a lightweight category object:

| Field | Type | Purpose |
| --- | --- | --- |
| `category.id` | `string` | Category identifier used by the card. |
| `category.name` | `string` | Display name. |
| `category.slug` | `string` | URL or lookup-friendly category key. |
| `category.description` | `string \| undefined` | Optional descriptive text. |
| `category.icon_url` | `string \| undefined` | Optional category icon URL. |
| `category.iconUrls` | `string[]` | Collection of icon URLs available to the card. |
| `category.subcategory_count` | `number \| undefined` | Optional number of subcategories. |
| `category.categoryCount` | `number \| undefined` | Optional category aggregate count. |
| `category.productCount` | `number \| undefined` | Optional product aggregate count. |
| `vendorCount` | `number \| undefined` | Optional number of vendors associated with the category. |
| `subcategoryCount` | `number \| undefined` | Optional card-level subcategory count. |
| `index` | `number \| undefined` | Optional position in a rendered collection. |
| `className` | `string \| undefined` | Optional styling class name. |

The nested category object intentionally permits several optional aggregate fields. This allows the same card contract to support category lists with partial metrics as well as richer responses.

### Real Category Card Props

`RealCategoryCardProps` is the data-backed card contract. Its category object is deliberately smaller than the one in `CategoryCardProps`:

| Field | Type | Purpose |
| --- | --- | --- |
| `category.id` | `string` | Category identifier supplied to the card. |
| `category.name` | `string` | Display name. |
| `category.slug` | `string` | Stable category key. |
| `category.description` | `string \| undefined` | Optional description. |
| `category.icon_url` | `string \| undefined` | Optional category icon URL. |
| `vendorCount` | `number \| undefined` | Vendor count displayed by the card. |
| `subcategoryCount` | `number \| undefined` | Subcategory count displayed by the card. |
| `vendors` | `CategoryCartVendor[] \| undefined` | Vendor strip data available to the card. |
| `isLoading` | `boolean \| undefined` | Overall card loading state. |
| `vendorLimit` | `number \| undefined` | Maximum vendor count to read for the strip. The implementation documents `CATEGORIES_CART_SKELETON_VENDORS` as the default used by the host. |
| `isLoadingVendorCount` | `boolean \| undefined` | Indicates that the vendor count is still being resolved. |
| `isLoadingSubcategoryCount` | `boolean \| undefined` | Indicates that the subcategory count is still being resolved. |
| `className` | `string \| undefined` | Optional styling class name. |

This contract supports progressive rendering. A card can display the category immediately, show a skeleton while counts are loading, and populate a vendor strip once the limited vendor projection is available.

### Category Data

`CategoryData` models the state exposed by a category data layer:

| Field | Type | Purpose |
| --- | --- | --- |
| `data` | `RealCategory[]` | Loaded category records. `RealCategory` includes category identity, a required description, optional timestamps, and vendor-subcategory records. |
| `isLoading` | `boolean` | Indicates whether category records are being loaded. |
| `error` | `unknown` | The value thrown by the fetch layer, preserved for narrowing at the display boundary. |
| `vendors` | `Vendor[]` | Vendor records available to category-related views. |
| `loading` | `boolean` | A second loading indicator, used for the broader category or vendor workflow represented by the host. |

The two loading fields are not interchangeable by type or name. Consumers should follow the data-layer convention that supplies them and avoid assuming that `isLoading` and `loading` describe the same request.

## Vendor Projection

The source defines `CategoryCartVendor` as a projection of `Vendor` combined with `VendorWithMedia`:

```typescript
type CategoryCartVendor = Pick<Vendor, 'id' | 'title'> & VendorWithMedia;
```

This projection communicates that a card strip needs vendor identity and media, not the complete vendor record. The selected vendor fields are:

- `id`, selected from `Vendor`, and optional in the resulting intersection because `VendorWithMedia` also declares an optional `id`.
- `title`, selected from `Vendor` and required by both source shapes.
- Media fields from `VendorWithMedia`, including optional `logo`, optional `logo_url`, and optional `vendor_media`.

The projection reduces the amount of vendor data a host must serialize for card presentation. It also keeps the card contract compatible with lightweight API responses that provide a direct `logo_url` instead of a fully normalized media collection.

## Related Type Shapes

The module imports three external contracts from the frontend library:

- **`RealCategory`** supplies the richer category records stored in `CategoryData.data`. It uses numeric identifiers and includes `vendor_subcategory` records.
- **`Vendor`** supplies the complete vendor model stored in `CategoryData.vendors`, including descriptive fields, scores, timestamps, relations, media, pricing, classification, and selection source.
- **`VendorWithMedia`** supplies the compact vendor-and-logo shape used by `CategoryCartVendor`.

The card interfaces do not reuse `RealCategory` directly. In particular, their nested category identifiers are strings, while `RealCategory.id` is numeric. This is an intentional boundary in the current contracts and should be normalized by the adapter or host rather than silently assumed equivalent.

## Data Flow

```mermaid
flowchart TD
    Source["Category And Vendor Responses"] --> Normalize["Host Adapter"]
    Normalize --> Records["RealCategory Records"]
    Normalize --> Vendors["Vendor Records"]
    Records --> State["CategoryData"]
    Vendors --> State
    State --> CardInput["RealCategoryCardProps"]
    CardInput --> Card["Category Card"]
    CardInput --> Strip["Vendor Strip"]
```

A typical flow is:

1. A host or fetch layer obtains category records and vendor records.
2. The host stores them in the `CategoryData` shape.
3. The host maps a category into the string-based category object expected by `RealCategoryCardProps`.
4. The host projects vendors to `CategoryCartVendor` and applies `vendorLimit` when preparing a strip.
5. The card renders category content immediately and reflects pending counts or vendors through the loading flags.

## Loading And Error Behavior

```mermaid
stateDiagram-v2
    [*] --> LoadingCategories
    LoadingCategories --> CategoryDataReady: "categories loaded"
    LoadingCategories --> CategoryDataFailed: "fetch failed"
    CategoryDataReady --> LoadingCounts: "counts pending"
    LoadingCounts --> CardReady: "counts resolved"
    LoadingCounts --> CardWithSkeletons: "counts still loading"
    CardWithSkeletons --> CardReady: "counts resolved"
    CategoryDataFailed --> ErrorSurface: "narrow unknown error"
    CardReady --> [*]
    ErrorSurface --> [*]
```

`CategoryData.error` is `unknown` by design. The type does not prescribe whether the underlying failure is an HTTP error, a client exception, or another value. The display boundary should narrow it before presenting a message or recovery action.

The card contracts support independent loading signals:

- `isLoading` can cover the initial card or category state.
- `isLoadingVendorCount` can keep the vendor metric pending without blocking the whole card.
- `isLoadingSubcategoryCount` can keep the subcategory metric pending independently.
- `vendorLimit` lets the host bound the vendor-strip work while the card is loading or rendering.

## Component Interaction

```mermaid
sequenceDiagram
    participant Host as "Category Host"
    participant State as "CategoryData State"
    participant Card as "Category Card"
    participant Strip as "Vendor Strip"
    Host->>State: "Load categories and vendors"
    State-->>Host: "Return records, loading state, and error"
    Host->>Card: "Pass RealCategoryCardProps"
    Card->>Strip: "Pass limited CategoryCartVendor list"
    Strip-->>Card: "Render vendor media"
    Card-->>Host: "Render category and pending states"
```

The contracts keep responsibilities separate:

- The host owns fetching, normalization, and selection of the vendor subset.
- The state layer owns the collection and request state represented by `CategoryData`.
- The card owns presentation of category content, metrics, loading indicators, and styling hooks.
- The vendor strip consumes only the vendor projection needed for identity and media.

## Design Considerations

### Optional Fields And Partial Responses

Most card metrics and presentation fields are optional. Consumers should provide fallbacks for missing descriptions, icons, counts, and vendor lists. An absent count should not be interpreted as zero unless the host explicitly establishes that convention.

### Identifier Conversion

`RealCategory.id` is numeric, whereas both card category shapes declare `category.id` as a string. Adapters should perform an explicit conversion at the card boundary and keep the conversion consistent for keys, routes, and lookups.

### Category Icon Fields

`CategoryCardProps` supports both `icon_url` and `iconUrls`. `RealCategoryCardProps` supports only `icon_url`. Code that serves both card variants should not assume that a multi-icon collection exists for real category cards.

### Vendor Data Size

The source comment explains that a host should pass only the vendor fields needed by a card. Prefer `CategoryCartVendor` for card strips instead of passing complete `Vendor` records, especially when category pages contain many vendors.

### Error Narrowing

Because `CategoryData.error` is `unknown`, UI code should inspect the value before reading fields such as a message or status. This preserves the data layer's flexibility while requiring the presentation layer to make its error assumptions explicit.

## Usage Pattern

The following example shows the intended adapter boundary without prescribing a framework component implementation:

```typescript
const cardProps: RealCategoryCardProps = {
  category: {
    id: String(category.id),
    name: category.name,
    slug: category.slug,
    description: category.description,
    icon_url: categoryIconUrl,
  },
  vendorCount,
  subcategoryCount,
  vendors: vendors.slice(0, vendorLimit).map((vendor) => ({
    id: vendor.id,
    title: vendor.title,
    logo: vendor.vendor_media[0]?.url ?? null,
    vendor_media: vendor.vendor_media,
  })),
  isLoading: categoryState.isLoading,
  vendorLimit,
  isLoadingVendorCount,
  isLoadingSubcategoryCount,
};
```

The example makes the numeric-to-string identifier conversion explicit and projects the full vendor model into card-facing data. The exact media mapping depends on the `VendorMedia` shape used by the host.

## Maintenance Guidance

When changing this module:

- Preserve the distinction between full `Vendor` records and `CategoryCartVendor` card projections.
- Document any new optional metric or loading flag and explain which request it represents.
- Keep identifier conversions explicit when adapting `RealCategory` to a card prop.
- Avoid making presentation-only fields required unless all category data sources can provide them.
- Narrow `CategoryData.error` at the display boundary rather than changing the shared state type to a single error implementation.
- Treat changes to exported interfaces as library API changes because the frontend core package publishes these contracts for downstream applications.
