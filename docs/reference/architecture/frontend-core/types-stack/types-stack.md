# Types Stack

The Types Stack module defines the shared TypeScript contracts for building, comparing, managing, and sharing managed service provider technology stacks. It is implemented in `openframe-frontend-core/src/types/stack.ts` and is consumed by stack-building interfaces, vendor selectors, cost and margin views, and API integration code.

The module is a type-only boundary. It does not perform persistence, pricing, validation, or calculations itself. Instead, it describes the data exchanged among UI components, API clients, server-side cost services, and vendor and category models.

## Responsibilities

The Types Stack module provides contracts for:

- MSP identity and business context.
- User-owned stacks and their vendor selections.
- Current-versus-alternative vendor classification.
- AI-generated, manual, placeholder, and unknown selection provenance.
- Stack creation, update, sharing, and vendor-selection requests.
- Category and subcategory views used by the stack builder.
- Cost, savings, and margin analysis results.
- Stack templates, statistics, pagination, and sharing permissions.
- React component properties for stack construction and comparison.
- Filter and calculation options used by stack-related queries.

It imports `RealCategory` from the category type family and `Vendor` and `VendorPricing` from the vendor type family. Those imported models provide the canonical category and vendor shapes; this module adds stack-specific placement, selection, pricing, and workflow information around them.

## Module Boundaries

The module separates four concerns:

1. **Domain state** — `UserStack`, `MSP`, `StackVendorSelection`, and related models represent persisted or assembled stack data.
2. **Transport contracts** — request and response interfaces describe API payloads without embedding transport logic.
3. **Analysis results** — cost and margin interfaces describe calculated output returned to the UI.
4. **Presentation contracts** — selector, builder, and margin component props connect domain state to React components.

```mermaid
flowchart TD
    Inputs["MSP and User Inputs"] --> Requests["Stack Request Contracts"]
    Requests --> Services["Stack API and Calculation Services"]
    Services --> Domain["UserStack and Vendor Selection State"]
    Domain --> Analysis["Cost and Margin Analysis"]
    Domain --> Builder["Stack Builder Components"]
    Analysis --> Builder
    Categories["RealCategory Models"] --> Builder
    Vendors["Vendor and VendorPricing Models"] --> Domain
    Vendors --> Analysis
```

## Type Families

### Selection And Vendor Roles

`SelectionSource` records how a vendor entered a stack:

- `ai` means the selection was generated automatically.
- `manual` means a user selected it.
- `placeholder` represents an incomplete or provisional choice.
- `unknown` preserves an unclassified source.

`StackVendorType` distinguishes the two comparison sides:

- `current` identifies the commercial or existing vendor.
- `alternative` identifies the potential replacement or open-source option.

The persisted selection model uses `vendor_type` to retain this distinction. Cost breakdowns expose the same conceptual comparison as `commercial_vendor` and `opensource_vendor`.

`StackVendor` extends the canonical vendor model while adding stack placement and seat-based pricing. `StackVendorSelection` is the persisted association between a stack, a category, a subcategory, and a vendor. The association can contain both slug identifiers and optional numeric identifiers for server-side calculation helpers.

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
    class StackVendorSelection {
        +string id
        +string stack_id
        +string category_slug
        +string subcategory_slug
        +string vendor_slug
        +StackVendorType vendor_type
        +SelectionSource selection_source
        +Vendor vendor
        +number priority
    }
    class StackVendor {
        +StackVendorType vendor_type
        +SelectionSource selection_source
        +StackPosition stack_position
        +VendorPricing pricing_for_seats
    }
    class MSP {
        +string id
        +string name
        +number seat_count
        +number technician_count
        +number annual_revenue
        +string[] specialties
    }
    UserStack "1" o-- "0..1" MSP
    UserStack "1" o-- "many" StackVendorSelection
    StackVendorSelection ..> Vendor : references
    StackVendor ..> Vendor : extends
```

### MSP And Stack State

`MSP` captures the business context used for pricing and margin analysis. The required fields are an identifier, name, and seat count. Technician count, annual revenue, case-study metadata, and descriptive fields are optional or nullable so the same type can support both operational configuration and public case-study presentation.

`UserStack` is the aggregate root for a user-created stack. It contains:

- Ownership through `user_id`.
- Naming and description fields.
- Optional public visibility and a share token.
- Optional MSP context.
- A list of vendor selections.
- Creation and update timestamps.

The optional `is_public` and `share_token` fields allow a stack to be created privately and shared later without requiring a separate aggregate type.

### Categories And Selections

`StackCategory` combines `RealCategory` with all selections associated with that category. `StackSubcategory` provides a smaller subcategory-oriented shape containing an identifier, display name, slug, optional description, and selections.

`VendorSelectionState` is a UI-oriented index. It groups selections by category slug and subcategory slug, then separates `commercial` and `opensource` choices. This lets the builder render and update one comparison pair without repeatedly scanning the complete selection list.

```mermaid
flowchart LR
    Category["Category Slug"] --> Subcategory["Subcategory Slug"]
    Subcategory --> Commercial["Commercial Selection"]
    Subcategory --> Opensource["Open-Source Selection"]
    Commercial --> Comparison["Comparison and Cost Analysis"]
    Opensource --> Comparison
