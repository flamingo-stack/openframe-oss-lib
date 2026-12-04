# Api Dto Audit

The Api Dto Audit module defines the audit-log query inputs used by the OpenFrame API service. It provides a structured filter for narrowing log records and a sort descriptor for selecting the supported ordering field and direction. The module is intentionally small: it contains two Java DTOs and relies on shared API types for sort direction.

The module is published as part of the `com.openframe.oss:openframe-api-service-core` Maven artifact, version `7.3.41` in the repository's current published-artifact metadata.

## Module Scope

Api Dto Audit belongs to the API service DTO layer. Its types describe request-side query parameters rather than persistence records, audit events, or service behavior.

| Type | Role | Package |
| --- | --- | --- |
| `LogFilterInput` | Optional criteria for selecting audit logs | `com.openframe.api.dto.audit` |
| `LogSortInput` | Sort field and direction for audit-log results | `com.openframe.api.dto.audit` |
| `LogSortField` | Enumeration of supported audit-log sort fields | `com.openframe.api.dto.audit` |
| `SortDirection` | Shared ascending or descending direction | `com.openframe.api.dto.shared` in `openframe-api-lib` |

The module does not implement filtering, sorting, database access, authorization, pagination, or GraphQL resolver logic. Those responsibilities remain with the API service components that consume these inputs.

## Architecture Overview

Api Dto Audit sits between an API or GraphQL request boundary and the service/data-fetching layer. The DTOs carry client intent in typed Java objects; downstream components interpret the values when constructing the audit-log query.

```mermaid
flowchart LR
    Client["API or GraphQL Client"] --> Boundary["API Request Boundary"]
    Boundary --> Filter["LogFilterInput"]
    Boundary --> Sort["LogSortInput"]
    Sort --> Field["LogSortField"]
    Sort --> Direction["SortDirection"]
    Filter --> Query["Audit Log Query Handling"]
    Sort --> Query
    Query --> Results["Audit Log Results"]
```

### Component Relationships

- `LogFilterInput` is the criteria container. It combines calendar dates, precise timestamps, collection-based dimensions, and an optional device identifier.
- `LogSortInput` is the ordering container. It pairs a `LogSortField` value with the shared `SortDirection` enum.
- `LogSortField` currently exposes only `TIMESTAMP`, so the DTO contract deliberately restricts ordering to the log timestamp.
- `SortDirection` is supplied by the API library rather than defined in this module. It supports `ASC` and `DESC` and also provides an `opposite()` helper.

## Data Model

### LogFilterInput

`LogFilterInput` is a mutable Lombok data class with builder, no-argument constructor, and all-argument constructor support. Every field is nullable by default, allowing callers to provide only the criteria relevant to a query.

| Field | Java type | Meaning |
| --- | --- | --- |
| `startDate` | `LocalDate` | Inclusive or implementation-defined lower calendar-date boundary for logs |
| `endDate` | `LocalDate` | Inclusive or implementation-defined upper calendar-date boundary for logs |
| `timestampFrom` | `Instant` | Lower precise timestamp boundary |
| `timestampTo` | `Instant` | Upper precise timestamp boundary |
| `eventTypes` | `List<String>` | Event-type values to include |
| `toolTypes` | `List<String>` | Tool-type values to include |
| `severities` | `List<String>` | Severity values to include |
| `organizationIds` | `List<String>` | Organization identifiers to include |
| `deviceId` | `String` | A single device identifier to include |

The source-level Javadoc describes the class as a GraphQL input filter optimized for GraphQL schema and client requirements. The class itself does not enforce relationships between fields, validate date ranges, normalize strings, or remove duplicate list values.

Source: [LogFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogFilterInput.java)

### LogSortInput

`LogSortInput` is a mutable Lombok data class containing two optional properties:

| Field | Java type | Meaning |
| --- | --- | --- |
| `field` | `LogSortField` | The audit-log property used for ordering |
| `direction` | `SortDirection` | Ascending or descending order |

Source: [LogSortInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogSortInput.java)

### Supported Sort Values

`LogSortField` currently contains one value:

- `TIMESTAMP` — order results by the log timestamp.

`SortDirection` contains:

- `ASC` — ascending order.
- `DESC` — descending order.

The shared enum also exposes `opposite()`, which returns `DESC` for `ASC` and `ASC` for `DESC`. That helper is part of the shared API library contract and is not reimplemented by Api Dto Audit.

## Request Data Flow

The normal conceptual flow is to deserialize request arguments into the DTOs, pass them to audit-log query handling, and apply the supplied criteria and ordering. The DTO layer remains transport-focused.

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Boundary as Request Boundary
    participant DTO as Api Dto Audit DTOs
    participant Query as Audit Log Query Handler
    participant Store as Audit Log Store

    Client->>Boundary: Submit log filter and sort arguments
    Boundary->>DTO: Construct LogFilterInput and LogSortInput
    DTO->>Query: Provide typed query criteria
    Query->>Query: Interpret dates, timestamps, dimensions, and ordering
    Query->>Store: Execute audit-log query
    Store-->>Query: Return matching records
    Query-->>Boundary: Return ordered audit-log results
    Boundary-->>Client: Serialize response
