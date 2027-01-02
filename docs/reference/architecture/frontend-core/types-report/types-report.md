# Types Report

The Types Report module defines the TypeScript contracts used by the margin-analysis workflow in OpenFrame Frontend Core. It describes the input submitted when a margin report is generated, the normalized cost and vendor replacement data returned by that workflow, and the recommendation cards displayed to users.

The module is type-only: it contains interfaces and type aliases rather than executable report-generation logic. Report creation, vendor lookup, stack selection, AI prompt construction, persistence, and presentation are implemented by consumers of these contracts.

## Purpose and Scope

The Types Report module provides a shared vocabulary for five related concerns:

- **Report generation input** through `CreateMarginReportPayload`.
- **Report identity and lifecycle metadata** through `MarginReport`.
- **Cost comparison** through `MarginReportCostStructure`.
- **Current-to-alternative vendor substitutions** through `MarginReportReplacementEntry`.
- **AI-generated narrative cards** through `MarginReportRecommendation`.

It also defines two supporting shapes:

- `MarginReportVendor`, a vendor projection that omits audit columns from `Vendor`.
- `StackSlugMap`, the nested category and subcategory mapping used to represent selected and proposed vendors.

## Module Position in the Frontend

The module belongs to the `openframe-frontend-core` package and acts as a boundary between the margin-analysis wizard, data-access utilities, AI-assisted report generation, and report-oriented UI components.

```mermaid
flowchart LR
    Wizard["Margin Analysis Wizard"] -->|"CreateMarginReportPayload"| ReportService["Report Generation Boundary"]
    ReportService -->|"MarginReport"| ReportView["Margin Report View"]
    ReportService --> VendorData["Vendor Data Access"]
    VendorData -->|"MarginReportVendor"| ReportService
    StackTypes["Stack Types"] -->|"MSP, UserStack, StackVendorSelection"| Wizard
    UserTypes["User Types"] -->|"UserProfile"| Wizard
    VendorTypes["Vendor Types"] -->|"Vendor"| ReportService
```

The diagram shows type relationships, not concrete runtime calls. The module supplies the contracts that allow these boundaries to remain consistent as the workflow evolves.

## Type Inventory

| Type | Kind | Role |
| --- | --- | --- |
| `MarginReportCostStructure` | Interface | Aggregates current cost, alternative cost, and savings. |
| `MarginReportVendor` | Type alias | Vendor data returned by the lightweight report-oriented selection. |
| `MarginReportReplacementEntry` | Interface | Describes one current vendor and its proposed alternative. |
| `MarginReportRecommendation` | Interface | Represents one strategic or OpenFrame recommendation card. |
| `StackSlugMap` | Type alias | Maps category slugs to subcategory slugs and vendor slugs. |
| `MarginReport` | Interface | Complete generated report returned to the frontend. |
| `CreateMarginReportPayload` | Interface | Input submitted to trigger report generation. |

## Input Contract: Create Margin Report Payload

`CreateMarginReportPayload` models the request assembled by the margin-analysis wizard. Its required fields provide the complete stack context needed to compare the user's current choices with alternatives:

- `mspProfile: MSP` identifies the managed service provider profile involved in the analysis.
- `user?: UserProfile` optionally supplies the requesting user's profile.
- `stack: UserStack` represents the selected or assembled user stack.
- `currentStack: StackSlugMap` identifies the current vendor selection by category and subcategory.
- `manualAltMap: StackSlugMap` contains alternatives selected manually.
- `aiAltMap: StackSlugMap` contains alternatives proposed by AI or another automated process.
- `stackVendorsToSlugs: StackVendorSelection[]` carries the stack vendor selections needed to resolve vendor records.

The interface includes a comment noting that additional dynamic AI prompt fields may be added. Consumers should therefore avoid assuming that this payload is a permanently closed schema when forwarding it to a report-generation boundary.

### Stack Slug Map

`StackSlugMap` has a two-level record structure:

```typescript
type StackSlugMap = Record<string, Record<string, string | null>>;
```

The outer key is a category slug. The inner key is a subcategory slug. The inner value is a vendor slug or `null` when the wizard leaves that slot empty. This allows the same shape to represent the current stack, manually chosen alternatives, and AI-proposed alternatives without introducing separate schemas for each source.

