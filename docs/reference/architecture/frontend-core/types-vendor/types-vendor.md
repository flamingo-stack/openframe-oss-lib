# Types Vendor

The Types Vendor module defines the TypeScript contracts used to represent vendors, their normalized relationships, pricing and repository metadata, classification, media, subcategories, and feature comparisons in OpenFrame Frontend Core. It is a data-modeling module rather than a runtime service: its interfaces and type aliases provide compile-time agreement between API responses, state-management code, comparison views, stack-building flows, and vendor-focused UI components.

The module is implemented in `openframe-frontend-core/src/types/vendor.ts`. Its core component set includes `Vendor`, `VendorMedia`, `VendorPricing`, `VendorGithub`, `VendorClassification`, `VendorSubcategory`, and `DetailedVendorFeature`. The same file also defines supporting search, comparison, pros-and-cons, and feature-aggregation types used by those contracts.

## Purpose And Scope

Types Vendor has four primary responsibilities:

- Describe the normalized vendor record and its optional related records.
- Model vendor discovery and comparison results without requiring every vendor relation to be loaded.
- Represent feature values at several levels of detail, from a single vendor value to a category-indexed comparison structure.
- Preserve UI-specific metadata, such as whether a vendor was selected by AI or manually, without treating that metadata as a persisted vendor-table field.

The module does not fetch data, validate payloads at runtime, calculate scores, or render components. Consumers are responsible for transport, validation, persistence, and presentation behavior.

## Module Architecture

The module is organized around a normalized vendor aggregate and a separate feature-comparison model. Vendor relations remain optional where an API endpoint may return a partial projection, while required collections are used where the UI expects a stable list.

```mermaid
flowchart TD
    VendorAggregate["Vendor Aggregate"] --> VendorIdentity["Identity And Description"]
    VendorAggregate --> VendorRelations["Normalized Relations"]
    VendorRelations --> Media["Vendor Media"]
    VendorRelations --> Pricing["Vendor Pricing"]
    VendorRelations --> Github["Vendor GitHub"]
    VendorRelations --> Classification["Vendor Classification"]
    VendorRelations --> Subcategories["Vendor Subcategories"]
    VendorAggregate --> Selection["Selection Source"]
    FeatureModel["Feature Comparison Model"] --> FeatureDefinition["Feature Definition"]
    FeatureModel --> FeatureValue["Vendor Feature Value"]
    FeatureModel --> DetailedFeature["Detailed Vendor Feature"]
    FeatureModel --> Aggregation["Category And Subcategory Aggregation"]
```

### Core Type Groups

| Group | Main Types | Role |
| --- | --- | --- |
| Vendor identity | `Vendor`, `VendorSearchResult` | Full records and lightweight discovery results |
| Vendor relations | `VendorMedia`, `VendorPricing`, `VendorGithub`, `VendorClassification`, `VendorSubcategory` | Normalized related data |
| Vendor selection | `Vendor.selection_source` | UI provenance for stack-building choices |
| Comparison support | `VendorForComparison`, `VendorProsCons`, `RelatedVendorFeature`, `RelatedFeature` | Comparison views and explanatory content |
| Feature definitions | `SubcategoryFeature`, `VendorFeatureValue`, `EnhancedVendorFeature`, `DetailedVendorFeature` | Feature metadata and vendor-specific values |
| Feature aggregation | `CategoryWithFeatures`, `SubcategoryWithFeatures`, `FeatureWithVendors`, `VendorFeatureData` | Grouped comparison data for rendering matrices |

## Vendor Aggregate

### Vendor

`Vendor` is the canonical normalized vendor model. It contains identity, descriptive content, scoring metadata, audit timestamps, and optional relations.

Required identity and lifecycle fields are:

- `id`: Numeric vendor identifier.
- `title`: Human-readable vendor name.
- `slug`: URL-safe or lookup-oriented identifier.
- `description`: Short description, nullable.
- `about`: Longer descriptive content, nullable.
- `created_at`, `updated_at`, and `last_updated`: Lifecycle timestamps represented as strings.
- `created_by` and `updated_by`: Optional creator and updater identifiers.

Scoring fields are nullable because a vendor can exist before scoring has been calculated or returned:

- `openmsp_impact_score`
- `openmsp_score`

The normalized relation fields are:

- `vendor_subcategories`: Optional nullable collection of join records. Each record has a `subcategory_id` and may include a nullable `VendorSubcategory` projection.
- `vendor_media`: Required array of `VendorMedia` entries.
- `vendor_pricing`: Optional array of `VendorPricing` entries.
- `vendor_github`: Optional nullable `VendorGithub` record.
- `vendor_classification`: Optional array of `VendorClassification` entries.

The distinction between optional and nullable is significant. An omitted property generally means a projection did not request or include the relation, while an explicit `null` represents an absent relation in a response that models the field.

### Selection Source

`selection_source` is an optional literal union with the values `ai` and `manual`. It records how a vendor entered a client-side stack-building flow. The source comment explicitly identifies this as propagated UI metadata rather than a field stored in the core vendors table.

Consumers should therefore avoid sending `selection_source` as though it were a persisted vendor attribute unless the receiving API explicitly supports it.

### VendorForComparison

`VendorForComparison` is an alias of `Vendor`. It preserves compatibility for existing comparison-oriented code while making the full normalized `Vendor` shape the source of truth.

Because this is an alias rather than a narrower interface, comparison code must tolerate the same optional relations and nullable values as general vendor consumers.

## Vendor Relations

### VendorMedia

`VendorMedia` describes an image or video asset associated with a vendor:

- `media_type`: The literal value `logo`, `image`, or `video`.
- `media_url`: The URL or address used to retrieve the asset.

The type intentionally does not distinguish dimensions, alt text, ordering, or upload metadata. Those concerns belong to the consuming media or presentation layer.

### VendorPricing

`VendorPricing` represents a normalized pricing row:

- `id` and `vendor_id` identify the row and its vendor.
- `model` identifies the pricing model and may be `null`.
- `price` contains the display or source price as a string and may be `null`.
- `created_at` and `updated_at` carry row lifecycle timestamps.

`price` is intentionally not numeric. Consumers should not assume a currency, unit, precision, or parseability without an additional domain rule.

### VendorGithub

`VendorGithub` stores repository and activity indicators related to a vendor. GitHub values are nullable because a vendor may not have repository data or an endpoint may return only part of the record.

The available indicators are `github_stars`, `github_forks`, `github_commits`, `github_score`, `github_license`, and `github_last_commit`, together with numeric identifiers and lifecycle timestamps. `github_last_commit` is a string rather than a date object, matching the rest of the transport-facing model.

### VendorClassification

`VendorClassification` associates a vendor with a `VendorClassificationValue` imported from the vendor-classification utility module. The imported value is the classification vocabulary; this module adds the normalized relation identifier, `vendor_id`, and lifecycle timestamps.

The classification value should be treated as a domain-controlled union rather than an arbitrary string. Classification labels and icons are handled outside this module by vendor-classification utilities.

### VendorSubcategory

`VendorSubcategory` identifies a subcategory with an `id`, `name`, and `slug`. Its optional `vendor_category` projection contains the parent category's `id`, `name`, and `slug`.

Within `Vendor`, this type is reached through a join-shaped object containing `subcategory_id` and an optional nested `vendor_subcategory`. This design supports both a minimal join response and an expanded response suitable for display.

## Lightweight Discovery And Comparison Types

### VendorSearchResult

`VendorSearchResult` is a compact vendor projection for search, related-vendor lists, and comparison navigation. It includes `id`, `title`, `slug`, nullable `description`, and an optional `vendor_media` array.

Unlike `Vendor`, it does not carry scoring, audit fields, pricing, GitHub data, classification, or feature relations. Consumers should use it when a list only needs identity and basic presentation data.

### VendorProsCons And ProsConsItem

`ProsConsItem` contains an `id` and a textual `description`. `VendorProsCons` groups these items into `pros` and `cons` arrays.

These types describe explanatory comparison content but do not attach the content directly to `Vendor`. A consumer can associate the structure with a vendor through the surrounding view model or request context.

### RelatedVendorFeature

`RelatedVendorFeature` explains how a feature compares across vendors. It includes:

- Feature identity and descriptive metadata.
- The feature's importance level.
- Whether the current vendor has the feature.
- Lists of vendors with and without the feature.
- A `comparisonType` of `advantage`, `disadvantage`, or `neutral`.
- An optional display value.

This type is optimized for an explanatory comparison view rather than normalized storage.

