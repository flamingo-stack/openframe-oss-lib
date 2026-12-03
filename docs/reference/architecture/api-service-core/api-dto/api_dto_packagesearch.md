# Api Dto Packagesearch

The Api Dto Packagesearch module defines the Java data-transfer objects used by OpenFrame's package-search API. It models package metadata, version history, and paginated search responses without implementing search, persistence, or package-manager integration itself.

The module contains three DTOs in the `com.openframe.api.dto.packagesearch` package:

- `PackageDetails` describes a package and its available versions.
- `PackageVersion` describes one released or prerelease version.
- `PackageSearchResult` wraps search hits, the total result count, and pagination state.

The DTOs use Lombok for generated accessors, constructors, equality methods, and builders. They are part of the `openframe-api-service-core` Maven artifact, published as `com.openframe.oss:openframe-api-service-core` version `7.3.41`.

## Module Position

Api Dto Packagesearch is a transport-model layer inside the API service core. Package-search services and package-manager clients produce or consume these objects, while package document types supply the package-manager and package-type enumerations.

```mermaid
flowchart LR
    PackageClients["Package Manager Clients"] --> PackageService["Package Search Services"]
    PackageService --> SearchResult["Package Search Result"]
    PackageService --> PackageDetails["Package Details"]
    PackageDetails --> PackageVersion["Package Version"]
    PackageDetails --> PackageEnums["Package Search Enums"]
    SearchResult --> SearchHit["Package Search Hit"]
    PackageEnums --> DataDocuments["Data Document Package Types"]
```

The package-manager clients currently associated with `PackageSearchHit` are the Brew, Choco, and Winget clients. The DTO layer keeps those integrations decoupled from the representation returned to API callers.

## Architecture Overview

The module has a small, deliberately passive architecture:

1. A package-search service gathers results from one or more package-manager clients.
2. A result is represented by `PackageSearchResult`, which carries hit records and pagination metadata.
3. Each hit refers to a `PackageSearchItem` and a cursor through `PackageSearchHit`.
4. Detailed package views use `PackageDetails`, including package identity, installation metadata, categorization, popularity, tags, and versions.
5. Version history is represented as a list of `PackageVersion` objects.

```mermaid
flowchart TD
    Request["Package Search Request"] --> Service["Package Search Service"]
    Service --> Clients["Brew, Choco, and Winget Clients"]
    Clients --> Hits["Package Search Hits"]
    Hits --> Result["Package Search Result"]
    Service --> Details["Package Details"]
    Details --> Versions["Package Versions"]
    Result --> ApiResponse["API Response"]
    Details --> ApiResponse
```

The DTOs do not contain validation annotations, search algorithms, pagination calculations, persistence operations, or HTTP endpoint declarations. Those responsibilities remain with the surrounding API service components.

## Data Model

### Package Details

`PackageDetails` is the comprehensive package representation. Its fields are:

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `String` | Package identifier. |
| `packageManager` | `PackageManagerType` | Package ecosystem or client family: Brew, Choco, or Winget. |
| `name` | `String` | Display or package name. |
| `description` | `String` | Human-readable package description. |
| `publisher` | `String` | Package publisher or maintainer. |
| `homepage` | `String` | Package home page. |
| `iconUrl` | `String` | URL for package artwork or an icon. |
| `license` | `String` | License identifier or display value. |
| `installCommand` | `String` | Command used to install the package. |
| `packageType` | `BrewPackageType` | Brew-specific package classification: formula or cask. |
| `popularity` | `Integer` | Popularity or ranking value. |
| `tags` | `List<String>` | Search or classification tags. |
| `versions` | `List<PackageVersion>` | Known package versions and release metadata. |

`packageManager` is backed by `PackageManagerType` from the data-document package. That enum associates `BREW`, `CHOCO`, and `WINGET` with their corresponding bootstrap script codes. `packageType` is backed by `BrewPackageType`, whose values are `FORMULA` and `CASK`.

Source: [`PackageDetails.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageDetails.java)

### Package Version

`PackageVersion` represents one version entry:

| Field | Type | Purpose |
| --- | --- | --- |
| `version` | `String` | Version identifier supplied by the package manager. |
| `releasedAt` | `Instant` | Release timestamp. |
| `prerelease` | `Boolean` | Indicates whether the version is a prerelease. |

`Instant` keeps release times independent of a local time zone and is suitable for serializing an absolute timestamp at the API boundary.

Source: [`PackageVersion.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageVersion.java)

### Package Search Result

`PackageSearchResult` is the collection-level response model:

| Field | Type | Purpose |
| --- | --- | --- |
| `hits` | `List<PackageSearchHit>` | Matching search records. Each hit contains a `PackageSearchItem` and a cursor. |
| `total` | `Integer` | Total number of matching records reported by the search implementation. |
| `hasMore` | `boolean` | Indicates whether another page of results is available. |

The cursor is held by `PackageSearchHit`, rather than by `PackageSearchResult`. This allows each result record to retain the continuation value associated with its source or ranking operation.

