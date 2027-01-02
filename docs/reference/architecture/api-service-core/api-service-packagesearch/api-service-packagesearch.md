# Api Service Packagesearch

The Api Service Packagesearch module provides a provider-neutral package discovery service for the API service. It exposes a common search and package-details model while adapting three package sources: the persisted Homebrew catalog, the Chocolatey community feed, and the winget catalog CDN.

The module is implemented in the `com.openframe.api.service.packagesearch` package and is part of the `openframe-api-service-core` artifact. Its clients return API DTOs such as `PackageSearchResult`, `PackageSearchItem`, `PackageSearchHit`, `PackageDetails`, and `PackageVersion`, while using package-catalog repository models internally.

## Module Responsibilities

- Select a package-manager-specific client through the shared `PackageManagerClient` contract.
- Search indexed package catalogs with cursor-based pagination for Homebrew and winget.
- Search Chocolatey through its OData community feed and translate offset pagination into cursors.
- Resolve package details, installation commands, metadata, and known versions.
- Cache expensive Chocolatey and winget detail lookups.
- Decode winget's MSZIP-compressed version index safely before reading manifests.
- Normalize upstream failures to `PackageSourceUnavailableException` and missing packages to `PackageNotFoundException`.

## Architecture Overview

The service separates provider selection, catalog lookup, upstream retrieval, parsing, and API projection. Homebrew and winget use `PackageCatalogRepository` for search and identity lookup. Chocolatey performs live XML/OData retrieval, then parses and ranks the returned entries locally.

```mermaid
flowchart LR
    ApiLayer["API Search or Details Request"] --> ClientContract["PackageManagerClient"]
    ClientContract --> BrewClient["BrewPackageClient"]
    ClientContract --> ChocoClient["ChocoPackageClient"]
    ClientContract --> WingetClient["WingetPackageClient"]
    BrewClient --> CatalogRepo["PackageCatalogRepository"]
    WingetClient --> CatalogRepo
    ChocoClient --> ChocoFeed["Chocolatey OData Feed"]
    WingetClient --> WingetCdn["winget Catalog CDN"]
    WingetClient --> MszipDecoder["Mszip Decoder"]
    WingetClient --> ManifestParser["YAML Manifest Parser"]
    BrewClient --> ApiDtos["Package Search DTOs"]
    ChocoClient --> ApiDtos
    WingetClient --> ApiDtos
```

## Provider Behavior

| Provider | Search source | Ordering | Detail source | Pagination and caching |
| --- | --- | --- | --- | --- |
| Homebrew | Persisted package catalog | Most popular first | Persisted package catalog | Repository cursors, total count, no local detail cache |
| Chocolatey | Chocolatey community OData feed | Relevance, downloads, then identifier | Latest package and version feed | `$skip` offset represented as numeric cursors, details cached for 30 minutes by default |
| winget | Persisted package catalog | Alphabetical by name | winget CDN version index and manifest | Repository cursors, total count, details cached for 30 minutes by default |

## Search Flow

```mermaid
sequenceDiagram
    participant Caller as "API Caller"
    participant Router as "Package Client Router"
    participant Client as "Provider Client"
    participant Source as "Catalog or Upstream Source"
    participant Result as "PackageSearchResult"

    Caller->>Router: Search query, manager, cursor, limit
    Router->>Client: Dispatch to manager implementation
    Client->>Source: Retrieve indexed or remote page
    Source-->>Client: Package entries and paging metadata
    Client->>Client: Map entries to search items and hits
    Client-->>Result: Return hits, total, and hasMore
    Result-->>Caller: Provider-neutral search response
```

### Homebrew Search

`BrewPackageClient` searches `PackageCatalogRepository` with `PackageManagerType.BREW` and `PackageCatalogOrder.MOST_POPULAR_FIRST`. Each repository hit becomes a `PackageSearchHit` whose cursor is preserved. The result includes the repository total and `hasMore` flag.

