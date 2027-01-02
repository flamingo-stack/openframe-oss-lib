# Fe Feature Flags

The Fe Feature Flags module exposes effective frontend feature flags through a public GraphQL query. It is packaged as `com.openframe.oss:openframe-fe-feature-flags` at version `7.3.41` and is designed to be auto-configured by Spring Boot applications that use Netflix DGS.

The module keeps the transport contract small: callers may request all effective flags or a selected set of names, and each result contains a flag name and an enabled state. The module does not require tenant data for this operation.

## Purpose And Scope

Fe Feature Flags provides the server-side boundary between frontend capability checks and the feature-flag service that calculates effective values. Its responsibilities are:

- Representing a frontend flag as a name and Boolean state.
- Registering the feature-flag configuration when the host application includes Netflix DGS.
- Publishing the `feFeatureFlags` GraphQL query.
- Supporting both bulk retrieval and name-filtered retrieval.
- Returning `false` for requested names that are not present in the effective flag map.

The effective-value calculation itself belongs to `FeFeatureFlagService`, which is injected into the data fetcher. That service and `FeFeatureFlagProperties` are referenced by the supplied source but are not included among the supplied core component definitions, so their persistence and configuration details are outside this document's verified scope.

## Architecture Overview

The module has three verified core components and one injected service boundary:

```mermaid
flowchart TD
    HostApp["Spring Boot Host Application"] --> AutoConfig["FeFeatureFlagAutoConfiguration"]
    AutoConfig --> DgsCheck{{"Netflix DGS Present?"}}
    DgsCheck -->|"yes"| Registration["Enable Properties and Component Scan"]
    Registration --> Fetcher["FeFeatureFlagDataFetcher"]
    Fetcher --> Service["FeFeatureFlagService"]
    Service --> EffectiveFlags["Effective Flag Map"]
    Fetcher --> Model["FeFeatureFlag"]
    Model --> GraphQL["feFeatureFlags GraphQL Result"]
```

`FeFeatureFlagAutoConfiguration` is conditional on `DgsComponent`. When DGS is available, it enables `FeFeatureFlagProperties` and component-scans the feature-flag package. The scan discovers `FeFeatureFlagDataFetcher`, which delegates value resolution to `FeFeatureFlagService`.

## Component Responsibilities

### Fe Feature Flag

`FeFeatureFlag` is the response model for one frontend flag. It has two fields:

- `name`: the requested or returned flag key.
- `enabled`: whether the effective value is enabled.

Lombok annotations provide a builder, getters and setters, no-argument construction, and an all-arguments constructor. The model is intentionally independent of GraphQL and can be used as the data fetcher's return value for schema mapping.

Source: [FeFeatureFlag.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-fe-feature-flags/src/main/java/com/openframe/featureflags/FeFeatureFlag.java)

### Fe Feature Flag Auto Configuration

`FeFeatureFlagAutoConfiguration` integrates the module with Spring Boot:

- `@AutoConfiguration` makes the class eligible for Spring Boot auto-configuration.
- `@ConditionalOnClass(DgsComponent.class)` prevents activation when Netflix DGS is unavailable.
- `@EnableConfigurationProperties(FeFeatureFlagProperties.class)` binds the module's configuration properties.
- `@ComponentScan(basePackageClasses = FeFeatureFlagAutoConfiguration.class)` discovers components in the `com.openframe.featureflags` package.

The class contains no runtime methods. Its function is to assemble the module only when its GraphQL integration dependency is present.

Source: [FeFeatureFlagAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-fe-feature-flags/src/main/java/com/openframe/featureflags/FeFeatureFlagAutoConfiguration.java)

### Fe Feature Flag Data Fetcher

`FeFeatureFlagDataFetcher` is a Netflix DGS component exposing the `feFeatureFlags` query. It is also marked as a `@PublicOperation` with the reason `UI feature flags, no tenant data`, indicating that this query is intentionally available without tenant-scoped data authorization.

The fetcher follows this algorithm:

1. Ask `FeFeatureFlagService` for the effective flag map.
2. If `names` is null or empty, select every key in that map.
3. Otherwise, use the supplied names as the result key set.
4. Build one `FeFeatureFlag` for each selected name.
5. Read each enabled value from the map, defaulting missing names to `false`.
6. Return the resulting list.

The data fetcher does not mutate the effective map, persist flags, or calculate precedence. Those concerns remain behind the injected service.