### RelatedFeature

`RelatedFeature` is a related-feature projection containing feature identity, importance, participating vendors, a display value, and notes. It is useful when the UI needs to explain a feature discovered through other vendors without constructing the full category aggregation.

## Feature Model

The feature model separates reusable feature definitions from the value a specific vendor supplies. This allows the same feature to be shown across categories, subcategories, and multiple vendors.

```mermaid
flowchart LR
    Category["Category"] --> Subcategory["Subcategory"]
    Subcategory --> Definition["Subcategory Feature"]
    Definition --> Value["Vendor Feature Value"]
    Value --> Vendor["Vendor"]
    Definition --> Enhanced["Enhanced Vendor Feature"]
    Definition --> Detailed["Detailed Vendor Feature"]
    Value --> Matrix["Feature With Vendors"]
    Matrix --> VendorData["Vendor Feature Data"]
```

### SubcategoryFeature

`SubcategoryFeature` defines a feature in a subcategory:

- `id`: String feature identifier.
- `subcategory_id`: Numeric parent subcategory identifier.
- `name` and nullable `description`.
- `importance`: `Critical`, `Important`, or `Nice-to-have`.
- `display_order`: Ordering value for presentation.

The importance union is shared conceptually by the other feature projections and should be rendered consistently across comparison surfaces.

### VendorFeatureValue

`VendorFeatureValue` records a vendor's value for a feature. It includes string identifiers for `id` and `subcategory_id`, a numeric `vendor_id`, a boolean `feature_value`, optional human-readable `display_value`, and optional `notes`.

The optional `feature` property can embed the corresponding `SubcategoryFeature`, allowing consumers to work with either a value-only response or a value joined to its definition.

### EnhancedVendorFeature

`EnhancedVendorFeature` is a presentation-ready flattened feature value. It combines feature name, description, importance, ordering, an optional numeric `subcategory_id`, and the vendor's value, display value, and notes.

It differs from `VendorFeatureValue` by flattening feature-definition fields into the same object and by using a numeric-or-null subcategory identifier for display-oriented data.

### DetailedVendorFeature

`DetailedVendorFeature` is the most explicit feature projection. It uses camelCase fields and includes both feature and hierarchy metadata:

- `id`, `featureId`, and `vendorId` identify the record, feature, and vendor.
- `featureValue`, `displayValue`, and `notes` describe the vendor's value.
- `name`, `description`, `importance`, and `displayOrder` describe the feature.
- `subcategoryId` and `subcategoryName` identify the subcategory.
- `categoryId` and `categoryName` identify the parent category.

This shape is appropriate when a consumer needs to render a detailed feature list without performing additional category or subcategory lookups.

## Comparison Aggregation

The aggregation types model a nested lookup structure rather than a list. Numeric keys identify categories, subcategories, and vendors, while string feature identifiers identify feature definitions.

```mermaid
flowchart TD
    Categories["Category With Features"] --> CategoryEntry["Category Entry"]
    CategoryEntry --> Subcategories["Subcategories By ID"]
    Subcategories --> SubcategoryEntry["Subcategory With Features"]
    SubcategoryEntry --> Features["Features By ID"]
    Features --> FeatureEntry["Feature With Vendors"]
    FeatureEntry --> Vendors["Vendors By ID"]
    Vendors --> FeatureData["Vendor Feature Data"]
```

### CategoryWithFeatures

`CategoryWithFeatures` is an object keyed by numeric category IDs. Each value contains the category's `id`, `name`, and a `subcategories` object keyed by numeric subcategory IDs.

### SubcategoryWithFeatures

`SubcategoryWithFeatures` contains a subcategory `id`, `name`, and a `features` object keyed by string feature IDs.

### FeatureWithVendors

`FeatureWithVendors` contains feature metadata and a `vendors` object keyed by numeric vendor IDs. It preserves the feature's `display_order` and importance alongside the vendor-specific values.

### VendorFeatureData

`VendorFeatureData` is the smallest vendor-feature projection. It contains the boolean `feature_value`, nullable `display_value`, and nullable `notes`.

This shape is useful in a comparison matrix because the surrounding category, subcategory, feature, and vendor keys already carry the identifying context.

## Data Flow

A typical vendor comparison flow combines a lightweight discovery projection with progressively richer normalized and feature data.

