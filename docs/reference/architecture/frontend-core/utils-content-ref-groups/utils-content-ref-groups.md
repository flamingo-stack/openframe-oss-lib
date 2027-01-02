# Utils Content Ref Groups

The Utils Content Ref Groups module defines the shared registry and ordering rules for grouped `content_ref` values. It gives related-content surfaces and the investor-email builder one server-safe source of truth for display labels, canonical ordering, unknown-type fallbacks, and page sizing.

Source: [content-ref-groups.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/content-ref-groups.ts)

## Purpose and Scope

The module standardizes how content references are presented when a surface contains several content types. Its responsibilities are deliberately small:

- Register known content-reference types with human-readable labels and numeric order values.
- Resolve a registered type to its configured label.
- Provide a consistent title-cased fallback for an unregistered type.
- Order registered types canonically while preserving insertion order for unknown types.
- Define the page size used for rows within one content-reference group.

The module does not fetch content, resolve a reference to a source, render a group, or decide whether a reference should be suggested. Those responsibilities remain with the consuming related-content and investor-email flows.

## Architecture Overview

`CONTENT_REF_GROUPS` is the registry at the center of the module. The lookup helpers and ordering function read from that registry, while `GROUP_PAGE_SIZE` provides a shared pagination constraint.

```mermaid
flowchart TD
    Registry["CONTENT_REF_GROUPS registry"] --> LabelLookup["getContentRefLabel"]
    Registry --> LabelFallback["getContentRefLabelOrTitleCase"]
    Registry --> TypeOrdering["orderContentRefTypes"]
    PageSize["GROUP_PAGE_SIZE = 12"] --> RelatedContent["Related-content section"]
    LabelLookup --> RelatedContent
    LabelFallback --> RelatedContent
    TypeOrdering --> RelatedContent
    LabelFallback --> InvestorEmail["Investor-email builder"]
    TypeOrdering --> InvestorEmail
```

The registry is declarative. Adding a new supported type normally requires adding one entry with a label and order value; consumers can then derive the registered types they can suggest, subject to their own source-resolution rules.

## Core Components

### Content Ref Group Config

`ContentRefGroupConfig` is the configuration shape for one registered content group:

| Property | Type | Meaning |
| --- | --- | --- |
| `label` | `string` | Human-readable heading used for the group. |
| `order` | `number` | Relative position in the canonical group order. |

The interface is intentionally server-safe and contains no UI-specific values or runtime dependencies.

### Content Ref Groups

`CONTENT_REF_GROUPS` is a `Record<string, ContentRefGroupConfig>` containing the currently registered groups:

| Type | Label | Order |
| --- | --- | ---: |
| `investor_update` | Investor Updates | 1 |
| `product_release` | Product Releases | 2 |
| `podcast` | Podcasts | 3 |
| `webinar` | Webinars | 4 |
| `case_study` | Case Studies | 5 |
| `event` | Events | 6 |
| `blog_post_existing` | Blog Posts | 7 |
| `customer_interview` | Customer Interviews | 8 |
| `onboarding_guide` | Onboarding Guides | 9 |
| `what_i_shipped` | What I Shipped | 10 |
| `how_i_work` | How I Work | 11 |
| `ai_prompt` | Squawkbox | 12 |
| `security_advisory` | Security stories | 13 |

The object keys are the machine-readable `content_ref` types. The labels are the user-facing group headings, and the order values define the cross-surface presentation sequence.

### Group Page Size

`GROUP_PAGE_SIZE` is set to `12`. It represents the number of rows on one page of a content-reference group. The value is chosen to cover the largest same-type suggestion fill so a page can display those suggestions without requiring a pager.

## Label Resolution

### Registered Labels

`getContentRefLabel(type)` performs a direct registry lookup and returns the configured label for a registered type. For example, `podcast` resolves to `Podcasts`.

For an unregistered type, the function returns `null`. This keeps the lookup API explicit: the caller must decide whether to omit the type, use another label, or apply a fallback.

```typescript
const label = getContentRefLabel('product_release');
// label: 'Product Releases'

const missingLabel = getContentRefLabel('unknown_type');
// missingLabel: null
```

