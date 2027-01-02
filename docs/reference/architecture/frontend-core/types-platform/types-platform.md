# Types Platform

The Types Platform module defines the shared TypeScript contracts for representing OpenFrame platform identities, database records, API configuration, selector options, compatibility aliases, and platform-level content statistics. It is a type-only module: it describes the shapes and allowed values used by frontend features, but it does not implement persistence, filtering, rendering, or API calls.

Source: [platform.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/platform.ts)

## Module Scope

The module is part of the `frontend-core` library and contains four exported interfaces plus the platform-name unions that support them:

- `PlatformName` — the canonical set of platform identifiers.
- `PlatformAppType` — deployable application identifiers derived from `PlatformName`.
- `PlatformRecord` — the database-shaped platform model.
- `PlatformConfig` — the normalized configuration shape exposed to API consumers.
- `PlatformOption` — the compact shape used by dropdowns and filters.
- `PlatformFilter` — a platform identifier or the special `all` value.
- `LegacyPlatform` — a compatibility alias for older platform identifiers.
- `PlatformStats` — aggregate counts and status for a platform.

The module has no child modules in the supplied module tree. Other platform-related types, such as operating-system definitions, shell definitions, vendor classifications, and entity-platform associations, are separate concerns and are not duplicated here.

## Architectural Role

The types form a boundary between platform data sources and UI-facing consumers. A database or service layer can provide a `PlatformRecord`; application configuration can map that record into a `PlatformConfig`; and filtering controls can reduce the same identity to a `PlatformOption` or `PlatformFilter`. Reporting surfaces can use `PlatformStats` without requiring the full database record.

```mermaid
flowchart LR
    Database["Platforms Table"] --> Record["PlatformRecord"]
    Record --> Config["PlatformConfig"]
    Config --> Option["PlatformOption"]
    Filter["PlatformFilter"] --> Selector["Dropdowns and Filters"]
    Record --> Stats["PlatformStats"]
    Stats --> Reporting["Announcement and Blog Reporting"]
    Name["PlatformName"] --> Record
    Name --> Filter
    Name --> Stats
```

The contracts intentionally separate persistence concerns from presentation concerns:

- `PlatformRecord` retains database naming such as `display_name`, `is_active`, timestamps, and relational identifiers.
- `PlatformConfig` presents stable `id`, `value`, and `label` fields together with display metadata.
- `PlatformOption` is intentionally minimal and allows a React icon for filter-pill presentation.
- `PlatformStats` carries aggregate values rather than the complete platform configuration.

## Platform Identity Model

### `PlatformName`

`PlatformName` is the canonical string-literal union for platform identity. Its values are:

- `openmsp`
- `opensec`
- `tmcg`
- `flamingo`
- `universal`
- `marketing-hub`
- `product-hub`
- `revenue-hub`
- `people-hub`
- `coding-hub`
- `security-hub`
- `investment-hub`
- `openframe`
- `company-hub`
- `mlg`

Using a union rather than an unconstrained string gives TypeScript consumers compile-time checking when assigning platform identities. The `universal` value is included in the identity model because it represents a content scope, even though it is not a deployable application type.

### `PlatformAppType`

`PlatformAppType` is defined as `Exclude<PlatformName, 'universal'>`. It therefore contains every `PlatformName` value except `universal`.

This distinction is important for application configuration: a deployable app type may be selected from `PlatformAppType`, while content-scoping logic may still need the broader `PlatformName` union. The source comments identify the application configuration map and platform-access seed script as owners of this alias, so adding a new platform requires wiring those consumers as well.

### `PlatformFilter`

`PlatformFilter` extends the identity model with the selector-only value `all`:

```typescript
 type PlatformFilter = PlatformName | 'all';
```

`all` is not a platform record and must not be treated as a persisted `PlatformName`. It expresses an unfiltered UI selection.

### `LegacyPlatform`

`LegacyPlatform` preserves the older, narrower set of identifiers: `tmcg`, `openmsp`, and `flamingo`. It exists for backward compatibility and should not be used as the complete representation of the current platform catalog.

## Database Contract: `PlatformRecord`

