# Types Luma

The Types Luma module defines the shared TypeScript contracts used to represent Luma events and their presentation in the OpenFrame frontend. It covers the persisted event shape, host and guest records, filtering and pagination, dashboard statistics, event-card inputs, and derived time, location, and media display data.

The module is located in `openframe-frontend-core/src/types/luma.ts` and is type-only at runtime. It imports `PlatformName` from the neighboring platform type module so event filters and event records use the platform vocabulary already established by the frontend core library.

## Module Scope

Types Luma provides eleven named interfaces plus the `EventStatus` union:

- **Domain data:** `LumaEvent`, `LumaEventHost`, and `LumaEventGuest`
- **Filtering and status:** `EventFilters` and `EventStatus`
- **API contracts:** `EventsResponse` and `EventStatsResponse`
- **Presentation inputs:** `EventCardProps` and `EventsDashboardProps`
- **Derived display data:** `EventTimeInfo`, `EventLocationInfo`, and `EventMedia`

The module does not fetch data, transform dates, inspect registration-question schemas, or render components. Consumers supply those behaviors and use these types to keep data boundaries consistent.

## Architecture Overview

Types Luma sits at the boundary between event data supplied by the backend or synchronization process and frontend features that filter, summarize, and render events.

```mermaid
flowchart LR
    Source["Luma Event Source"] --> Model["LumaEvent Domain Model"]
    Model --> Responses["EventsResponse and EventStatsResponse"]
    Filters["EventFilters"] --> Responses
    Responses --> Dashboard["EventsDashboardProps"]
    Model --> Card["EventCardProps"]
    Model --> Time["EventTimeInfo"]
    Model --> Location["EventLocationInfo"]
    Model --> Media["EventMedia"]
    Model --> People["LumaEventHost and LumaEventGuest"]
    Platform["PlatformName"] --> Model
    Platform --> Filters
```

### Dependency Boundary

The only explicit type dependency in the file is `PlatformName` from `./platform`:

- `LumaEvent.platform` identifies the platform associated with the event.
- `EventFilters.platform` accepts a platform value or the special `all` filter value.
- Types Luma does not define the platform-name vocabulary itself.

This keeps platform identity centralized while allowing Luma-specific event contracts to remain focused on event management.

## Domain Model

### LumaEvent

`LumaEvent` is the primary event record and is described as the database model for the `luma_events` table. It combines source identifiers, event content, schedule information, location details, registration metadata, attendance information, and synchronization timestamps.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Internal event identifier. |
| `luma_api_id` | `string` | Identifier assigned by the Luma API. |
| `name` | `string` | Event name. |
| `description` | `string` | Event description. |
| `description_md` | `string` | Optional Markdown-formatted description. |
| `cover_url` | `string` | Optional cover-image URL. |
| `event_url` | `string` | Event URL. |
| `start_at` | `string` | Event start timestamp or serialized date value. |
| `end_at` | `string` | Event end timestamp or serialized date value. |
| `duration_interval` | `string` | Optional duration representation. |
| `timezone` | `string` | Time zone used for the event schedule. |
| `geo_address` | object or `null` | Optional passthrough Luma location object. |
| `geo_latitude` | `number` | Optional geographic latitude. |
| `geo_longitude` | `number` | Optional geographic longitude. |
| `location_name` | `string` | Optional venue or location name. |
| `location_full_address` | `string` | Optional formatted physical address. |
| `visibility` | `string` | Event visibility value supplied by the source. |
| `meeting_url` | `string` | Optional online-meeting URL. |
| `registration_questions` | array of records | Optional registration form schema passed through unchanged. |
| `tags` | `string[]` | Event tags. |
| `platform` | `PlatformName` | Platform associated with the event. |
| `hosts` | `LumaEventHost[]` | Optional event hosts. |
| `guest_count` | `number` | Optional number of guests or attendees. |
| `created_at` | `string` | Creation timestamp. |
| `updated_at` | `string` | Last update timestamp. |
| `last_synced_at` | `string` | Last synchronization timestamp. |

The event model intentionally preserves two forms of location data. Structured fields such as `geo_latitude` and `geo_longitude` support map or geospatial features, while `location_name` and `location_full_address` support direct display. `geo_address` is an extensible object and may contain source-specific keys beyond `address` and `full_address`.

`registration_questions` is opaque to this library. Consumers should treat each item as an untyped record and avoid assuming a particular Luma schema unless they add a separate, explicitly versioned contract.

### Event Status

`EventStatus` is the status vocabulary accepted by event filters:

- `upcoming`
- `past`
- `live`
- `cancelled`
- `all`

