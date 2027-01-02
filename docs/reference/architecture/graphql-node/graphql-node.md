# Graphql Node

The Graphql Node module provides the Spring Boot and Netflix DGS integration needed to resolve Relay-style GraphQL nodes. It discovers application-provided `NodeLoader` implementations, decodes global Relay identifiers, resolves node objects for GraphQL interface and federation flows, and supplies a security-aware default for entity access.

The module is published as `com.openframe.oss:openframe-graphql-node` at version `7.3.41`.

## Purpose and Scope

Graphql Node is an integration module rather than a domain-specific node implementation. It defines the loader contract and auto-configures the runtime services that use that contract:

- `NodeLoader<T>` is the extension point for loading a domain object by its raw identifier.
- `NodeAutoConfiguration` registers the loader registry, identifier and type resolution services, GraphQL interface wiring, federation resolution, and caller authorization.
- Relay identifier handling is supplied by the sibling Graphql Relay module through `RelayIdCodec`.
- Domain modules remain responsible for implementing loaders and retrieving their own entities.

The module does not contain persistence logic or a fixed catalog of domain node types in the provided source. Its behavior is driven by the `NodeLoader` beans supplied by an application.

## Architecture Overview

```mermaid
flowchart TD
    Application["Spring Boot Application"] --> AutoConfig["NodeAutoConfiguration"]
    Application --> Loaders["NodeLoader Beans"]
    Loaders --> Registry["NodeLoaderRegistry"]
    AutoConfig --> Registry
    Registry --> TypeResolver["NodeTypeResolver"]
    Registry --> EntityFinder["NodeEntityFinder"]
    Registry --> RelayFinder["RelayNodeFinder"]
    Relay["Graphql Relay Module"] --> Codec["RelayIdCodec"]
    Codec --> EntityFinder
    Codec --> RelayFinder
    StubDetector["EntityStubDetector"] --> RelayFinder
    Authorizer["EntityCallerAuthorizer"] --> Federation["NodeFederationResolver"]
    TypeResolver --> InterfaceWiring["NodeInterfaceWiring"]
    EntityFinder --> Federation
    TypeResolver --> Federation
    InterfaceWiring --> GraphQL["DGS GraphQL Runtime"]
    Federation --> GraphQL
```

At startup, Spring collects all available `NodeLoader<?>` beans into an ordered registry. The registry is then shared by type resolution and entity lookup services. The Relay codec supplies the boundary between opaque GraphQL IDs and the raw IDs passed to loaders. DGS-facing wiring and federation resolution expose those services to GraphQL execution.

## Startup and Bean Configuration

`NodeAutoConfiguration` is a Spring Boot `@AutoConfiguration` that runs after `RelayAutoConfiguration`. It is conditional on `DgsComponent`, so the integration is enabled only when the Netflix DGS runtime is available.

Each default bean uses `@ConditionalOnMissingBean`. Applications can therefore replace individual parts of the node pipeline without disabling the rest of the module.

| Bean | Responsibility | Important condition or dependency |
| --- | --- | --- |
| `NodeLoaderRegistry` | Stores the discovered `NodeLoader<?>` implementations. | Built from an ordered stream of loader beans. |
| `EntityStubDetector` | Supports detection of entity-stub cases during Relay resolution. | Created as a default implementation. |
| `RelayNodeFinder` | Finds Relay nodes using encoded IDs, registered loaders, and stub detection. | Requires `RelayIdCodec`, `NodeLoaderRegistry`, and `EntityStubDetector`. |
| `NodeEntityFinder` | Resolves a node entity from a Relay ID and the loader registry. | Requires `RelayIdCodec` and `NodeLoaderRegistry`. |
| `EntityCallerAuthorizer` | Controls whether the current caller may resolve an entity. | Defaults to `SecurityContextEntityCallerAuthorizer`. |
| `NodeTypeResolver` | Maps registered loader metadata to GraphQL node types. | Requires `NodeLoaderRegistry`. |
| `NodeInterfaceWiring` | Connects node type resolution to GraphQL interface wiring. | Requires `NodeTypeResolver`. |
| `NodeFederationResolver` | Resolves federated node entities for DGS. | Registered only when no other `DgsFederationResolver` exists. |

The configuration assembles the services in dependency order while leaving the implementation of actual entity loading to the host application.

## Node Loader Contract

`NodeLoader<T>` is the module's primary extension point:

```java
public interface NodeLoader<T> {

    NodeType type();

    Class<T> nodeClass();

    Optional<T> find(AuthPrincipal principal, String rawId);
}
```

A loader provides three pieces of metadata and behavior:

- `type()` identifies the GraphQL node type represented by the loader. This value is also used by Relay ID encoding and validation.
- `nodeClass()` identifies the Java class returned by the loader and allows the node pipeline to associate resolved objects with their GraphQL type.
- `find(AuthPrincipal principal, String rawId)` loads an entity using the authenticated principal and a raw identifier. Returning `Optional.empty()` represents a missing or inaccessible result at the loader boundary without requiring a null result.