`PlatformRecord` models a row from the platforms table. Its fields are:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Platform row identifier. |
| `name` | `PlatformName` | Canonical platform identifier. |
| `display_name` | `string` | Human-readable platform name. |
| `description` | `string` (optional) | Optional platform description. |
| `is_active` | `boolean` | Whether the platform is active. |
| `is_internal` | `boolean` | Whether the platform is an internal administrative platform rather than public-facing. |
| `serves_all_content` | `boolean` | Whether content access spans all platforms. The source notes that this is independent of `is_internal`. |
| `tracks_activity` | `boolean` | Whether activity tracking and HubSpot synchronization apply to the platform's principals. |
| `content_of_platform_id` | `string | null` (optional) | Related platform whose content this platform serves; null means it serves its own content. |
| `chat_source_id` | `string | null` (optional) | Document-source binding for a chat surface. |
| `chat_source_rag_tables_version` | `number | null` (optional) | Per-platform RAG-table version used for cache invalidation. |
| `chat_enabled` | `boolean  null` (optional) | Platform-wide chat kill switch. |
| `created_at` | `string` | Creation timestamp in the source representation. |
| `updated_at` | `string` | Last-update timestamp in the source representation. |

### Content Scope and Activity Flags

The three independent flags should not be collapsed into one generic visibility concept:

- `is_internal` describes the audience or administrative nature of the platform.
- `serves_all_content` controls whether content consumers can return rows for all platforms.
- `tracks_activity` controls activity tracking and HubSpot synchronization for principals associated with the platform.

A consumer should use the field matching its decision rather than infer one flag from another. In particular, the source explicitly documents `serves_all_content` as decoupled from `is_internal`, and `tracks_activity` as no longer keyed by `is_internal`.

### Content Delegation

`content_of_platform_id` models a platform that serves another platform's content. It is optional and nullable because a record may serve its own content. Consumers should distinguish these cases:

1. A missing property may indicate that the field was not included in a partial response.
2. An explicit `null` indicates that the platform serves its own content.
3. A string identifies the related platform row.

The type does not enforce that the identifier points to an existing record; that relationship must be validated by the data or service layer.

### Chat Configuration

The chat fields are optional and nullable because chat wiring is only populated for platforms that host a chat surface:

- `chat_source_id` identifies the document-source binding.
- `chat_source_rag_tables_version` identifies the RAG-table override version.
- `chat_enabled` represents the platform-wide chat kill switch.

The optional and nullable shape supports both partial payloads and database values. The type itself does not decide whether a chat source is required when chat is enabled.

## API Configuration: `PlatformConfig`

`PlatformConfig` is the API-facing configuration shape:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Required database UUID according to the source comment. |
| `value` | `string` | Platform value, documented as matching `name`. |
| `label` | `string` | Display label, documented as matching `display_name`. |
| `name` | `string` | Platform name. |
| `display_name` | `string` | Human-readable platform name. |
| `default_color` | `string` | Default presentation color. |
| `description` | `string` | Platform description. |

The interface repeats both machine-oriented and display-oriented fields. The comments document the intended relationships between `value` and `name`, and between `label` and `display_name`, but TypeScript does not enforce those equalities. Mapping or validation code is responsible for preserving them.

## Selector Contract: `PlatformOption`

`PlatformOption` supports dropdowns and filters with two required fields:

- `value: string` — the selected platform value.
- `label: string` — the text presented to a user.

It also supports an optional `icon: ReactNode`. The source documents this icon as the small platform icon shown before a label in a filter pill, with no icon for the `All Platforms` option.

Because `ReactNode` is a presentation type, `PlatformOption` is intentionally a UI boundary and is not equivalent to the persistence-oriented `PlatformRecord`.

## Statistics Contract: `PlatformStats`

`PlatformStats` represents platform-level aggregate information:

| Field | Type | Meaning |
| --- | --- | --- |
| `platform` | `PlatformName` | Platform to which the counts belong. |
| `display_name` | `string` | Human-readable platform name. |
| `announcement_count` | `number` | Number of announcements associated with the platform. |
| `blog_post_count` | `number` | Number of blog posts associated with the platform. |
| `is_active` | `boolean` | Current active status. |

The interface is suitable for dashboards, lists, or administrative summaries. It does not include the records counted, pagination metadata, or timestamps for when the aggregates were calculated.

## Type Relationships

```mermaid
classDiagram
    class PlatformName {
        <<union>>
        openmsp
        opensec
        tmcg
        flamingo
        universal
        openframe
    }
    class PlatformAppType {
        <<derived union>>
        PlatformName minus universal
    }
    class PlatformRecord {
        id string
        name PlatformName
        display_name string
        is_active boolean
        is_internal boolean
        serves_all_content boolean
        tracks_activity boolean
        content_of_platform_id string or null
        chat_enabled boolean or null
        created_at string
        updated_at string
    }
    class PlatformConfig {
        id string
        value string
        label string
        name string
        display_name string
        default_color string
        description string
    }
    class PlatformOption {
        value string
        label string
        icon ReactNode optional
    }
    class PlatformStats {
        platform PlatformName
        display_name string
        announcement_count number
        blog_post_count number
        is_active boolean
    }
    PlatformName <.. PlatformAppType : excludes universal
    PlatformName --> PlatformRecord : identifies
    PlatformName --> PlatformStats : identifies
    PlatformRecord ..> PlatformConfig : mapped to
    PlatformConfig ..> PlatformOption : reduced for selection
```

