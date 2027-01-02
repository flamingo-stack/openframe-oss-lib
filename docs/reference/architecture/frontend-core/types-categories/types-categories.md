# Types Categories

The Types Categories module defines the TypeScript contracts used to represent product or vendor categories in the OpenFrame frontend. It supports both the current database-shaped category model and a legacy card-oriented model retained for backward compatibility.

The module is intentionally limited to type declarations. It does not fetch data, transform records, calculate statistics, or render components. Instead, it gives category cards, category lists, and data-access code a shared vocabulary for category identity, descriptions, icons, subcategories, and vendor counts.

## Module Scope

The Types Categories module is located in `openframe-frontend-core/src/types/categories.ts` and exports five interfaces:

| Interface | Role |
| --- | --- |
| `Category` | Normalized category view model with string identity and display counts. |
| `CategoryCardProps` | Legacy category-card contract for backward-compatible callers. |
| `RealCategory` | Database-shaped category record with numeric identity and nested vendor subcategories. |
| `RealCategoryCardProps` | Component props for a card that displays a `RealCategory`. |
| `CategoryWithStats` | `RealCategory` extended with vendor and subcategory aggregates. |

## Architectural Position

The module sits at the boundary between category data and frontend presentation. Data-access code can provide `RealCategory` records, aggregation code can add counts to create `CategoryWithStats`, and UI components can consume either the current `RealCategoryCardProps` contract or the older `CategoryCardProps` contract.

```mermaid
flowchart LR
    DataSource["Category Data Source"] --> RealRecord["RealCategory"]
    RealRecord --> Stats["CategoryWithStats"]
    RealRecord --> RealCard["RealCategoryCardProps"]
    LegacyData["Legacy Category Adapter"] --> LegacyCard["CategoryCardProps"]
    NormalizedData["Normalized Category View"] --> Normalized["Category"]
    RealCard --> CategoryUI["Category Card UI"]
    LegacyCard --> CategoryUI
    Normalized --> CategoryUI
```

The interfaces do not prescribe a runtime pipeline. They describe compatible shapes that can be used by the frontend core package and by applications that consume its exported types.

## Core Data Models

### Category

`Category` is a normalized, display-oriented category model:

- `id`: String identifier suitable for frontend keys and normalized collections.
- `title`: Display title for the category.
- `description`: Human-readable category description.
- `subcategoriesCount`: Number of subcategories represented by the category.
- `productsCount`: Number of products represented by the category.
- `iconUrls`: URLs for category icons or related visual assets.
- `slug`: Stable, URL-friendly identifier.

This model uses `title`, `subcategoriesCount`, and `productsCount`, which differ from the database-shaped naming used by `RealCategory` and `CategoryWithStats`. It is therefore best treated as a view model or normalized API contract rather than as a direct persistence record.

### CategoryCardProps

`CategoryCardProps` is the legacy card contract. It wraps a category object with these fields:

- `name`: Category display name.
- `description`: Category description.
- `categoryCount`: Category-level count used by the legacy presentation.
- `productCount`: Product count used by the legacy presentation.
- `iconUrls`: Category icon URLs.

The outer `className` property is optional and allows a caller to add styling hooks to the card. The nested object does not include an identifier or slug, so this contract is not sufficient on its own for stable routing or entity identity.

The source explicitly labels this interface as legacy. New code should avoid introducing additional dependencies on it unless it must support an existing component or adapter.

### RealCategory

`RealCategory` mirrors the database-oriented category structure:

- `id`: Numeric category identifier.
- `name`: Category name.
- `slug`: URL-friendly category identifier.
- `description`: Required category description.
- `created_at`: Optional creation timestamp represented as a string.
- `vendor_subcategory`: Array of nested vendor subcategory records.

Each nested vendor subcategory contains:

- `id`: Numeric subcategory identifier.
- `name`: Subcategory name.
- `slug`: URL-friendly subcategory identifier.
- `description`: Optional subcategory description.

