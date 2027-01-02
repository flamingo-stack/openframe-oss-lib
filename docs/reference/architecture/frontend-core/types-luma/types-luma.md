# Types Luma

Types Luma is the TypeScript contract layer for Luma event management in OpenFrame frontend administrative interfaces. It models synchronized Luma events, people associated with those events, event filtering and pagination, dashboard statistics, presentation callbacks, derived time and location display state, and event media metadata.

The definitions are exported from `openframe-frontend-core/src/types/luma.ts` and are primarily compile-time contracts. They do not perform API requests, validate values at runtime, calculate event status, or render UI. The source file imports `PlatformName` from the frontend platform types so event filters and persisted events use the platform vocabulary shared by the wider frontend library.

Source: [Types Luma source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/luma.ts)

## Purpose and Scope

Types Luma establishes a shared vocabulary between event data, event-management views, dashboard summaries, and display helpers:

- `LumaEvent` represents the persisted or synchronized event record.
- `LumaEventHost` and `LumaEventGuest` represent event participants.
- `EventFilters` and `EventStatus` describe event-list query state.
- `EventsResponse` and `EventStatsResponse` describe list and aggregate results.
- `EventCardProps` and `EventsDashboardProps` define component-facing contracts.
- `EventTimeInfo` and `EventLocationInfo` describe normalized display state derived from an event.
- `EventMedia` represents image and video assets related to an event.

The module intentionally keeps external Luma payload portions flexible where the upstream schema is not controlled by OpenFrame. In particular, registration questions and geographic address data preserve unknown fields rather than narrowing them to an assumed schema.

## Architecture Overview

Types Luma sits at the boundary between synchronized event data and frontend presentation. The core event model is the central contract: list responses, cards, participant data, and display helpers all describe or consume information associated with it.

```mermaid
flowchart LR
    LumaSource["Luma Event Source"] --> SyncRecord["Synchronized Event Record"]
    SyncRecord --> LumaEvent["LumaEvent"]
    PlatformTypes["Platform Types"] --> LumaEvent
    LumaEvent --> QueryState["EventFilters"]
    QueryState --> ListResult["EventsResponse"]
    LumaEvent --> CardView["EventCardProps"]
    LumaEvent --> TimeHelper["EventTimeInfo"]
    LumaEvent --> LocationHelper["EventLocationInfo"]
    LumaEvent --> MediaAssets["EventMedia"]
    StatsSource["Event Statistics"] --> StatsResult["EventStatsResponse"]
    StatsResult --> Dashboard["EventsDashboardProps"]
```

The diagram shows type relationships, not runtime calls. The source file defines the contracts but does not define the synchronization process, data-access implementation, dashboard implementation, or conversion functions that produce derived display information.

## Core Event Model

### `LumaEvent`

`LumaEvent` is the principal event record. It combines OpenFrame persistence metadata with Luma identifiers and event details.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | OpenFrame event identifier. |
| `luma_api_id` | `string` | Yes | Identifier assigned by Luma. |
| `name` | `string` | Yes | Event title. |
| `description` | `string` | Yes | Primary event description. |
| `description_md` | `string` | No | Optional Markdown-formatted description. |
| `cover_url` | `string` | No | Optional cover image URL. |
| `event_url` | `string` | Yes | Luma event page URL. |
| `start_at` | `string` | Yes | Event start timestamp in serialized form. |
| `end_at` | `string` | Yes | Event end timestamp in serialized form. |
| `duration_interval` | `string` | No | Optional duration representation. |
| `timezone` | `string` | Yes | Time zone associated with event times. |
| `geo_address` | object or `null` | No | Luma geographic address payload. |
| `geo_latitude` | `number` | No | Geographic latitude. |
| `geo_longitude` | `number` | No | Geographic longitude. |
| `location_name` | `string` | No | Venue or location name. |
| `location_full_address` | `string` | No | Formatted full address. |
| `visibility` | `string` | Yes | Luma visibility value. |
| `meeting_url` | `string` | No | Online meeting URL, when available. |
| `registration_questions` | array of records | No | Luma registration schema preserved without interpretation. |
| `tags` | `string[]` | Yes | Event tags. |
| `platform` | `PlatformName` | Yes | Platform classification shared with frontend platform types. |
| `hosts` | `LumaEventHost[]` | No | Event hosts, when included. |
| `guest_count` | `number` | No | Number of guests associated with the event. |
| `created_at` | `string` | Yes | OpenFrame creation timestamp. |
| `updated_at` | `string` | Yes | Most recent OpenFrame update timestamp. |
| `last_synced_at` | `string` | Yes | Most recent synchronization timestamp with Luma. |

The model contains both required and optional fields because event records can be incomplete from a presentation perspective. For example, an event may not have a cover image, meeting URL, venue coordinates, host list, or registration schema.

#### Geographic Address Data

`geo_address` is either absent, `null`, or an object with optional `address` and `full_address` fields plus arbitrary additional keys. This preserves Luma's `geo_address_json` blob without requiring the library to understand every venue-specific field.

