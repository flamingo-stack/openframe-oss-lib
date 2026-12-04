# Utils Content Ref Groups

The Utils Content Ref Groups module is the canonical configuration and ordering layer for `content_ref` types in the OpenFrame frontend library. It maps each registered content type to the metadata required to render related-content sections consistently across UI and server-side content surfaces.

The module is intentionally server-safe. It contains no component imports and keeps the configuration-to-renderer relationship one-way, allowing both the related-content rail and the hub's investor-email builder to share labels, ordering, layout choices, card sizes, and pagination behavior.

Source: [content-ref-groups.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/content-ref-groups.ts)

## Purpose And Responsibilities

The module provides five related responsibilities:

1. **Group configuration** — `CONTENT_REF_GROUPS` is the single registry for known content-reference types.
2. **Rendering metadata** — Each group declares a human-readable label, canonical order, layout mode, and card-size variant.
3. **Label resolution** — `getContentRefLabel` supplies registered labels, while `getContentRefLabelOrTitleCase` supplies a consistent fallback for unknown types.
4. **Cross-surface ordering** — `orderContentRefTypes` produces the same ordering for the related-content rail and investor-email output.
5. **Pagination policy** — `GROUP_PAGE_SIZE` defines the number of items displayed per type group before standard pagination is used.

Adding a supported content type is therefore primarily a registry change. Consumers do not need separate hardcoded type lists for the group label, ordering, or presentation metadata.

## Architecture Overview

The module sits between content-reference data and the surfaces that render or serialize that data. Its configuration is consumed by both client-facing related content and server-side email construction.

```mermaid
flowchart LR
    ContentRefs["Content Reference Types"] --> Registry["CONTENT_REF_GROUPS Registry"]
    Registry --> Labels["Shared Label Resolution"]
    Registry --> Ordering["Canonical Type Ordering"]
    Registry --> Presentation["Layout And Card Metadata"]
    Labels --> Rail["Related Content Rail"]
    Ordering --> Rail
    Presentation --> Rail
    Labels --> Email["Investor Email Builder"]
    Ordering --> Email
    Pagination["GROUP_PAGE_SIZE = 12"] --> Rail
```

### Module Boundaries

The module owns metadata and deterministic utility behavior. It does not own:

- Content retrieval or filtering.
- Entity-card rendering.
- Related-content suggestion generation.
- Email transport or template rendering.
- Pagination controls themselves.

The related-content renderer interprets `layout` and `gridSize`, while the email builder uses the shared label and ordering functions. Suggestion candidate generation occurs outside this module, although the registry keys form the basis for candidate discovery when the external resolution chain can handle a type.

## Core Data Model

### `ContentRefGroupConfig`

`ContentRefGroupConfig` describes how one content-reference type should be presented:

| Field | Type | Meaning |
| --- | --- | --- |
| `label` | `string` | Human-readable section heading. |
| `order` | `number` | Stable canonical position. Lower values appear first. |
| `layout` | `ContentRefLayout` | Either `list` for full-width rows or `grid` for responsive columns. |
| `gridSize` | `ContentRefGridSize` | Card-size variant passed to entity-card dispatch. |

`ContentRefLayout` is the union `'list' | 'grid'`.

`ContentRefGridSize` is the literal union `'lg' | 'default' | 'sm'`. It intentionally duplicates the relevant entity-card size values so the configuration remains independent of component imports and avoids an import cycle. The union must remain aligned with the renderer's `EntityCardSize` type when new sizes are introduced.

### `CONTENT_REF_GROUPS`

`CONTENT_REF_GROUPS` is a `Record<string, ContentRefGroupConfig>`. The current registry contains these entries:

| Type | Label | Order | Layout | Card Size |
| --- | --- | ---: | --- | --- |
| `investor_update` | Investor Updates | 1 | Grid | Default |
| `product_release` | Product Releases | 2 | List | Large |
| `podcast` | Podcasts | 3 | List | Default |
| `webinar` | Webinars | 4 | List | Default |
| `case_study` | Case Studies | 5 | Grid | Default |
| `event` | Events | 6 | List | Default |
| `blog_post_existing` | Blog Posts | 7 | Grid | Default |
| `customer_interview` | Customer Interviews | 8 | Grid | Default |
| `onboarding_guide` | Onboarding Guides | 9 | List | Default |
| `what_i_shipped` | What I Shipped | 10 | Grid | Default |
| `how_i_work` | How I Work | 11 | Grid | Default |
| `ai_prompt` | Squawkbox | 12 | Grid | Default |

The numeric order is deliberately independent of object insertion order. Consumers that need canonical ordering should use `orderContentRefTypes` rather than iterating over an arbitrary input collection.

## Public API

### `getContentRefLabel`

```typescript
getContentRefLabel(type: string): string | null
```

Returns the configured label for a registered type. Unknown types return `null`, leaving the fallback decision to the caller. This is useful when a caller needs to distinguish a configured type from an unregistered one.

Examples:

```typescript
getContentRefLabel('product_release')
// 'Product Releases'

getContentRefLabel('podcast_guest')
// null
```

### `getContentRefLabelOrTitleCase`

```typescript
getContentRefLabelOrTitleCase(type: string): string
```

Returns the configured label for a known type. For an unknown type, it replaces underscores with spaces and title-cases word initials.

This shared fallback prevents cross-surface drift. For example, `podcast_guest` becomes `Podcast Guest` wherever the helper is used, rather than allowing one surface to display a raw identifier and another to display a formatted label.

```typescript
getContentRefLabelOrTitleCase('case_study')
// 'Case Studies'

getContentRefLabelOrTitleCase('podcast_guest')
// 'Podcast Guest'
```

The fallback is intentionally lightweight: it formats underscores and word starts but does not provide an abbreviation dictionary or content-type validation.

### `orderContentRefTypes`

```typescript
orderContentRefTypes(present: Iterable<string>): string[]
```

Returns a de-duplicated list of present types in two phases:

1. Registered types are selected from `CONTENT_REF_GROUPS` and sorted by ascending `order`.
2. Unregistered types are appended in insertion order from the input iterable.

The function constructs a `Set` first, so repeated input values appear only once. Registered types that are not present are omitted.

```mermaid
flowchart TD
    Input["Iterable Of Present Types"] --> Deduplicate["Create Set"]
    Deduplicate --> Registered["Select Registered Types"]
    Registered --> Sort["Sort By Ascending Order"]
    Deduplicate --> Unknown["Select Unregistered Types"]
    Unknown --> Preserve["Preserve Set Insertion Order"]
    Sort --> Combine["Concatenate Registered And Unknown"]
    Preserve --> Combine
    Combine --> Output["Ordered Unique Type List"]
```

This behavior gives known content types a stable product-defined order while preserving forward compatibility for types that have not yet been added to the registry.

### `GROUP_PAGE_SIZE`

```typescript
GROUP_PAGE_SIZE
// 12
```

`GROUP_PAGE_SIZE` is the per-type page size for the related-content rail. Groups larger than twelve items use the standard pagination control rather than a nested scroll container.

The value is required to stay at or above the largest suggestion fill configured by the hub. This prevents currently generated related-content groups from paginating unnecessarily, while still allowing genuinely large groups, such as author-page collections, to paginate.

## Rendering And Data Flow

The following flow shows how a related-content surface can use the module without implementing per-type rules locally.

```mermaid
sequenceDiagram
    participant Source as "Content Source"
    participant Resolver as "Related Content Resolver"
    participant Config as "Utils Content Ref Groups"
    participant Section as "Related Content Section"
    participant Cards as "Entity Card Dispatch"

    Source->>Resolver: Provide content references
    Resolver->>Config: Request type ordering
    Config-->>Resolver: Ordered unique types
    Resolver->>Config: Resolve label and presentation metadata
    Config-->>Resolver: Label, layout, and card size
    Resolver->>Section: Provide grouped content
    Section->>Cards: Render each item with configured card size
    Cards-->>Section: Render cards in list or grid layout
    Section-->>Source: Display related content sections
```

