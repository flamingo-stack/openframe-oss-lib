# Api Dto Rmm Osupdate

The Api Dto Rmm Osupdate module defines the filter input objects used by the API service when querying operating-system updates and operating-system versions. It is a small boundary module in `openframe-api-service-core`: the DTOs carry client-supplied criteria into the RMM data-fetching and query layers without implementing persistence or filtering themselves.

The module contains two Java input types:

- `OsUpdateFilterInput` — filters operating-system updates by platform, classification, severity, free-text search, and organization scope.
- `OsVersionFilterInput` — filters operating-system versions by organization scope.

Both types are in the `com.openframe.api.dto.rmm.osupdate` package and use Lombok to provide the ordinary data-transfer-object operations required by API binding and downstream service code.

## Role in the API Service

Api Dto Rmm Osupdate sits between an API transport layer and the RMM domain/data layer. API resolvers or data fetchers can receive one of these objects, inspect its optional criteria, and translate them into repository or service queries. The DTOs deliberately contain no query execution, authorization, pagination, or persistence logic.

```mermaid
flowchart LR
    Client["API Client"] --> ApiLayer["API Resolver or Data Fetcher"]
    ApiLayer --> UpdateInput["OsUpdateFilterInput"]
    ApiLayer --> VersionInput["OsVersionFilterInput"]
    UpdateInput --> RmmQuery["RMM Query Layer"]
    VersionInput --> RmmQuery
    RmmQuery --> DomainTypes["RMM OS Update Domain Types"]
    RmmQuery --> Repositories["RMM Repository or Service"]
```

The module is therefore a contract layer rather than a standalone runtime service. Its main responsibilities are to establish the shape of accepted filter data, preserve strongly typed operating-system criteria, and provide JavaBean-style accessors for the API framework and application code.

## Components

### OsUpdateFilterInput

`OsUpdateFilterInput` represents a compound operating-system update filter. Its fields are:

| Field | Type | Purpose |
| --- | --- | --- |
| `platform` | `OsPlatform` | Restricts results to an operating-system platform. |
| `classifications` | `List<OsUpdateClassification>` | Restricts results to one or more update classifications. |
| `severities` | `List<OsUpdateSeverityFilter>` | Restricts results to one or more severity values. |
| `search` | `String` | Carries free-text search criteria. |
| `organizationIds` | `List<String>` | Restricts results to selected organizations. |

The platform and classification fields use domain types from `com.openframe.data.document.rmm.osupdate`, keeping those values constrained to the domain vocabulary rather than representing them as arbitrary strings. Severity is represented by `OsUpdateSeverityFilter`, which is referenced by the DTO as the API-facing severity criterion.

The class is annotated with `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`. Consequently, Lombok supplies accessors, mutators, equality and string methods, a builder, and both no-argument and all-argument construction paths.

```java
OsUpdateFilterInput filter = OsUpdateFilterInput.builder()
    .platform(platform)
    .classifications(classifications)
    .severities(severities)
    .search(searchText)
    .organizationIds(organizationIds)
    .build();
```

The example illustrates construction only. The DTO does not define how an implementation interprets empty lists, blank search text, or a missing platform; those semantics belong to the consuming query or repository layer.

### OsVersionFilterInput

`OsVersionFilterInput` represents the organization scope for operating-system version queries. It contains one field:

| Field | Type | Purpose |
| --- | --- | --- |
| `organizationIds` | `List<String>` | Restricts version results to selected organizations. |

The class includes a comment documenting an important integration constraint: DGS binds input types through a no-argument constructor and setters. The `@NoArgsConstructor` and Lombok-generated setters supplied by `@Data` therefore support framework deserialization, while `@Builder` and `@AllArgsConstructor` support programmatic construction and tests.

```java
OsVersionFilterInput filter = OsVersionFilterInput.builder()
    .organizationIds(organizationIds)
    .build();
```

As with `OsUpdateFilterInput`, this type carries criteria only. It does not validate organization identifiers or decide whether an absent list means all organizations, no organizations, or a caller-specific default.

## Data Binding and Construction

Both DTOs provide two complementary construction paths:

1. **Framework binding** — the API framework can instantiate the type with its no-argument constructor and populate fields through setters.
2. **Application construction** — Java code can use the all-argument constructor or the generated builder when composing a request internally.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Binding as "API Binding"
    participant Input as "DTO Input Object"
    participant Query as "RMM Query Layer"

    Client->>Binding: Submit filter arguments
    Binding->>Input: Construct with no-args constructor
    Binding->>Input: Populate fields through setters
    Binding->>Query: Pass populated filter
    Query->>Input: Read criteria through getters
    Query-->>Binding: Return filtered result
    Binding-->>Client: Return API response
```

The DTOs do not normalize values, remove duplicates, enforce organization access, or convert lists into repository-specific predicates. Those behaviors should remain in the API, service, authorization, or data layers that consume the inputs.

## Filtering Semantics

The field shapes indicate the supported dimensions of filtering, but the DTOs themselves do not prescribe execution semantics:

- A `null` field means that no value was supplied for that criterion.
- A list may contain zero or more values; handling of an empty list is defined by the consumer.
- `search` is an opaque string at this boundary. Tokenization, case sensitivity, matching fields, and escaping are query-layer concerns.
- `organizationIds` provides explicit tenant or organization scoping data. Authorization must still be enforced by the consuming service; possession of an identifier in an input object is not proof of access.
- `OsPlatform`, `OsUpdateClassification`, and `OsUpdateSeverityFilter` preserve typed criteria at the boundary, but the consuming layer remains responsible for mapping them to storage predicates.

This separation keeps the input contract stable while allowing repository implementations and query strategies to evolve independently.

## Relationship to RMM API Components

The surrounding API service includes RMM data fetchers for commands, device operating-system information, operating-system updates, operating-system update policies, and operating-system versions. Api Dto Rmm Osupdate supplies the filter objects relevant to the update and version portions of that surface:

```mermaid
flowchart TD
    UpdateFetcher["OS Update Data Fetcher"] --> UpdateFilter["OsUpdateFilterInput"]
    VersionFetcher["OS Version Data Fetcher"] --> VersionFilter["OsVersionFilterInput"]
    UpdateFilter --> UpdateCriteria["Platform, Classification, Severity, Search, Organizations"]
    VersionFilter --> VersionCriteria["Organizations"]
    UpdateCriteria --> UpdateQuery["Update Query or Repository"]
    VersionCriteria --> VersionQuery["Version Query or Repository"]
```

The relationship is intentionally directional: fetchers or resolvers consume the DTOs, and the DTOs do not call fetchers. This makes the input types reusable across transport entry points that accept the same criteria.

## Validation and Security Considerations

No validation annotations or authorization checks are declared in either class. Consumers should therefore determine and enforce:

- whether a platform, classification, or severity combination is valid;
- whether the search string meets length and character constraints;
- whether organization identifiers are well formed;
- whether the caller is authorized to query every requested organization; and
- how missing and empty values should affect query scope.

In particular, organization filtering should be applied together with the caller's effective tenant and permission context. Treating `organizationIds` as an authorization mechanism would allow a client-controlled input to expand its visibility.

## Extension Guidance

When adding a new criterion, prefer extending the appropriate DTO only when the criterion is part of the public API input contract. Keep the following boundaries intact:

- Use domain enums or value types when the criterion has a bounded domain vocabulary.
- Preserve a no-argument constructor and setter-based binding compatibility.
- Keep query translation and validation outside the DTO.
- Consider whether the same criterion applies to update queries, version queries, or both before choosing the input type.
- Check downstream API consumers before renaming fields or changing their types, because these DTOs are part of the published API service library surface.

## Summary

Api Dto Rmm Osupdate is a focused DTO boundary for RMM operating-system update and version filters. `OsUpdateFilterInput` captures rich update criteria, while `OsVersionFilterInput` supplies organization scoping for version queries. Lombok-generated constructors, accessors, mutators, and builders support both DGS-style input binding and internal Java composition. Query interpretation, validation, authorization, and persistence remain responsibilities of the consuming API and data layers.