Source: [`PackageSearchResult.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/packagesearch/PackageSearchResult.java)

## Component Relationships

```mermaid
classDiagram
    class PackageSearchResult {
        +List~PackageSearchHit~ hits
        +Integer total
        +boolean hasMore
    }
    class PackageSearchHit {
        +PackageSearchItem item
        +String cursor
    }
    class PackageDetails {
        +String id
        +PackageManagerType packageManager
        +String name
        +String description
        +String publisher
        +String homepage
        +String iconUrl
        +String license
        +String installCommand
        +BrewPackageType packageType
        +Integer popularity
        +List~String~ tags
        +List~PackageVersion~ versions
    }
    class PackageVersion {
        +String version
        +Instant releasedAt
        +Boolean prerelease
    }
    class PackageManagerType {
        <<enumeration>>
        BREW
        CHOCO
        WINGET
    }
    class BrewPackageType {
        <<enumeration>>
        FORMULA
        CASK
    }
    PackageSearchResult "1" o-- "many" PackageSearchHit
    PackageDetails "1" o-- "many" PackageVersion
    PackageDetails --> PackageManagerType
    PackageDetails --> BrewPackageType
    PackageSearchHit --> PackageSearchItem
```

`PackageSearchItem` is referenced by the supplied `PackageSearchHit` type but is not defined in this module's core components. Its fields should therefore be documented with the package-search service or item-model documentation rather than inferred here.

## Request And Response Flow

The DTOs participate in two related flows: a search-list flow and a package-detail flow.

```mermaid
sequenceDiagram
    participant Caller as API Caller
    participant Service as Package Search Service
    participant Client as Package Manager Client
    participant Mapper as DTO Mapping

    Caller->>Service: Submit package search
    Service->>Client: Query package manager
    Client-->>Service: Return package records
    Service->>Mapper: Build search hits and pagination metadata
    Mapper-->>Service: PackageSearchResult
    Service-->>Caller: Return search response
    Caller->>Service: Request package details
    Service->>Client: Resolve package metadata and versions
    Client-->>Service: Return package details
    Service->>Mapper: Build PackageDetails and PackageVersion records
    Mapper-->>Service: PackageDetails
    Service-->>Caller: Return detail response
```

The DTOs are mutable Java beans by design. Lombok's `@Data` generates getters, setters, `equals`, `hashCode`, and `toString`; `@Builder` supplies fluent construction; and the no-argument and all-argument constructors support serialization frameworks and direct mapping.

## Serialization And Construction

All three classes use the same construction pattern:

- `@NoArgsConstructor` provides a default constructor for serializers and binders.
- `@AllArgsConstructor` provides positional construction for internal mapping code.
- `@Builder` supports readable field-based construction.
- `@Data` provides standard bean accessors and value-like utility methods.

A representative builder usage pattern is:

```java
PackageVersion version = PackageVersion.builder()
    .version("1.2.3")
    .releasedAt(releaseTime)
    .prerelease(false)
    .build();
```

The DTO declarations do not impose non-null constraints or defaults. Callers and serializers should therefore preserve the distinction between an absent nullable value and an empty collection where the API contract requires that distinction.

## Integration Boundaries

### Package Search Services

The package-search service layer is responsible for querying package sources and assembling these DTOs. The service layer also determines how `total`, `hasMore`, and cursors are calculated. Api Dto Packagesearch only carries those values.

### Package Manager Clients

Brew, Choco, and Winget clients use `PackageSearchHit` while returning search data. This module does not encode client-specific HTTP behavior, ranking, filtering, or retry behavior.

### Data Document Types

`PackageDetails` imports `PackageManagerType` and `BrewPackageType` from the data-document package. Those enums provide the controlled vocabulary for package-manager identity and Brew package classification.

Source: [`PackageManagerType.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-common/src/main/java/com/openframe/data/document/packagesearch/PackageManagerType.java) and [`BrewPackageType.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-common/src/main/java/com/openframe/data/document/packagesearch/BrewPackageType.java)

## Design Considerations

- **Transport-focused:** The classes contain fields only; behavior belongs to the API service and package-search client layers.
- **Pagination-ready:** `PackageSearchResult` exposes both a total count and a continuation indicator, while `PackageSearchHit` carries the cursor associated with a hit.
- **Version-aware:** `PackageDetails` can return multiple versions, including prereleases and absolute release timestamps.
- **Cross-platform package identity:** `PackageManagerType` distinguishes Brew, Choco, and Winget records in one API model.
- **Brew-specific metadata:** `BrewPackageType` allows formula and cask information without introducing a second package-details model.
- **Serialization-friendly:** Lombok-generated constructors and bean methods support common Java serialization and mapping mechanisms.

## Maintenance Guidance

When extending Api Dto Packagesearch:

1. Keep field names aligned with the API serialization contract.
2. Consider backward-compatible additions before changing or removing existing fields.
3. Use `Instant` for new absolute timestamps rather than local date-time types.
4. Update the producing service and its tests when changing pagination, cursor, or hit semantics.
5. Keep package-manager-specific behavior in the client or service layer instead of adding it to DTOs.
6. Verify consumers of the published `openframe-api-service-core` artifact before renaming public DTOs or enum values.
