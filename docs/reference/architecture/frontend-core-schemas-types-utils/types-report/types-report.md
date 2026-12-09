# Types Report

The Types Report module defines the TypeScript contracts used to create, persist, render, and share margin-analysis reports. It is located in `openframe-frontend-core/src/types/report.ts` and centralizes the data exchanged by the margin-analysis wizard, data-access utilities, AI recommendation workflows, and report presentation components.

The module is intentionally type-only: it does not calculate margins, call APIs, persist records, or generate recommendations. Its role is to make the shape of those operations explicit and consistent across the frontend.

## Responsibilities

The Types Report module covers five related concerns:

- Describing the totals produced by a margin comparison.
- Representing a current vendor and its proposed alternative.
- Carrying strategic and OpenFrame-specific recommendation cards.
- Representing a complete generated report, including optional sharing metadata.
- Describing the input required to trigger report generation from a user's stack and alternative selections.

It also defines the lightweight vendor projection embedded in report replacement rows. That projection removes the `created_by` and `updated_by` audit fields from the general vendor model.

## Module Architecture

The module is a small boundary layer between report-producing workflows and report-consuming UI. The input contract assembles an MSP profile, optional user context, stack selections, and alternative mappings. The output contracts then describe report totals, vendor replacements, recommendations, and publication metadata.

```mermaid
flowchart LR
    Wizard["Margin Analysis Wizard"] --> Payload["CreateMarginReportPayload"]
    Payload --> Generation["Report Generation Workflow"]
    Generation --> Report["MarginReport"]
    Report --> Cost["MarginReportCostStructure"]
    Report --> Replacements["MarginReportReplacementEntry"]
    Report --> Strategic["Strategic Recommendations"]
    Report --> OpenFrame["OpenFrame Recommendations"]
    Replacements --> Vendor["MarginReportVendor"]
```

The imported `MSP`, `UserStack`, and `StackVendorSelection` types describe the user's business and stack context. `UserProfile` supplies optional user context, while `Vendor` supplies the source vendor shape from which the report-specific vendor projection is derived.

## Type Inventory

| Type | Kind | Role |
| --- | --- | --- |
| `MarginReportVendor` | Type alias | Vendor data embedded in a report, excluding audit columns. |
| `MarginReportCostStructure` | Interface | Current cost, alternative cost, and savings totals. |
| `MarginReportReplacementEntry` | Interface | One current-to-alternative vendor substitution and its costs. |
| `MarginReportRecommendation` | Interface | One generated recommendation card. |
| `StackSlugMap` | Type alias | Category and subcategory slugs mapped to vendor slugs or empty slots. |
| `MarginReport` | Interface | Complete generated report and optional publication metadata. |
| `CreateMarginReportPayload` | Interface | Input submitted when report generation is triggered. |

## Vendor Projection

### Margin Report Vendor

`MarginReportVendor` is defined as `Omit<Vendor, 'created_by' | 'updated_by'>`. It preserves the vendor model's business and presentation fields while excluding the two audit fields omitted by the lightweight vendor lookup used for report generation.

This distinction matters because report replacement rows do not promise the complete vendor entity. Consumers should treat the embedded value as a report-oriented projection rather than assuming that audit metadata is available.

A replacement may contain either a current vendor, an alternative vendor, or neither. The nullable fields support incomplete stack slots, unavailable catalog matches, and report rows where one side of a comparison is absent.

## Cost Modeling

### Margin Report Cost Structure

`MarginReportCostStructure` contains three numeric totals:

- `total_current`: the cost of the current vendor configuration.
- `total_alternative`: the cost of the proposed alternative configuration.
- `total_savings`: the calculated difference represented by the report.

The interface does not enforce a currency, period, or calculation relationship at compile time. Those conventions belong to the workflow that produces the report and the UI that labels the values. Consumers should therefore display the associated currency and billing period from the surrounding report context when available.

### Margin Report Replacement Entry

`MarginReportReplacementEntry` combines:

