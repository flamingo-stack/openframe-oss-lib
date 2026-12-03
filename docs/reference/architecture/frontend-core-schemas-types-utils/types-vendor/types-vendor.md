# Types Vendor

The Types Vendor module defines the frontend contracts for vendor catalog data, vendor evaluation, feature comparison, and stack-building workflows. It is implemented in `openframe-frontend-core/src/types/vendor.ts` and is published as part of the `@flamingo-stack/openframe-frontend-core` package.

The module separates normalized vendor records from display-oriented comparison structures. It also models optional relationships to media, pricing, GitHub metrics, classifications, categories, subcategories, and feature values. These contracts allow API responses, client-side state, comparison views, and stack-building flows to share a consistent vocabulary without coupling the UI to a single response shape.

Source: [vendor.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/vendor.ts)

## Module Scope

Types Vendor covers four related concerns:

- **Vendor identity and metadata**: `Vendor`, `VendorSearchResult`, and `VendorSubcategory`.
- **Enrichment and relationships**: `VendorMedia`, `VendorPricing`, `VendorGithub`, and `VendorClassification`.
- **Feature comparison**: feature definitions, vendor feature values, category trees, and related-feature results.
- **Selection state**: the optional `selection_source` field used by stack-building interfaces to distinguish AI-selected vendors from manually selected vendors.

The module is type-only. It does not fetch data, validate payloads at runtime, transform records, or persist vendor information.

## Architecture Overview

The module acts as a shared contract layer between vendor-oriented data sources and frontend consumers. Normalized records are suitable for API and persistence boundaries, while derived map structures support efficient rendering and comparison.

```mermaid
flowchart LR
    DataSource["Vendor API or persistence"] --> VendorContract["Vendor contracts"]
    VendorContract --> Catalog["Catalog and search views"]
    VendorContract --> Detail["Vendor detail views"]
    VendorContract --> Compare["Comparison views"]
    VendorContract --> Stack["Stack-building flows"]
    FeatureContract["Feature and category contracts"] --> Compare
    FeatureContract --> Stack
    Classification["Vendor classification value"] --> ClassificationContract["VendorClassification"]
```

## Core Vendor Model

### Vendor

`Vendor` is the complete normalized vendor representation. It contains identity fields, descriptive content, timestamps, authorship metadata, scoring fields, and optional relationships:

- `id`, `title`, and `slug` identify the vendor.
- `description` and `about` provide short and long-form content and may be `null`.
- `openmsp_impact_score` and `openmsp_score` hold optional numeric evaluations.
- `created_at`, `updated_at`, and `last_updated` describe record lifecycle state.
- `created_by` and `updated_by` identify the actors responsible for changes and may be `null`.
- `vendor_media` is required and contains zero or more media items.
- `vendor_subcategories`, `vendor_pricing`, `vendor_github`, and `vendor_classification` represent optional normalized relationships.
- `selection_source` is an optional client-side field with the values `ai` or `manual`.

`selection_source` is intentionally not part of the core vendors table. It communicates how a vendor entered a client-side stack-building collection and should not be treated as durable vendor metadata.

### VendorSearchResult

`VendorSearchResult` is a compact search and comparison record. It contains `id`, `title`, `slug`, nullable `description`, and optional `vendor_media`. Consumers can use it where a full `Vendor` relationship graph would be unnecessary.

### VendorForComparison

`VendorForComparison` is an alias of `Vendor`. The alias preserves compatibility for consumers that use comparison-specific terminology while ensuring comparison views receive the complete vendor model.

## Vendor Enrichment Contracts

### VendorMedia

`VendorMedia` represents a visual or audiovisual asset associated with a vendor:

- `media_type` is one of `logo`, `image`, or `video`.
- `media_url` contains the asset location.

A vendor always exposes `vendor_media` as an array, while search results expose media optionally because compact responses may omit enrichment.

### VendorPricing

`VendorPricing` represents a pricing record associated with a vendor. It includes its own `id`, the parent `vendor_id`, an optional `model`, an optional `price`, and creation and update timestamps. Both `model` and `price` are strings because pricing may be formatted text rather than a single numeric amount.

### VendorGithub

`VendorGithub` captures repository-oriented signals for a vendor, including optional values for stars, forks, commits, license, last commit time, and an aggregate `github_score`. The record is linked to its vendor through `vendor_id` and has independent lifecycle timestamps.