```

## Request And Response Contracts

### Stack Lifecycle Requests

`CreateStackRequest` accepts the required stack name and optional description, MSP identifier, and public visibility. `UpdateStackRequest` exposes the same fields as optional updates.

`CreateMSPRequest` requires a name and seat count and accepts icon, technician, and revenue information. `UpdateMSPRequest` is a partial form of the create request, allowing an existing MSP to be updated without sending every field.

`AddVendorToStackRequest` creates a vendor association using category, subcategory, and vendor slugs. It also accepts the vendor role, selection source, notes, and ordering priority. `UpdateStackVendorRequest` makes all association changes optional, allowing a caller to change only the vendor, role, provenance, notes, or priority.

`StackVendorSelectionRequest` is the UI-to-service selection contract. It has the same slug-based identity and role fields as an add request, plus optional numeric identifiers for cases where the server already knows database IDs.

### Sharing Requests

`ShareStackRequest` changes public visibility and can provide an expiration timestamp. `StackShare` represents a share record with:

- The stack and sharing user identifiers.
- An optional recipient user identifier for private shares.
- A share token.
- `view`, `comment`, or `edit` permissions.
- Optional expiration and creation timestamps.

An absent `shared_with_user_id` represents a public share according to the source comments.

### Collection And Detail Responses

`StackListResponse` returns a page of `UserStack` values together with `total_count` and `has_more`. `StackDetailResponse` returns one stack and its two derived analyses:

- `cost_analysis` of type `StackCostCalculation`.
- `margin_analysis` of type `MarginAnalysis`.

```mermaid
sequenceDiagram
    participant User as User
    participant Builder as Stack Builder
    participant API as Stack API
    participant Calculator as Cost Calculator

    User->>Builder: Select current and alternative vendors
    Builder->>API: Send StackVendorSelectionRequest
    API-->>Builder: Return updated UserStack
    Builder->>API: Request stack detail
    API->>Calculator: Calculate cost and margin results
    Calculator-->>API: Return StackCostCalculation and MarginAnalysis
    API-->>Builder: Return StackDetailResponse
    Builder-->>User: Render selections, savings, and margin impact
```

## Cost And Margin Analysis

### Stack Cost Calculation

`StackCostCalculation` compares the cost of the current vendor set with the alternative vendor set. It reports:

- `total_current_cost` and `total_alternative_cost`.
- Absolute and percentage savings.
- Cost per seat.
- Monthly and annual savings.
- Percentage margin increase.
- Category-level breakdowns.

`CategoryCostBreakdown` groups those values by category slug and name and contains subcategory details. `SubcategoryCostBreakdown` represents one comparison unit and can include both a commercial and an open-source `StackVendor`. It also records both calculated costs, savings, and whether a valid selection exists.

The type contracts do not define currency, rounding, or pricing formulas. Consumers must apply the calculation service's conventions consistently when producing these numeric values.

### Margin Analysis

`MarginAnalysis` translates cost changes into MSP business impact. It includes current and improved margin percentages, absolute margin increase, additional monthly and annual profit, and an estimated return-on-investment timeframe in months.

The relationship between cost and margin values is conceptual rather than computed in this file:

```mermaid
flowchart TD
    SeatCount["MSP Seat Count"] --> Pricing["Seat-Based Vendor Pricing"]
    Selections["Current and Alternative Selections"] --> Pricing
    Pricing --> Costs["Current and Alternative Costs"]
    Costs --> Savings["Savings and Savings Percentage"]
    Costs --> Margin["Improved Margin and Additional Profit"]
    Savings --> ROI["ROI Timeframe"]
    Margin --> ROI
