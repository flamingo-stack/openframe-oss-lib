# Features Policies

The Features Policies module provides the shared frontend view model and presentation logic for fleet-wide policy compliance. It sits in the OpenFrame frontend component library and separates policy-status calculations from rendering concerns:

- `compute-policy-summary.ts` classifies host responses and aggregates policy-level compliance statistics.
- `policy-table-row.ts` defines the normalized row and status contracts consumed by a shared policies table.
- `policy-summary-cards.tsx` renders the four summary cards above the policies table, including loading and unavailable-data states.

The module is intentionally model-agnostic. A fleet policy or a per-device policy can be mapped into the same table-row shape, while host-count calculations operate on the structurally compatible `PolicyHostCounts` contract.

## Architecture Overview

```mermaid
flowchart LR
    PolicyData["Fleet Policy Data"] --> HostCounts["PolicyHostCounts"]
    HostCounts --> Status["getPolicyStatus"]
    Status --> TableStatus["getPolicyTableStatus"]
    HostCounts --> Summary["computePolicySummary"]
    Summary --> Cards["PolicySummaryCards"]
    TableStatus --> Row["PolicyTableRow.status"]
    Row --> Table["Shared Policies Table"]
```

The calculation layer produces stable, presentation-ready values. The table-row contract then allows callers to supply policy-specific data without coupling the table to a particular backend model. The summary-card component consumes the aggregate statistics and handles visual states such as loading and unavailable data.

## Core Responsibilities

### Policy Status Classification

`getPolicyStatus` derives one of four statuses from host counts:

| Status | Condition | Meaning |
| --- | --- | --- |
| `pending` | At least one targeted host is missing and no host has responded | The policy has not received an answer yet. |
| `partial` | At least one targeted host is missing and at least one host has responded | The result is incomplete. |
| `failing` | No hosts are missing and at least one host is failing | The policy has a definitive failure. |
| `compliant` | No hosts are missing and no host is failing | All counted hosts pass the policy. |

The number of missing hosts is calculated as the length of `hosts_include_any` minus the sum of passing and failing hosts. If `hosts_include_any` is absent, the targeted-host count defaults to zero. Only a positive missing-host count changes a policy to `pending` or `partial`.

The classification checks incomplete responses before failures. Consequently, a policy with both failing and unanswered hosts is `partial`, not `failing`, because its fleet-wide result is not yet definitive.

### Table Status Normalization

`getPolicyTableStatus` converts the calculated status into the `PolicyTableStatus` structure used by `PolicyTableRow.status`:

- `compliant` maps to the `Compliant` label and success variant.
- `failing` maps to the `Failing` label and error variant, with a note such as `3 devices`.
- `pending` maps to the `Pending` label and warning variant.
- `partial` maps to the `Partial` label and warning variant, with a note such as `1 device left`.

Notes use singular or plural device wording. Pending policies do not receive a note, even though they are incomplete, because the table-status implementation only adds secondary text for partial and failing states.

### Summary Aggregation

`computePolicySummary` calculates the values shown in the summary cards:

- `totalPolicies` includes every input policy.
- `failingPolicies` includes only policies with a definitive `failing` status.
- `compliantPolicies` includes only policies with a definitive `compliant` status.
- `failingPoliciesPercentage` and `compliantPoliciesPercentage` use only resolved policies, meaning compliant plus failing policies.
- `lastUpdatedAt` is the latest lexicographically greatest `host_count_updated_at` value that is present.

Pending and partial policies remain part of the total but are excluded from the compliance percentages. This prevents incomplete fleet responses from being presented as either passing or failing outcomes.

For an empty input list, the function returns a shared zero-value summary with `lastUpdatedAt` set to `null`. Percentages are rounded to whole numbers and are zero when there are no resolved policies.

## Data Contracts

### PolicyHostCounts

`PolicyHostCounts` is the input contract for status and summary calculations:

| Field | Type | Purpose |
| --- | --- | --- |
| `passing_host_count` | `number` | Number of targeted hosts that pass. |
| `failing_host_count` | `number` | Number of targeted hosts that fail. |
| `host_count_updated_at` | `string` | Optional timestamp used for the latest-update summary. |
| `hosts_include_any` | `readonly unknown[]` | Optional targeted-host collection used to determine unanswered hosts. |

The interface is structural: an existing product `Policy` model can be passed directly when it exposes compatible fields.

### PolicyTableRow

`PolicyTableRow` is the normalized view model for a policies table. It contains:

