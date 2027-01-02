# Chat Usage

The Chat Usage module defines the shared data contract and pure formatting and classification functions behind the chat Usage panel and its context-token counter. It lives in `openframe-frontend-core/src/components/chat/usage/chat-usage.ts` and is intentionally independent of rendering, network access, billing retrieval, and chat state management.

The module gives every host and view the same rules for:

- Validating and defaulting the backend's compaction threshold.
- Calculating how full a chat context is.
- Selecting the context indicator tone.
- Formatting full token counts, compact company-level token counts, and USD values.
- Representing unknown values without silently converting them to zero.

## Position in the Frontend Chat Architecture

Chat Usage is a small policy and presentation-formatting layer within `frontend-core`. The host assembles billing figures and dialog token usage into `ChatUsagePanelData`; the Usage panel and token counter then consume the same derived rules. The module does not fetch data or own UI state.

```mermaid
flowchart LR
    BillingHost["Billing Data Host"] --> UsageData["ChatUsagePanelData"]
    ChatState["Dialog Token Usage"] --> UsageData
    UsageData --> UsagePanel["Usage Panel"]
    UsageData --> TokenCounter["Token Counter Ring"]
    UsageRules["Pure Usage Rules"] --> UsagePanel
    UsageRules --> TokenCounter
    UsageRules --> UsageData
```

The surrounding chat tree separates this module from the chat engine and transport, stream and delta processing, message rendering, and Mingo onboarding areas. Those areas can provide or consume usage information, while Chat Usage remains responsible only for the shared contract and deterministic calculations.

## Responsibilities And Boundaries

### Responsibilities

- Define the `ChatUsagePanelData` shape.
- Preserve `null` for values that are not known yet.
- Validate backend-provided compaction ratios.
- Apply the design fallback when no usable ratio is reported.
- Classify context fullness as `default`, `warning`, or `error`.
- Make threshold comparisons stable by rounding ratios to whole basis points.
- Format token and monetary values for display.

### Non-Responsibilities

- Loading company billing data.
- Loading or persisting dialog history.
- Calculating token usage from message content.
- Sending messages or processing streaming deltas.
- Deciding the host's prepaid-balance tone.
- Rendering the panel, ring, skeletons, or labels.

## Core Data Contract

`ChatUsagePanelData` is the boundary between a host that knows the data sources and views that display usage.

| Field | Type | Meaning |
| --- | --- | --- |
| `free` | `{ used: number; total: number } \| null` | The current period's free grant and amount spent. `null` means it is not known yet. |
| `balance` | `{ tokens: number; usd: number; tone: ChatUsageTone } \| null` | Prepaid token balance, its USD value, and the host-selected balance tone. |
| `companyLoading` | `boolean \| undefined` | Indicates that company-level rows are being read for the first time and should show skeletons. |
| `context.used` | `number \| null` | Tokens held by the most recent reply's complete context. |
| `context.limit` | `number \| null` | The model's context budget. |
| `context.compactionThreshold` | `number \| null \| undefined` | Backend-reported compaction share. It is absent or invalid when unavailable. |
| `breakdown` | `{ input; cacheRead; cacheWrite; output } \| null` | Token counts by kind for the latest reply. It is `null` when the backend does not report a breakdown. |

Unknown data is deliberately distinct from zero. A view should display an em dash for unknown figures rather than implying that no tokens or money have been used. The `breakdown` values are expected to add up to `context.used` when both are available; this module documents that relationship but does not recalculate or validate it.

## Public Constants And Types

### `DEFAULT_COMPACTION_THRESHOLD`

The fallback compaction share is `0.75`, or 75%. It is used only when the backend does not provide a usable threshold. The panel does not write this value back to an environment. In environments that compact at another ratio, an unreported threshold is therefore a design fallback rather than a claim about the backend configuration.

### `CONTEXT_WARNING_LEAD`

The warning band begins `0.1`, or ten percentage points, before the effective compaction threshold.

