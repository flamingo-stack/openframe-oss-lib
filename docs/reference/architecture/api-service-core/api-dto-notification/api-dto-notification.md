# Api Dto Notification

The Api Dto Notification module defines the API input model used to filter notifications. It contains one public DTO, `NotificationFilterInput`, and relies on notification-domain enums plus a nested entity filter to express read state, notification classification, severity, text type, and entity-specific constraints.

The module is intentionally small: it describes the boundary between GraphQL/API input and the notification service layer. It does not query storage, authorize recipients, paginate results, or mutate notification state.

## Module Location

- **Java package:** `com.openframe.api.dto.notification`
- **Primary artifact:** `com.openframe.oss:openframe-api-service-core`
- **Primary source:** [`NotificationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/notification/NotificationFilterInput.java)
- **Related API consumer:** `NotificationDataFetcher` in the API service core
- **Related test coverage:** `NotificationDataFetcherEntityFilterTest.java`

## Responsibilities

Api Dto Notification has four responsibilities:

1. Represent optional notification-list filter values received by the API.
2. Preserve domain typing for notification categories and severities.
3. Carry an optional entity constraint through `NotificationEntityFilterInput`.
4. Provide JavaBean-style accessors and construction helpers through Lombok.

The DTO is not a domain model. It is converted by the notification data-fetching layer into a service-level `NotificationFilter` before notification retrieval begins.

## Architecture Overview

The DTO sits at the API boundary. The data fetcher accepts it as a GraphQL input argument, validates the nested entity identifier, and maps it into the notification service filter. Domain enums are supplied by the Mongo data model module.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Api["NotificationDataFetcher"]
    Api --> Dto["NotificationFilterInput"]
    Dto --> Entity["NotificationEntityFilterInput"]
    Dto --> Category["NotificationCategory"]
    Dto --> Severity["NotificationSeverity"]
    Api --> ServiceFilter["NotificationFilter"]
    ServiceFilter --> Service["Notification Service"]
    Service --> Storage["Notification Data Store"]
```

### Component Inventory

| Component | Package or Source | Purpose |
|---|---|---|
| `NotificationFilterInput` | `com.openframe.api.dto.notification` | Top-level API filter containing optional read, category, type, severity, and entity criteria. |
| `NotificationEntityFilterInput` | `com.openframe.api.dto.notification` | Nested entity selector containing an entity type and identifier. |
| `NotificationCategory` | `com.openframe.data.document.notification` | Domain enum for notification areas such as devices, tickets, logs, and integrations. |
| `NotificationSeverity` | `com.openframe.data.document.notification` | Domain enum for informational, successful, warning, and dangerous notifications. |
| `NotificationEntityType` | `com.openframe.data.document.notification` | Domain enum identifying ticket, dialog, insight, or device entities. |

## NotificationFilterInput

`NotificationFilterInput` is a mutable Java DTO with the following fields:

| Field | Type | Optional Meaning |
|---|---|---|
| `read` | `Boolean` | Restricts results to read or unread notifications. A `null` value does not constrain read state. |
| `categories` | `List<NotificationCategory>` | Restricts results to one or more notification categories. |
| `types` | `List<String>` | Restricts results to application-defined notification type strings. |
| `severities` | `List<NotificationSeverity>` | Restricts results to one or more severity levels. |
| `entity` | `NotificationEntityFilterInput` | Restricts results to notifications associated with a particular entity type and identifier. |

All fields are nullable by design. This permits the same input type to represent no filter, a single criterion, or a compound filter.

### Lombok-Generated Behavior

The class is annotated with:

- `@Data`, which provides getters, setters, equality, hash code, and a string representation.
- `@Builder`, which provides fluent construction for tests and application code.
- `@NoArgsConstructor`, required for framework-friendly deserialization.
- `@AllArgsConstructor`, which provides a constructor containing every field.

The DTO has no custom validation or normalization methods. Validation that depends on API behavior is performed by the consumer.

## Nested Entity Filtering

`NotificationEntityFilterInput` contains:

| Field | Type | Meaning |
|---|---|---|
| `type` | `NotificationEntityType` | Entity kind, currently `TICKET`, `DIALOG`, `INSIGHT`, or `DEVICE`. |
| `id` | `String` | Identifier of the associated entity. |

The API data fetcher rejects an entity filter whose `id` is blank. A missing `entity` object is allowed, and an entity object with a nonblank identifier is passed to the service filter conversion. The DTO itself does not enforce this rule.

## Domain Enumerations

### Notification Categories

`NotificationCategory` currently defines:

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

These values provide a stable typed vocabulary for grouping notifications in filters and unread-count views.

### Notification Severities

`NotificationSeverity` defines four levels:

- `INFO`
- `SUCCESS`
- `WARNING`
- `DANGER`

Severity values are represented as enums rather than arbitrary strings, reducing invalid filter values at the Java API boundary.

### Notification Entity Types

`NotificationEntityType` defines the entity kinds that can be selected by the nested filter:

- `TICKET`
- `DIALOG`
- `INSIGHT`
- `DEVICE`

## Request Processing Flow

The following flow describes how the DTO participates in notification retrieval. The DTO is only the input representation; recipient resolution, authorization, pagination, sorting, and storage access belong to the surrounding API service.

```mermaid
sequenceDiagram
    participant Client as GraphQL Client
    participant Fetcher as NotificationDataFetcher
    participant Input as NotificationFilterInput
    participant Mapper as Filter Conversion
    participant Service as Notification Service

    Client->>Fetcher: notifications(filter, search, pagination)
    Fetcher->>Input: Bind optional filter fields
    Fetcher->>Input: Read entity type and identifier
    alt entity identifier is blank
        Fetcher-->>Client: Bad request
    else filter is valid or absent
        Fetcher->>Mapper: Convert DTO and search text
        Mapper->>Service: List notifications with service filter
        Service-->>Fetcher: Notification result
        Fetcher-->>Client: Connection response
    end
```

## Filter Composition

A request can combine independent criteria. The API layer forwards the populated values together, allowing the service layer to apply them as a compound filter.

```mermaid
flowchart TD
    Start["Notification Request"] --> Read["Read State"]
    Start --> Categories["Categories"]
    Start --> Types["Types"]
    Start --> Severities["Severities"]
    Start --> Entity["Entity Type and Identifier"]
    Read --> Compose["Compose Service Filter"]
    Categories --> Compose
    Types --> Compose
    Severities --> Compose
    Entity --> Validate["Validate Entity Identifier"]
    Validate --> Compose
    Compose --> Query["Notification Service Query"]
```

## Example Construction

The following Java example illustrates programmatic construction with the Lombok builder. It is an object-construction example, not a complete GraphQL request.

```java
NotificationFilterInput filter = NotificationFilterInput.builder()
        .read(false)
        .categories(List.of(NotificationCategory.DEVICES, NotificationCategory.TICKETS))
        .types(List.of("DEVICE_OFFLINE"))
        .severities(List.of(NotificationSeverity.WARNING))
        .entity(NotificationEntityFilterInput.builder()
                .type(NotificationEntityType.DEVICE)
                .id("device-id")
                .build())
        .build();
```

A minimal filter can set only one field:

```java
NotificationFilterInput unreadFilter = NotificationFilterInput.builder()
        .read(false)
        .build();
```

## Integration With NotificationDataFetcher

The notification data fetcher uses this DTO in the `notifications` query. Its conversion behavior is significant to maintainers:

1. A `null` filter becomes an unconstrained service filter, while the separate search argument is preserved.
2. A supplied filter contributes `read`, `categories`, `types`, and `severities` directly.
3. A supplied entity contributes its type and identifier.
4. A blank entity identifier raises a bad-request error before the service is called.
5. Pagination and sorting are handled separately and are not represented by this DTO.

The same notification API surface also exposes unread checks, category counts, read-state mutations, and deletion mutations. Those operations do not use `NotificationFilterInput`; they operate through recipient and notification identifiers instead.

## Validation And Edge Cases

- **No filter:** `filter` may be absent. The API treats this as no field-level filtering.
- **No criteria:** An instantiated filter with every field set to `null` is equivalent to an unconstrained field filter.
- **Empty lists:** The DTO does not reject empty `categories`, `types`, or `severities` lists. Their interpretation is determined by the service-layer filter implementation.
- **Blank entity identifier:** The API consumer rejects a blank `entity.id`; this constraint is not enforced in the DTO constructor or setter.
- **Unknown enum values:** Framework deserialization may reject values that do not match the declared domain enums.
- **Type strings:** `types` remains a list of strings because notification type names are application-defined rather than represented by one Java enum in this DTO.

## Testing Considerations

Tests that exercise this module should focus on the API boundary and conversion behavior rather than persistence details. Useful cases include:

- absent filter input;
- read-only and unread-only filters;
- multiple categories and severities;
- custom type strings;
- entity filters for each supported entity type;
- blank or whitespace-only entity identifiers;
- combinations of entity and non-entity criteria;
- preservation of the separate search argument.

The repository includes notification data-fetcher entity-filter test coverage, which is the appropriate integration point for verifying the nested DTO behavior.

## Maintenance Guidance

When extending this module:

1. Keep API input concerns in the DTO and service semantics in the notification service filter.
2. Add or update domain enum values in the owning notification data model when a new category, severity, or entity type is introduced.
3. Preserve nullable fields unless the API contract intentionally changes from optional to required.
4. Update GraphQL schema bindings and data-fetcher tests when adding a field.
5. Consider downstream consumers of the published `openframe-api-service-core` artifact before renaming fields or enum values.

Api Dto Notification is a narrow but public contract: changes to its field names, types, or enum values can affect GraphQL clients and services that consume the OpenFrame API service core artifact.