The required category description is significant for consumers migrating from older records. A caller constructing a `RealCategory` must provide `description`, even though a nested subcategory description remains optional.

### RealCategoryCardProps

`RealCategoryCardProps` is the current presentation contract for a category card. It requires:

- `category`: A complete `RealCategory` record.
- `className`: Optional styling class name.

Because the card receives the full record, it can display the category identity, slug, description, creation metadata, and nested subcategories without requiring a second shape conversion.

### CategoryWithStats

`CategoryWithStats` extends `RealCategory` with aggregate values:

- `vendorCount`: Number of vendors associated with the category.
- `subcategoryCount`: Number of subcategories associated with the category.

The inherited `vendor_subcategory` array remains available. Consequently, `subcategoryCount` is an explicit aggregate and should not automatically be assumed to equal the array length when the record is paginated, filtered, or assembled from multiple data sources.

```mermaid
classDiagram
    class RealCategory {
        +number id
        +string name
        +string slug
        +string description
        +string created_at
        +VendorSubcategory[] vendor_subcategory
    }

    class VendorSubcategory {
        +number id
        +string name
        +string slug
        +string description
    }

    class CategoryWithStats {
        +number vendorCount
        +number subcategoryCount
    }

    class RealCategoryCardProps {
        +RealCategory category
        +string className
    }

    RealCategory "1" *-- "0..*" VendorSubcategory : contains
    CategoryWithStats --|> RealCategory : extends
    RealCategoryCardProps --> RealCategory : displays
```

## Model Relationships

The module contains three related representations rather than one interchangeable category type:

1. `RealCategory` is the persistence-aligned record.
2. `CategoryWithStats` is the persistence-aligned record plus aggregate counts.
3. `Category` is a normalized display model with renamed fields and a string identifier.
4. `CategoryCardProps` is a legacy, reduced card payload.
5. `RealCategoryCardProps` passes the current persistence-aligned record directly to a card.

These representations should not be substituted without an explicit mapping. In particular:

- `RealCategory.id` is a number, while `Category.id` is a string.
- `RealCategory.name` maps conceptually to `Category.title`.
- `CategoryWithStats.subcategoryCount` maps conceptually to `Category.subcategoriesCount`.
- `CategoryWithStats` has `vendorCount`, while `Category` has `productsCount`; these counts describe different concepts and must not be renamed mechanically.
- `CategoryCardProps` uses `categoryCount` and `productCount`, which are legacy names and do not directly match either current model.

## Typical Data Flow

A current category screen can use the following conceptual flow:

```mermaid
flowchart TD
    Source["Database Or API Record"] --> Record["RealCategory"]
    Record --> Aggregate["Add Vendor And Subcategory Counts"]
    Aggregate --> WithStats["CategoryWithStats"]
    WithStats --> Props["RealCategoryCardProps"]
    Props --> Render["Render Category Card"]
    Render --> Details["Show Name Description And Subcategories"]
    Render --> Counts["Show Vendor And Subcategory Counts"]
```

The type definitions do not implement the aggregation step. They only ensure that the result of that step has the expected fields before it is passed to presentation code.

## Legacy Compatibility Flow

Existing UI code may still use the legacy card contract. An adapter can translate a current record into the reduced shape, but the mapping must be deliberate because information is discarded:

```mermaid
sequenceDiagram
    participant Data as Category Data
    participant Adapter as Compatibility Adapter
    participant Card as Legacy Card
    Data->>Adapter: Provide RealCategory Or CategoryWithStats
    Adapter->>Adapter: Map name and counts to legacy fields
    Adapter->>Card: Provide CategoryCardProps
    Card-->>Data: Render legacy category presentation
```

The legacy shape has no `id`, `slug`, `created_at`, or nested subcategory records. It should therefore be used only where the card needs its reduced display payload.

## Field Semantics And Invariants

### Identity And Routing

