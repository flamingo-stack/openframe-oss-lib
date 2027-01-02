# Types Entity Platform

The Types Entity Platform module defines the shared TypeScript contract for platform associations attached to content entities. It models a hydrated row from the `entity_platforms` junction data, including association metadata and platform fields embedded by the hub layer.

The module contains one public interface, `EntityPlatformAssoc`. Case studies, blog posts, and customer interviews can reuse this shape for their platform-association arrays rather than maintaining separate, potentially divergent interfaces.

## Module Responsibilities

The Types Entity Platform module is intentionally a type-only boundary. It does not perform database access, hydration, sorting, URL construction, or validation at runtime. Its responsibilities are to:

- Describe the identifiers and feature metadata of an entity-to-platform association.
- Represent optional platform fields that are spread onto hydrated association rows.
- Preserve compatibility with administrative responses that use an alternate platform-name field.
- Provide one reusable shape for multiple entity domains.

The source definition is available in [`entity-platform.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/entity-platform.ts).

## Architecture Overview

`EntityPlatformAssoc` sits between the data shape produced by the hub or API layer and frontend consumers that render, filter, or resolve platform-linked content. The interface is shared by entity-specific models, while the actual hydration behavior belongs to the producing layer.

```mermaid
flowchart LR
    JunctionData["entity_platforms junction row"] --> Hydration["Hub hydration and PLATFORM_EMBED"]
    Hydration --> Association["EntityPlatformAssoc"]
    Association --> CaseStudy["Case study platform associations"]
    Association --> BlogPost["Blog post platform associations"]
    Association --> Interview["Customer interview platform associations"]
    Association --> UrlLogic["Content URL and platform display logic"]
```

The interface is published as part of the `@flamingo-stack/openframe-frontend-core` package. The package is one of the repository's published npm artifacts and is consumed by the OpenFrame OSS Frontend.

## EntityPlatformAssoc

`EntityPlatformAssoc` represents a hydrated association between an entity and a platform.

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `platform_id` | `string` | Yes | Identifier of the associated platform record. |
| `is_featured` | `boolean` | Yes | Whether the platform is featured for the entity. |
| `featured_order` | `number \| null` | No | Optional ordering value for featured platforms. A `null` value preserves an explicitly empty order. |
| `name` | `string` | No | Platform name spread from the platform record. URL composition rules may use this field when resolving a record address. |
| `display_name` | `string` | No | Optional presentation-oriented platform name. |
| `platform_name` | `string` | No | Alternate platform-name field used by some administrative fetches. |
| `id` | `string` | No | Optional identifier supplied by a hydrated or administrative response. |
| `created_at` | `string` | No | Optional association creation timestamp. |

The required fields identify the association and its featured state. The optional fields accommodate the enriched response variants described by the source contract without forcing every producer to supply the same projection.

## Data Shape

The source interface is structurally equivalent to the following TypeScript contract:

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

The source comments provide two important invariants:

1. Hydrated association arrays are expected to be ordered featured-first by the producing hub layer.
2. Platform record fields may be embedded directly on each association through `PLATFORM_EMBED`.

Those invariants explain why the interface includes both junction metadata (`platform_id`, `is_featured`, and `featured_order`) and platform-level fields (`name` and `display_name`). The interface documents the resulting shape; it does not enforce ordering or perform embedding.

## Association Lifecycle

A typical association moves through the system as follows:

```mermaid
flowchart TD
    Source["Entity and platform records"] --> Junction["entity_platforms association"]
    Junction --> Embed["PLATFORM_EMBED field projection"]
    Embed --> Order["Featured-first ordering"]
    Order --> Hydrated["Hydrated EntityPlatformAssoc array"]
    Hydrated --> Consumer["Entity-specific frontend consumer"]
    Consumer --> Display["Platform label, badge, link, or URL"]
```

### Hydration

A producer reads the junction row and may add platform record fields to it. The resulting object is the hydrated shape represented by `EntityPlatformAssoc`.

### Ordering

The source contract states that rows arrive featured-first. Consumers can therefore preserve the received order when presenting featured platform associations, while using `featured_order` when they need an explicit ordering value.

### Consumption

Entity-specific consumers can type their platform arrays with `EntityPlatformAssoc[]`. This keeps the common association contract centralized and allows each entity model to add its own fields independently.

## Component Interaction

The module has no runtime dependencies and no child modules. Its interaction is entirely through structural typing:

```mermaid
classDiagram
    class EntityPlatformAssoc {
        +string platform_id
        +boolean is_featured
        +number featured_order
        +string name
        +string display_name
        +string platform_name
        +string id
        +string created_at
    }
    class EntityPlatformCollection {
        +EntityPlatformAssoc[] platforms
    }
    EntityPlatformCollection --> EntityPlatformAssoc : contains
```

The diagram shows `featured_order` as a nullable optional value conceptually; the TypeScript definition is authoritative and permits `number`, `null`, or omission for that property.

## Usage Guidance

### Use the Shared Interface for Entity Platform Arrays

When a content entity exposes a hydrated platform association list, use `EntityPlatformAssoc[]` rather than recreating the fields locally. This prevents differences between case-study, blog-post, and customer-interview projections.

```typescript
interface ContentRecord {
  platforms: EntityPlatformAssoc[];
}
```

### Treat Optional Names as Response Variants

Consumers should choose the most appropriate available name in this order only when that precedence is part of the consuming feature's contract. A defensive presentation fallback can be expressed as:

```typescript
const platformLabel =
  association.display_name ??
  association.name ??
  association.platform_name ??
  association.platform_id;
```

The interface does not declare a universal precedence between `display_name`, `name`, and `platform_name`; consumers should preserve the semantics of their API response or UI surface.

### Preserve Nullability

`featured_order` is optional and nullable. Consumers should distinguish among an absent value, an explicit `null`, and a numeric order when that distinction matters for sorting or serialization.

### Do Not Infer Runtime Guarantees from the Type

The interface does not validate identifiers, guarantee that the referenced platform still exists, or ensure that `created_at` uses a particular timestamp format. Those guarantees must come from the producing API, repository, or validation layer.

## Integration Boundaries

| Boundary | Role of Types Entity Platform |
| --- | --- |
| Junction or API projection | Provides the target shape for a hydrated association row. |
| Hub hydration | Supplies embedded platform fields and featured-first ordering described by the source contract. |
| Entity models | Reuse the association contract for platform arrays across content types. |
| Frontend presentation | Reads platform names, featured state, ordering, and identifiers for labels, badges, links, or URL resolution. |
| Administrative fetches | Can populate the optional `platform_name`, `id`, and `created_at` fields without changing the shared contract. |

## Testing and Maintenance Considerations

Because the module contains an interface only, its primary verification concerns are compile-time compatibility and shape consistency:

- Confirm that entity-specific platform arrays remain assignable to `EntityPlatformAssoc[]`.
- Keep `platform_id` and `is_featured` required unless the upstream association contract changes.
- Add new optional fields when a hydrated response gains a compatible projection used by multiple entities.
- Avoid creating entity-specific copies of the interface.
- Update consumers together if a field changes name or meaning, especially the platform-name aliases.

The code graph currently reports no separately indexed callers or tests for this interface. That absence is not proof that the public type is unused because the repository graph has partial coverage; the published package contract and the source comments identify it as a shared public shape.

## Summary

Types Entity Platform is a small but important contract module. `EntityPlatformAssoc` standardizes the hydrated representation of entity-to-platform links, combining required junction metadata with optional embedded platform and administrative fields. Keeping this shape centralized allows multiple frontend entity models to consume the same association data without drifting definitions, while leaving hydration, ordering, validation, and presentation behavior to their respective layers.
