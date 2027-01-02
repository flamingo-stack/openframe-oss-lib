# Types Entity List

The Types Entity List module defines the shared TypeScript contract for grouped lists of content records in OpenFrame Frontend Core. It provides a compact list-item shape derived from `ContentRef` and a group-level shape that carries a display label, a total count, and the records currently available to render.

The module is intentionally data-only. It does not fetch records, sort them, render a list, or define navigation behavior. Consumers use its types to keep list responses and list-oriented UI components consistent across content domains such as articles, stories, events, or other publishable records.

Source: [entity-list.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/entity-list.ts)

## Module Scope

Types Entity List contains one exported interface and one supporting type:

- `EntityListItem` is a projected view of `ContentRef` containing identity, navigation, presentation, platform, and publication fields needed by a list row or card.
- `EntityListGroupData` represents one grouped section of a larger list response. It identifies the group, gives it a user-facing label, records the total available count, and carries the first set of items.

The module depends on the `ContentRef` contract from `./content-ref`. Because `EntityListItem` is defined with TypeScript `Pick`, changes to the selected `ContentRef` fields are reflected automatically in the list-item contract.

## Architecture Overview

The module sits at the boundary between a general content reference model and list-specific presentation data. A producer can retain the complete `ContentRef` model internally while exposing only the fields required for list navigation and display.

```mermaid
flowchart LR
    ContentRef["Content Reference"] -->|"Pick selected fields"| EntityListItem["Entity List Item"]
    EntityListItem --> GroupData["Entity List Group Data"]
    GroupData --> ListResponse["Grouped List Consumer"]
    ListResponse --> ListView["List or Card View"]
```

### Relationship to Content Reference

`ContentRef` is the source contract. It includes the selected list fields plus additional metadata such as `summary`, `image_bg_color`, `visibility`, and `display_order`. `EntityListItem` deliberately excludes those additional fields and therefore acts as a narrower transport and rendering shape.

The selected fields are:

| Field | Source type | Role in a list |
| --- | --- | --- |
| `type` | `string` | Identifies the content kind. |
| `id` | `string` | Provides stable record identity. |
| `slug` | `string` | Provides a human-readable or route-friendly identifier. |
| `url` | `string` | Supplies the destination opened by the list item. |
| `title` | `string` | Supplies the primary visible text. |
| `image_url` | `string \| undefined` | Supplies optional cover or thumbnail media. |
| `targetPlatform` | `string \| null \| undefined` | Identifies an associated platform when applicable. |
| `publishedAt` | `string \| null \| undefined` | Identifies the publication, release, or event day when available. |

The optionality of `image_url`, `targetPlatform`, and `publishedAt` is inherited from `ContentRef`. Consumers should treat these values as potentially absent rather than assuming that every list record has an image, platform, or date.

## Type Definitions

### Entity List Item

`EntityListItem` is a type alias created with `Pick<ContentRef, ...>`. It does not introduce a second independent record model; it creates a compile-time projection of the canonical content reference.

```typescript
import type { ContentRef } from './content-ref';

export type EntityListItem = Pick<
  ContentRef,
  'type' | 'id' | 'slug' | 'url' | 'title' | 'image_url' | 'targetPlatform' | 'publishedAt'
>;
```

This design provides two useful guarantees:

1. The list item uses the same field names and field types as `ContentRef`.
2. Fields not needed by the list, including `summary`, `visibility`, and `display_order`, are not part of the required list-item contract.

The type does not enforce uniqueness, ordering, pagination, or URL validity. Those concerns belong to the producer or the consuming list component.

### Entity List Group Data

`EntityListGroupData` describes one logical group in a grouped list response:

```typescript
export interface EntityListGroupData {
  type: string;
  label: string;
  total: number;
  items: EntityListItem[];
}
```

Its fields have the following responsibilities:

| Field | Required | Meaning |
| --- | --- | --- |
| `type` | Yes | Stable machine-readable group identifier. |
| `label` | Yes | Human-readable heading displayed above the group. |
| `total` | Yes | Number of records available for the group, which may exceed `items.length`. |
| `items` | Yes | The records currently supplied to the consumer. |

The distinction between `total` and `items.length` supports partial results. For example, a group can report that it contains many records while returning only the first page for an initial view.

## Data Flow

A typical flow starts with a content source that produces complete content references. A mapper or API boundary projects those references to `EntityListItem` values, groups them, and sends them to a list consumer.

```mermaid
flowchart TD
    Source["Content Source"] --> References["ContentRef Records"]
    References --> Projection["Select List Fields"]
    Projection --> Items["EntityListItem Array"]
    Items --> Grouping["Assign Group Type and Label"]
    Grouping --> Counts["Attach Total Count"]
    Counts --> GroupData["EntityListGroupData"]
    GroupData --> Consumer["List Consumer"]
    Consumer --> Navigation["Open Item URL"]
```

The module itself only defines the shapes at the `Projection` and `GroupData` stages. Fetching, projection at runtime, grouping, counting, and navigation are implemented by external consumers.