The principal is passed into the loader explicitly. This makes authorization and tenant-aware lookup available at the point where domain data is fetched, while the separately configured `EntityCallerAuthorizer` handles federation-level caller checks.

## Resolution Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant DGS as "DGS Runtime"
    participant Wiring as "NodeInterfaceWiring"
    participant Finder as "NodeEntityFinder or RelayNodeFinder"
    participant Codec as "RelayIdCodec"
    participant Registry as "NodeLoaderRegistry"
    participant Loader as "NodeLoader"

    Client->>DGS: Request a node by global ID
    DGS->>Wiring: Resolve node interface or entity
    Wiring->>Finder: Resolve encoded identifier
    Finder->>Codec: Decode and validate Relay ID
    Codec-->>Finder: Return node type and raw ID
    Finder->>Registry: Select loader for node type
    Registry->>Loader: find(principal, rawId)
    Loader-->>Registry: Optional domain entity
    Registry-->>Finder: Resolved entity or empty result
    Finder-->>DGS: Node result
    DGS-->>Client: GraphQL response
```

The exact selection and federation details are implemented by the supporting node services referenced by `NodeAutoConfiguration`. The provided source establishes their wiring and dependencies, while `NodeLoader` defines the application-facing lookup operation.

## Relay Identifier Integration

Because `NodeAutoConfiguration` is ordered after `RelayAutoConfiguration`, the Relay support is available before node services are assembled. The Relay module provides `RelayIdCodec`, which encodes a node type and raw ID into an opaque URL-safe identifier and decodes it when a node is requested.

The codec validates the type embedded in an identifier against the expected `NodeType`. A type mismatch or an empty raw identifier is rejected by the Relay layer rather than passed to a domain loader. Invalid or non-decodable values can remain available as raw input for the codec's fallback behavior, allowing the consuming finder to apply its own resolution policy.

This separation keeps identifier format concerns out of domain loaders: loaders receive `rawId`, not the encoded Relay representation.

## Federation and Authorization

When DGS federation is present, `NodeAutoConfiguration` supplies a default `NodeFederationResolver` unless another `DgsFederationResolver` bean already exists. The resolver depends on:

- `NodeEntityFinder` for entity lookup.
- `EntityCallerAuthorizer` for caller authorization.
- `NodeTypeResolver` for mapping the requested GraphQL representation to a registered node type.

The default `SecurityContextEntityCallerAuthorizer` indicates that authorization is based on the active Spring security context. Applications with different federation policies can provide their own `EntityCallerAuthorizer` bean because all module defaults are conditional.

## Extension and Customization Points

Host applications generally customize Graphql Node by adding loader beans rather than changing the auto-configuration:

1. Implement `NodeLoader<T>` for each supported domain entity.
2. Return the matching `NodeType` from `type()`.
3. Return the concrete entity class from `nodeClass()`.
4. Resolve the entity in `find(...)` using the supplied `AuthPrincipal` and raw ID.
5. Let the auto-configured registry discover the loader.

For specialized deployments, applications can replace `NodeLoaderRegistry`, `EntityStubDetector`, `RelayNodeFinder`, `NodeEntityFinder`, `EntityCallerAuthorizer`, `NodeTypeResolver`, `NodeInterfaceWiring`, or the federation resolver by defining a bean of the corresponding type. A custom `DgsFederationResolver` specifically prevents the default `NodeFederationResolver` from being registered.

## Operational Considerations

- **DGS availability:** The configuration is inactive unless `DgsComponent` is on the classpath.
- **Relay ordering:** The node configuration expects Relay configuration to run first so that `RelayIdCodec` is available.
- **Loader ordering:** Loaders are collected through Spring's ordered stream. If multiple loaders participate in a resolution path, define explicit ordering where the host application's semantics require deterministic precedence.
- **Missing entities:** Loaders communicate absence through `Optional.empty()`.
- **Security context:** The default federation authorization behavior depends on the active security context. Applications should verify that authentication is established before federated entity resolution.
- **Replacement safety:** Defaults are guarded by `@ConditionalOnMissingBean`, so overrides should be registered with the exact service type expected by the auto-configuration.

## Source Components

- [`NodeAutoConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-node/src/main/java/com/openframe/graphql/node/NodeAutoConfiguration.java)
- [`NodeLoader.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-node/src/main/java/com/openframe/graphql/node/NodeLoader.java)

## Module Boundaries

Graphql Node owns the node loading contract and the Spring/DGS assembly of node resolution services. Relay ID encoding and GraphQL Relay ID wiring are provided by the sibling `openframe-graphql-relay` artifact. Domain entities, persistence repositories, and application-specific authorization remain outside this module and are supplied by the consuming service.
