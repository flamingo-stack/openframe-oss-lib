# Utils Model Token Rates

The Utils Model Token Rates module defines the shared data shapes and formatting helpers used to describe AI model pricing in OpenFrame tokens. It keeps model-rate data server-safe so a chat source or page metadata can publish the same representation as the shared model-rate table, while also providing consistent display and estimation behavior for clients.

The module is part of the `frontend-core` library's utility layer. Its source is [`model-token-rates.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/model-token-rates.ts).

## Purpose and Scope

The Utils Model Token Rates module has four closely related responsibilities:

- Define the per-model rate contract through `ModelTokenRate`.
- Define the OpenFrame-token-to-USD price contract through `TokenPrice`.
- Format rates and token balances for human-readable interfaces.
- Calculate token costs, model-token capacity, provider labels, and provider-based rate groups.

It does not fetch prices, persist rate tables, select a model, or perform currency conversion beyond the calculation represented by an explicitly supplied `TokenPrice`.

## Position in the Frontend Core Library

The module is a leaf-level utility under `frontend-core`. It is suitable for shared server and client-facing code because its rate model and calculations use plain TypeScript data and deterministic functions.

```mermaid
flowchart TD
    HostServer["Host Server or Chat Source"] -->|"ModelTokenRate data"| RateUtils["Utils Model Token Rates"]
    RateUtils -->|"Formatted labels and estimates"| ChatUI["Chat or Metadata UI"]
    RateUtils -->|"Provider label lookup"| ProviderUtils["AI Provider Utility"]
    RateUtils -->|"Token price and usage calculations"| UsageDisplay["Usage and Cost Display"]
```

The dependency on the AI provider utility is narrow: `tokenRateProviderLabel` delegates provider-name resolution to `aiProvider`, passing through a host-supplied label when one exists.

## Core Data Contracts

### `ModelTokenRate`

`ModelTokenRate` describes one model's token exchange rates:

| Field | Type | Meaning |
| --- | --- | --- |
| `modelName` | `string` | The model identifier used by the rate table. |
| `displayName` | `string \| null \| undefined` | A human-facing model name. Consumers can fall back to `modelName`. |
| `providerType` | `string` | Provider key such as `ANTHROPIC`, `OPENAI`, or `GOOGLE_GEMINI`. Unknown keys remain representable. |
| `providerLabel` | `string \| null \| undefined` | Optional provider name supplied by the host server. |
| `providerIcon` | `string \| null \| undefined` | Optional icon-set name supplied by the host server. |
| `inputTokenRate` | `number` | OpenFrame tokens charged for one model input token. |
| `outputTokenRate` | `number` | OpenFrame tokens charged for one model output token. |
| `cacheReadInputTokenRate` | `number \| null \| undefined` | Optional rate for an input token read from the prompt cache. |

The interface deliberately allows optional provider presentation fields. This lets a host server state provider metadata while shared provider data supplies a fallback when a field is absent.

### `TokenPrice`

`TokenPrice` expresses the price of OpenFrame tokens as a pair:

- `tokens`: how many OpenFrame tokens are represented by the price.
- `price`: the corresponding USD price.

For example, a price object can represent a bundle by stating the number of tokens in the bundle and its USD cost. The module does not attach a currency field; the `price` value is documented and interpreted as USD.

### `TOKEN_RATE_EMPTY`

`TOKEN_RATE_EMPTY` is the em dash (`—`) used when a rate or token amount cannot be displayed. It is returned for missing, non-finite, zero, or otherwise invalid values by the formatting helpers.

## Public Functions

### `formatTokenRate`

`formatTokenRate(value)` returns a display multiplier with a trailing `×`.

Its formatting policy is:

- Values from `0.1` upward use two decimal places, with insignificant trailing precision removed by numeric conversion.
- Values below `0.1` use two significant digits so inexpensive models do not round to zero.
- `null`, `undefined`, non-finite values, and non-positive values return `TOKEN_RATE_EMPTY`.

Examples:

| Input | Result |
| ---: | :--- |
| `1` | `1×` |
| `1.336` | `1.34×` |
| `0.0334` | `0.033×` |
| `0` | `—` |
| `null` | `—` |

The function formats a rate; it does not validate or mutate a `ModelTokenRate` object.

### `tokenCost`

`tokenCost(tokens, tokenPrice)` converts a number of OpenFrame tokens into USD using:

```text
cost = (tokens / tokenPrice.tokens) * tokenPrice.price
```

It returns `null` when:

- No price object is supplied.
- `tokenPrice.tokens` is not positive.
- `tokenPrice.price` is not positive.
- `tokens` is negative.

A token count of zero is accepted when the price is valid and produces a cost of `0`. The implementation intentionally does not reject non-finite token values explicitly; callers should provide finite usage counts as part of their input contract.

### `formatTokenAmount`

`formatTokenAmount(tokens)` creates a compact token-count label. It first rounds the input to a whole token and then chooses the largest applicable unit:

- `K` for thousands.
- `M` for millions.
- `B` for billions.

Counts below `1,000` remain unshortened. The unit is selected from the rounded whole number, which avoids displaying a value just below a boundary as an unexpectedly smaller unit. A three-significant-digit figure is used for shortened values.

Examples include `850`, `10K`, `750K`, and `1.25M`. Missing, non-finite, or negative values return `TOKEN_RATE_EMPTY`. Negative zero is accepted by the numeric comparison and displays as `0` after rounding.

### `tokensForBalance`

`tokensForBalance(balance, rate)` estimates how many model tokens a balance of OpenFrame tokens can fund:

```text
model tokens = balance / rate
```