- `id`, `name`, and optional `description` for identity and display.
- `critical` and `severityLabel` for severity behavior and presentation.
- `status` for the normalized status tag and optional secondary note.
- Optional `platforms` for platform-aware table layouts.
- Optional `actions` compatible with the shared `MoreActionsMenu`.
- Optional `href` for row navigation or an open-in-new-tab action.

The `critical` flag is explicitly documented as affecting sorting and the default severity label. The table-row model therefore preserves both machine-readable severity and display-ready severity text.

### PolicySummaryStats

`PolicySummaryStats` is the aggregate contract passed to the cards:

| Field | Type | Description |
| --- | --- | --- |
| `totalPolicies` | `number` | Number of input policies. |
| `failingPolicies` | `number` | Definitively failing policies. |
| `failingPoliciesPercentage` | `number` | Rounded failure percentage among resolved policies. |
| `compliantPolicies` | `number` | Definitively compliant policies. |
| `compliantPoliciesPercentage` | `number` | Rounded compliance percentage among resolved policies. |
| `lastUpdatedAt` | `string \| null` | Latest available host-count update timestamp. |

## Summary Card Behavior

`PolicySummaryCards` renders a responsive four-column layout at large content widths and a two-column layout at medium widths. The cards are:

1. **Total Policies** — the total number of policies.
2. **Compliance Rate** — the compliant count over resolved compliant and failing policies, plus a progress percentage.
3. **Failed Policies** — the failing count, percentage, and error progress variant.
4. **Updated** — a relative timestamp derived from `lastUpdatedAt`.

When `isLoading` is true, four skeleton blocks replace the cards while preserving the intended card height. When `hasData` is false, every value is rendered as an em dash rather than showing zeroes. This distinguishes an empty result from a failed or not-yet-loaded request.

The optional `now` value provides a deterministic reference clock for relative-time rendering and is useful for tests or controlled views. If it is omitted, the component uses the current render time.

The Updated card communicates that compliance statistics are refreshed hourly and that a policy's devices provide the real-time status view. This clarifies the difference between the aggregate summary's update cadence and per-policy detail data.

## End-To-End Data Flow

```mermaid
sequenceDiagram
    participant Source as "Policy Data Source"
    participant Calc as "Policy Calculations"
    participant View as "Policies View"
    participant Cards as "Summary Cards"
    participant Table as "Policies Table"

    Source->>View: Provide policy records
    View->>Calc: Pass host counts
    Calc->>Calc: Classify each policy
    Calc->>Cards: Return PolicySummaryStats
    Calc->>Table: Return PolicyTableStatus
    Cards->>View: Render aggregate cards
    Table->>View: Render normalized policy rows
```

## Integration Guidance

### Mapping A Backend Policy

Callers should preserve the raw host counts when adapting a backend policy. The same counts should be used for both summary calculation and row-status calculation so that the cards and table cannot disagree about whether a policy is pending, partial, failing, or compliant.

A typical integration flow is:

```typescript
const summary = computePolicySummary(policies);

const rows: PolicyTableRow[] = policies.map(policy => ({
  id: policy.id,
  name: policy.name,
  description: policy.description,
  critical: policy.critical,
  severityLabel: policy.critical ? 'Critical' : 'Non-critical',
  status: getPolicyTableStatus(policy),
  platforms: policy.platforms,
  href: policy.href,
}));
```

The example assumes that the caller's policy model supplies the display and navigation fields. The calculation functions only require the host-count shape.

### Handling Unavailable Data

Use `hasData: false` when the request has not produced trustworthy policy data. Do not convert a failed request into an empty policy array and render zero-valued cards: the component deliberately displays em dashes for unavailable data. Use `isLoading: true` while the request is actively loading so the layout uses skeleton placeholders.

### Timestamp Requirements

`host_count_updated_at` values are compared as strings. Callers should provide consistently formatted, chronologically sortable timestamps, such as ISO 8601 values. Missing timestamps are ignored, and the aggregate timestamp remains `null` when no policy has an update time.

## Source Files

- [Policy summary calculations](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/policies/compute-policy-summary.ts)
- [Policy summary cards](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/policies/policy-summary-cards.tsx)
- [Policy table row contract](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/policies/policy-table-row.ts)

## Design Considerations

- **Incomplete data is explicit:** Pending and partial states are not counted as compliance outcomes.
- **Presentation is normalized:** Callers can adapt different policy sources into one `PolicyTableRow` contract.
- **Loading is distinct from empty:** Skeletons represent an active load, while em dashes represent unavailable values.
- **Aggregates and details have different freshness:** Summary timestamps describe hourly compliance statistics, while device-level policy views can provide real-time detail.
- **Status wording is centralized:** Labels, visual variants, and device-count notes are produced in one calculation path, reducing inconsistent status rendering across consumers.
