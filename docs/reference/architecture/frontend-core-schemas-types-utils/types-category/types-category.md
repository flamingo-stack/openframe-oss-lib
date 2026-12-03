# Types Category

The Types Category module defines the TypeScript contracts used to present categories, category cards, and their related vendor data in the OpenFrame frontend. It separates the shape of category content from presentation concerns such as loading indicators, counts, vendor strips, skeleton limits, and CSS class names.

The module is implemented in `openframe-frontend-core/src/types/category.ts` and exports three interfaces:

- `CategoryCardProps` for the general category-card presentation contract.
- `RealCategoryCardProps` for category cards backed by the richer category and vendor model.
- `CategoryData` for the result state returned by a category-oriented fetch layer.

Source: [category.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/category.ts)

## Module Role

Types Category is a shared frontend type boundary. It does not fetch data, render components, or calculate counts itself. Instead, it gives card components and data-fetching hooks a stable vocabulary for exchanging:

- Category identity and display metadata.
- Optional category and subcategory counts.
- Vendor collections and vendor-card presentation data.
- Loading and error states.
- Per-card presentation options such as ordering and CSS classes.

The module uses two related category shapes. `CategoryCardProps` contains a string-based, display-oriented category object and supports icon URLs and multiple count fields. `RealCategoryCardProps` contains a smaller category object designed around the `RealCategory` domain model and adds vendor-aware loading state.

## Architecture Overview

```mermaid
flowchart LR
    CategoryModel["RealCategory domain model"] --> CategoryData["CategoryData fetch state"]
    VendorModel["Vendor domain model"] --> CategoryData
    CategoryData --> CategoryView["Category list or page"]
    CardInput["CategoryCardProps"] --> CategoryCard["General category card"]
    RealCardInput["RealCategoryCardProps"] --> RealCategoryCard["Vendor-aware category card"]
    CategoryView --> CardInput
    CategoryView --> RealCardInput
```

The module is intentionally declarative. The domain models supply category and vendor content, while the prop interfaces adapt that content for different UI paths.

## Exported Contracts

### CategoryCardProps

`CategoryCardProps` describes a general-purpose category card. Its `category` property is an inline object with the following fields:

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `string` | Stable category identifier used by the card. |
| `name` | `string` | Human-readable category name. |
| `slug` | `string` | URL-friendly or routing-friendly category key. |
| `description` | `string \| undefined` | Optional explanatory text. |
| `icon_url` | `string \| undefined` | Optional primary icon URL. |
| `iconUrls` | `string[]` | One or more icon URLs available to the card. |
| `subcategory_count` | `number \| undefined` | Optional count using the API-style snake-case name. |
| `categoryCount` | `number \| undefined` | Optional category count for aggregate displays. |
| `productCount` | `number \| undefined` | Optional product count associated with the category. |

The outer properties provide card-level display metadata:

| Field | Type | Purpose |
| --- | --- | --- |
| `vendorCount` | `number \| undefined` | Optional number of vendors represented by the category. |
| `subcategoryCount` | `number \| undefined` | Optional number of subcategories represented by the category. |
| `index` | `number \| undefined` | Optional position of the card in a list or grid. |
| `className` | `string \| undefined` | Optional CSS class name supplied by the host component. |

The interface permits both `subcategory_count` and `subcategoryCount`. This supports callers that receive an API-shaped category object while also passing a component-level count override.

### RealCategoryCardProps

`RealCategoryCardProps` is the vendor-aware card contract. Its `category` property contains the core display fields from the real category representation:

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `string` | Stable category identifier for the card. |
| `name` | `string` | Human-readable category name. |
| `slug` | `string` | URL-friendly category key. |
| `description` | `string \| undefined` | Optional category description. |
| `icon_url` | `string \| undefined` | Optional category icon URL. |

The additional card properties support progressive data loading:

| Field | Type | Purpose |
| --- | --- | --- |
| `vendorCount` | `number \| undefined` | Vendor count shown by the card. |
| `subcategoryCount` | `number \| undefined` | Subcategory count shown by the card. |
| `vendors` | `Vendor[] \| undefined` | Vendors displayed in the card or its vendor strip. |
| `isLoading` | `boolean \| undefined` | Indicates that the main card data is loading. |
| `vendorLimit` | `number \| undefined` | Maximum number of vendor icons or vendors read for the card strip. |
| `isLoadingVendorCount` | `boolean \| undefined` | Indicates that the vendor count is loading independently. |
| `isLoadingSubcategoryCount` | `boolean \| undefined` | Indicates that the subcategory count is loading independently. |
| `className` | `string \| undefined` | Optional CSS class name supplied by the host component. |

`vendorLimit` is documented in the source as the fetch limit used by the host for the vendor strip. If it is omitted, the consuming implementation applies its `CATEGORIES_CART_SKELETON_VENDORS` default. That default is not declared in this type module, so callers should not assume a numeric fallback from the interface alone.

### CategoryData

`CategoryData` represents the combined category and vendor state consumed by a category page or category list:

| Field | Type | Purpose |
| --- | --- | --- |
| `data` | `RealCategory[]` | Category records returned by the fetch layer. |
| `isLoading` | `boolean` | Loading state for the category data. |
| `error` | `unknown` | Error thrown by the fetch layer, to be narrowed at the display boundary. |
| `vendors` | `Vendor[]` | Vendor records available to the category view. |
| `loading` | `boolean` | Additional loading state, typically for related vendor data or a second fetch phase. |

The distinction between `isLoading` and `loading` is deliberate in the current contract, although the interface does not specify which request each flag controls. Consumers should preserve the semantics supplied by their fetch layer rather than collapsing the flags without checking the calling code.

## Related Domain Models

`CategoryData.data` uses `RealCategory[]`, while `RealCategoryCardProps.vendors` and `CategoryData.vendors` use `Vendor[]`. These models are imported into the source module rather than redefined here.

### RealCategory

The related `RealCategory` model provides:

- A numeric `id`.
- A required `name`, `slug`, and `description`.
- An optional `created_at` timestamp.
- A `vendor_subcategory` collection containing numeric subcategory identifiers, names, slugs, and optional descriptions.

This creates an important boundary: `CategoryData` receives numeric domain identifiers through `RealCategory`, while both card prop interfaces expose string category identifiers. The mapping from domain data to presentation props belongs to the consuming adapter or component layer.

### Vendor

The related `Vendor` model represents a vendor associated with one or more category subcategories. It includes:

- Identity and lifecycle fields such as `id`, `title`, `slug`, and timestamps.
- Nullable descriptive and scoring fields.
- Optional normalized subcategory relations.
- Media, pricing, GitHub, and classification relations.
- An optional `selection_source` value of `ai` or `manual` for UI badges in stack-building flows.

The card contract treats vendors as complete `Vendor` objects rather than a reduced vendor-card shape. This allows a category card to use vendor metadata, media, classifications, or selection state without changing the category type contract.

## Data And Presentation Flow

```mermaid
flowchart TD
    FetchLayer["Category and vendor fetch layer"] --> CategoryState["CategoryData"]
    CategoryState --> CategoryRecords["RealCategory records"]
    CategoryState --> VendorRecords["Vendor records"]
    CategoryRecords --> CardAdapter["Presentation adapter"]
    VendorRecords --> CardAdapter
    CardAdapter --> GeneralProps["CategoryCardProps"]
    CardAdapter --> VendorProps["RealCategoryCardProps"]
    GeneralProps --> GeneralCard["General category card"]
    VendorProps --> VendorCard["Vendor-aware category card"]
```

A typical consumer follows these stages:

1. The fetch layer obtains category records and related vendor records.
2. The fetch layer exposes request state through `CategoryData`.
3. The presentation layer narrows `error` before displaying an error message.
4. An adapter maps domain identifiers and fields into the string-based card shapes.
5. A card renders available metadata immediately and renders independently loading counts or vendor content as those values become available.

## Loading And Error Semantics

Types Category supports partial and progressive rendering rather than requiring every value to arrive at once.

