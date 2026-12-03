# Api Dto Audit

The Api Dto Audit module defines the GraphQL input models used to filter and sort audit-log operations in the API service. It is a small boundary module with two immutable-by-convention request types:

- `LogFilterInput` describes the date, timestamp, classification, tenancy, and device constraints for log queries.
- `LogSortInput` describes the field and direction used to order log results.

The classes live in the `com.openframe.api.dto.audit` package and are consumed by the API service layer wherever audit-log query arguments are assembled or resolved.

## Module Role

Api Dto Audit belongs to the API service core's DTO layer. It does not query storage, enforce authorization, or perform audit-log processing. Instead, it provides a typed transport contract between GraphQL clients and the API's log-query implementation.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Api["API Service"]
    Api --> Filter["LogFilterInput"]
    Api --> Sort["LogSortInput"]
    Filter --> Query["Audit Log Query"]
    Sort --> Query
    Query --> Results["Ordered Audit Log Results"]
```

The DTOs keep request-shaping concerns separate from query execution. This lets controllers or data fetchers translate client arguments into repository or service-specific criteria without exposing persistence models directly at the API boundary.

## Architecture Overview

```mermaid
flowchart TD
    subgraph transport["API Transport Boundary"]
        Filter["LogFilterInput"]
        Sort["LogSortInput"]
    end

    subgraph query["Audit Query Assembly"]
        Criteria["Filter and Sort Criteria"]
        Execution["Log Query Execution"]
    end

    subgraph output["API Response Boundary"]
        LogResults["Audit Log Results"]
    end

    Filter --> Criteria
    Sort --> Criteria
    Criteria --> Execution
    Execution --> LogResults
```

The module is intentionally declarative. Its classes hold input values and expose no query methods or business workflows. Validation, authorization, conversion to persistence criteria, and execution remain responsibilities of the surrounding API service components.

## Core Components

### LogFilterInput

`LogFilterInput` is the filter object for log operations. It is documented as a GraphQL-oriented input model and supports both calendar-based and precise time-based filtering.

Source: [LogFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogFilterInput.java)

| Field | Type | Purpose |
| --- | --- | --- |
| `startDate` | `LocalDate` | Lower calendar-date boundary for a log search. |
| `endDate` | `LocalDate` | Upper calendar-date boundary for a log search. |
| `timestampFrom` | `Instant` | Lower precise timestamp boundary. |
| `timestampTo` | `Instant` | Upper precise timestamp boundary. |
| `eventTypes` | `List<String>` | Restricts results to selected event types. |
| `toolTypes` | `List<String>` | Restricts results to selected tool categories. |
| `severities` | `List<String>` | Restricts results to selected severity values. |
| `organizationIds` | `List<String>` | Restricts results to one or more organizations. |
| `deviceId` | `String` | Restricts results to a particular device. |

#### Construction And Data Access

Lombok generates the ordinary DTO mechanics:

- `@Data` supplies accessors and value-oriented utility methods.
- `@Builder` supports programmatic construction when assembling criteria in Java code or tests.
- `@NoArgsConstructor` supports framework deserialization.
- `@AllArgsConstructor` supports complete positional construction.

The class does not define default values, normalization, validation annotations, or cross-field checks. For example, the model itself does not establish whether `startDate` must precede `endDate`, whether timestamp and date ranges may be combined, or whether the supplied identifiers exist. Those rules must be applied by the consuming API or service layer.

### LogSortInput

`LogSortInput` is the ordering object for log operations.

Source: [LogSortInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogSortInput.java)

| Field | Type | Purpose |
| --- | --- | --- |
| `field` | `LogSortField` | Identifies the audit-log property used for ordering. The enum is referenced by this DTO but is not defined in the provided module components. |
| `direction` | `SortDirection` | Selects the requested ordering direction. The shared API DTO type is imported from `com.openframe.api.dto.shared`. |

Like `LogFilterInput`, `LogSortInput` uses Lombok's `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor` annotations. It does not apply a default sort field or direction, so consumers must decide how absent values are handled.

## Request Processing Flow

The following flow describes how these DTOs participate in a typical audit-log request. The exact controller, data fetcher, or service entry point is outside the provided module components.

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant API as "API Service"
    participant DTO as "Audit DTOs"
    participant Query as "Audit Query Layer"
    participant Store as "Audit Data Store"

    Client->>API: Submit log query arguments
    API->>DTO: Bind filter and sort inputs
    DTO-->>API: Provide typed request values
    API->>Query: Translate criteria
    Query->>Store: Execute filtered and ordered query
    Store-->>Query: Return matching log records
    Query-->>API: Return audit results
    API-->>Client: Return GraphQL response
```

