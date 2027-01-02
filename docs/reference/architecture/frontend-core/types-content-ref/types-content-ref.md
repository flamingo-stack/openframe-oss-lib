# Types Content Ref

The Types Content Ref module defines the canonical, server-safe shape for related content links and embeds in the OpenFrame frontend library. Its primary contract, `ContentRef`, is designed for records stored in JSONB columns and surfaced through related-content rails. The module also defines the suggestion-service variant, `ContentRefWithReason`, which adds placement metadata without changing the base content contract.

## Purpose and Scope

Types Content Ref provides one package-wide definition for content references used by entities that expose related content. The type is intentionally data-oriented: it describes what a content item is and where it can be opened, but it does not implement rendering, ranking, fetching, or persistence.

The source comments identify these design goals:

- Support unified link and embed records for related content.
- Remain safe to import from server-side library code.
- Serve as the single definition after the type was relocated from the chat types area.
- Allow the chat path to re-export the same definition rather than maintain a duplicate.
- Represent suggestion placement reasons as data without requiring the content rail to render them.

## Module Position

The module is part of the `frontend-core` package and belongs to the shared type layer. It sits between content-producing services or persisted entity data and UI components that display related-content rails.

```mermaid
flowchart LR
    PersistedData["JSONB Content Records"] --> ContentRef["ContentRef Contract"]
    SuggestionService["Related Content Suggestion Service"] --> ContentRefReason["ContentRefWithReason Contract"]
    ContentRef --> RelatedRail["Related Content Rail"]
    ContentRefReason --> RelatedRail
    ChatTypes["Chat Type Re-export"] --> ContentRef
```

The contract is deliberately independent of a particular content domain. The `type` field identifies the record category, while the remaining fields provide identity, presentation, navigation, visibility, and ordering data.

## Core Contracts

### Content Ref

`ContentRef` is an interface with required identity and presentation fields plus optional metadata.

```typescript
export interface ContentRef {
  type: string;
  id: string;
  slug: string;
  url: string;
  targetPlatform?: string | null;
  title: string;
  summary?: string;
  image_url?: string;
  image_bg_color?: string;
  publishedAt?: string | null;
  visibility: 'public' | 'internal';
  display_order: number;
}
```

The required fields make a reference usable as a navigable, ordered item without requiring optional enrichment. The optional fields support platform targeting, summaries, media presentation, and publication timing when those values are available.

### Content Ref With Reason

`ContentRefWithReason` extends `ContentRef` with a required `reason` string:

```typescript
export type ContentRefWithReason = ContentRef & { reason: string };
```

This form represents the response from the related-content suggestion service at `/api/related-content`. The reason is widened to `string` because the narrow reason vocabulary belongs to hub-server code. The frontend contract therefore transports the value without coupling the shared library to server-only vocabulary. The related-content rail can ignore the field when it only needs to render the content item.

## Field Reference

| Field | Type | Required | Role |
| --- | --- | --- | --- |
| `type` | `string` | Yes | Identifies the kind of referenced content. |
| `id` | `string` | Yes | Stable record identifier. |
| `slug` | `string` | Yes | Human-readable or route-oriented record key. |
| `url` | `string` | Yes | Link or embed destination for the record. |
| `targetPlatform` | `string \| null` | No | Identifies the platform associated with the content when applicable. It may be absent or explicitly `null`. |
| `title` | `string` | Yes | Primary display title. |
| `summary` | `string` | No | Optional descriptive text for previews or related-content cards. |
| `image_url` | `string` | No | Optional image source for the content item. |
| `image_bg_color` | `string` | No | Optional background color used when presenting the image. |
| `publishedAt` | `string \| null` | No | Publication, release, or event-start day. It may be absent or explicitly `null`. |
| `visibility` | `'public' \| 'internal'` | Yes | Controls whether the referenced record is public or internal. |
| `display_order` | `number` | Yes | Numeric position in the related-content rail or other ordered collection. |
| `reason` | `string` | Yes for `ContentRefWithReason` | Suggestion-engine placement reason. This field is not part of the base `ContentRef`. |

## Data Flow

A content reference can originate in persisted JSONB data or in the suggestion service. Both paths converge on the same base contract before a consuming rail decides how to display the item.

```mermaid
flowchart TD
    SourceRecord["Entity Record"] --> JsonbRead["Read JSONB Content"]
    JsonbRead --> BaseReference["Create ContentRef"]
    SuggestionRequest["Related Content Request"] --> SuggestionResponse["Suggestion Response"]
    SuggestionResponse --> EnrichedReference["Create ContentRefWithReason"]
    BaseReference --> VisibilityCheck{{"Visibility Allowed?"}}
    EnrichedReference --> VisibilityCheck
    VisibilityCheck -->|"Yes"| OrderItems["Order by display_order"]
    VisibilityCheck -->|"No"| OmitItem["Omit Item"]
    OrderItems --> RenderRail["Render Related Content Rail"]
```

The type definitions do not enforce the decisions shown in this flow. They provide the data required by the code that reads, filters, orders, and renders the records.