## Component Interaction

The following interaction illustrates how a producer and a UI consumer can use the contracts without coupling the UI to the full `ContentRef` model.

```mermaid
sequenceDiagram
    participant Producer as Content Producer
    participant Contract as Types Entity List
    participant Consumer as List Consumer
    Producer->>Producer: Load content references
    Producer->>Contract: Project selected ContentRef fields
    Contract-->>Producer: EntityListItem values
    Producer->>Contract: Assemble group metadata and items
    Contract-->>Producer: EntityListGroupData shape
    Producer-->>Consumer: Provide grouped list data
    Consumer->>Consumer: Render label, count, title, media, and date
    Consumer->>Consumer: Navigate using item URL
```

Types are erased at runtime, so the contract does not validate incoming data. Runtime validation, if required for external responses, must be performed by the API or application layer before values are treated as `EntityListGroupData`.

## Process Flow for Rendering a Group

A consumer can use the type contract with the following logical process:

```mermaid
flowchart TD
    Start["Receive EntityListGroupData"] --> HasItems{{"Items available?"}}
    HasItems -->|"No"| Empty["Render empty-group state"]
    HasItems -->|"Yes"| Header["Render group label and total"]
    Header --> Iterate["Iterate over items"]
    Iterate --> Title["Render item title"]
    Title --> Image{{"Image available?"}}
    Image -->|"Yes"| Cover["Render cover image"]
    Image -->|"No"| Placeholder["Render media placeholder"]
    Cover --> Destination["Use item URL as destination"]
    Placeholder --> Destination
    Destination --> Date{{"Published date available?"}}
    Date -->|"Yes"| DateValue["Render publication or event day"]
    Date -->|"No"| Complete["Complete item rendering"]
    DateValue --> Complete
    Empty --> Complete
```

The process is illustrative rather than an implementation requirement. The type does not prescribe an empty state, card layout, date formatting, image fallback, or routing strategy.

## Usage Guidance

### Building a Group

A producer should use a stable `type` value for programmatic handling and a localized or user-facing `label` for presentation. `total` should represent the available record count, not merely the number of records included in the current page.

```typescript
const group: EntityListGroupData = {
  type: 'blog',
  label: 'Blog Posts',
  total: records.total,
  items: records.items.map((record) => ({
    type: record.type,
    id: record.id,
    slug: record.slug,
    url: record.url,
    title: record.title,
    image_url: record.image_url,
    targetPlatform: record.targetPlatform,
    publishedAt: record.publishedAt,
  })),
};
```

### Rendering Optional Fields

Consumers should provide fallbacks for optional fields:

- Use a placeholder or alternate layout when `image_url` is absent.
- Omit platform-specific decoration when `targetPlatform` is `null` or `undefined`.
- Omit date text or use a domain-appropriate fallback when `publishedAt` is unavailable.

The contract does not normalize date strings. A consumer should use the formatting convention appropriate to the surrounding product surface.

### Handling Partial Pages

`items.length` can be smaller than `total`. This is expected when the producer returns an initial page or a bounded preview. Consumers should use `total` for counts and `items` for the records currently available to render.

## Design Decisions and Constraints

### Narrow Projection Instead of Duplication

Using `Pick<ContentRef, ...>` avoids duplicating property declarations and keeps list records aligned with the canonical content model. If a selected field changes in `ContentRef`, TypeScript reports the impact in list consumers during compilation.

### No Pagination Metadata

`EntityListGroupData` includes a total but no cursor, page number, page size, or next-page token. The module therefore supports displaying a partial collection but does not define how additional records are requested. Pagination protocols should be modeled by the API or a higher-level response type.

### No Runtime Validation

Both declarations are compile-time TypeScript constructs. They do not check that `type`, `id`, `url`, or `total` are valid at runtime, and they do not ensure that `total` is non-negative or that item identifiers are unique.

### No Presentation Implementation

The `label` comment describes a heading, but the module does not define a component, CSS, accessibility behavior, localization mechanism, or sorting policy. Those responsibilities remain with the consuming feature.

## Testing Considerations

Tests for consumers of Types Entity List should cover:

- A group with multiple items and a `total` larger than the returned page.
- An empty `items` array.
- Items with and without `image_url`.
- Items with `targetPlatform` set, omitted, or explicitly set to `null`.
- Items with `publishedAt` set, omitted, or explicitly set to `null`.
- Navigation using the item `url` without reconstructing it from `slug`.
- Preservation of the source `type` and `id` values.

The module itself contains no executable logic, so behavior-focused tests belong to the producers and components that construct or render these values.

## Summary

Types Entity List supplies a small, reusable contract for grouped content lists:

- `EntityListItem` is a focused projection of `ContentRef`.
- `EntityListGroupData` combines a group identifier, display label, total count, and current items.
- Optional media, platform, and date fields must be handled defensively.
- The contract supports partial list responses but leaves pagination, validation, formatting, and rendering to consuming modules.
