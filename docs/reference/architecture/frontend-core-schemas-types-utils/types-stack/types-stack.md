# Types Stack

The Types Stack module defines the shared TypeScript contracts for building, persisting, analyzing, sharing, and rendering managed service provider (MSP) technology stacks. It is implemented in `openframe-frontend-core/src/types/stack.ts` and acts as the type boundary between stack-focused UI components, API clients, vendor and category data, and cost-analysis workflows.

The module is intentionally contract-oriented. It does not perform persistence, pricing, validation, or calculations itself. Instead, it describes the data exchanged by those layers and keeps the same identifiers—primarily category, subcategory, and vendor slugs—consistent across requests, responses, state, and presentation components.

## Module Scope

Types Stack covers five related concerns:

- **Stack ownership and identity**: `UserStack`, `MSP`, and stack metadata.
- **Vendor placement**: `StackVendor`, `StackVendorSelection`, and selection request types.
- **Lifecycle operations**: create, update, sharing, and listing contracts.
- **Financial analysis**: cost breakdowns, savings, margin improvement, and calculation options.
- **Presentation contracts**: props for category selectors, subcategory sections, margin displays, and the stack builder.

The module imports `RealCategory` from the category type family and `Vendor` plus `VendorPricing` from the vendor type family. Those imported types provide the canonical category hierarchy and vendor metadata; Types Stack adds stack-specific placement, selection, pricing, and workflow state around them.

## Architectural Position

Types Stack sits between domain data and feature UI. A typical consumer loads categories and vendors, constructs a `UserStack`, submits selection or lifecycle requests, and receives a detail response containing both the stack and derived financial analyses.

```mermaid
flowchart LR
    CategoryData["Category Data"] --> StackContracts["Types Stack Contracts"]
    VendorData["Vendor Data and Pricing"] --> StackContracts
    ApiLayer["API Client or Service"] --> StackContracts
    StackContracts --> Builder["Stack Builder UI"]
    StackContracts --> Selector["Category and Vendor Selectors"]
    StackContracts --> Analysis["Cost and Margin Views"]
    StackContracts --> Sharing["Sharing and Collaboration UI"]
```

The module is published as part of the frontend core type surface. Changes to these public contracts can affect frontend consumers and any API integration that serializes or deserializes the represented shapes.

## Domain Model

A stack belongs to a user and may be associated with an MSP. It contains vendor selections identified by category, subcategory, and vendor slugs. Each selection distinguishes the incumbent commercial tool from a possible alternative and records whether the choice came from AI, a user, a placeholder, or an unknown source.

```mermaid
classDiagram
    class UserStack {
        +string id
        +string user_id
        +string name
        +string description
        +boolean is_public
        +MSP msp
        +StackVendorSelection[] vendor_selections
    }
    class MSP {
        +string id
        +string name
        +number seat_count
        +number technician_count
        +number annual_revenue
        +string[] specialties
    }
    class StackVendorSelection {
        +string id
        +string category_slug
        +string subcategory_slug
        +string vendor_slug
        +StackVendorType vendor_type
        +SelectionSource selection_source
        +number priority
    }
    class StackVendor {
        +StackVendorType vendor_type
        +SelectionSource selection_source
        +StackPosition stack_position
        +VendorPricing pricing_for_seats
    }
    class StackCostCalculation {
        +number total_current_cost
        +number total_alternative_cost
        +number total_savings
        +number savings_percentage
        +CategoryCostBreakdown[] category_breakdowns
    }
    class MarginAnalysis {
        +number current_margin_percentage
        +number improved_margin_percentage
        +number monthly_additional_profit
        +number roi_timeframe_months
    }
    UserStack "1" o-- "0..1" MSP
    UserStack "1" o-- "many" StackVendorSelection
    StackVendorSelection ..> StackVendor : populated vendor data
    UserStack --> StackCostCalculation : detail analysis
    UserStack --> MarginAnalysis : detail analysis
```

### Selection Semantics

Two type aliases establish the core vocabulary:

- `SelectionSource` is one of `ai`, `manual`, `placeholder`, or `unknown`.
- `StackVendorType` is either `current` or `alternative`.

`current` represents the vendor the MSP uses today, while `alternative` represents a potential replacement or open-source option. The same distinction appears in selection records, selector state, filter options, and cost breakdowns.

## Core Entity Contracts

### `MSP`

`MSP` describes the organization for which a stack is being evaluated. Required fields identify the organization and its operational scale: `id`, `name`, `seat_count`, `created_at`, and `updated_at`. Technician count and annual revenue are nullable because they may be unavailable.

Additional optional fields support case-study and profile presentation, including website, industry, description, location, company size, founding year, specialties, and certifications. `company_size` is constrained to `small`, `midmarket`, `enterprise`, or `enterprise_1000+` when present.

### `UserStack`

`UserStack` is the aggregate representing a saved stack. It contains ownership through `user_id`, descriptive metadata, optional public sharing state, an optional `share_token`, an optional embedded `MSP`, and the stack's `vendor_selections`.

