# Fe Feature Flags

The Fe Feature Flags module provides tenant-aware feature flag evaluation for the OpenFrame frontend. It combines flags declared in application configuration with optional per-tenant MongoDB overrides, then exposes the effective values through a Netflix DGS GraphQL query.

The module is published as `com.openframe.oss:openframe-fe-feature-flags` at version `7.3.41`.

## Purpose and Scope

Fe Feature Flags is a small Spring Boot auto-configuration module with three primary responsibilities:

- Represent a frontend feature flag as a name and Boolean state.
- Load default flags from the `openframe.fe-feature-flag` configuration namespace.
- Resolve tenant-specific overrides and expose the resulting map through the `feFeatureFlags` GraphQL query.

The module does not define a flag-management API or mutate persisted flags. Persistence and tenant scoping are supplied by the data modules consumed by the library.

## Architecture Overview

```mermaid
flowchart LR
    App["Spring Boot Application"] --> Auto["Fe Feature Flag Auto-Configuration"]
    Auto --> Props["Configuration Properties"]
    Auto --> Fetcher["GraphQL Data Fetcher"]
    Fetcher --> Service["Feature Flag Service"]
    Service --> Props
    Service --> Tenant["Tenant ID Provider"]
    Service --> Repo["Tenant-Scoped Mongo Repository"]
    Repo --> Mongo[("MongoDB")]
    Fetcher --> Result["List of Fe Feature Flag Values"]
```

`FeFeatureFlagAutoConfiguration` activates only when the Netflix DGS component is available. It enables `FeFeatureFlagProperties` and component-scans the module package so that the service and data fetcher become Spring-managed components.

## Runtime Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant Fetcher as "Fe Feature Flag Data Fetcher"
    participant Service as "Fe Feature Flag Service"
    participant Cache as "Tenant Override Cache"
    participant Repo as "Fe Feature Flags Repository"
    participant Mongo as "MongoDB"

    Client->>Fetcher: Query feFeatureFlags with optional names
    Fetcher->>Service: Get effective flags
    Service->>Cache: Look up current tenant overrides
    alt Cache miss
        Cache->>Repo: Find tenant feature flag document
        Repo->>Mongo: Read fe_feature_flags
        Mongo-->>Repo: Flags or no document
        Repo-->>Cache: Override map
    else Cache hit
        Cache-->>Service: Cached override map
    end
    Service-->>Fetcher: Defaults merged with overrides
    Fetcher-->>Client: Requested flags with false for unknown names