The configuration metadata has these rendering effects:

- `label` becomes the section heading.
- `order` determines section position.
- `layout: 'list'` selects one full-width card per row.
- `layout: 'grid'` selects a responsive multi-column arrangement.
- `gridSize` is forwarded to the per-type entity-card dispatch.
- `GROUP_PAGE_SIZE` determines when a group needs another page.

`'lg'` is the canonical large-card variant used by the product-release group. The other current entries use `'default'`, which represents the denser legacy card variant. `'sm'` is part of the allowed configuration type but is not currently selected by the registry.

## Cross-Surface Consistency

The module is designed to keep two output surfaces aligned:

| Surface | Shared behavior |
| --- | --- |
| Related-content section | Uses labels, ordering, layout, card size, and page size for visual grouping. |
| Investor-email builder | Uses labels and ordering for serialized content presentation. |
| Suggestion candidate derivation | Uses registry keys as candidate types, subject to the hub's type-to-entity and retrieval configuration. |

A new registry entry can become a suggestion candidate only when the external hub resolution chain can resolve the type through its type-to-entity and retrieval configuration. Unresolvable entries are expected to be dropped by that integration at module load time; registry membership alone does not guarantee that suggestions can be generated.

## Extension Guide

To add a new content type:

1. Add one `ContentRefGroupConfig` entry to `CONTENT_REF_GROUPS`.
2. Assign a unique, stable `order` value.
3. Choose `list` or `grid` based on the card presentation required by the content type.
4. Select `lg` when a canonical large card exists; otherwise use the appropriate supported size.
5. Confirm that the entity-card dispatch understands the selected `gridSize`.
6. Confirm that the hub's type-to-entity and retrieval configuration can resolve the new key if it should participate in suggestions.
7. Verify both the related-content rail and investor-email output use the expected label and ordering.

Do not add separate per-type label or ordering switches in consumers. The registry is the intended single source of truth.

## Behavioral Invariants

The following invariants are important for maintainers:

- Known types always use their configured labels when resolved through the shared helpers.
- Unknown types remain usable: they receive a title-cased fallback and appear after registered types when ordered.
- Ordering is deterministic for a given set of input types.
- Duplicate input types are removed by `orderContentRefTypes`.
- The registry's `order` values, not object insertion order, define canonical ordering.
- Configuration remains server-safe and must not import client-only components.
- `ContentRefGridSize` must remain in lockstep with the renderer's entity-card size union.
- `GROUP_PAGE_SIZE` must not be reduced below the largest suggestion fill without reviewing pagination behavior across related-content surfaces.

## Operational Considerations

This module is configuration-heavy and has no network, storage, or asynchronous behavior. Most failures are therefore integration mismatches rather than runtime infrastructure failures. When a new group does not render as expected, inspect the following areas:

1. The content reference uses the exact registry key, including underscores and spelling.
2. The selected layout and card size are supported by the related-content renderer.
3. The entity-card dispatch has a card implementation for the content type.
4. The hub's suggestion resolution chain recognizes the type when suggestions are expected.
5. The email builder and related-content section both consume the shared helpers rather than local formatting logic.

Because unknown types are intentionally supported, an unfamiliar type may still appear with a fallback heading and at the end of the ordered list. That behavior indicates forward-compatible handling, not necessarily that the type is fully integrated into every downstream surface.

## Summary

Utils Content Ref Groups centralizes the metadata and deterministic utility functions needed to present related content consistently. `CONTENT_REF_GROUPS` defines the supported taxonomy and rendering metadata, the label helpers provide shared naming behavior, `orderContentRefTypes` preserves canonical ordering with forward-compatible handling for unknown types, and `GROUP_PAGE_SIZE` standardizes pagination. Keeping these decisions in one server-safe module prevents divergence between frontend related-content rendering and server-side investor-email generation.
