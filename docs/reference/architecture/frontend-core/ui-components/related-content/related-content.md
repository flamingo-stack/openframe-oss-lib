# Related Content

## Overview

The Related Content module provides the reusable frontend flow for displaying records associated with a host record or page. It is implemented in `openframe-frontend-core/src/components/related-content` and integrates with the shared `ContentRef`, entity-list, endpoint-runtime, loading, and suggestion URL utilities.

The module supports two input modes:

- **Provided references:** The caller supplies `contentRefs`, so the module renders those references without making a related-content request.
- **Record suggestions:** The caller supplies `entityType` and `entityId`, so the module requests suggestions from the related-content endpoint and applies the requested type and count constraints.

References are grouped by content type, ordered with the host record's own type first when applicable, and rendered through the shared `EntityList` component. The module does not re-fetch individual records: the related-content response is treated as the complete display data for each row.

## Scope and Responsibilities

The module contains four closely related responsibilities:

| Responsibility | Implementation | Purpose |
| --- | --- | --- |
| Reference grouping and paging | `group-refs.ts` | Converts flat references into ordered groups, resolves relative image paths, and slices an already-loaded group into display pages. |
| Reference acquisition | `use-related-refs.ts` | Chooses between caller-provided references and endpoint-backed suggestions, builds request parameters, and filters excluded types. |
| Section rendering | `related-content-section.tsx` | Coordinates loading, empty states, heading presentation, grouping, and `EntityList` rendering. |
| Record-level composition | `record-suggestions.tsx` | Places related content beside record FAQs and supplies standard counts and loading behavior. |

## Architecture Overview

```mermaid
flowchart TD
    HostPage["Host Record Page"] --> RecordSuggestions["Record Suggestions"]
    RecordSuggestions --> RelatedSection["Related Content Section"]
    RelatedSection --> RelatedRefs["Related References Hook"]
    RelatedRefs --> InputChoice{"Provided References?"}
    InputChoice -->|"Yes"| ProvidedRefs["Caller Content References"]
    InputChoice -->|"No"| SuggestionEndpoint["Related Content Endpoint"]
    SuggestionEndpoint --> SuggestionResponse["References Response"]
    ProvidedRefs --> GroupRefs["Group And Order References"]
    SuggestionResponse --> GroupRefs
    GroupRefs --> ExpectedGroups["Loading Groups Or Display Groups"]
    ExpectedGroups --> EntityList["Entity List"]
    RecordSuggestions --> FaqSection["FAQ Section"]
    RelatedSection --> LoadingRegion["Loading Region"]
    LoadingRegion --> EntityList
```

The primary data path is intentionally shallow. A caller can provide server-read data through `initialItems` and avoid a duplicate first request, while the presentation layer remains responsible for loading and empty-state behavior.

## Public Surface

### Related Content Section Props

`RelatedContentSectionProps` extends `RelatedRefsSource` and adds presentation options:

- `title`: Optional section title. The default is `Related Content`.
- `loading`: Explicitly forces the loading presentation when the host page is still assembling its data.
- `showWhenEmpty`: Keeps the section and its title when no references are available. The default is `false`.
- `emptyState`: Optional content rendered when the section is retained but has no groups. The default message is `No related content yet.`

All source and request options described below are also accepted.

### Related References Source

`RelatedRefsSource` defines the data and request contract:

- `contentRefs`: Exact references to render. When supplied, no related-content request is made, even when the array is empty.
- `entityType` and `entityId`: Identify the host record for endpoint-backed suggestions. Both are required for suggestion mode.
- `minResults`: Requested number of results per non-host type.
- `sameTypeMinResults`: Requested number of results for the host record's own type. That type is placed first.
- `includeTypes`: Restricts requested content kinds. An empty array disables suggestion loading and rendering.
- `excludeTypes`: Removes types before display. The values are also sent to the server so excluded types do not consume the requested result capacity.
- `initialItems`: Previously fetched references. The first self-fetch uses these as initial data.
- `apiBaseUrl`: Optional proxy or hub prefix. Without it, the hook uses the runtime related-content endpoint when one is configured, otherwise it builds `/api/related-content` relative to the current site.

### Record Suggestions Props

`RecordSuggestionsProps` composes the related section and the FAQ section for the end of a record page:

- `entityType` and `entityId` identify the record.
- `relatedTypes` overrides the default related types for the entity. An empty array omits the related section.
- `initialRefs` and `initialFaqs` provide data already read by the host page.
- `showRelatedWhenEmpty` preserves the related section when no references exist.
- `className` controls the outer vertical layout. Its default uses a spacing gap between sections.
- `children` renders after the related content and FAQ sections, such as page-level structured data or an additional record footer.

## Request and Data Flow

