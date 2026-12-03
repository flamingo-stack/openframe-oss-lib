# Types Platform

The Types Platform module defines the shared TypeScript vocabulary for identifying and presenting OpenFrame platform contexts. It bridges database platform records, API configuration objects, filter and dropdown options, legacy platform values, and platform-level statistics.

The module is type-only: it contains no runtime functions, persistence logic, validation routines, or API handlers. Its interfaces and unions are consumed by frontend features such as announcements, blog posts, platform configuration, and platform-scoped filtering.

## Module Scope

The Types Platform module provides four primary contracts:

- `PlatformRecord` models a row from the platforms data model.
- `PlatformConfig` adapts a platform record for API and configuration consumers.
- `PlatformOption` supplies the minimal shape needed by dropdowns and filters.
- `PlatformStats` represents platform-scoped content counts and availability.

It also provides supporting unions:

- `PlatformName` is the canonical set of recognized platform identifiers.
- `PlatformAppType` excludes the `universal` content scope from deployable application types.
- `PlatformFilter` extends canonical platform names with the `all` filter value.
- `LegacyPlatform` preserves compatibility with the historical `tmcg`, `openmsp`, and `flamingo` values.

The source module is [`platform.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/platform.ts).

## Architectural Role

The module is a shared contract layer between platform data and platform-aware user interfaces. A database-backed platform record contains operational flags and chat configuration, while API configuration and UI option types expose progressively smaller or more presentation-oriented views of the same platform identity.

```mermaid
flowchart LR
    PlatformTable["Platforms Data Model"] --> PlatformRecord["PlatformRecord"]
    PlatformRecord --> PlatformConfig["PlatformConfig"]
    PlatformRecord --> PlatformStats["PlatformStats"]
    PlatformConfig --> PlatformOption["PlatformOption"]
    PlatformName["PlatformName"] --> PlatformRecord
    PlatformName --> PlatformStats
    PlatformName --> PlatformAppType["PlatformAppType"]
    PlatformName --> PlatformFilter["PlatformFilter"]
    PlatformOption --> Filters["Dropdowns And Filters"]
    PlatformStats --> ContentViews["Content And Analytics Views"]
    PlatformConfig --> AppConfiguration["Application Configuration"]
```

The module is used alongside the broader frontend schemas, context, navigation, and feature types. Those neighboring areas may decide how a platform is displayed or selected, but this module owns the common platform identity and record shapes.

## Canonical Platform Identity

### Platform Name

`PlatformName` is a string-literal union that acts as the canonical identifier vocabulary. It currently includes:

- `openmsp`
- `tmcg`
- `flamingo`
- `universal`
- `marketing-hub`
- `product-hub`
- `revenue-hub`
- `people-hub`
- `coding-hub`
- `security-hub`
- `openframe`
- `company-hub`
- `mlg`

The values are identifiers rather than display labels. Consumers should use `display_name` or `label` when presenting a platform to a person.

### Platform App Type

`PlatformAppType` is defined as `Exclude<PlatformName, 'universal'>`. It represents deployable application types and intentionally omits `universal`, which is a content scope rather than a deployment.

This distinction is important for application configuration and platform-access seed data. Adding a new deployable platform identifier requires wiring that identifier into the corresponding application configuration and access data outside this type file.

### Platform Filter

`PlatformFilter` combines every `PlatformName` value with `all`. The additional value represents an unscoped or aggregate view and should not be treated as a platform database identifier.

### Legacy Platform

`LegacyPlatform` is retained for compatibility with older integrations. It is narrower than `PlatformName` and contains only `tmcg`, `openmsp`, and `flamingo`. New platform-aware code should prefer `PlatformName` unless it is explicitly handling a legacy contract.

## Core Data Contracts

### Platform Record

`PlatformRecord` represents the database-oriented platform model.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Platform identifier, documented as a UUID from the database. |
| `name` | `PlatformName` | Yes | Canonical platform identifier. |
| `display_name` | `string` | Yes | Human-readable platform name. |
| `description` | `string` | No | Optional platform description. |
| `is_active` | `boolean` | Yes | Whether the platform is active. |
| `is_internal` | `boolean` | Yes | Whether the platform is an internal administrative platform rather than a public-facing platform. |
| `serves_all_content` | `boolean` | Yes | Whether universal-viewer behavior returns content from all platforms. |
| `tracks_activity` | `boolean` | Yes | Whether activity tracking and HubSpot synchronization apply to the platform's principals. |
| `chat_source_id` | `string \| null` | No | Optional document-source binding for a platform chat surface. |
| `chat_source_rag_tables_version` | `number \| null` | No | Optional per-platform RAG-table version used for cache invalidation. |
| `chat_enabled` | `boolean \| null` | No | Optional platform-wide chat switch. The source comments document a database default of `true`. |
| `created_at` | `string` | Yes | Creation timestamp representation supplied by the data layer. |
| `updated_at` | `string` | Yes | Last-update timestamp representation supplied by the data layer. |

The `is_internal`, `serves_all_content`, and `tracks_activity` flags represent separate concerns. In particular, universal content visibility is controlled by `serves_all_content`, while activity and HubSpot behavior is controlled by `tracks_activity`; neither behavior should be inferred solely from `is_internal`.

### Platform Configuration

`PlatformConfig` is the API-facing configuration shape. It includes both normalized identity fields and presentation metadata:

- `id` is the required database identifier.
- `value` and `name` contain the platform name value.
- `label` and `display_name` contain the human-readable name.
- `default_color` supplies a presentation color.
- `description` supplies the configuration description.

The duplicated `value` and `name`, and likewise `label` and `display_name`, support consumers with different naming conventions without requiring each consumer to remap the object.

### Platform Option

`PlatformOption` is the smallest UI selection contract. It contains only:

- `value: string`
- `label: string`

It is appropriate for dropdowns, filter controls, and other selection components that do not need database flags, timestamps, chat settings, or statistics.

### Platform Statistics

`PlatformStats` combines platform identity with content counts and activity state:

- `platform` identifies the platform using `PlatformName`.
- `display_name` supplies its presentation name.
- `announcement_count` reports the number of announcements associated with it.
- `blog_post_count` reports the number of blog posts associated with it.
- `is_active` reports whether it is currently active.

This contract is intentionally a summary rather than a full record. It does not include operational settings such as chat configuration or content-scope flags.

## Data Relationships

The main transformations move from a rich persistence representation toward narrower presentation contracts. Statistics are related to the same canonical platform identity but are an aggregate view rather than a direct projection of every `PlatformRecord` field.

```mermaid
flowchart TD
    Source["Platform Record From Database"] --> Identity["Canonical Name And Display Name"]
    Identity --> Config["API Configuration"]
    Identity --> Option["Selection Option"]
    Source --> Operational["Operational Flags And Chat Settings"]
    Operational --> RuntimeBehavior["Content Scope Activity And Chat Behavior"]
    Source --> Aggregation["Announcement And Blog Aggregation"]
    Aggregation --> Stats["Platform Statistics"]
    Stats --> Reporting["Platform Summary Views"]
```

A consumer should select the narrowest contract that expresses its needs:

1. Use `PlatformRecord` when operational flags, chat settings, or timestamps are required.
2. Use `PlatformConfig` for API configuration and platform metadata.
3. Use `PlatformOption` for selection controls.
4. Use `PlatformStats` for content counts and active-state summaries.
5. Use `PlatformFilter` when a control supports both a named platform and an aggregate `all` view.

## Platform-Aware Request Flow

The types do not implement request handling, but they describe the data passed through a typical platform-aware frontend flow.

```mermaid
sequenceDiagram
    participant Store as Platform Data Store
    participant Api as API Consumer
    participant Selector as Platform Selector
    participant View as Content View
    Store-->>Api: PlatformRecord or PlatformConfig
    Api-->>Selector: PlatformOption values
    Selector-->>View: PlatformName or all filter
    View-->>Api: Platform-scoped query context
    Api-->>View: PlatformStats and content results
```

The `all` value is a filter instruction, not a member of the canonical platform identity set. Query and aggregation layers should handle it explicitly rather than persisting it as a platform name.

## Chat Configuration Semantics

Three optional fields on `PlatformRecord` describe platform chat wiring:

- `chat_source_id` binds the platform to a document source.
- `chat_source_rag_tables_version` identifies the platform-specific RAG-table version and supports cross-process cache invalidation.
- `chat_enabled` acts as a platform-wide chat kill switch.

These fields are nullable because chat configuration is not required for every platform. A consumer should distinguish between an absent or null configuration value and an explicitly disabled `chat_enabled` value.

```mermaid
flowchart TD
    Record["PlatformRecord"] --> ChatFields["Chat Configuration Fields"]
    ChatFields --> SourceId["Document Source Binding"]
    ChatFields --> RagVersion["RAG Table Version"]
    ChatFields --> Enabled["Chat Enabled Switch"]
    SourceId --> ChatRuntime["Chat Runtime"]
    RagVersion --> Cache["Cache Invalidation"]
    Enabled --> Decision{{"Chat Available?"}}
    Decision -->|"Yes"| ChatRuntime
    Decision -->|"No"| Disabled["Chat Disabled"]
```

The type definitions establish the shape only. Loading the document source, interpreting the RAG version, and enforcing the switch belong to the consuming application and data-access layers.

## Compatibility And Evolution

`PlatformName` is the central compatibility boundary. Adding a new platform affects every consumer that assumes the union is exhaustive, including application configuration, access initialization, filters, and display mappings.

When extending the platform model:

1. Add the identifier to `PlatformName`.
2. Decide whether it is deployable. Deployable identifiers are automatically included in `PlatformAppType`; content-only scopes must be explicitly excluded in the type definition.
3. Wire the identifier into application configuration and access initialization.
4. Provide display metadata and, where applicable, a `PlatformConfig` entry.
5. Decide whether the platform tracks activity, serves all content, and hosts chat.
6. Update statistics and filter consumers if their behavior is exhaustive.
7. Preserve `LegacyPlatform` unless the legacy contract is intentionally retired across all consumers.

Avoid using arbitrary strings where one of the exported unions expresses the domain. Conversely, do not use `PlatformAppType` for content filters because it intentionally excludes `universal` while `PlatformFilter` supports aggregate selection.

## Validation Boundaries

The module does not validate values at runtime. TypeScript catches invalid literals during compilation, but values arriving from a database, API, URL, or user-controlled input still require validation at the boundary where they enter the application.

In particular, consumers should validate:

- Platform names received from external systems against the supported `PlatformName` values.
- Database records before treating optional chat fields as configured.
- `PlatformFilter` values before converting them into persistence queries.
- Counts in `PlatformStats` as non-negative values when the producing API does not already guarantee that invariant.
- Timestamp strings according to the date format guaranteed by the data source.

## Summary

Types Platform is the shared vocabulary for platform identity and platform-scoped presentation in the frontend core library. It separates canonical identifiers from deployable app types, aggregate filters, database records, API configuration, UI options, and content statistics. Its most important design characteristic is the explicit separation of platform concerns: internal status, content scope, activity tracking, and chat availability are independent fields rather than interchangeable interpretations of one flag.