### `ChatUsageTone`

The shared tone union is:

- `default`: context is comfortably below the warning band, or the figures are unknown.
- `warning`: context is in the pre-compaction warning band.
- `error`: context is beyond the effective compaction threshold.

### `ChatUsagePanelData`

This interface keeps company usage and chat-context usage together while retaining their different sources and loading behavior. Hosts may provide company figures independently from the current chat's figures.

## Threshold Handling

The threshold helpers distinguish a valid backend value from a fallback value.

```mermaid
flowchart TD
    ThresholdInput["Backend Threshold"] --> ValidThreshold{{"Number in (0, 1]?"}}
    ValidThreshold -->|"Yes"| Reported["Use Reported Threshold"]
    ValidThreshold -->|"No"| Missing["Treat As Unreported"]
    Missing --> Fallback["Use 0.75 For Colour Rules"]
    Reported --> Effective["Effective Threshold"]
    Fallback --> Effective
```

### `reportedCompactionThreshold(threshold)`

Returns the input only when it is a number greater than zero and less than or equal to one. Otherwise it returns `null`. This rejects missing values, `undefined`, zero, negative values, values above one, and non-number inputs.

### `compactionThresholdOf(threshold)`

Returns the validated backend threshold, or `DEFAULT_COMPACTION_THRESHOLD` when validation returns `null`. This is the value used by colour classification.

The separation is useful when a caller needs to know whether the backend actually reported a threshold: `reportedCompactionThreshold` preserves that distinction, while `compactionThresholdOf` always returns a usable number.

## Context Ratio And Tone

### `contextRatio(used, limit)`

Returns `used / limit` only when both values are numbers, the limit is positive, and used is non-negative. Otherwise it returns `null`.

This means the following cases are treated as unknown rather than producing misleading output:

- No reply has supplied a used-token count.
- No model budget is available.
- The budget is zero or negative.
- The used-token count is negative.
- Either value is not numeric.

The function does not clamp ratios above one. A context that exceeds its budget remains above one, allowing `chatContextTone` to classify it as an error.

### `chatContextTone(used, limit, threshold)`

The tone algorithm is:

1. Calculate the context ratio.
2. Return `default` if the ratio is unknown.
3. Resolve the reported threshold or the 75% fallback.
4. Return `error` when the ratio is strictly greater than the threshold.
5. Otherwise return `warning` when the ratio is at least ten percentage points below the threshold.
6. Return `default` for values below the warning band.

The threshold itself is still `warning`, not `error`, because compaction is described as firing only when the chat holds more than the threshold.

```mermaid
flowchart TD
    ContextValues["Used Tokens And Limit"] --> Ratio["Calculate Context Ratio"]
    Ratio --> Known{{"Ratio Known?"}}
    Known -->|"No"| DefaultTone["Default Tone"]
    Known -->|"Yes"| Threshold["Resolve Effective Threshold"]
    Threshold --> Above{{"Ratio Greater Than Threshold?"}}
    Above -->|"Yes"| ErrorTone["Error Tone"]
    Above -->|"No"| WarningBand{{"Ratio At Least Threshold Minus 0.1?"}}
    WarningBand -->|"Yes"| WarningTone["Warning Tone"]
    WarningBand -->|"No"| DefaultTone
```

#### Basis-Point Stability

Comparisons use rounded whole basis points rather than raw floating-point values. A ratio is multiplied by 10,000 and rounded before comparison. This prevents small floating-point differences from changing the boundary behavior; for example, a value intended to be exactly 65% remains in the warning band when the threshold is 75% and the warning lead is 10 percentage points.

## Display Formatting

### `formatTokensFull(count)`

Rounds the count to the nearest integer and formats it with `en-US` thousands separators. For example, `12840` becomes `12,840`.

This is the detailed format used for full figures in the Usage panel. The function does not clamp negative values, so callers should pass meaningful token counts.

### `formatTokensShort(count)`