## Component Interaction

Types Content Ref is a contract rather than an active service. Its main relationships are structural:

1. Persisted entity data can be represented as `ContentRef` values.
2. The related-content suggestion response can be represented as `ContentRefWithReason` values.
3. UI rails consume either shape through the shared base fields.
4. Chat-related code can re-export the definition, preserving one package-wide identity.

```mermaid
sequenceDiagram
    participant Store as JSONB Store
    participant Service as Suggestion Service
    participant Types as Types Content Ref
    participant Rail as Related Content Rail
    Store->>Types: Provide base content fields
    Service->>Types: Provide content fields and reason
    Types-->>Rail: Expose ContentRef-compatible data
    Rail->>Rail: Apply visibility and display order
    Rail-->>Rail: Render title, summary, media, and URL
```

## Visibility and Ordering Semantics

Two required fields describe how a reference participates in a collection:

- `visibility` is a closed union of `public` and `internal`. Consumers should preserve this distinction when deciding whether a reference can be shown in a particular context.
- `display_order` is a numeric ordering value. Consumers can use it to produce a deterministic related-content sequence.

Neither field has runtime validation in the interface itself. Invalid values can still enter JavaScript at runtime, so boundaries that accept external or persisted data should validate them before treating the value as a trusted `ContentRef`.

## Optional Metadata Semantics

The optional fields allow producers to return progressively richer content without creating multiple incompatible reference shapes:

- `targetPlatform` can identify a platform-specific destination and may be `null` when the destination is not platform-specific.
- `summary` supports a short preview but is not required for navigation.
- `image_url` and `image_bg_color` support media-aware presentation.
- `publishedAt` captures the day the record is listed under. The source contract explicitly allows this to represent publication, release, or an event start, and permits `null` when the date is unavailable.

The interface does not prescribe a date format for `publishedAt`; producers and consumers should agree on the serialized string format at their data boundary.

## Usage Patterns

### Base Related Content

Use `ContentRef` when the caller needs a navigable related-content item and does not need suggestion-engine metadata.

```typescript
function sortContent(items: ContentRef[]): ContentRef[] {
  return [...items].sort((left, right) => left.display_order - right.display_order);
}
```

### Suggestion Results

Use `ContentRefWithReason` when carrying the result of the related-content suggestion service. Because it extends `ContentRef`, code that accepts the base type can consume it without a conversion step.

```typescript
function getVisibleContent(items: ContentRefWithReason[]): ContentRef[] {
  return items.filter((item) => item.visibility === 'public');
}
```

The example intentionally returns the base view. The suggestion `reason` remains available to callers that need it, but the related-content rail is not required to render it.

## Design Decisions

### One Canonical Definition

The type was moved to a server-safe location so shared library code can import it without depending on chat-specific modules. Chat code re-exports the type instead of defining a second interface. This prevents subtle differences in field names, optionality, or visibility semantics across consumers.

### Data-Only Suggestion Metadata

`ContentRefWithReason` keeps the suggestion reason as an opaque string. This avoids importing hub-server vocabulary into the shared frontend package and allows the suggestion engine to evolve independently of presentation code.

### Explicit Public and Internal States

The visibility union makes the supported states discoverable to TypeScript consumers and prevents ordinary typed code from silently using arbitrary visibility labels.

### JSONB-Friendly Shape

The interface uses scalar values, optional fields, and a small nested-free structure. That makes it suitable for serialization in JSONB columns while retaining enough information for links, embeds, previews, and ordered rails.

## Boundaries and Validation

`ContentRef` is a compile-time TypeScript contract. It does not:

- Fetch content or suggestions.
- Validate URLs, identifiers, slugs, dates, or image values.
- Enforce that `display_order` is an integer or non-negative.
- Decide whether `internal` content is authorized for a viewer.
- Define the allowed values of `type`, `targetPlatform`, or `reason`.
- Render related-content cards or rails.

Validation should occur at boundaries such as JSONB deserialization, API response handling, or service adapters. In particular, consumers should verify required strings, the visibility union, and the shape of optional nullable fields before passing untrusted data into UI code.

## Maintenance Guidance

When changing this module:

1. Treat `ContentRef` as a shared package contract because chat and related-content paths use the same definition.
2. Preserve the distinction between optional fields and nullable fields. For example, `publishedAt` may be omitted or explicitly `null`, while `summary` is only optional.
3. Consider downstream JSONB records and suggestion responses when renaming fields.
4. Keep `reason` broad unless the shared package is intentionally made dependent on the hub-server reason vocabulary.
5. Update producers and consumers together when changing required fields or the meaning of `visibility` and `display_order`.

## Summary

Types Content Ref centralizes the shape of related content across OpenFrame frontend features. `ContentRef` supplies the canonical identity, destination, presentation, visibility, and ordering fields. `ContentRefWithReason` adds opaque suggestion-placement metadata while remaining assignable to the base contract. The module has no runtime behavior; its value is the stable boundary it provides between persisted content, suggestion services, chat re-exports, and related-content presentation.
