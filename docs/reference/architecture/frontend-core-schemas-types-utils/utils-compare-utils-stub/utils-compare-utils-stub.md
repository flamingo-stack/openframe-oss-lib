# Utils Compare Utils Stub

The **Utils Compare Utils Stub** module defines the pricing data contract used by comparison-oriented frontend features and provides a deterministic placeholder summary generator. It is intentionally minimal: the summary function accepts a vendor value but does not inspect it, query services, or perform pricing calculations.

The module currently contains two exported interfaces and one exported function:

- `ComparisonPricing` describes an individual pricing range or pricing entry.
- `StructuredPricingSummary` describes the normalized summary returned to callers.
- `getStructuredPricingSummary` returns a fixed commercial subscription summary for every input.

## Module Role

The Utils Compare Utils Stub module belongs to the frontend schemas, types, and utilities portion of the OpenFrame OSS Library. It is a TypeScript contract-and-placeholder module rather than a runtime integration with a pricing provider.

Its current responsibilities are deliberately limited to:

1. Defining a flexible representation for pricing records.
2. Defining the shape of a structured pricing summary.
3. Supplying stable placeholder data while a real comparison implementation is unavailable.

The module has no imports and no observable dependencies in the provided implementation.

## Architecture Overview

The module separates the data contract from the summary result. A caller can provide any vendor-shaped value, but the stub does not derive output from that value.

```mermaid
flowchart LR
    Caller["Frontend Caller"] --> SummaryFunction["getStructuredPricingSummary"]
    SummaryFunction --> Summary["StructuredPricingSummary"]
    Summary --> Ranges["ComparisonPricing[]"]
    SummaryFunction -.-> Ignored["Vendor Input Not Read"]
```

### Component Responsibilities

| Component | Kind | Responsibility |
| --- | --- | --- |
| `ComparisonPricing` | Interface | Represents optional pricing attributes such as ranges, currency, model, unit, tier, billing cycle, setup cost, and notes. |
| `StructuredPricingSummary` | Interface | Groups pricing ranges with a primary model, free-tier flag, and commercial classification. |
| `getStructuredPricingSummary` | Function | Returns the fixed placeholder summary and intentionally ignores its vendor argument. |

## Data Model

### Comparison Pricing

`ComparisonPricing` is designed to accommodate both range-based and itemized pricing. Every property is optional, which allows callers to represent incomplete vendor data without constructing a fully populated record.

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `number` | Optional identifier for a pricing entry. |
| `vendor_id` | `number` | Optional vendor identifier associated with the entry. |
| `min` | `number` | Lower bound of a price range. |
| `max` | `number` | Upper bound of a price range. |
| `currency` | `string` | Currency code or display currency. |
| `model` | `string \| null` | Pricing model, such as a subscription or usage model. |
| `price` | `number \| null` | Exact price when the entry is not represented as a range. |
| `unit` | `string \| null` | Unit to which the price applies. |
| `tier` | `string \| null` | Pricing tier or plan level. |
| `billing_cycle` | `string \| null` | Billing cadence, such as monthly or annually. |
| `setup_cost` | `number \| null` | One-time setup charge. |
| `notes` | `string \| null` | Additional pricing context. |

The combination of optional properties supports several possible source formats, but the stub itself only emits `min`, `max`, `currency`, `model`, and `unit` in its fixed range.

### Structured Pricing Summary

`StructuredPricingSummary` is the normalized result consumed by comparison UI or future pricing logic:

- `ranges` contains zero or more `ComparisonPricing` entries.
- `primaryModel` identifies the dominant pricing model.
- `hasFreeTier` indicates whether a free tier is available.
- `classification` provides a broad commercial classification.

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
    StructuredPricingSummary --> ComparisonPricing : contains
```

The diagram shows the conceptual fields. In the TypeScript contract, the fields on `ComparisonPricing` are optional and nullable where declared in the source.

## Function Behavior

### `getStructuredPricingSummary`

Signature:

```typescript
function getStructuredPricingSummary(_vendor: unknown): StructuredPricingSummary
```

The parameter is typed as `unknown` and named `_vendor` to communicate that it is intentionally unused. The function always returns the following semantic values:

| Output | Fixed value |
| --- | --- |
| `ranges` | One range from `0` to `100` USD per user. |
| `primaryModel` | `subscription` |
| `hasFreeTier` | `false` |
| `classification` | `commercial` |

The returned range has this shape:

```typescript
{
  min: 0,
  max: 100,
  currency: 'USD',
  model: 'per month',
  unit: 'user'
}
```

No vendor property is read. Consequently, different vendor objects, `null`-like values accepted through the `unknown` type, or unrelated values produce the same summary.

## Data Flow

```mermaid
flowchart TD
    Input["Any Vendor Value"] --> Invoke["Invoke Summary Function"]
    Invoke --> Ignore["Do Not Inspect Input"]
    Ignore --> Build["Build Fixed Summary"]
    Build --> Range["Range: 0 to 100 USD per user"]
    Build --> Model["Primary Model: subscription"]
    Build --> FreeTier["Free Tier: false"]
    Build --> Classification["Classification: commercial"]
    Range --> Output["Structured Pricing Summary"]
    Model --> Output
    FreeTier --> Output
    Classification --> Output