### Shared Fallback Labels

`getContentRefLabelOrTitleCase(type)` returns the configured label when the type is registered. Otherwise, it transforms the raw type by replacing underscores with spaces and title-casing word initials.

```typescript
const known = getContentRefLabelOrTitleCase('case_study');
// known: 'Case Studies'

const unknown = getContentRefLabelOrTitleCase('podcast_guest');
// unknown: 'Podcast Guest'
```

The fallback is shared by the related-content section and the investor-email builder. Centralizing it prevents the same unregistered type from receiving different headings on different surfaces.

The transformation is intentionally simple:

1. Replace every underscore with a space.
2. Uppercase each word's first word character.
3. Leave the remaining characters unchanged.

Consequently, this helper is a display fallback, not a general natural-language title formatter.

## Canonical Type Ordering

`orderContentRefTypes(present)` accepts any iterable of strings and returns a new array containing each distinct type once.

The function applies two ordering phases:

1. Registered types are selected from `CONTENT_REF_GROUPS`, sorted by ascending `order`, and filtered to those present in the input.
2. Unregistered types are appended in the insertion order produced by the input's `Set` conversion.

```mermaid
flowchart TD
    Input["Iterable of content_ref types"] --> Deduplicate["Create Set and remove duplicates"]
    Deduplicate --> Registered["Select registered types"]
    Registered --> Sort["Sort by ascending configured order"]
    Deduplicate --> Unknown["Select unregistered types"]
    Unknown --> Preserve["Preserve Set insertion order"]
    Sort --> Combine["Concatenate registered and unregistered types"]
    Preserve --> Combine
    Combine --> Output["Ordered unique type array"]
```

Example:

```typescript
const ordered = orderContentRefTypes([
  'webinar',
  'custom_source',
  'product_release',
  'webinar',
  'podcast_guest',
]);

// ordered:
// ['product_release', 'webinar', 'custom_source', 'podcast_guest']
```

In this example, `product_release` and `webinar` move into their configured positions, duplicate `webinar` is removed, and the unknown values remain after all registered values in their first-seen order.

### Ordering Guarantees

The implementation provides these guarantees:

- Duplicate input types appear once in the result.
- Registered types always precede unregistered types.
- Registered types use their numeric configuration order.
- Unknown types are not discarded by the ordering helper.
- An empty iterable returns an empty array.
- The input iterable is not mutated.

If two registered entries share the same order value, their relative order follows the stability behavior of the JavaScript sort implementation and the order in which they are enumerated from the registry. The current configuration uses unique order values.

## Component Interaction

The module is designed for two presentation paths that must agree on labels and ordering:

```mermaid
sequenceDiagram
    participant Source as "Content reference source"
    participant Related as "Related-content section"
    participant Email as "Investor-email builder"
    participant Groups as "Utils Content Ref Groups"
    Source->>Related: "Provide present content_ref types"
    Related->>Groups: "Resolve labels and canonical order"
    Groups-->>Related: "Labels and ordered types"
    Source->>Email: "Provide present content_ref types"
    Email->>Groups: "Resolve fallback labels and canonical order"
    Groups-->>Email: "Consistent labels and ordered types"
```

The shared utility does not require either consumer to duplicate the registry or independently implement fallback formatting. This is the main architectural benefit of the module.

## Process Flows

### Resolving a Group Heading

```mermaid
flowchart TD
    Start["Receive content_ref type"] --> Lookup["Check CONTENT_REF_GROUPS"]
    Lookup --> Known{{"Registered type?"}}
    Known -->|"Yes"| Configured["Return configured label"]
    Known -->|"No"| Fallback["Replace underscores and title-case"]
    Fallback --> ReturnFallback["Return fallback label"]
```

`getContentRefLabel` follows the lookup path and returns `null` at the unregistered branch instead. `getContentRefLabelOrTitleCase` follows the fallback path.

### Ordering Present Types