The union describes filter categories; it does not add a `status` property to `LumaEvent`. A consumer that displays a status must derive it from event data or receive it through another application-level computation.

### Hosts and Guests

`LumaEventHost` and `LumaEventGuest` model people associated with an event.

Hosts contain an identifier and name, with optional avatar and email fields. Guests contain the same identity fields plus a required `registration_date` and a constrained attendance-registration status:

- `registered`
- `attended`
- `cancelled`

The event model directly includes hosts, but it does not directly include a guest array. Guest records can therefore be used by a separate attendee view or detail workflow without enlarging the base event payload.

## Query and API Contracts

### EventFilters

`EventFilters` describes optional controls for event listing:

- `platform` accepts `PlatformName` or `all`.
- `status` accepts an `EventStatus` value.
- `search` carries a free-text search term.
- `page` identifies the requested page.
- `pageSize` controls the requested page size.

Every property is optional, allowing callers to construct an unfiltered query or incrementally add controls. The type does not specify whether page numbering starts at zero or one; that convention belongs to the consuming API and should be kept consistent with the response pagination values.

### EventsResponse

`EventsResponse` wraps a list of `LumaEvent` records with pagination metadata:

| Field | Type | Meaning |
| --- | --- | --- |
| `events` | `LumaEvent[]` | Events returned for the current page. |
| `pagination.currentPage` | `number` | Current page number. |
| `pagination.totalPages` | `number` | Number of available pages. |
| `pagination.totalCount` | `number` | Total matching event count. |
| `pagination.pageSize` | `number` | Number of records represented by a page. |

The response contract separates collection data from navigation metadata, so a dashboard can render pagination without inspecting event records.

### EventStatsResponse

`EventStatsResponse` provides aggregate counts for a dashboard:

- `total_events`
- `upcoming_events`
- `past_events`
- `total_attendees`

The names use snake case, matching the apparent API or persistence boundary. Frontend adapters should preserve this contract at the transport boundary or explicitly map it to a different view model.

## Presentation Contracts

### EventCardProps

`EventCardProps` supplies everything an event card needs:

- `event`: the `LumaEvent` to display
- `onViewInLuma`: a callback receiving the same event when the user requests the source event
- `className`: an optional styling hook

The callback accepts the complete event object rather than only a URL, allowing the card owner to decide how to open or track the Luma event.

### EventsDashboardProps

`EventsDashboardProps` currently contains only an optional `className`. The dashboard is consequently expected to obtain or manage event data through its surrounding feature or application context rather than through this props type. The contract leaves room for future presentation-level configuration without coupling the type to a particular data-fetching implementation.

## Derived Display Data

### EventTimeInfo

`EventTimeInfo` is a presentation-ready time model. It contains boolean state flags for upcoming, past, and live events, plus optional relative-time strings:

- `isUpcoming`, `isPast`, and `isLive` describe the current temporal state.
- `timeUntilStart` is optional and is appropriate when an event has not started.
- `timeSinceEnd` is optional and is appropriate after an event ends.
- `displayDate` and `displayTime` are required formatted values for UI output.

The type does not prescribe date formatting, locale, clock source, or precedence when multiple boolean flags could be true. Those policies should be centralized in the helper that creates this object.

### EventLocationInfo

`EventLocationInfo` normalizes event location display:

- `isOnline` indicates an online event.
- `isInPerson` indicates a physical event.
- `displayLocation` is the text shown to a user.
- `meetingUrl` is optional for online participation.
- `address` is optional for physical location display.

The source `LumaEvent` can contain both online and physical location fields. Consumers should define how conflicting or incomplete source data maps to these booleans rather than inferring that behavior from the interface alone.

### EventMedia

`EventMedia` represents media associated with an event. It supports images and videos through the `media_type` union and includes ordering, descriptive metadata, audit fields, and the owning event identifier.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Media record identifier. |
| `event_id` | `string` | Identifier of the associated event. |
| `media_type` | `image` or `video` | Media kind. |
| `media_url` | `string` | Media location. |
| `display_order` | `number` | Ordering for presentation. |
| `title` | `string` | Optional media title. |
| `description` | `string` | Optional media description. |
| `created_at` | `string` | Creation timestamp. |
| `updated_at` | `string` | Last update timestamp. |
| `created_by` | `string` | Creator identifier. |

`EventMedia` is related to `LumaEvent` through `event_id`; it is not embedded in the event interface. This supports separate media loading and ordered galleries without making every event response carry media records.

## Data Flow

The module supports a typical list-and-dashboard flow without implementing the operations itself.