- `current_vendor`, which may be a `MarginReportVendor` or `null`.
- `alternative_vendor`, which may be a `MarginReportVendor` or `null`.
- `cost_structure`, which describes the comparison for that replacement.

The entry is suitable for row-oriented report views: a current product can be shown beside a recommended replacement with the cost impact for that pair. The nullable vendor fields prevent the type system from forcing placeholder vendor objects when the wizard leaves a slot empty or a lookup cannot resolve a slug.

```mermaid
flowchart TD
    Replacement["Replacement Entry"] --> Current["Current Vendor or Null"]
    Replacement --> Alternative["Alternative Vendor or Null"]
    Replacement --> Costs["Cost Structure"]
    Costs --> CurrentTotal["Current Total"]
    Costs --> AlternativeTotal["Alternative Total"]
    Costs --> Savings["Total Savings"]
```

## Recommendation Modeling

### Margin Report Recommendation

`MarginReportRecommendation` represents one AI-generated recommendation card. It has two required presentation fields:

- `title`: the recommendation heading.
- `body`: the explanatory recommendation content.

It also supports optional or explicitly null metadata:

- `metric_label`: the label for a supporting metric.
- `metric_value`: the formatted value for that metric.
- `icon`: a glyph name used by OpenFrame recommendation cards.

The optional and nullable distinction is deliberate. A producer may omit metadata entirely, or it may return `null` to represent an explicitly unavailable value. Consumers should handle both cases without rendering empty metric or icon containers.

A `MarginReport` keeps strategic recommendations and OpenFrame recommendations in separate arrays. This allows clients to render different sections or presentation treatments without losing the common recommendation shape.

## Stack Selection Mapping

### Stack Slug Map

`StackSlugMap` is a nested record:

```typescript
Record<string, Record<string, string | null>>
```

Its conceptual structure is:

```text
category slug -> subcategory slug -> vendor slug or null
```

The map represents the shape built from stack selections when the margin-analysis trigger prepares a report request. A `null` vendor slug means that the wizard left the corresponding slot empty. Because the keys are dynamic strings, the type supports arbitrary categories and subcategories without requiring the report module to know the catalog in advance.

The same mapping shape is used for three distinct payload fields:

- `currentStack`: the user's current vendor selections.
- `manualAltMap`: alternatives selected manually by the user.
- `aiAltMap`: alternatives proposed by an AI workflow.

Keeping these maps structurally identical makes them easy to compare while preserving their different origins.

## Generated Report Contract

### Margin Report

`MarginReport` is the read model returned after report generation. It contains:

- `id`: the report identifier.
- `cost_structure`: aggregate costs and savings.
- `strategic_recommendations`: recommendations focused on strategic findings.
- `openframe_recommendations`: recommendations intended for OpenFrame-specific presentation or guidance.
- `replacements`: current-to-alternative vendor comparisons.
- `created_at`: the report creation timestamp as a string.

The following fields are optional:

- `msp_profile`: the MSP context associated with the report.
- `share_token`: a token used by a sharing workflow.
- `is_public`: whether the report is publicly accessible.

The optional publication fields allow the same report model to represent both a newly generated private report and a report that has entered a sharing flow. The type does not require a share token when a report is private, nor does it guarantee that a public report has a token; those cross-field rules must be enforced by the publishing workflow.

```mermaid
flowchart TD
    Report["Margin Report"] --> Identity["Identity and Timestamp"]
    Report --> Aggregate["Aggregate Cost Structure"]
    Report --> RecommendationGroups["Recommendation Groups"]
    RecommendationGroups --> Strategic["Strategic Recommendations"]
    RecommendationGroups --> OpenFrame["OpenFrame Recommendations"]
    Report --> ReplacementRows["Replacement Rows"]
    Report --> Sharing["Optional Sharing Metadata"]
    Sharing --> Token["Share Token"]
    Sharing --> PublicFlag["Public Flag"]
```

## Report Creation Contract

### Create Margin Report Payload