#### Registration Questions

`registration_questions` is an optional array of `Record<string, unknown>` values. Consumers should treat each entry as an opaque upstream schema. Types Luma does not promise field names or interpretation for these records.

### Participant Models

`LumaEventHost` describes an event host:

- `id` and `name` are required.
- `avatar_url` and `email` are optional presentation and contact details.

`LumaEventGuest` describes a registered participant:

- `id`, `name`, and `registration_date` are required.
- `avatar_url` and `email` are optional.
- `status` is restricted to `registered`, `attended`, or `cancelled`.

Hosts and guests are intentionally separate types. A host is an event-associated presenter or organizer, while a guest has registration lifecycle information.

## Filtering, Status, and Responses

### `EventStatus`

`EventStatus` is a union of supported event-list states:

- `upcoming`
- `past`
- `live`
- `cancelled`
- `all`

The union provides a stable set of filter values for list controls. It does not define how a consumer calculates whether an event is live or cancelled.

### `EventFilters`

`EventFilters` describes optional event-list controls:

| Field | Type | Purpose |
| --- | --- | --- |
| `platform` | `PlatformName | 'all'` | Restricts results to a platform or all platforms. |
| `status` | `EventStatus` | Restricts results by lifecycle or time state. |
| `search` | `string` | Free-text search input. |
| `page` | `number` | Requested page number. |
| `pageSize` | `number` | Requested number of records per page. |

Every field is optional, allowing a consumer to represent an initial, partially configured, or default filter state. The type does not specify whether page numbering starts at zero or one, nor does it define server-side limits for `pageSize`.

### `EventsResponse`

`EventsResponse` contains an array of `LumaEvent` records and a pagination object. Pagination includes:

- `currentPage`: page returned by the source.
- `totalPages`: total number of available pages.
- `totalCount`: total number of matching events.
- `pageSize`: number of records represented by a page.

This gives list views enough information to render records and navigation without coupling them to a specific pagination implementation.

### `EventStatsResponse`

`EventStatsResponse` provides aggregate dashboard metrics:

- `total_events`
- `upcoming_events`
- `past_events`
- `total_attendees`

These fields use the naming convention of the statistics payload and are separate from the paginated event list. The type does not include cancelled-event totals or a live-event total.

## Presentation Contracts

### `EventCardProps`

`EventCardProps` defines the inputs for an event card:

- `event`: the `LumaEvent` to display.
- `onViewInLuma`: callback invoked with the displayed event when a consumer wants to open its Luma page.
- `className`: optional styling hook.

The callback receives the complete event object rather than only an identifier or URL, leaving navigation and analytics decisions to the consuming component.

### `EventsDashboardProps`

`EventsDashboardProps` currently contains only an optional `className`. The dashboard's data-loading and state-management contracts are not declared here, which allows a dashboard implementation to obtain event lists and statistics through its own application integration.

## Derived Display Contracts

Types Luma separates raw event data from values that are useful for rendering. These helper interfaces represent derived state and presentation decisions; they are not populated automatically by the type system.

### `EventTimeInfo`

`EventTimeInfo` contains boolean state and formatted strings:

| Field | Type | Meaning |
| --- | --- | --- |
| `isUpcoming` | `boolean` | Event is considered upcoming. |
| `isPast` | `boolean` | Event is considered past. |
| `isLive` | `boolean` | Event is considered live. |
| `timeUntilStart` | `string` | Optional human-readable time until start. |
| `timeSinceEnd` | `string` | Optional human-readable time since end. |
| `displayDate` | `string` | Formatted date for presentation. |
| `displayTime` | `string` | Formatted time for presentation. |

The booleans can be computed from event timestamps and application policy, but the interface does not enforce that they are mutually exclusive or that they agree with `EventStatus`.

### `EventLocationInfo`

`EventLocationInfo` normalizes location presentation:

- `isOnline` indicates an online event.
- `isInPerson` indicates an in-person event.
- `displayLocation` is the formatted location label.
- `meetingUrl` optionally carries an online meeting link.
- `address` optionally carries a displayable physical address.

As with time information, the interface expresses the result expected by a view and does not prescribe the classification algorithm.

## Event Media

`EventMedia` models an image or video asset attached to an event.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Media identifier. |
| `event_id` | `string` | Yes | Identifier of the related event. |
| `media_type` | `'image' | 'video'` | Yes | Supported media kind. |
| `media_url` | `string` | Yes | Asset URL. |
| `display_order` | `number` | Yes | Ordering position for presentation. |
| `title` | `string` | No | Optional asset title. |
| `description` | `string` | No | Optional asset description. |
| `created_at` | `string` | Yes | Creation timestamp. |
| `updated_at` | `string` | Yes | Last update timestamp. |
| `created_by` | `string` | Yes | Creator identifier. |

