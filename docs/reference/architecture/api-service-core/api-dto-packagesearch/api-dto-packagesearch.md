# Api Dto Packagesearch

The Api Dto Packagesearch module defines the API-facing data transfer objects used by OpenFrame's package discovery flow. It is part of the `openframe-api-service-core` Maven artifact and provides the response shapes for package search results, package details, and package version history.

The module is intentionally small: three Lombok-backed Java DTOs model the public data contract, while the adjacent package-search service layer populates those DTOs from Homebrew, Chocolatey, and winget catalogs.

## Purpose And Scope

The Api Dto Packagesearch module provides:

- A complete package description for package-detail queries.
- A paged search envelope containing result hits, an optional total, and a continuation flag.
- A normalized package-version representation shared by all supported package managers.
- A stable boundary between package-manager-specific catalog clients and GraphQL/API consumers.

The module does not perform searching, catalog access, ranking, decompression, caching, or pagination. Those responsibilities belong to the package-search data fetcher and service clients in `openframe-api-service-core`.

## Module Architecture

```mermaid
flowchart LR
    Client["API Consumer"] --> Fetcher["PackageSearchDataFetcher"]
    Fetcher --> Service["PackageSearchService"]
    Service --> Clients["Package Manager Clients"]
    Clients --> Details["PackageDetails"]
    Clients --> Result["PackageSearchResult"]
    Details --> Version["PackageVersion"]
    Result --> Hit["PackageSearchHit"]
    Hit --> Item["PackageSearchItem"]
    Clients --> Sources["Brew, Choco, and Winget Sources"]
```

The DTOs sit at the output side of the flow:

1. `PackageSearchDataFetcher` accepts package-manager and pagination arguments for `searchPackages`, or package identity arguments for `packageDetails`.
2. `PackageSearchService` selects the package-manager implementation.
3. The selected client normalizes source-specific records into API DTOs.
4. `PackageSearchResult` carries search-page metadata and `PackageSearchHit` values.
5. `PackageDetails` carries the expanded package record and its `PackageVersion` values.

## Data Model

```mermaid
classDiagram
    class PackageSearchResult {
        List~PackageSearchHit~ hits
        Integer total
        boolean hasMore
    }
    class PackageSearchHit {
        PackageSearchItem item
        String cursor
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
        List~String~ tags
        List~PackageVersion~ versions
    }
    class PackageVersion {
        String version
        Instant releasedAt
        Boolean prerelease
    }
    PackageSearchResult --> PackageSearchHit
    PackageDetails --> PackageVersion
```

`PackageSearchHit` and `PackageSearchItem` are adjacent package-search API types used by the broader service layer. They are not defined in the three core files of this module, but `PackageSearchResult` exposes them through its `hits` field.

## Package Details

`PackageDetails` is the expanded representation returned by the package-detail operation. It contains catalog metadata plus installation and version information.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `String` | Package-manager-specific identifier. |
| `packageManager` | `PackageManagerType` | Source manager: `BREW`, `CHOCO`, or `WINGET`. |
| `name` | `String` | Display name, with source-specific fallback behavior. |
| `description` | `String` | Long-form or summarized package description. |
| `publisher` | `String` | Publisher when supplied by the catalog. |
| `homepage` | `String` | Project or package homepage. |
| `iconUrl` | `String` | Optional package icon URL. |
| `license` | `String` | License text or identifier when available. |
| `installCommand` | `String` | Command suitable for installing the selected package. |
| `packageType` | `BrewPackageType` | Homebrew subtype, either `FORMULA` or `CASK`; generally not applicable to other managers. |
| `popularity` | `Integer` | Source popularity metric, such as download count, when available. |
| `tags` | `List<String>` | Catalog tags normalized to a list. |
| `versions` | `List<PackageVersion>` | Known package versions, ordered according to the source client. |

All fields are nullable by Java type unless the producing client or API schema applies additional validation. The class has generated getters, setters, `equals`, `hashCode`, and `toString` methods through Lombok `@Data`, as well as builder, no-argument constructor, and all-argument constructor support.

### Manager-Specific Population

- **Homebrew:** Reads from the package catalog repository, includes the Homebrew package subtype, generates either `brew install <id>` or `brew install --cask <id>`, and currently exposes the catalog version as the known version.
- **Chocolatey:** Reads the community feed, includes project and icon metadata, converts download count to `popularity`, creates a `choco install <id>` command, and can return published version timestamps and prerelease flags.
- **winget:** Reads catalog data and CDN manifests, creates `winget install -e --id <id>`, and enriches details with publisher, license, icon, tags, and manifest-derived versions.

## Package Search Result

`PackageSearchResult` is the normalized search-page envelope. It contains:

- `hits`: a list of `PackageSearchHit` objects. Each hit contains a package-search item and a cursor used by connection pagination.
- `total`: the known number of matching records. Repository-backed Homebrew and winget searches populate this value; Chocolatey may leave it `null` because the remote feed is probed with one extra record instead of issuing a separate count request.
- `hasMore`: whether another page can be requested.

The result is constructed with Lombok `@Builder` and supports no-argument and all-argument construction. The primitive `boolean` type means `hasMore` defaults to `false` when an instance is created without explicitly setting it.

## Package Version

`PackageVersion` provides a common version-history shape:

| Field | Type | Meaning |
| --- | --- | --- |
| `version` | `String` | Version value preserved as source text. |
| `releasedAt` | `Instant` | Release timestamp when the source provides one. |
| `prerelease` | `Boolean` | Whether the version is marked prerelease. |

