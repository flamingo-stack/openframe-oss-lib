# Types Trust Center

The Types Trust Center module defines the server-safe TypeScript contract and shared vocabulary for OpenFrame's public Trust Center. It is the boundary between the hub's `/api/trust-center` projection and the frontend `TrustCenterPage`, including the data published from Vanta, monitoring status, public document links, controls search, framework summaries, and section visibility.

The module is intentionally declarative. It does not render React, access the DOM, or decide publication policy. Instead, it provides the stable shapes, constants, URL builders, normalization rules, and presentation helpers that keep the page, PDF, chat card, SEO metadata, and embed surfaces consistent.

Source: [`openframe-frontend-core/src/types/trust-center.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/trust-center.ts)

## Module Responsibilities

Types Trust Center has four closely related responsibilities:

1. **Describe the public payload.** `TrustCenterPublic` contains only data approved for publication, such as passing controls, public documents, subprocessors, AI practices, and FAQs.
2. **Centralize Trust Center vocabulary.** Constants define section order, route paths, cache windows, card identity, document type, title, and tagline.
3. **Keep derived behavior deterministic.** Helpers calculate monitoring status, framework badges, framework summaries, visible sections, document URLs, PDF URLs, and control endpoint URLs.
4. **Define server-side search semantics.** Query normalization and matching establish the same trimming, length cap, case-insensitive matching, and escaping rules for controls search.

Publication policy remains hub-side. The module describes the wire contract; it does not expose failing controls, totals of failing controls, owners, people, or remediation text.

## Architecture Overview

```mermaid
flowchart LR
    Vanta["Vanta Trust Center Data"] --> Projection["Hub Trust Center Projection"]
    Projection --> Contract["Trust Center Types Contract"]
    Contract --> Page["Trust Center Page"]
    Contract --> Pdf["Trust Center PDF"]
    Contract --> Chat["Trust Center Chat Card"]
    Contract --> Embed["Embedded Trust Center"]
    Page --> Controls["Controls Endpoint"]
    Embed --> Controls
```

The hub converts Vanta data into a public-safe projection. Consumers import the contract from the frontend core package and use the same vocabulary to present that projection. Controls are intentionally fetched separately so the server owns category selection, counts, filtering, and the controls shown for a selected domain.

## Public Data Model

### Trust Center Public

`TrustCenterPublic` is the top-level payload. Its fields are:

| Field | Type | Purpose |
| --- | --- | --- |
| `frameworks` | `TrustCenterFramework[]` | Compliance frameworks and their Vanta monitoring state. |
| `controlDomains` | `TrustCenterControlDomain[]` | Published controls grouped by human-readable domain. |
| `policies` | `string[]` | Names of approved policies only. |
| `documents` | `TrustCenterDocument[]` | Public documents and documents available through an access request. |
| `subprocessors` | `TrustCenterSubprocessor[]` | Subprocessors listed by the company's Trust Center. |
| `aiPractices` | `TrustCenterAiPractice[]` | AI-related FAQ statements from the Trust Center. |
| `faqs` | `Faq[]` | General Trust Center frequently asked questions. |
| `checkedAt` | `string \| null` | ISO instant for the latest passing test run, or the pull time fallback. |
| `syncedAt` | `string \| null` | ISO instant when the last successful Vanta pull began. |
| `monitoredWindowMs` | `number` | Client-side freshness window for monitoring claims. |
| `connected` | `boolean` | Whether Vanta is connected and has usable configuration. |
| `dataSource` | `TrustCenterDataSource` | Name and optional logo of the monitoring data source. |
| `documentRequestCategory` | `string` | Serving-platform category used when requesting a restricted document. |

The payload deliberately contains publication-safe data rather than the full source system model. A consumer should not infer certification from a framework's monitoring state: Vanta monitoring is represented, but certification status is not claimed.

### Frameworks and Monitoring

`TrustCenterFramework` identifies a framework using its `id`, display `label`, Vanta `standard`, optional `description`, and `monitoring` state. The monitoring union has two values:

- `monitored`: Vanta monitors the framework and `percent` may contain completion from 0 through 100.
- `not_monitored`: the framework is listed but not currently monitored, and is presented as `Planned`.

`TRUST_FRAMEWORK_MONITORING` is the single source of label, color, and icon metadata. `trustFrameworkMonitoringEntry` resolves a state to that metadata and falls back to the planned entry if an unexpected value reaches runtime.

`trustFrameworkBadge` produces either a completion label such as `16% complete` or the monitoring label `Planned`. `trustFrameworksSummary` joins framework labels and badges with a middle dot for compact surfaces such as chat cards and retrieval mappings.

```mermaid
flowchart TD
    Framework["Trust Center Framework"] --> State{"Monitoring State"}
    State -->|"monitored with percent"| Complete["Percent Complete Badge"]
    State -->|"not monitored"| Planned["Planned Badge"]
    Complete --> Summary["Framework Summary"]
    Planned --> Summary
```

### Controls

A `TrustCenterControl` contains an `id`, `name`, and optional `description`. Controls are grouped into `TrustCenterControlDomain` objects, each with a display `domain` and a list of controls.

Only controls returned by the server are rendered. The contract comments establish a publication boundary: controls on the wire are passing controls, and the payload has no failing counts, control owners, or remediation text.

`TrustCenterControlsPage` is the response for a controls request:

- `domain` identifies the category answered, or is `null` when no categories exist.
- `query` is the normalized query used to produce the response.
- `categories` contains category names and matching counts.
- `controls` contains the controls for the selected category that match the query.
- `total` is the number of all published controls across categories, supporting messages such as `2 of N match`.

`TrustCenterControlCategory` stores a domain and its count. Empty categories are omitted from filtered results.

### Documents and Subprocessors

`TrustCenterDocument` represents either a public resource or a restricted resource. A public document may have an `externalUrl`, such as a privacy policy link, or may be a file served through the hub. A request-only document returns no open URL and must use the platform's document-request flow.

`TrustCenterSubprocessor` captures the provider's `name`, processing `purpose`, description, processing `location`, website `url`, and optional `logoUrl`. The logo is resolved by the hub because the source API does not carry a provider logo.

`TrustCenterDataSource` follows the same display pattern: a source `name` and optional `logoUrl`, used by the page's data-attribution line.

### AI Practices and FAQs

`TrustCenterAiPractice` models an AI-related FAQ as a `label` and `value`. The optional `commitment` flag identifies the first category statement when it is the headline data-use commitment. General FAQs use the imported `Faq` type.

This separation lets the page present AI and data-use statements after subprocessors while preserving their origin as Trust Center FAQ content.

## Shared Constants and Vocabulary

| Constant | Value | Meaning |
| --- | --- | --- |
| `TRUST_CENTER_TITLE` | `Trust Center` | Product-neutral title used across surfaces. |
| `TRUST_CENTER_TAGLINE` | `Security, privacy and AI governance.` | Shared descriptive tagline. |
| `TRUST_CENTER_API_PATH` | `/api/trust-center` | Base API path for the public projection. |
| `TRUST_CENTER_PAGE_PATH` | `/trust-center` | Default public page route. |
| `TRUST_CENTER_CACHE_SECONDS` | `300` | Freshness window for the API copy and visible-page revalidation. |
| `TRUST_CENTER_DOCUMENT_CACHE_SECONDS` | `3600` | Cache duration for document files. |
| `TRUST_CENTER_CARD_ID` | `main` | Chat card identifier in `record://trust_center/main`. |
| `TRUST_CENTER_DOCUMENT_TYPE` | `trust_center` | Chat card document type. |
| `TRUST_CENTER_SEARCH_PARAM` | `q` | Controls search query parameter. |
| `TRUST_CENTER_DOMAIN_PARAM` | `domain` | Controls category parameter. |
| `TRUST_CENTER_SEARCH_MAX_CHARS` | `100` | Maximum normalized search length. |
| `TRUST_CENTER_SEARCH_DEBOUNCE_MS` | `250` | Client delay after the final keystroke. |

`TRUST_CENTER_SECTIONS` defines the reading order and anchor identifiers: compliance, controls, documents, subprocessors, AI and data use, contact, and FAQ. `TrustCenterSectionId` is derived directly from this constant, preventing the section rail and section anchors from drifting apart.

## Monitoring Semantics

The module distinguishes framework monitoring from the freshness of the overall Trust Center data.

`isTrustCenterMonitored` evaluates the client-side freshness rule after mount:

1. Return `false` if `connected` is false or `syncedAt` is absent.
2. Parse `syncedAt` as an ISO timestamp.
3. Return `false` for an invalid timestamp.
4. Return whether the elapsed time is less than or equal to `monitoredWindowMs`.

`trustCenterMonitoringStatus` converts that result into a presentation-safe object:

| Condition | Status | Label |
| --- | --- | --- |
| Not connected | `missing` | `Live control monitoring is not enabled yet` |
| Connected and fresh | `success` | `Controls continuously monitored` |
| Connected but stale | `pending` | `Monitoring paused` |

The `nowMs` argument is explicit so the page and generated PDF can evaluate the same rule against their own clock without making the result part of server-rendered output.

```mermaid
flowchart TD
    Start["Monitoring Status Request"] --> Connected{"Connected and Synced?"}
    Connected -->|"No"| Missing["Missing: Monitoring Not Enabled"]
    Connected -->|"Yes"| Parse["Parse syncedAt"]
    Parse --> Valid{"Timestamp Valid?"}
    Valid -->|"No"| Paused["Pending: Monitoring Paused"]
    Valid -->|"Yes"| Fresh{"Within monitoredWindowMs?"}
    Fresh -->|"Yes"| Success["Success: Controls Continuously Monitored"]
    Fresh -->|"No"| Paused
```

## Section Visibility

`visibleTrustCenterSections` applies the publication rule used by both the page and its PDF. A section is included only when its corresponding collection has content. Contact is always included. The function preserves the order declared in `TRUST_CENTER_SECTIONS`, so consumers do not need to duplicate ordering logic.

The visibility mapping is:

- Compliance requires at least one framework.
- Controls requires at least one control domain.
- Documents requires at least one document.
- Subprocessors requires at least one subprocessor.
- AI requires at least one AI practice.
- FAQ requires at least one FAQ.
- Contact is always visible.

This ensures an empty section cannot appear in one surface while being omitted from another.

## Document and PDF URL Construction

The URL helpers support both the normal page endpoint and an embed proxy endpoint that may already include a query string.

`besideTrustCenterEndpoint` keeps the endpoint path and appends a segment before preserving the existing query string. It is used by:

- `trustCenterDocumentUrl`: returns `null` for request-only documents, returns `externalUrl` for public linked documents, and otherwise constructs the hub's `documents/{id}` route with encoded document identity.
- `trustCenterPdfUrl`: constructs the endpoint's `pdf` route.

The document URL function therefore enforces access semantics at the type-contract boundary: a restricted document cannot accidentally receive a public download URL.

```mermaid
sequenceDiagram
    participant Page as Trust Center Page
    participant Contract as URL Helper
    participant Hub as Hub Endpoint
    Page->>Contract: Resolve document or PDF URL
    alt public external document
        Contract-->>Page: Return externalUrl
    else public file
        Contract-->>Page: Return endpoint/documents/encoded id
        Page->>Hub: Request document file
    else request-only document
        Contract-->>Page: Return null
        Page->>Hub: Start document request flow
    end
```

## Controls Search Contract

Controls search is server-side by convention. The page sends a request for every tab switch and search state rather than filtering the complete public payload in the browser.

### Query Normalization

`normalizeTrustControlQuery` applies the canonical rules:

- `null` and `undefined` become an empty string.
- Leading and trailing whitespace is removed.
- The result is capped at 100 characters.
- An empty result means no search filter.

`trustControlQueryMatcher` returns `null` for an empty query. Otherwise, it creates an escaped, case-insensitive Unicode-aware regular expression. Escaping prevents user input from being interpreted as regular-expression syntax. Matching is performed against the original text so offsets remain aligned for highlighting, including characters whose lowercase representation may change length.

`filterTrustControlDomains` uses that matcher against each control's name and description. It keeps matching controls, removes empty domains, and returns a shallow copy of all domains when no query is present.

### Controls URL Construction

`trustCenterControlsUrl` builds a controls endpoint beside the supplied page endpoint. It preserves existing query parameters, adds `domain` when provided, adds normalized `q` when non-empty, and returns the resulting `/controls` path.

The endpoint contract makes late responses identifiable because `TrustCenterControlsPage.query` reports the normalized query used to produce the response.

```mermaid
flowchart TD
    Input["User Types Search"] --> Normalize["Trim and Cap at 100 Characters"]
    Normalize --> Debounce["Wait 250 Milliseconds"]
    Debounce --> Url["Build Controls URL"]
    Url --> Server["Server Filters by Domain and Query"]
    Server --> Response["Return Categories, Counts, Controls, and Total"]
    Response --> Render["Render Server Response"]
```

## Integration Guidance

### For Page Consumers

Use `TrustCenterPublic` as the page data contract. Derive labels and routes through the exported helpers rather than recreating string literals or date logic. In particular:

- Use `visibleTrustCenterSections` for the rail, anchors, and PDF section list.
- Use `trustCenterMonitoringStatus` for monitoring claims.
- Use `trustFrameworkBadge` and `trustFrameworksSummary` for framework presentation.
- Use `trustCenterDocumentUrl` for document links and request-only handling.
- Use `trustCenterPdfUrl` for PDF downloads.
- Use `trustCenterControlsUrl` for controls navigation and search.

### For Hub or API Consumers

Return data that satisfies the public-safe model. Do not add private operational fields to the wire payload. Normalize controls queries using the shared rules and return the normalized query in `TrustCenterControlsPage`.

### For Chat and RAG Consumers

Use `TRUST_CENTER_CARD_ID`, `TRUST_CENTER_DOCUMENT_TYPE`, `TRUST_CENTER_PAGE_PATH`, and `trustFrameworksSummary` to identify and summarize the single Trust Center card consistently with the page.

## Invariants and Edge Cases

- A framework with `monitoring: 'monitored'` does not automatically imply certification.
- `percent` is meaningful only for monitored frameworks and is omitted when unavailable.
- A disconnected or never-synced source is never reported as actively monitored.
- An invalid `syncedAt` timestamp produces a paused monitoring status rather than a false success.
- Request-only documents always resolve to `null` from `trustCenterDocumentUrl`.
- Document identifiers are URL-encoded before being placed in a file route.
- Existing endpoint query parameters survive document, PDF, and controls URL construction.
- Empty content sections are omitted, except for Contact.
- Search input is escaped before regular-expression construction.
- The controls page is a server response; the page should render the response rather than independently filtering it.

## Reference Summary

The module's public surface consists of:

- **Data types:** `TrustCenterPublic`, `TrustCenterFramework`, `TrustCenterControl`, `TrustCenterControlDomain`, `TrustCenterControlsPage`, `TrustCenterControlCategory`, `TrustCenterDocument`, `TrustCenterSubprocessor`, `TrustCenterAiPractice`, and `TrustCenterDataSource`.
- **Vocabulary:** `TRUST_FRAMEWORK_MONITORING`, `TRUST_CENTER_SECTIONS`, title and tagline constants, route constants, cache constants, and controls-search constants.
- **Derived behavior:** framework monitoring and badges, framework summaries, monitoring status, visible sections, document and PDF URLs, query normalization, control matching, and controls URL construction.

Together, these definitions make Types Trust Center the canonical contract for presenting public security, privacy, and AI-governance information across OpenFrame surfaces.