`CreateMarginReportPayload` describes the request assembled when the margin-analysis wizard triggers report generation. Its fields are:

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `mspProfile` | `MSP` | Yes | MSP context used to evaluate the stack and report. |
| `user` | `UserProfile` | No | Optional user context for personalization or workflow metadata. |
| `stack` | `UserStack` | Yes | The user's selected stack model. |
| `currentStack` | `StackSlugMap` | Yes | Current category, subcategory, and vendor selections. |
| `manualAltMap` | `StackSlugMap` | Yes | User-selected alternative vendor mappings. |
| `aiAltMap` | `StackSlugMap` | Yes | AI-proposed alternative vendor mappings. |
| `stackVendorsToSlugs` | `StackVendorSelection[]` | Yes | Vendor selections normalized into stack and slug-oriented records. |

The interface includes a comment indicating that additional dynamic AI prompt fields may be added. Consumers should avoid assuming that the listed fields are the complete prompt payload when integrating with the generation boundary.

## End-to-End Data Flow

The expected flow starts with stack selection and ends with a report view or sharing operation. The Types Report module supplies the contracts at each typed boundary but does not implement the transitions.

```mermaid
sequenceDiagram
    participant User as User
    participant Wizard as Margin Analysis Wizard
    participant Payload as Report Payload
    participant Generator as Report Generation Workflow
    participant View as Report View
    User->>Wizard: Select current and alternative vendors
    Wizard->>Payload: Assemble stack maps and profile context
    Payload->>Generator: Submit CreateMarginReportPayload
    Generator-->>Wizard: Return MarginReport
    Wizard->>View: Render costs, replacements, and recommendations
    View->>View: Apply optional sharing metadata when available
```

## Nullability And Optionality

The module uses `null` and optional properties for different modeling purposes:

- A nullable vendor in a replacement row means that a comparison side is known to be empty or unresolved.
- A nullable recommendation metric or icon means that the producer explicitly has no value for that metadata.
- An optional recommendation metric or icon means that the producer may omit the property entirely.
- An optional `user` in the creation payload means generation can proceed without user-specific context.
- Optional report sharing fields mean a report may exist before it is published or shared.

Renderers should use defensive checks for all nullable and optional values. They should not manufacture vendor, metric, token, or publication values merely to satisfy the display layer.

## Integration Guidance

### For Producers

When creating a payload:

1. Preserve the distinction between current, manually selected, and AI-selected mappings.
2. Use `null` for an intentionally empty category or subcategory slot rather than an invented vendor slug.
3. Keep vendor selections consistent with `stackVendorsToSlugs` so the generation workflow can resolve them.
4. Treat user context as optional and avoid requiring it in flows that operate only on MSP and stack data.

When returning a report:

1. Populate all aggregate cost fields with numbers.
2. Keep strategic and OpenFrame recommendation arrays separate.
3. Use nullable vendor fields for unresolved comparison sides.
4. Provide sharing metadata only when the sharing workflow has established it.

### For Consumers

Report views should:

- Render aggregate totals from `cost_structure`.
- Iterate over `replacements` without assuming both vendor sides are present.
- Render recommendation metrics and icons only when values are present and non-null.
- Treat `created_at` as a serialized timestamp and format it at the presentation boundary.
- Avoid exposing `share_token` directly unless the surrounding sharing flow explicitly requires it.

## Design Constraints

The Types Report module intentionally leaves several policies to its callers:

- Currency and billing-period interpretation for numeric costs.
- Validation of savings arithmetic.
- Validation of vendor slug existence.
- Authorization for public report access.
- The relationship between `is_public` and `share_token`.
- The exact contents of dynamic AI prompt fields.

This keeps the module reusable across wizard, data-access, API, and presentation code while ensuring that shared report data has one canonical TypeScript shape.

## Summary

Types Report is the contract layer for margin-analysis reporting in the frontend core library. It connects wizard input to generated report output through reusable types for stack slug mappings, vendor replacements, cost structures, recommendation cards, report metadata, and optional sharing state. Its strongest guarantees are structural: it standardizes how report data is exchanged while leaving business calculations, persistence, authorization, and rendering decisions to the workflows that consume these contracts.