Chocolatey can populate all three fields from feed data. Homebrew and winget may provide only `version` when their catalog or manifest does not expose release metadata. The use of `Instant` keeps timestamps timezone-aware and suitable for serialization at the API boundary.

## Query And Detail Flow

```mermaid
sequenceDiagram
    participant Consumer as "API Consumer"
    participant Fetcher as "PackageSearchDataFetcher"
    participant Service as "PackageSearchService"
    participant Client as "Selected Package Client"
    participant Dto as "Api Dto Packagesearch"

    Consumer->>Fetcher: searchPackages(manager, search, cursor arguments)
    Fetcher->>Service: search(manager, query, pagination criteria)
    Service->>Client: Search source catalog
    Client->>Dto: Build PackageSearchResult
    Dto-->>Consumer: Hits, total, and hasMore
    Consumer->>Fetcher: packageDetails(manager, packageId, packageType)
    Fetcher->>Service: findPackage(manager, packageId, packageType)
    Service->>Client: Load and normalize package details
    Client->>Dto: Build PackageDetails and PackageVersion values
    Dto-->>Consumer: Expanded package response
```

## Pagination Contract

The data fetcher translates GraphQL connection arguments into `ConnectionArgs` and then into `CursorPaginationCriteria`. The DTO layer preserves the resulting cursor at each `PackageSearchHit` and exposes the continuation state through `hasMore`.

Cursor behavior differs by source:

- Homebrew and winget use cursors supplied by the package catalog repository.
- Chocolatey represents a cursor as the zero-based source index. Invalid or tampered cursors restart from the beginning, and the client requests one additional row to determine `hasMore`.

Consumers should treat cursors as opaque values. They should pass them back through the connection arguments rather than interpreting or constructing them.

## Search Normalization And Ordering

The DTOs do not rank results themselves. Ranking occurs before `PackageSearchResult` is built:

- Homebrew orders catalog results by popularity.
- winget orders results by name because the catalog does not publish install counts.
- Chocolatey ranks the fetched page with `PackageMatcher`, favoring exact, prefix, and contains matches across package identifiers and names, followed by alias and description matches. Download count and identifier provide deterministic tie-breakers.

This separation keeps the DTO contract independent of the source-specific search strategy.

## Configuration And Source Resilience

The adjacent service clients are configured under the `openframe.package-search` prefix:

| Setting Group | Default Base URL | Default Timeout | Default Detail Cache TTL |
| --- | --- | --- | --- |
| `choco` | `https://community.chocolatey.org/api/v2` | 15 seconds | 30 minutes |
| `winget` | `https://cdn.winget.microsoft.com` | 30 seconds | 30 minutes |

The Homebrew client uses the internal package catalog repository. Chocolatey and winget translate remote request, parsing, or malformed-source failures into package-source-unavailable errors rather than exposing parser implementation details through the DTO layer. Detail caching is implemented by those clients, not by `PackageDetails` itself.

## Serialization And Construction Characteristics

Each DTO uses the following Lombok annotations:

- `@Data` generates ordinary Java bean accessors and value methods.
- `@Builder` supports explicit field-by-field construction by service clients.
- `@NoArgsConstructor` supports framework deserialization.
- `@AllArgsConstructor` supports direct complete construction in tests or adapters.

The classes contain no validation annotations, custom serializers, or business methods. Any required-field checks, enum validation, authorization, and source error handling must remain in the API and service layers.

## Operational Considerations

- Preserve `PackageManagerType` values because they select the backing client and also describe the normalized response source.
- Treat `total` as nullable. A missing total is a source limitation, not necessarily an empty result set.
- Treat `hasMore` as authoritative for requesting another page and keep cursors opaque.
- Do not assume every manager supplies publisher, license, icon, tags, popularity, release timestamps, or prerelease metadata.
- Do not use `packageType` to distinguish non-Homebrew packages; it is specifically modeled for Homebrew formula and cask selection.
- Keep version strings as strings. The winget client deliberately avoids numeric parsing so values such as versions containing leading zeros or multiple numeric segments are not altered.

## Component Inventory

| Component | Responsibility |
| --- | --- |
| `PackageDetails` | Expanded package metadata, installation command, and version list. |
| `PackageSearchResult` | Search-page envelope with hits, optional total, and continuation state. |
| `PackageVersion` | Source-neutral version and release metadata. |
| `PackageSearchDataFetcher` | GraphQL entry point that requests search and detail operations and delegates to the service layer. |
| `BrewPackageClient` | Catalog-backed Homebrew search and detail normalization. |
| `ChocoPackageClient` | Chocolatey feed access, ranking, parsing, caching, and DTO normalization. |
| `WingetPackageClient` | winget catalog and CDN manifest access, decompression, caching, and DTO normalization. |
| `PackageMatcher` | Relevance scoring used by Chocolatey search. |
| `PackageSearchProperties` | Configurable Chocolatey and winget endpoints, timeouts, and cache lifetimes. |

## Related Module Context

The Api Dto Packagesearch module belongs to the `api-service-core` portion of the OpenFrame OSS Library. It collaborates most directly with the adjacent package-search data fetcher and package-search service components in that artifact. The repository publishes the service-core library as the Maven artifact `com.openframe.oss:openframe-api-service-core` at version `7.3.41`; consuming applications should use the version aligned with their OpenFrame release.
