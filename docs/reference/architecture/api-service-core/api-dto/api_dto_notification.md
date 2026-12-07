# Api Dto Notification

The Api Dto Notification module defines the input object used to filter notifications in the OpenFrame API service. It contains optional filters for read state, notification category, notification type, severity, and an associated entity.

The module contains one documented component:

- `com.openframe.api.dto.notification.NotificationFilterInput`

Source: [NotificationFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/notification/NotificationFilterInput.java)

## Module Role

Api Dto Notification belongs to the API service DTO area. It provides a typed boundary between an API request and notification query or filtering logic. The class does not retrieve data, apply filtering, or publish notifications. Instead, it carries the caller's selected criteria so an API controller, data fetcher, or service can interpret them.

```mermaid
flowchart LR
    Client["API Client"] --> ApiLayer["API Service Layer"]
    ApiLayer --> Filter["NotificationFilterInput"]
    Filter --> NotificationQuery["Notification Query Logic"]
    NotificationQuery --> NotificationData["Notification Data"]
```

## Architecture Overview

`NotificationFilterInput` is a request DTO at the edge of the API service. Its fields reference notification-domain concepts supplied by the data layer:

- `NotificationCategory` limits results to one or more product or feature areas.
- `NotificationSeverity` limits results to one or more severity levels.
- `NotificationEntityFilterInput` narrows results to an entity type and entity identifier.
- `types` supports application-specific notification type strings.
- `read` selects notifications by read state.

The DTO is intentionally passive. Lombok supplies its data-access and construction behavior, while downstream API code is responsible for validation, query translation, and authorization.

```mermaid
flowchart TD
    Request["Notification Filter Request"] --> Input["NotificationFilterInput"]
    Input --> Read["Read State"]
    Input --> Categories["Notification Categories"]
    Input --> Types["Notification Types"]
    Input --> Severities["Notification Severities"]
    Input --> Entity["Entity Filter"]
    Read --> Query["Notification Query"]
    Categories --> Query
    Types --> Query
    Severities --> Query
    Entity --> Query
    Query --> Results["Filtered Notifications"]
```

## NotificationFilterInput

### Package And Construction

The class is declared in `com.openframe.api.dto.notification` and uses the following Lombok annotations:

- `@Data` generates accessors, mutators, `equals`, `hashCode`, and `toString`.
- `@Builder` supports fluent construction for programmatic callers and tests.
- `@NoArgsConstructor` provides a no-argument constructor for request binding.
- `@AllArgsConstructor` provides a constructor containing all declared fields.

The resulting object is mutable and can be populated by an API binding framework or constructed explicitly with the builder.

### Fields

| Field | Type | Purpose |
| --- | --- | --- |
| `read` | `Boolean` | Filters by whether a notification has been read. `null` means that read state is not constrained. |
| `categories` | `List<NotificationCategory>` | Filters by one or more notification categories. |
| `types` | `List<String>` | Filters by one or more application-defined notification type values. |
| `severities` | `List<NotificationSeverity>` | Filters by one or more severity values. |
| `entity` | `NotificationEntityFilterInput` | Filters by a related entity, using an entity type and identifier. |

All fields are optional at the DTO level. An empty or absent field should be interpreted by the consuming API logic according to its query contract; this class itself does not define whether an empty list differs from an omitted list.

## Supported Notification Dimensions

### Read State

The `read` field uses the boxed `Boolean` type rather than primitive `boolean`. This permits three request states:

1. `true` requests read notifications.
2. `false` requests unread notifications.
3. `null` leaves read state unrestricted.

### Categories

The `categories` field accepts `NotificationCategory` values. The available categories are:

- `DASHBOARD`
- `CUSTOMERS`
- `DEVICES`
- `SCRIPTS`
- `MONITORING`
- `SOFTWARE`
- `LOGS`
- `TICKETS`
- `INSIGHTS`
- `MINGO`
- `INTEGRATIONS`
- `BILLING`
- `GENERIC`

These values provide a controlled vocabulary for grouping notifications by product area.

### Types

The `types` field is a list of strings rather than an enum. This allows notification producers to add or evolve notification types without changing this DTO's source-level contract. Consumers should use the notification API's established type values and treat unknown values according to the surrounding API behavior.

### Severities

The `severities` field accepts the following `NotificationSeverity` values:

- `INFO`
- `SUCCESS`
- `WARNING`
- `DANGER`

The DTO does not impose ordering or priority semantics on these values.

### Entity Filter

The optional `entity` field groups two related criteria:

- `type`: the `NotificationEntityType` identifying the kind of related entity.
- `id`: the string identifier of that entity.

The entity filter is useful when a notification is associated with a particular device, customer, ticket, or another domain object. The DTO does not enforce that both nested values are present together, so the consuming layer must define validation and partial-filter behavior.

