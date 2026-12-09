# Graphql Node Relay

Graphql Node Relay provides the reusable GraphQL infrastructure for Relay-style global node identifiers and DGS entity resolution in OpenFrame services. It combines the `openframe-graphql-relay` identifier and schema-wiring layer with the `openframe-graphql-node` node-loading layer.

The module is a Spring Boot auto-configuration library rather than a standalone HTTP endpoint. Applications contribute `NodeLoader` implementations for their domain types, and the library supplies the registry, identifier wiring, type resolution, federation integration, and security-aware lookup defaults.

## Module Scope

The module contains four core configuration and extension components:

| Component | Responsibility |
| --- | --- |
| `RelayAutoConfiguration` | Registers the default Relay identifier codec and, when DGS is present, the Relay node-ID wiring. |
| `RelayNodeIdWiringConfiguration` | Provides the default policy for encoding Relay IDs and connects that policy to GraphQL node-ID wiring. |
| `NodeAutoConfiguration` | Builds the node-loader registry and the supporting finders, type wiring, authorization, and federation resolver. |
| `NodeLoader<T>` | Extension contract used by an application to resolve a domain object from its node type and raw identifier. |

The source files are [RelayAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-relay/src/main/java/com/openframe/graphql/relay/RelayAutoConfiguration.java), [NodeAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-node/src/main/java/com/openframe/graphql/node/NodeAutoConfiguration.java), and [NodeLoader.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-node/src/main/java/com/openframe/graphql/node/NodeLoader.java).

## Architecture Overview

The design separates identifier mechanics from application-specific data access. Relay infrastructure creates or decodes identifiers and wires GraphQL node IDs. Node infrastructure selects a registered loader, applies the current authenticated principal, resolves the object, and exposes the result through node and federation integration.

```mermaid
flowchart LR
    App["OpenFrame Service"] --> Loaders["Application NodeLoader implementations"]
    Loaders --> Registry["NodeLoaderRegistry"]
    Relay["RelayAutoConfiguration"] --> Codec["RelayIdCodec"]
    Relay --> Policy["RelayIdEncodingPolicy"]
    Policy --> Wiring["RelayNodeIdWiring"]
    Codec --> Finder["RelayNodeFinder"]
    Registry --> Finder
    Registry --> EntityFinder["NodeEntityFinder"]
    Finder --> Detector["EntityStubDetector"]
    EntityFinder --> Authz["EntityCallerAuthorizer"]
    Authz --> Federation["NodeFederationResolver"]
    TypeResolver["NodeTypeResolver"] --> InterfaceWiring["NodeInterfaceWiring"]
    Registry --> TypeResolver
    Wiring --> GraphQL["DGS GraphQL schema"]
    InterfaceWiring --> GraphQL
    Federation --> GraphQL
```

## Auto-Configuration Lifecycle

Spring discovers the two auto-configuration classes when their containing artifacts are on the application classpath.

1. `RelayAutoConfiguration` registers a default `RelayIdCodec` unless the application already provides one.
2. If `DgsComponent` is available, `RelayNodeIdWiringConfiguration` registers `AlwaysEncodeRelayIds` as the default `RelayIdEncodingPolicy` and creates `RelayNodeIdWiring`.
3. `NodeAutoConfiguration` runs after `RelayAutoConfiguration`, ensuring the Relay codec is available before node finders are constructed.
4. If `DgsComponent` is available, node auto-configuration registers the DGS-facing node and federation infrastructure.
5. Existing application beans take precedence because the supplied beans use `@ConditionalOnMissingBean`.

```mermaid
flowchart TD
    Start["Application starts"] --> RelayConfig["Load RelayAutoConfiguration"]
    RelayConfig --> Codec["Create RelayIdCodec if absent"]
    Codec --> DgsCheck{{"DGS class available?"}}
    DgsCheck -->|"Yes"| Wiring["Create ID encoding policy and RelayNodeIdWiring"]
    DgsCheck -->|"No"| NodeConfig["Load NodeAutoConfiguration when available"]
    Wiring --> NodeConfig
    NodeConfig --> Registry["Collect ordered NodeLoader beans"]
    Registry --> Finders["Create node finders and type wiring"]
    Finders --> FederationCheck{{"DGS federation resolver already supplied?"}}
    FederationCheck -->|"No"| Federation["Create NodeFederationResolver"]
    FederationCheck -->|"Yes"| Complete["Use application resolver"]
    Federation --> Complete
```

