# Api Service Packagesearch

The Api Service Packagesearch module provides a common package-search abstraction for the API service across Homebrew, Chocolatey, and winget. It normalizes catalog search results and package details into API DTOs while preserving package-manager-specific installation commands, metadata, versions, and availability errors.

The module is part of the `api-service-core` area of the OpenFrame OSS Library. It is implemented as Spring services and is consumed by the API data-fetching layer, including the `PackageSearchDataFetcher` listed in the module tree.

## Responsibilities

The Api Service Packagesearch module is responsible for:

- Selecting a package-manager-specific client through the `PackageManagerClient` contract.
- Searching package catalogs with cursor-based pagination.
- Translating catalog records or remote feed records into `PackageSearchItem`, `PackageSearchHit`, and `PackageSearchResult` DTOs.
- Loading detailed package metadata and available versions.
- Generating executable installation commands for each supported package manager.
- Applying package-manager-specific ordering and relevance behavior.
- Caching expensive Chocolatey and winget detail lookups.
- Converting remote-source failures and malformed catalog payloads into `PackageSourceUnavailableException`.
- Returning `PackageNotFoundException` when a requested package cannot be resolved.

## Module Structure

The module contains six core implementation components:

| Component | Responsibility |
| --- | --- |
| `BrewPackageClient` | Searches the internal package catalog for Homebrew formulas and casks and builds package details from catalog entries. |
| `ChocoPackageClient` | Queries the Chocolatey OData community feed, ranks results, parses versions, and caches details. |
| `WingetPackageClient` | Searches the internal winget catalog and retrieves detailed metadata and versions from the winget CDN. |
| `PackageSearchProperties` | Binds Chocolatey and winget endpoint, timeout, and cache settings from application configuration. |
| `PackageMatcher` | Assigns deterministic relevance scores to package IDs, names, aliases, and descriptions. |
| `Mszip` | Decompresses the MSZIP-framed `versionData.mszyml` payload used by the winget catalog. |

```mermaid
flowchart TD
    ApiFetcher["Package Search Data Fetcher"] --> ClientContract["Package Manager Client"]
    ClientContract --> BrewClient["Brew Package Client"]
    ClientContract --> ChocoClient["Choco Package Client"]
    ClientContract --> WingetClient["Winget Package Client"]
    BrewClient --> CatalogRepository["Package Catalog Repository"]
    WingetClient --> CatalogRepository
    ChocoClient --> ChocolateyFeed["Chocolatey Community Feed"]
    WingetClient --> WingetCdn["Winget CDN"]
    WingetCdn --> MszipDecoder["MSZIP Decoder"]
    MszipDecoder --> VersionParser["Version Data Parser"]
    ClientContract --> SearchDtos["Search And Detail DTOs"]
```

## Common Client Contract

Each package client exposes two operations through the shared `PackageManagerClient` abstraction:

- `getPackageManagerType()` identifies the implementation as `BREW`, `CHOCO`, or `WINGET`.
- `search(String query, String afterCursor, int limit)` returns a paginated `PackageSearchResult`.
- `findPackage(String packageId, BrewPackageType packageType)` returns `PackageDetails`.

The details method accepts `BrewPackageType` because Homebrew distinguishes formulas from casks. The Chocolatey and winget implementations do not use that value to select a record. Homebrew uses it to control lookup behavior, while winget and Chocolatey resolve packages by package ID.

Search results contain package hits and cursors. The client implementations hide differences between repository cursors, numeric Chocolatey offsets, and package-manager-specific ordering from callers.

## Search Flow

```mermaid
sequenceDiagram
    participant Fetcher as Package Search Data Fetcher
    participant Client as Package Manager Client
    participant Source as Catalog Or Remote Source
    participant Mapper as DTO Mapper

    Fetcher->>Client: search(query, afterCursor, limit)
    Client->>Source: Request page using manager-specific pagination
    Source-->>Client: Catalog entries or feed entries
    Client->>Mapper: Convert entries to search items and hits
    Mapper-->>Client: PackageSearchResult
    Client-->>Fetcher: Result with cursors and hasMore
```

The three implementations use different search strategies:

### Homebrew Search

`BrewPackageClient` delegates to `PackageCatalogRepository.searchByName` with:

- Package manager: `BREW`.
- Ordering: `MOST_POPULAR_FIRST`.
- The caller's query, cursor, and limit.

Each `PackageCatalogHit` is mapped to a `PackageSearchHit`. The mapped item includes the catalog ID, name, description, current version, homepage, generated install command, package type, popularity, and package manager.

The total is taken from the catalog page, and `hasMore` is propagated from the repository page.

### Chocolatey Search

`ChocoPackageClient` searches the Chocolatey community OData feed:

1. Trims the query.
2. Converts the cursor to a zero-based `$skip` offset. A missing, malformed, or tampered cursor starts at offset zero.
3. Requests `limit + 1` records so that `hasMore` can be determined without a second count request.
4. Filters to latest versions, excludes prereleases, and requests the feed's newest published records.
5. Parses the XML response through `ChocoFeedParser`.
6. Ranks the returned page with `PackageMatcher`.
7. Emits numeric index cursors based on the original offset.

The Chocolatey feed has a server page cap of 40 records, so the surrounding router is expected to constrain a normal request to a maximum of 39 results when the extra probe row is required.

Chocolatey search results do not provide a total count, so the returned `PackageSearchResult` leaves `total` unset. Relevance is applied within the fetched page rather than across the entire remote catalog.

### Winget Search

`WingetPackageClient` delegates search to `PackageCatalogRepository.searchByName` with:

- Package manager: `WINGET`.
- Ordering: `BY_NAME`.
- The caller's query, cursor, and limit.

winget does not publish install counts, so the catalog is searched alphabetically rather than by popularity. The repository page supplies the hits, total, cursors, and `hasMore` flag.

## Package Detail Flow

```mermaid
flowchart LR
    Request["Package Detail Request"] --> Manager["Manager Client"]
    Manager --> BrewPath["Brew Catalog Lookup"]
    Manager --> ChocoPath["Chocolatey Latest Package Lookup"]
    Manager --> WingetPath["Winget Catalog And CDN Lookup"]
    BrewPath --> BrewDetails["Brew Package Details"]
    ChocoPath --> ChocoDetails["Chocolatey Package Details"]
    WingetPath --> Decompress["Decompress MSZIP Version Data"]
    Decompress --> Manifest["Load Latest Manifest"]
    Manifest --> WingetDetails["Winget Package Details"]
```

### Homebrew Details

`BrewPackageClient` loads all catalog entries matching the manager and package ID, ignoring case. When no package type is supplied, it checks `FORMULA` first and then `CASK`. When a type is supplied, only that type is accepted.

The response includes catalog metadata and a generated command:

- Formula: `brew install <package-id>`
- Cask: `brew install --cask <package-id>`

Homebrew currently exposes the catalog's current version as a single `PackageVersion`. If the catalog version is absent, the versions list is empty. Tags are currently an empty list in this client.

### Chocolatey Details

Chocolatey detail lookups are cached in a Caffeine cache. The cache key is the lower-case package ID, with a maximum of 2,000 entries and a configurable write-expiration period.

A detail lookup:

1. Fetches the latest package record using a case-insensitive ID filter.
2. Raises `PackageNotFoundException` if no record is returned.
3. Fetches package versions ordered by publication date descending.
4. Converts the feed records into version, release-date, and prerelease values.
5. Builds metadata from the package title, description or summary, project URL, icon URL, download count, and whitespace-separated tags.
6. Generates `choco install <package-id>`.

The feed normally provides up to the newest 40 versions in the version request. If no versions are returned, the latest known package record is used as the only version.

### Winget Details

winget detail lookups first resolve the requested ID in the internal catalog. The first matching entry supplies the CDN path inputs and acts as a fallback source for name, publisher, and current version.

Details are cached in a Caffeine cache with a maximum of 5,000 entries and a configurable write-expiration period. A cache miss performs the following steps:

1. Fetches `versionData.mszyml` under the package ID and catalog hash prefix.
2. Decompresses the MSZIP payload with `Mszip`.
3. Parses version and relative-manifest-path pairs.
4. Loads the latest manifest from the winget CDN.
5. Extracts package metadata, icons, tags, and version information.
6. Generates `winget install -e --id <package-id>`.

Manifest values override catalog fallbacks where present. The detail response can include the package name, description, publisher, homepage, icon URL, license, tags, and versions.

## Relevance Matching

`PackageMatcher` is a package-private scoring utility. Its input query must already be trimmed and lower-case. A score of zero means no match; callers decide how to break ties.

| Match field | Exact | Prefix | Contains |
| --- | ---: | ---: | ---: |
| Package ID | 100 | 85 | 60 |
| Package name | 95 | 80 | 55 |
| Alias | 90 | 75 | 50 |
| Description phrase | 20 | Not applicable | Not applicable |

The matcher evaluates package ID, name, and aliases first and returns the strongest field score. It only checks the description when none of those fields match. Comparisons use `Locale.ROOT` lower-casing and treat null values as empty strings.

In the supplied implementation, Chocolatey uses this matcher for page-local ranking. The matcher is also available to other package-search code in the same package without being part of the public service surface.

## Winget MSZIP Processing

The winget CDN stores version data in a compressed `versionData.mszyml` payload. `Mszip` implements the required Windows Compression API framing rather than treating the payload as one ordinary deflate stream.

Its processing rules are:

- Validate a 28-byte header and read the little-endian uncompressed size at offset 8.
- Reject non-positive or larger-than-64 MiB declared output sizes.
- Require `CK` magic before every compressed block.
- Inflate raw-deflate blocks using the previous 32 KiB of output as the dictionary for subsequent blocks.
- Require the final output size to equal the declared size exactly.

Malformed headers, bad block markers, corrupt deflate data, and size mismatches result in `IllegalArgumentException`. `WingetPackageClient` catches decoder and parsing failures and exposes them as `PackageSourceUnavailableException` with a stable user-facing message.

## Configuration

`PackageSearchProperties` is a Spring `@ConfigurationProperties` component under the `openframe.package-search` prefix. The defaults are:

| Property group | Default endpoint | Timeout | Cache expiration |
| --- | --- | --- | --- |
| `choco` | `https://community.chocolatey.org/api/v2` | 15 seconds | 30 minutes |
| `winget` | `https://cdn.winget.microsoft.com` | 30 seconds | 30 minutes |

The property groups expose endpoint and duration values for the corresponding clients. Chocolatey uses its cache duration for package details; winget uses its detail-cache duration for package details. Homebrew uses the internal package catalog and has no external endpoint setting in this component.

A representative configuration shape is:

```yaml
openframe:
  package-search:
    choco:
      base-url: https://community.chocolatey.org/api/v2
      timeout: 15s
      cache-ttl: 30m
    winget:
      base-url: https://cdn.winget.microsoft.com
      timeout: 30s
      detail-cache-ttl: 30m
```

## Error Handling And Resilience

The module deliberately separates not-found conditions from remote-source failures:

- `PackageNotFoundException` indicates that a package ID cannot be found in the selected catalog or remote feed.
- `PackageSourceUnavailableException` indicates a failed HTTP call, null response, malformed feed, malformed manifest, or invalid compressed winget payload.
- Chocolatey HTTP and XML parsing failures are converted to a stable Chocolatey-unavailable message.
- winget HTTP, decompression, and manifest parsing failures are converted to a stable winget-unavailable message.
- Homebrew repository behavior is delegated to `PackageCatalogRepository`; this client does not add a remote-source translation layer.

The caches reduce repeated detail requests but do not cache search pages. Cache keys are case-insensitive for Chocolatey and use the resolved catalog package ID for winget.

## Data And Dependency Boundaries

```mermaid
flowchart TD
    ApiLayer["API Service Layer"] --> PackageSearch["Api Service Packagesearch"]
    PackageSearch --> ApiDtos["Packagesearch DTOs"]
    PackageSearch --> DataDocuments["Package Catalog Documents"]
    PackageSearch --> DataRepository["Package Catalog Repository"]
    PackageSearch --> RestFactory["Package Search REST Client Factory"]
    DataRepository --> MongoCatalog["Internal Package Catalog"]
    RestFactory --> ChocoSource["Chocolatey OData Source"]
    RestFactory --> WingetSource["Winget CDN Source"]
```

The module depends on the surrounding API DTO, data-document, and repository layers for shared types and catalog access. It uses the REST client factory for configured HTTP clients and Caffeine for detail caching. It does not own persistence, package catalog ingestion, API schema registration, or endpoint routing.

## Operational Considerations

- Search behavior differs by source: Homebrew favors popularity, winget is alphabetical, and Chocolatey ranks only the records returned by the remote page.
- Chocolatey totals are intentionally unavailable because the implementation avoids a second count request.
- A Chocolatey cursor is an index cursor, not an opaque server token. Invalid cursors safely restart from the first page.
- winget detail loading depends on both the internal catalog's hash prefix and the availability of the CDN payloads.
- The MSZIP decoder enforces a 64 MiB output limit to prevent implausibly large decompression requests.
- Installation commands are generated from package IDs and package type. Callers should present them as commands for the corresponding operating system and package manager.
- Cache expiration is write-based, so frequently requested entries can remain available until their individual expiration period is reached; cache eviction is also bounded by maximum size.

## Publication And Consumers

Api Service Packagesearch is delivered as part of the Maven artifact `com.openframe.oss:openframe-api-service-core` at version `7.3.41`. The artifact is consumed by OpenFrame OSS Tenant, where the package-search services participate in the tenant API runtime. The module itself is not a standalone deployable service: it is a Spring service layer assembled into the API service core.

The package-search implementation also relies on shared package-search DTOs and catalog types from the surrounding OpenFrame OSS Library modules. Those boundaries keep catalog persistence, API transport, and remote-source access separate from the manager-specific mapping logic documented here.

## Source Components

The implementation sources are available in the repository:

- [`BrewPackageClient.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/BrewPackageClient.java)
- [`ChocoPackageClient.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/ChocoPackageClient.java)
- [`Mszip.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/Mszip.java)
- [`PackageMatcher.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/PackageMatcher.java)
- [`PackageSearchProperties.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/PackageSearchProperties.java)
- [`WingetPackageClient.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/WingetPackageClient.java)