```

The exact inclusiveness of date and timestamp boundaries, behavior for empty lists, and precedence when both date and timestamp ranges are supplied are not defined by these DTO classes. Consumers should establish those semantics in the API service or data-access implementation.

## Filtering Semantics And Considerations

The shape of `LogFilterInput` supports several complementary filtering dimensions:

1. **Calendar range** — `startDate` and `endDate` support date-oriented searches.
2. **Instant range** — `timestampFrom` and `timestampTo` support time-zone-independent precision through `Instant`.
3. **Event classification** — `eventTypes`, `toolTypes`, and `severities` support multi-value selection.
4. **Tenant or organization scope** — `organizationIds` supports selecting logs for one or more organizations.
5. **Device scope** — `deviceId` supports selecting logs for one device.

Because both `LocalDate` and `Instant` ranges are available, a consuming service should define how they interact rather than assuming that one automatically overrides the other. Callers should also avoid sending contradictory ranges unless the downstream query contract explicitly defines the result.

## Sorting Process

The sorting contract is intentionally narrower than the filtering contract:

```mermaid
flowchart TD
    Input["LogSortInput"] --> HasField{{"Field supplied?"}}
    HasField -->|"No"| Default["Use consumer-defined default ordering"]
    HasField -->|"Yes"| Timestamp["LogSortField.TIMESTAMP"]
    Timestamp --> HasDirection{{"Direction supplied?"}}
    HasDirection -->|"No"| DefaultDirection["Use consumer-defined default direction"]
    HasDirection -->|"Yes"| Apply["Apply ASC or DESC"]
    Default --> Results["Ordered audit-log results"]
    DefaultDirection --> Results
    Apply --> Results
```

The DTOs do not provide default values. If `field` or `direction` is absent, defaulting must be handled by the consumer. Since `LogSortField` currently exposes only `TIMESTAMP`, adding another sortable property requires coordinated changes to the enum and the downstream query implementation.

## Construction And Usage

The Lombok annotations generate the standard data-transfer API:

- `@Data` supplies accessors and common object methods.
- `@Builder` supplies fluent builder construction.
- `@NoArgsConstructor` supports framework deserialization.
- `@AllArgsConstructor` supports complete positional construction.

A representative construction pattern is:

```java
LogFilterInput filter = LogFilterInput.builder()
        .startDate(startDate)
        .endDate(endDate)
        .eventTypes(eventTypes)
        .severities(severities)
        .organizationIds(organizationIds)
        .deviceId(deviceId)
        .build();

LogSortInput sort = LogSortInput.builder()
        .field(LogSortField.TIMESTAMP)
        .direction(SortDirection.DESC)
        .build();
```

The example illustrates DTO construction only. It does not prescribe whether a consumer should use date fields, timestamp fields, or any particular defaulting policy.

## Dependencies And Integration

```mermaid
flowchart LR
    ServiceCore["openframe-api-service-core"] --> AuditDTO["Api Dto Audit"]
    AuditDTO --> JavaTime["java.time.LocalDate and Instant"]
    AuditDTO --> Collections["java.util.List"]
    AuditDTO --> Lombok["Lombok DTO Annotations"]
    AuditDTO --> Shared["openframe-api-lib: SortDirection"]
    AuditDTO --> SortField["Local LogSortField"]
```

### Compile-Time Dependencies

- Java standard library: `LocalDate`, `Instant`, and `List`.
- Lombok: generated constructors, builder, accessors, and data methods.
- `openframe-api-lib`: shared `SortDirection` enum.
- Local API service type: `LogSortField` enum.

### Runtime Role

At runtime, these classes are value carriers. Their practical behavior is determined by the request binding, data-fetching, mapper, and query-handling components that consume them. The repository's indexed tests reference both DTOs from audit-log data-fetcher and GraphQL-mapper tests, indicating that they participate in the API-facing audit-log request and mapping paths.

## Compatibility And Change Guidance

Api Dto Audit is part of a published Maven artifact and its public DTOs may be consumed by downstream OpenFrame services. Changes should therefore be treated as API-contract changes.

- Adding a nullable filter field is generally additive, but requires matching request-schema and query support.
- Renaming or removing a field can break request binding and generated clients.
- Changing `LocalDate` to `Instant`, or the reverse, changes precision and serialization expectations.
- Adding a `LogSortField` value requires query and validation support; exposing an enum value alone does not make the backend sortable.
- Changing `SortDirection` belongs to the shared API library contract and affects consumers beyond this module.
- Preserve null handling and constructor compatibility when framework deserialization depends on the no-argument constructor.

## Testing Surface

The indexed repository metadata identifies these tests as importing the module's DTOs:

- `openframe-api-service-core/src/test/java/com/openframe/api/datafetcher/LogDataFetcherAuditTest.java`
- `openframe-api-service-core/src/test/java/com/openframe/api/datafetcher/LogDataFetcherTest.java`
- `openframe-api-service-core/src/test/java/com/openframe/api/mapper/GraphQLLogMapperTest.java`

These tests are outside the module's two source files, but they identify the integration points where filter and sort values are exercised. Changes to field names, enum values, or serialization behavior should be reviewed alongside those data-fetcher and mapper tests.

## Source Inventory

- [LogFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogFilterInput.java)
- [LogSortInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogSortInput.java)
- [LogSortField.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogSortField.java)
- [SortDirection.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-lib/src/main/java/com/openframe/api/dto/shared/SortDirection.java)