- `RealCategory.id` is numeric and represents the database identity.
- `Category.id` is string-based and may represent a serialized or normalized identity.
- `slug` is present on current category models and should be treated as the stable human-readable route key.
- `CategoryCardProps` has no identity field, so it should not be used as the sole input for links, selection state, or cache keys.

### Descriptions

- `RealCategory.description` is required.
- Nested vendor subcategory descriptions are optional.
- `Category` and the legacy card contract require a category description.
- Consumers should handle absent nested descriptions without treating them as absent category descriptions.

### Counts

- `Category.subcategoriesCount` and `Category.productsCount` are display-oriented counts.
- `CategoryWithStats.vendorCount` and `CategoryWithStats.subcategoryCount` are explicit aggregates associated with a real category record.
- Legacy `categoryCount` and `productCount` should be interpreted according to the existing card implementation rather than assumed to be equivalent to current aggregate names.

### Icon Assets

`iconUrls` is an array in both `Category` and `CategoryCardProps`. The types do not constrain URL format, ordering, uniqueness, or fallback behavior. Consumers should define those policies at the presentation or asset-loading boundary.

### Optional Properties

Optional properties are limited to fields that may not be available for every record or component invocation:

- `RealCategory.created_at` may be absent.
- Nested vendor subcategory `description` may be absent.
- `className` is optional for both card-prop interfaces.

The category description itself is not optional in the current database-shaped model.

## Usage Guidance

### Use `RealCategory` When

- A component needs the complete category record.
- The source data follows the database-shaped numeric identifier model.
- Nested vendor subcategories must be displayed or inspected.
- A card or detail view needs the category slug or creation timestamp.

### Use `CategoryWithStats` When

- A category list needs vendor and subcategory totals.
- Aggregate counts are computed separately from the nested records.
- A card needs both the complete category record and summary metrics.

### Use `Category` When

- The application has already normalized the record for display.
- String identifiers are required by a shared frontend collection or component API.
- The UI uses title-oriented field names and product counts.

### Use `RealCategoryCardProps` When

- Building or composing current category-card components.
- The component should receive a complete `RealCategory` object.
- Styling customization is needed through `className`.

### Use `CategoryCardProps` Only When

- Integrating with an existing legacy card implementation.
- Preserving compatibility while a caller is migrated to the current model.
- An adapter intentionally reduces a complete category record to the legacy payload.

## Validation And Transformation Boundaries

The interfaces provide compile-time contracts only. Runtime data entering the frontend can still violate them, for example by returning a missing description, a string where `RealCategory.id` expects a number, or a non-array `vendor_subcategory` value. API and persistence boundaries should validate external data before it is treated as one of these interfaces.

Transformations should also be centralized. A category adapter is preferable to scattered field renaming because it can document decisions such as:

- Converting a numeric identifier to a string.
- Mapping `name` to `title`.
- Selecting the correct source for product or vendor counts.
- Supplying a fallback for optional nested descriptions.
- Preserving or intentionally dropping the nested subcategory list.

## Maintenance Considerations

- Keep `RealCategory` aligned with the database-facing category contract.
- Treat changes to `CategoryCardProps` as compatibility-sensitive because it is explicitly retained for legacy callers.
- Do not infer that similarly named count fields are interchangeable.
- Preserve the distinction between category records, normalized view models, and component props.
- When adding fields required by current category views, prefer extending `RealCategory` or `CategoryWithStats` rather than reintroducing legacy fields into new contracts.
- When removing or renaming exported interfaces, inspect consumers across the frontend package and downstream applications before making the change.

## Summary

Types Categories is a small but important contract module for category data in the OpenFrame frontend. Its current model is `RealCategory`, its aggregate form is `CategoryWithStats`, and its current card contract is `RealCategoryCardProps`. `Category` supports normalized display data, while `CategoryCardProps` remains available for legacy compatibility. Keeping these models distinct prevents accidental mixing of identifiers, count semantics, persistence fields, and reduced presentation payloads.
