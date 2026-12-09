# Api Dto Rmm Osupdate

The Api Dto Rmm Osupdate module defines the API input models used to filter operating-system update and operating-system version data. It belongs to the API service DTO layer and provides typed request boundaries for remote-management workflows.

The module contains two independent filter models:

- `OsUpdateFilterInput` combines platform, classification, severity, text-search, and organization constraints.
- `OsVersionFilterInput` scopes operating-system version queries to one or more organizations.

These classes are data-transfer objects rather than service implementations. They do not query a repository, validate business policy, publish events, or transform results.

## Module Location

The source package is `com.openframe.api.dto.rmm.osupdate` in the API service core artifact. The module is part of the API service DTO area, alongside other request and filter models.

```mermaid
flowchart TD
    Consumer["API Consumer"] --> ApiBinding["API Input Binding"]
    ApiBinding --> UpdateFilter["OsUpdateFilterInput"]
    ApiBinding --> VersionFilter["OsVersionFilterInput"]
    UpdateFilter --> UpdateQuery["OS Update Query"]
    VersionFilter --> VersionQuery["OS Version Query"]
    UpdateQuery --> RmmData["RMM Data Layer"]
    VersionQuery --> RmmData
```

The diagram shows the documented boundary only. The supplied components do not identify the controllers, data fetchers, services, or repositories that consume these inputs, so those downstream elements are represented as architectural roles rather than named implementations.

## Architecture Overview

Api Dto Rmm Osupdate is a deliberately small boundary module:

1. An API request supplies filter values.
2. The API binding layer constructs one of the DTOs.
3. A downstream API component can read the DTO through generated getters.
4. Query or service logic applies the values to an operating-system update or version lookup.

```mermaid
flowchart LR
    Request["API Request"] --> Binding["Request Binding"]
    Binding --> UpdateInput["OsUpdateFilterInput"]
    Binding --> VersionInput["OsVersionFilterInput"]
    UpdateInput --> UpdateService["Update Lookup Logic"]
    VersionInput --> VersionService["Version Lookup Logic"]
    UpdateService --> DataSources["RMM Data Sources"]
    VersionService --> DataSources
```

The DTOs contain no explicit methods in the supplied source. Their behavior is provided by Lombok annotations and Java's generated accessors, constructors, and builder methods.

## Components

### OsUpdateFilterInput

`OsUpdateFilterInput` represents the filter criteria for operating-system update searches.

Source: [OsUpdateFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/rmm/osupdate/OsUpdateFilterInput.java)

| Field | Type | Purpose |
| --- | --- | --- |
| `platform` | `OsPlatform` | Restricts results to an operating-system platform. |
| `classifications` | `List<OsUpdateClassification>` | Restricts results to one or more update classifications. |
| `severities` | `List<OsUpdateSeverityFilter>` | Restricts results by one or more severity filters. |
| `search` | `String` | Carries free-text search criteria. |
| `organizationIds` | `List<String>` | Restricts results to selected organizations. |

The source imports `OsPlatform` and `OsUpdateClassification` from the RMM operating-system update data-document package. `OsUpdateSeverityFilter` is referenced by the DTO but its definition is not included in the supplied module components; consumers should use the enum or type exposed by the compiled API service artifact.

#### Generated API

The annotations on the class provide the following generated capabilities:

- `@Data` generates getters, setters, equality, hash-code, and string representation methods.
- `@Builder` provides a builder for assembling an instance fluently.
- `@NoArgsConstructor` provides a no-argument constructor for framework binding.
- `@AllArgsConstructor` provides a constructor accepting every declared field.

The class is mutable by design because API binding can instantiate it and populate fields through setters.

### OsVersionFilterInput

`OsVersionFilterInput` represents organization scoping for operating-system version queries.

Source: [OsVersionFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/rmm/osupdate/OsVersionFilterInput.java)

| Field | Type | Purpose |
| --- | --- | --- |
| `organizationIds` | `List<String>` | Restricts the version query to selected organizations. |

