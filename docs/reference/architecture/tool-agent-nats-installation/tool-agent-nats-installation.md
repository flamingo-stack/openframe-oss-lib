# Tool Agent Nats Installation

The Tool Agent Nats Installation module provides the secret-retrieval boundary used when an OpenFrame tool agent must be registered with Fleet MDM. Its current implementation locates the configured Fleet MDM integration, constructs a Fleet MDM SDK client, and retrieves the enrollment secret needed by the agent-installation flow.

The module is intentionally small. It defines one provider contract and one conditional Spring component for Fleet MDM. NATS transport, JetStream subjects, delivery messages, and installation orchestration are supplied by surrounding OpenFrame services and libraries rather than implemented here.

## Purpose and Scope

The module has two responsibilities:

1. Define a provider interface for obtaining a tool identifier and its registration secret.
2. Retrieve a Fleet MDM enrollment secret from the configured `fleetmdm-server` integration when tool integration is enabled.

It does not persist secrets, expose an HTTP endpoint, publish a NATS message, or manage the lifecycle of an agent installation. The returned secret is an in-memory result for the caller that coordinates the broader tool-agent installation process.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Tool agent installation caller"] --> Contract["ToolAgentRegistrationSecretRetriever"]
    Contract --> Retriever["FleetMdmAgentRegistrationSecretRetriever"]
    Retriever --> ToolService["IntegratedToolService"]
    Retriever --> UrlService["ToolUrlService"]
    ToolService --> ToolConfig["IntegratedTool configuration"]
    UrlService --> ApiUrl["Fleet MDM API URL"]
    Retriever --> FleetClient["FleetMdmClient"]
    FleetClient --> FleetMdm["Fleet MDM"]
    FleetMdm --> Secret["Enrollment secret"]
    Secret --> Caller
```

At runtime, the component sits between OpenFrame's tool configuration services and the Fleet MDM SDK. The component does not depend directly on the NATS client API. NATS and JetStream are part of the larger agent-installation ecosystem, while this module supplies the Fleet MDM credential required by that ecosystem.

## Module Structure

The module contains the following source files:

| File | Role |
| --- | --- |
| `ToolAgentRegistrationSecretRetriever.java` | Stable extension contract for tool-specific secret retrieval. |
| `FleetMdmAgentRegistrationSecretRetriever.java` | Conditional Fleet MDM implementation of the contract. |

The implementation is published in the Maven artifact `com.openframe.oss:openframe-tool-agent-nats-installation` at version `7.3.41` according to the repository ecosystem metadata.

## Component Responsibilities

### Tool Agent Registration Secret Retriever

`ToolAgentRegistrationSecretRetriever` is the module's provider interface. It exposes two operations:

- `getToolId()` identifies the integration handled by an implementation.
- `getSecret()` retrieves the registration secret for that integration.

This contract allows the surrounding installation flow to select a provider by tool identifier without coupling that flow to Fleet MDM-specific configuration or SDK calls. Additional tool integrations can implement the same interface while keeping their discovery and authentication details isolated.

Source: [ToolAgentRegistrationSecretRetriever.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-tool-agent-nats-installation/src/main/java/com/openframe/data/service/secretretriver/ToolAgentRegistrationSecretRetriever.java)

### Fleet MDM Agent Registration Secret Retriever

`FleetMdmAgentRegistrationSecretRetriever` is a Spring `@Component` that implements the provider contract for Fleet MDM.

Its principal behaviors are:

- Uses the fixed integration identifier `fleetmdm-server`.
- Loads the component only when `openframe.integration.tool.enabled=true`.
- Reads `TENANT_ID`, defaulting to an empty value when the property is absent.
- Reads `openframe.fleet.multi-tenancy.enabled`, defaulting to `false`.
- Validates the tenant configuration during bean initialization.
- Resolves the integrated tool through `IntegratedToolService`.
- Resolves the tool's API URL through `ToolUrlService`.
- Combines the URL and configured port into the Fleet MDM API address.
- Reads the Fleet MDM API key from the integrated tool credentials.
- Creates `FleetMdmClient` with the API URL, API key, and tenant identifier.
- Calls `getEnrollSecret()` and returns the resulting enrollment secret.
- Converts retrieval failures into an `InternalException` with `ErrorCode.INTERNAL_ERROR`.

Source: [FleetMdmAgentRegistrationSecretRetriever.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-tool-agent-nats-installation/src/main/java/com/openframe/data/service/secretretriver/FleetMdmAgentRegistrationSecretRetriever.java)

## Configuration and Activation

The implementation is conditional rather than unconditional. A Spring context creates it only when the following property is enabled:

```yaml
openframe:
  integration:
    tool:
      enabled: true
```

The component reads these additional values:

| Property | Default | Meaning |
| --- | --- | --- |
| `TENANT_ID` | Empty string | Tenant identifier passed to Fleet MDM and tenant validation. |
| `openframe.fleet.multi-tenancy.enabled` | `false` | Selects whether Fleet MDM requests must use multi-tenant behavior. |

`FleetTenantHeader.validate` is invoked in a `@PostConstruct` method. Consequently, invalid combinations of the multi-tenancy flag and tenant identifier fail during application startup rather than waiting for the first secret request.

The implementation expects the integrated-tool data to contain:

- An integration with key `fleetmdm-server`.
- An API-type URL for that integration.
- Credentials containing an API key.
- A URL and port that can be combined into the Fleet MDM endpoint.

## Secret Retrieval Flow

```mermaid
sequenceDiagram
    participant Spring as "Spring container"
    participant Retriever as "Fleet MDM retriever"
    participant Tools as "IntegratedToolService"
    participant URLs as "ToolUrlService"
    participant Fleet as "FleetMdmClient"
    participant MDM as "Fleet MDM API"

    Spring->>Retriever: Create conditional component
    Retriever->>Retriever: Validate tenant configuration
    Retriever->>Tools: Find fleetmdm-server integration
    Tools-->>Retriever: IntegratedTool
    Retriever->>URLs: Find API URL
    URLs-->>Retriever: ToolUrl
    Retriever->>Fleet: Construct client with URL, API key, tenant
    Fleet->>MDM: Request enrollment secret
    MDM-->>Fleet: Enrollment secret
    Fleet-->>Retriever: Return enrollment secret
    Retriever-->>Retriever: Log successful retrieval
