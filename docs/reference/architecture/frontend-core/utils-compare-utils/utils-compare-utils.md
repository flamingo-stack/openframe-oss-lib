# Utils Compare Utils

The Utils Compare Utils module defines the pricing data contracts and the current summary operation used by comparison-oriented frontend features. It is located in the frontend utility layer and currently provides a deterministic stub rather than a vendor-aware pricing calculation.

The module has two exported interfaces and one exported function:

- `ComparisonPricing` describes one pricing range or pricing record.
- `StructuredPricingSummary` describes the normalized summary consumed by comparison views.
- `getStructuredPricingSummary` returns a fixed commercial subscription summary.

## Module Role

Utils Compare Utils provides a stable boundary between vendor comparison data and UI code. Callers can depend on the shape of a structured pricing summary even though the current implementation does not yet inspect vendor data.

```mermaid
flowchart LR
    VendorData["Vendor Or Comparison Input"] --> SummaryFunction["getStructuredPricingSummary"]
    SummaryFunction --> Summary["StructuredPricingSummary"]
    Summary --> ComparisonUI["Comparison UI"]
    Summary --> PricingPresentation["Pricing Presentation"]
```

The module does not own vendor retrieval, persistence, currency conversion, pricing rules, or presentation components. Those concerns remain outside the utility boundary.

## Source Location

The implementation is in the frontend library at:

```text
openframe-frontend-core/src/utils/compare-utils-stub.ts
```

The filename includes `stub` because the current behavior is intentionally placeholder behavior.

## Public API

### Comparison Pricing

`ComparisonPricing` represents an individual pricing entry. Every property is optional, allowing the type to represent incomplete vendor records, partially populated ranges, or records assembled from different pricing sources.

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `number` | Optional identifier for the pricing record. |
| `vendor_id` | `number` | Optional identifier of the associated vendor. |
| `min` | `number` | Lower bound of a pricing range. |
| `max` | `number` | Upper bound of a pricing range. |
| `currency` | `string` | Currency code or display currency associated with the amount. |
| `model` | `string \| null` | Pricing model, such as subscription or usage-based pricing. |
| `price` | `number \| null` | A point price when the record is not represented as a range. |
| `unit` | `string \| null` | Quantity to which the price applies, such as user or device. |
| `tier` | `string \| null` | Optional plan or pricing tier. |
| `billing_cycle` | `string \| null` | Optional billing period, such as monthly or annual. |
| `setup_cost` | `number \| null` | Optional one-time setup charge. |
| `notes` | `string \| null` | Optional explanatory text for the pricing record. |

The interface uses snake-case property names for fields that conventionally originate from persisted or API vendor data. Consumers should preserve those names when mapping records into this contract.

### Structured Pricing Summary

`StructuredPricingSummary` is the aggregate returned to consumers.

| Property | Type | Current purpose |
| --- | --- | --- |
| `ranges` | `ComparisonPricing[]` | Pricing ranges or records available for comparison. |
| `primaryModel` | `string` | The dominant pricing model represented by the summary. |
| `hasFreeTier` | `boolean` | Indicates whether a free tier is available. |
| `classification` | `string` | Broad commercial classification of the offering. |

The interface deliberately keeps `primaryModel` and `classification` as strings rather than unions. This permits additional values to be introduced without changing the contract, but it also means callers must not assume compile-time validation of supported labels.

## Summary Function

### Signature

```typescript
function getStructuredPricingSummary(_vendor: unknown): StructuredPricingSummary
```

The parameter is typed as `unknown` and named `_vendor`, which communicates that the implementation accepts an arbitrary vendor value but intentionally does not inspect it. The function is synchronous, side-effect free, and deterministic.

### Current Return Value

Every invocation returns the equivalent of the following summary:

```typescript
{
  ranges: [
    {
      min: 0,
      max: 100,
      currency: 'USD',
      model: 'per month',
      unit: 'user',
    },
  ],
  primaryModel: 'subscription',
  hasFreeTier: false,
  classification: 'commercial',
}
```

The returned range describes a USD amount from 0 through 100 per user and is labeled with the `per month` model. The summary-level model is `subscription`; the range-level `model` value is therefore a more detailed display-oriented label rather than a strict duplicate of `primaryModel`.

## Data Flow

The current data flow is intentionally short. The input crosses the function boundary but is not read. A new object is created for the result on each call.

```mermaid
flowchart TD
    Input["Vendor Input Of Any Shape"] --> Boundary["Unknown Parameter Boundary"]
    Boundary --> Ignore["Input Is Not Inspected"]
    Ignore --> FixedRange["Create Fixed USD Range"]
    FixedRange --> FixedSummary["Create Fixed Structured Summary"]
    FixedSummary --> Output["Return StructuredPricingSummary"]
```

This means that two calls with different vendor objects produce equivalent summaries:

```typescript
const first = getStructuredPricingSummary(firstVendor)
const second = getStructuredPricingSummary(secondVendor)

// first and second have the same values with the current stub.
```

## Component Interaction

The two interfaces form a producer-consumer contract around the summary function.