```

## Process Flow

```mermaid
sequenceDiagram
    participant Caller as Frontend Caller
    participant Stub as Utils Compare Utils Stub
    Caller->>Stub: Pass vendor value
    Stub->>Stub: Ignore vendor value
    Stub-->>Caller: Return fixed pricing summary
```

This process is synchronous, deterministic, and side-effect free based on the provided implementation. It performs no network request, persistence operation, logging, mutation, or error handling.

## Dependencies And Integration Boundaries

### Internal Dependencies

The source file has no imports. Its only internal relationships are:

- `StructuredPricingSummary.ranges` references `ComparisonPricing[]`.
- `getStructuredPricingSummary` returns `StructuredPricingSummary`.

```mermaid
flowchart LR
    Function["getStructuredPricingSummary"] --> Result["StructuredPricingSummary"]
    Result --> Pricing["ComparisonPricing"]
    External["Vendor Data or Caller Context"] -.-> Function
```

The dashed edge indicates an input boundary rather than a data dependency: the function accepts the value but does not use it.

### Runtime Boundaries

The module does not directly connect to:

- API controllers or data fetchers.
- Vendor catalog services.
- Databases, caches, or message brokers.
- Authentication or authorization services.
- Browser storage or external pricing APIs.

Any such integration must be implemented by a caller or by a future replacement for the stub.

## Usage Guidance

A caller can use the function as a stable source of summary-shaped data while rendering comparison flows or developing UI states:

```typescript
import {
  getStructuredPricingSummary,
  type StructuredPricingSummary,
} from './compare-utils-stub'

const summary: StructuredPricingSummary =
  getStructuredPricingSummary(vendor)
```

Consumers should treat the current result as placeholder data rather than vendor-specific pricing. In particular:

- Do not present the fixed range as verified vendor pricing.
- Do not infer that every vendor is a commercial subscription product.
- Do not assume that `hasFreeTier: false` reflects a source-system decision.
- Do not rely on the input value affecting the result.

## Extension Considerations

A production implementation could preserve the existing result contract while replacing the fixed behavior with vendor-aware normalization. Such an implementation would need to define, at minimum:

1. Which vendor fields map to `ComparisonPricing`.
2. How exact prices and ranges are represented together.
3. How currencies are normalized.
4. How free tiers are detected.
5. Which values are valid for `primaryModel` and `classification`.
6. How missing, malformed, or conflicting pricing records are handled.

The optional and nullable fields make the contract tolerant of incomplete source data, but they do not establish validation rules. Validation and source-specific mapping should remain outside this stub unless the module is intentionally expanded into the canonical pricing normalizer.

## Testing And Verification

The provided source contains no tests. The most important behavioral assertions for this module are straightforward:

- The function returns a `StructuredPricingSummary`.
- The result contains exactly one placeholder range in the current implementation.
- The range is `0` through `100`, denominated in `USD`, with model `per month` and unit `user`.
- `primaryModel` is `subscription`.
- `hasFreeTier` is `false`.
- `classification` is `commercial`.
- Changing the input value does not change the result.

If the stub is replaced with vendor-aware behavior, tests should additionally cover field mapping, null handling, range normalization, currency handling, free-tier detection, and classification rules.

## Publication Context

The module is part of the frontend core source published through the OpenFrame OSS Library's frontend package. The repository ecosystem identifies the published npm artifact as `@flamingo-stack/openframe-frontend-core`. The module itself is a source-level utility contract within that package, not a separately published artifact.

Source file: [compare-utils-stub.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/compare-utils-stub.ts)

## Summary

The Utils Compare Utils Stub module is a small, dependency-free TypeScript seam for pricing comparison features. It establishes reusable pricing and summary shapes while returning deterministic placeholder output. Its intentionally opaque input and fixed result make it suitable for scaffolding and UI development, but the returned values must not be interpreted as real vendor pricing until a data-aware implementation replaces the stub.