```mermaid
flowchart TD
    FilterInput["EventFilters"] --> EventQuery["Event Listing Query"]
    EventQuery --> EventResponse["EventsResponse"]
    EventResponse --> EventList["Event List"]
    EventList --> EventCard["EventCardProps"]
    EventResponse --> Pagination["Pagination Controls"]
    StatsQuery["Stats Query"] --> StatsResponse["EventStatsResponse"]
    StatsResponse --> Dashboard["Events Dashboard"]
    EventList --> TimeHelper["Time Display Helper"]
    TimeHelper --> TimeInfo["EventTimeInfo"]
    EventList --> LocationHelper["Location Display Helper"]
    LocationHelper --> LocationInfo["EventLocationInfo"]
    EventList --> MediaQuery["Event Media Query"]
    MediaQuery --> Media["EventMedia"]
```

### Component Interaction

```mermaid
sequenceDiagram
    participant User as User
    participant Dashboard as Events Dashboard
    participant Query as Event Query Layer
    participant Service as Event Service
    participant Card as Event Card
    User->>Dashboard: Choose filters
    Dashboard->>Query: Submit EventFilters
    Query->>Service: Request filtered page
    Service-->>Query: Return EventsResponse
    Query-->>Dashboard: Provide events and pagination
    Dashboard->>Card: Provide EventCardProps
    User->>Card: Select view action
    Card-->>Dashboard: Invoke onViewInLuma with LumaEvent
```

## Processing Responsibilities

A consumer implementing an event feature should typically follow these responsibilities:

1. **Acquire source data:** obtain records that satisfy the `LumaEvent` shape.
2. **Apply query state:** serialize `EventFilters` according to the API's established parameter conventions.
3. **Preserve pagination:** use `EventsResponse.pagination` for page navigation and result totals.
4. **Compute display state:** derive `EventTimeInfo` from timestamps and the desired clock and timezone policy.
5. **Normalize location:** derive `EventLocationInfo` from meeting and physical-location fields.
6. **Render media separately when appropriate:** associate `EventMedia` records by `event_id` and sort by `display_order`.
7. **Keep opaque data opaque:** pass `registration_questions` through without interpreting it in shared library code.

```mermaid
flowchart TD
    Start["Receive LumaEvent"] --> CheckTime["Derive EventTimeInfo"]
    CheckTime --> CheckLocation["Derive EventLocationInfo"]
    CheckLocation --> HasMedia{{"Media Needed?"}}
    HasMedia -->|"Yes"| LoadMedia["Load EventMedia by event_id"]
    HasMedia -->|"No"| RenderEvent["Render Event"]
    LoadMedia --> OrderMedia["Order by display_order"]
    OrderMedia --> RenderEvent
    RenderEvent --> OpenSource["Use event_url or onViewInLuma"]
```

## Usage Example

The following example shows how a consumer can combine the contracts without introducing runtime behavior into Types Luma.

```typescript
import type {
  EventFilters,
  EventLocationInfo,
  EventTimeInfo,
  EventsResponse,
  LumaEvent,
} from './types/luma';

const filters: EventFilters = {
  status: 'upcoming',
  page: 1,
  pageSize: 20,
};

function renderEvent(event: LumaEvent, time: EventTimeInfo, location: EventLocationInfo) {
  return {
    title: event.name,
    date: time.displayDate,
    time: time.displayTime,
    location: location.displayLocation,
    sourceUrl: event.event_url,
  };
}

async function loadEvents(): Promise<EventsResponse> {
  const response = await fetch('/api/events');
  return response.json() as Promise<EventsResponse>;
}
```

The endpoint in this example is illustrative only; Types Luma does not define or guarantee an API route. Applications should use the route and query serialization provided by their feature service.

## Validation and Compatibility Considerations

- Required source fields should be present before constructing `LumaEvent`; optional fields should remain absent or `null` according to the upstream contract.
- `geo_address` explicitly permits `null`, while most optional properties are represented by omission. Consumers should distinguish those states when serializing or displaying location data.
- Timestamp fields are strings. Date parsing and timezone conversion must be handled by consumers using the source's timestamp convention.
- `EventStatus` and guest status are closed unions. Adding a new status is a compatibility change for exhaustive switches and filters.
- `media_type` is also a closed union. New media kinds require updates to rendering logic.
- API response property names use both camel case and snake case. Do not normalize them implicitly without documenting the adapter boundary.
- `registration_questions` is intentionally unstructured. A stricter schema should be introduced as a separate contract if the frontend begins reading its contents.
- `LumaEvent` references `LumaEventHost[]`, but guest data is modeled separately. Do not assume that guests are available in every event response.

## Source Reference

The implementation is defined in [`openframe-frontend-core/src/types/luma.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/luma.ts).