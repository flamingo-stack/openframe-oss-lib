# Types Content Ref

The Types Content Ref module defines the shared TypeScript contract for related content links and embeds. It provides one server-safe representation for content surfaced in related-content rails, including investor updates, performance baselines, and other entities that store related content in JSONB columns.

The module is intentionally data-only. It does not fetch content, validate records, resolve URLs, render cards, or apply recommendation logic.

## Module Scope

The module exports two related types:

- `ContentRef`, the canonical content reference shape.
- `ContentRefWithReason`, an extended shape used by the related-content suggestion service.

`ContentRef` is defined once in the shared frontend-core package so consumers do not maintain competing definitions across server-side libraries, chat types, and related-content UI code.

## Architecture Overview

```mermaid
flowchart TD
    Storage["JSONB Related Content"] --> ContentRef["ContentRef"]
    ContentRef --> EntityRails["Related Content Rails"]
    ContentRef --> ChatTypes["Chat Type Re-exports"]
    SuggestionService["Related Content Suggestion Service"] --> ContentRefReason["ContentRefWithReason"]
    ContentRefReason --> EntityRails
```

The type layer sits between persisted or service-produced data and the consumers that display related content. It does not own either side of that boundary.

## Core Types

### Content Ref

`ContentRef` describes a content item that can be linked to or embedded by a consuming feature.

| Property | Type | Required | Purpose |
| --- | --- | --- | --- |
| `type` | `string` | Yes | Identifies the content or entity kind. |
| `id` | `string` | Yes | Identifies the referenced record. |
| `slug` | `string` | Yes | Provides the human-readable or route-oriented identifier. |
| `url` | `string` | Yes | Stores the destination URL for the reference. |
| `targetPlatform` | `string \| null` | No | Identifies the platform associated with the content. It may be omitted or explicitly set to `null`. |
| `title` | `string` | Yes | The primary display title. |
| `summary` | `string` | No | Optional descriptive text for previews or cards. |
| `image_url` | `string` | No | Optional image URL for the content preview. |
| `image_bg_color` | `string` | No | Optional background color used when presenting the image. |
| `visibility` | `'public' \| 'internal'` | Yes | Controls whether the reference is public or internal. |
| `display_order` | `number` | Yes | Determines the reference's position in an ordered related-content collection. |

The required fields provide identity, navigation, presentation, visibility, and ordering. Optional fields allow consumers to render richer previews without requiring every content source to provide media or summaries.

### Content Ref With Reason

`ContentRefWithReason` is an intersection type:

```typescript
ContentRef & { reason: string }
```

It represents a normal content reference returned by the related-content suggestion service with an additional placement reason. The `reason` field is deliberately typed as `string` because the service's narrower reason vocabulary belongs to the hub-server implementation rather than this shared data contract.

The reason is metadata for consumers and is not intended to be rendered by the related-content rail itself.

## Field Semantics

### Identity and Navigation

The `type`, `id`, and `slug` fields together identify the source record and its content category. The `url` field supplies the navigation or embed destination. The type does not prescribe URL construction rules; it carries the URL that an upstream producer has already selected.

### Presentation Metadata

`title` is always available for a basic representation. `summary`, `image_url`, and `image_bg_color` are optional enhancements for cards, previews, or related-content rails. Consumers should be able to render a useful reference when these optional fields are absent.

### Visibility

`visibility` is a closed string union with two supported values:

- `public` indicates content intended for public presentation.
- `internal` indicates content restricted to internal contexts.

The type communicates the producer's classification. Authorization and access enforcement remain responsibilities of the service or application handling the content.

### Ordering

`display_order` is a numeric position used to keep related references deterministic. A collection can sort by this value before rendering or serializing the rail. The interface does not define whether numbering starts at zero or one, so producers and consumers should agree on that convention at the collection boundary.

## Data Flow

```mermaid
flowchart LR
    Producer["Content Producer"] --> Record["ContentRef Record"]
    Record --> Jsonb["JSONB Storage"]
    Jsonb --> Loader["Entity Loader"]
    Loader --> Rail["Related Content Rail"]
    Suggestion["Suggestion Service"] --> Enriched["ContentRefWithReason"]
    Enriched --> Rail
```

A typical flow is:

1. A content producer creates a reference with identity, destination, presentation metadata, visibility, and order.
2. The reference is stored with the owning entity, including in JSONB-backed records.
3. An entity loader returns the reference to an application boundary.
4. A related-content consumer orders and presents the references.
5. When the suggestion service provides placement metadata, the result uses `ContentRefWithReason` without changing the base content contract.

## Component Interaction

```mermaid
sequenceDiagram
    participant Producer as Content Producer
    participant Store as JSONB Store
    participant Loader as Entity Loader
    participant Rail as Related Content Rail
    Producer->>Store: Persist content reference
    Store-->>Loader: Return stored reference
    Loader-->>Rail: Provide ordered references
    Rail->>Rail: Apply visibility context and presentation rules
    Rail-->>Producer: Render or link to selected content
```

The sequence illustrates the contract boundary rather than a concrete runtime implementation. `ContentRef` does not define the storage adapter, loader, or rail component.

## Lifecycle and Processing Rules

```mermaid
stateDiagram-v2
    [*] --> Produced
    Produced --> Stored: Persist reference
    Stored --> Loaded: Read owning entity
    Loaded --> Ordered: Sort by display_order
    Ordered --> Presented: Apply consumer presentation rules
    Presented --> [*]
```

The type supports the lifecycle but does not execute any of these transitions. In particular, it does not validate URL reachability, check permissions, resolve platform-specific routes, or choose recommendation tiers.

## Compatibility and Ownership

The module is the server-safe home for the package-wide `ContentRef` definition. It was relocated from chat entity types when related-content functionality moved into a library boundary. Chat-facing code can re-export the type, but the canonical definition remains here so shared consumers use the same field names and visibility union.

`ContentRefWithReason` intentionally keeps the recommendation reason broad. This prevents hub-server-specific vocabulary from becoming a dependency of the shared frontend-core package while preserving the metadata returned by the suggestion service.

## Usage Guidance

Use `ContentRef` when a component, service, or persistence model needs to represent a related content item:

```typescript
import type { ContentRef } from '@flamingo-stack/openframe-frontend-core'

const reference: ContentRef = {
  type: 'case-study',
  id: 'case-study-42',
  slug: 'automating-device-management',
  url: '/case-studies/automating-device-management',
  title: 'Automating Device Management',
  visibility: 'public',
  display_order: 1,
}
```

Use `ContentRefWithReason` at boundaries that consume suggestion-service results:

```typescript
import type { ContentRefWithReason } from '@flamingo-stack/openframe-frontend-core'

function selectSuggestedContent(item: ContentRefWithReason): ContentRefWithReason {
  return item
}
```

When constructing a value, provide all required fields. Treat optional fields as genuinely optional, and preserve `null` for `targetPlatform` when that distinction is meaningful to the producer.

## Extension Guidelines

When extending the contract:

1. Prefer additive optional fields for presentation metadata that may not be available for every source.
2. Preserve the existing snake_case field names because they correspond to persisted and serialized data.
3. Keep access-control decisions outside the type definition.
4. Avoid adding service-specific recommendation vocabularies to `ContentRef`.
5. Update every producer and consumer that serializes or deserializes the contract when adding a required field.
6. Keep the canonical definition in this server-safe module rather than creating another package-local interface.

## Source Reference

The implementation is in [`openframe-frontend-core/src/types/content-ref.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/content-ref.ts).
