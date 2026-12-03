# Types Trust Center

The Types Trust Center module defines the shared, server-safe TypeScript contract for the public Trust Center experience. It describes the sanitized payload published by the hub, the vocabulary used by page and chat surfaces, framework monitoring status, public documents, subprocessors, AI governance statements, FAQs, and the server-backed controls search.

The module is implemented in `openframe-frontend-core/src/types/trust-center.ts`. It contains no React or DOM dependencies. The hub can use its types and helpers when producing the `/api/trust-center` projection, while the frontend can use the same contract to render the Trust Center page, embedded views, PDFs, and chat cards consistently.

## Purpose And Boundaries

Types Trust Center is a presentation and integration contract, not a compliance database. Its design deliberately separates publication policy from rendering:

- The hub projects Vanta data into a public-safe payload before it reaches this module.
- Only passing controls are exposed through the public contract.
- Percent completion is included only when the hub has decided it is publishable.
- Totals, failing controls, owners, people, and remediation text are not represented.
- The module does not claim certification status. A framework is either monitored by Vanta or shown as planned.
- Controls are filtered by the server endpoint rather than by page-local state.

The result is one vocabulary shared by the public page, embedded page, PDF generation, route handlers, and chat mapping surfaces.

## Architecture Overview

```mermaid
flowchart LR
    Vanta["Vanta snapshot"] --> Projection["Hub public-safe projection"]
    Projection --> Contract["Types Trust Center contract"]
    Contract --> Page["Trust Center page"]
    Contract --> Chat["Trust Center chat card"]
    Contract --> Pdf["Trust Center PDF"]
    Contract --> Embed["Embedded Trust Center"]
    Page --> Controls["Server controls endpoint"]
    Embed --> Controls
```

The contract is the boundary between source data and public surfaces. Consumers should use the exported constants and helpers rather than reproducing route paths, labels, cache durations, monitoring wording, or control-query behavior.

## Core Data Model

### Public Trust Center Payload

`TrustCenterPublic` is the top-level response model. It contains:

- `frameworks`: compliance frameworks and their monitoring state.
- `controlDomains`: published controls grouped by human-readable domain.
- `policies`: names of approved policies only.
- `documents`: public or request-only Trust Center resources.
- `subprocessors`: service providers, purposes, descriptions, locations, and links.
- `aiPractices`: AI-related FAQ statements, including an optional commitment marker.
- `faqs`: general FAQ entries imported from the shared FAQ type.
- `checkedAt`: the most recent passing test-run instant, or a pull-time fallback.
- `syncedAt`: the start time of the last successful Vanta synchronization.
- `monitoredWindowMs`: the freshness window used by the client monitoring rule.
- `connected`: whether Vanta is connected and has a usable configuration.
- `dataSource`: the named source and optional logo used by attribution UI.
- `documentRequestCategory`: a serving-platform help category for document requests.

The payload intentionally exposes timestamps and freshness metadata so that clients can make a time-aware monitoring statement without fabricating a status from a cached response.

### Frameworks And Monitoring

`TrustCenterFramework` represents a framework listed by the company's Vanta Trust Center. Its `standard` value can identify a recognized standard such as `soc2`; `description` contains the Vanta description; and `monitoring` is either `monitored` or `not_monitored`.

A monitored framework may include Vanta's numeric `percent` completion. The module treats this as completion of controls, not certification. The `trustFrameworkBadge` helper produces either a completion label such as `16% complete` or the planned label. `trustFrameworksSummary` joins those labels into the compact summary used by chat and retrieval surfaces.

The vocabulary is centralized in `TRUST_FRAMEWORK_MONITORING`:

| State | Display label | Color token | Icon token |
| --- | --- | --- | --- |
| `monitored` | Monitored | `cyan` | `shield-check` |
| `not_monitored` | Planned | `pinkSoft` | `file-shield` |

`trustFrameworkMonitoringEntry` resolves a state to its display metadata and falls back to the planned entry when an unknown value reaches the helper.

### Controls

Controls are represented in two layers:

- `TrustCenterControl` contains an identifier, name, and optional description.
- `TrustCenterControlDomain` groups controls under a human-readable domain.

`TrustCenterControlsPage` is the response from the server-side controls endpoint. It includes the selected `domain`, normalized `query`, matching `categories`, matching `controls`, and the `total` number of published controls across all categories. The response's normalized query allows the client to recognize a late response belonging to an older search term.

`TrustCenterControlCategory` provides a domain and count for category navigation. The server decides which categories remain visible and which controls are returned for the selected category. The page should render the endpoint response rather than apply a second, potentially inconsistent filter.

### Documents And Subprocessors

`TrustCenterDocument` distinguishes two access modes:

- `public`: a document can open directly through `externalUrl`, or through the hub's document route when it is a file.
- `request`: the document is available through the access-request flow and has no direct public URL.

`TrustCenterSubprocessor` captures the provider name, processing purpose, description, location, website URL, and an optional `logoUrl`. The hub supplies the logo URL because the upstream Vanta API does not carry a logo for the subprocessor.

