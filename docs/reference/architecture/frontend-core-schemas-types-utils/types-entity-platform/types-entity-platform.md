# Types Entity Platform

The Types Entity Platform module defines the shared TypeScript contract for hydrated platform associations attached to content entities. Its single interface, `EntityPlatformAssoc`, represents an `entity_platforms` junction row after the platform record has been embedded into the row.

The contract is intentionally shared by case studies, blog posts, and customer interviews. Centralizing the shape prevents each entity-specific platform array from drifting and gives frontend code a consistent way to identify platforms, preserve featured ordering, and compose platform-aware content URLs.

## Module Scope

| Item | Details |
| --- | --- |
| Package area | `openframe-frontend-core` |
| Source file | [`entity-platform.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/entity-platform.ts) |
| Public symbol | `EntityPlatformAssoc` |
| Language | TypeScript |
| Runtime behavior | None; the module exports a compile-time interface |
| Primary consumers | Entity-specific platform association types and platform-aware content presentation code |

The module does not fetch records, transform arrays, or enforce validation at runtime. Hydration is performed by the hub layer, described by the source comment as `attachPlatformsToRows`; this interface documents the result that downstream code receives.

## Architecture Overview

`EntityPlatformAssoc` sits between persisted junction data and entity-specific content models. The association retains the junction identity and presentation metadata while accepting selected fields spread from the related platform record.

```mermaid
flowchart LR
    JunctionRow["Entity-platform junction row"] --> Hydrator["Platform hydration"]
    PlatformRecord["Platform record"] --> Hydrator
    Hydrator --> Assoc["EntityPlatformAssoc"]
    Assoc --> CaseStudy["Case study platform array"]
    Assoc --> BlogPost["Blog post platform array"]
    Assoc --> Interview["Customer interview platform array"]
    Assoc --> Urls["Platform-aware URL composition"]
```

The interface is therefore a boundary contract rather than a domain service. It describes one normalized association shape that can be embedded in multiple parent entities.

## EntityPlatformAssoc Contract

```typescript
export interface EntityPlatformAssoc {
  platform_id: string;
  is_featured: boolean;
  featured_order?: number | null;
  name?: string;
  display_name?: string;
  platform_name?: string;
  id?: string;
  created_at?: string;
}
```

### Required Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `platform_id` | `string` | Identifier of the associated platform. This is the stable association target and is always present. |
| `is_featured` | `boolean` | Whether the platform is featured for the parent entity. Consumers can use this flag to distinguish featured associations from ordinary associations. |

The required fields are sufficient to identify the platform relationship and its primary presentation state, even when no platform record fields have been embedded.

### Optional Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `featured_order` | `number \| null` | Optional ordering value for featured platforms. `null` represents an explicitly empty order, while omission represents data that was not supplied. |
| `name` | `string` | Platform name spread from the embedded platform record. It supports platform-aware URL composition without type casts. |
| `display_name` | `string` | Optional user-facing platform label from the embedded platform record. |
| `platform_name` | `string` | Compatibility alias used by some administrative fetches, including the case-study administrative path. |
| `id` | `string` | Optional row or record identifier when the source query exposes one in addition to `platform_id`. |
| `created_at` | `string` | Optional association creation timestamp. The interface does not constrain the timestamp encoding. |

Optionality reflects the different query projections that can hydrate the association. It should not be interpreted as evidence that every consumer can omit platform metadata: code that needs a label or URL input must handle an absent value explicitly.

## Data Flow

The expected data flow begins with a junction row and a related platform record. Hydration combines them into the shared association shape, after which parent entity models expose arrays of these objects.

```mermaid
sequenceDiagram
    participant Store as Persisted data
    participant Hub as Hydration hub
    participant Entity as Entity model
    participant UI as Content UI
    Store->>Hub: Read entity-platform junction rows
    Store->>Hub: Read platform records
    Hub->>Hub: Attach platform fields to each row
    Hub->>Entity: Return EntityPlatformAssoc array
    Entity->>UI: Expose featured state and platform metadata
    UI->>UI: Order featured items and compose links
```

The source comment specifies that hydrated rows arrive featured-first. That ordering is an input characteristic of the hydration path; `EntityPlatformAssoc` itself does not guarantee ordering through a TypeScript type. Consumers should preserve the supplied order unless they intentionally apply a different sort.

## Component Interaction

```mermaid
flowchart TD
    Input["Entity rows"] --> Attach["attachPlatformsToRows"]
    Platform["Embedded platform fields"] --> Attach
    Attach --> Contract["EntityPlatformAssoc"]
    Contract --> Featured["Featured filtering"]
    Contract --> Ordering["Featured ordering"]
    Contract --> Naming["Platform label selection"]
    Contract --> Linking["URL composition"]
    Featured --> EntityViews["Entity-specific views"]
    Ordering --> EntityViews
    Naming --> EntityViews
    Linking --> EntityViews
```

The interface does not select between `name`, `display_name`, and `platform_name`. That decision belongs to the consuming query or presentation layer. In particular, `platform_name` exists as an alias for compatibility with administrative fetches, not as a replacement for the canonical embedded `name` field.

## Usage Model

A parent entity can expose its associations as an array of the shared type:

```typescript
import type { EntityPlatformAssoc } from './entity-platform';

interface ContentEntity {
  platforms: EntityPlatformAssoc[];
}

function featuredPlatforms(platforms: EntityPlatformAssoc[]) {
  return platforms.filter((platform) => platform.is_featured);
}
```

A consumer that uses featured ordering should account for the nullable and optional value:

```typescript
function orderFeaturedPlatforms(platforms: EntityPlatformAssoc[]) {
  return [...platforms].sort((left, right) => {
    const leftOrder = left.featured_order ?? Number.MAX_SAFE_INTEGER;
    const rightOrder = right.featured_order ?? Number.MAX_SAFE_INTEGER;
    return leftOrder - rightOrder;
  });
}
```

These examples demonstrate consumption only. They do not imply that the module exports helper functions; the module exports the interface contract.

## Invariants And Edge Cases

- `platform_id` is always a string. Consumers should use it as the association key instead of assuming that optional `id` is present.
- `is_featured` is always a boolean, so featured filtering does not require truthiness checks against missing values.
- `featured_order` may be absent or explicitly `null`. Both cases require a fallback when sorting.
- `name`, `display_name`, and `platform_name` may not all be available in every query projection. URL and label code should define a clear fallback policy.
- The association can contain both `platform_id` and `id`; they should not be treated as interchangeable without knowing which identifier a query returned.
- `created_at` is represented as a string and has no format constraint in this interface. Date parsing belongs to the consumer that needs temporal operations.
- The interface does not guarantee uniqueness, deduplication, or ordering. Those properties are supplied by the hydration and query layers.

## Process Flow

```mermaid
flowchart TD
    Start["Receive hydrated association"] --> Required["Read platform_id and is_featured"]
    Required --> FeaturedCheck{{"Is featured?"}}
    FeaturedCheck -->|"Yes"| Order["Use featured_order when available"]
    FeaturedCheck -->|"No"| Standard["Keep in ordinary platform collection"]
    Order --> Label["Resolve an available platform label"]
    Standard --> Label
    Label --> Link["Compose platform-aware URL when metadata permits"]
    Link --> Render["Render entity content"]
```

This flow is a consumer-side interpretation of the contract. The interface itself only supplies the fields; it does not perform the branching, ordering, label resolution, or link composition.

## Integration Boundaries

### Entity Content Models

Case studies, blog posts, and customer interviews use the same association shape for their platform arrays. A change to this interface can affect all three families simultaneously, so additions and renames should be evaluated as shared contract changes rather than local entity changes.

### Platform-Aware URL Composition

The embedded `name` field exists specifically to support platform-aware URL composition without casts. Consumers should treat missing `name` as a valid partial-hydration state and avoid assuming that every association came from the same query.

### Administrative Fetches

Some administrative fetches add `platform_name`. This compatibility field allows the shared type to represent those responses without requiring a separate administrative association type. New code should preserve this compatibility behavior unless all affected fetches and consumers are migrated together.

## Maintenance Guidance

When extending the contract:

1. Confirm whether the field is present on the junction row, the embedded platform record, or only a specialized query projection.
2. Keep fields optional when existing query paths can legitimately omit them.
3. Check every entity-specific platform association that references the shared shape.
4. Preserve the distinction between `platform_id` and optional `id`.
5. Verify consumers that compose labels or URLs before changing field names or aliases.
6. Treat removals and renames as cross-feature TypeScript API changes.

## Summary

Types Entity Platform is a small but central frontend contract. `EntityPlatformAssoc` standardizes hydrated platform relationships across content entities, carries featured-state metadata, and exposes optional embedded platform fields needed by presentation and URL-building code. Its value is consistency: one shared shape keeps platform associations aligned across entity families while allowing different backend projections to remain representable.