```mermaid
sequenceDiagram
    participant Page as "Host Page"
    participant Section as "Related Content Section"
    participant Hook as "Related References Hook"
    participant Endpoint as "Related Content Endpoint"
    participant Grouping as "Grouping Helpers"
    participant List as "Entity List"

    Page->>Section: Render with contentRefs or record identity
    Section->>Hook: Resolve references and loading state
    alt Caller supplied contentRefs
        Hook-->>Section: Return supplied references
    else Record suggestions are enabled
        Hook->>Endpoint: Request entity, counts, and type filters
        Endpoint-->>Hook: Return refs array
        Hook-->>Section: Return fetched references
    else No usable source
        Hook-->>Section: Return empty references
    end
    Section->>Grouping: Group references by type
    Grouping-->>Section: Ordered groups with labels and image URLs
    Section->>List: Render first page of each group
    List-->>Section: Request later page locally
    Section-->>Page: Render related content section
```

### Endpoint Selection

`useRelatedContentEndpoint` returns both a request URL and an image base URL:

1. If `apiBaseUrl` is omitted and the endpoint runtime provides `relatedContentUrl`, that runtime URL is used.
2. Otherwise, the hook appends `/api/related-content` to `apiBaseUrl` or to the current site through an empty prefix.
3. If the resulting URL ends with `/api/related-content`, the preceding portion becomes the base used for relative image paths.

This allows an application proxy to serve both the related-content response and hub-hosted images through the same configured base.

### Suggestion Request Conditions

Suggestion mode is enabled only when all of the following are true:

- `contentRefs` is not supplied.
- `entityType` is present.
- `entityId` is truthy.
- `includeTypes` is not an empty array.

When enabled, `buildSuggestionUrl` receives the endpoint and these parameters:

- The host entity type and identifier.
- `count` from `minResults`.
- `sameTypeCount` from `sameTypeMinResults` when present.
- `types` as a comma-separated `includeTypes` list.
- `excludeTypes` as a comma-separated exclusion list.

If no usable source exists, the hook passes a null URL to `useSelfFetch`, returns an empty stable array, and reports the fetch state returned by the shared hook.

## Grouping and Ordering

The `groupRefs` helper transforms a flat `ContentRef[]` into `EntityListGroupData[]`:

1. It collects the content types from the references.
2. It orders those types with `orderContentRefTypes`.
3. It moves the host record's canonical type to the front when `entityType` is provided.
4. It preserves the incoming reference order inside each type group.
5. It converts relative `image_url` values beginning with `/` into absolute URLs using the endpoint base.
6. It creates a display label with `getContentRefLabelOrTitleCase` and records the group total.

The host type comparison uses `canonicalContentRefType` for both values. This avoids treating equivalent type spellings as different when deciding which group should be first.

### Local Paging

All references are loaded before the list is rendered. `pageOf` therefore pages in memory by slicing a group's items using the shared `GROUP_PAGE_SIZE`:

- Page numbers are one-based.
- A missing group returns an empty array.
- Loading a later page does not trigger another network request.
- `EntityList` receives a `loadPage` callback that resolves the slice immediately.

## Loading Behavior

The section combines three loading signals:

- The surrounding `useLoadingScope` state.
- The explicit `loading` prop.
- The related-reference hook's `isLoading` state, but only while no references have arrived.

While loading, the section creates placeholder groups with `expectedGroups`. The requested kinds come from loaded groups when available, or from `includeTypes` before the first response. Excluded types are removed from the placeholder groups. Each placeholder has the configured result count and no items, allowing `EntityList` to display a stable skeleton shape.

The heading remains structurally present during loading. When a title is available, it is rendered with `accentSentenceMarks`; otherwise, a text-line skeleton occupies part of the heading line.

`LoadingRegion` marks the section as a loading region with the accessible label `Loading related content` and announces the loading state when appropriate.

## Empty States and Visibility

The default behavior is to omit the entire section when loading has finished and no references exist. This prevents an empty related-content heading from occupying record pages.

Set `showWhenEmpty` to `true` to retain the section. In that case, the configured `emptyState` is shown after the title. The default empty state is a secondary-text paragraph stating that no related content is available.

An empty `includeTypes` array has a stronger effect in `RecordSuggestions`: the related section is not mounted at all. This is distinct from `showWhenEmpty`, which controls whether an already-enabled section remains visible after an empty result.

## Record-Level Composition

`RecordSuggestions` provides a standard record-page arrangement:

```mermaid
flowchart TD
    Record["Record Page"] --> Suggestions["Record Suggestions"]
    Suggestions --> Related["Related Content"]
    Suggestions --> Faq["FAQ Section"]
    Suggestions --> Children["Trailing Children"]
    Related --> RelatedCounts["Other Types And Same Type Counts"]
    Faq --> FaqCount["FAQ Count And Skeleton"]
```