### AI Practices And FAQs

`TrustCenterAiPractice` models an AI-category FAQ from Vanta. `label` is the question, `value` is the stored answer, and `commitment` identifies the first statement in the category when it is the headline data-use commitment.

The AI section follows Subprocessors in the standard page order because its statements explain how data is used by processors, including AI providers. General FAQs are represented separately through the shared `Faq` type in `TrustCenterPublic.faqs`.

## Shared Vocabulary And Routes

The module exports the values that keep all surfaces aligned:

| Export | Meaning |
| --- | --- |
| `TRUST_CENTER_TITLE` | Shared product title, `Trust Center` |
| `TRUST_CENTER_TAGLINE` | Shared tagline, `Security, privacy and AI governance.` |
| `TRUST_CENTER_API_PATH` | Base API path, `/api/trust-center` |
| `TRUST_CENTER_PAGE_PATH` | Default page path, `/trust-center` |
| `TRUST_CENTER_CACHE_SECONDS` | API and visible-page freshness period, 300 seconds |
| `TRUST_CENTER_DOCUMENT_CACHE_SECONDS` | Document-file freshness period, 3,600 seconds |
| `TRUST_CENTER_CARD_ID` | Chat card identifier, `main` |
| `TRUST_CENTER_DOCUMENT_TYPE` | Chat document type, `trust_center` |
| `TRUST_CENTER_SECTIONS` | Ordered section and anchor vocabulary |
| `TRUST_CENTER_DOMAIN_PARAM` | Controls category parameter, `domain` |
| `TRUST_CENTER_SEARCH_PARAM` | Controls search parameter, `q` |
| `TRUST_CENTER_SEARCH_MAX_CHARS` | Maximum accepted search length, 100 characters |
| `TRUST_CENTER_SEARCH_DEBOUNCE_MS` | Search request delay, 250 milliseconds |

The standard section order is Compliance, Controls, Documents, Subprocessors, AI & data use, Contact, and FAQ. Contact is always included when calculating visible sections; all other sections are omitted when their corresponding collection is empty.

## Data Flow

```mermaid
flowchart TD
    Source["Vanta data"] --> Safe["Public-safe projection"]
    Safe --> Payload["TrustCenterPublic"]
    Payload --> Freshness["Client freshness evaluation"]
    Payload --> Sections["Visible section selection"]
    Payload --> Documents["Document URL resolution"]
    Payload --> Summary["Framework summary"]
    Freshness --> Claim["Monitoring claim"]
    Sections --> Render["Page and PDF sections"]
    Documents --> Render
    Summary --> Render
```

The public payload is designed to be safe to cache. A cached payload does not itself claim that monitoring is currently active; the client evaluates `syncedAt` against the current clock and `monitoredWindowMs` after mount.

## Monitoring Status

### Framework Monitoring

Framework monitoring is a property of each framework and is not a certification assertion. `trustFrameworkBadge` displays Vanta completion only when the framework is `monitored` and `percent` is numeric. Otherwise, it returns the framework's vocabulary label, normally `Planned`.

### Live Trust Center Monitoring

`isTrustCenterMonitored` applies the following rule:

1. Return `false` when `connected` is false or `syncedAt` is absent.
2. Parse `syncedAt` as an ISO timestamp.
3. Return `false` for an invalid timestamp.
4. Return true when the elapsed time is less than or equal to `monitoredWindowMs`.

`trustCenterMonitoringStatus` converts that result into shared UI wording:

| Condition | Status | Label |
| --- | --- | --- |
| Vanta is not connected | `missing` | Live control monitoring is not enabled yet |
| Connected and within the freshness window | `success` | Controls continuously monitored |
| Connected but outside the freshness window | `pending` | Monitoring paused |

The page evaluates this after mounting, using its own clock. PDF generation uses the same helper and wording so the two surfaces do not disagree about the claim.

## Section Visibility

`visibleTrustCenterSections` is the single rule for page and PDF section inclusion. It preserves `TRUST_CENTER_SECTIONS` order and checks whether each relevant collection has content:

- Compliance appears when frameworks exist.
- Controls appears when control domains exist.
- Documents appears when documents exist.
- Subprocessors appears when subprocessors exist.
- AI & data use appears when AI practices exist.
- FAQ appears when FAQs exist.
- Contact always appears.

```mermaid
flowchart TD
    Start["TrustCenterPublic collections"] --> Check["Check each section collection"]
    Check --> Content{{"Has published content?"}}
    Content -->|"Yes"| Include["Include section in canonical order"]
    Content -->|"No"| Omit["Omit section"]
    Check --> Contact["Always include Contact"]
    Include --> Output["Visible section list"]
    Omit --> Output
    Contact --> Output
```

This prevents empty navigation entries and keeps the sticky section rail, page body, and PDF structure synchronized.

## Document And PDF URL Resolution