Source: [FeFeatureFlagDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-fe-feature-flags/src/main/java/com/openframe/featureflags/FeFeatureFlagDataFetcher.java)

## GraphQL Query Behavior

The exposed query has the following Java-level shape:

```java
List<FeFeatureFlag> feFeatureFlags(List<String> names)
```

The `names` argument is optional in the implementation:

| Input | Result |
|---|---|
| `null` | One result for every effective flag key. |
| Empty list | One result for every effective flag key. |
| Non-empty list | One result for each supplied name, in stream iteration order. |
| Unknown name | A result with that name and `enabled: false`. |

The implementation uses `Map#getOrDefault`, so an unknown requested name is represented explicitly rather than omitted. If the input contains duplicate names, the stream maps each occurrence independently; callers should therefore avoid duplicates when they require unique response entries.

A conceptual request flow is:

```mermaid
sequenceDiagram
    participant Client as "Frontend Client"
    participant Dgs as "Netflix DGS"
    participant Fetcher as "Fe Feature Flag Data Fetcher"
    participant Service as "Fe Feature Flag Service"

    Client->>Dgs: Query feFeatureFlags with optional names
    Dgs->>Fetcher: Invoke query resolver
    Fetcher->>Service: getEffectiveFlags()
    Service-->>Fetcher: Effective flag map
    Fetcher-->>Dgs: Build FeFeatureFlag list
    Dgs-->>Client: GraphQL response
```

## Configuration And Activation

The module is activated through Spring Boot auto-configuration. A host application must provide Netflix DGS on the classpath for the conditional configuration to apply. Once active, the configuration enables `FeFeatureFlagProperties` and scans the feature-flag package.

The supplied component source does not show the property prefix, individual property names, default values, or the service's source of effective flags. Consumers should consult the host application's configuration contract or the implementation of those referenced types before defining deployment settings.

## Security And Data Boundaries

The query is annotated with `@PublicOperation(reason = "UI feature flags, no tenant data")`. This documents an intentional boundary: frontend flag retrieval is treated as non-tenant data. The annotation does not itself describe transport-level authentication, rate limits, or schema exposure policy; those remain responsibilities of the host application's broader GraphQL and security configuration.

Because the query can return all effective flags when no names are supplied, flag names and their enabled states should be treated as client-visible configuration. Sensitive values, secrets, tenant identifiers, and authorization decisions should not be encoded as frontend flags.

## Error And Default Semantics

The verified implementation has a conservative default for lookup misses: `false`. This applies when a caller explicitly requests a name that is absent from the effective map. The source does not define exception translation or behavior when `FeFeatureFlagService.getEffectiveFlags()` fails; those outcomes depend on the service and the host application's GraphQL error handling.

## Integration Considerations

- Add the Maven artifact `com.openframe.oss:openframe-fe-feature-flags:7.3.41` to a compatible Spring Boot application.
- Ensure Netflix DGS is available when the feature-flag GraphQL query is required.
- Treat the `names` argument as an optimization and response-shaping mechanism, not as an authorization filter.
- Keep frontend flag identifiers stable because clients typically compile or persist those names.
- Test both the unfiltered query and explicit unknown names to preserve the documented `false` fallback.
- Verify the host application's generated GraphQL schema before relying on exact field nullability or argument naming, because the supplied Java sources do not include the schema definition.

## Module Relationships

Within the supplied module tree, Fe Feature Flags is closely related to frontend-facing client configuration and feature-flag persistence:

- `openframe-client-core` contains `ClientFeatureFlagsDataFetcher`, which is a separate client-oriented feature-flag integration point.
- `data-mongo-common` contains the `FeFeatureFlags` document type, which indicates a persistence model associated with frontend flags.
- `management-service-core` contains `OpenFrameClientFeatureFlagsInitializer`, which indicates an initialization path for client feature flags.

These related components are not part of the three verified core files for Fe Feature Flags, so this document does not assert their call graph or persistence workflow. The relationship is included to clarify where a host application may connect the module to broader platform configuration.

## Operational Summary

At runtime, a DGS-enabled Spring Boot host loads the auto-configuration, discovers the data fetcher, and exposes `feFeatureFlags`. Each invocation obtains a current effective map from the injected service. A caller can request the complete map or a selected list of names, and the fetcher converts the values into simple `FeFeatureFlag` response objects with a deterministic disabled fallback for missing keys.
