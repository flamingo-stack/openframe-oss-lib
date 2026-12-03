# Utils Model Token Rates

The Utils Model Token Rates module provides the shared, server-safe representation and calculation helpers for AI model token pricing. It lets hosts describe model rates consistently, format rates and token balances for display, estimate the USD cost of OpenFrame tokens, and group model rates by provider without changing the host-provided order.

The module is implemented in [`model-token-rates.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/model-token-rates.ts). It depends on the shared AI-provider resolver for provider labels and fallback naming.

## Purpose And Scope

Utils Model Token Rates defines the small contract between a host that supplies model pricing and UI or server code that presents that pricing. Its responsibilities are deliberately limited to:

- Describing a model's input, output, and optional cached-input rates.
- Representing the price of OpenFrame tokens in USD.
- Converting rates and token counts into stable, compact display strings.
- Calculating token costs and model-token capacity from balances.
- Resolving provider labels through the shared provider catalogue.
- Grouping rates by the first provider occurrence while preserving model order within each group.

It does not fetch prices, persist balances, select an AI model, or apply provider-specific billing policy.

## Architecture Overview

The module is a pure utility layer. Data enters through `ModelTokenRate` or `TokenPrice` values, is processed by stateless functions, and leaves as a formatted value, numeric estimate, or grouped collection.

```mermaid
flowchart LR
    Host["Host Server Or Shared Table"] --> Rates["ModelTokenRate Records"]
    Rates --> Formatting["Rate And Amount Formatting"]
    Rates --> Grouping["Provider Grouping"]
    Rates --> ProviderResolver["AI Provider Resolver"]
    Price["TokenPrice"] --> Costing["Token Cost Calculation"]
    Balance["OpenFrame Token Balance"] --> Capacity["Model Token Capacity"]
    Rates --> Formatting
    Formatting --> Presentation["Server Or Client Presentation"]
    Grouping --> Presentation
    ProviderResolver --> Presentation
    Costing --> Presentation
    Capacity --> Presentation
```

## Core Data Contracts

### Model Token Rate

`ModelTokenRate` describes how many OpenFrame tokens are charged for one token processed by a model.

| Field | Type | Meaning |
| --- | --- | --- |
| `modelName` | `string` | Model identifier used by the host or provider. |
| `displayName` | `string \| null \| undefined` | Human-readable model name; the model identifier is the fallback when absent. |
| `providerType` | `string` | Provider key such as `ANTHROPIC`, `OPENAI`, or `GOOGLE_GEMINI`. Unknown keys are accepted. |
| `providerLabel` | `string \| null \| undefined` | Optional provider name supplied by the host. |
| `providerIcon` | `string \| null \| undefined` | Optional provider icon name supplied by the host. |
| `inputTokenRate` | `number` | OpenFrame tokens charged per input token. |
| `outputTokenRate` | `number` | OpenFrame tokens charged per output token. |
| `cacheReadInputTokenRate` | `number \| null \| undefined` | Optional rate for an input token read from the prompt cache. |

The interface is descriptive rather than validating. Consumers should validate incoming values before treating them as billable rates; the calculation and formatting helpers reject invalid values where appropriate.

### Token Price

`TokenPrice` expresses the USD price of a token balance using a ratio:

- `tokens`: number of OpenFrame tokens represented by the price.
- `price`: USD amount for that token quantity.

For example, a `TokenPrice` with `tokens` set to `1_000_000` and `price` set to `10` means that one million OpenFrame tokens cost 10 USD.

## Formatting Helpers

### Format Token Rate

`formatTokenRate(value)` renders a positive finite rate with a multiplication sign:

- Values from `0.1` upward use two decimal places before trailing-zero normalization.
- Values below `0.1` use two significant digits so inexpensive rates do not round to zero.
- `null`, `undefined`, non-finite values, and non-positive values render as `—` through `TOKEN_RATE_EMPTY`.

Examples:

| Input | Result |
| ---: | --- |
| `1.333` | `1.33×` |
| `5` | `5×` |
| `0.0333` | `0.033×` |
| `0` | `—` |
| `null` | `—` |

The function is intended for presentation, not for subsequent arithmetic. Keep the original numeric rate for calculations.

### Format Token Amount

`formatTokenAmount(tokens)` rounds a non-negative finite token count to a whole number and chooses the largest applicable unit:

- `B` for billions.
- `M` for millions.
- `K` for thousands.
- No suffix below one thousand.

The unit is selected after rounding. This avoids output such as `1000K` when a value rounds to one million; that value is rendered as `1M`.

Examples include `850`, `10K`, `750K`, and `1.25M`. Invalid, negative, non-finite, `null`, and `undefined` values render as `—`.

## Calculation Helpers

### Token Cost

`tokenCost(tokens, tokenPrice)` calculates the USD cost represented by a token count:

```text
cost = (tokens / tokenPrice.tokens) × tokenPrice.price
```

The function returns `null` when:

- No price is supplied.
- `tokenPrice.tokens` is not positive.
- `tokenPrice.price` is not positive.
- `tokens` is negative or not a valid finite number.

A zero token count is accepted and produces a zero cost when the price is valid. The function does not round the result, apply currency formatting, or impose a maximum balance.

### Tokens For Balance

`tokensForBalance(balance, rate)` estimates how many model tokens a balance can purchase:

```text
model tokens = balance / rate
```

It returns `null` when the rate is absent, non-finite, or non-positive, or when the balance is not strictly positive. This means a zero balance is treated as unavailable capacity rather than a calculated zero. The helper does not round the result.

## Provider Resolution

`tokenRateProviderLabel(providerType, stated)` resolves the provider's display label through `aiProvider`.

The resolver gives precedence to a host-stated label. If one is not provided, it uses the shared provider catalogue for known provider keys. For an unknown key, the shared resolver derives a readable label from the key's words and ultimately falls back to the key itself.

This allows server payloads to override provider naming while keeping a consistent fallback for shared and unknown providers. The module's provider-label helper only returns the label; provider icon selection remains represented by `providerIcon` on `ModelTokenRate` and is resolved by the broader provider utility when needed.

## Grouping Rates By Provider

`groupTokenRatesByProvider(rates)` returns records shaped as follows:

```typescript
{
  providerType: string;
  rates: ModelTokenRate[];
}[]
```

The grouping behavior has two important ordering guarantees:

1. Provider groups appear in the order in which each provider first occurs in the input.
2. Rates within a provider group retain their original relative order.

The function uses a map keyed by `providerType`. It does not sort providers, merge different provider keys that happen to share a label, or mutate the input array. Two differently spelled provider keys therefore remain separate groups.

## Data And Process Flows

### Pricing Display Flow

```mermaid
flowchart TD
    Input["Host Supplies Model Rates"] --> Validate["Consumer Checks Contract Values"]
    Validate --> Group["Group Rates By Provider"]
    Group --> Resolve["Resolve Provider Label"]
    Resolve --> RateDisplay["Format Input And Output Rates"]
    RateDisplay --> CacheDisplay["Format Optional Cache Rate"]
    CacheDisplay --> AmountDisplay["Format Token Balances"]
    AmountDisplay --> View["Render Pricing Information"]
```

Optional cache rates should only be displayed when the caller's table or layout supports them. A missing cache rate is represented by the source value being absent or null; `formatTokenRate` can render that absence as `—`.

### Cost And Capacity Flow

```mermaid
flowchart TD
    Balance["OpenFrame Token Balance"] --> Capacity["tokensForBalance"]
    InputRate["Model Input Or Output Rate"] --> Capacity
    Capacity --> Available["Estimated Model Tokens"]
    TokenCount["OpenFrame Token Count"] --> Cost["tokenCost"]
    PriceRatio["TokenPrice Ratio"] --> Cost
    Cost --> Usd["Estimated USD Cost"]
```

These calculations are independent. A model rate estimates model-token capacity from an OpenFrame balance, while `TokenPrice` estimates the USD value of OpenFrame tokens. Neither helper combines input and output rates or predicts a complete request cost.

## Error And Empty-Value Semantics

The module uses two distinct empty-value conventions:

- Formatting functions return `TOKEN_RATE_EMPTY`, whose value is `—`, when a value cannot be shown.
- Numeric calculation functions return `null` when a calculation cannot be made safely.

This separation lets presentation code render a consistent placeholder while allowing application code to distinguish an unavailable estimate from the numeric value zero.

| Function | Invalid or unavailable result |
| --- | --- |
| `formatTokenRate` | `—` |
| `formatTokenAmount` | `—` |
| `tokenCost` | `null` |
| `tokensForBalance` | `null` |
| `tokenRateProviderLabel` | A derived or fallback provider label |
| `groupTokenRatesByProvider` | An empty array for empty input |

The helpers do not throw for ordinary invalid numeric inputs. Callers should still handle malformed objects, missing required fields, and unexpected provider data at the boundary where those values enter the system.

## Usage Pattern

A consumer can combine the contracts and helpers without coupling pricing presentation to a specific provider:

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
    modelName: 'model-id',
    displayName: 'Model Name',
    providerType: 'OPENAI',
    inputTokenRate: 0.25,
    outputTokenRate: 1.5,
  },
];

const tokenPrice: TokenPrice = { tokens: 1_000_000, price: 10 };
const groups = groupTokenRatesByProvider(rates);
const provider = tokenRateProviderLabel(groups[0].providerType);
const inputRate = formatTokenRate(rates[0].inputTokenRate);
const capacity = tokensForBalance(100, rates[0].inputTokenRate);
const usd = tokenCost(100, tokenPrice);

console.log(provider, inputRate, formatTokenAmount(capacity), usd);
```

In production code, keep numeric results numeric until the final presentation boundary. In particular, do not pass the output of `formatTokenRate` or `formatTokenAmount` back into `tokenCost` or `tokensForBalance`.

## Integration Considerations

### Server Safety

The source describes the module as server-safe and free of client-only behavior. A host server can therefore use the same model-rate shape as a chat source or page metadata producer, while a client-facing layer can consume the resulting values for display.

### Provider Overrides

Host-provided provider labels are useful when a deployment uses custom branding or a provider alias. If the host does not provide a label, callers receive the shared provider resolver's naming. Unknown provider types are intentionally supported rather than rejected.

### Precision And Rounding

Formatting rounds only for display. Cost and capacity functions preserve JavaScript number arithmetic and return unrounded values. If a UI needs currency or whole-token formatting, apply that policy after calculation and according to the UI's locale and billing requirements.

### Optional Cache Pricing

`cacheReadInputTokenRate` is optional because not every pricing table exposes cached-input pricing. Consumers should treat it as a separate input category, not as a replacement for `inputTokenRate`.

## Testing And Maintenance Guidance

Tests or future changes should preserve the following behavioral contracts:

- Invalid rate and token-count inputs produce `—` in formatting helpers.
- Rates below `0.1` retain two significant digits rather than becoming zero.
- Token amount units are selected after rounding.
- A valid zero token count produces zero cost in `tokenCost`.
- A non-positive balance produces no capacity in `tokensForBalance`.
- Provider groups and rates preserve first-seen ordering.
- Provider labels prefer host-stated values and otherwise use shared or derived fallback names.
- Grouping does not mutate the input collection.

Changes to `ModelTokenRate`, `TokenPrice`, or exported helper semantics should be treated as shared-contract changes because server payloads, pricing displays, and calculations may depend on them.

## Module Boundary

Utils Model Token Rates is a focused utility module within the frontend core library. Its direct integration point is the shared AI-provider resolver imported from `ai-providers`; it has no data-store, network, authentication, or event-processing responsibilities. Higher-level chat, pricing, or metadata features should own fetching, validation policy, request-cost composition, and rendering while using this module for the common token-rate vocabulary and calculations.