```

`CostCalculationOptions` controls calculation inputs. `seat_count` is required; implementation costs, training costs, and MSP markup are optional modifiers.

## Stack Templates And Statistics

`StackTemplate` stores a reusable selection blueprint. Its selections omit persistence fields that are specific to an individual stack: `id`, `stack_id`, and timestamps. Templates also track creator, public visibility, usage count, category, and descriptive metadata.

`StackStats` supplies summary metrics for a stack:

- Total vendors.
- Commercial vendor count.
- Open-source vendor count.
- Number of covered categories.
- Optional estimated monthly cost.

These summary fields are suitable for cards, dashboards, and list views where the full selection graph is unnecessary.

## Component Props

### Category Vendor Selector

`CategoryVendorSelectorProps` supplies a complete category selector with:

- A `RealCategory` category model.
- The current stack identifier.
- Existing selections.
- MSP seat count for pricing display.
- Vendor selection and removal callbacks.
- A category visibility toggle callback.

The selection callback receives `StackVendorSelectionRequest`, while removal identifies the category, subcategory, and vendor role through slugs and `StackVendorType`.

### Subcategory Vendor Section

`SubcategoryVendorSectionProps` focuses on one subcategory. It receives optional commercial and open-source selections and provides callbacks for selection, removal, and comparison. Its comparison callback accepts the two enriched `StackVendor` values when available.

### Stack Builder

`StackBuilderProps` is the top-level orchestration contract. It accepts optional existing stack and MSP state, the available `RealCategory` list, and an editing flag. The builder reports:

- Save events as either create or update stack requests.
- Share events as `ShareStackRequest`.
- MSP changes as either create or update MSP requests.

This union-based callback design lets one component support both new-stack and edit flows while preserving precise payload shapes.

### Margin Increase Component

`MarginIncreaseComponentProps` combines a complete cost analysis and margin analysis and permits an optional loading state. The component can therefore render an analysis panel without knowing how the calculations were obtained.

## Filtering And Query Options

`StackVendorFilterOptions` describes vendor filtering and sorting. Filters can target category slug, subcategory slug, vendor role, pricing model, and a price range. Supported sort keys are:

- `openmsp_score`.
- `github_stars`.
- `pricing`.
- `name`.

`sort_order` accepts `asc` or `desc`. These options are deliberately independent of the response models so list and selection endpoints can evolve without changing persisted stack state.

## Data And Control Flow

A typical stack-building flow follows these stages:

1. Load categories and vendor data from the category and vendor model families.
2. Create or load an MSP context, including seat count.
3. Initialize a `UserStack` or an empty `VendorSelectionState`.
4. Select current and alternative vendors by category and subcategory slug.
5. Emit `StackVendorSelectionRequest` values from UI callbacks.
6. Persist additions or updates through the corresponding request contracts.
7. Request a detailed stack response.
8. Render category breakdowns, savings, margin impact, and sharing controls.

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> Configuring: CreateStackRequest
    Configuring --> Configuring: Add or update vendor selection
    Configuring --> Analyzing: Request detail analysis
    Analyzing --> Configuring: Receive cost and margin results
    Configuring --> Shared: ShareStackRequest
    Shared --> Configuring: Edit shared stack
    Configuring --> Saved: UpdateStackRequest
    Saved --> Configuring: Change selection
    Saved --> [*]
```

## Invariants And Consumer Guidance

The source types imply several invariants that consumers should preserve:

- Slugs are the primary cross-layer identifiers for categories, subcategories, and vendors.
- Numeric category, subcategory, and vendor identifiers are optional helper fields, not replacements for slugs.
- Every selection has a vendor role, allowing current and alternative choices to coexist for the same subcategory.
- `selection_source` should be retained when selections are copied, persisted, or displayed so AI-generated and manual choices remain distinguishable.
- Cost and margin numbers should be treated as a coherent calculation result; consumers should not mix fields from separate calculation runs.
- Optional and nullable MSP fields must be handled explicitly in forms and public case-study views.
- A public stack may have a share token, while a private stack may not; access control belongs to the service layer.
- Callback implementations should use the slug values supplied by the selection request rather than reconstructing identifiers from display names.

## Export Inventory

The file exports the following principal models and contracts:

- Selection aliases: `SelectionSource`, `StackVendorType`, and `VendorSelectionState`.
- Domain models: `MSP`, `StackVendor`, `UserStack`, `StackVendorSelection`, `StackCategory`, and `StackSubcategory`.
- Analysis models: `StackStats`, `StackCostCalculation`, `CategoryCostBreakdown`, `SubcategoryCostBreakdown`, and `MarginAnalysis`.
- Collaboration models: `StackShare` and `StackTemplate`.
- Lifecycle requests: `CreateStackRequest`, `UpdateStackRequest`, `AddVendorToStackRequest`, `UpdateStackVendorRequest`, `CreateMSPRequest`, `UpdateMSPRequest`, `StackVendorSelectionRequest`, and `ShareStackRequest`.
- Responses: `StackListResponse` and `StackDetailResponse`.
- Component props: `CategoryVendorSelectorProps`, `SubcategoryVendorSectionProps`, `MarginIncreaseComponentProps`, and `StackBuilderProps`.
- Options: `CostCalculationOptions` and `StackVendorFilterOptions`.

Together, these exports form the shared type boundary for the frontend stack experience: domain state enters through request contracts, is organized by category and vendor role, and leaves the service boundary as a stack plus explainable cost and margin analysis.