```

The retrieval method treats the integrated-tool record and the API URL as required configuration. If either is missing, it raises an `IllegalStateException` internally, which is then wrapped in the module's standardized internal error.

## Error Handling

All exceptions raised while resolving configuration, constructing the client, or requesting the secret are caught by `getSecret()` and wrapped as:

- Error code: `INTERNAL_ERROR`
- Message: `Failed to retrieve Fleet MDM enroll secret`
- Cause: the original exception

This preserves the original cause for diagnostics while preventing callers from depending on implementation-specific exception types. The two missing-configuration cases have explicit messages:

- `Found no tool with id fleetmdm-server`
- `Found no api url for tool with idfleetmdm-server`

The second message is produced by the current implementation without a space before the tool identifier. Consumers should rely on the standardized `InternalException` contract rather than matching that internal text.

## Dependency Boundaries

The module assembles behavior from existing OpenFrame and Fleet MDM components:

- `IntegratedToolService` supplies the configured integration record.
- `ToolUrlService` supplies the API URL of the selected tool.
- `IntegratedTool`, `ToolUrl`, and `ToolUrlType.API` model the integration and endpoint configuration.
- `FleetMdmClient` performs the Fleet MDM API operation.
- `FleetTenantHeader` validates tenant-related configuration and supports tenant-aware Fleet MDM access.
- `InternalException` and `ErrorCode` provide the repository's standardized error representation.

The repository ecosystem identifies `async_nats` version `0.53.1` as an upstream dependency of the broader OpenFrame OSS Library. That dependency is not directly referenced by either source file in this module; NATS operations belong to neighboring data and agent-installation layers.

## Security Considerations

The implementation handles two sensitive values: the Fleet MDM API key and the returned enrollment secret.

- API credentials are read from the configured integrated-tool record and are not included in the success log.
- The enrollment secret is returned to the caller but is not logged.
- Exceptions are wrapped with a generic operation-level message, while the original cause remains attached for server-side diagnostics.
- Tenant validation occurs before normal use of the component, reducing the chance of issuing a request with an invalid tenant context.
- The component should run only in deployments where `openframe.integration.tool.enabled` is deliberately enabled.

Callers should avoid logging the return value of `getSecret()` and should treat it as sensitive material throughout the installation workflow.

## Operational Behavior

### Startup

When tool integration is disabled, no Fleet MDM secret-retriever bean is registered. When it is enabled, Spring constructs the component and immediately validates tenant configuration.

### On-Demand Retrieval

The Fleet MDM client is created inside `getSecret()`. The implementation therefore performs fresh client construction and secret retrieval for each invocation rather than retaining a client or enrollment secret as component state.

### Failure Diagnosis

For a retrieval failure, inspect the following in order:

1. Confirm `openframe.integration.tool.enabled=true`.
2. Confirm the tenant configuration satisfies Fleet MDM's tenant validation rules.
3. Confirm an integrated tool keyed by `fleetmdm-server` exists.
4. Confirm that tool has an API-type URL and a valid port.
5. Confirm the tool credentials contain an API key.
6. Confirm the Fleet MDM API is reachable and accepts the configured tenant and credentials.

## Extension Model

To support another tool-agent backend, add another implementation of `ToolAgentRegistrationSecretRetriever` that:

1. Returns a distinct tool identifier from `getToolId()`.
2. Resolves its own integration configuration.
3. Retrieves its registration secret without exposing credentials in logs.
4. Uses an appropriate activation condition if the backend is optional.
5. Converts backend-specific failures into the repository's error model where required.

The surrounding selector or installation flow can then choose the implementation by `getToolId()`. No change to the interface is necessary for a backend that can be represented by a string identifier and a secret.

## Testing Guidance

Tests for this module should cover:

- Bean activation when `openframe.integration.tool.enabled` is true.
- Bean absence when the property is false or missing.
- Successful tenant validation for single-tenant and supported multi-tenant configurations.
- Startup failure for invalid tenant configuration.
- Successful lookup of the `fleetmdm-server` integration.
- Failure when the integrated tool is absent.
- Failure when the API URL is absent.
- Construction of the Fleet MDM client with the expected URL, API key, and tenant identifier.
- Successful return of the enrollment secret.
- Wrapping of client and service failures as `InternalException` with `INTERNAL_ERROR`.
- Verification that API keys and enrollment secrets are not written to logs.

Because the current implementation constructs `FleetMdmClient` directly, tests may need an integration-oriented test seam or a controlled SDK boundary if strict unit isolation is required.

## Summary

Tool Agent Nats Installation is a focused adapter between OpenFrame's integrated-tool configuration and Fleet MDM agent enrollment. `ToolAgentRegistrationSecretRetriever` defines the reusable contract, while `FleetMdmAgentRegistrationSecretRetriever` supplies a conditionally enabled Fleet MDM implementation that validates tenant configuration, resolves credentials and endpoint data, requests an enrollment secret, and normalizes failures for its callers.