Formats company-level figures using `K`, `M`, and `B` suffixes:

- Values below 1,000 are shown as whole numbers.
- Thousands use `K`.
- Millions use `M`.
- Billions and above use `B`.
- Values are first clamped to zero and floored.
- Scaled values use at most one decimal place and are rounded down.

Rounding down prevents a displayed used amount from reaching its total prematurely. For example, a value near 10 million can remain `9.9M` rather than appearing as `10M` before the full amount has been spent. Small values are protected from becoming an unhelpful `0M` or `0K` display.

### `formatUsd(amount)`

Clamps negative amounts to zero and formats the result as US dollars with a dollar sign, thousands separators, and exactly two decimal places. For example, `38.4` becomes `$38.40` and `1000000` becomes `$1,000,000.00`.

## End-To-End Usage Flow

```mermaid
sequenceDiagram
    participant Host as Usage Host
    participant Rules as Chat Usage Rules
    participant Panel as Usage Panel
    participant Ring as Token Counter
    Host->>Rules: Build ChatUsagePanelData
    Rules-->>Host: Preserve known and unknown values
    Host->>Panel: Provide company and chat figures
    Panel->>Rules: Format tokens and USD values
    Panel->>Rules: Classify context tone
    Rules-->>Panel: Display strings and tone
    Host->>Ring: Provide current context figures
    Ring->>Rules: Calculate ratio and tone
    Rules-->>Ring: Shared ring colour and counter state
```

The important consistency property is that the panel and ring use the same threshold, boundary, and formatting rules. A host may supply different current figures to the counter when the counter has fresher information, but the calculation semantics remain shared.

## Boundary Behavior

| Input condition | Result |
| --- | --- |
| Missing context usage or limit | `contextRatio` returns `null`; tone is `default`. |
| Non-positive context limit | Ratio is unknown; tone is `default`. |
| Negative used tokens | Ratio is unknown; tone is `default`. |
| Exactly at the effective threshold | `warning`, because error begins only above the threshold. |
| Above the effective threshold | `error`. |
| Exactly at the warning boundary | `warning`. |
| Invalid or missing threshold | The 75% fallback is used for colour rules. |
| Unknown company figure | Host keeps it `null`; the view should show an em dash. |
| Negative USD amount | Displayed as zero dollars. |
| Negative short token count | Displayed as `0`. |

## Integration Guidance

### For Hosts

- Populate company figures from billing data and chat figures from dialog token usage.
- Use `null` while a value is unavailable; do not substitute zero.
- Pass through the backend threshold when it is available, even if it differs between environments.
- Set `companyLoading` while the company rows are being read for the first time.
- Keep the token breakdown aligned with the reply represented by `context.used`.

### For Views

- Use `formatTokensFull` for detailed panel figures.
- Use `formatTokensShort` for compact company-level figures.
- Use `formatUsd` for monetary values.
- Use `chatContextTone` for the context indicator instead of duplicating threshold logic.
- Render an em dash for unknown values and skeletons when `companyLoading` is true.

### For Tests

Focus on boundary values and invalid inputs:

- `0`, `0.75`, `0.749999`, and values just above `0.75`.
- Warning-boundary values around `threshold - CONTEXT_WARNING_LEAD`.
- Missing, zero, negative, and greater-than-one thresholds.
- Missing context values, zero limits, negative usage, and over-limit usage.
- Token values just below formatting unit boundaries.
- Negative and fractional USD amounts.

## Maintenance Considerations

Chat Usage is a public part of the published frontend core artifact, so changes to its exported interface or functions can affect downstream consumers. Preserve the distinction between unknown and zero, and update both the panel and counter consumers when changing tone or threshold semantics. Any change to formatting should also account for the billing display expectations described by `formatTokensShort`.

The implementation is deliberately pure: it has no side effects, browser dependencies, transport dependencies, or persistence. That makes it suitable for direct unit testing and safe to reuse across chat surfaces without introducing a second source of truth.