Package details are selected by package identifier and, when supplied, `BrewPackageType`. A requested type is strict. Without a type, lookup prefers `FORMULA` and then `CASK`. A missing identifier or type produces `PackageNotFoundException`.

The projected installation command is provider-specific:

- Formula: `brew install <package-id>`
- Cask: `brew install --cask <package-id>`

The catalog entry contributes the name, description, homepage, license, popularity, package type, and current version. The current version is returned as the only known version when it exists.

### Chocolatey Search

`ChocoPackageClient` creates a configured Spring `RestClient` and a Caffeine cache. Search trims the query, converts the incoming cursor to a zero-based `$skip` offset, and requests one more result than the requested limit. The extra row makes `hasMore` exact without a separate count request.

The Chocolatey server limits a page to 40 rows, so the surrounding routing layer must keep the requested limit below that ceiling when it needs the extra probe row. Returned entries are scored with `PackageMatcher`, ordered by descending relevance, then descending download count, and finally by identifier for deterministic ties.

Chocolatey cursors are numeric indexes. A missing or malformed cursor restarts at offset zero. Since the feed does not provide a reliable total in this flow, `PackageSearchResult.total` is null.

The search projection includes a shortened description, current version, project URL, icon URL, download count, and the command `choco install <package-id>`.

### winget Search

`WingetPackageClient` searches the persisted catalog with `PackageManagerType.WINGET` and `PackageCatalogOrder.BY_NAME`. winget does not publish install counts, so the catalog is presented alphabetically. Repository cursors, total count, and `hasMore` are returned unchanged after mapping entries to `PackageSearchItem` objects.

Search items include the catalog identifier, name, version, publisher, package manager, and the exact-install command `winget install -e --id <package-id>`. Richer metadata is loaded only when package details are requested.

## Package Details Flow

```mermaid
flowchart TD
    Request["Package Details Request"] --> Provider{{"Package Manager"}}
    Provider -->|"Homebrew"| BrewLookup["Find Catalog Entry by ID and Type"]
    Provider -->|"Chocolatey"| ChocoLookup["Load Latest Entry and Versions"]
    Provider -->|"winget"| WingetLookup["Find Catalog Entry and Check Cache"]
    BrewLookup --> BrewProjection["Build PackageDetails"]
    ChocoLookup --> ChocoProjection["Build PackageDetails"]
    WingetLookup --> VersionIndex["Fetch and Decode Version Index"]
    VersionIndex --> Manifest["Fetch Latest YAML Manifest"]
    Manifest --> WingetProjection["Build PackageDetails"]
    BrewProjection --> Response["Provider-Neutral Response"]
    ChocoProjection --> Response
    WingetProjection --> Response
```

### Chocolatey Details and Cache

Details are cached by a lower-case package identifier, making lookups case-insensitive. A cache miss performs two upstream reads:

1. Fetch the latest package entry using a case-insensitive OData identifier filter.
2. Fetch versions ordered by publication date descending.

The result contains the latest package metadata, tags split on whitespace, download popularity, project and icon URLs, the installation command, and up to the versions returned by the community feed. If the version feed is empty, the latest package version is retained as a fallback. The default cache has a maximum size of 2,000 entries and a 30-minute expiration.

Network failures, null response bodies, and feed parsing failures are converted to `PackageSourceUnavailableException` with a stable user-facing message. An empty latest-entry response produces `PackageNotFoundException`.

### winget Details and Cache

winget details are cached by the canonical catalog package identifier. The default cache holds up to 5,000 entries and expires entries after 30 minutes.

On a cache miss, the client:

1. Builds `/cache/packages/<id>/<hash-prefix>/versionData.mszyml` from the catalog entry.
2. Downloads and decompresses the MSZIP payload with `Mszip`.
3. Parses version and relative manifest-path pairs without treating version strings as numeric YAML values.
4. Downloads the newest manifest from `/cache/<relative-path>`.
5. Projects manifest fields into `PackageDetails`, falling back to catalog fields where necessary.

