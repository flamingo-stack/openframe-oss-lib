# Graphql Relay

The Graphql Relay module provides Spring Boot auto-configuration for Relay-style GraphQL node identifiers. It registers a shared `RelayIdCodec` and, when Netflix DGS is available, installs node-ID wiring with a default policy that always encodes Relay IDs.

The module is published as the Maven artifact `com.openframe.oss:openframe-graphql-relay` at version `7.3.41`. Its implementation is intentionally small: application code supplies the GraphQL schema and node types, while this module supplies the reusable identifier codec, encoding policy, and DGS integration wiring.

## Purpose and Scope

Graphql Relay addresses the infrastructure around globally represented GraphQL node IDs rather than defining application entities or resolvers. Its responsibilities are:

- Expose a reusable `RelayIdCodec` bean.
- Provide a default `RelayIdEncodingPolicy` implementation.
- Integrate `RelayNodeIdWiring` with Netflix DGS when `DgsComponent` is present.
- Allow consuming applications to replace the defaults with their own beans through Spring's conditional bean support.

The module does not expose REST controllers, persistence repositories, messaging handlers, or application-specific GraphQL data fetchers.

## Architecture Overview

`RelayAutoConfiguration` is the entry point. It always contributes the codec unless another bean already exists. A nested configuration activates only when Netflix DGS is on the classpath. That nested configuration supplies the default policy and combines the policy with the codec to create `RelayNodeIdWiring`.

```mermaid
flowchart TD
    Application["Spring Boot application"] --> AutoConfiguration["RelayAutoConfiguration"]
    AutoConfiguration --> Codec["RelayIdCodec"]
    AutoConfiguration --> DgsGate{{"DgsComponent available?"}}
    DgsGate -->|"yes"| Policy["AlwaysEncodeRelayIds"]
    DgsGate -->|"yes"| Wiring["RelayNodeIdWiring"]
    Codec --> Wiring
    Policy --> Wiring
    Wiring --> DgsRuntime["Netflix DGS GraphQL runtime"]
```

### Main Components

| Component | Role | Default registration behavior |
| --- | --- | --- |
| `RelayAutoConfiguration` | Spring Boot auto-configuration entry point | Loaded as an `@AutoConfiguration` class |
| `RelayIdCodec` | Encodes and parses Relay identifiers | Registered when no existing `RelayIdCodec` bean is present |
| `RelayIdEncodingPolicy` | Extension point for deciding the identifier encoding policy | Registered only with DGS and only when no policy bean exists |
| `AlwaysEncodeRelayIds` | Default policy implementation | Created by the nested DGS configuration |
| `RelayNodeIdWiring` | Connects Relay identifier handling to the GraphQL node-ID wiring | Created when DGS is present and no existing wiring bean exists |

The component source is available in the repository:

- [`RelayAutoConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-relay/src/main/java/com/openframe/graphql/relay/RelayAutoConfiguration.java)
- [`RelayIdCodec.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-relay/src/main/java/com/openframe/graphql/relay/RelayIdCodec.java)
- [`RelayIdEncodingPolicy.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-relay/src/main/java/com/openframe/graphql/relay/RelayIdEncodingPolicy.java)
- [`AlwaysEncodeRelayIds.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-relay/src/main/java/com/openframe/graphql/relay/AlwaysEncodeRelayIds.java)
- [`RelayNodeIdWiring.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-graphql-relay/src/main/java/com/openframe/graphql/relay/RelayNodeIdWiring.java)

## Spring Boot Configuration Lifecycle

The auto-configuration has two layers.

1. Spring loads `RelayAutoConfiguration` through Boot auto-configuration.
2. The outer configuration offers `RelayIdCodec` with `@ConditionalOnMissingBean`.
3. The nested `RelayNodeIdWiringConfiguration` is considered only if `com.netflix.graphql.dgs.DgsComponent` is available.
4. The nested configuration offers `RelayIdEncodingPolicy` with `@ConditionalOnMissingBean`.
5. It then offers `RelayNodeIdWiring`, injecting the codec and policy, again only when no existing wiring bean is available.

```mermaid
sequenceDiagram
    participant Boot as "Spring Boot"
    participant Auto as "RelayAutoConfiguration"
    participant Context as "Application context"
    participant Dgs as "Netflix DGS classpath"
    Boot->>Auto: "Load auto-configuration"
    Auto->>Context: "Create RelayIdCodec if absent"
    Auto->>Dgs: "Check for DgsComponent"
    alt DGS is available
        Auto->>Context: "Create default RelayIdEncodingPolicy if absent"
        Auto->>Context: "Create RelayNodeIdWiring if absent"
    else DGS is unavailable
        Auto-->>Context: "Skip node-ID wiring configuration"
    end
```

## Bean Conditions and Override Points

The module uses `@ConditionalOnMissingBean` for all contributed beans. This makes the defaults replaceable without modifying the library:

- Define a custom `RelayIdCodec` to change identifier encoding or parsing behavior.
- Define a custom `RelayIdEncodingPolicy` to change when or how IDs are encoded.
- Define a custom `RelayNodeIdWiring` to replace the default GraphQL wiring integration.

The policy and wiring beans are conditional on DGS availability through `@ConditionalOnClass(DgsComponent.class)`. Consequently, adding the Graphql Relay artifact alone does not require a DGS runtime for the nested wiring configuration to activate.

```mermaid
flowchart LR
    ExistingCodec{{"Existing RelayIdCodec bean?"}} -->|"yes"| UseCodec["Use application codec"]
    ExistingCodec -->|"no"| DefaultCodec["Create RelayIdCodec"]
    DgsPresent{{"DGS class present?"}} -->|"no"| NoWiring["No RelayNodeIdWiring defaults"]
    DgsPresent -->|"yes"| ExistingPolicy{{"Existing policy bean?"}}
    ExistingPolicy -->|"yes"| UsePolicy["Use application policy"]
    ExistingPolicy -->|"no"| DefaultPolicy["Create AlwaysEncodeRelayIds"]
    UseCodec --> Wiring["Create or use node-ID wiring"]
    DefaultCodec --> Wiring
    UsePolicy --> Wiring
    DefaultPolicy --> Wiring
```

## Identifier and Node Wiring Flow

At runtime, application GraphQL operations reach the DGS node-ID infrastructure. The wiring uses the injected codec and encoding policy to provide the module's Relay identifier behavior. The exact identifier payload and parsing rules are owned by `RelayIdCodec`; consumers should treat the codec as the source of truth rather than reimplementing its format.

```mermaid
flowchart TD
    GraphQLRequest["GraphQL request"] --> NodeField["Relay node ID field"]
    NodeField --> NodeWiring["RelayNodeIdWiring"]
    NodeWiring --> EncodingPolicy["RelayIdEncodingPolicy"]
    EncodingPolicy --> Codec["RelayIdCodec"]
    Codec --> EncodedId["Encoded Relay ID"]
    EncodedId --> GraphQLResponse["GraphQL response"]
    GraphQLRequest --> DecodePath["Incoming Relay ID"]
    DecodePath --> Codec
```

The diagram represents the dependency direction established by the auto-configuration. It does not imply a particular application node type, resolver, database lookup, or ID string format; those concerns are outside the provided auto-configuration class.

## Component Details

### RelayAutoConfiguration

`RelayAutoConfiguration` is annotated with `@AutoConfiguration`, making it discoverable by Spring Boot's auto-configuration mechanism. It declares the following bean methods:

- `relayIdCodec()` returns a new `RelayIdCodec` when the application has not supplied one.
- `relayIdEncodingPolicy()` returns `AlwaysEncodeRelayIds` from the nested DGS configuration when the application has not supplied a policy.
- `relayNodeIdWiring(...)` constructs `RelayNodeIdWiring` from the codec and policy when the application has not supplied wiring.

The nested `RelayNodeIdWiringConfiguration` uses `proxyBeanMethods = false`, which signals that its configuration methods do not need inter-bean method interception.

### RelayIdCodec

`RelayIdCodec` is the module's identifier transformation service. The auto-configuration exposes one shared instance for injection into node-ID wiring and other application components. The code graph also identifies `InvalidRelayIdException` and `ParsedRelayId` as codec collaborators, indicating that invalid input is represented explicitly and valid input can be represented in parsed form.

Applications should use the codec bean instead of duplicating Relay ID parsing or construction logic. Since the codec is replaceable, consumers that need a different format can provide their own implementation or bean according to the module's public API.

### RelayIdEncodingPolicy

`RelayIdEncodingPolicy` is the policy extension point used by `RelayNodeIdWiring`. It separates the decision about ID encoding from the codec implementation. The default policy is supplied only when DGS is available and no application policy has been registered.

### AlwaysEncodeRelayIds

`AlwaysEncodeRelayIds` is the default policy installed by `RelayNodeIdWiringConfiguration`. Its name describes the default posture: Relay IDs are encoded rather than conditionally passed through. Applications with compatibility requirements can override the policy bean.

### RelayNodeIdWiring

`RelayNodeIdWiring` is the integration boundary between the codec/policy pair and the DGS GraphQL runtime. The auto-configuration constructs it with two dependencies:

```text
RelayNodeIdWiring(RelayIdCodec relayIdCodec, RelayIdEncodingPolicy encodingPolicy)
```

The class is not created by this module unless DGS is available and no replacement wiring bean exists.

## Dependency Boundaries

The module has a narrow runtime boundary:

- **Spring Boot** supplies auto-configuration and conditional bean registration.
- **Netflix DGS** supplies the classpath marker used to activate node-ID wiring.
- **GraphQL node infrastructure** consumes `RelayNodeIdWiring` when DGS is present.
- **Application code** supplies schemas, node resolvers, domain IDs, and optional bean overrides.

```mermaid
flowchart LR
    SpringBoot["Spring Boot"] --> RelayModule["Graphql Relay"]
    Dgs["Netflix DGS"] --> RelayModule
    RelayModule --> ApplicationGraphQL["Application GraphQL schema and resolvers"]
    ApplicationGraphQL --> DomainData["Application domain data"]
```

Graphql Relay is published independently from the `openframe-graphql-node` artifact. The module tree identifies that artifact as a neighboring GraphQL library, but the provided Graphql Relay source does not establish a direct dependency on its `NodeLoader`. Therefore, applications should configure any node loading behavior separately from the Relay ID wiring described here.

## Integration Guidance

### Use the Defaults

Use the defaults when the application uses Spring Boot auto-configuration and Netflix DGS. The expected setup is:

1. Add `com.openframe.oss:openframe-graphql-relay:7.3.41`.
2. Ensure the application's DGS dependency is available when node-ID wiring is required.
3. Define the application's GraphQL node schema and resolvers.
4. Inject `RelayIdCodec` where application code needs to create or interpret Relay IDs.

### Override a Default

Register an application bean with the relevant type before the auto-configuration creates its default. The conditional checks preserve the application bean:

```java
@Bean
RelayIdEncodingPolicy relayIdEncodingPolicy() {
    return customPolicy;
}
```

The example illustrates the extension point only; the concrete policy implementation must conform to the public `RelayIdEncodingPolicy` contract.

### Operate Without DGS

If `DgsComponent` is not available, the outer auto-configuration can still provide `RelayIdCodec`, while the nested policy and node-wiring configuration remains inactive. This allows code that uses the codec independently to avoid requiring the DGS runtime.

## Error and Compatibility Considerations

- Invalid Relay identifiers should be handled through the codec's documented invalid-ID behavior, including `InvalidRelayIdException` where applicable.
- Do not assume that a Relay ID is a raw database identifier. The module exists to centralize encoding and parsing.
- If an application changes the codec or policy, all producers and consumers of node IDs must remain compatible.
- Existing beans take precedence over defaults. Unexpected behavior can therefore result from an application-provided codec, policy, or wiring bean.
- DGS presence controls activation of the node-wiring layer; it does not control availability of the outer codec bean.

## Testing and Maintenance Focus

Tests and maintenance work should concentrate on the public contracts at the module boundary:

- Round-trip behavior for valid IDs through the codec.
- Rejection of malformed or empty IDs.
- Correct use of `InvalidRelayIdException` for invalid input.
- Default selection of `AlwaysEncodeRelayIds` when no policy override exists.
- Suppression of default beans when replacement beans are present.
- Suppression of the nested configuration when DGS is absent.
- Construction of `RelayNodeIdWiring` with the selected codec and policy.

The code graph reports tests that reference `RelayIdCodec` across broader OpenFrame test areas, while the supplied module source is the authoritative reference for the auto-configuration conditions.

## Release and Consumption

Graphql Relay is one of the Maven libraries published by OpenFrame OSS Library. The repository publishes it at version `7.3.41`. The repository ecosystem also identifies OpenFrame OSS Tenant as a downstream consumer of several OpenFrame Maven artifacts; the available dependency facts do not list a direct consumer edge for `openframe-graphql-relay`, so no direct downstream usage is asserted here.

Because the codec, policy, and wiring types are public library components, changing their names, packages, constructor contracts, or identifier semantics should be treated as a compatibility-sensitive change. Validate downstream builds and GraphQL clients before changing the Relay ID contract.

## Summary

Graphql Relay is a compact integration module with three important properties:

1. It centralizes Relay ID handling behind `RelayIdCodec`.
2. It activates DGS node-ID wiring only when DGS is available.
3. It makes every default replaceable through `@ConditionalOnMissingBean`.

This design lets OpenFrame services adopt consistent Relay identifiers while retaining control over encoding policy and GraphQL wiring when application-specific behavior is required.
