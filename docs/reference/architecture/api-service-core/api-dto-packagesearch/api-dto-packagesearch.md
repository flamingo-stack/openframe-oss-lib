# Api Dto Packagesearch

## Purpose

The Api Dto Packagesearch module defines the response models used by the API service when it searches software package catalogs and returns package metadata. It belongs to the `openframe-api-service-core` Maven artifact and provides transport-oriented objects for package details, search-result pagination, and package release versions.

The module is intentionally small. It contains three primary DTOs:

- `PackageDetails` describes one package and its available versions.
- `PackageSearchResult` wraps a collection of search hits and pagination metadata.
- `PackageVersion` describes one package release.

The DTOs use Lombok for generated accessors, constructors, builders, `equals`, `hashCode`, and `toString` methods. They do not perform catalog lookups, matching, authorization, or persistence.

## Module Context

Package search is exposed by the API service through `PackageSearchDataFetcher`. That data fetcher accepts a package manager, search text, and cursor arguments for search operations. It also accepts a package identifier and package type for package-detail operations. The fetcher delegates execution to the package-search service, while the DTOs in this module describe the data returned by that service.

The package-search request path is protected by the `SOFTWARE_VIEW` permission at the data-fetcher boundary. Search ranking and catalog-specific behavior remain outside this DTO module, in the package-search service layer and its package clients.

```mermaid
flowchart LR
    Client["API Client"] --> GraphQL["GraphQL API"]
    GraphQL --> Fetcher["PackageSearchDataFetcher"]
    Fetcher --> Service["Package Search Service"]
    Service --> Catalog["Package Catalog Clients"]
    Service --> Result["PackageSearchResult"]
    Service --> Details["PackageDetails"]
    Details --> Version["PackageVersion"]
```

## Data Model

The module has two response shapes:

1. A search response, represented by `PackageSearchResult`, containing hits, a total count, and a `hasMore` indicator.
2. A detail response, represented by `PackageDetails`, containing package identity, descriptive metadata, installation information, classification, popularity, tags, and version history.

`PackageVersion` is nested inside `PackageDetails` through the `versions` list. Package-manager and package-type values are represented by the resolved data-layer enums `PackageManagerType` and `BrewPackageType`.

```mermaid
classDiagram
    class PackageSearchResult {
        List hits
        Integer total
        boolean hasMore
    }
    class PackageSearchHit {
        Search hit projection
    }
    class PackageDetails {
        String id
        PackageManagerType packageManager
        String name
        String description
        String publisher
        String homepage
        String iconUrl
        String license
        String installCommand
        BrewPackageType packageType
        Integer popularity
        List tags
        List versions
    }
    class PackageVersion {
        String version
        Instant releasedAt
        Boolean prerelease
    }
    class PackageManagerType {
        Package manager classification
    }
    class BrewPackageType {
        Homebrew package classification
    }

    PackageSearchResult --> PackageSearchHit : contains
    PackageDetails --> PackageVersion : contains
    PackageDetails --> PackageManagerType : classifies
    PackageDetails --> BrewPackageType : classifies
```

`PackageSearchHit` is referenced by `PackageSearchResult` but was not part of the supplied core-component code for this module. The symbol is present in the same API DTO package at `openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageSearchHit.java`; its fields should be consulted when documenting the individual search-hit projection.

## Components

### Package Details

Source: [PackageDetails.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageDetails.java)

`PackageDetails` is the full package metadata response. Its fields support package display, installation, filtering, and version inspection:

| Field | Type | Role |
| --- | --- | --- |
| `id` | `String` | Catalog-specific package identifier. |
| `packageManager` | `PackageManagerType` | Identifies the package ecosystem or manager that owns the package. |
| `name` | `String` | Human-readable package name. |
| `description` | `String` | Package description supplied by the catalog. |
| `publisher` | `String` | Package publisher or maintainer. |
| `homepage` | `String` | Package project or vendor homepage. |
| `iconUrl` | `String` | URL for a package icon. |
| `license` | `String` | License information exposed by the catalog. |
| `installCommand` | `String` | Command clients can use to install the package. |
| `packageType` | `BrewPackageType` | Homebrew-specific package classification. |
| `popularity` | `Integer` | Catalog popularity or ranking value. |
| `tags` | `List<String>` | Search or display tags associated with the package. |
| `versions` | `List<PackageVersion>` | Known package releases and their release metadata. |