`is_public` and `share_token` support public sharing, while the timestamps allow clients to display recency and synchronize edits. The embedded MSP is optional so a stack can be represented without loading organization details.

### `StackVendor`

`StackVendor` extends the shared `Vendor` shape while replacing the vendor's generic selection-source field with the stack-specific `SelectionSource`. It adds the vendor's role, an optional category/subcategory position, and pricing calculated for the relevant seat count.

This type is used where a vendor is not merely catalog data but is being evaluated as part of a particular stack.

### `StackVendorSelection`

`StackVendorSelection` is the persisted relationship between a stack and a vendor. Slugs are the primary identifiers for category, subcategory, and vendor. Optional numeric IDs are available for server-side calculators when those IDs are already known.

The record can carry populated vendor data, notes, and ordering priority. `vendor_type` is required, while `selection_source` is optional for compatibility with records that predate selection provenance.

## Requests And Responses

The lifecycle contracts separate user intent from returned domain state.

```mermaid
sequenceDiagram
    participant User as User
    participant Builder as Stack Builder
    participant Client as API Client
    participant Service as Stack Service
    participant Calculator as Cost Calculator
    User->>Builder: Choose MSP and vendors
    Builder->>Client: CreateStackRequest or UpdateStackRequest
    Client->>Service: Save stack metadata
    Builder->>Client: StackVendorSelectionRequest
    Client->>Service: Add or update vendor selection
    Service->>Calculator: Calculate costs and margins
    Calculator-->>Service: StackCostCalculation and MarginAnalysis
    Service-->>Client: StackDetailResponse
    Client-->>Builder: Render saved stack and analysis
```

### Stack Lifecycle

- `CreateStackRequest` creates a stack with a required name and optional description, MSP association, and public visibility.
- `UpdateStackRequest` makes those same fields optional for partial updates.
- `AddVendorToStackRequest` adds a vendor using category, subcategory, and vendor slugs, plus vendor role, optional provenance, notes, and priority.
- `UpdateStackVendorRequest` partially updates the vendor slug, role, provenance, notes, or priority.
- `StackListResponse` wraps paginated or incrementally loaded stacks with `total_count` and `has_more`.
- `StackDetailResponse` combines one `UserStack` with its cost and margin analyses.

### MSP Lifecycle

`CreateMSPRequest` captures the required organization name and seat count, with optional icon, technician count, and annual revenue. `UpdateMSPRequest` is a partial version of that contract and is declared as `Partial<CreateMSPRequest>`.

### Sharing

`ShareStackRequest` controls public visibility and optional expiry. `StackShare` represents a persisted share, including the sharing user, an optional recipient, a token, permissions, and timestamps. Permissions are limited to `view`, `comment`, or `edit`.

### Templates

`StackTemplate` stores a reusable vendor configuration. Its vendor selections omit persistence fields that are generated when a selection is applied to a concrete stack. Public visibility, creator identity, and usage count support template discovery and reuse.

## Cost And Margin Analysis

`StackCostCalculation` compares the current vendor set with the alternative vendor set. It exposes absolute totals, savings, savings percentage, cost per seat, margin increase percentage, and monthly and annual savings. Its `category_breakdowns` provide drill-down detail.

Each `CategoryCostBreakdown` identifies the category by slug and name, compares current and alternative costs, and contains `SubcategoryCostBreakdown` records. A subcategory breakdown can include both a commercial and an open-source `StackVendor`, their costs, savings, and a `has_selection` flag.

`MarginAnalysis` translates cost changes into business outcomes: current and improved margins, margin increase, additional monthly and annual profit, and the estimated return-on-investment timeframe in months.

```mermaid
flowchart TD
    Detail["Stack Detail"] --> Cost["Stack Cost Calculation"]
    Detail --> Margin["Margin Analysis"]
    Cost --> Categories["Category Breakdowns"]
    Categories --> Subcategories["Subcategory Breakdowns"]
    Subcategories --> Current["Commercial or Current Cost"]
    Subcategories --> Alternative["Open Source or Alternative Cost"]
    Current --> Savings["Savings and Margin Inputs"]
    Alternative --> Savings
    Savings --> Margin
```

`CostCalculationOptions` controls calculation context. `seat_count` is required, while implementation costs, training costs, and MSP markup are optional modifiers. Consumers should pass the same seat count used to price `StackVendor.pricing_for_seats` and populate MSP-level calculations.

## UI Integration Contracts

The presentation interfaces describe callbacks and state without coupling the module to a specific UI framework implementation.

### Category And Subcategory Selection

`CategoryVendorSelectorProps` receives a `RealCategory`, stack ID, current selections, and seat count. It exposes callbacks for selecting a vendor, removing a vendor, and hiding or showing a category.

`SubcategoryVendorSectionProps` narrows the interaction to one category and subcategory. It can receive separate commercial and open-source selections and exposes callbacks for selecting, removing, and comparing vendors.