### VendorClassification

`VendorClassification` links a vendor to a `VendorClassificationValue`. In the current dependency contract, `VendorClassificationValue` is a string. The classification record also includes `vendor_id`, a numeric identifier, and lifecycle timestamps.

The classification value is imported from the vendor-classification utility contract rather than redefined in this file. This keeps classification labels centralized for related UI helpers.

### VendorSubcategory

`VendorSubcategory` identifies a normalized subcategory with `id`, `name`, and `slug`. Its `vendor_category` relation is optional and nullable, and contains the parent category's `id`, `name`, and `slug` when available.

Within `Vendor`, the `vendor_subcategories` relation is represented as an array of link records. Each link contains `subcategory_id` and may include a `vendor_subcategory` object or `null`.

## Feature Model

The feature contracts describe both the definition of a capability and the value of that capability for a particular vendor.

### SubcategoryFeature

`SubcategoryFeature` defines a feature under a subcategory. It includes:

- A string `id` and numeric `subcategory_id`.
- `name` and nullable `description`.
- `importance`, constrained to `Critical`, `Important`, or `Nice-to-have`.
- `display_order`, which determines presentation order.

### VendorFeatureValue

`VendorFeatureValue` stores a vendor's value for a feature. It includes the vendor and subcategory identifiers, a boolean `feature_value`, optional display text, optional notes, and an optional embedded `feature` definition.

### EnhancedVendorFeature

`EnhancedVendorFeature` is a display-ready form of a vendor feature. It combines feature definition fields with the vendor's boolean value, display text, and notes. Its `subcategory_id` is nullable because a presentation result may not retain a complete category relationship.

### DetailedVendorFeature

`DetailedVendorFeature` is a flattened feature record for detailed views. It contains both numeric database-style identifiers and presentation fields:

- `featureId`, `vendorId`, and `subcategoryId` identify the relationships.
- `name`, `description`, `importance`, and `displayOrder` describe the feature.
- `featureValue`, `displayValue`, and `notes` describe the vendor's response.
- `subcategoryName`, `categoryId`, and `categoryName` provide breadcrumb context.

This shape avoids requiring a consumer to traverse nested category and subcategory objects while rendering a detailed feature row.

## Comparison Contracts

### RelatedVendorFeature

`RelatedVendorFeature` explains how a feature compares across vendors. It identifies the feature, describes its importance, reports whether the current vendor has it, and separates matching vendors into `vendorsWithFeature` and `vendorsWithoutFeature`. `comparisonType` classifies the result as an `advantage`, `disadvantage`, or `neutral` outcome. `displayValue` carries human-readable feature content when the boolean value alone is insufficient.

### RelatedFeature

`RelatedFeature` represents a feature found across other vendors. It includes the feature definition, a list of matching `VendorSearchResult` records, optional display text, and optional notes.

## Category And Feature Indexes

The module includes nested dictionary types for comparison and matrix views. These are indexed structures rather than normalized API entities.

### CategoryWithFeatures

`CategoryWithFeatures` is keyed by numeric category ID. Each category entry contains its identity and a subcategory map keyed by numeric subcategory ID.

### SubcategoryWithFeatures

`SubcategoryWithFeatures` contains a subcategory identity and a feature map keyed by feature ID. The feature ID is a string to match the identifiers used by `SubcategoryFeature` and related feature records.

### FeatureWithVendors

`FeatureWithVendors` contains feature metadata and a vendor map keyed by numeric vendor ID. Each vendor entry contains a `VendorFeatureData` value.

### VendorFeatureData

`VendorFeatureData` is the smallest vendor-feature presentation value. It contains the boolean `feature_value`, nullable `display_value`, and nullable `notes`.

The resulting hierarchy can be represented as follows:

```mermaid
flowchart TD
    Category["CategoryWithFeatures"] --> Subcategory["SubcategoryWithFeatures"]
    Subcategory --> Feature["FeatureWithVendors"]
    Feature --> VendorData["VendorFeatureData"]
    VendorData --> Value["feature_value, display_value, notes"]
```

## Pros And Cons Contracts

`ProsConsItem` contains a numeric `id` and a textual `description`. `VendorProsCons` groups these items into `pros` and `cons` arrays.

These types are intentionally independent of `Vendor`: a consumer can load or render an evaluation summary without modifying the normalized vendor record.