## Relay Identifier Layer

`RelayAutoConfiguration` supplies a default `RelayIdCodec`. The codec is injected into both Relay and node lookup components, so identifier encoding and decoding are centralized rather than reimplemented by each service.

When Netflix DGS is present, the nested `RelayNodeIdWiringConfiguration` adds two beans:

- `RelayIdEncodingPolicy`, defaulting to `AlwaysEncodeRelayIds`.
- `RelayNodeIdWiring`, which receives the codec and policy and integrates Relay ID behavior with the DGS schema.

The conditional DGS boundary keeps the identifier codec usable independently of DGS while preventing GraphQL wiring beans from being created in applications that do not include DGS.

## Node Loading Layer

`NodeLoader<T>` is the application-facing contract:

```java
public interface NodeLoader<T> {
    NodeType type();
    Class<T> nodeClass();
    Optional<T> find(AuthPrincipal principal, String rawId);
}
```

Each implementation provides three pieces of metadata and behavior:

- `type()` identifies the Relay node type handled by the loader.
- `nodeClass()` identifies the Java class returned by the loader.
- `find(...)` resolves the raw identifier in the context of the authenticated `AuthPrincipal` and returns an `Optional<T>` when the entity exists and is visible to that principal.

The contract deliberately accepts the authenticated principal. This lets service-specific loaders enforce tenant, ownership, role, or other access rules close to the data lookup rather than treating node IDs as sufficient authorization.

## Node Resolution Components

`NodeAutoConfiguration` creates the following default collaborators:

- **`NodeLoaderRegistry`** collects all available `NodeLoader<?>` beans through `ObjectProvider<NodeLoader<?>>.orderedStream().toList()`. Spring ordering therefore becomes the registration order used by the registry.
- **`EntityStubDetector`** is created as a separate collaborator for Relay node resolution. Its presence indicates that node resolution distinguishes entity stubs from fully loaded entities.
- **`RelayNodeFinder`** receives the Relay codec, loader registry, and stub detector. It is the Relay-oriented lookup path for encoded node IDs.
- **`NodeEntityFinder`** receives the Relay codec and loader registry. It supplies entity lookup for the federation path.
- **`EntityCallerAuthorizer`** defaults to `SecurityContextEntityCallerAuthorizer`, connecting entity access decisions to the Spring security context.
- **`NodeTypeResolver`** derives GraphQL node type information from the registered loader set.
- **`NodeInterfaceWiring`** adapts the type resolver to GraphQL node-interface wiring.
- **`NodeFederationResolver`** combines entity lookup, caller authorization, and type resolution for DGS federation. It is only created when no `DgsFederationResolver` bean already exists.

The configuration does not hard-code domain entities. Domain services remain responsible for implementing loaders and for deciding how raw IDs map to their repositories or service APIs.

## Request and Resolution Flow

A typical Relay node request follows this conceptual path:

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant DGS as "DGS GraphQL Runtime"
    participant Wiring as "RelayNodeIdWiring"
    participant Finder as "RelayNodeFinder"
    participant Codec as "RelayIdCodec"
    participant Registry as "NodeLoaderRegistry"
    participant Loader as "Application NodeLoader"
    participant Security as "Security Context"

    Client->>DGS: Request node by global ID
    DGS->>Wiring: Resolve Relay node ID
    Wiring->>Finder: Locate encoded node
    Finder->>Codec: Decode global ID
    Codec-->>Finder: Node type and raw ID
    Finder->>Registry: Select loader for node type
    Registry->>Loader: find(principal, rawId)
    Loader->>Security: Read authenticated principal
    Security-->>Loader: AuthPrincipal
    Loader-->>Registry: Optional domain entity
    Registry-->>Finder: Resolved entity or empty result
    Finder-->>DGS: Node result
    DGS-->>Client: GraphQL response