```mermaid
sequenceDiagram
    participant View as Comparison View
    participant Search as Vendor Search Data
    participant Detail as Vendor Detail Data
    participant Features as Feature Comparison Data
    View->>Search: Request vendor candidates
    Search-->>View: Return VendorSearchResult entries
    View->>Detail: Load selected vendor projections
    Detail-->>View: Return Vendor with normalized relations
    View->>Features: Load category and feature values
    Features-->>View: Return CategoryWithFeatures or detailed features
    View->>View: Render scores, relations, and comparison explanations
```

The types support partial loading at each step:

1. Search results can populate a candidate list without loading every relation.
2. A selected vendor can be represented by `Vendor`, with related records included only when available.
3. Feature values can be rendered from a flat `DetailedVendorFeature` list or from the nested aggregation model.
4. Related-vendor explanations can use `RelatedVendorFeature` and `RelatedFeature` without mutating the canonical vendor record.

## Type Relationships And Boundaries

The main relationships are structural rather than behavioral:

- `Vendor` owns or references normalized relation projections.
- `VendorSubcategory` may include a parent category projection.
- `VendorFeatureValue` may include a `SubcategoryFeature` definition.
- `EnhancedVendorFeature` and `DetailedVendorFeature` flatten related feature data for presentation.
- `CategoryWithFeatures` and its child types organize the same conceptual data as nested lookup maps.
- `VendorForComparison` preserves a comparison-oriented name while using the `Vendor` contract.
- `VendorSearchResult` intentionally remains smaller than `Vendor`.

The module does not define a single required API envelope. An API client or service layer must decide whether these types are returned directly, nested under a response object, or transformed into another view model.

## Naming And Serialization Conventions

The types preserve the naming conventions of their source payloads:

- Normalized vendor and relation records use snake_case fields such as `created_at`, `vendor_id`, and `feature_value`.
- Detailed feature projections use camelCase fields such as `featureId`, `vendorId`, and `displayValue`.
- Literal unions constrain media kinds, selection provenance, feature importance, and comparison outcomes.
- Timestamps remain strings and are not converted into JavaScript `Date` values by the type definitions.
- Nullable fields use `null` where the source may explicitly represent missing data, while optional properties represent omitted projections or optional UI metadata.

Consumers should preserve these conventions at transport boundaries and perform explicit mapping when converting between normalized API records and presentation models.

## Consumer Guidance

When adding or changing a consumer:

- Use `VendorSearchResult` for list and search surfaces that do not need full vendor relations.
- Use `Vendor` for detail and stack-building contexts that need normalized data.
- Check optional and nullable relation fields before rendering related content.
- Treat `vendor_media` as an array even when it is empty; do not infer that the first entry is always a logo without checking `media_type`.
- Treat pricing strings as display-oriented values unless a separate currency and parsing contract exists.
- Keep `selection_source` client-side unless the receiving contract explicitly accepts it.
- Use `DetailedVendorFeature` when hierarchy labels are needed immediately, and use `CategoryWithFeatures` when rendering a reusable comparison matrix.
- Handle all members of every literal union so future additions do not silently render as an invalid state.

## Maintenance Considerations

Changes to these contracts can affect frontend components, hooks, API adapters, comparison flows, stack-building state, and any package consumer importing the frontend core artifact. In particular:

- Renaming a field can break serialized API mapping and UI access simultaneously.
- Changing an optional field to required can invalidate partial projections.
- Changing a nullable field to non-nullable can make existing empty or incomplete records unsafe.
- Adding a literal-union member requires auditing switch statements, badges, filters, and labels.
- Altering identifier types requires coordinated changes to lookup maps and API adapters.
- Removing `VendorForComparison` would be a compatibility break even though it is only an alias.

The safest extension strategy is to preserve existing fields, add new optional fields for new projections, and keep persisted vendor data separate from client-only metadata such as `selection_source`.

## Summary

Types Vendor is the shared type vocabulary for vendor discovery, detail views, stack selection, normalized vendor relations, and feature comparison. Its central `Vendor` model is intentionally compatible with partial relation loading, while its feature types provide both flattened detail projections and nested lookup structures for comparison-oriented interfaces. The module contains no runtime behavior; its value comes from making data boundaries explicit and consistent across OpenFrame Frontend Core consumers.
