# Types Categories

The Types Categories module defines the TypeScript contracts used to represent product or vendor categories in the OpenFrame frontend. It supports both the current database-shaped category model and a legacy card-oriented model retained for backward compatibility.

The module is part of the frontend schemas and types surface exposed by the OpenFrame OSS Library. Its interfaces are compile-time contracts: they do not fetch data, transform responses, or render components. Consumers use them to keep category records, category statistics, and category-card props consistent across API, state, and presentation layers.

Source: [categories.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/categories.ts)

## Module Scope

The module contains five interfaces:

| Interface | Purpose | Data Shape |
| --- | --- | --- |
| `Category` | Normalized category representation | String identifier and display-oriented aggregate fields |
| `CategoryCardProps` | Legacy category-card input | Nested, name-based category object with optional styling |
| `RealCategory` | Database-aligned category representation | Numeric identifier and nested vendor subcategories |
| `RealCategoryCardProps` | Props for cards that display database categories | A required `RealCategory` plus optional styling |
| `CategoryWithStats` | Display-ready database category | `RealCategory` extended with vendor and subcategory counts |

The distinction between `Category` and `RealCategory` is intentional. `Category` is a normalized or presentation-friendly form, while `RealCategory` preserves the structure used by the underlying category data source.

## Architecture Overview

Types Categories sits in the frontend core type layer. Data-producing code can expose a database-shaped `RealCategory`, optional aggregation code can add counts as `CategoryWithStats`, and UI components can consume either the modern card props or the legacy compatibility props.

```mermaid
flowchart LR
    DataSource["Category Data Source"] --> RealCategory["RealCategory"]
    RealCategory --> Stats["CategoryWithStats"]
    RealCategory --> RealCard["RealCategoryCardProps"]
    Normalizer["Category Normalizer"] --> Category["Category"]
    Category --> LegacyCard["CategoryCardProps"]
    Stats --> RealCard
    LegacyCard --> LegacyUI["Legacy Category Card"]
    RealCard --> CurrentUI["Current Category Card"]
```

## Core Data Models

### Category

`Category` is a normalized category contract with a string identifier and aggregate counts:

```typescript
export interface Category {
  id: string;
  title: string;
  description: string;
  subcategoriesCount: number;
  productsCount: number;
  iconUrls: string[];
  slug: string;
}
```

Field semantics:

- `id` is a string identifier. It may represent a database identifier after serialization or an identifier from another API shape.
- `title` is the display name used by normalized consumers.
- `description` is the category description.
- `subcategoriesCount` is the number of child categories.
- `productsCount` is the number of products associated with the category.
- `iconUrls` contains zero or more icon asset URLs.
- `slug` is the stable, URL-friendly category key.

`Category` is useful when a consumer needs a compact, display-oriented model and does not need the full nested subcategory records.

### RealCategory

`RealCategory` mirrors the database-oriented category structure:

```typescript
export interface RealCategory {
  id: number;
  name: string;
  slug: string;
  description: string;
  created_at?: string;
  vendor_subcategory: {
    id: number;
    name: string;
    slug: string;
    description?: string;
  }[];
}
```

Important characteristics:

- `id` is numeric, unlike the string identifier in `Category`.
- `name` is the source-model display name. Normalized consumers may map it to `title`.
- `slug` is the stable category key and should be preferred for URLs and category identity in routes.
- `description` is required at the category level.
- `created_at` is optional and represented as a string, typically an API or serialized timestamp.
- `vendor_subcategory` is always an array. An empty array represents a category with no loaded or associated subcategories.
- A nested subcategory `description` is optional because the source may omit it.

The field name `vendor_subcategory` is part of the source contract and should not be renamed in consumers that directly deserialize this shape without an explicit mapping step.

### CategoryWithStats

`CategoryWithStats` extends `RealCategory` rather than duplicating its fields:

```typescript
export interface CategoryWithStats extends RealCategory {
  vendorCount: number;
  subcategoryCount: number;
}
```

This model is intended for category listings, dashboards, and cards that need aggregate values in addition to the source category and its nested subcategories.

The two count fields have different scopes:

- `vendorCount` counts vendors associated with the category.
- `subcategoryCount` counts subcategories for display or summary purposes.

`subcategoryCount` may correspond to the length of `vendor_subcategory`, but it is modeled separately because it can represent a server-calculated or filtered aggregate. Consumers should use the explicit count when presenting summary statistics rather than recomputing it from the nested array.

## Component Props Contracts

### CategoryCardProps

`CategoryCardProps` is the legacy card contract:

```typescript
export interface CategoryCardProps {
  category: {
    name: string;
    description: string;
    categoryCount: number;
    productCount: number;
    iconUrls: string[];
  };
  className?: string;
}
```

The category data is nested under `category`, and its count names differ from the normalized model:

- `categoryCount` represents a category-level count used by the legacy card.
- `productCount` represents the product count.
- `iconUrls` provides the card imagery.
- `className` is optional presentation metadata and does not affect category identity.

This interface is explicitly retained for backward compatibility. New code should avoid assuming it can accept a `Category` or `RealCategory` without an adapter because the property names, nesting, and identifier fields differ.

### RealCategoryCardProps

`RealCategoryCardProps` is the card contract for the database-aligned model:

```typescript
export interface RealCategoryCardProps {
  category: RealCategory;
  className?: string;
}
```

It intentionally keeps the full `RealCategory` object available to the component. This allows a card or related UI to use the category slug, source identifier, description, and nested vendor subcategories without an additional lookup.

`RealCategoryCardProps` does not accept `CategoryWithStats` by declaration, although a `CategoryWithStats` value is structurally compatible with `RealCategory` because it contains all required `RealCategory` fields plus additional fields. A component that needs the aggregate counts should declare a prop using `CategoryWithStats` explicitly so that those fields are part of its documented contract.