The manifest supplies description, publisher, homepage, license, icon, and tags. If no version index is available, the catalog version is returned as the only known version. Invalid compressed data, malformed manifests, null bodies, and REST failures are normalized to `PackageSourceUnavailableException` rather than exposing decoder or parser internals.

## Supporting Components

### PackageMatcher

`PackageMatcher` is a package-private, deterministic scoring utility used by the Chocolatey client. Its input query must already be trimmed and lower-cased. It scores the best match across identifier, display name, aliases, and description:

| Match | Identifier | Name | Alias |
| --- | ---: | ---: | ---: |
| Exact | 100 | 95 | 90 |
| Prefix | 85 | 80 | 75 |
| Contains | 60 | 55 | 50 |

A description phrase match scores 20 and is considered only when no identifier, name, or alias match exists. Null values are treated as empty strings. The caller applies secondary ordering, so the matcher itself does not sort or break ties.

### Mszip

`Mszip` decodes the Windows Compression API framing used by winget's `versionData.mszyml`. It validates the 28-byte header, reads the little-endian declared uncompressed size, rejects empty or over-64 MiB payloads, and requires the `CK` marker for every block.

Each raw-deflate block is inflated with the trailing 32 KiB of previously produced output as its dictionary. This is important for multi-block files because a single inflater pass cannot reconstruct the stream correctly. The decoder also requires the final output size to match the declared size and raises an `IllegalArgumentException` for malformed input.

### PackageSearchProperties

`PackageSearchProperties` binds configuration under `openframe.package-search`. It defines independent upstream settings:

| Property group | Default base URL | Default timeout | Default cache TTL |
| --- | --- | --- | --- |
| `choco` | `https://community.chocolatey.org/api/v2` | 15 seconds | 30 minutes |
| `winget` | `https://cdn.winget.microsoft.com` | 30 seconds | 30 minutes for detail cache |

The clients construct their REST clients through `PackageSearchRestClientFactory`, so timeout behavior is centralized by the shared REST infrastructure.

## Error and Fallback Semantics

- Unknown Homebrew or winget identifiers result in `PackageNotFoundException`.
- Chocolatey returns `PackageNotFoundException` when its latest-entry query has no result.
- Chocolatey and winget upstream transport or parsing problems result in `PackageSourceUnavailableException`.
- Homebrew and winget details use catalog data as their stable lookup base.
- Homebrew returns no versions when its catalog entry has no version.
- Chocolatey and winget retain a single catalog or latest version when a richer version lookup is empty.
- winget manifest fields fall back to catalog name and publisher where the manifest is incomplete.

## Dependencies and Integration

The module depends on the following neighboring capabilities in `openframe-api-service-core` and its assembled libraries:

- Package-search DTOs define the provider-neutral response objects.
- Package-catalog document and repository types supply indexed Homebrew and winget entries, cursors, ordering, and hash prefixes.
- The shared REST client factory supplies configured outbound HTTP clients.
- Caffeine supplies bounded, time-based detail caches.
- SnakeYAML reads winget package manifests after the version index has been decoded.

The module is published as part of `com.openframe.oss:openframe-api-service-core:7.3.41`. The repository also publishes the broader OpenFrame library set at version `7.3.41`; consumers should use the package's published coordinates rather than depending on implementation classes directly.

## Operational Considerations

- Keep the Chocolatey page limit below the upstream 40-row cap when using the extra-row probe for `hasMore`.
- Treat provider availability errors as transient and retry according to the API service's surrounding error policy.
- Adjust base URLs and timeouts through `openframe.package-search` rather than changing provider clients.
- Monitor cache hit rates and upstream latency separately because indexed search and live detail resolution have different failure and performance characteristics.
- Preserve package identifiers exactly in generated install commands, especially winget identifiers that may contain publisher and product segments.

## Source Components

The implementation is contained in the following files:

- `openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/BrewPackageClient.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/ChocoPackageClient.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/Mszip.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/PackageMatcher.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/PackageSearchProperties.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/service/packagesearch/WingetPackageClient.java`