```mermaid
classDiagram
    class ComparisonPricing {
        +number id
        +number vendor_id
        +number min
        +number max
        +string currency
        +string model
        +number price
        +string unit
        +string tier
        +string billing_cycle
        +number setup_cost
        +string notes
    }
    class StructuredPricingSummary {
        +ComparisonPricing[] ranges
        +string primaryModel
        +boolean hasFreeTier
        +string classification
    }
    class CompareUtils {
        +getStructuredPricingSummary(vendor) StructuredPricingSummary
    }
    StructuredPricingSummary "1" o-- "many" ComparisonPricing : contains
    CompareUtils ..> StructuredPricingSummary : returns
```

The diagram shows the logical relationship. Optional and nullable fields are omitted from the class diagram where their distinction would not improve the relationship view; the TypeScript definitions remain the authoritative contract.

## Process Flow

A typical caller follows four steps:

1. Obtain or receive a vendor value.
2. Pass that value to `getStructuredPricingSummary`.
3. Read `ranges`, `primaryModel`, `hasFreeTier`, and `classification`.
4. Render or further transform the summary for a comparison experience.

```mermaid
sequenceDiagram
    participant Caller
    participant CompareUtils
    participant View
    Caller->>CompareUtils: Pass vendor value
    CompareUtils-->>Caller: Return fixed summary
    Caller->>View: Provide structured pricing summary
    View-->>Caller: Render comparison information
```

No network, storage, event, or asynchronous operation occurs inside the module.

## Architecture And Dependencies

Utils Compare Utils is a leaf-style frontend utility. Based on the provided implementation, it has no imports and no runtime dependency on another module in the module tree.

```mermaid
flowchart TD
    FrontendCore["Frontend Core Package"] --> CompareUtils["Utils Compare Utils"]
    CompareUtils --> PricingContracts["ComparisonPricing And StructuredPricingSummary"]
    CompareUtils --> SummaryOperation["getStructuredPricingSummary"]
    SummaryOperation --> ConsumerViews["Comparison Consumers"]
```

The module may be used by comparison views, vendor detail views, or other frontend code, but the provided component does not establish a concrete consumer. Such consumers should treat the returned summary as a normalized view model, not as authoritative pricing data.

## Usage Pattern

A caller can use the contract without knowing the implementation details:

```typescript
import {
  getStructuredPricingSummary,
  type StructuredPricingSummary,
} from './compare-utils-stub'

function buildPricingViewModel(vendor: unknown): StructuredPricingSummary {
  return getStructuredPricingSummary(vendor)
}
```

Because the input is `unknown`, callers do not need to cast an untrusted vendor object merely to call the function. If a future implementation begins reading vendor fields, it should introduce an explicit input type or validate the value before use rather than relying on unchecked property access.

## Behavioral Guarantees And Non-Guarantees

### Guarantees

- The function returns a `StructuredPricingSummary`-shaped object.
- `ranges` contains one pricing entry in the current implementation.
- The current range uses USD, a lower bound of 0, an upper bound of 100, and a unit of user.
- `primaryModel` is `subscription`.
- `hasFreeTier` is `false`.
- `classification` is `commercial`.
- The operation has no observable side effects.

### Non-Guarantees

- The result does not describe the supplied vendor.
- The range is not evidence of an actual vendor price.
- The function does not detect free tiers, pricing tiers, billing cycles, setup costs, or notes from input data.
- The function does not normalize currencies or compare multiple vendors.
- The function does not validate whether a pricing record is complete or internally consistent.
- The function does not perform asynchronous work or error handling for vendor retrieval.

## Extension Considerations

When replacing the stub with vendor-aware behavior, preserve the existing summary contract where possible. A production implementation will likely need to address the following concerns:

1. **Input modeling**: Replace or supplement `unknown` with a validated vendor input contract.
2. **Missing values**: Define how absent prices, empty tiers, and incomplete ranges are represented.
3. **Range semantics**: Establish whether `min` and `max` are inclusive, and how a point price relates to a range.
4. **Currency handling**: Decide whether summaries may contain multiple currencies or must be converted first.
5. **Free-tier detection**: Distinguish a zero-priced paid tier from a genuine free tier.
6. **Classification vocabulary**: Replace unconstrained strings with documented values or a validated classification strategy if the set becomes stable.
7. **Ordering**: Define the order of `ranges`, especially when records originate from multiple vendors or tiers.
8. **Compatibility**: Keep existing callers functional while introducing vendor-specific behavior.

The optional fields in `ComparisonPricing` provide room for incremental enrichment, but they do not define the business rules for comparing prices.

## Testing Guidance

Tests for the current stub should verify deterministic contract behavior rather than vendor-specific interpretation:

- Calling the function with `null`, an object, and a primitive does not throw.
- Each result contains one range.
- The range contains the expected fixed values.
- Summary flags and labels match the current stub values.
- Repeated calls return equivalent values.
- Mutating one returned summary does not implicitly become a shared module-level state in a later call.

If vendor-aware behavior is added, tests should additionally cover malformed input, missing fields, multiple currencies, free tiers, point prices, ranges, billing cycles, setup costs, and classification rules.

## Operational Summary

Utils Compare Utils is a small, dependency-free contract and stub implementation in the frontend library. Its primary value today is providing a predictable shape for pricing comparison code while the underlying vendor pricing model is still being defined. Consumers should use it for wiring and presentation scaffolding, not for financial or procurement decisions.