```mermaid
flowchart TD
    Payload["Create Margin Report Payload"] --> Current["Current Stack Map"]
    Payload --> Manual["Manual Alternative Map"]
    Payload --> Automated["AI Alternative Map"]
    Current --> Category["Category Slug"]
    Manual --> Category
    Automated --> Category
    Category --> Subcategory["Subcategory Slug"]
    Subcategory --> VendorSlug["Vendor Slug or Null"]
```

## Report Result Contract

`MarginReport` is the top-level result consumed after report generation. It combines financial analysis, recommendations, replacement opportunities, and optional context:

- `id: string` uniquely identifies the generated report.
- `cost_structure: MarginReportCostStructure` summarizes the financial comparison.
- `strategic_recommendations: MarginReportRecommendation[]` contains strategic guidance.
- `openframe_recommendations: MarginReportRecommendation[]` contains recommendations specifically associated with OpenFrame.
- `replacements: MarginReportReplacementEntry[]` lists current-to-alternative vendor comparisons.
- `msp_profile?: MSP` optionally carries the analyzed MSP profile.
- `share_token?: string` optionally supports a shareable report reference.
- `is_public?: boolean` optionally indicates whether the report is publicly accessible.
- `created_at: string` records when the report was created.

The required fields define the core report payload. The optional fields allow a report to be returned in contexts where profile enrichment or public sharing is not available or not requested.

## Cost Structure and Replacement Model

`MarginReportCostStructure` is the common financial primitive used by the report and each replacement entry:

```typescript
interface MarginReportCostStructure {
  total_current: number;
  total_alternative: number;
  total_savings: number;
}
```

The three values express the comparison from the current state to an alternative state. The module does not specify a currency, precision, rounding strategy, or whether the values represent monthly, annual, or another billing period. Those conventions must be established by the report-generation and presentation layers.

`MarginReportReplacementEntry` combines two optional vendor projections with a required cost structure:

```typescript
interface MarginReportReplacementEntry {
  current_vendor: MarginReportVendor | null;
  alternative_vendor: MarginReportVendor | null;
  cost_structure: MarginReportCostStructure;
}
```

Both vendor sides can be `null`. This supports incomplete selections, unmatched vendors, or recommendations where only one side of the comparison is available. Consumers should check for `null` before rendering vendor details or constructing vendor links.

### Vendor Projection

`MarginReportVendor` is defined as:

```typescript
type MarginReportVendor = Omit<Vendor, 'created_by' | 'updated_by'>;
```

The projection intentionally removes the two audit columns from the general `Vendor` type. The source comment identifies this as the shape returned by `getVendorsBySlugs(slugs, true)`, a lightweight vendor selection used by the report workflow. This keeps report payloads focused on vendor information needed for comparison while avoiding audit metadata that the lightweight query omits.

## Recommendation Cards

`MarginReportRecommendation` models one AI-generated recommendation card shared by the strategic and OpenFrame recommendation arrays:

```typescript
interface MarginReportRecommendation {
  title: string;
  body: string;
  metric_label?: string | null;
  metric_value?: string | null;
  icon?: string | null;
}
```

The required `title` and `body` fields provide the card's primary content. The optional metric fields allow a card to display a highlighted value without requiring every recommendation to have a metric. The optional `icon` field supplies a glyph name for OpenFrame recommendation cards.

The use of both `undefined` and `null` as permitted states is significant for consumers:

- `undefined` generally means the property was not supplied.
- `null` can represent an explicitly absent metric or icon from an API response.
- Rendering code should treat both states as “no optional value” unless the transport layer distinguishes them.

## Data Flow

The following flow describes how the contracts fit together from user selection through report presentation:

```mermaid
sequenceDiagram
    participant User as User
    participant Wizard as Margin Analysis Wizard
    participant Boundary as Report Generation Boundary
    participant Vendors as Vendor Data Access
    participant Result as Report View
    User->>Wizard: Select current stack and alternatives
    Wizard->>Boundary: Submit CreateMarginReportPayload
    Boundary->>Vendors: Resolve vendor slugs
    Vendors-->>Boundary: Return lightweight vendor projections
    Boundary-->>Result: Return MarginReport
    Result->>Result: Render cost structure
    Result->>Result: Render replacement entries
    Result->>Result: Render recommendation cards
```

This flow intentionally separates the input and output models. `CreateMarginReportPayload` carries selections and profile context into the boundary, while `MarginReport` carries calculated results and presentation-ready content back to the frontend.

## Component Interaction Model