```

## Components

### Fe Feature Flag

`FeFeatureFlag` is the response model returned by the GraphQL data fetcher. It contains:

- `name`: the flag key.
- `enabled`: the effective Boolean value.

The class uses Lombok data, builder, no-argument constructor, and all-argument constructor annotations. See the [FeFeatureFlag source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-fe-feature-flags/src/main/java/com/openframe/featureflags/FeFeatureFlag.java).

### Fe Feature Flag Properties

`FeFeatureFlagProperties` binds configuration using the `openframe` prefix. Its `feFeatureFlag` map contains the application-level defaults and is initialized as an insertion-ordered map.

The service preserves this default insertion order. Override-only keys are appended after the configured defaults. This makes the response deterministic for clients that request all flags.

### Fe Feature Flag Service

`FeFeatureFlagService` calculates effective values as follows:

1. Read the configured defaults from `FeFeatureFlagProperties`.
2. Resolve the current tenant using `TenantIdProvider`.
3. Load the tenant's persisted override document through `FeFeatureFlagsRepository`.
4. Merge overrides into the defaults, with persisted values taking precedence for matching names.
5. Append override-only names after the configured names.

Tenant override maps are cached with Caffeine for five minutes using the tenant ID as the cache key. A repository exception is logged and treated as an empty override map, allowing configured defaults to remain available when the persistence layer is unavailable.

The service and repository are implementation details of the module rather than GraphQL-facing types.

### Fe Feature Flag Data Fetcher

`FeFeatureFlagDataFetcher` is a Netflix DGS component that registers the `feFeatureFlags` GraphQL query. It accepts an optional list of flag names:

- When `names` is null or empty, it returns every effective flag.
- When `names` contains values, it returns the values in the caller-provided order.
- A requested name absent from both defaults and overrides is returned with `enabled: false`.

The fetcher maps the service's Boolean map to `FeFeatureFlag` response objects and returns an immutable list produced by the stream terminal operation. See the [FeFeatureFlagDataFetcher source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-fe-feature-flags/src/main/java/com/openframe/featureflags/FeFeatureFlagDataFetcher.java).

### Fe Feature Flag Auto-Configuration

`FeFeatureFlagAutoConfiguration` is a Spring Boot `@AutoConfiguration` that:

- Requires `DgsComponent` on the classpath through `@ConditionalOnClass`.
- Enables binding for `FeFeatureFlagProperties`.
- Component-scans from the auto-configuration package.

This conditional design allows applications without Netflix DGS to include the library without activating the GraphQL integration. See the [FeFeatureFlagAutoConfiguration source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-fe-feature-flags/src/main/java/com/openframe/featureflags/FeFeatureFlagAutoConfiguration.java).

## Data and Tenant Boundaries

The persisted override model is `FeFeatureFlags` from the data Mongo common module. It is stored in the `fe_feature_flags` collection and contains:

- A document identifier.
- A `flags` map of names to Boolean values.
- Created and updated timestamps.
- A tenant identifier used for tenant scoping.

The feature flag module therefore depends on the data layer for persistence and tenant isolation, while keeping configuration defaults local to the consuming Spring Boot application. The document model is defined in the [data Mongo common source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-common/src/main/java/com/openframe/data/document/featureflags/FeFeatureFlags.java).

## Flag Resolution Semantics

For configured defaults `A=false` and `B=true`, with tenant overrides `B=false` and `C=true`, the effective ordered map is:

```text
A=false
B=false
C=true
```

The override for `B` replaces the configured value. `C` is appended because it exists only in persistence. If the caller asks for `D`, which is not configured or persisted, the result is `D=false`.

The service returns the defaults map directly when no overrides exist. Consumers should treat the result as read-only and should not rely on mutating it.

## Integration Requirements

A consuming application needs the following capabilities for the complete integration:

- Spring Boot auto-configuration discovery.
- Netflix DGS on the classpath, so the conditional auto-configuration activates.
- The configuration properties binding infrastructure.
- The tenant context provider used by the data layer.
- The Mongo repository and document support required to read tenant overrides.

If DGS is absent, the GraphQL data fetcher is not activated. If persisted overrides cannot be read, configured defaults still resolve because repository failures fall back to an empty override map.

## Operational Considerations

### Cache Freshness

Tenant overrides are cached for five minutes after write. A changed persisted value may therefore not be visible immediately to a process that has already loaded that tenant's map. Applications requiring faster propagation should provide an explicit cache invalidation strategy or restart the relevant process; this module does not expose one.

### Unknown Names

The query intentionally returns a Boolean value for every requested name. Unknown names are disabled rather than omitted, which gives clients a safe default and keeps the response aligned with the request.

### Failure Behavior

Persistence failures do not fail the GraphQL query in the service's load path. The failure is logged at warning level and the service evaluates the configured defaults. This favors availability but means callers may temporarily receive defaults instead of current tenant overrides.

## Ecosystem Placement

The library publishes the Maven artifact `com.openframe.oss:openframe-fe-feature-flags` version `7.3.41`. It is part of the OpenFrame OSS Library's collection of reusable backend modules. The module is consumed by applications that need frontend flag evaluation, while its Mongo document and tenant repository support come from the library's data modules.

For release and dependency information, consult the repository's build manifests and the generated ecosystem metadata.