The class includes an explicit source comment stating that DGS binds input types through a no-argument constructor and setters. Its Lombok annotations therefore support both framework binding and programmatic construction through a builder or all-arguments constructor.

## Data Flow

The two inputs serve related but distinct query paths. Update filtering supports detailed criteria, while version filtering currently carries only organization scope.

```mermaid
sequenceDiagram
    participant Client as API Consumer
    participant Binding as API Binding
    participant Update as Update Query Path
    participant Version as Version Query Path
    participant Data as RMM Data Layer
    Client->>Binding: Submit update or version filter
    alt Update filter
        Binding->>Update: Bind OsUpdateFilterInput
        Update->>Data: Apply platform, classification, severity, search, and organization criteria
        Data-->>Update: Matching update data
        Update-->>Client: Update response
    else Version filter
        Binding->>Version: Bind OsVersionFilterInput
        Version->>Data: Apply organization criteria
        Data-->>Version: Matching version data
        Version-->>Client: Version response
    end
```

The exact response types and query names are outside the supplied module components and are intentionally not inferred here.

## Object Construction

Framework binding can use the no-argument constructor followed by setters. Application code can use the generated builder when it needs to construct a filter explicitly.

```java
OsUpdateFilterInput updateFilter = OsUpdateFilterInput.builder()
        .platform(platform)
        .classifications(classifications)
        .severities(severities)
        .search(searchText)
        .organizationIds(organizationIds)
        .build();

OsVersionFilterInput versionFilter = OsVersionFilterInput.builder()
        .organizationIds(organizationIds)
        .build();
```

The example shows the generated Lombok API. The concrete values for `platform`, `classifications`, and `severities` depend on the data-document and severity types available to the consuming application.

## Filtering Semantics

The DTOs define available criteria, but the supplied code does not define how criteria are combined or normalized. In particular, it does not establish:

- Whether multiple classifications or severities are combined with an `AND` or `OR` relationship.
- Whether an empty list means no restriction or matches nothing.
- Whether `search` is case-sensitive, tokenized, or matched against a specific field.
- Whether organization identifiers are required, tenant-scoped, or optional.
- Whether a null platform is treated differently from an omitted platform.

Those semantics belong to the consuming API service or data-access implementation. Callers should consult the relevant query contract before relying on edge-case behavior.

## Component Interaction

```mermaid
classDiagram
    class OsUpdateFilterInput {
        +OsPlatform platform
        +List classifications
        +List severities
        +String search
        +List organizationIds
    }
    class OsVersionFilterInput {
        +List organizationIds
    }
    class OsPlatform
    class OsUpdateClassification
    class OsUpdateSeverityFilter
    OsUpdateFilterInput --> OsPlatform : selects
    OsUpdateFilterInput --> OsUpdateClassification : filters by
    OsUpdateFilterInput --> OsUpdateSeverityFilter : filters by
```

`OsVersionFilterInput` has no relationship to the imported update classification, platform, or severity types in the supplied source. Its only declared dependency is `java.util.List`.

## Integration Considerations

### API Binding

Both DTOs expose a no-argument constructor and setters through Lombok. This is important for frameworks that create an input object first and populate it from request fields. The DTOs should remain compatible with that binding model when fields are added or changed.

### Nullability and Empty Collections

No validation annotations or default values are declared. A missing field can therefore remain `null`, and an explicitly supplied empty collection remains an empty collection. Consumers must define and enforce any required-field or normalization rules.

### Compatibility

The field names and Java types form part of the API input contract. Renaming a field, changing its type, or replacing an enum with another type can affect generated schemas and downstream callers. Changes should be coordinated with the API binding and query implementations that consume these models.

## Scope and Limitations

The supplied module contains two DTO classes and no controllers, data fetchers, services, repositories, tests, or response models. Consequently, this documentation describes the input contract and generated object behavior, but does not claim a specific endpoint, GraphQL field, persistence query, authorization rule, or response shape.

For implementation details beyond these input objects, consult the API service components that bind or consume `OsUpdateFilterInput` and `OsVersionFilterInput` in the version of the API service artifact used by the application.