```mermaid
flowchart TD
    StartTypes["Receive iterable of types"] --> MakeSet["Build a Set"]
    MakeSet --> ReadRegistry["Read registered registry entries"]
    ReadRegistry --> SortRegistered["Sort entries by order"]
    SortRegistered --> FilterPresent["Keep registered types in the Set"]
    MakeSet --> FilterUnknown["Keep types absent from the registry"]
    FilterPresent --> AppendUnknown["Append unknown types"]
    FilterUnknown --> AppendUnknown
    AppendUnknown --> ReturnTypes["Return unique ordered array"]
```

## Usage Guidance

### Adding a Registered Group

When introducing a supported content-reference type, add one entry to `CONTENT_REF_GROUPS` with:

- The exact machine-readable type used by `content_ref` values.
- A concise human-readable label.
- An unused numeric order value at the intended position.

Also verify that the consuming source can resolve that type. The module's comments specify that a type without a source of its own is left out by the hub and logged as an error; registration alone does not create a content source.

### Choosing the Label Helper

Use `getContentRefLabel` when the caller needs to distinguish registered types from unknown types and make its own policy decision. Use `getContentRefLabelOrTitleCase` when the caller needs the same display fallback used across the shared content surfaces.

Do not reimplement underscore replacement, title casing, or registry lookup in a consumer. Doing so can cause label drift.

### Ordering Before Rendering

Pass the set of present types through `orderContentRefTypes` before rendering headings or building grouped output. Do not sort by labels, raw type names, or discovery order when canonical presentation is required.

### Pagination

Use `GROUP_PAGE_SIZE` rather than duplicating the numeric value in a consumer. This preserves the relationship between suggestion capacity and group pagination if the shared value changes.

## Edge Cases

- **Unknown type lookup:** `getContentRefLabel` returns `null`.
- **Unknown type display:** `getContentRefLabelOrTitleCase` produces a title-cased fallback.
- **Unknown type ordering:** Unknown types are retained and appended after registered types.
- **Duplicate types:** Duplicates are removed by `Set` semantics.
- **Empty input:** Ordering returns an empty array.
- **Falsy-looking strings:** The API accepts strings as keys; it does not normalize whitespace or case before lookup.
- **Order collisions:** Equal configured order values are not rejected by the utility, so configuration should keep order values unique.
- **Mutation:** `orderContentRefTypes` creates a new result and does not mutate the caller's iterable.

## Design Characteristics

### Server-Safe

The registry, interface, and helper functions use plain TypeScript data and language features. They do not depend on browser APIs, React, network access, or mutable application state, so they can be consumed from server-side code as well as client-side code.

### Centralized Presentation Contract

The module is more than a label map. It defines a cross-surface contract covering:

- Which content types are recognized.
- How recognized types are named.
- How unknown types are displayed.
- In what order groups appear.
- How many rows belong to a page.

Keeping these values together makes related-content and investor-email output predictable and easier to evolve.

### Explicit Unknown-Type Behavior

Unknown types are treated differently by the two label APIs because they serve different needs. The nullable helper exposes missing registration, while the fallback helper ensures a usable heading. The ordering helper preserves unknown types rather than silently losing data.

## Testing Considerations

Tests for this module should cover behavior rather than implementation details:

- Every registered key resolves to its configured label.
- An unregistered key returns `null` from `getContentRefLabel`.
- Registered keys return configured labels from `getContentRefLabelOrTitleCase`.
- Underscored unknown keys receive the expected title-cased fallback.
- Registered types are ordered by ascending configuration order.
- Unknown types follow registered types and preserve first-seen order.
- Duplicate values are removed.
- Empty input returns an empty array.
- `GROUP_PAGE_SIZE` remains the shared page-size contract.

## Summary

Utils Content Ref Groups provides the shared, server-safe vocabulary for grouped content references. `CONTENT_REF_GROUPS` supplies labels and canonical order, `getContentRefLabel` exposes optional registration, `getContentRefLabelOrTitleCase` supplies consistent display fallbacks, `orderContentRefTypes` produces deterministic grouped output, and `GROUP_PAGE_SIZE` standardizes group pagination at twelve rows.