Both interfaces use slugs in callback arguments, preserving the module's canonical identity model.

### Analysis Presentation

`MarginIncreaseComponentProps` accepts completed cost and margin analyses plus an optional loading flag. This allows a margin component to render a pending state without changing the analysis contract.

### Stack Builder

`StackBuilderProps` coordinates the complete editing surface. It can receive an existing stack and MSP, requires the available categories, and supports editing mode. Save, share, and MSP-update callbacks accept either create or partial-update request contracts as appropriate.

```mermaid
flowchart LR
    BuilderProps["Stack Builder Props"] --> CategorySelector["Category Vendor Selector"]
    CategorySelector --> SubcategorySection["Subcategory Vendor Section"]
    SubcategorySection --> SelectionRequest["Stack Vendor Selection Request"]
    BuilderProps --> SaveRequest["Create or Update Stack Request"]
    BuilderProps --> ShareRequest["Share Stack Request"]
    BuilderProps --> MspRequest["Create or Update MSP Request"]
    SelectionRequest --> DetailResponse["Stack Detail Response"]
    SaveRequest --> DetailResponse
```

## Client-Side Selection State

`VendorSelectionState` is a nested lookup keyed by `categorySlug` and `subcategorySlug`. Each leaf can contain one `commercial` and one `opensource` selection. This shape is optimized for selector rendering and comparison rather than persistence.

The state model deliberately differs from `UserStack.vendor_selections`, which is a flat array suitable for API transport. Consumers typically normalize the flat response into `VendorSelectionState` for rendering, then convert user actions back into `StackVendorSelectionRequest` values.

```mermaid
flowchart TD
    Flat["Flat Vendor Selections"] --> Normalize["Normalize by Category and Subcategory"]
    Normalize --> State["Vendor Selection State"]
    State --> Render["Render Current and Alternative Choices"]
    Render --> Action["User Selection Action"]
    Action --> Request["Stack Vendor Selection Request"]
    Request --> Flat
```

## Filtering And Discovery

`StackVendorFilterOptions` defines optional filters for category, subcategory, vendor role, pricing model, and price range. Results can be sorted by OpenMSP score, GitHub stars, pricing, or name, in ascending or descending order.

The filter contract is intentionally independent of stack persistence. It can be used to discover candidate vendors before creating a `StackVendorSelectionRequest`.

## Identifier And Compatibility Rules

The module uses a mixed identifier strategy:

1. **Slugs are the public selection identity.** Category, subcategory, and vendor requests should use their slug fields.
2. **Numeric IDs are optional calculation helpers.** `category_id`, `subcategory_id`, and `vendor_id` exist for server-side paths that already have numeric identifiers.
3. **Persisted records use string IDs.** Stack, selection, share, template, and user identifiers are strings.
4. **Dates are serialized strings.** Timestamps such as `created_at`, `updated_at`, and `expires_at` are represented as strings at the type boundary.
5. **Optional and nullable are distinct.** An omitted field is different from an explicitly null MSP metric or profile value.

When evolving these contracts, preserve the distinction between `current` and `alternative`, and avoid replacing slugs with numeric IDs in public request types without coordinating the API and all consuming UI code.

## Typical Data Flow

A complete stack workflow follows this sequence:

1. Load `RealCategory[]` and vendor catalog data.
2. Create or load an `MSP` to establish seat count and organization context.
3. Initialize a `UserStack` or a `StackTemplate`.
4. Render categories through `CategoryVendorSelectorProps` and subcategories through `SubcategoryVendorSectionProps`.
5. Record user or AI choices as `StackVendorSelectionRequest` values.
6. Persist selections as `StackVendorSelection` records.
7. Request a detail view containing `StackCostCalculation` and `MarginAnalysis`.
8. Present savings and margin changes through `MarginIncreaseComponentProps`.
9. Share the result using `ShareStackRequest` and represent persisted collaboration with `StackShare`.

## Maintenance Guidance

- Keep stack-specific vendor semantics in this module rather than duplicating `current`/`alternative` or selection-source unions in components.
- Use `StackVendor` when pricing or stack position matters; use the shared `Vendor` type for catalog-only data.
- Treat `StackDetailResponse` as the aggregate read model and keep calculation breakdowns aligned with the selected categories and subcategories.
- Add new request fields as optional when backward-compatible partial updates are required.
- Preserve the distinction between transport shapes and UI state: flat selections are transport-friendly, while `VendorSelectionState` is rendering-friendly.
- Coordinate changes to public types with frontend consumers because this file is part of the shared frontend core type surface.

## Summary

Types Stack provides the shared vocabulary for an MSP technology-stack builder. It connects category and vendor catalogs to saved stack aggregates, selection workflows, reusable templates, collaboration, and financial analysis. Its central design choice is to use slugs for public domain identity while retaining optional numeric identifiers for internal calculation paths. The result is a stable contract that supports both API integration and rich stack-building interfaces without embedding implementation logic in the type layer.