## Filtering Semantics

The filter model exposes two kinds of temporal constraints:

1. **Calendar ranges** use `startDate` and `endDate`. These are appropriate when a client expresses a human-oriented date window.
2. **Instant ranges** use `timestampFrom` and `timestampTo`. These provide precise, timezone-aware boundaries through Java's `Instant` type.

Because both pairs are present, the consuming query implementation must define precedence or combination behavior. The DTO only carries the values; it does not resolve conflicts. Implementations should document whether date fields are converted to a tenant or system timezone, whether timestamp fields take precedence, and whether boundaries are inclusive.

The list fields allow multi-value filtering for event type, tool type, severity, and organization. An absent list is distinct from a populated list at the Java object level, while the meaning of an empty list is determined by the GraphQL binding and downstream query implementation. Consumers should normalize these cases consistently before creating a database query.

`deviceId` provides a focused device-level constraint. It is singular, unlike `organizationIds`, which supports multiple organization scopes.

## Sorting Semantics

`LogSortInput` separates the sort key from its direction:

```mermaid
flowchart LR
    Input["LogSortInput"] --> Field["LogSortField"]
    Input --> Direction["SortDirection"]
    Field --> Order["Ordering Criteria"]
    Direction --> Order
    Order --> Query["Audit Log Query"]
```

The use of an enum for `field` constrains callers to supported sort properties rather than arbitrary client-provided field names. The shared `SortDirection` type similarly centralizes the representation of ascending and descending ordering across API DTOs.

The DTO does not specify fallback behavior when `field` or `direction` is null. A caller should either supply both values or apply a documented service-level default before executing the query.

## Integration Boundaries

Api Dto Audit is designed to integrate with the following categories of components:

- **GraphQL argument binding:** maps incoming query arguments into `LogFilterInput` and `LogSortInput` instances.
- **API data-fetching or service logic:** validates and translates the DTO values into an internal query representation.
- **Audit persistence access:** applies temporal, classification, organization, and device constraints and then orders the result set.
- **Shared DTO definitions:** supplies the `SortDirection` contract and the referenced `LogSortField` type.

No persistence, transport client, or configuration dependency is implemented in this module.

## Validation And Error Handling

Neither DTO declares Bean Validation annotations or custom validation methods. The surrounding API layer should consider validating:

- Date and timestamp range ordering.
- Whether date and timestamp ranges may be supplied together.
- Whether list values are supported and non-empty when required.
- Whether organization and device identifiers are authorized for the current principal.
- Whether the selected sort field is valid for the target query implementation.
- Whether missing sort values should trigger an error or use a default.

Authorization is especially important for `organizationIds` and `deviceId`: the presence of these fields does not grant access to the referenced resources.

## Compatibility Considerations

These classes are API-facing input contracts. Changes to field names, Java types, nullability expectations, or enum values can affect GraphQL schema generation and clients that submit audit-log queries.

When extending the module:

1. Prefer additive fields when the GraphQL contract permits them.
2. Preserve the meaning of existing temporal fields and document boundary behavior.
3. Keep sort fields constrained to supported, explicitly modeled values.
4. Apply authorization independently of client-provided organization or device filters.
5. Update downstream query translation and tests together with any DTO change.

## Summary

Api Dto Audit provides the typed request vocabulary for audit-log filtering and ordering. `LogFilterInput` captures temporal, classification, organization, and device constraints, while `LogSortInput` combines a supported log field with a shared sort direction. Both classes are lightweight Lombok-backed transport models; query semantics, validation, authorization, and persistence behavior belong to the API layers that consume them.