The report is composed from reusable nested types rather than one large unstructured object:

```mermaid
flowchart TD
    Report["MarginReport"] --> Costs["MarginReportCostStructure"]
    Report --> Strategic["Strategic Recommendations"]
    Report --> OpenFrame["OpenFrame Recommendations"]
    Report --> Replacements["Replacement Entries"]
    Strategic --> Recommendation["MarginReportRecommendation"]
    OpenFrame --> Recommendation
    Replacements --> Replacement["MarginReportReplacementEntry"]
    Replacement --> CurrentVendor["Current MarginReportVendor or Null"]
    Replacement --> AlternativeVendor["Alternative MarginReportVendor or Null"]
    Replacement --> ReplacementCosts["MarginReportCostStructure"]
```

This composition enables consumers to reuse the same cost and recommendation contracts in multiple report sections while preserving a consistent shape for API responses and UI props.

## Validation and Consumer Guidance

The module defines structural types but does not perform runtime validation. Consumers should apply the following checks at system boundaries:

1. **Validate numeric values.** Confirm that cost fields are finite numbers and use the expected currency and billing period.
2. **Handle absent vendors.** A replacement may have a missing current vendor, alternative vendor, or both.
3. **Treat optional metadata as optional.** Do not require `msp_profile`, `share_token`, or `is_public` unless the calling workflow explicitly guarantees them.
4. **Render optional recommendation details conditionally.** Metrics and icons may be omitted or explicitly set to `null`.
5. **Preserve slug hierarchy.** When constructing `StackSlugMap`, keep category and subcategory keys separate and preserve `null` for empty wizard slots.
6. **Keep vendor projections compatible.** Code using `MarginReportVendor` must not depend on `created_by` or `updated_by`, because those fields are intentionally excluded.
7. **Avoid deriving business rules from names alone.** The type definitions do not specify whether savings are positive-only, how alternatives are ranked, or which billing period applies.

## Dependency Boundaries

The module imports three type families from neighboring source files in `openframe-frontend-core`:

- `MSP`, `StackVendorSelection`, and `UserStack` from the stack types.
- `UserProfile` from the user types.
- `Vendor` from the vendor types.

These dependencies are type-only imports. They establish compile-time compatibility without adding runtime module dependencies to the report type file.

```mermaid
flowchart LR
    Stack["Stack Types"] --> TypesReport["Types Report"]
    User["User Types"] --> TypesReport
    Vendor["Vendor Types"] --> TypesReport
    TypesReport --> Consumers["Wizard, Data Access, and Report UI"]
```

## Design Considerations

### Shared Shape for Manual and AI Alternatives

Manual and AI alternatives both use `StackSlugMap`. This reduces branching in downstream code and lets the report-generation boundary compare alternatives from different sources using one traversal strategy.

### Lightweight Vendor Data

The `MarginReportVendor` projection documents a deliberate payload boundary. Vendor comparison needs vendor details, but report responses do not need the audit columns excluded by the lightweight selection.

### Separate Recommendation Channels

Strategic and OpenFrame recommendations share a card structure but remain separate arrays. Consumers can render them in different sections, apply different ordering or styling, and still rely on one recommendation contract.

### Optional Sharing Metadata

Sharing fields are optional on `MarginReport`, allowing the same report model to support private, unsaved, or non-shareable contexts without creating separate result interfaces.

## Extension Guidelines

When extending the module:

- Add fields to the smallest relevant nested type rather than placing section-specific data directly on `MarginReport`.
- Preserve nullable vendor fields because incomplete comparisons are represented explicitly.
- Keep input-only fields on `CreateMarginReportPayload` and result-only fields on `MarginReport`.
- Document units and semantics for new numeric fields, especially cost and savings values.
- Prefer reusing types from the stack, user, and vendor modules instead of duplicating their structures.
- Consider backward compatibility for consumers of the published `@flamingo-stack/openframe-frontend-core` package.

## Summary

The Types Report module is the shared type contract for margin analysis. It receives MSP, user, stack, and vendor-selection context through `CreateMarginReportPayload`, represents nested vendor and cost comparisons through `MarginReportReplacementEntry`, exposes reusable AI recommendation cards through `MarginReportRecommendation`, and returns the complete analysis through `MarginReport`. Its primary value is consistency: the wizard, report-generation boundary, vendor data access, and report UI can exchange the same well-defined structures without duplicating domain models.