The class has no validation or normalization logic. Callers and service implementations are responsible for supplying values that are consistent with the selected package manager and package type.

### Package Search Result

Source: [PackageSearchResult.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageSearchResult.java)

`PackageSearchResult` is the envelope for a search operation. It contains:

- `hits`, a list of `PackageSearchHit` projections.
- `total`, the total number of matching records reported by the search implementation.
- `hasMore`, a boolean indicating whether additional results are available beyond the current page.

The class does not calculate totals or determine whether more records exist. Those values are established by the package-search service and its pagination strategy before the result is returned to the API layer.

### Package Version

Source: [PackageVersion.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageVersion.java)

`PackageVersion` represents one release associated with a package:

- `version` stores the catalog version string.
- `releasedAt` stores the release timestamp as a Java `Instant`, making the value timezone-independent at the model level.
- `prerelease` identifies whether the release is a prerelease. It is nullable because the source catalog may omit the classification.

The DTO preserves catalog values and does not compare versions, select the latest version, or filter prereleases.

## Request and Response Flow

The API data-fetcher exposes two operations that consume or produce the package-search models:

1. `searchPackages` builds cursor pagination criteria from GraphQL connection arguments and delegates to the package-search service. The service returns a counted connection of package-search items, which is the search-list projection used by the API.
2. `packageDetails` passes the package manager, package identifier, and package type to the service. The service returns `PackageDetails`, including its nested `PackageVersion` values.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Fetcher as "PackageSearchDataFetcher"
    participant Service as "Package Search Service"
    participant ClientImpl as "Catalog Client"

    Client->>Fetcher: Search package manager and query
    Fetcher->>Fetcher: Build cursor pagination criteria
    Fetcher->>Service: Search with query and pagination
    Service->>ClientImpl: Query catalog
    ClientImpl-->>Service: Matching package items
    Service-->>Fetcher: Counted search connection
    Fetcher-->>Client: Search page and cursor metadata

    Client->>Fetcher: Request package details
    Fetcher->>Service: Find package by manager and identifier
    Service->>ClientImpl: Query package catalog
    ClientImpl-->>Service: Package metadata and versions
    Service-->>Fetcher: PackageDetails
    Fetcher-->>Client: PackageDetails response
```

## Serialization And Construction

All three DTOs use the same construction pattern:

- `@Data` supplies standard bean accessors and value-like utility methods.
- `@Builder` supports explicit object construction in service and test code.
- `@NoArgsConstructor` supports framework-based instantiation.
- `@AllArgsConstructor` supports complete positional construction.

The DTO source does not declare JSON or GraphQL annotations. Serialization and schema exposure are therefore governed by the API service's GraphQL and object-mapping configuration rather than by custom behavior in these classes.

## Boundaries And Responsibilities

| Concern | Responsible Layer | Api Dto Packagesearch Responsibility |
| --- | --- | --- |
| Authorization | API security and data-fetcher annotations | None; the DTOs carry no permission logic. |
| Query parsing | API data-fetcher and connection-argument utilities | None. |
| Catalog access | Package-search service and catalog clients | None. |
| Match ranking | Package-search matching service | None. |
| Pagination calculation | Package-search service and connection model | Stores returned search metadata only. |
| Package representation | DTO classes in this module | Defines the response shape. |
| Version representation | `PackageVersion` | Carries release timestamp and prerelease state. |

This separation keeps the DTOs stable and reusable across API boundaries while allowing package-manager integrations and search ranking to evolve independently.

## Compatibility Considerations

Because these classes are part of the published `com.openframe.oss:openframe-api-service-core` artifact, changes to field names, types, nullability, or enum usage can affect API consumers and downstream services. In particular:

- Removing a `PackageDetails` field can break clients that render package metadata or installation instructions.
- Changing `Integer` or `Boolean` fields to primitives changes null-handling behavior.
- Changing `Instant` serialization affects clients that parse release timestamps.
- Altering `PackageManagerType` or `BrewPackageType` values can break GraphQL queries and generated client models.
- Changing `PackageSearchResult.hasMore` semantics can cause clients to stop or continue pagination incorrectly.

Prefer additive changes and preserve existing serialized names unless a coordinated API migration is planned.

## Related Source Modules

The package-search DTOs are consumed by the API service's package-search data-fetcher and service layer. The module tree identifies those components as `api-datafetchers` and `api-service-packagesearch`. Consult the corresponding module documentation when available for catalog client configuration, ranking behavior, and pagination implementation details.