```mermaid
classDiagram
    class NotificationFilterInput {
        +Boolean read
        +List~NotificationCategory~ categories
        +List~String~ types
        +List~NotificationSeverity~ severities
        +NotificationEntityFilterInput entity
    }
    class NotificationEntityFilterInput {
        +NotificationEntityType type
        +String id
    }
    class NotificationCategory {
        <<enumeration>>
        DASHBOARD
        CUSTOMERS
        DEVICES
        SCRIPTS
        MONITORING
        SOFTWARE
        LOGS
        TICKETS
        INSIGHTS
        MINGO
        INTEGRATIONS
        BILLING
        GENERIC
    }
    class NotificationSeverity {
        <<enumeration>>
        INFO
        SUCCESS
        WARNING
        DANGER
    }
    NotificationFilterInput --> NotificationEntityFilterInput : contains
    NotificationFilterInput --> NotificationCategory : selects many
    NotificationFilterInput --> NotificationSeverity : selects many
```

## Request Processing Flow

A typical request flow treats the DTO as a transport object rather than a business-service object:

1. An API client supplies zero or more notification criteria.
2. API request binding creates a `NotificationFilterInput` instance.
3. The API layer passes the instance to notification query logic.
4. Query logic translates populated fields into repository or database predicates.
5. The notification data source returns records matching the active predicates.
6. The API layer serializes the resulting notification collection for the client.

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Api as API Service
    participant Filter as NotificationFilterInput
    participant Query as Notification Query
    participant Store as Notification Store
    Client->>Api: Submit notification filter
    Api->>Filter: Bind request fields
    Api->>Query: Pass filter DTO
    Query->>Query: Translate non-null criteria
    Query->>Store: Execute notification query
    Store-->>Query: Return matching notifications
    Query-->>Api: Return filtered result
    Api-->>Client: Serialize response
```

## Filtering Semantics

`NotificationFilterInput` represents a conjunction of independent dimensions at the transport level. A consuming implementation commonly applies every supplied dimension together: for example, `read = false`, one category, and one severity can describe unread notifications in a specific area with a specific urgency. The exact combination semantics, pagination behavior, sorting, and authorization rules belong to the API service and data-access implementation, not this class.

The following considerations are important for maintainers:

- A `null` scalar or collection generally indicates that the corresponding dimension was not supplied.
- A collection can contain multiple accepted values, enabling category, type, or severity selection.
- Enum values are constrained by Java type conversion when request binding is used.
- String-based `types` values require an external contract because the DTO does not enumerate them.
- Entity filtering depends on the separately defined `NotificationEntityFilterInput` and `NotificationEntityType` domain vocabulary.

## Integration Boundaries

The module sits between API request handling and notification persistence or query services. It should remain focused on request shape and should not absorb responsibilities that belong elsewhere:

- API controllers or data fetchers bind incoming request values.
- Service and query layers interpret filter combinations.
- Notification repositories translate criteria into storage-specific queries.
- Notification domain and persistence models provide category, severity, entity, and record definitions.

This separation allows the DTO to be reused by different API entry points without coupling it to MongoDB queries, pagination implementations, or notification delivery mechanisms.

## Validation And Error Handling

No validation annotations or validation methods are declared in `NotificationFilterInput`. Consequently, validation is expected to occur in the API binding, service, or query layer. Implementations should decide how to handle:

- Unsupported enum values during request deserialization.
- Empty lists and lists containing duplicates.
- Unknown values in `types`.
- An entity filter with only `type` or only `id` populated.
- Conflicting or excessively broad combinations of criteria.

Because the DTO uses nullable fields and mutable collections, downstream code should also avoid assuming that every field is populated or immutable.

## Testing Considerations

Tests for consumers of this module should cover the filter combinations that the API exposes rather than testing Lombok-generated methods in isolation. Useful cases include:

- No criteria, returning the default notification set.
- `read = true` and `read = false` independently.
- Multiple categories and multiple severities.
- One or more string notification types.
- A complete entity filter.
- Missing or partial entity values.
- Empty lists compared with omitted fields, if the API contract distinguishes them.
- Invalid enum input at the request boundary.

## Maintenance Notes

When changing this DTO, consider the compatibility impact on API clients and on any service that binds or consumes notification filters. In particular:

- Renaming a field changes the request contract.
- Changing an enum type or value can reject existing requests.
- Replacing `Boolean` with `boolean` would remove the ability to represent an unspecified read state.
- Changing `List` to a scalar would alter multi-value filtering behavior.
- Adding validation annotations can turn previously accepted requests into client-visible errors.

The module is a small but public API boundary: keep it declarative, preserve nullable semantics where they are intentional, and place query or authorization behavior in the consuming service layers.
