# Api Dto Notification

The Api Dto Notification module defines the notification filter input used by the OpenFrame API service. It is a small data-transfer-object module centered on `NotificationFilterInput`, which groups optional read-state, category, type, severity, and entity criteria for notification queries.

The module belongs to the `openframe-api-service-core` Maven artifact, published as `com.openframe.oss:openframe-api-service-core` version `7.3.41` in the indexed repository metadata.

## Purpose And Scope

Api Dto Notification provides the input model that represents notification filtering criteria at the API boundary. It does not persist notifications, execute a query, or apply authorization. Instead, it gives API-layer code a typed object that can be passed to notification data-fetching and service logic.

The module currently contains one core class:

- `NotificationFilterInput` — a Lombok-backed Java DTO containing optional notification filter fields.

The implementation is located in [`NotificationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/notification/NotificationFilterInput.java).

## Architecture Overview

Api Dto Notification sits between an API request representation and the notification read path. The DTO is deliberately independent of storage and transport concerns. Its fields reference notification-domain enumerations and a nested entity filter, while downstream API components interpret those values.

```mermaid
flowchart LR
    Request["API Notification Request"] --> Filter["NotificationFilterInput"]
    Filter --> Fetcher["Notification Data Fetcher"]
    Fetcher --> Repository["Notification Data Access"]
    Repository --> Result["Notification Results"]
    Category["NotificationCategory"] --> Filter
    Severity["NotificationSeverity"] --> Filter
    Entity["NotificationEntityFilterInput"] --> Filter
```

The diagram describes the DTO's architectural role rather than a specific HTTP or GraphQL route. The supplied module tree identifies the notification data-fetching area and the DTO, but does not define a route in this module.

## Core Component

### NotificationFilterInput

`NotificationFilterInput` is a mutable value object with Lombok-generated accessors and constructors. It contains five filter dimensions:

| Field | Type | Meaning |
| --- | --- | --- |
| `read` | `Boolean` | Optional read-state criterion. A null value can represent no read-state restriction. |
| `categories` | `List<NotificationCategory>` | Optional list of notification categories to include. |
| `types` | `List<String>` | Optional list of notification type identifiers. |
| `severities` | `List<NotificationSeverity>` | Optional list of notification severities to include. |
| `entity` | `NotificationEntityFilterInput` | Optional nested filter for the entity associated with a notification. |

The class uses nullable wrapper and collection fields rather than primitive values. This allows callers to distinguish an omitted criterion from a concrete value such as `false`, an empty list, or a populated list. The exact interpretation of empty collections and the nested entity fields is determined by the consuming notification query implementation, not by this DTO itself.

## Class Structure

```java
package com.openframe.api.dto.notification;

import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationSeverity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NotificationFilterInput {
    private Boolean read;
    private List<NotificationCategory> categories;
    private List<String> types;
    private List<NotificationSeverity> severities;
    private NotificationEntityFilterInput entity;
}
```

## Generated Object Behavior

The Lombok annotations provide the standard DTO behavior at compile time:

- `@Data` generates getters, setters, `toString`, `equals`, and `hashCode`.
- `@Builder` provides fluent construction for selectively populated filters.
- `@NoArgsConstructor` supports framework and deserialization use cases that require a no-argument constructor.
- `@AllArgsConstructor` provides construction with all five fields in declaration order.

Because `@Data` makes the object mutable, callers should treat instances as request-scoped values and avoid changing them after query processing has begun. The DTO does not perform validation, normalization, defaulting, or defensive copying of lists.

## Filter Semantics

The fields form an additive filter vocabulary:

1. `read` narrows results by whether a notification has been read.
2. `categories` narrows results to domain-defined notification categories.
3. `types` narrows results to application-defined notification type names.
4. `severities` narrows results to domain-defined severity values.
5. `entity` narrows results using the associated entity criteria represented by `NotificationEntityFilterInput`.

The DTO itself only carries these values. It does not define whether multiple values within a list use OR semantics, whether different fields use AND semantics, or how null and empty lists are translated into a query. Those rules belong to the consuming data-fetcher, query builder, or repository layer.

## Request Processing Flow

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Boundary as API Boundary
    participant Filter as NotificationFilterInput
    participant Fetcher as Notification Data Fetcher
    participant Store as Notification Data Access
    Client->>Boundary: Submit notification filter criteria
    Boundary->>Filter: Bind request values
    Boundary->>Fetcher: Pass typed filter
    Fetcher->>Store: Apply supported criteria
    Store-->>Fetcher: Return matching notifications
    Fetcher-->>Boundary: Map notification results
    Boundary-->>Client: Return notification response
```

This flow intentionally omits an endpoint name because no route definition was provided for the module. It focuses on the DTO's boundary role and the handoff to notification query logic.

## Dependencies And Integration Points

### Notification Domain Types

The DTO imports `NotificationCategory` and `NotificationSeverity` from `com.openframe.data.document.notification`. These enums keep category and severity filters aligned with the notification document model rather than representing them as unrestricted strings.

### Entity Filtering

The `entity` property is typed as `NotificationEntityFilterInput`. That type is referenced by the provided source but is not declared in the supplied core component. Its fields and matching behavior should therefore be documented with the notification-domain component that defines it once that source is available.

### API Data Fetching

The module tree includes `NotificationDataFetcher` and `NotificationSettingsDataFetcher` under the API data-fetching area, as well as `UnreadNotificationDataLoader` under API data loaders. These are integration points suggested by the module structure: they are the likely consumers of notification request and read-state data. The supplied symbol graph confirms a test import for `NotificationFilterInput` in `NotificationDataFetcherEntityFilterTest.java`, while the available graph has no recorded direct caller rows for the DTO.

### Persistence

The module tree includes a notification-repository area under the synchronous Mongo data module. Api Dto Notification does not import repository classes and contains no persistence operations; repository translation belongs downstream of the API layer.

## Example Construction

A caller can build a filter with only the criteria it needs:

```java
NotificationFilterInput filter = NotificationFilterInput.builder()
        .read(false)
        .types(List.of("DEVICE_OFFLINE"))
        .build();
```

The example demonstrates the builder API only. The accepted type strings and the query behavior for omitted fields are defined by the notification feature that consumes the DTO.

## Validation And Error Handling

No validation annotations or validation methods are present in `NotificationFilterInput`. In particular, the class does not enforce:

- Non-empty category, type, or severity lists.
- A known value for strings in `types`.
- Any required relationship between `entity` and the other fields.
- Limits on list size.
- A default value for `read`.

Validation, authorization, and malformed-input handling must be supplied by the API boundary or the downstream notification query path.

## Testing And Maintenance

The indexed symbol context identifies `NotificationDataFetcherEntityFilterTest.java` as a test file importing this DTO. That test association indicates coverage of notification entity-filter integration, but the supplied component does not include the test body, so this document does not infer specific assertions.

When changing this class:

1. Preserve the field types expected by API binding and notification query code.
2. Check the notification data-fetcher and entity-filter tests for contract changes.
3. Verify serialization and deserialization behavior for null, empty, and populated criteria.
4. Consider downstream consumers before renaming public fields or changing enum types.
5. Keep query semantics in the consuming layer rather than adding persistence logic to the DTO.

## Module Boundaries

Api Dto Notification is intentionally narrow:

- **Owns:** The shape of notification filter input at the API-service boundary.
- **Uses:** Notification category and severity domain types, plus the nested entity filter type.
- **Does not own:** Notification storage, notification delivery, authorization, query execution, or endpoint routing.

This separation allows notification query implementations to evolve independently from the request object while preserving a stable typed contract for API consumers.