## Data Flow

A typical vendor comparison flow uses the contracts in stages. Search results provide a compact candidate set, a full vendor record supplies normalized enrichment, and feature contracts provide the comparison matrix.

```mermaid
sequenceDiagram
    participant Search as Catalog Search
    participant View as Vendor View
    participant Features as Feature Service
    participant Compare as Comparison UI
    Search->>View: Return VendorSearchResult records
    View->>View: Select a vendor by id or slug
    View->>Features: Load feature and category data
    Features-->>View: Return feature values and definitions
    View->>Compare: Build RelatedVendorFeature records
    Compare-->>View: Render advantages, disadvantages, and neutral results
```

## Selection And Stack-Building Flow

The optional `selection_source` field carries workflow provenance after a selection has been made. It should be added or updated by stack-building logic and should not be inferred from vendor metadata.

```mermaid
flowchart TD
    Candidate["Vendor candidate"] --> Decision{{"Selection path?"}}
    Decision -->|"AI"| AiSelection["Set selection_source to ai"]
    Decision -->|"Manual"| ManualSelection["Set selection_source to manual"]
    AiSelection --> StackState["Store vendor in client-side stack state"]
    ManualSelection --> StackState
    StackState --> Comparison["Use Vendor in comparison or review"]
```

## Nullability And Optionality

Consumers should preserve the distinction between absent, empty, and explicitly null values:

- `vendor_media` on `Vendor` is always present as an array; an empty array means no media is attached.
- `vendor_media` on `VendorSearchResult` is optional because compact results may omit it.
- Relationship collections such as `vendor_pricing` and `vendor_classification` are optional, while `vendor_subcategories` may also be explicitly `null`.
- Scalar descriptive, scoring, pricing, GitHub, and authorship fields use `null` where the value is known to be unavailable.
- Nested `vendor_category`, `vendor_subcategory`, and `feature` relationships may be absent or explicitly `null`.

Frontend code should avoid treating an omitted relationship as equivalent to a confirmed empty relationship unless the consuming API contract guarantees that behavior.

## Type Relationships

```mermaid
classDiagram
    class Vendor {
        +number id
        +string title
        +string slug
        +string description
        +VendorMedia[] vendor_media
        +VendorPricing[] vendor_pricing
        +VendorGithub vendor_github
        +VendorClassification[] vendor_classification
        +VendorSubcategory[] vendor_subcategories
        +string selection_source
    }
    class VendorMedia {
        +string media_type
        +string media_url
    }
    class VendorPricing {
        +number vendor_id
        +string model
        +string price
    }
    class VendorGithub {
        +number vendor_id
        +number github_stars
        +number github_forks
        +number github_score
    }
    class VendorClassification {
        +number vendor_id
        +string classification
    }
    class VendorSubcategory {
        +number id
        +string name
        +string slug
    }
    Vendor "1" --> "0..*" VendorMedia
    Vendor "1" --> "0..*" VendorPricing
    Vendor "1" --> "0..1" VendorGithub
    Vendor "1" --> "0..*" VendorClassification
    Vendor "1" --> "0..*" VendorSubcategory
```

## Consumer Guidance

- Use `VendorSearchResult` for lists, autocomplete results, and lightweight comparison candidates.
- Use `Vendor` when rendering detail pages or when relationship data is required.
- Use `VendorForComparison` when an existing consumer expects comparison terminology; it has the same shape as `Vendor`.
- Use `DetailedVendorFeature` for flattened feature tables and `CategoryWithFeatures` for hierarchical feature matrices.
- Preserve the constrained importance values when sorting, filtering, or displaying feature priority.
- Treat `selection_source` as workflow metadata, not as a persisted vendor classification.
- Keep numeric identifiers and string feature identifiers distinct; the source contracts intentionally use both forms.
- Handle nullable strings and optional relationship properties before rendering or deriving display values.

## Boundaries And Non-Responsibilities

Types Vendor does not define:

- API endpoints or request functions.
- Runtime schema parsing or validation.
- Vendor-link models such as website, repository, or other-link associations.
- Vendor classification labels beyond the imported string-based classification value.
- Pricing calculations, scoring algorithms, or comparison decisions.
- Database models or persistence behavior.

Those concerns should remain in their respective service, utility, or data-access contracts while using these types at the shared frontend boundary.