- `CategoryCardProps` makes counts, descriptions, icons, and list position optional so a basic card can render with only identity fields and `iconUrls`.
- `RealCategoryCardProps` separates the main `isLoading` state from `isLoadingVendorCount` and `isLoadingSubcategoryCount`, allowing individual portions of a card to show loading treatment.
- `vendors` is optional on `RealCategoryCardProps`, which permits a card to render before its vendor strip has been populated.
- `CategoryData.error` is `unknown`, preventing the shared type from assuming a particular transport or error-library implementation. The source comment explicitly places narrowing at the display boundary.
- `CategoryData` has both `isLoading` and `loading`; consumers should document or preserve their fetch-layer meaning when passing the state onward.

```mermaid
stateDiagram-v2
    [*] --> Loading
    Loading --> CategoriesReady: category request succeeds
    Loading --> ErrorState: category request fails
    CategoriesReady --> VendorLoading: vendor data pending
    VendorLoading --> FullyReady: vendors and counts available
    VendorLoading --> PartialReady: card can render without all related data
    PartialReady --> FullyReady: related data arrives
    ErrorState --> Loading: retry
```

## Component Interaction

```mermaid
sequenceDiagram
    participant View as Category View
    participant Fetch as Fetch Layer
    participant Adapter as Presentation Adapter
    participant Card as Category Card
    View->>Fetch: Request categories and vendors
    Fetch-->>View: Return CategoryData state
    View->>Adapter: Map domain records to card props
    Adapter-->>Card: Provide CategoryCardProps or RealCategoryCardProps
    Card-->>View: Render identity, counts, icons, and vendor content
    Fetch-->>View: Publish updated counts or vendors
    View->>Adapter: Rebuild affected card props
    Adapter-->>Card: Provide updated loading and data fields
```

## Usage Guidance

### Choosing A Card Contract

Use `CategoryCardProps` when the component needs a broad, display-oriented category shape, multiple icon URLs, an optional list index, or aggregate count fields such as `productCount`.

Use `RealCategoryCardProps` when the component displays vendors, vendor icons, or independently loading vendor and subcategory counts. This contract is better suited to cards that progressively enrich themselves from related data.

### Mapping Domain Data

Do not pass `RealCategory` directly where a card expects either card prop interface. The domain model uses numeric identifiers and a `vendor_subcategory` relation, while the card contracts use string identifiers and presentation-oriented fields. Perform an explicit mapping and decide how to represent counts and icons at that boundary.

### Handling Optional Values

Consumers should treat optional fields as genuinely absent:

- Render a fallback when `description` or `icon_url` is missing.
- Avoid assuming that `vendors` has been fetched when it is undefined.
- Show count placeholders only when the corresponding loading flag is true; otherwise distinguish an absent count from a zero count.
- Apply a documented default when `vendorLimit` is omitted rather than reading a value from the type definition.

### Narrowing Errors

Because `CategoryData.error` is `unknown`, a display layer should inspect the value before reading message or status properties. The shared contract intentionally avoids coupling category consumers to one HTTP client, error class, or API response format.

## Boundaries And Non-Responsibilities

Types Category does not define:

- API endpoints or request functions.
- Category or vendor persistence.
- Count calculation.
- Icon selection or image loading.
- Card layout, accessibility behavior, or styling.
- A concrete error representation.
- The default value for the vendor skeleton limit.

Those responsibilities remain with the fetch, adapter, and presentation layers that consume these interfaces.

## Maintenance Considerations

Changes to these interfaces can affect every frontend consumer of the shared package. In particular:

- Renaming fields can break card components and adapters at compile time.
- Changing optional fields to required fields can prevent partial-loading views from compiling.
- Changing `RealCategory` or `Vendor` relations can alter the data available to vendor-aware cards.
- Replacing `unknown` with a concrete error type would couple all consumers to one transport or error model.
- Altering identifier types requires coordinated changes between domain-to-presentation adapters and card components.

When extending the module, prefer additive optional fields for new presentation metadata, preserve the distinction between domain models and card props, and update the source-level documentation whenever loading semantics change.

## Summary

Types Category is the frontend contract layer for category cards and category fetch state. `CategoryCardProps` supports general category presentation, `RealCategoryCardProps` supports vendor-aware and independently loading cards, and `CategoryData` carries categories, vendors, loading state, and an intentionally transport-neutral error. Together they let category views render progressively while keeping domain data, presentation data, and fetch concerns separate.