```

The exact GraphQL field names and schema declarations are supplied by the consuming DGS application. This module provides the wiring and resolution infrastructure; it does not define a service-specific schema in the four components listed here.

## Bean Conditions and Override Points

All default beans are guarded with `@ConditionalOnMissingBean`, allowing an application to replace individual behaviors without disabling the complete module. The principal override points are:

- Replace `RelayIdCodec` to change identifier representation or compatibility behavior.
- Replace `RelayIdEncodingPolicy` to change when IDs are encoded.
- Replace `RelayNodeIdWiring` when the application needs custom DGS schema wiring.
- Replace `NodeLoaderRegistry` to customize loader registration or selection.
- Replace `EntityStubDetector` when entity-stub semantics differ from the default.
- Replace `RelayNodeFinder` or `NodeEntityFinder` for custom lookup behavior.
- Replace `EntityCallerAuthorizer` to integrate authorization with an application-specific security model.
- Replace `NodeTypeResolver` or `NodeInterfaceWiring` for custom GraphQL type mapping.
- Supply a `DgsFederationResolver` to prevent the default `NodeFederationResolver` from being created.

This arrangement supports incremental customization: a service can keep the standard codec and wiring while replacing only authorization or entity lookup.

## Dependency and Packaging Context

The module is published as two Maven artifacts at version `7.3.41`:

- `com.openframe.oss:openframe-graphql-node`
- `com.openframe.oss:openframe-graphql-relay`

The OpenFrame OSS Library publishes these artifacts as part of its broader library release. The module is consumed by downstream OpenFrame services together with other library artifacts; the ecosystem snapshot identifies OpenFrame OSS Tenant as a Maven consumer of the library family. Because the graph snapshot is partial, the absence of an additional consumer should not be interpreted as proof that none exists.

At runtime, the module is normally combined with:

- Netflix DGS for GraphQL component and federation integration.
- Spring Boot auto-configuration and dependency injection.
- The OpenFrame security context represented by `AuthPrincipal` and the default security-context authorizer.
- Domain-specific loaders supplied by the consuming service.

## Operational Considerations

### Identifier Consistency

All node and entity paths receive the same `RelayIdCodec`. Services should not independently parse Relay IDs in loaders; loaders receive the `rawId` after the shared resolution layer has identified the node type.

### Authorization at Lookup Time

A loader should treat the supplied `AuthPrincipal` as part of the lookup contract. Returning an entity solely because its raw ID exists can expose cross-tenant or unauthorized data. Authorization is also represented as a separate `EntityCallerAuthorizer` in the federation path, so both loader behavior and federation authorization should be reviewed when adding a new node type.

### Loader Registration

The registry is assembled from Spring-managed `NodeLoader<?>` beans. A loader that is not registered as a bean is not visible to the default registry. When multiple loaders can handle related types, use Spring ordering deliberately because the registry consumes `orderedStream()`.

### Conditional DGS Integration

The DGS-dependent wiring is guarded by `@ConditionalOnClass(DgsComponent.class)`. Applications that do not include DGS can still use the codec configuration, but they should not expect DGS node-interface or federation beans to be present.

## Extension Checklist

When exposing a new Relay node type in a consuming service:

1. Implement `NodeLoader<T>` for the domain type.
2. Return the matching `NodeType` from `type()`.
3. Return the GraphQL-backed Java class from `nodeClass()`.
4. Resolve the raw ID in `find(...)` using the supplied `AuthPrincipal`.
5. Register the implementation as a Spring bean.
6. Add the corresponding DGS schema and entity or node declarations in the consuming service.
7. Verify that the loader's authorization and tenant filtering match the service's security model.
8. Test encoded-ID lookup, missing entities, unauthorized entities, and federation resolution where applicable.

## Summary

Graphql Node Relay is a small but central integration layer. `openframe-graphql-relay` standardizes Relay ID encoding and DGS node-ID wiring, while `openframe-graphql-node` turns application-provided `NodeLoader` beans into a registry-backed, security-aware node and federation resolution system. Spring conditions preserve safe defaults while leaving each major stage replaceable for services with specialized GraphQL, authorization, or identifier requirements.