The component uses shared record-suggestion constants for related type defaults and result counts. It supplies a fixed FAQ skeleton shape while the FAQ data is being read. When the surrounding loading scope is active, it passes stable empty arrays instead of server-provided initial data so that child sections consistently show their loading forms.

The related section is rendered first, followed by FAQs, then `children`. The default outer layout separates the sections with a fixed vertical gap at every viewport width.

## Integration Patterns

### Render Caller-Owned References

Use `contentRefs` when the host page already has the exact records to display. This is appropriate when references were assembled by a server loader or another page-level query.

```tsx
<RelatedContentSection
  contentRefs={contentRefs}
  entityType="ticket"
  showWhenEmpty
/>
```

In this mode, `entityType` is used for ordering only. The hook does not request `/api/related-content` because caller-owned references take precedence.

### Request Suggestions for a Record

Use an entity identity when the section should ask the hub for related records.

```tsx
<RelatedContentSection
  entityType="ticket"
  entityId={ticketId}
  includeTypes={["ticket", "knowledgebase"]}
  minResults={6}
  sameTypeMinResults={3}
/>
```

The server remains authoritative for its own suggestion rules. The client sends the requested filters and counts, then applies `excludeTypes` again to protect the rendered result if the response contains an excluded type.

### Reuse Server-Read Suggestions

Use `initialItems` when the host page already read the endpoint response. The hook memoizes the initial-data wrapper for the lifetime of the same array reference, preventing repeated self-fetch initialization caused by a newly-created options object on each render.

```tsx
<RelatedContentSection
  entityType="device"
  entityId={deviceId}
  initialItems={initialRefs}
/>
```

## Component Interaction Details

### `useRelatedRefs`

This hook is the source-selection boundary. It computes the endpoint, determines whether suggestions are enabled, creates the request URL, passes initial data to `useSelfFetch`, and returns references after applying client-side exclusions. The returned `refs` value is always an array, which keeps rendering code free from null checks.

### `groupRefs` and `expectedGroups`

These helpers share the same ordering policy. Loaded references use `groupRefs`; loading placeholders use `expectedGroups`. Keeping the policies together ensures that the list does not reorder types when data arrives.

`expectedGroups` gives host-type groups `sameTypeMinResults` and all other groups `minResults`. If the same-type count is omitted, it defaults to the general count.

### `RelatedContentSection`

This component owns the section lifecycle and delegates row rendering to `EntityList`. It derives the visible groups, provides local paging, assigns a key based on reference type and identifier, and wraps the result in `LoadingRegion`.

The list key changes when the reference identity sequence changes. This helps `EntityList` treat a new set of records as a new list while preserving the simple in-memory paging model.

### `RecordSuggestions`

This component is a page-level convenience composition rather than a new data source. It supplies the standard related-content and FAQ configuration, preserves a consistent layout, and allows trailing children to be rendered after both sections.

## Operational Considerations

- **No row re-fetching:** A `ContentRef` is rendered directly. Any title, type, identifier, or image metadata needed by the list must be present in the reference.
- **Relative image paths:** Only image URLs beginning with `/` are rewritten. Other URL forms are preserved as supplied.
- **Type filtering:** The server receives include and exclude filters when suggestion mode is active. The client filters excluded types from the final array as a defensive presentation step.
- **Stable empty values:** Module-level empty arrays prevent unnecessary identity changes while a loading scope is active or when no source is available.
- **Endpoint proxying:** Applications that route hub requests through a proxy should pass `apiBaseUrl` or configure the endpoint runtime so response URLs and relative images resolve consistently.
- **Truthy identifiers:** Suggestion mode checks `entityId` for truthiness. Callers should provide a non-empty identifier appropriate for the record type.

## Testing and Verification Guidance

When changing this module, verify the following behavior categories:

1. Caller-provided references do not trigger a request.
2. Missing record identity produces an empty section rather than an invalid request.
3. An empty `includeTypes` list disables suggestion loading.
4. The host record's canonical type appears first.
5. Reference order is retained within each type group.
6. Relative image paths use the configured endpoint base.
7. Excluded types are absent from both loading placeholders and loaded output.
8. Page two and later pages are local slices, not network requests.
9. Loading scope and explicit loading props render the loading form.
10. Empty results omit the section by default and render the configured empty state when requested.
11. `RecordSuggestions` keeps the related section before FAQs and trailing children.

## Module Files

The implementation is concentrated in the following files:

- `openframe-frontend-core/src/components/related-content/group-refs.ts`
- `openframe-frontend-core/src/components/related-content/use-related-refs.ts`
- `openframe-frontend-core/src/components/related-content/related-content-section.tsx`
- `openframe-frontend-core/src/components/related-content/record-suggestions.tsx`