It returns `null` when the rate is missing, non-finite, or non-positive, or when the balance is not positive. A zero balance therefore has no capacity result, while positive balances produce a numeric estimate.

The function does not distinguish input, output, or cache-read rates. The caller chooses the appropriate rate before invoking it.

### `tokenRateProviderLabel`

`tokenRateProviderLabel(providerType, stated)` resolves the provider name through `aiProvider(providerType, { label: stated })`.

This gives host-provided naming precedence while retaining the shared provider list as the fallback. The provider utility also supports unknown provider keys by returning a name that can be shown without a provider mark, as described by the `ModelTokenRate` contract.

### `groupTokenRatesByProvider`

`groupTokenRatesByProvider(rates)` partitions model rates by exact `providerType`.

Its ordering guarantees are important:

- Groups appear in the order their provider first appears in the input.
- Rates within each group retain their original input order.
- Provider keys are compared exactly and are not normalized.
- The returned rate arrays are new group arrays; the rate objects themselves are not cloned.
- An empty input produces an empty group list.

The function is generic, so additional fields on a subtype of `ModelTokenRate` are preserved in the grouped values.

## Data Flow

The usual flow starts with host-provided model-rate records, optionally enriches provider presentation data, groups records for display, and calculates usage figures from a balance or token price.

```mermaid
flowchart LR
    RateTable["Shared Model Rate Table"] --> RateRecords["ModelTokenRate Records"]
    HostMetadata["Host Metadata Overrides"] --> ProviderLabel["tokenRateProviderLabel"]
    RateRecords --> ProviderLabel
    RateRecords --> GroupRates["groupTokenRatesByProvider"]
    GroupRates --> ProviderSections["Provider Sections"]
    RateRecords --> RateFormat["formatTokenRate"]
    RateFormat --> RateLabels["Rate Labels"]
    Balance["OpenFrame Token Balance"] --> Capacity["tokensForBalance"]
    RateValue["Selected Model Rate"] --> Capacity
    Capacity --> CapacityLabel["Model Token Estimate"]
    Usage["Token Usage"] --> Cost["tokenCost"]
    Price["TokenPrice"] --> Cost
    Cost --> DollarValue["USD Cost"]
```

## Provider Grouping Process

```mermaid
sequenceDiagram
    participant Caller
    participant Grouper as groupTokenRatesByProvider
    participant Map as Provider Group Map
    Caller->>Grouper: Pass ordered model rates
    loop For each rate
        Grouper->>Map: Look up providerType
        alt Provider already present
            Map-->>Grouper: Existing rate list
            Grouper->>Map: Append rate
        else First provider occurrence
            Grouper->>Map: Create rate list
        end
    end
    Grouper-->>Caller: Groups in first-appearance order
```

## Calculation and Formatting Boundaries

The module separates numeric operations from presentation:

| Concern | Function | Output |
| --- | --- | --- |
| Display a per-token multiplier | `formatTokenRate` | String such as `1.33×` or `—` |
| Display a compact count | `formatTokenAmount` | String such as `1.25M` or `—` |
| Convert usage to USD | `tokenCost` | Number or `null` |
| Estimate model capacity | `tokensForBalance` | Number or `null` |
| Resolve a provider name | `tokenRateProviderLabel` | String |
| Arrange records for UI sections | `groupTokenRatesByProvider` | Ordered provider groups |

A consumer should not use a formatted string as an input to another calculation. Perform calculations with numbers first, then format the result for presentation.

## Typical Usage

The following example shows the intended composition without tying the module to a particular UI framework.

```typescript
import {
  formatTokenAmount,
  formatTokenRate,
  groupTokenRatesByProvider,
  tokenCost,
  tokenRateProviderLabel,
  tokensForBalance,
  type ModelTokenRate,
  type TokenPrice,
} from './model-token-rates';

const rates: ModelTokenRate[] = [
  {
    modelName: 'example-model',
    displayName: 'Example Model',
    providerType: 'OPENAI',
    inputTokenRate: 0.25,
    outputTokenRate: 1.5,
  },
];

const price: TokenPrice = { tokens: 100_000, price: 10 };
const model = rates[0];
const groups = groupTokenRatesByProvider(rates);
const provider = tokenRateProviderLabel(model.providerType, model.providerLabel);
const inputLabel = formatTokenRate(model.inputTokenRate);
const capacityLabel = formatTokenAmount(
  tokensForBalance(1_000, model.inputTokenRate),
);
const estimatedCost = tokenCost(2_500, price);
```

The example treats the selected model as present. Production code should handle an empty rate list before reading an element and should decide how to display a `null` calculation result.

## Edge Cases and Consumer Guidance

- Treat `TOKEN_RATE_EMPTY` as a display sentinel, not as numeric data.
- Check for `null` from `tokenCost` and `tokensForBalance` before rendering or aggregating results.
- Use the input or output rate explicitly according to the usage being estimated.
- Preserve the original `providerType` when grouping; the helper intentionally does not canonicalize case or aliases.
- Supply finite numeric values. Formatting functions guard against non-finite values, but calculation functions are designed around valid numeric inputs and only apply the documented guards.
- Keep provider labels and icons optional. A server can provide them, while the shared provider utility supplies the provider-name fallback.
- Remember that `cacheReadInputTokenRate` is metadata on the rate contract; this module does not calculate cache-read usage automatically.

## Design Summary

Utils Model Token Rates is a small, deterministic boundary between shared AI pricing data and presentation logic. `ModelTokenRate` and `TokenPrice` establish stable contracts, the calculation helpers keep monetary and capacity estimates numeric, and the formatting helpers provide consistent UI text. Provider grouping preserves source order, allowing a host's rate table to determine the order users see without requiring a separate sorting policy.