## Model Relationships

```mermaid
classDiagram
    class Category {
        +string id
        +string title
        +string description
        +number subcategoriesCount
        +number productsCount
        +string[] iconUrls
        +string slug
    }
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
    class CategoryCardProps {
        +LegacyCategory category
        +string className
    }
    class RealCategoryCardProps {
        +RealCategory category
        +string className
    }
    class LegacyCategory {
        +string name
        +string description
        +number categoryCount
        +number productCount
        +string[] iconUrls
    }

    RealCategory "1" *-- "0..*" VendorSubcategory
    CategoryWithStats --|> RealCategory
    CategoryCardProps "1" *-- "1" LegacyCategory
    RealCategoryCardProps "1" --> "1" RealCategory
```

## Typical Data Flow

A common flow begins with a source response, continues through optional normalization or aggregation, and ends at a category card or category listing.

```mermaid
sequenceDiagram
    participant Source as Category Data Source
    participant Adapter as Category Adapter
    participant State as Frontend State
    participant Card as Category Card

    Source->>Adapter: Return RealCategory records
    Adapter->>State: Store category records
    State->>Card: Provide RealCategoryCardProps
    Card->>Card: Render name, description, slug, and subcategories
    Adapter->>State: Add vendorCount and subcategoryCount when available
    State->>Card: Provide aggregated category data
```

When a legacy screen is still in use, the adapter should map source fields deliberately rather than passing a database object directly:

```typescript
const legacyCardCategory = {
  name: realCategory.name,
  description: realCategory.description,
  categoryCount: realCategory.vendor_subcategory.length,
  productCount: 0,
  iconUrls: [],
};
```

The fallback values in an adapter should reflect the source contract and product requirements. The types module does not define those mapping policies.

## Compatibility Boundaries

The module contains two overlapping representations of the same broad domain. They should be treated as separate boundaries:

| Boundary | Preferred Contract | Compatibility Concern |
| --- | --- | --- |
| Source or persistence data | `RealCategory` | Numeric identifier and database field names must be preserved |
| Aggregated category listings | `CategoryWithStats` | Counts should come from the intended query or aggregation scope |
| Normalized frontend data | `Category` | Field names and identifier type differ from the source model |
| Existing card UI | `CategoryCardProps` | Legacy nested shape and count names must be adapted explicitly |
| Current database-shaped card UI | `RealCategoryCardProps` | Receives the complete source-shaped category |

Do not interchange `Category.id` and `RealCategory.id` without a deliberate conversion. TypeScript can prevent accidental assignment between the two interfaces in many cases, but serialized API payloads and broad casts can bypass that protection.

## Usage Guidance

### Selecting a Model

Use `RealCategory` when:

- The consumer needs the database identifier.
- The consumer needs nested vendor subcategories.
- The data is being passed through without normalization.
- The consumer needs the source `name` and `vendor_subcategory` fields.

Use `CategoryWithStats` when:

- The category view displays vendor or subcategory totals.
- Counts are calculated by a backend query or aggregation layer.
- The complete `RealCategory` data must remain available.

Use `Category` when:

- A consumer needs a compact, normalized view model.
- The UI uses `title`, `productsCount`, and `subcategoriesCount`.
- The source-specific nested subcategory structure should be hidden behind an adapter.

Use `CategoryCardProps` only when integrating with the legacy card contract. Use `RealCategoryCardProps` for cards that operate on the current database-aligned model.

### Preserving Stable Identity

Use `slug` for user-facing URLs, links, and stable category keys where the surrounding application expects a URL-friendly identifier. Use `id` for database identity and persistence operations. Because the two primary models use different identifier types, adapters should make conversions explicit.

### Handling Optional Fields

The optional fields are limited to source values that may not be present:

- `RealCategory.created_at` may be absent.
- Nested subcategory `description` may be absent.
- `className` is optional on both card prop interfaces.

The top-level category description and the nested `vendor_subcategory` array are required. A consumer should not model a missing top-level description or missing subcategory array as normal unless it introduces a separate external response type.

## Validation and Invariants

The interfaces communicate shape but do not perform runtime validation. Consumers receiving untrusted JSON should validate at the API boundary before treating it as one of these interfaces.

Useful invariants include:

1. Every category has a non-empty identity field and a slug according to the consuming product's validation policy.
2. `vendor_subcategory` is an array, even when no subcategories exist.
3. Aggregate counts are numeric and represent the same filtering scope as the listing that displays them.
4. `CategoryWithStats` retains all `RealCategory` fields.
5. Legacy card inputs are adapted into the exact nested shape expected by `CategoryCardProps`.
6. Optional timestamps and nested descriptions are handled without assuming presence.

## Maintenance Considerations

Changes to these interfaces can affect frontend components, API adapters, serialized payload handling, and published consumers of the frontend core package. In particular:

- Renaming `vendor_subcategory` would be a source-contract change.
- Changing `RealCategory.id` from `number` or `Category.id` from `string` would affect identity handling and route or cache keys.
- Removing `CategoryCardProps` fields would be a backward-incompatible change for legacy cards.
- Replacing `CategoryWithStats` counts with computed values could change displayed totals.
- Making optional fields required would require all existing producers to supply them.

Prefer additive changes and explicit adapter functions when migrating from the legacy shape to the database-aligned shape. Keep source contracts and normalized view models separate so that future API changes do not leak into every presentation component.

## Summary

Types Categories provides a small but important type boundary for category data across the frontend. `RealCategory` and `CategoryWithStats` preserve the current source and aggregation model, `Category` supplies a normalized display model, and the two card prop interfaces connect those models to legacy and current UI contracts. The module has no runtime logic; its value comes from making these boundaries explicit and safe to evolve.