The URL helpers accept an `endpoint`, which may already contain a query string because it can represent an embed proxy.

`trustCenterDocumentUrl` resolves a public document as follows:

1. Return `null` for request-only documents.
2. Return `externalUrl` when the document is a public external link.
3. Otherwise append `documents/{encoded-id}` beside the endpoint path and preserve the endpoint query string.

`trustCenterPdfUrl` appends `pdf` beside the endpoint path using the same query-preservation behavior. This allows the default page, embedded page, and proxied page to share URL construction without hard-coding host-specific routes.

```mermaid
flowchart LR
    Endpoint["Page endpoint"] --> Split["Separate path and query"]
    Split --> Public{{"Public document?"}}
    Public -->|"No"| Request["Return null"]
    Public -->|"External URL"| External["Return externalUrl"]
    Public -->|"Hub file"| File["Append documents/{id}"]
    Split --> Pdf["Append pdf for PDF download"]
```

## Server-Side Controls Search

Controls search is deliberately server-side. The page sends one request for each category switch or debounced search rather than filtering its complete control set locally.

### Query Normalization

`normalizeTrustControlQuery` trims the input and caps it at `TRUST_CENTER_SEARCH_MAX_CHARS`, which is 100 characters. Null, undefined, and whitespace-only input become an empty string.

`trustControlQueryMatcher` returns `null` for an empty query. Otherwise it creates a case-insensitive, Unicode-aware regular expression from an escaped query. Escaping prevents user input from becoming regular-expression syntax. Matching is performed against the original text rather than a separately lowercased string so match offsets remain aligned for Unicode characters whose case conversion can change string length.

`filterTrustControlDomains` is the filtering primitive used by the server-side convention. It matches a control's name or description, preserves matching controls within their original domains, and removes empty domains. With no query it returns the domains without filtering.

### Controls URL Construction

`trustCenterControlsUrl` constructs the controls route beside the supplied endpoint:

- It preserves any existing endpoint query parameters.
- It sets `domain` when a domain is supplied.
- It normalizes `query` and sets `q` only when the normalized value is non-empty.
- It returns the path with its serialized query string.

```mermaid
sequenceDiagram
    participant User as User
    participant Page as Trust Center page
    participant Route as Controls endpoint
    participant Data as Published controls
    User->>Page: Select domain or type search text
    Page->>Page: Trim and cap query
    Page->>Route: Request controls with domain and q
    Route->>Data: Filter names and descriptions
    Data-->>Route: Matching categories and controls
    Route-->>Page: TrustCenterControlsPage
    Page-->>User: Render categories, counts, and controls
```

The 250-millisecond debounce reduces requests during typing. The response's `query` field lets the page identify a response that no longer corresponds to the current input.

## Integration Patterns

### Page And Embedded Views

A page or embed should:

1. Fetch the public payload from `TRUST_CENTER_API_PATH` or a host-provided endpoint.
2. Use `visibleTrustCenterSections` for navigation and content inclusion.
3. Use `trustCenterMonitoringStatus` after mount for the live monitoring statement.
4. Use the URL helpers for documents and PDF downloads.
5. Use `trustCenterControlsUrl` for controls navigation and search.
6. Render only the controls returned by the controls endpoint.

### Chat Card And Retrieval Surfaces

The chat card uses `TRUST_CENTER_CARD_ID`, `TRUST_CENTER_DOCUMENT_TYPE`, `TRUST_CENTER_PAGE_PATH`, and `trustFrameworksSummary` to identify and summarize the Trust Center. This keeps chat links and framework language consistent with the full page.

### Hub Projection

The hub owns publication policy and should produce a `TrustCenterPublic` payload that obeys the module's safety assumptions. In particular, it should not add unpublished controls, failing-control details, internal ownership data, or remediation content to the wire shape.

## Invariants And Edge Cases

- A disconnected Trust Center is never reported as actively monitored.
- A missing or invalid synchronization timestamp produces a non-success monitoring result.
- A monitored framework without a numeric percentage uses the monitored vocabulary fallback rather than displaying an invalid completion value.
- A request-only document never receives a direct URL from `trustCenterDocumentUrl`.
- Document IDs are URI encoded before they are added to a path.
- Existing endpoint query parameters survive document, PDF, and controls URL construction.
- Empty control searches return all published domains and controls from the server response.
- Matching is case-insensitive and Unicode-aware, while user input is escaped as a literal search string.
- Empty sections are omitted except for Contact.
- The public model contains no representation for failing controls, control totals, owners, people, or remediation text.

## Operational Summary

Types Trust Center is a compact contract module with three responsibilities:

1. Define the sanitized Trust Center data model.
2. Centralize vocabulary, routes, freshness values, and section ordering.
3. Provide deterministic helpers for monitoring claims, summaries, visibility, URL construction, and server-side control search.

Keeping these decisions in one server-safe module prevents the page, PDF, embed, and chat surfaces from drifting apart while preserving the boundary between private compliance data and the public Trust Center experience.