The `media_type` union prevents unsupported media categories at compile time. Ordering is represented as a number so consumers can sort assets before rendering a gallery or event detail view.

## Data And Presentation Flow

A typical consumer can use the contracts in the following sequence. The sequence is conceptual; Types Luma provides no implementation for any step.

```mermaid
sequenceDiagram
    participant Source as Luma Source
    participant Adapter as Event Adapter
    participant List as Event List
    participant Card as Event Card
    participant Dashboard as Events Dashboard
    Source->>Adapter: Provide synchronized event data
    Adapter-->>List: Return EventsResponse
    List->>List: Apply EventFilters and display pagination
    List-->>Card: Pass LumaEvent through EventCardProps
    Card->>Card: Derive EventTimeInfo and EventLocationInfo
    Source-->>Dashboard: Provide aggregate event statistics
    Dashboard-->>Dashboard: Render EventStatsResponse
```

## State And Relationship Model

The following relationship view highlights the principal aggregates and the two kinds of derived information used by presentation code.

```mermaid
classDiagram
    class LumaEvent {
        +string id
        +string luma_api_id
        +string name
        +string start_at
        +string end_at
        +string timezone
        +PlatformName platform
        +LumaEventHost[] hosts
    }
    class LumaEventHost {
        +string id
        +string name
        +string avatar_url
        +string email
    }
    class LumaEventGuest {
        +string id
        +string name
        +string registration_date
        +GuestStatus status
    }
    class EventFilters {
        +PlatformName platform
        +EventStatus status
        +string search
        +number page
        +number pageSize
    }
    class EventTimeInfo {
        +boolean isUpcoming
        +boolean isPast
        +boolean isLive
        +string displayDate
        +string displayTime
    }
    class EventLocationInfo {
        +boolean isOnline
        +boolean isInPerson
        +string displayLocation
    }
    class EventMedia {
        +string event_id
        +MediaType media_type
        +string media_url
        +number display_order
    }
    LumaEvent "1" o-- "0..*" LumaEventHost : includes
    LumaEvent "1" o-- "0..*" EventMedia : has
    EventFilters ..> LumaEvent : selects
    EventTimeInfo ..> LumaEvent : derives from
    EventLocationInfo ..> LumaEvent : derives from
    LumaEventGuest ..> LumaEvent : registers for
```

## Type Safety And Optionality

The module uses TypeScript optional properties to distinguish unavailable data from required event identity and synchronization data:

- Event identity, title, URLs, timestamps, timezone, visibility, tags, platform, and synchronization timestamps are required on `LumaEvent`.
- Enrichment fields such as cover media, venue information, meeting links, hosts, and guest counts are optional.
- Response envelopes require both their data collection and pagination or aggregate fields.
- Display helper fields are mostly required because a view should receive a complete normalized result, while relative-time strings remain optional when they are not applicable.
- Union types constrain lifecycle and media values to supported alternatives.

These declarations do not provide runtime validation. Data crossing an API or persistence boundary should be validated or normalized by the owning adapter before it is treated as a Types Luma value.

## Consumer Guidance

### Loading An Event List

1. Build an `EventFilters` value from the current controls.
2. Request or obtain an `EventsResponse` from the application data layer.
3. Render each `LumaEvent` through a component satisfying `EventCardProps`.
4. Use the pagination object to render navigation and preserve the current page state.

### Rendering Event Details

1. Use `name`, `description`, `description_md`, and `cover_url` for content presentation.
2. Use `start_at`, `end_at`, and `timezone` to construct `EventTimeInfo`.
3. Use `meeting_url`, location fields, and `geo_address` to construct `EventLocationInfo`.
4. Treat `registration_questions` as opaque data unless a separately defined integration owns its schema.
5. Render `hosts` only when the optional collection is present.

### Handling Media

Sort `EventMedia` records by `display_order` before presentation. Branch only on the supported `media_type` values, and use the optional title and description when available.

## Boundaries And Non-Responsibilities

Types Luma does not define:

- Luma API client methods or HTTP routes.
- Database queries or synchronization jobs.
- Runtime schema validation.
- Timestamp parsing, timezone conversion, or status calculation.
- URL navigation behavior for `onViewInLuma`.
- Dashboard state management or loading and error states.
- The complete schema of Luma geographic address and registration-question payloads.

Keeping these concerns outside the type module allows the contracts to be reused by administrative views and data adapters without introducing runtime dependencies.

## Maintenance Considerations

When changing Types Luma, preserve compatibility with consumers that rely on the published frontend core package:

- Prefer adding optional fields for newly available upstream data.
- Treat changes to required fields as contract changes that may break existing adapters and views.
- Extend unions only when all consumers can handle the new value.
- Keep opaque upstream payloads flexible unless their schema is explicitly owned and stabilized.
- Coordinate changes to `PlatformName` with the platform type definitions rather than duplicating platform literals here.
- Keep persisted field names such as `luma_api_id`, `start_at`, and `created_at` aligned with their data-source contracts.