The diagram summarizes conceptual relationships rather than inheritance. The interfaces are structurally typed and do not extend one another in the source.

## Typical Data Flow

A platform-aware feature can follow this type-level flow:

```mermaid
sequenceDiagram
    participant Store as Platform Data Store
    participant Adapter as Configuration Adapter
    participant UI as Platform-Aware UI
    participant Report as Statistics View
    Store->>Adapter: Provide PlatformRecord data
    Adapter->>UI: Provide PlatformConfig or PlatformOption
    UI->>UI: Apply PlatformFilter
    Store->>Report: Provide PlatformStats
    Report-->>UI: Render platform counts and status
```

This flow describes the contracts available to consumers. The module itself does not define the adapter, store, query, or rendering implementation.

## Consumer Guidance

### Choosing a Type

- Use `PlatformName` when a value must identify a known platform.
- Use `PlatformAppType` when configuring a deployable application and `universal` must be excluded.
- Use `PlatformRecord` at a database or service boundary.
- Use `PlatformConfig` when an API contract needs identifiers, labels, color, and description together.
- Use `PlatformOption` for dropdowns, filter controls, and optional icons.
- Use `PlatformFilter` for a selector that supports both a specific platform and `all`.
- Use `PlatformStats` for aggregate platform summaries.
- Use `LegacyPlatform` only when maintaining an older compatibility surface.

### Adding a Platform

Adding a platform is a cross-cutting change. At minimum, update the `PlatformName` union and verify the consumers called out in the source comments:

1. The hub `AppConfig` map, which keys deployable application configuration by `PlatformAppType`.
2. The platform-access seed script, which also keys on the deployable application type.
3. Any platform labels, colors, icons, filters, and statistics mappings maintained by consuming features.
4. Any API or database validation that assumes the existing literal set.

The type declarations provide compile-time discovery for some missed wiring, but they do not automatically update runtime configuration or stored data.

### Handling `all`

Treat `all` as a UI selection rather than a platform identity. It should be translated into the consumer's unfiltered query or content-scope behavior before a request is made. It should not be persisted as a `PlatformRecord.name` or `PlatformStats.platform` value.

### Handling Optional and Nullable Fields

For `PlatformRecord`, check optional chat and content-delegation fields before use. In particular, avoid assuming that an omitted `chat_enabled` value is equivalent to an explicit `false`; the type allows omission and nullability because payload completeness and database values can differ.

## Boundaries and Non-Responsibilities

The Types Platform module does not:

- Fetch or persist platform rows.
- Validate UUIDs, timestamps, foreign keys, or database constraints at runtime.
- Enforce that `PlatformConfig.value` equals `PlatformConfig.name`.
- Enforce that `PlatformConfig.label` equals `PlatformConfig.display_name`.
- Render icons or filter pills.
- Implement content-scope selection, activity tracking, HubSpot synchronization, or chat cache invalidation.
- Define platform-specific colors, labels, or icon components.

Those responsibilities belong to the consuming application, API, persistence, or presentation layers. This module supplies the shared vocabulary and structural contracts those layers use to communicate consistently.

## Compatibility and Evolution

The literal unions are public compile-time contracts. Renaming or removing a `PlatformName` value can break consumers even when no runtime code in this file changes. Adding a new value can also surface required updates in exhaustive switches, configuration maps, seed data, and UI mappings.

The optional and nullable fields in `PlatformRecord` should be evolved conservatively. Making an existing optional field required can break partial API payloads, while changing a nullable field to non-nullable can invalidate database-shaped responses. When introducing new platform behavior, prefer documenting the governing field and updating the associated data and service contracts together.

## Summary

Types Platform centralizes the platform vocabulary used across the frontend core library. Its most important design decisions are the separation between deployable app types and the `universal` content scope, the independent content and activity flags on `PlatformRecord`, and the distinct shapes for persistence, API configuration, selectors, and statistics. Consumers should select the narrowest contract that matches their boundary and treat changes to the literal unions as coordinated platform-wide changes.
